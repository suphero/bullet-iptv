// The places of pictures in the store: clang -fsanitize=address,undefined image_store_test.c && ./a.out
#include "../android/host/image_store.h"
#include <assert.h>
#include <stdio.h>

static AndroidImages s;
static uint8_t area[ANDROID_IMAGE_BYTES];   // what a frame's memory holds
static uint64_t had[ANDROID_IMAGE_SLOTS];

/// As the renderer does: copies only what is new, and returns how much that was.
static uint32_t bring(void) {
    uint32_t n = 0;
    for (uint32_t i = 0; i < ANDROID_IMAGE_SLOTS; i++) {
        AndroidImage m = s.slots[i];
        if (!m.rgba || had[i] == m.serial) continue;
        memcpy(area + m.offset, m.rgba, android_image_bytes(m)); had[i] = m.serial; n += android_image_bytes(m);
    }
    return n;
}

static void look(void) {
    for (uint32_t i = 0; i < ANDROID_IMAGE_SLOTS; i++) {
        AndroidImage m = s.slots[i];
        if (!m.rgba) continue;
        assert(m.offset % 4 == 0 && m.offset + android_image_bytes(m) <= s.end && s.end <= ANDROID_IMAGE_BYTES);
        assert(!memcmp(area + m.offset, m.rgba, android_image_bytes(m)));
    }
}

int main(void) {
    static uint8_t px[216 * 324 * 4];
    uint32_t w[] = {216, 192, 240}, h[] = {324, 120, 135}, ids[4000], n = 0, refused = 0;
    srand(7);
    for (int round = 0; round < 6000; round++) {
        int k = rand() % 3; uint32_t len = w[k] * h[k] * 4;
        memset(px, round, len);
        uint32_t id = android_image_put(&s, 0, px, len, w[k], h[k]);
        if (id) { ids[n++] = id; assert(bring() == len); }
        else { refused++; for (int i = 0; i < 8 && n; i++) { uint32_t at = rand() % n; assert(android_image_release(&s, ids[at])); ids[at] = ids[--n]; } }
        if (round % 50 == 0) look();
    }
    assert(n > 40 && refused > 0);
    // Replacing one in its place, larger and smaller.
    memset(px, 9, sizeof px);
    while (!android_image_put(&s, ids[0], px, 216 * 324 * 4, 216, 324)) { assert(n > 1); android_image_release(&s, ids[--n]); }
    bring(); look();
    puts("image store ok");
}
