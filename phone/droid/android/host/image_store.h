#pragma once

#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include "../../ui_host_abi.h"

// The activity owns the pixels, not the swapchain. Only its event thread accesses
// this table. Bound both the number of IDs and the packed copy per frame slot.
#define ANDROID_IMAGE_SLOTS UI_MAX_IMAGES
#define ANDROID_IMAGE_BYTES (16u * 1024u * 1024u)

typedef struct AndroidImage {
    uint8_t *rgba;
    uint32_t width, height;
    uint32_t offset; // IPTV: its place among all pixels; stays while it is here
    uint64_t serial; // another one for other pixels
} AndroidImage;

typedef struct AndroidImages {
    AndroidImage slots[ANDROID_IMAGE_SLOTS];
    uint32_t bytes;
    uint32_t end; // no picture lies beyond
    uint64_t generation;
} AndroidImages;

static inline uint32_t android_image_bytes(AndroidImage image) {
    return image.width * image.height * 4u;
}

// IPTV: the first gap of `len` bytes, not counting slot `skip`. ANDROID_IMAGE_BYTES when there is none.
static inline uint32_t android_image_gap(const AndroidImages *images, uint32_t len, uint32_t skip) {
    uint32_t best = ANDROID_IMAGE_BYTES;
    for (uint32_t k = 0; k <= ANDROID_IMAGE_SLOTS; k++) {
        uint32_t at = 0;
        if (k) {
            AndroidImage a = images->slots[k - 1];
            if (!a.rgba || k - 1 == skip) continue;
            at = a.offset + android_image_bytes(a);
        }
        if (at >= best || len > ANDROID_IMAGE_BYTES - at) continue;
        bool free = true;
        for (uint32_t i = 0; free && i < ANDROID_IMAGE_SLOTS; i++) {
            AndroidImage b = images->slots[i];
            free = !b.rgba || i == skip || at >= b.offset + android_image_bytes(b) || b.offset >= at + len;
        }
        if (free) best = at;
    }
    return best;
}

static inline void android_image_extent(AndroidImages *images) {
    images->end = 0;
    for (uint32_t i = 0; i < ANDROID_IMAGE_SLOTS; i++) {
        AndroidImage a = images->slots[i];
        if (a.rgba && a.offset + android_image_bytes(a) > images->end) images->end = a.offset + android_image_bytes(a);
    }
}

static inline uint32_t android_image_put(AndroidImages *images, uint64_t id,
    const uint8_t *rgba, uint64_t len, uint64_t w, uint64_t h) {
    if (!rgba || !w || !h || w > 16384 || h > 16384 || len != w * h * 4 || id > ANDROID_IMAGE_SLOTS) return 0;
    if (!id) {
        for (id = 1; id <= ANDROID_IMAGE_SLOTS; id++) {
            if (!images->slots[id - 1].rgba) break;
        }
        if (id > ANDROID_IMAGE_SLOTS) return 0;
    } else if (!images->slots[id - 1].rgba) return 0;
    AndroidImage *slot = &images->slots[id - 1];
    uint32_t other = images->bytes - android_image_bytes(*slot);
    if (len > ANDROID_IMAGE_BYTES - other) return 0;
    uint32_t at = android_image_gap(images, (uint32_t)len, (uint32_t)id - 1);
    if (at == ANDROID_IMAGE_BYTES) return 0;
    uint8_t *copy = malloc(len);
    if (!copy) return 0;
    memcpy(copy, rgba, len);
    free(slot->rgba);
    *slot = (AndroidImage){ copy, (uint32_t)w, (uint32_t)h, at, ++images->generation };
    images->bytes = other + (uint32_t)len;
    android_image_extent(images);
    return (uint32_t)id;
}

static inline uint64_t android_image_release(AndroidImages *images, uint64_t id) {
    if (!id || id > ANDROID_IMAGE_SLOTS) return 0;
    AndroidImage *slot = &images->slots[id - 1];
    if (!slot->rgba) return 0;
    images->bytes -= android_image_bytes(*slot);
    free(slot->rgba);
    *slot = (AndroidImage){0};
    android_image_extent(images);
    images->generation++;
    return 1;
}
