#include "serve.h"
#include "repack.h"
#include "flow.h"
#include <arpa/inet.h>
#include <errno.h>
#include <libavutil/log.h>
#include <math.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <unistd.h>

enum { FILM_AHEAD = 2, HOLD = 5, CHANNEL_HOLD = 8, MOST_CALLERS = 8 };

struct piece { int i; struct repack_buf b, w; // w: its subtitles
    double seconds; int readers; bool old; };
/// One stream. Whoever still uses it counts in `users`; the last one frees it.
struct show {
    char *url, *agent, lang[8], why[24], codecs[40]; int sound, words; bool worded, channel; struct repack_buf tracks; int number, users; atomic_bool stop; bool live, over; enum serve_state state;
    struct repack *r; struct repack_buf head; int count, want, made; double longest; struct piece *kept[CHANNEL_HOLD]; int n; double from; int flows;
    pthread_t worker; struct show *before;
};
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER; static pthread_cond_t news = PTHREAD_COND_INITIALIZER;
static struct show *now; static int door = -1, numbers, callers; static char secret[33]; static in_addr_t guest; static pthread_t porter;
static struct { uint8_t *p; size_t n; int number; } pictures[2];

// ---- under the lock
static void let_go(struct piece *p) { if (p->old && !p->readers) { free(p->b.p); free(p->w.p); free(p); } }
static void forget(struct show *s, int k) { struct piece *p = s->kept[k]; memmove(s->kept + k, s->kept + k + 1, sizeof *s->kept * (size_t)(--s->n - k)); p->old = true; let_go(p); }
static struct piece *find(struct show *s, int i) { for (int k = 0; k < s->n; k++) if (s->kept[k]->i == i) return s->kept[k]; return NULL; }
static void leave(struct show *s) { if (--s->users) return; while (s->n) forget(s, 0); free(s->head.p); free(s->tracks.p); free(s->url); free(s->agent); free(s); }
/// The next piece worth making, or -1. A film goes a little ahead of its reader, a channel never waits.
static int next_job(const struct show *s) {
    if (s->live) return s->over ? -1 : s->made;
    if (!s->count) return !s->over && s->made <= s->want + FILM_AHEAD + 1 ? s->made : -1; // a film without a table: only onwards
    for (int i = s->want; i <= s->want + FILM_AHEAD && i < s->count; i++) if (!find((struct show *)s, i)) return i;
    return -1;
}

// ---- the source's own thread
static void *work(void *arg) {
    struct show *s = arg;
    if (s->before) { pthread_join(s->before->worker, NULL); pthread_mutex_lock(&lock); leave(s->before); s->before = NULL; pthread_mutex_unlock(&lock); } // two sources are never open together
    char why[24] = ""; struct repack *r = atomic_load(&s->stop) ? NULL : repack_open(s->url, s->agent, (struct repack_want){s->lang, s->sound, s->words, s->channel}, &s->stop, why);
    pthread_mutex_lock(&lock);
    if (!r || repack_head(r, &s->head) != 1) { s->state = SERVE_FAILED; snprintf(s->why, sizeof s->why, "%s", *why ? why : "no_memory"); }
    else { repack_tracks(r, &s->tracks); repack_codecs(r, s->codecs); s->worded = repack_has_words(r); s->r = r; s->count = repack_count(r); s->live = repack_live(r); s->state = SERVE_READY; for (int i = 0; i < s->count; i++) s->longest = fmax(s->longest, repack_seconds(r, i)); }
    pthread_cond_broadcast(&news);
    while (s->state == SERVE_READY && !atomic_load(&s->stop)) {
        const int i = next_job(s); if (i < 0) { pthread_cond_wait(&news, &lock); continue; }
        pthread_mutex_unlock(&lock);
        struct piece *p = calloc(1, sizeof *p); const int got = p ? repack_piece(r, i, &p->b, &p->seconds) : -1; if (got == 1 && s->worded) repack_words(r, i, &p->w);
        pthread_mutex_lock(&lock);
        if (got == 1) {
            p->i = i; s->made = i + 1; if (s->live) s->longest = fmax(s->longest, p->seconds);
            const int hold = s->live ? CHANNEL_HOLD : HOLD;
            while (s->n >= hold) { int far = 0; if (!s->live) for (int k = 1; k < s->n; k++) if (abs(s->kept[k]->i - s->want) > abs(s->kept[far]->i - s->want)) far = k; forget(s, far); }
            s->kept[s->n++] = p;
        } else { if (p) { free(p->b.p); free(p); } if (got == 0 && !s->count) s->over = true; else if (!atomic_load(&s->stop)) { s->state = SERVE_FAILED; strcpy(s->why, "unreachable"); } }
        pthread_cond_broadcast(&news);
    }
    pthread_mutex_unlock(&lock); repack_close(r); return NULL;
}

// ---- answers
static bool all(int c, const void *b, size_t n) { for (const char *p = b; n;) { ssize_t k = send(c, p, n, 0); if (k <= 0) return false; p += k; n -= (size_t)k; } return true; }
static void answer(int c, int code, const char *kind, const void *b, size_t n) {
    char h[256]; const int k = snprintf(h, sizeof h, "HTTP/1.1 %d %s\r\nContent-Type: %s\r\nContent-Length: %zu\r\nAccess-Control-Allow-Origin: *\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n", code, code == 200 ? "OK" : "No", kind, n);
    if (all(c, h, (size_t)k) && n) all(c, b, n);
}
static void put(struct repack_buf *t, const char *f, ...) {
    char l[128]; va_list a; va_start(a, f); const int n = vsnprintf(l, sizeof l, f, a); va_end(a);
    if (t->n + (size_t)n + 1 > t->cap) { const size_t cap = t->cap * 2 + 4096; uint8_t *q = realloc(t->p, cap); if (!q) return; t->p = q; t->cap = cap; }
    memcpy(t->p + t->n, l, (size_t)n + 1); t->n += (size_t)n;
}
static void lists(const struct show *s, struct repack_buf *t) { // the picture with its sound, and the subtitles beside it
    put(t, "#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-INDEPENDENT-SEGMENTS\n");
    put(t, "#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"s\",NAME=\"s\",DEFAULT=YES,AUTOSELECT=YES,LANGUAGE=\"tr\",URI=\"w.m3u8\"\n");
    put(t, "#EXT-X-STREAM-INF:BANDWIDTH=8000000,CODECS=\"%s\",SUBTITLES=\"s\"\nv.m3u8\n", s->codecs);
}
static void list(const struct show *s, struct repack_buf *t, const char *kind) {
    put(t, "#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-INDEPENDENT-SEGMENTS\n#EXT-X-TARGETDURATION:%d\n", (int)ceil(s->longest));
    if (!s->live) put(t, "#EXT-X-PLAYLIST-TYPE:VOD\n");
    put(t, "#EXT-X-MEDIA-SEQUENCE:%d\n", s->live && s->n ? s->kept[0]->i : 0); if (*kind == 'm') put(t, "#EXT-X-MAP:URI=\"h.mp4\"\n");
    if (s->live) for (int k = 0; k < s->n; k++) put(t, "#EXTINF:%.3f,\n%d.%s\n", s->kept[k]->seconds, s->kept[k]->i, kind);
    else for (int i = 0; i < s->count; i++) put(t, "#EXTINF:%.3f,\n%d.%s\n", repack_seconds(s->r, i), i, kind);
    if (!s->live || s->over) put(t, "#EXT-X-ENDLIST\n");
}
/// Waits for news, at most until `end`. False when the time is over or the stream is no longer wanted.
static bool wait_news(const struct show *s, const struct timespec *end) { return pthread_cond_timedwait(&news, &lock, end) != ETIMEDOUT && !atomic_load(&s->stop); }
/// One reader of all pieces from `i` on. The latest one alone says what is wanted; an older one ends.
struct reader { struct show *s; int c, i, mine; size_t at; struct piece *p; bool head; };
static int read_on(void *o, uint8_t *to, int most) {
    struct reader *x = o; struct show *s = x->s; const uint8_t *b = NULL; size_t n = 0;
    pthread_mutex_lock(&lock);
    if (!x->head) { b = s->head.p; n = s->head.n; }
    else {
        while (!x->p && s->state == SERVE_READY && !atomic_load(&s->stop) && s->flows == x->mine && !(s->count && x->i >= s->count) && !(s->over && x->i >= s->made)) {
            if (!s->count && s->n && x->i < s->kept[0]->i && !find(s, x->i)) x->i = s->kept[0]->i; // it was away for too long
            if (!s->live && s->want != x->i) { s->want = x->i; pthread_cond_broadcast(&news); }
            if ((x->p = find(s, x->i))) x->p->readers++; else pthread_cond_wait(&news, &lock);
        }
        if (x->p) { b = x->p->b.p; n = x->p->b.n; }
    }
    const int k = b ? (int)(n - x->at < (size_t)most ? n - x->at : (size_t)most) : 0; if (k) memcpy(to, b + x->at, (size_t)k);
    if (b && (x->at += (size_t)k) == n) { x->at = 0; if (!x->head) x->head = true; else { x->p->readers--; let_go(x->p); x->p = NULL; x->i++; } }
    pthread_mutex_unlock(&lock); return k;
}
static bool write_on(void *o, const uint8_t *b, int n) { return all(((struct reader *)o)->c, b, (size_t)n); }
static void serve_flow(int c, struct show *s, long long ms) { // under the lock, which it gives up meanwhile
    int i = 0; if (!s->count) { while (!s->n && !s->over && s->state == SERVE_READY && !atomic_load(&s->stop)) pthread_cond_wait(&news, &lock); i = s->n ? s->kept[s->live && s->n > 2 ? s->n - 2 : 0]->i : 0; }
    else for (int k = 1; k < s->count; k++) if (fabs(repack_start(s->r, k) - ms / 1e3) < fabs(repack_start(s->r, i) - ms / 1e3)) i = k;
    s->from = s->count ? repack_start(s->r, i) : 0; struct reader x = {.s = s, .c = c, .i = i, .mine = ++s->flows}; pthread_cond_broadcast(&news); pthread_mutex_unlock(&lock);
    static const char h[] = "HTTP/1.1 200 OK\r\nContent-Type: video/x-matroska\r\nAccess-Control-Allow-Origin: *\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n";
    const struct timeval t = {.tv_sec = 240}; setsockopt(c, SOL_SOCKET, SO_SNDTIMEO, &t, sizeof t); // a pause holds it; the app lets go after three minutes
    if (all(c, h, sizeof h - 1)) flow_run(read_on, write_on, &x);
    pthread_mutex_lock(&lock); if (x.p) { x.p->readers--; let_go(x.p); }
}
static void serve_one(int c, const char *path) {
    int number, used = 0; char name[24], ours[33]; pthread_mutex_lock(&lock); memcpy(ours, secret, sizeof ours); pthread_mutex_unlock(&lock); const size_t k = strlen(ours);
    if (path[0] != '/' || strncmp(path + 1, ours, k) || sscanf(path + 1 + k, "/%d/%23[a-z0-9.]%n", &number, name, &used) != 2 || path[1 + k + (size_t)used]) { answer(c, 404, "text/plain", "", 0); return; }
    if (!number) {
        int i; uint8_t *b = NULL; size_t n = 0; if (sscanf(name, "%d.jpg%n", &i, &used) == 1 && !name[used] && i > 0) { pthread_mutex_lock(&lock); const int at = i & 1; if (pictures[at].number == i && (b = malloc(pictures[at].n))) memcpy(b, pictures[at].p, n = pictures[at].n); pthread_mutex_unlock(&lock); }
        answer(c, b ? 200 : 404, b ? "image/jpeg" : "text/plain", b, n); free(b); return;
    }
    struct timespec end; clock_gettime(CLOCK_REALTIME, &end); end.tv_sec += 25;
    pthread_mutex_lock(&lock);
    struct show *s = now; if (!s || s->number != number) { pthread_mutex_unlock(&lock); answer(c, 404, "text/plain", "", 0); return; }
    s->users++; while (s->state == SERVE_OPENING && wait_news(s, &end)) {}
    long long ms; int i, code = s->state == SERVE_READY && !atomic_load(&s->stop) ? 200 : 503; struct repack_buf t = {0}; struct piece *p = NULL; const char *kind = "video/mp4";
    if (code == 200 && strstr(name, ".mkv") && sscanf(name, "%lld.mkv", &ms) == 1 && ms >= 0) { serve_flow(c, s, ms); leave(s); pthread_mutex_unlock(&lock); return; }
    const bool words = strstr(name, ".vtt") && s->worded;
    if (code == 200 && s->worded && !strcmp(name, "m.m3u8")) { lists(s, &t); kind = "application/vnd.apple.mpegurl"; }
    else if (code == 200 && s->worded && !strcmp(name, "w.m3u8")) { list(s, &t, "vtt"); kind = "application/vnd.apple.mpegurl"; }
    else if (code == 200 && (!strcmp(name, "m.m3u8") || !strcmp(name, "v.m3u8"))) { while (s->live && !s->n && !s->over && s->state == SERVE_READY && wait_news(s, &end)) {} list(s, &t, "m4s"); kind = "application/vnd.apple.mpegurl"; }
    else if (code == 200 && !strcmp(name, "h.mp4")) { if ((t.p = malloc(s->head.n))) memcpy(t.p, s->head.p, t.n = s->head.n); }
    else if (code == 200 && sscanf(name, "%d.", &i) == 1 && (strstr(name, ".m4s") || words) && i >= 0 && (s->live || i < s->count)) {
        if (!s->live) { s->want = i; pthread_cond_broadcast(&news); }
        while (!(p = find(s, i)) && s->state == SERVE_READY && !(s->live && i < s->made) && !s->over && wait_news(s, &end)) {}
        if (p) p->readers++; else code = s->live ? 404 : 503;
    } else if (code == 200) code = 404;
    pthread_mutex_unlock(&lock);
    if (p && words) answer(c, 200, "text/vtt", p->w.p, p->w.n);
    else if (p) answer(c, 200, kind, p->b.p, p->b.n); else answer(c, code, kind, t.p, code == 200 ? t.n : 0);
    free(t.p); pthread_mutex_lock(&lock); if (p) { p->readers--; let_go(p); } leave(s); pthread_mutex_unlock(&lock);
}
static void *caller(void *arg) {
    const int c = (int)(intptr_t)arg; char b[2048]; size_t n = 0; ssize_t k;
    while (n < sizeof b - 1 && (k = recv(c, b + n, sizeof b - 1 - n, 0)) > 0) { n += (size_t)k; b[n] = 0; if (strstr(b, "\r\n\r\n")) break; }
    b[n] = 0; char path[128]; if (sscanf(b, "GET %127s", path) == 1) serve_one(c, path); else if (!strncmp(b, "OPTIONS", 7)) answer(c, 200, "text/plain", "", 0);
    shutdown(c, SHUT_WR); close(c); pthread_mutex_lock(&lock); callers--; pthread_cond_broadcast(&news); pthread_mutex_unlock(&lock); return NULL;
}
static void *watch_door(void *arg) {
    const int d = (int)(intptr_t)arg;
    for (;;) {
        struct sockaddr_in who; socklen_t l = sizeof who; const int c = accept(d, (struct sockaddr *)&who, &l);
        if (c < 0) { if (errno == EINTR || errno == ECONNABORTED) continue; return NULL; }
        pthread_mutex_lock(&lock); const bool in = who.sin_addr.s_addr == guest && callers < MOST_CALLERS && door == d; if (in) callers++; pthread_mutex_unlock(&lock);
        if (!in) { close(c); continue; }
        const int on = 1; const struct timeval t = {.tv_sec = 60}; // a paused Chromecast may hold a piece half read; not for ever
#ifdef SO_NOSIGPIPE
        setsockopt(c, SOL_SOCKET, SO_NOSIGPIPE, &on, sizeof on);
#endif
        setsockopt(c, SOL_SOCKET, SO_SNDTIMEO, &t, sizeof t); setsockopt(c, SOL_SOCKET, SO_RCVTIMEO, &t, sizeof t); (void)on;
        pthread_t p; if (pthread_create(&p, NULL, caller, (void *)(intptr_t)c)) { close(c); pthread_mutex_lock(&lock); callers--; pthread_mutex_unlock(&lock); } else pthread_detach(p);
    }
}

// ---- outside
int serve_start(const char *ip) {
    serve_stop(); av_log_set_level(AV_LOG_QUIET); uint8_t r[16]; arc4random_buf(r, sizeof r); pthread_mutex_lock(&lock); for (int i = 0; i < 16; i++) snprintf(secret + 2 * i, 3, "%02x", r[i]); pthread_mutex_unlock(&lock);
    const int d = socket(AF_INET, SOCK_STREAM, 0); struct sockaddr_in a = {.sin_family = AF_INET}; socklen_t l = sizeof a;
    if (d < 0 || inet_pton(AF_INET, ip, &guest) != 1 || bind(d, (struct sockaddr *)&a, sizeof a) || listen(d, 8) || getsockname(d, (struct sockaddr *)&a, &l)) { if (d >= 0) close(d); return 0; }
    door = d; if (pthread_create(&porter, NULL, watch_door, (void *)(intptr_t)d)) { close(d); door = -1; return 0; }
    return ntohs(a.sin_port);
}
static void replace(struct show *s) { // under the lock; the old one's thread is joined by the new one's
    struct show *old = now; if (old) atomic_store(&old->stop, true);
    s->before = old; now = s; pthread_cond_broadcast(&news);
}
void serve_play(const char *url, const char *agent, struct repack_want want, char path[96]) {
    struct show *s = calloc(1, sizeof *s); path[0] = 0; if (!s) return;
    s->url = strdup(url); s->agent = strdup(agent); snprintf(s->lang, sizeof s->lang, "%s", want.lang); s->sound = want.sound; s->words = want.words; s->channel = want.live; s->state = SERVE_OPENING; s->users = 1;
    pthread_mutex_lock(&lock); s->number = ++numbers; snprintf(path, 96, "/%s/%d/m.m3u8", secret, s->number); struct show *old = now; replace(s);
    if (!s->url || !s->agent || pthread_create(&s->worker, NULL, work, s)) { now = NULL; s->before = NULL; path[0] = 0; leave(s); pthread_mutex_unlock(&lock); if (old) { pthread_join(old->worker, NULL); pthread_mutex_lock(&lock); leave(old); pthread_mutex_unlock(&lock); } return; }
    pthread_mutex_unlock(&lock);
}
bool serve_picture(const uint8_t *jpeg, size_t n, char path[96]) {
    static int count; uint8_t *b = malloc(n ? n : 1); if (!b) return false; memcpy(b, jpeg, n);
    pthread_mutex_lock(&lock); const int i = ++count, at = i & 1; free(pictures[at].p); pictures[at].p = b; pictures[at].n = n; pictures[at].number = i; snprintf(path, 96, "/%s/0/%d.jpg", secret, i); pthread_mutex_unlock(&lock); return true;
}
enum serve_state serve_now(char why[24], bool *live, size_t *held) {
    pthread_mutex_lock(&lock); const struct show *s = now; const enum serve_state st = s ? s->state : SERVE_IDLE; *held = 0; *live = s && s->live; snprintf(why, 24, "%s", s ? s->why : "");
    if (s) for (int k = 0; k < s->n; k++) *held += s->kept[k]->b.n;
    pthread_mutex_unlock(&lock); return st;
}
long long serve_length(long long *from, int *flow) {
    pthread_mutex_lock(&lock); const struct show *s = now; const bool on = s && s->state == SERVE_READY; long long n = 0; *from = on ? llround(s->from * 1e3) : 0; *flow = on ? s->flows : 0;
    if (on && s->count) n = llround((repack_start(s->r, s->count - 1) + repack_seconds(s->r, s->count - 1)) * 1e3);
    pthread_mutex_unlock(&lock); return n;
}
bool serve_tracks(struct repack_buf *out) {
    pthread_mutex_lock(&lock); const struct show *s = now; const bool on = s && s->state == SERVE_READY;
    if (on && s->tracks.n && (out->p = malloc(s->tracks.n))) { memcpy(out->p, s->tracks.p, s->tracks.n); out->n = out->cap = s->tracks.n; }
    const bool w = on && s->worded; pthread_mutex_unlock(&lock); return w;
}
void serve_drop(void) {
    pthread_mutex_lock(&lock); struct show *s = now; now = NULL; if (s) { atomic_store(&s->stop, true); pthread_cond_broadcast(&news); } pthread_mutex_unlock(&lock);
    if (!s) return;
    pthread_join(s->worker, NULL); pthread_mutex_lock(&lock); leave(s); pthread_mutex_unlock(&lock);
}
void serve_stop(void) {
    serve_drop(); pthread_mutex_lock(&lock); const int d = door; door = -1; pthread_mutex_unlock(&lock);
    if (d < 0) return;
    shutdown(d, SHUT_RDWR); close(d); pthread_join(porter, NULL);
}
