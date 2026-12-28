// Gives one Chromecast one film or channel over the home network, as HLS made on the spot. One source at a time: the old one is closed before the new one opens.
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include "repack.h"
enum serve_state { SERVE_IDLE, SERVE_OPENING, SERVE_READY, SERVE_FAILED };
/// Starts listening; only `ip` is answered. The port, or 0.
int serve_start(const char *ip);
/// Prepares a stream and gives its path ("/…/m.m3u8"). Returns at once.
void serve_play(const char *url, const char *agent, struct repack_want want, char path[96]);
/// `why` as in repack.h when it failed. `held` is how many bytes of pieces wait here.
enum serve_state serve_now(char why[24], bool *live, size_t *held);
/// Whole length in milliseconds, 0 for a channel. "…/MS.mkv" beside the list is one stream without end from about there on, and "…/MS.ts" the same for TVs;
/// `*from` is where the last one asked for really began, `*flow` counts them.
long long serve_length(long long *from, int *flow);
/// The number of the one that was given to its very end, or 0.
int serve_given(void);
/// Whether subtitles come with it (for a `tv`: then "film.mkv" beside the list is the film as it is, with them in it), and a copy of repack_tracks. Subtitles are only in the list, never in "MS.mkv".
bool serve_tracks(struct repack_buf *out);
/// Closes the source and waits until it is closed.
void serve_drop(void);
/// Gives out a JPEG, of which it keeps a copy, and the one before it. False without memory.
bool serve_picture(const uint8_t *jpeg, size_t n, char path[96]);
/// The same, and stops listening.
void serve_stop(void);
