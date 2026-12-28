#include "castwire.h"
#include <string.h>

enum { BIGGEST = 65536 };

static size_t size_len(size_t n) { size_t k = 1; while (n >>= 7) k++; return k; }
static uint8_t *put_size(uint8_t *p, size_t n) { for (; n > 127; n >>= 7) *p++ = (uint8_t)(n | 128); *p++ = (uint8_t)n; return p; }
static uint8_t *put_text(uint8_t *p, int field, const char *s, size_t n) { *p++ = (uint8_t)(field << 3 | 2); p = put_size(p, n); memcpy(p, s, n); return p + n; }

size_t cast_pack(const char *ns, const char *dst, const char *json, uint8_t *out, size_t cap) {
    static const char me[] = "sender-0";
    const size_t a = sizeof me - 1, b = strlen(dst), c = strlen(ns), d = strlen(json);
    const size_t body = 2 + 1 + size_len(a) + a + 1 + size_len(b) + b + 1 + size_len(c) + c + 2 + 1 + size_len(d) + d;
    if (body > BIGGEST || cap < body + 4) return 0;
    uint8_t *p = out;
    for (int i = 24; i >= 0; i -= 8) *p++ = (uint8_t)(body >> i);
    *p++ = 1 << 3; *p++ = 0; // version
    p = put_text(p, 2, me, a); p = put_text(p, 3, dst, b); p = put_text(p, 4, ns, c);
    *p++ = 5 << 3; *p++ = 0; // the body is text
    p = put_text(p, 6, json, d);
    return (size_t)(p - out);
}

static int get_size(const uint8_t **p, const uint8_t *end, uint64_t *n) {
    *n = 0;
    for (int s = 0; s < 64 && *p < end; s += 7) { const uint8_t b = *(*p)++; *n |= (uint64_t)(b & 127) << s; if (b < 128) return 1; }
    return 0;
}

int cast_unpack(const uint8_t *in, size_t n, struct cast_msg *m, size_t *used) {
    if (n < 4) return 0;
    const size_t len = (size_t)in[0] << 24 | (size_t)in[1] << 16 | (size_t)in[2] << 8 | in[3];
    if (len > BIGGEST) return -1;
    if (n < len + 4) return 0;
    memset(m, 0, sizeof *m); *used = len + 4;
    const uint8_t *p = in + 4, *end = p + len;
    while (p < end) {
        uint64_t key, v;
        if (!get_size(&p, end, &key) || !get_size(&p, end, &v)) return -1;
        if ((key & 7) == 0) continue;
        if ((key & 7) != 2 || v > (uint64_t)(end - p)) return -1;
        const char *s = (const char *)p; p += v;
        switch (key >> 3) {
        case 2: m->src = s; m->src_len = v; break;
        case 4: m->ns = s; m->ns_len = v; break;
        case 6: m->body = s; m->body_len = v; break;
        }
    }
    return 1;
}
