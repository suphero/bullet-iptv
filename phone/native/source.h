// The bytes of one film at the provider. There is never more than one line to it: the old one is closed before the next one opens.
// The film's beginning and its end are kept, for players look at them again and again.
#pragma once
#include <libavformat/avio.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdint.h>
#include "address.h"
#include "tries.h"
struct source;
enum { SOURCE_ANY = -1, SOURCE_KEPT = -2 };
/// NULL, and a libav error in `*error`, when it cannot be reached. `*stop` ends every wait.
struct source *source_open(const char *text, const char *agent, const atomic_bool *stop, int *error);
/// How long it is, or 0 when the provider does not say; then there are no jumps in it.
int64_t source_size(const struct source *s);
/// Some bytes from `at` on: how many, or a libav error. A reader whose `turn` is no longer the one that was set last is
/// interrupted. SOURCE_ANY reads in anybody's turn. SOURCE_KEPT asks for kept bytes only and gets 0 when there are none.
int source_read(struct source *s, int turn, int64_t at, uint8_t *to, int most);
void source_turn(struct source *s, int turn);
/// With the line near the end already, takes what is left. Never opens one.
void source_finish(struct source *s);
/// Whether a libav error is the provider's own no (403, 404 ...) and not a line that broke. Asking again is of no use.
bool source_refusal(int error);
/// The error with which the provider refused this film, or 0. From then on nobody asks it again; what is kept can still be read.
int source_no(const struct source *s);
/// The one rule for asking a provider again after a line broke. `n` is set to 0 when a film goes on. For a channel also `live`, and `joined`: since when its line stands.
enum { SOURCE_CALLS = TRIES_MOST }; // in TRIES_SPAN seconds, as for the device's own player
struct source_tries { bool live, spent; int n; double since, joined, calls[SOURCE_CALLS]; };
/// Seconds to wait before the next call, or -1 to give up. `now` in seconds on a clock that only goes forward.
/// A channel whose line breaks again and again gets SOURCE_CALLS calls in ten minutes, however well it stood in between; then it is `spent`.
double source_again(struct source_tries *t, double now);
/// What every connection to a provider is opened with: all that `to` says its server wants to be told, and `agent` only when that names none.
bool source_options(AVDictionary **o, const struct address *to, const char *agent);
/// For a demuxer. A jump costs nothing until the next read. Freed with source_avio_free.
AVIOContext *source_avio(struct source *s);
void source_avio_free(AVIOContext **io);
void source_close(struct source *s);
