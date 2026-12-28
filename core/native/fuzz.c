/* Damages a list in random ways: nothing may crash, and what is accepted must open again.
   usage: fuzz <list> <rounds> <seed>          then cuts the list at random places and counts the verdicts */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
extern uint64_t liste_index(const uint8_t *, size_t, uint8_t *, size_t);
extern uint64_t liste_count(const uint8_t *, size_t, uint64_t);
extern uint32_t liste_judge(uint64_t, const uint8_t *, size_t, uint64_t);
extern int32_t blood_thread_enter(void), blood_last_trap_code(void);
static uint64_t x; static uint64_t rnd(void) { x ^= x << 13; x ^= x >> 7; x ^= x << 17; return x; }
int main(int c, char **v) {
    if (c != 4) return 2;
    FILE *f = fopen(v[1], "rb"); fseek(f, 0, SEEK_END); size_t n = (size_t)ftell(f); rewind(f);
    uint8_t *src = malloc(n), *d = malloc(n + 1), *out = malloc(n * 4 + 4096); if (fread(src, 1, n, f) != n) return 2; fclose(f);
    x = strtoull(v[3], NULL, 10) * 2654435761u + 1; blood_thread_enter(); int bad = 0;
    static const char *bits[] = {"\"", ",", "\n", "\r", "#EXTINF", "://", "=\"", " ", "\0", "S01", "\xff", "\xc3", "(2020)", "/series/", "/movie/", "TR"};
    size_t part = n < 60000 ? n : 60000;
    for (long i = 0; i < atol(v[2]); i++) {
        size_t from = n > part ? rnd() % (n - part) : 0, len = rnd() % part + 1; memcpy(d, src + from, len);
        for (uint64_t k = rnd() % 40; k > 0; k--) {
            size_t at = rnd() % len; const char *b = bits[rnd() % 16]; size_t bl = strlen(b) ? strlen(b) : 1;
            if (rnd() % 2) d[at] = (uint8_t)rnd(); else if (at + bl <= len) memcpy(d + at, b, bl);
        }
        uint8_t *exact = malloc(len); memcpy(exact, d, len); /* so that a read past the end is noticed */
        uint64_t size = liste_index(exact, len, out, n * 4 + 4096); uint64_t got = liste_count(out, size, len); uint32_t j = liste_judge(0, out, size, len);
        if (blood_last_trap_code() != 0 || got == UINT64_MAX || j > 4) { bad++; printf("round %ld trap %d count %llu verdict %u\n", i, blood_last_trap_code(), (unsigned long long)got, j); if (bad > 5) break; }
        free(exact);
    }
    long seen[10] = {0}; uint64_t whole = liste_index(src, n, out, n * 4 + 4096); uint64_t all = liste_count(out, whole, n);
    for (int i = 0; i < 60; i++) { size_t len = n / 2 + rnd() % (n / 2); uint64_t size = liste_index(src, len, out, n * 4 + 4096); seen[liste_judge(all, out, size, len)]++; }
    printf("bad %d; 60 cuts in the second half: taken %ld asked %ld cut %ld\n", bad, seen[0], seen[1], seen[4]); return bad != 0;
}
