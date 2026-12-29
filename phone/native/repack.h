// Cuts a film or a channel into small MP4 pieces a Chromecast can play. The picture is copied as it is; sound becomes AAC when it is not.
#pragma once
#include <stdatomic.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
struct repack;
struct repack_buf { uint8_t *p; size_t n, cap; }; // freed by the caller with free(p)
/// `lang` is the language the person understands ("tur"). `sound` and `words` are track numbers of repack_tracks;
/// REPACK_BEST takes the sound in that language, and words in it only when the sound is not.
enum { REPACK_BEST = -1, REPACK_NONE = -2 };
/// `live`: the list calls it a channel. `tv`: for a TV that reads the words in a Matroska film by itself. It gets such a film as
/// it is (repack_whole), and only words that can go this way are named.
struct repack_want { const char *lang; int sound, words; bool live, tv; int ahead; /* seconds of a channel a Chromecast gets before it begins to play; for serve.h */ };
/// `*stop` ends every wait. On failure NULL, and `why` is video_format, no_video, unreachable, refused, not_found or no_memory.
struct repack *repack_open(const char *url, const char *agent, struct repack_want want, const atomic_bool *stop, char why[24]);
/// How many pieces the whole has, or 0 when that is not known (channels): then they come one after another.
int repack_count(const struct repack *r);
/// Without an end and without a way back. A film with a count of 0 has no table: it goes from its beginning only.
bool repack_live(const struct repack *r);
double repack_seconds(const struct repack *r, int i);
double repack_start(const struct repack *r, int i);
/// More bytes than the whole will have as a broadcast, but not far more. A guess from the size of the source.
long long repack_bytes(const struct repack *r);
/// The film can go to a TV as it is, with the chosen words in it. Then its size, and its bytes from `at` on: of all its sounds and
/// words only the chosen ones are named there. `turn` as in source.h; these three may be called beside everything else.
bool repack_whole(const struct repack *r);
long long repack_size(const struct repack *r);
int repack_read(struct repack *r, int turn, long long at, uint8_t *to, int most);
void repack_turn(struct repack *r, int turn);
/// Takes commands like {\an8} out of the words in the `n` bytes, which a TV would show, and leaves as much empty space behind them.
/// How many bytes are ready: words that are not whole yet wait for more, unless these are the `last`.
size_t repack_clean(const struct repack *r, uint8_t *b, size_t n, bool last);
/// Why the provider gives no more, or NULL when only the line broke: refused, not_found, or unavailable for a channel that broke too often.
/// Asking again is of no use then, neither here nor by whoever asked for the stream.
const char *repack_no(const struct repack *r);
/// The part that goes before every piece.
int repack_head(struct repack *r, struct repack_buf *out);
/// 1: a piece, `seconds` long. 0: the end. -1: failed (see repack_no); a line that broke was taken up again as source_again allows. Any order when repack_count is known; the next one is the cheapest.
int repack_piece(struct repack *r, int i, struct repack_buf *out, double *seconds);
/// One line for every sound ("a") and every subtitle made of text ("s"): kind, number, language, name and 1 when it is chosen, with tabs between.
void repack_tracks(const struct repack *r, struct repack_buf *out);
/// Whether subtitles are chosen, and the ones that begin in piece `i` as WebVTT. Known once that piece is made.
bool repack_has_words(const struct repack *r);
void repack_words(struct repack *r, int i, struct repack_buf *out);
/// "avc1.640028,mp4a.40.2"
void repack_codecs(const struct repack *r, char out[40]);
void repack_close(struct repack *r);
