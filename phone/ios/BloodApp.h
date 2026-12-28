#pragma once
#include <stdbool.h>
#include <stdint.h>
uint64_t blood_ios_open(const void *snapshot, uint64_t n);
bool blood_ios_close(uint64_t h);
uint32_t blood_ios_event(uint64_t h, uint32_t kind, uint32_t mods, int32_t a, int32_t b, uint64_t now_ns, bool reduce_motion, const void *text, uint64_t n);
uint64_t blood_ios_snapshot(uint64_t h, void *out, uint64_t cap);
int32_t blood_last_trap_code(void);
const char *blood_last_trap_msg(void);
