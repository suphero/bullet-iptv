// Turns the pieces of repack.h, one after another, into one endless Matroska stream. A Chromecast shows it after half the wait.
#pragma once
#include <stdint.h>
/// `read` gives the next bytes (the head first) or 0 at the end; `write` takes them all or returns false. Both get `o`.
/// Returns at the end, when `write` refuses, or when the pieces are broken. False only for the last.
#include <stdbool.h>
bool flow_run(int (*read)(void *o, uint8_t *to, int most), bool (*write)(void *o, const uint8_t *b, int n), void *o);
