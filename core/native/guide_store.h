/* Makes the small programme guide out of the files that were downloaded, and puts it in the old one's place only when
   it is good. For one background thread. Nothing here logs. */
#pragma once
#include <stddef.h>
#include <stdint.h>

enum guide_verdict { GUIDE_OK = 0, GUIDE_NOT_A_GUIDE = 1, GUIDE_CUT = 2, GUIDE_TOO_BIG = 3, GUIDE_IO = 4 };
enum { GUIDE_MAX_BYTES = 100 * 1024 * 1024 }; /* unpacked */

/* The files, packed with gzip or plain, in the order of their rank. Bad ones are left out as long as one is good;
   without a good one the verdict on the first is returned and `out` stays as it is. What ended in the last `past_s` seconds is kept too. */
enum guide_verdict guide_make(const char *const *files, size_t n, uint64_t now_s, uint64_t past_s, const char *out);
/* The same for a small guide that another device made. */
enum guide_verdict guide_take(const char *arrived, const char *out);
