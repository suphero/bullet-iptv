#include "list_store.h"

#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#include <zlib.h>

extern uint64_t liste_index(const uint8_t *src, size_t len, uint8_t *out, size_t cap);
extern uint64_t liste_count(const uint8_t *index, size_t len, uint64_t source_len);
extern uint32_t liste_judge(uint64_t before, const uint8_t *index, size_t len, uint64_t source_len);
extern uint32_t liste_ends_url(const uint8_t *address, size_t len, uint8_t *out, size_t cap);
extern uint64_t liste_ends_in(const uint8_t *answer, size_t len);
extern uint32_t liste_covers_url(const uint8_t *address, size_t len, uint8_t *out, size_t cap);
extern uint64_t liste_covers(const uint8_t *answer, size_t len, uint8_t *out, size_t cap);
extern int32_t blood_thread_enter(void);
extern void blood_thread_leave(void);
extern int32_t blood_last_trap_code(void);

struct bytes { uint8_t *at; size_t len; };
/* `version` is what the app knows it by; `file` is the number of its files, which another folder may have too. */
struct list { uint32_t version, file; struct bytes source, index; uint64_t count; };

static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static struct list now, before;   /* read under the lock, changed only by the background thread */
static struct list waiting;       /* background thread only */

enum { PATH_CAP = 1024 };
static char home[PATH_CAP], waits_in[PATH_CAP]; /* the folders of `now` and of `waiting`; background thread only */

static bool path_of(char *out, const char *dir, uint32_t version, const char *ending) {
    int n = snprintf(out, PATH_CAP, "%s/list-%u.%s", dir, version, ending);
    return n > 0 && n < PATH_CAP;
}

static bool settle(int fd) {
#ifdef F_FULLFSYNC
    if (fcntl(fd, F_FULLFSYNC) == 0) return true;
#endif
    return fsync(fd) == 0;
}

static bool settle_dir(const char *dir) {
    int fd = open(dir, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return false;
    bool ok = fsync(fd) == 0 || errno == EINVAL;
    close(fd);
    return ok;
}

static bool write_all(int fd, const uint8_t *d, size_t len) {
    while (len > 0) {
        ssize_t n = write(fd, d, len > 1 << 20 ? 1 << 20 : len);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return false;
        d += n;
        len -= (size_t)n;
    }
    return true;
}

static bool write_file(const char *path, const uint8_t *d, size_t len) {
    int fd = open(path, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
    if (fd < 0) return false;
    bool ok = write_all(fd, d, len) && settle(fd);
    ok = close(fd) == 0 && ok;
    if (!ok) unlink(path);
    return ok;
}

/* An empty file maps to at == NULL. */
static bool map_file(const char *path, struct bytes *out) {
    *out = (struct bytes){0};
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return false;
    struct stat info;
    bool ok = fstat(fd, &info) == 0 && S_ISREG(info.st_mode);
    if (ok && info.st_size > 0) {
        void *p = mmap(NULL, (size_t)info.st_size, PROT_READ, MAP_PRIVATE, fd, 0);
        ok = p != MAP_FAILED;
        if (ok) *out = (struct bytes){p, (size_t)info.st_size};
    }
    close(fd);
    return ok;
}

static void unmap(struct list *l) {
    if (l->source.at) munmap(l->source.at, l->source.len);
    if (l->index.at) munmap(l->index.at, l->index.len);
    *l = (struct list){0};
}

static bool make_index(const char *path, struct bytes source) {
    if (blood_thread_enter() != 0) return false;
    static const uint8_t nothing[1];
    const uint8_t *src = source.at ? source.at : nothing;
    /* Names are stored twice and every entry takes 44 bytes and its places; a second try covers the rest. */
    size_t cap = source.len + (1 << 20);
    uint8_t *out = malloc(cap);
    uint64_t len = out ? liste_index(src, source.len, out, cap) : 0;
    bool ok = out && blood_last_trap_code() == 0;
    if (ok && len > cap) {
        free(out);
        cap = len;
        out = malloc(cap);
        len = out ? liste_index(src, source.len, out, cap) : 0;
        ok = out && blood_last_trap_code() == 0 && len <= cap;
    }
    blood_thread_leave();
    char part[PATH_CAP];
    int n = snprintf(part, sizeof part, "%s.part", path);
    ok = ok && n > 0 && n < (int)sizeof part && write_file(part, out, len) && rename(part, path) == 0;
    free(out);
    return ok;
}

static uint64_t count_of(const struct list *l) {
    if (!l->index.at || blood_thread_enter() != 0) return UINT64_MAX;
    uint64_t n = liste_count(l->index.at, l->index.len, l->source.len);
    if (blood_last_trap_code() != 0) n = UINT64_MAX;
    blood_thread_leave();
    return n;
}

/* Maps a list and its index, making the index again when it does not fit. */
static bool load(const char *dir, uint32_t version, struct list *out) {
    char m3u[PATH_CAP], idx[PATH_CAP];
    *out = (struct list){.version = version, .file = version};
    if (!path_of(m3u, dir, version, "m3u") || !path_of(idx, dir, version, "idx") || !map_file(m3u, &out->source)) return false;
    if (map_file(idx, &out->index)) out->count = count_of(out); else out->count = UINT64_MAX;
    if (out->count == UINT64_MAX) {
        if (out->index.at) munmap(out->index.at, out->index.len);
        out->index = (struct bytes){0};
        if (make_index(idx, out->source) && map_file(idx, &out->index)) out->count = count_of(out);
    }
    if (out->count != UINT64_MAX) return true;
    unmap(out);
    return false;
}

static void forget(const char *dir, uint32_t version) {
    char path[PATH_CAP];
    if (path_of(path, dir, version, "m3u")) unlink(path);
    if (path_of(path, dir, version, "idx")) unlink(path);
    if (path_of(path, dir, version, "idx.part")) unlink(path);
}

/* LIST_NONE only when there surely is no list; a file that cannot be read now may be readable later. */
static enum list_result read_current(const char *dir, uint32_t *version) {
    char path[PATH_CAP], text[16] = {0};
    if (snprintf(path, sizeof path, "%s/current", dir) >= (int)sizeof path) return LIST_IO;
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return errno == ENOENT ? LIST_NONE : LIST_IO;
    ssize_t n = read(fd, text, sizeof text - 1);
    close(fd);
    *version = n > 0 ? (uint32_t)strtoul(text, NULL, 10) : 0;
    return *version ? LIST_OK : LIST_IO;
}

/* A number no list here has had, also when the list in use could not be opened. 0: the folder cannot be read. */
static uint32_t free_version(const char *dir) {
    uint32_t most = now.version;
    DIR *d = opendir(dir);
    if (!d) return 0;
    for (struct dirent *e; (e = readdir(d));) {
        unsigned version;
        if (sscanf(e->d_name, "list-%u.", &version) == 1 && version > most) most = version;
    }
    closedir(d);
    return most + 1;
}

static void sweep(const char *dir, uint32_t keep) {
    DIR *d = opendir(dir);
    if (!d) return;
    for (struct dirent *e; (e = readdir(d));) {
        unsigned version;
        if (sscanf(e->d_name, "list-%u.", &version) == 1 && version != keep) {
            char path[PATH_CAP];
            if (snprintf(path, sizeof path, "%s/%s", dir, e->d_name) < (int)sizeof path) unlink(path);
        }
    }
    closedir(d);
}

enum list_result list_open(const char *dir) {
    list_close();
    uint32_t version = 0;
    enum list_result r = read_current(dir, &version);
    if (r == LIST_NONE) sweep(dir, 0);
    if (r != LIST_OK) return r;
    struct list l;
    if (!load(dir, version, &l)) return LIST_IO;
    sweep(dir, version);
    pthread_mutex_lock(&lock);
    now = l;
    pthread_mutex_unlock(&lock);
    snprintf(home, sizeof home, "%s", dir);
    return LIST_OK;
}

/* `current` names this list from now on. Its files must be there. */
static bool name_current(const char *dir, uint32_t version) {
    char text[16], part[PATH_CAP], path[PATH_CAP];
    int n = snprintf(text, sizeof text, "%u\n", version);
    if (snprintf(part, sizeof part, "%s/current.part", dir) >= (int)sizeof part) return false;
    snprintf(path, sizeof path, "%s/current", dir);
    /* The new files must be there for good before `current` names them. */
    if (!settle_dir(dir) || !write_file(part, (const uint8_t *)text, (size_t)n)) return false;
    if (rename(part, path) != 0) { unlink(part); return false; }
    settle_dir(dir);
    return true;
}

/* The one that was in use stays mapped until the next change. */
static void put_in_use(const char *dir, struct list l) {
    pthread_mutex_lock(&lock);
    struct list old = before;
    before = now;
    now = l;
    pthread_mutex_unlock(&lock);
    unmap(&old);
    snprintf(home, sizeof home, "%s", dir);
}

enum list_result list_use(const char *dir) {
    uint32_t version = 0;
    enum list_result r = read_current(dir, &version);
    if (r != LIST_OK) return r;
    if (now.version && strcmp(dir, home) == 0) return LIST_OK;
    list_discard(waits_in);
    struct list l;
    if (!load(dir, version, &l)) return LIST_IO;
    sweep(dir, version);
    if (l.version <= now.version) l.version = now.version + 1;
    put_in_use(dir, l);
    return LIST_OK;
}

/* Unpacks it on the way when it is packed with gzip, whatever its name says. *v is LIST_CUT when a packed one ends too early. */
static enum list_result copy_in(const char *file, const char *to, enum list_verdict *v) {
    gzFile in = gzopen(file, "rb");
    if (!in) return LIST_IO;
    gzbuffer(in, 128 * 1024);
    int out = open(to, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
    uint8_t *part = malloc(1 << 20);
    bool ok = out >= 0 && part;
    size_t sum = 0;
    while (ok) {
        int n = gzread(in, part, 1 << 20), why;
        if (n < 0) { gzerror(in, &why); if (why == Z_ERRNO) ok = false; else *v = LIST_CUT; }
        if (n <= 0) break;
        sum += (size_t)n;
        if (sum > LIST_MAX_BYTES) { *v = LIST_TOO_BIG; break; }
        ok = write_all(out, part, (size_t)n);
    }
    if (gzclose_r(in) != Z_OK && *v == LIST_TAKE) *v = LIST_CUT; /* zlib says only here that the file stops too early */
    ok = ok && (*v != LIST_TAKE || settle(out));
    if (out >= 0) ok = close(out) == 0 && ok;
    free(part);
    return ok ? LIST_OK : LIST_IO;
}

enum { ANSWER_MAX = 16 << 20 };

/* The covers for a list of this folder: from the answer, which is kept for the next time, or else those kept before. The
   caller frees them; at == NULL without any. */
static struct bytes covers_of(const char *dir, const char *answer) {
    char kept[PATH_CAP], part[PATH_CAP];
    struct bytes from = {0}, out = {0};
    if (snprintf(part, sizeof part, "%s/covers.part", dir) >= (int)sizeof part) return out;
    snprintf(kept, sizeof kept, "%s/covers", dir);
    /* A line says less than its part of the answer. */
    if (map_file(answer, &from) && from.at && from.len <= ANSWER_MAX && (out.at = malloc(from.len)) && blood_thread_enter() == 0) {
        out.len = liste_covers(from.at, from.len, out.at, from.len);
        if (blood_last_trap_code() != 0 || out.len > from.len) out.len = 0;
        blood_thread_leave();
    }
    if (from.at) munmap(from.at, from.len);
    if (out.len > 0) {
        if (write_file(part, out.at, out.len) && rename(part, kept) != 0) unlink(part);
        return out;
    }
    free(out.at);
    out = (struct bytes){0};
    if (map_file(kept, &from) && from.at) {
        if ((out.at = malloc(from.len))) { memcpy(out.at, from.at, from.len); out.len = from.len; }
        munmap(from.at, from.len);
    }
    return out;
}

/* Only behind a whole line: the end of a list tells whether something is missing. False: it was half done. */
static bool add_covers(const char *m3u, struct bytes covers) {
    if (!covers.at) return true;
    int fd = open(m3u, O_RDWR | O_CLOEXEC);
    if (fd < 0) return false;
    struct stat st;
    char last = 0;
    bool ok = fstat(fd, &st) == 0;
    if (ok && st.st_size > 0 && pread(fd, &last, 1, st.st_size - 1) == 1 && last == '\n' && (uint64_t)st.st_size + covers.len <= LIST_MAX_BYTES)
        ok = lseek(fd, 0, SEEK_END) == st.st_size && write_all(fd, covers.at, covers.len) && settle(fd);
    return close(fd) == 0 && ok;
}

static enum list_result offer(const char *dir, const char *file, const char *answer, struct list_offer *out) {
    list_discard(waits_in);
    const bool here = now.version && strcmp(dir, home) == 0;
    *out = (struct list_offer){.verdict = LIST_EMPTY, .before = here ? now.count : 0};
    uint32_t version = free_version(dir), unopened;
    if (version == 0) return LIST_IO;
    if (now.version && !here && read_current(dir, &unopened) == LIST_OK) {
        struct list last;
        if (load(dir, unopened, &last)) out->before = last.count;
        unmap(&last);
    }
    bool unknown = !now.version && read_current(dir, &unopened) != LIST_NONE;
    char m3u[PATH_CAP];
    if (!path_of(m3u, dir, version, "m3u")) return LIST_IO;
    enum list_verdict v = LIST_TAKE;
    enum list_result r = copy_in(file, m3u, &v);
    if (r != LIST_OK || v != LIST_TAKE) {
        forget(dir, version);
        out->verdict = v;
        return r;
    }
    if (answer) {
        struct bytes covers = covers_of(dir, answer);
        bool whole = add_covers(m3u, covers);
        free(covers.at);
        if (!whole) { forget(dir, version); return LIST_IO; }
    }
    struct bytes source;
    bool same = map_file(m3u, &source) && here && source.len == now.source.len
        && (source.len == 0 || memcmp(source.at, now.source.at, source.len) == 0);
    if (source.at) munmap(source.at, source.len);
    if (same) {
        forget(dir, version);
        out->verdict = LIST_SAME;
        out->now = now.count;
        return LIST_OK;
    }
    snprintf(waits_in, sizeof waits_in, "%s", dir);
    if (!load(dir, version, &waiting) || blood_thread_enter() != 0) { list_discard(dir); forget(dir, version); return LIST_IO; }
    uint32_t verdict = liste_judge(out->before, waiting.index.at, waiting.index.len, waiting.source.len);
    bool trapped = blood_last_trap_code() != 0;
    blood_thread_leave();
    if (trapped || verdict > LIST_CUT) { list_discard(dir); return LIST_IO; }
    out->verdict = verdict == LIST_TAKE && unknown ? LIST_ASK : (enum list_verdict)verdict;
    out->now = waiting.count;
    if (verdict > LIST_ASK) list_discard(dir);
    return LIST_OK;
}

enum list_result list_offer(const char *dir, const char *file, struct list_offer *out) { return offer(dir, file, NULL, out); }

enum list_result list_arrived(const char *dir, const char *file, int64_t announced, struct list_offer *out) { return list_arrived_with(dir, file, announced, NULL, out); }

enum list_result list_arrived_with(const char *dir, const char *file, int64_t announced, const char *answer, struct list_offer *out) {
    struct stat st;
    if (stat(file, &st) != 0) return LIST_IO;
    if (announced >= 0 && st.st_size != announced) {
        list_discard(dir);
        *out = (struct list_offer){.verdict = LIST_CUT, .before = now.version && strcmp(dir, home) == 0 ? now.count : 0};
        return LIST_OK;
    }
    enum list_result r = offer(dir, file, answer, out);
    if (r == LIST_OK && out->verdict == LIST_TAKE && announced < 0 && out->now * 100 < out->before * 95) out->verdict = LIST_ASK;
    return r;
}

enum list_result list_accept(const char *dir) {
    if (!waiting.version || strcmp(dir, waits_in) != 0) return LIST_NONE;
    if (!name_current(dir, waiting.file)) return LIST_IO;
    const struct list new = waiting;
    waiting = (struct list){0};
    put_in_use(dir, new);
    sweep(dir, new.file); /* the one before is still mapped */
    return LIST_OK;
}

void list_discard(const char *dir) {
    if (!waiting.version || strcmp(dir, waits_in) != 0) return;
    uint32_t version = waiting.file;
    unmap(&waiting);
    forget(dir, version);
}

uint32_t list_version(void) {
    pthread_mutex_lock(&lock);
    uint32_t v = now.version;
    pthread_mutex_unlock(&lock);
    return v;
}

/* Call with the lock held. */
static const struct list *held(uint32_t version) {
    if (version == 0) return NULL;
    return version == now.version ? &now : version == before.version ? &before : NULL;
}

const uint8_t *list_index(uint32_t version, size_t *len, uint64_t *source_len) {
    pthread_mutex_lock(&lock);
    const struct list *l = held(version);
    const uint8_t *at = l ? l->index.at : NULL;
    *len = l ? l->index.len : 0;
    *source_len = l ? l->source.len : 0;
    pthread_mutex_unlock(&lock);
    return at;
}

const uint8_t *list_bytes(uint32_t version, size_t *len) {
    pthread_mutex_lock(&lock);
    const struct list *l = held(version);
    const uint8_t *at = l ? l->source.at : NULL;
    *len = l ? l->source.len : 0;
    pthread_mutex_unlock(&lock);
    return at;
}

bool list_url(uint32_t version, uint32_t at, uint32_t len, char *out, size_t cap) {
    pthread_mutex_lock(&lock);
    const struct list *l = held(version);
    bool ok = l && len > 0 && len < cap && at <= l->source.len && len <= l->source.len - at;
    if (ok) {
        memcpy(out, l->source.at + at, len);
        out[len] = 0;
    }
    pthread_mutex_unlock(&lock);
    return ok;
}

void list_close(void) {
    pthread_mutex_lock(&lock);
    unmap(&now);
    unmap(&before);
    pthread_mutex_unlock(&lock);
    unmap(&waiting);
}

typedef uint32_t (*asks)(const uint8_t *address, size_t len, uint8_t *out, size_t cap);

static size_t url_for(asks what, const uint8_t *address, size_t len, uint8_t *out, size_t cap) {
    if (!address || blood_thread_enter() != 0) return 0;
    size_t n = what(address, len, out, cap);
    if (blood_last_trap_code() != 0 || n > cap) n = 0;
    blood_thread_leave();
    return n;
}

size_t list_ends_url(const uint8_t *address, size_t len, uint8_t *out, size_t cap) { return url_for(liste_ends_url, address, len, out, cap); }
size_t list_covers_url(const uint8_t *address, size_t len, uint8_t *out, size_t cap) { return url_for(liste_covers_url, address, len, out, cap); }

uint64_t list_ends_in(const uint8_t *answer, size_t len) {
    if (!answer || blood_thread_enter() != 0) return LIST_ENDS_ODD;
    uint64_t at = liste_ends_in(answer, len);
    if (blood_last_trap_code() != 0) at = LIST_ENDS_ODD;
    blood_thread_leave();
    return at;
}
