/* Keeps the list in use and its index on disk, and replaces them without ever losing the old ones.
   One owner per folder. Several lists have a folder each, and one is in use; a new one may be offered to any folder and is
   judged by what was last in that one only. Call list_open once, then use/offer/accept/discard from one background thread.
   list_url and list_index may be called from any thread at any time.
   Nothing here logs: lists hold the subscription. */
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

enum list_result { LIST_OK = 0, LIST_NONE = 1, LIST_IO = 2 };
enum list_verdict {
    LIST_TAKE = 0, LIST_ASK = 1, LIST_EMPTY = 2, LIST_NOT_A_LIST = 3, LIST_CUT = 4,
    LIST_SAME = 5, LIST_TOO_BIG = 6
};
enum { LIST_MAX_BYTES = 100 * 1024 * 1024 };
struct list_offer { enum list_verdict verdict; uint64_t before, now; };

/* Opens the list in use. LIST_NONE: there is none yet. LIST_IO: there is one, but it cannot be opened now;
   its files stay. Leftovers of an interrupted change are removed. */
enum list_result list_open(const char *dir);

/* Changes to the list of another folder, which was opened by the same owner. The one before stays readable as after an
   accept, and the new one gets a number above it. Not LIST_OK: the list in use stays. */
enum list_result list_use(const char *dir);

/* Copies the file in, makes its index and judges it. After LIST_TAKE and LIST_ASK the new list waits
   for list_accept or list_discard (LIST_ASK: under half of the old one, maybe cut, or the old one cannot be opened); after the others nothing is kept. The list in use does not change. */
enum list_result list_offer(const char *dir, const char *file, struct list_offer *out);
/* The same for a file that came over a network. announced is the length its sender gave, or -1: then the end may be
   missing without a trace, and a list that lost more than one entry in twenty is LIST_ASK too. */
enum list_result list_arrived(const char *dir, const char *file, int64_t announced, struct list_offer *out);
/* The same for one that came from the address of an account. answer is the file with what the account said to
   list_covers_url: the covers of its series are written behind the list, those of the last answer when this one is missing or
   no good. They are no reason to refuse a list. */
enum list_result list_arrived_with(const char *dir, const char *file, int64_t announced, const char *answer, struct list_offer *out);
enum list_result list_accept(const char *dir);
void list_discard(const char *dir);

/* The number of the list in use, 0 without one. */
uint32_t list_version(void);
/* Its index, for Catalog's decode with *source_len. The bytes stay until the second accept from now. */
const uint8_t *list_index(uint32_t version, size_t *len, uint64_t *source_len);
/* Copies an address out of the list, with a final 0. The list before the one in use is still answered. */
bool list_url(uint32_t version, uint32_t at, uint32_t len, char *out, size_t cap);
/* The list itself, as it was given, with the covers behind it. The bytes stay until the second accept from now; NULL for another version. */
const uint8_t *list_bytes(uint32_t version, size_t *len);
/* Where the account behind a list's address can be asked when it ends: its length, without a final 0; 0 for any other address.
   And the end by the answer in seconds since 1970, 0 when there is none, or one of these. The address is never logged. */
#define LIST_ENDS_REFUSED (UINT64_MAX - 1)
#define LIST_ENDS_ODD UINT64_MAX
size_t list_ends_url(const uint8_t *address, size_t len, uint8_t *out, size_t cap);
uint64_t list_ends_in(const uint8_t *answer, size_t len);
/* Where the same account tells about its series; like list_ends_url. */
size_t list_covers_url(const uint8_t *address, size_t len, uint8_t *out, size_t cap);
/* Unmaps everything; the files stay. */
void list_close(void);
