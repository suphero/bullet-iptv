#pragma once
/// The list part written in Blood (tv/lib.blood). One thread at a time.
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include "../../core/native/guide_store.h"
uint64_t tv_open(void);
uint32_t tv_feed(uint64_t h, const uint8_t *d, size_t n, bool last);
bool tv_house(uint64_t h, const uint8_t *text, size_t n);
uint32_t tv_ask(uint64_t h, uint32_t what, uint32_t a, uint32_t b, const uint8_t *text, size_t n, uint32_t *out, size_t room);
uint32_t tv_text(uint64_t h, uint32_t what, uint32_t id, uint8_t *out, size_t room);
/// Takes a small guide for the answers about what is on; a bad one changes nothing.
bool tv_guide(uint64_t h, const uint8_t *d, size_t n);
int32_t blood_thread_enter(void);
int32_t blood_last_trap_code(void);
