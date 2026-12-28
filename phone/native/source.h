// The bytes of one film at the provider. There is never more than one line to it: the old one is closed before the next one opens.
// The film's beginning and its end are kept, for players look at them again and again.
#pragma once
#include <libavformat/avio.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdint.h>
struct source;
enum { SOURCE_ANY = -1, SOURCE_KEPT = -2 };
/// NULL, and a libav error in `*error`, when it cannot be reached. `*stop` ends every wait.
struct source *source_open(const char *url, const char *agent, const atomic_bool *stop, int *error);
/// How long it is, or 0 when the provider does not say; then there are no jumps in it.
int64_t source_size(const struct source *s);
/// Some bytes from `at` on: how many, or a libav error. A reader whose `turn` is no longer the one that was set last is
/// interrupted. SOURCE_ANY reads in anybody's turn. SOURCE_KEPT asks for kept bytes only and gets 0 when there are none.
int source_read(struct source *s, int turn, int64_t at, uint8_t *to, int most);
void source_turn(struct source *s, int turn);
/// With the line near the end already, takes what is left. Never opens one.
void source_finish(struct source *s);
/// For a demuxer. A jump costs nothing until the next read. Freed with source_avio_free.
AVIOContext *source_avio(struct source *s);
void source_avio_free(AVIOContext **io);
void source_close(struct source *s);
