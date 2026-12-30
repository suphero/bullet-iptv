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
/// Server, user name and password by line; the addresses of the list and of the guide by line, or nothing.
uint32_t tv_account(const uint8_t *text, size_t n, uint8_t *out, size_t room);
/* Where the account behind a list's address says when it ends: the length, 0 for any other address. And the end by its answer in
   seconds, 0 without one; UINT64_MAX when it says nothing, one less when the account is refused. */
uint32_t tv_ends_url(const uint8_t *address, size_t n, uint8_t *out, size_t room);
uint64_t tv_ends_in(const uint8_t *answer, size_t n);
/* Where the same account tells about its series, and its answer as lines to write behind the list: the length, which may be more
   than the room; 0 when it is no good. See core/covers.blood. */
uint32_t liste_covers_url(const uint8_t *address, size_t n, uint8_t *out, size_t room);
uint64_t liste_covers(const uint8_t *answer, size_t n, uint8_t *out, size_t room);
/// Judges a list without keeping it: 0 take, 1 ask, 2 empty, 3 not a list, 4 cut.
uint64_t liste_count_open(void);
uint64_t liste_count_feed(uint64_t h, const uint8_t *d, size_t n, bool last);
uint32_t liste_count_of(uint64_t h);
uint32_t liste_count_judge(uint64_t h, uint64_t before, bool sized);
void liste_count_close(uint64_t h);
int32_t blood_thread_enter(void);
void blood_thread_leave(void);
int32_t blood_last_trap_code(void);
