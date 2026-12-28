#include "castwire.h"
#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static void packs_a_known_connect_message(void) {
    uint8_t out[256]; const char *ns = "urn:x-cast:com.google.cast.tp.connection", *body = "{\"type\":\"CONNECT\"}";
    size_t n = cast_pack(ns, "receiver-0", body, out, sizeof out);
    // length, version 0, "sender-0", "receiver-0", the name space, text, the body
    const uint8_t head[] = {0,0,0,88, 8,0, 0x12,8,'s','e','n','d','e','r','-','0', 0x1a,10,'r','e','c','e','i','v','e','r','-','0', 0x22,40};
    assert(n == 92 && !memcmp(out, head, sizeof head));
    assert(!memcmp(out + sizeof head, ns, 40) && out[sizeof head + 40] == 0x28 && out[sizeof head + 41] == 0 && out[sizeof head + 42] == 0x32 && out[sizeof head + 43] == 18 && !memcmp(out + sizeof head + 44, body, 18));
}
static void reads_back_what_it_wrote(void) {
    char body[3000]; memset(body, 'x', sizeof body); body[sizeof body - 1] = 0; uint8_t out[4000]; struct cast_msg m;
    size_t n = cast_pack("ns", "web-5", body, out, sizeof out); size_t used = 0;
    assert(cast_unpack(out, n, &m, &used) == 1 && used == n && m.ns_len == 2 && !memcmp(m.ns, "ns", 2) && m.src_len == 8 && m.body_len == sizeof body - 1);
}
static void asks_for_more_on_half_a_frame(void) {
    uint8_t out[256]; struct cast_msg m; size_t used, n = cast_pack("ns", "a", "{}", out, sizeof out);
    for (size_t i = 0; i < n; i++) assert(cast_unpack(out, i, &m, &used) == 0);
}
static void refuses_a_frame_over_64_kb(void) { uint8_t b[8] = {0,1,0,1}; struct cast_msg m; size_t used; assert(cast_unpack(b, 8, &m, &used) == -1); }
static void writes_nothing_when_there_is_no_room(void) { uint8_t out[20]; assert(cast_pack("urn:x", "receiver-0", "{}", out, sizeof out) == 0); }
static void survives_random_bytes(void) {
    srand(7); for (int r = 0; r < 100000; r++) {
        size_t n = 4 + rand() % 60; uint8_t *b = malloc(n); for (size_t i = 0; i < n; i++) b[i] = rand(); b[0] = b[1] = b[2] = 0; b[3] = n - 4;
        struct cast_msg m; size_t used; if (cast_unpack(b, n, &m, &used) == 1) { volatile unsigned x = 0; for (size_t i = 0; i < m.body_len; i++) x += m.body[i]; for (size_t i = 0; i < m.ns_len; i++) x += m.ns[i]; }
        free(b);
    }
}
int main(void) { packs_a_known_connect_message(); reads_back_what_it_wrote(); asks_for_more_on_half_a_frame(); refuses_a_frame_over_64_kb(); writes_nothing_when_there_is_no_room(); survives_random_bytes(); puts("castwire: 6 ok"); }
