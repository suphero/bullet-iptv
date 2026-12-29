#include "source.h"
#include <libavutil/dict.h>
#include <libavutil/error.h>
#include <libavutil/mem.h>
#include <libavutil/opt.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

enum { HEAD = 4 << 20, TAIL = 2 << 20, NEAR = 512 << 10, SOME = 64 << 10 }; // NEAR: read over, which is cheaper than a new line
#define PATIENCE 40.0 // seconds a film waits for a line that is gone
#define STEADY 20.0   // a channel's line that held for so long was a good one: its next break is a first one again
static const double BREAKS[] = {0.5, 2, 4, 8}; // seconds before a channel is called again; a provider must not be pestered

struct kept { int64_t from; uint8_t *p; size_t n, cap; };
struct source {
    struct address *to; char *agent, *moved, *cookies; const atomic_bool *stop; bool web; int64_t size;
    pthread_mutex_t line; AVIOContext *in; int64_t pos; int mine; atomic_int no; // under `line`; `no` is read without it
    atomic_int turn; pthread_mutex_t lock; struct kept head, tail; // under `lock`, which is never held for long
    int64_t place; // the demuxer's own
};

static int gives_up(void *o) { const struct source *s = o; return (s->stop && atomic_load(s->stop)) || (s->mine != SOURCE_ANY && s->mine != atomic_load(&s->turn)); }
static bool put(struct kept *k, const uint8_t *b, size_t n, size_t most) {
    if (n > most - k->n) n = most - k->n;
    if (k->n + n > k->cap) { size_t c = (k->n + n) * 2; if (c > most) c = most; uint8_t *q = realloc(k->p, c); if (!q) return false; k->p = q; k->cap = c; }
    memcpy(k->p + k->n, b, n); k->n += n; return true;
}
static void keep(struct source *s, int64_t at, const uint8_t *b, size_t n) {
    pthread_mutex_lock(&s->lock); struct kept *h = &s->head, *t = &s->tail;
    if (at <= (int64_t)h->n && at + (int64_t)n > (int64_t)h->n) { const size_t had = (size_t)((int64_t)h->n - at); put(h, b + had, n - had, HEAD); }
    if (s->size && at >= s->size - TAIL) {
        if (t->n && at < t->from) t->n = 0;
        if (!t->n) t->from = at;
        if (at == t->from + (int64_t)t->n) put(t, b, n, TAIL);
    }
    pthread_mutex_unlock(&s->lock);
}
static int from_kept(struct source *s, int64_t at, uint8_t *to, int most) {
    int n = 0; pthread_mutex_lock(&s->lock);
    for (int i = 0; i < 2 && !n; i++) {
        const struct kept *k = i ? &s->tail : &s->head; if (at < k->from || at >= k->from + (int64_t)k->n) continue;
        const int64_t have = k->from + (int64_t)k->n - at; n = have < most ? (int)have : most; memcpy(to, k->p + (at - k->from), (size_t)n);
    }
    pthread_mutex_unlock(&s->lock); return n;
}
static void take(AVIOContext *in, const char *name, char **to) { uint8_t *v = NULL; if (av_opt_get(in, name, AV_OPT_SEARCH_CHILDREN, &v) >= 0 && v && *v) { free(*to); *to = strdup((char *)v); } av_free(v); }
bool source_refusal(int e) { return e == AVERROR_HTTP_BAD_REQUEST || e == AVERROR_HTTP_UNAUTHORIZED || e == AVERROR_HTTP_FORBIDDEN || e == AVERROR_HTTP_NOT_FOUND || e == AVERROR_HTTP_TOO_MANY_REQUESTS || e == AVERROR_HTTP_OTHER_4XX; }
int source_no(const struct source *s) { return atomic_load(&s->no); }
double source_again(struct source_tries *t, double now) {
    if (!t->live) { if (!t->n++) t->since = now; else if (now - t->since > PATIENCE) return -1; return t->n < 5 ? t->n : 5; }
    if (now > t->joined + STEADY) t->n = 0;
    if (t->n == sizeof BREAKS / sizeof *BREAKS) return -1;
    if (t->calls[0] && now < t->calls[0] + TRIES_SPAN) { t->spent = true; return -1; } // the oldest of the last ones
    memmove(t->calls, t->calls + 1, sizeof t->calls - sizeof *t->calls); t->calls[SOURCE_CALLS - 1] = now; return BREAKS[t->n++];
}
bool source_options(AVDictionary **o, const struct address *to, const char *agent) {
    const char *named = address_says(to, "User-Agent"); size_t n = 1; for (int i = 0; i < to->n; i++) n += strlen(to->said[i].name) + strlen(to->said[i].value) + 4;
    char *all = malloc(n), *p = all; if (!all) return false;
    *p = 0; for (int i = 0; i < to->n; i++) if (to->said[i].value != named) p += snprintf(p, n - (size_t)(p - all), "%s: %s\r\n", to->said[i].name, to->said[i].value);
    if (*all) av_dict_set(o, "headers", all, 0); // they go along to the pieces of a list too
    free(all); av_dict_set(o, "user_agent", named ? named : agent, 0); av_dict_set(o, "rw_timeout", "10000000", 0);
    av_dict_set(o, "tls_verify", "0", 0); // no list of trusted authorities is within reach here; the player on the phone does not check either
    return true;
}
/// Under `line`.
static int dial(struct source *s, int64_t at) {
    if (s->no) return s->no;
    if (!s->web && s->in) { const int64_t e = avio_seek(s->in, at, SEEK_SET); s->pos = at; return e < 0 ? (int)e : 0; }
    avio_closep(&s->in); // first, for the subscription allows one
    AVDictionary *o = NULL; const AVIOInterruptCB cb = {gives_up, s};
    if (s->web) {
        if (!source_options(&o, s->to, s->agent)) return AVERROR(ENOMEM);
        if (at) av_dict_set_int(&o, "offset", at, 0);
        if (s->cookies) av_dict_set(&o, "cookies", s->cookies, 0);
    }
    int e = avio_open2(&s->in, s->moved ? s->moved : s->to->url, AVIO_FLAG_READ, &cb, &o); av_dict_free(&o);
    if (e < 0) { // where it was sent to may be good for a while only: a no from there is not the provider's own yet
        s->in = NULL; const bool sent = s->moved && strcmp(s->moved, s->to->url); if (gives_up(s)) return e;
        if (source_refusal(e) && !sent) s->no = e;
        free(s->moved); s->moved = NULL; return e;
    }
    if (s->web) { take(s->in, "location", &s->moved); take(s->in, "cookies", &s->cookies); }
    else if (at && (e = (int)(avio_seek(s->in, at, SEEK_SET) < 0 ? AVERROR(EIO) : 0)) < 0) return e;
    s->pos = at; return 0;
}
/// Under `line`: from where the line is.
static int more(struct source *s, uint8_t *to, int most) {
    const int n = avio_read_partial(s->in, to, most); if (n > 0) { keep(s, s->pos, to, (size_t)n); s->pos += n; return n; }
    if (s->web || n != AVERROR_EOF) avio_closep(&s->in);
    return s->size && s->pos < s->size && (!n || n == AVERROR_EOF) ? AVERROR(EIO) : n ? n : AVERROR_EOF; // cut off is not the end
}
int source_read(struct source *s, int turn, int64_t at, uint8_t *to, int most) {
    if (s->size && at >= s->size) return AVERROR_EOF;
    int n = from_kept(s, at, to, most); if (n || turn == SOURCE_KEPT) return n;
    pthread_mutex_lock(&s->line); s->mine = turn;
    if (gives_up(s)) { pthread_mutex_unlock(&s->line); return AVERROR_EXIT; }
    if (s->in && s->web && at > s->pos && at - s->pos <= NEAR) while (s->in && s->pos < at) if (more(s, to, at - s->pos < most ? (int)(at - s->pos) : most) < 0) break;
    if (!s->in || s->pos != at) n = !s->size && at ? AVERROR(ENOSYS) : dial(s, at);
    if (n >= 0) n = more(s, to, most);
    pthread_mutex_unlock(&s->line); return n;
}
void source_turn(struct source *s, int turn) { atomic_store(&s->turn, turn); }
int64_t source_size(const struct source *s) { return s->size; }
void source_finish(struct source *s) {
    uint8_t *b = malloc(SOME); pthread_mutex_lock(&s->line); s->mine = SOURCE_ANY;
    if (b && s->in && s->size && s->pos >= s->size - TAIL) while (s->in && s->pos < s->size && more(s, b, SOME) > 0) {}
    pthread_mutex_unlock(&s->line); free(b);
}
struct source *source_open(const char *text, const char *agent, const atomic_bool *stop, int *error) {
    struct source *s = calloc(1, sizeof *s); *error = AVERROR(ENOMEM); if (!s) return NULL;
    s->to = address_of(text); s->agent = strdup(agent); s->stop = stop; s->web = s->to && (!strncasecmp(s->to->url, "http://", 7) || !strncasecmp(s->to->url, "https://", 8)); s->mine = SOURCE_ANY;
    pthread_mutex_init(&s->line, NULL); pthread_mutex_init(&s->lock, NULL);
    if (!s->to || !s->agent || (*error = dial(s, 0)) < 0) { source_close(s); return NULL; }
    const int64_t all = avio_size(s->in); if (all > 0 && s->in->seekable & AVIO_SEEKABLE_NORMAL) s->size = all;
    return s;
}
void source_close(struct source *s) {
    if (!s) return;
    avio_closep(&s->in); pthread_mutex_destroy(&s->line); pthread_mutex_destroy(&s->lock);
    free(s->head.p); free(s->tail.p); free(s->to); free(s->agent); free(s->moved); free(s->cookies); free(s);
}
static int io_read(void *o, uint8_t *to, int most) { struct source *s = o; const int n = source_read(s, SOURCE_ANY, s->place, to, most); if (n > 0) s->place += n; return n; }
static int64_t io_seek(void *o, int64_t to, int whence) {
    struct source *s = o; whence &= ~AVSEEK_FORCE; if (whence == AVSEEK_SIZE) return s->size;
    if (whence == SEEK_CUR) to += s->place; else if (whence == SEEK_END) to += s->size; else if (whence != SEEK_SET) return AVERROR(EINVAL);
    return to < 0 ? AVERROR(EINVAL) : (s->place = to);
}
AVIOContext *source_avio(struct source *s) {
    uint8_t *b = av_malloc(SOME); AVIOContext *io = b ? avio_alloc_context(b, SOME, 0, s, io_read, NULL, s->size ? io_seek : NULL) : NULL;
    if (!io) av_free(b); s->place = 0; return io;
}
void source_avio_free(AVIOContext **io) { if (*io) av_freep(&(*io)->buffer); avio_context_free(io); }
