#include "guide_store.h"

#include <fcntl.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <zlib.h>

extern uint64_t liste_guide_open(uint64_t now_s);
extern void liste_guide_past(uint64_t h, uint64_t seconds);
extern uint64_t liste_guide_feed(uint64_t h, const uint8_t *d, size_t len, bool last);
extern void liste_guide_next(uint64_t h);
extern uint64_t liste_guide_take(uint64_t h, uint8_t *out, size_t cap);
extern void liste_guide_close(uint64_t h);
extern bool liste_guide_check(const uint8_t *d, size_t len);
extern int32_t blood_thread_enter(void);
extern void blood_thread_leave(void);
extern int32_t blood_last_trap_code(void);

enum { PIECE = 512 * 1024, HEAD = 64 * 1024, TAIL = 4096, SMALL_MAX = 10 * 1024 * 1024 };

/* A file whose bytes come out unpacked. zlib tells by the first bytes whether it is packed. */
struct from { gzFile f; bool packed; };

static bool open_from(struct from *x, const char *path) {
    x->f = gzopen(path, "rb");
    if (!x->f) return false;
    gzbuffer(x->f, 128 * 1024);
    x->packed = !gzdirect(x->f);
    return true;
}

/* The verdict on a file by itself: packed and plain are read to the end before anything of it is used. */
static enum guide_verdict look(const char *path, uint8_t *piece) {
    struct from x;
    if (!open_from(&x, path)) return GUIDE_IO;
    uint8_t tail[TAIL + 1];
    size_t kept = 0, all = 0;
    bool guide = false;
    enum guide_verdict v = GUIDE_OK;
    for (int n; v == GUIDE_OK;) {
        n = gzread(x.f, piece, PIECE);
        if (n < 0) { v = GUIDE_CUT; break; }
        if (n == 0) break;
        if (all == 0) guide = memmem(piece, (size_t)n < HEAD ? (size_t)n : HEAD, "<tv", 3) != NULL;
        all += (size_t)n;
        if (!guide) v = GUIDE_NOT_A_GUIDE;
        else if (all > GUIDE_MAX_BYTES) v = GUIDE_TOO_BIG;
        size_t more = (size_t)n < TAIL ? (size_t)n : TAIL;
        if (kept + more > TAIL) { memmove(tail, tail + kept + more - TAIL, TAIL - more); kept = TAIL - more; }
        memcpy(tail + kept, piece + n - more, more);
        kept += more;
    }
    if (v == GUIDE_OK && all == 0) v = GUIDE_NOT_A_GUIDE;
    /* zlib says only at the end that the file stops too early. */
    int end = gzclose_r(x.f);
    if (v == GUIDE_OK && (end != Z_OK || !memmem(tail, kept, "</tv>", 5))) v = GUIDE_CUT;
    return v;
}

/* An element that does not fit in a piece makes the room larger; the reader gives up on endless ones by itself. */
static bool pour(const char *path, uint64_t job, uint8_t **room, size_t *cap) {
    struct from x;
    if (!open_from(&x, path)) return false;
    size_t have = 0;
    bool ok = true;
    for (;;) {
        int n = gzread(x.f, *room + have, (unsigned)(*cap - have));
        if (n < 0) { ok = false; break; }
        have += (size_t)n;
        bool last = n == 0;
        if (!last && have < *cap) continue;
        size_t used = (size_t)liste_guide_feed(job, *room, have, last);
        if (blood_last_trap_code() != 0) { ok = false; break; }
        if (last) break;
        have -= used;
        memmove(*room, *room + used, have);
        if (have == *cap) {
            uint8_t *more = realloc(*room, *cap * 2);
            if (!more) { ok = false; break; }
            *room = more; *cap *= 2;
        }
    }
    gzclose_r(x.f);
    return ok;
}

static bool replace(const char *path, const uint8_t *d, size_t len) {
    char part[1024];
    int n = snprintf(part, sizeof part, "%s.part", path);
    if (n < 0 || n >= (int)sizeof part) return false;
    int fd = open(part, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
    if (fd < 0) return false;
    bool ok = true;
    for (size_t at = 0; ok && at < len;) { ssize_t k = write(fd, d + at, len - at); ok = k > 0; if (ok) at += (size_t)k; }
    ok = ok && fsync(fd) == 0;
    ok = close(fd) == 0 && ok;
    ok = ok && rename(part, path) == 0;
    if (!ok) unlink(part);
    return ok;
}

enum guide_verdict guide_make(const char *const *files, size_t n, uint64_t now_s, uint64_t past_s, const char *out) {
    size_t cap = PIECE;
    uint8_t *room = malloc(cap), *small = malloc(SMALL_MAX);
    enum guide_verdict first = GUIDE_NOT_A_GUIDE, v = GUIDE_IO;
    if (!room || !small || blood_thread_enter() != 0) { free(room); free(small); return GUIDE_IO; }
    uint64_t job = liste_guide_open(now_s);
    if (past_s && blood_last_trap_code() == 0) liste_guide_past(job, past_s);
    bool any = false, ok = blood_last_trap_code() == 0;
    for (size_t i = 0; ok && i < n; i++) {
        enum guide_verdict one = look(files[i], room);
        if (i == 0) first = one;
        if (one != GUIDE_OK) continue;
        if (any) liste_guide_next(job);
        any = true;
        ok = pour(files[i], job, &room, &cap);
    }
    if (ok && !any) v = first;
    else if (ok) {
        uint64_t len = liste_guide_take(job, small, SMALL_MAX);
        if (blood_last_trap_code() != 0) v = GUIDE_IO;
        else if (len == 0) v = GUIDE_NOT_A_GUIDE;
        else if (len > SMALL_MAX) v = GUIDE_TOO_BIG;
        else v = replace(out, small, (size_t)len) ? GUIDE_OK : GUIDE_IO;
    }
    if (job && blood_last_trap_code() == 0) liste_guide_close(job);
    blood_thread_leave();
    free(room); free(small);
    return v;
}

enum guide_verdict guide_take(const char *arrived, const char *out) {
    FILE *f = fopen(arrived, "rb");
    uint8_t *d = malloc(SMALL_MAX);
    if (!f || !d) { if (f) fclose(f); free(d); return GUIDE_IO; }
    size_t n = fread(d, 1, SMALL_MAX, f);
    fclose(f);
    enum guide_verdict v = GUIDE_IO;
    if (blood_thread_enter() == 0) {
        bool whole = liste_guide_check(d, n) && blood_last_trap_code() == 0;
        blood_thread_leave();
        v = !whole ? GUIDE_CUT : replace(out, d, n) ? GUIDE_OK : GUIDE_IO;
    }
    free(d);
    return v;
}
