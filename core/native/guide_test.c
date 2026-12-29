#include "guide_store.h"

#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>
#include <zlib.h>

static int failed;
#define CHECK(x) do { if (!(x)) { failed++; printf("FAIL %s:%d %s\n", __func__, __LINE__, #x); } } while (0)

enum { NOW = 1798560000 }; /* 2026-12-29 16:00 UTC */
static char dir[256], a[300], b[300], out[300];

static void fresh(void) {
    snprintf(dir, sizeof dir, "%s/guide-test-XXXXXX", getenv("TMPDIR") ? getenv("TMPDIR") : "/tmp");
    if (!mkdtemp(dir)) abort();
    snprintf(a, sizeof a, "%s/a", dir); snprintf(b, sizeof b, "%s/b.xml.gz", dir); snprintf(out, sizeof out, "%s/guide.bin", dir);
}

static void put(const char *path, const void *d, size_t n, bool packed) {
    if (packed) { gzFile f = gzopen(path, "wb"); gzwrite(f, d, (unsigned)n); gzclose(f); }
    else { FILE *f = fopen(path, "wb"); fwrite(d, 1, n, f); fclose(f); }
}

static size_t get(const char *path, uint8_t *d, size_t cap) {
    FILE *f = fopen(path, "rb");
    if (!f) return 0;
    size_t n = fread(d, 1, cap, f);
    fclose(f);
    return n;
}

/* A guide of `n` programmes, one after the other, on its own channel. */
static char *guide(const char *id, int n, size_t *len) {
    size_t cap = 400 + (size_t)n * 300;
    char *s = malloc(cap), *p = s;
    p += snprintf(p, cap - (size_t)(p - s), "<?xml version=\"1.0\"?>\n<tv>\n<channel id=\"%s\"><display-name>%s</display-name></channel>\n", id, id);
    for (int i = 0; i < n; i++)
        p += snprintf(p, cap - (size_t)(p - s), "<programme start=\"202612291%d%d%d00\" stop=\"20261229%d%d%d00\" channel=\"%s\"><title>%s %d</title><desc>Uzun bir yaz\xC4\xB1</desc></programme>\n",
                     6 + i / 60, i / 10 % 6, i % 10, 16 + (i + 1) / 60, (i + 1) / 10 % 6, (i + 1) % 10, id, id, i);
    p += snprintf(p, cap - (size_t)(p - s), "</tv>\n");
    *len = (size_t)(p - s);
    return s;
}

static bool has(const char *w) {
    static uint8_t d[1 << 20];
    size_t n = get(out, d, sizeof d);
    return n > 32 && memmem(d, n, w, strlen(w)) != NULL;
}

static enum guide_verdict one(const char *f) { return guide_make(&f, 1, NOW, 0, out); }

static void packed_and_plain_are_the_same(void) {
    fresh();
    size_t n; char *g = guide("atv.tr", 100, &n);
    static uint8_t x[1 << 20], y[1 << 20];
    put(a, g, n, false); CHECK(one(a) == GUIDE_OK);
    size_t nx = get(out, x, sizeof x);
    put(b, g, n, true); CHECK(one(b) == GUIDE_OK);
    size_t ny = get(out, y, sizeof y);
    CHECK(nx > 1000 && nx == ny && memcmp(x, y, nx) == 0);
    /* The name says nothing: a plain file may be called .gz. */
    put(b, g, n, false); CHECK(one(b) == GUIDE_OK);
    CHECK(get(out, y, sizeof y) == nx && memcmp(x, y, nx) == 0);
    free(g);
}

static void bad_files_change_nothing(void) {
    fresh();
    size_t n; char *g = guide("atv.tr", 100, &n);
    static uint8_t x[1 << 20], y[1 << 20], z[1 << 20];
    put(a, g, n, false); CHECK(one(a) == GUIDE_OK);
    size_t nx = get(out, x, sizeof x);
    const char page[] = "<!DOCTYPE html><html><title>404</title></html>";
    put(b, page, sizeof page - 1, false); CHECK(one(b) == GUIDE_NOT_A_GUIDE);
    put(b, page, sizeof page - 1, true); CHECK(one(b) == GUIDE_NOT_A_GUIDE);
    put(b, "", 0, false); CHECK(one(b) == GUIDE_NOT_A_GUIDE);
    put(b, g, n / 2, false); CHECK(one(b) == GUIDE_CUT);
    put(b, g, n, true);
    size_t nz = get(b, z, sizeof z);
    put(b, z, nz / 2, false); CHECK(one(b) == GUIDE_CUT);
    put(b, z, nz - 4, false); CHECK(one(b) == GUIDE_CUT);
    z[nz / 2] ^= 0x55; put(b, z, nz, false); CHECK(one(b) == GUIDE_CUT);
    char none[320]; snprintf(none, sizeof none, "%s/none", dir); CHECK(one(none) == GUIDE_IO);
    /* A guide of last year. */
    const char *old = b; put(b, g, n, true); CHECK(guide_make(&old, 1, NOW + 400 * 86400ull, 0, out) == GUIDE_NOT_A_GUIDE);
    CHECK(get(out, y, sizeof y) == nx && memcmp(x, y, nx) == 0);
    free(g);
}

static void too_big(void) {
    fresh();
    gzFile f = gzopen(b, "wb1");
    static char blank[1 << 20]; memset(blank, ' ', sizeof blank);
    gzputs(f, "<tv>"); for (int i = 0; i < 101; i++) gzwrite(f, blank, sizeof blank); gzputs(f, "</tv>"); gzclose(f);
    CHECK(one(b) == GUIDE_TOO_BIG);
    CHECK(access(out, F_OK) != 0);
}

/* What is over is only kept when it is asked for. */
static void yesterday(void) {
    fresh();
    size_t n; char *g = guide("atv.tr", 50, &n); put(a, g, n, false);
    const char *f = a;
    CHECK(guide_make(&f, 1, NOW + 6 * 3600, 0, out) == GUIDE_NOT_A_GUIDE);
    CHECK(guide_make(&f, 1, NOW + 6 * 3600, 86400, out) == GUIDE_OK && has("atv.tr 7"));
    free(g);
}

static void several(void) {
    fresh();
    size_t n, m; char *g = guide("atv.tr", 50, &n), *h = guide("trt1.tr", 50, &m);
    put(a, g, n, false); put(b, h, m, true);
    const char *both[] = {a, b};
    CHECK(guide_make(both, 2, NOW, 0, out) == GUIDE_OK);
    CHECK(has("atv.tr 7") && has("trt1.tr 7"));
    put(a, g, n / 2, false);
    CHECK(guide_make(both, 2, NOW, 0, out) == GUIDE_OK);
    CHECK(!has("atv.tr 7") && has("trt1.tr 7"));
    put(b, h, m / 2, false);
    CHECK(guide_make(both, 2, NOW, 0, out) == GUIDE_CUT);
    CHECK(has("trt1.tr 7"));
    CHECK(guide_make(both, 0, NOW, 0, out) == GUIDE_NOT_A_GUIDE);
    free(g); free(h);
}

static void from_another_device(void) {
    fresh();
    size_t n; char *g = guide("atv.tr", 100, &n);
    static uint8_t x[1 << 20];
    put(a, g, n, false); CHECK(one(a) == GUIDE_OK);
    size_t nx = get(out, x, sizeof x);
    put(b, x, nx, false); unlink(out);
    CHECK(guide_take(b, out) == GUIDE_OK && has("atv.tr 7"));
    put(b, x, nx - 1, false); CHECK(guide_take(b, out) == GUIDE_CUT);
    x[nx / 2] ^= 1; put(b, x, nx, false); CHECK(guide_take(b, out) == GUIDE_CUT);
    put(b, g, n, false); CHECK(guide_take(b, out) == GUIDE_CUT);
    CHECK(has("atv.tr 7"));
    free(g);
}

int main(void) {
    packed_and_plain_are_the_same(); bad_files_change_nothing(); too_big(); several(); yesterday(); from_another_device();
    printf("guide failed %d\n", failed);
    return failed != 0;
}
