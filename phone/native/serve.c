#include "serve.h"
#include "repack.h"
#include "flow.h"
#include "source.h"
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

enum { FILM_AHEAD = 2, HOLD = 5, CHANNEL_HOLD = 8, MOST_AHEAD = 20, MOST_HOLD = MOST_AHEAD + 4, MOST_CALLERS = 8 };

struct piece { int i; struct repack_buf b, w; // w: its subtitles
    double seconds; int readers; bool old; };
/// One stream. Whoever still uses it counts in `users`; the last one frees it.
struct show {
    char *url, *agent, lang[8], why[24], codecs[40]; int sound, words; bool worded, channel, tv, whole, idle; int raws; /* who reads from `r` without the lock: the worker waits for them before it closes it */ struct repack_buf tracks; int number, users; atomic_bool stop; bool live, over; enum serve_state state;
    struct repack *r; struct repack_buf head, tail, mark; long long bytes; int count, want, made; double longest; struct piece *kept[MOST_HOLD]; int n, ahead; double since; /* when the first piece was there */ double from; int flows, given;
    pthread_t worker; struct show *before;
};
static const double FILM_ZERO = 5; // seconds: where the times of a film as one file begin, for none may be below zero
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER; static pthread_cond_t news = PTHREAD_COND_INITIALIZER;
static struct show *now; static int door = -1, numbers, callers; static char secret[33]; static in_addr_t guest; static pthread_t porter;
static struct { uint8_t *p; size_t n; int number; } pictures[2];

// ---- under the lock
/// Whether `r` is there. Whoever gave the lock up in between has to ask again: the worker closes it as soon as this is false. A reader is not counted
/// while it sends, for a TV that pauses takes nothing for minutes, and the line to the provider would stay open for so long.
static bool on_air(const struct show *s) { return s->state == SERVE_READY && !atomic_load(&s->stop); }
static void let_go(struct piece *p) { if (p->old && !p->readers) { free(p->b.p); free(p->w.p); free(p); } }
static void forget(struct show *s, int k) { struct piece *p = s->kept[k]; memmove(s->kept + k, s->kept + k + 1, sizeof *s->kept * (size_t)(--s->n - k)); p->old = true; let_go(p); }
static void fail(struct show *s, const char *why) { s->state = SERVE_FAILED; snprintf(s->why, sizeof s->why, "%s", why ? why : "unreachable"); }
static struct piece *find(struct show *s, int i) { for (int k = 0; k < s->n; k++) if (s->kept[k]->i == i) return s->kept[k]; return NULL; }
static double clock_now(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return (double)t.tv_sec + (double)t.tv_nsec / 1e9; }
static bool wait_a_little(void) { // under the lock; true when nothing happened for 0.4 seconds
    struct timespec t; clock_gettime(CLOCK_REALTIME, &t); t.tv_nsec += 400000000; t.tv_sec += t.tv_nsec / 1000000000; t.tv_nsec %= 1000000000;
    return pthread_cond_timedwait(&news, &lock, &t) == ETIMEDOUT;
}
static void leave(struct show *s) { if (--s->users) return; while (s->n) forget(s, 0); free(s->head.p); free(s->tail.p); free(s->mark.p); free(s->tracks.p); free(s->url); free(s->agent); free(s); }
/// The next piece worth making, or -1. A film goes a little ahead of its reader, a channel never waits.
static int next_job(const struct show *s) {
    if (s->idle) return -1;
    if (s->live) return s->over ? -1 : s->made;
    if (!s->count) return !s->over && s->made <= s->want + FILM_AHEAD + 1 ? s->made : -1; // a film without a table: only onwards
    for (int i = s->want; i <= s->want + FILM_AHEAD && i < s->count; i++) if (!find((struct show *)s, i)) return i;
    return -1;
}

// ---- the source's own thread
static void *work(void *arg) {
    struct show *s = arg;
    if (s->before) { pthread_join(s->before->worker, NULL); pthread_mutex_lock(&lock); leave(s->before); s->before = NULL; pthread_mutex_unlock(&lock); } // two sources are never open together
    char why[24] = ""; struct repack *r = atomic_load(&s->stop) ? NULL : repack_open(s->url, s->agent, (struct repack_want){s->lang, s->sound, s->words, s->channel, s->tv, 0}, &s->stop, why);
    pthread_mutex_lock(&lock);
    if (!r || repack_head(r, &s->head) != 1) { s->state = SERVE_FAILED; snprintf(s->why, sizeof s->why, "%s", *why ? why : "no_memory"); }
    else { repack_tracks(r, &s->tracks); repack_codecs(r, s->codecs); s->worded = repack_has_words(r); s->whole = s->idle = repack_whole(r); s->r = r; s->count = repack_count(r); s->bytes = (repack_bytes(r) / 188 + 1) * 188; s->live = repack_live(r); s->state = SERVE_READY; for (int i = 0; i < s->count; i++) s->longest = fmax(s->longest, repack_seconds(r, i)); }
    pthread_cond_broadcast(&news);
    while (on_air(s)) {
        const int i = next_job(s); if (i < 0) { pthread_cond_wait(&news, &lock); continue; }
        pthread_mutex_unlock(&lock);
        struct piece *p = calloc(1, sizeof *p); const int got = p ? repack_piece(r, i, &p->b, &p->seconds) : -1; if (got == 1 && s->worded) repack_words(r, i, &p->w);
        pthread_mutex_lock(&lock);
        if (got == 1) {
            p->i = i; if (!s->made) s->since = clock_now(); s->made = i + 1; if (s->live) s->longest = fmax(s->longest, p->seconds);
            const int hold = !s->live ? HOLD : s->ahead + 4 > CHANNEL_HOLD ? s->ahead + 4 : CHANNEL_HOLD; // pieces of two seconds: twice of what is wanted, for many a provider sends that much at once
            while (s->n >= hold) { int far = 0; if (!s->live) for (int k = 1; k < s->n; k++) if (abs(s->kept[k]->i - s->want) > abs(s->kept[far]->i - s->want)) far = k; forget(s, far); }
            s->kept[s->n++] = p;
        } else { if (p) { free(p->b.p); free(p); } if (got == 0 && !s->count) s->over = true; else if (!atomic_load(&s->stop)) fail(s, repack_no(r)); }
        pthread_cond_broadcast(&news);
    }
    while (s->raws) pthread_cond_wait(&news, &lock);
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
struct reader { struct show *s; int c, i, mine; size_t at; struct piece *p; bool head, begun, lost;
    const struct part *film; long long sent, due; }; // `due`: with a film as one file, so much has to be sent by now
/// A part of a film as one file: where it begins, where it ends, and the size and the length of the whole.
struct part { long long from, to, size; double length; };
static bool blank(int c, long long n);
/// Rich scenes to come may need more than their share, so a little is kept back until the end.
static long long due(const struct part *f, double at) { const long long spare = f->size / 20 < 24000000 ? f->size / 20 : 24000000; return llround((double)f->size * at / f->length) - spare - f->from; }
/// Where a channel begins on a Chromecast. It plays as soon as it has something, and many a provider sends only every eight seconds or so:
/// without some seconds in hand the picture stands whenever that takes a little longer. What is there already costs no time; the rest is waited for.
static int cushion(const struct reader *x) {
    struct show *s = x->s;
    while (on_air(s) && s->flows == x->mine && !s->over) {
        double have = 0; for (int k = 0; k < s->n; k++) have += s->kept[k]->seconds;
        if (have >= s->ahead || clock_now() >= s->since + s->ahead) break;
        wait_a_little();
    }
    return s->n ? s->kept[0]->i : x->i;
}
static int read_on(void *o, uint8_t *to, int most) {
    struct reader *x = o; struct show *s = x->s; const uint8_t *b = NULL; size_t n = 0;
    pthread_mutex_lock(&lock);
    if (!x->head) { b = s->head.p; n = s->head.n; }
    else {
        if (!x->begun) { x->begun = true; if (s->live && s->ahead) x->i = cushion(x); }
        while (!x->p && on_air(s) && s->flows == x->mine && !(s->count && x->i >= s->count) && !(s->over && x->i >= s->made)) {
            if (!s->count && s->n && x->i < s->kept[0]->i && !find(s, x->i)) x->i = s->kept[0]->i; // it was away for too long
            if (!s->live && s->want != x->i) { s->want = x->i; pthread_cond_broadcast(&news); }
            if ((x->p = find(s, x->i))) { x->p->readers++; break; }
            if (!x->film) { pthread_cond_wait(&news, &lock); continue; }
            // A TV gives up on a line that says nothing for some seconds, and a provider may take that long to go to another place.
            const bool idle = wait_a_little(); enum { SOME = 188 * 7 };
            if (idle && !(x->sent % 188) && x->film->to - x->film->from - x->sent > SOME) { pthread_mutex_unlock(&lock); const bool on = blank(x->c, SOME); x->sent += SOME; pthread_mutex_lock(&lock); if (!on) { x->lost = true; break; } }
        }
        if (x->p) { b = x->p->b.p; n = x->p->b.n; }
    }
    const int k = b ? (int)(n - x->at < (size_t)most ? n - x->at : (size_t)most) : 0; if (k) memcpy(to, b + x->at, (size_t)k);
    if (b && (x->at += (size_t)k) == n) { x->at = 0; if (!x->head) x->head = true; else { x->p->readers--; let_go(x->p); x->p = NULL; x->i++; if (x->film && x->i < s->count && on_air(s)) x->due = due(x->film, repack_start(s->r, x->i)); } }
    pthread_mutex_unlock(&lock); return k;
}
static bool write_on(void *o, const uint8_t *b, int n) {
    struct reader *x = o; const long long room = x->film ? x->film->to - x->film->from - x->sent : n; const int k = room < n ? (int)room : n;
    if (!all(x->c, b, (size_t)k) || k < n) x->lost = true; x->sent += k;
    if (!x->lost && x->film && x->sent < x->due && !(x->sent % 188)) { long long more = (x->due - x->sent) / 188 * 188; if (more > room - k) more = room - k; if (!blank(x->c, more)) x->lost = true; x->sent += more; }
    return !x->lost;
}
/// The two last lines are for TVs that are spoken to with DLNA: without a length, no other places to ask for.
#define FLOW_TOP(kind) "HTTP/1.1 200 OK\r\nContent-Type: " kind "\r\nAccess-Control-Allow-Origin: *\r\nCache-Control: no-store\r\nConnection: close\r\n" \
    "transferMode.dlna.org: Streaming\r\ncontentFeatures.dlna.org: DLNA.ORG_OP=00;DLNA.ORG_CI=1;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n\r\n"
static bool flow_begins(int c, bool ts) { const char *h = ts ? FLOW_TOP("video/mpeg") : FLOW_TOP("video/x-matroska"); return all(c, h, strlen(h)); }
/// `part`: the answer has begun, and this is the film from there on with the film's own times. Otherwise NULL.
static void serve_flow(int c, struct show *s, long long ms, bool ts, const struct part *part) { // under the lock, which it gives up meanwhile
    int i = 0; if (!s->count) { while (!s->n && !s->over && on_air(s)) pthread_cond_wait(&news, &lock); i = s->n ? s->kept[s->live && s->n > 2 ? s->n - 2 : 0]->i : 0; }
    if (!on_air(s)) { pthread_mutex_unlock(&lock); if (!part) answer(c, 503, "text/plain", "", 0); pthread_mutex_lock(&lock); return; }
    for (int k = 1; k < s->count; k++) if (fabs(repack_start(s->r, k) - ms / 1e3) < fabs(repack_start(s->r, i) - ms / 1e3)) i = k;
    s->from = s->count && !part ? repack_start(s->r, i) : 0; struct reader x = {.s = s, .c = c, .i = i, .mine = ++s->flows, .film = part}; s->idle = false; repack_turn(s->r, s->flows); pthread_cond_broadcast(&news); pthread_mutex_unlock(&lock);
    const struct timeval t = {.tv_sec = 240}; setsockopt(c, SOL_SOCKET, SO_SNDTIMEO, &t, sizeof t); // a pause holds it; the app lets go after three minutes
    if (part || flow_begins(c, ts)) flow_run(read_on, write_on, &x, ts, part ? FILM_ZERO : NAN);
    pthread_mutex_lock(&lock); if (x.p) { x.p->readers--; let_go(x.p); }
    if (part && !x.lost && s->flows == x.mine && on_air(s)) { pthread_mutex_unlock(&lock); if (!blank(c, part->to - part->from - x.sent)) x.lost = true; pthread_mutex_lock(&lock); }
    if (!x.lost && s->flows == x.mine && !atomic_load(&s->stop) && (s->count ? x.i >= s->count : s->over && x.i >= s->made)) s->given = x.mine;
}
// ---- a film as one whole file
// An old Samsung believes no length it is told. It looks at the size of a file and at the times at its beginning and its
// end, and goes to a place by asking for the bytes from there. So the film gets a size that is a little too large, every
// byte stands for a time (empty packets fill what is missing), and the end it looks at is the first piece once more with the times of the last one.
// Its last picture only begins before the end, and the TV leaves out what is less than a second: hence a little more.
enum { TAIL = 500000 };
struct copy { const uint8_t *b[2]; size_t n[2], at; int k; struct repack_buf out; };
static int read_copy(void *o, uint8_t *to, int most) {
    struct copy *x = o; while (x->k < 2 && x->at == x->n[x->k]) { x->k++; x->at = 0; } if (x->k == 2) return 0;
    const size_t left = x->n[x->k] - x->at; const int n = left < (size_t)most ? (int)left : most; memcpy(to, x->b[x->k] + x->at, (size_t)n); x->at += (size_t)n; return n;
}
static bool write_copy(void *o, const uint8_t *b, int n) {
    struct repack_buf *t = &((struct copy *)o)->out; if (t->n + (size_t)n > t->cap) { const size_t cap = t->cap * 2 + (size_t)n; uint8_t *q = realloc(t->p, cap); if (!q) return false; t->p = q; t->cap = cap; }
    memcpy(t->p + t->n, b, (size_t)n); t->n += (size_t)n; return true;
}
/// The first piece as if it began at `at`, once for each `to`.
static bool make_up(struct show *s, struct repack_buf *to, double at, bool ends) { // under the lock, which it gives up meanwhile
    if (to->n) return true;
    struct piece *p; if (!find(s, 0)) { s->want = 0; pthread_cond_broadcast(&news); }
    while (!(p = find(s, 0)) && on_air(s)) pthread_cond_wait(&news, &lock);
    if (!p) return false;
    p->readers++; pthread_mutex_unlock(&lock); struct copy x = {.b = {s->head.p, p->b.p}, .n = {s->head.n, p->b.n}}; const bool ok = flow_run(read_copy, write_copy, &x, true, FILM_ZERO + at + (ends ? 0.1 - p->seconds : 0)); pthread_mutex_lock(&lock);
    p->readers--; let_go(p); if (ok && x.out.n && !to->n) *to = x.out; else free(x.out.p);
    return to->n;
}
static void empties(uint8_t *p, size_t n) { // the rest of a broadcast's packet, and whole ones that say nothing: every player leaves them out
    memset(p, 0xFF, n); for (long long i = (long long)(n % 188) - 188; i < (long long)n; i += 188) { if (i >= 0) p[i] = 0x47; if (i >= -1) p[i + 1] = 0x1F; if (i >= -3) p[i + 3] = 0x10; }
}
static bool blank(int c, long long n) {
    enum { MANY = 188 * 300 }; uint8_t p[MANY]; empties(p, MANY);
    while (n > 0) { const int k = (int)((n - 1) % MANY + 1); if (!all(c, p + MANY - k, (size_t)k)) return false; n -= k; } return true;
}
/// Which bytes of a file are asked for. False when it is all of them.
static bool wanted(const char *range, long long size, long long *a, long long *z) {
    *a = 0; *z = size - 1; long long last; if (range && sscanf(range, " bytes=-%lld", &last) == 1) { *a = last <= 0 ? size : last < size ? size - last : 0; return true; } // the last so many
    const int got = range ? sscanf(range, " bytes=%lld-%lld", a, z) : 0; if (got < 2 || *z >= size) *z = size - 1;
    return got > 0;
}
static bool file_begins(int c, const char *kind, bool part, long long a, long long z, long long size) {
    char h[700], where[96] = ""; if (part) snprintf(where, sizeof where, "Content-Range: bytes %lld-%lld/%lld\r\n", a, z, size);
    const int k = snprintf(h, sizeof h, "HTTP/1.1 %s\r\nContent-Type: %s\r\nContent-Length: %lld\r\n%sAccept-Ranges: bytes\r\nCache-Control: no-store\r\nConnection: close\r\n"
        "transferMode.dlna.org: Streaming\r\ncontentFeatures.dlna.org: DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n\r\n", part ? "206 Partial Content" : "200 OK", kind, z - a + 1, where);
    return all(c, h, (size_t)k);
}
static bool gone(int c) { uint8_t b; const ssize_t r = recv(c, &b, 1, MSG_PEEK | MSG_DONTWAIT); return !r || (r < 0 && errno != EAGAIN && errno != EWOULDBLOCK && errno != EINTR); }
/// The film as it is. What is kept of it goes to anybody; the line to the provider belongs to the latest who needs it.
static void serve_whole(int c, struct show *s, const char *range, bool asks) { // under the lock, which it gives up meanwhile
    enum { SOME = 1 << 16 }; size_t held = 0; const long long size = repack_size(s->r); long long a, z; const bool part = wanted(range, size, &a, &z);
    pthread_mutex_unlock(&lock); if (a < 0 || a > z) answer(c, 416, "text/plain", "", 0);
    uint8_t *b = NULL; bool on = a >= 0 && a <= z && file_begins(c, "video/x-mkv", part, a, z, size) && !asks && (b = malloc(2 * SOME));
    const struct timeval t = {.tv_sec = 240}; setsockopt(c, SOL_SOCKET, SO_SNDTIMEO, &t, sizeof t); // as in serve_flow
    int mine = 0; struct source_tries tries = {0}; pthread_mutex_lock(&lock);
    while (on && a <= z && on_air(s) && (!mine || s->flows == mine)) {
        s->raws++; pthread_mutex_unlock(&lock); const int n = repack_read(s->r, mine ? mine : -2, a, b + held, z - a + 1 < SOME ? (int)(z - a + 1) : SOME);
        size_t ready = 0; if (n > 0) { a += n; held += (size_t)n; ready = repack_clean(s->r, b, held, a > z); }
        pthread_mutex_lock(&lock); s->raws--; pthread_cond_broadcast(&news);
        if (n > 0) { tries.n = 0; pthread_mutex_unlock(&lock); on = all(c, b, ready); memmove(b, b + ready, held -= ready); pthread_mutex_lock(&lock); continue; }
        if (!mine) { mine = ++s->flows; s->from = 0; repack_turn(s->r, mine); pthread_cond_broadcast(&news); continue; }
        const char *no; if (s->flows == mine && on_air(s) && (no = repack_no(s->r))) { fail(s, no); pthread_cond_broadcast(&news); break; }
        const double wait = source_again(&tries, clock_now()); if (wait < 0) break;
        struct timespec end; clock_gettime(CLOCK_REALTIME, &end); end.tv_sec += (time_t)wait; while (s->flows == mine && !atomic_load(&s->stop) && !gone(c) && pthread_cond_timedwait(&news, &lock, &end) != ETIMEDOUT) {} // the provider is not asked again at once
        on = !gone(c);
    }
    if (mine && on && a > z && z == size - 1 && s->flows == mine) s->given = mine;
    free(b);
}
static void serve_film(int c, struct show *s, const char *range, bool asks) { // under the lock, which it gives up meanwhile
    const long long size = s->bytes; long long a, z; const bool part = wanted(range, size, &a, &z); const double length = repack_start(s->r, s->count - 1) + repack_seconds(s->r, s->count - 1);
    if (a < 0 || a > z) { pthread_mutex_unlock(&lock); answer(c, 416, "text/plain", "", 0); pthread_mutex_lock(&lock); return; }
    s->idle = false;
    const bool end = !asks && a > 0 && size - a <= TAIL && make_up(s, &s->tail, length, true);
    const bool looks = !asks && llabs(a - size / 10 * 9) < 400 && make_up(s, &s->mark, length * 0.9, false); // before it goes anywhere it looks at the times there
    long long room = z - a + 1; const size_t odd = (size_t)((188 - a % 188) % 188);
    pthread_mutex_unlock(&lock); bool on = file_begins(c, "video/mpeg", part, a, z, size) && !asks; pthread_mutex_lock(&lock); if (!on) return;
    if (end) { // nothing changes a tail once it is made
        pthread_mutex_unlock(&lock); const size_t rest = (size_t)(size - a), have = s->tail.n < rest ? s->tail.n : rest;
        uint8_t *b = malloc(rest); if (b) { empties(b, rest); memcpy(b + rest - have, s->tail.p + s->tail.n - have, have); all(c, b, (size_t)room); } free(b); // it may be asked for only a part of it
        pthread_mutex_lock(&lock); return;
    }
    long long first = (long long)odd < room ? (long long)odd : room; pthread_mutex_unlock(&lock); on = blank(c, first); pthread_mutex_lock(&lock); room -= first;
    if (on && looks && !end) {
        const long long most = (long long)(s->mark.n < TAIL ? s->mark.n / 188 * 188 : TAIL / 188 * 188), n = most < room ? most : room; pthread_mutex_unlock(&lock); on = all(c, s->mark.p, (size_t)n);
        for (int k = 0; on && k < 20; k++) if (gone(c)) on = false; else usleep(50000); // it has seen enough
        pthread_mutex_lock(&lock); room -= n; first += n;
    }
    const struct part f = {.from = a + first, .to = z + 1, .size = size, .length = length};
    if (on && room > 0) serve_flow(c, s, llround((double)a / (double)size * length * 1e3), true, &f);
}
/// `asks`: only what an answer would begin with is wanted (HEAD). It must not count as a reader.
static void serve_one(int c, const char *path, bool asks, const char *range) {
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
    long long ms; int i, code = on_air(s) ? 200 : 503; struct repack_buf t = {0}; struct piece *p = NULL; const char *kind = "video/mp4";
    char tail[4]; if (code == 200 && sscanf(name, "%lld.%3s%n", &ms, tail, &used) == 2 && !name[used] && ms >= 0 && (!strcmp(tail, "mkv") || !strcmp(tail, "ts"))) {
        const bool ts = *tail == 't'; if (!asks) serve_flow(c, s, ms, ts, NULL);
        leave(s); pthread_mutex_unlock(&lock); if (asks) flow_begins(c, ts); return;
    }
    if (code == 200 && s->whole && !strcmp(name, "film.mkv")) { serve_whole(c, s, range, asks); leave(s); pthread_mutex_unlock(&lock); return; }
    if (code == 200 && s->count && !strcmp(name, "film.ts")) { serve_film(c, s, range, asks); leave(s); pthread_mutex_unlock(&lock); return; }
    if (asks) { leave(s); pthread_mutex_unlock(&lock); answer(c, 404, "text/plain", "", 0); return; }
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
    b[n] = 0; char path[128]; const char *range = strcasestr(b, "\r\nRange:"); if (range) range += 8;
    if (sscanf(b, "GET %127s", path) == 1) serve_one(c, path, false, range); else if (sscanf(b, "HEAD %127s", path) == 1) serve_one(c, path, true, range); else if (!strncmp(b, "OPTIONS", 7)) answer(c, 200, "text/plain", "", 0);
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
    s->url = strdup(url); s->agent = strdup(agent); snprintf(s->lang, sizeof s->lang, "%s", want.lang); s->sound = want.sound; s->words = want.words; s->channel = want.live; s->tv = want.tv; s->ahead = want.ahead < 0 ? 0 : want.ahead > MOST_AHEAD ? MOST_AHEAD : want.ahead; s->state = SERVE_OPENING; s->users = 1;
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
int serve_given(void) { pthread_mutex_lock(&lock); const int n = now && now->state == SERVE_READY ? now->given : 0; pthread_mutex_unlock(&lock); return n; }
bool serve_tracks(struct repack_buf *out) {
    pthread_mutex_lock(&lock); const struct show *s = now; const bool on = s && s->state == SERVE_READY;
    if (on && s->tracks.n && (out->p = malloc(s->tracks.n))) { memcpy(out->p, s->tracks.p, s->tracks.n); out->n = out->cap = s->tracks.n; }
    const bool w = on && (s->worded || s->whole); pthread_mutex_unlock(&lock); return w;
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
