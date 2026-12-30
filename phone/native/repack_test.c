// usage: repack_test DIR [PART]     DIR holds the clips test.sh makes. Part 1, 2 or 3 of the tests, or all: they need nothing of one another, so test.sh runs them side by side
#include "repack.h"
#include <assert.h>
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <math.h>
#include <netinet/in.h>
#include <pthread.h>
#include <signal.h>
#include <sys/socket.h>
#include <time.h>
#include <unistd.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/resource.h>
#include <sys/wait.h>

static const char *dir; static atomic_bool no; static const struct repack_want BEST = {"tur", REPACK_BEST, REPACK_BEST, false, false, 0};
static const char *at(const char *n) { static char b[4][512]; static int k; char *s = b[k++ & 3]; snprintf(s, 512, "%s/%s", dir, n); return s; }
static struct repack *open_ok(const char *n) { char why[24] = ""; struct repack *r = repack_open(at(n), "t", BEST, &no, why); if (!r) { printf("%s: %s\n", n, why); abort(); } return r; }

struct seen { int video, video_codec, woven, audio, audio_codec, rate, channels; double v0, v1, a0, a1; unsigned long long hash; char lang[8]; bool ordered; double worst_gap; };
static struct seen look(const char *file) { // what a player finds in head + pieces
    struct seen s = {.v0 = 1e9, .a0 = 1e9, .ordered = true, .hash = 5381}; AVFormatContext *c = NULL; assert(avformat_open_input(&c, file, NULL, NULL) == 0); assert(avformat_find_stream_info(c, NULL) >= 0);
    AVPacket *p = av_packet_alloc(); double last[2] = {-1, -1}, alast = -1;
    while (av_read_frame(c, p) >= 0) {
        AVStream *st = c->streams[p->stream_index]; double q = av_q2d(st->time_base), t = p->pts * q; int a = st->codecpar->codec_type == AVMEDIA_TYPE_AUDIO;
        if (p->dts * q <= last[a]) s.ordered = false;
        last[a] = p->dts * q;
        if (a) { s.audio++; s.audio_codec = st->codecpar->codec_id; s.rate = st->codecpar->sample_rate; s.channels = st->codecpar->ch_layout.nb_channels; s.a0 = fmin(s.a0, t); s.a1 = fmax(s.a1, t); if (alast >= 0) s.worst_gap = fmax(s.worst_gap, fabs(t - alast - p->duration * q)); alast = t; }
        else { s.video++; s.video_codec = st->codecpar->codec_id; s.woven = st->codecpar->field_order > AV_FIELD_PROGRESSIVE; s.v0 = fmin(s.v0, t); s.v1 = fmax(s.v1, t); for (int i = 0; i < p->size; i += 97) s.hash = s.hash * 33 + p->data[i]; }
        av_packet_unref(p);
    }
    av_packet_free(&p); avformat_close_input(&c); return s;
}
static struct seen pieces(struct repack *r, int from, int to) {
    const char *f = at("out.mp4"); FILE *o = fopen(f, "wb"); struct repack_buf b = {0}; assert(repack_head(r, &b) == 1); fwrite(b.p, 1, b.n, o); free(b.p);
    for (int i = from; i < to; i++) { b = (struct repack_buf){0}; double s; int k = repack_piece(r, i, &b, &s); if (!k) break; assert(k == 1); fwrite(b.p, 1, b.n, o); free(b.p); }
    fclose(o); return look(f);
}
static void mkv_h264_aac_copies_the_picture(void) {
    struct repack *r = open_ok("aac.mkv"); int n = repack_count(r); assert(n >= 4 && n <= 8);
    struct seen a = look(at("aac.mkv")), b = pieces(r, 0, n); assert(a.video == b.video && a.hash == b.hash && b.ordered); assert(b.audio_codec == AV_CODEC_ID_AAC);
    double sum = 0; for (int i = 0; i < n; i++) sum += repack_seconds(r, i); assert(fabs(sum - 20) < .5); repack_close(r);
}
static void sound_becomes_aac(const char *n) {
    struct repack *r = open_ok(n); struct seen s = pieces(r, 0, 99); if (!(s.audio_codec == AV_CODEC_ID_AAC && s.channels == 2 && s.audio > 800)) { printf("%s: codec %d channels %d frames %d\n", n, s.audio_codec, s.channels, s.audio); abort(); }
    if (!(s.worst_gap < .002 && s.a1 - s.a0 > 19 && fabs(s.a0 - s.v0) < .15)) { printf("%s: gap %.4f sound %.3f-%.3f picture %.3f-%.3f\n", n, s.worst_gap, s.a0, s.a1, s.v0, s.v1); abort(); }
    repack_close(r);
}
static void a_jump_lands_on_its_own_time(void) {
    struct repack *r = open_ok("ac3.mkv"); double first = pieces(r, 0, 1).v0; struct seen s = pieces(r, 3, 5); assert(fabs(s.v0 - first - repack_start(r, 3)) < .06 && fabs(s.a0 - s.v0) < .2 && s.ordered);
    s = pieces(r, 1, 2); assert(fabs(s.v0 - first - repack_start(r, 1)) < .06); repack_close(r);
}
static void pieces_join_after_a_jump(void) { struct repack *r = open_ok("ac3.mkv"); pieces(r, 4, 5); struct seen s = pieces(r, 0, 99); assert(s.video == look(at("ac3.mkv")).video && s.ordered && s.worst_gap < .002); repack_close(r); }
static void turkish_sound_is_chosen(void) { struct repack *r = open_ok("two.mkv"); struct seen s = pieces(r, 0, 1); assert(s.rate == 44100); repack_close(r); }
static void made_anew(const char *n) { // a picture the Chromecast does not know becomes H.264, with every picture at its time
    struct repack *r = open_ok(n); const int k = repack_count(r); assert(k >= 4 && k <= 9); const int want = look(at(n)).video; struct seen s = pieces(r, 0, 99);
    if (!(s.video_codec == AV_CODEC_ID_H264 && abs(s.video - want) <= 2 && s.ordered && s.audio_codec == AV_CODEC_ID_AAC && fabs(s.a0 - s.v0) < .15 && s.v1 - s.v0 > 19)) { printf("%s: codec %d pictures %d of %d ordered %d sound %.3f-%.3f picture %.3f-%.3f\n", n, s.video_codec, s.video, want, s.ordered, s.a0, s.a1, s.v0, s.v1); abort(); }
    const double first = s.v0; s = pieces(r, 3, 5); if (!(fabs(s.v0 - first - repack_start(r, 3)) < .1 && fabs(s.a0 - s.v0) < .2 && s.ordered)) { // an AVI does not say when its pictures are shown, so two of them are not worth a word
        printf("%s: jump %.3f wanted %.3f sound %.3f\n", n, s.v0 - first, repack_start(r, 3), s.a0); abort(); }
    repack_close(r);
}
static void a_woven_channel_is_made_anew(void) {
    struct repack *r = open_ok("woven.ts"); assert(repack_count(r) == 0); struct seen s = pieces(r, 0, 99); const int want = look(at("woven.ts")).video;
    if (!(s.video_codec == AV_CODEC_ID_H264 && !s.woven && abs(s.video - want) <= 2 && s.ordered)) { printf("woven.ts: pictures %d of %d woven %d ordered %d\n", s.video, want, s.woven, s.ordered); abort(); }
    repack_close(r);
}
static struct repack *open_with(const char *n, int sound, int words) { char why[24] = ""; struct repack *r = repack_open(at(n), "t", (struct repack_want){"tur", sound, words, false, false, 0}, &no, why); assert(r); return r; }
static void add_end(struct repack_buf *b) { b->p = realloc(b->p, b->n + 1); b->p[b->n] = 0; }
static bool tracks_are(struct repack *r, const char *want) { struct repack_buf b = {0}; repack_tracks(r, &b); const bool ok = b.n == strlen(want) && !memcmp(b.p, want, b.n); if (!ok) printf("tracks: %.*s", (int)b.n, b.p); free(b.p); return ok; }
static bool words_are(struct repack *r, int i, const char *want) { struct repack_buf b = {0}; repack_words(r, i, &b); const bool ok = b.n == strlen(want) && !memcmp(b.p, want, b.n); if (!ok) printf("piece %d: %.*s\n", i, (int)b.n, b.p); free(b.p); return ok; }
static void foreign_sound_brings_turkish_words(void) { // words.mkv: English sound; SubRip in English, SubRip in Turkish, ASS in Turkish, pictures of words
    struct repack *r = open_ok("words.mkv"); assert(repack_has_words(r));
    assert(tracks_are(r, "a\t1\teng\t\t1\ns\t2\teng\t\t0\ns\t3\ttur\tTam\t1\ns\t4\ttur\t\t0\n"));
    pieces(r, 0, 2); assert(words_are(r, 0, "WEBVTT\n\n00:00:01.250 --> 00:00:02.250 line:0\nŞu &lt;çok&gt; iyi\niki satır &amp; bir\n\n"));
    assert(words_are(r, 1, "WEBVTT\n\n00:00:05.250 --> 00:00:09.250\nğüöı\n\n")); repack_close(r);
}
static void words_can_be_changed_and_refused(void) {
    struct repack *r = open_with("words.mkv", REPACK_BEST, REPACK_NONE); assert(!repack_has_words(r)); repack_close(r);
    r = open_with("words.mkv", REPACK_BEST, 4); pieces(r, 0, 1); assert(words_are(r, 0, "WEBVTT\n\n00:00:01.250 --> 00:00:03.250\nBir\niki\n\n")); repack_close(r);
    r = open_with("words.mkv", REPACK_BEST, 77); assert(repack_has_words(r)); repack_close(r); // a number that is not there: as if nothing was chosen
}
static void words_stand_where_they_should(void) {
    struct repack *r = open_ok("places.mkv"); pieces(r, 0, 3); struct repack_buf t = {0}; for (int i = 0; i < 3; i++) repack_words(r, i, &t); char *w = strndup((char *)t.p, t.n);
    assert(strstr(w, "00:00:01.250 --> 00:00:01.750\nalt\n") && strstr(w, "00:00:02.250 --> 00:00:02.750 line:0\nüst\n") && strstr(w, "00:00:03.250 --> 00:00:03.750 line:50%\norta\n"));
    assert(strstr(w, "00:00:04.250 --> 00:00:04.750 line:0 position:5% align:start\nsol üst\n") && strstr(w, "00:00:05.250 --> 00:00:05.750 position:95% align:end\nsağ alt\n")); free(w); free(t.p); repack_close(r);
}
static void words_come_after_a_jump(void) { struct repack *r = open_ok("words.mkv"); pieces(r, 3, 4); assert(words_are(r, 3, "WEBVTT\n\n00:00:13.250 --> 00:00:14.250\nson\n\n")); repack_close(r); }
static void turkish_sound_needs_no_words(void) {
    struct repack *r = open_ok("two.mkv"); assert(!repack_has_words(r) && tracks_are(r, "a\t1\teng\t\t0\na\t2\ttur\t\t1\n")); repack_close(r);
    r = open_with("two.mkv", 1, REPACK_BEST); assert(tracks_are(r, "a\t1\teng\t\t1\na\t2\ttur\t\t0\n")); struct seen s = pieces(r, 0, 99); assert(s.rate == 48000); repack_close(r);
}
static void the_codecs_have_a_name(void) { struct repack *r = open_ok("aac.mkv"); char c[40]; repack_codecs(r, c); if (strncmp(c, "avc1.64", 7) || strcmp(c + 11, ",mp4a.40.2")) { printf("%s\n", c); abort(); } repack_close(r); }
// A provider whose line breaks once, when it is told to, and stays away for ten seconds.
static struct { int door, port; _Atomic double away; atomic_bool cut, no; atomic_int refused; } line; // `no`: from now on it refuses
static double clock_now(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return (double)t.tv_sec + (double)t.tv_nsec / 1e9; }
static const char *line_file;
static void *one_caller(void *arg) { // the old connection stays while the next one is made, so everyone has a thread
    const int c = (int)(intptr_t)arg; char q[2048]; size_t n = 0; ssize_t k; setsockopt(c, SOL_SOCKET, SO_SNDBUF, &(int){65536}, sizeof(int));
    while (n < sizeof q - 1 && (k = recv(c, q + n, sizeof q - 1 - n, 0)) > 0) { n += (size_t)k; q[n] = 0; if (strstr(q, "\r\n\r\n")) break; }
    if (line.no) { line.refused++; dprintf(c, "HTTP/1.1 403 No\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"); close(c); return NULL; }
    if (line.away > 0 && clock_now() < line.away + 10) { close(c); return NULL; }
    FILE *f = fopen(line_file, "rb"); fseek(f, 0, SEEK_END); const long all = ftell(f); long at = 0; const char *r = strcasestr(q, "range: bytes="); if (r) at = atol(r + 13);
    dprintf(c, "HTTP/1.1 206 Partial\r\nContent-Range: bytes %ld-%ld/%ld\r\nContent-Length: %ld\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n", at, all - 1, all, all - at); fseek(f, at, SEEK_SET);
    char b[16384]; size_t m; while ((m = fread(b, 1, sizeof b, f)) && send(c, b, m, 0) == (ssize_t)m) if (line.no) break; else if (line.cut) { if (!(line.away > 0)) line.away = clock_now(); if (clock_now() < line.away + 10) break; }
    fclose(f); close(c); return NULL;
}
static void *provider(void *arg) { (void)arg; for (int c; (c = accept(line.door, NULL, NULL)) >= 0;) { pthread_t t; pthread_create(&t, NULL, one_caller, (void *)(intptr_t)c); pthread_detach(t); } return NULL; }
static void ten_seconds_without_a_line_are_survived(void) {
    signal(SIGPIPE, SIG_IGN); struct sockaddr_in a = {.sin_family = AF_INET, .sin_addr.s_addr = htonl(INADDR_LOOPBACK)}; socklen_t l = sizeof a; line.door = socket(AF_INET, SOCK_STREAM, 0);
    assert(!bind(line.door, (void *)&a, l) && !listen(line.door, 8) && !getsockname(line.door, (void *)&a, &l)); pthread_t t; static char file[512]; snprintf(file, sizeof file, "%s", at("ac3.mkv")); line_file = file; pthread_create(&t, NULL, provider, NULL);
    char u[64], why[24]; snprintf(u, sizeof u, "http://127.0.0.1:%d/x.mkv", ntohs(a.sin_port)); struct repack *r = repack_open(u, "t", BEST, &no, why); assert(r);
    assert(repack_count(r) >= 4); pieces(r, 0, 1); line.cut = true; struct seen s = pieces(r, 1, 99); assert(line.away > 0 && clock_now() - line.away > 9); assert(s.video >= look(at("ac3.mkv")).video - 101 && s.v1 > 19.5 && s.ordered); repack_close(r); shutdown(line.door, SHUT_RDWR); close(line.door);
}
static void a_refused_film_ends_at_once(void) { // 403 is an answer, not a line that fell silent
    signal(SIGPIPE, SIG_IGN); struct sockaddr_in a = {.sin_family = AF_INET, .sin_addr.s_addr = htonl(INADDR_LOOPBACK)}; socklen_t l = sizeof a; line.door = socket(AF_INET, SOCK_STREAM, 0); line.away = 0; line.cut = false; static char file[512]; snprintf(file, sizeof file, "%s", at("ac3.mkv")); line_file = file;
    assert(!bind(line.door, (void *)&a, l) && !listen(line.door, 8) && !getsockname(line.door, (void *)&a, &l)); pthread_t t; pthread_create(&t, NULL, provider, NULL); char u[64], why[24]; snprintf(u, sizeof u, "http://127.0.0.1:%d/x.mkv", ntohs(a.sin_port));
    struct repack *r = repack_open(u, "t", BEST, &no, why); assert(r); pieces(r, 0, 1); line.no = true; const double from = clock_now(); int k = 1; double s;
    for (int i = 1; i < repack_count(r) && k == 1; i++) { struct repack_buf b = {0}; k = repack_piece(r, i, &b, &s); free(b.p); }
    if (k != -1 || clock_now() - from > 5 || line.refused != 1) { printf("refused film: %d after %.1f s and %d calls\n", k, clock_now() - from, (int)line.refused); abort(); }
    repack_close(r); shutdown(line.door, SHUT_RDWR); close(line.door);
}
// A channel's provider: every call gets a stretch of a file, in hundredths of it, and then the line breaks. After the last stretch nobody is let in.
struct stretch { const char *file; int from, to; bool hard; };
static struct { const struct stretch *s; int n, door; atomic_int calls; bool no; } channel; // `no`: after the last stretch it refuses
static void *channel_provider(void *arg) {
    for (int c; (c = accept(channel.door, NULL, NULL)) >= 0;) {
        const int k = atomic_fetch_add(&channel.calls, 1); char q[2048]; recv(c, q, sizeof q, 0); if (k >= channel.n) { if (channel.no) dprintf(c, "HTTP/1.1 403 No\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"); close(c); continue; }
        const struct stretch x = channel.s[k]; FILE *f = fopen(x.file, "rb"); fseek(f, 0, SEEK_END); const long all = ftell(f) / 188; long at = all * x.from / 100; const long to = all * x.to / 100; fseek(f, at * 188, SEEK_SET);
        dprintf(c, "HTTP/1.1 200 OK\r\nContent-Type: video/mp2t\r\nConnection: close\r\n\r\n"); char b[188]; for (; at < to && fread(b, 1, 188, f) == 188 && send(c, b, 188, 0) == 188; at++) {}
        if (x.hard) { usleep(300000); setsockopt(c, SOL_SOCKET, SO_LINGER, &(struct linger){1, 0}, sizeof(struct linger)); }
        fclose(f); close(c);
    }
    return arg;
}
static struct repack *open_channel(const struct stretch *s, int n) {
    signal(SIGPIPE, SIG_IGN); struct sockaddr_in a = {.sin_family = AF_INET, .sin_addr.s_addr = htonl(INADDR_LOOPBACK)}; socklen_t l = sizeof a; channel.door = socket(AF_INET, SOCK_STREAM, 0); channel.s = s; channel.n = n; channel.calls = 0;
    assert(!bind(channel.door, (void *)&a, l) && !listen(channel.door, 8) && !getsockname(channel.door, (void *)&a, &l)); pthread_t t; pthread_create(&t, NULL, channel_provider, NULL); pthread_detach(t);
    char u[64], why[24] = ""; snprintf(u, sizeof u, "http://127.0.0.1:%d/1", ntohs(a.sin_port)); struct repack *r = repack_open(u, "t", (struct repack_want){"tur", REPACK_BEST, REPACK_BEST, true, false, 0}, &no, why); if (!r) { printf("channel: %s\n", why); abort(); } return r;
}
static void close_channel(struct repack *r) { repack_close(r); shutdown(channel.door, SHUT_RDWR); close(channel.door); }
static void a_broken_channel_goes_on_where_it_was(bool hard) { // the provider sends the last seconds once more
    char f[512]; snprintf(f, sizeof f, "%s", at("live.ts")); const struct stretch s[] = {{f, 0, 45, hard}, {f, 25, 70, hard}, {f, 55, 100, hard}};
    struct repack *r = open_ok("live.ts"); const struct seen want = pieces(r, 0, 8); repack_close(r); r = open_channel(s, 3); const struct seen is = pieces(r, 0, 8);
    if (!(is.video == want.video && is.hash == want.hash && is.ordered && is.worst_gap < .1 && fabs(is.v1 - want.v1) < .01 && fabs(is.a1 - want.a1) < .1)) { printf("channel: pictures %d of %d until %.2f of %.2f, sound until %.2f of %.2f, gap %.3f ordered %d\n", is.video, want.video, is.v1, want.v1, is.a1, want.a1, is.worst_gap, is.ordered); abort(); }
    close_channel(r);
}
static void a_refused_channel_ends_at_once(void) {
    char f[512]; snprintf(f, sizeof f, "%s", at("live.ts")); const struct stretch x[] = {{f, 0, 45, false}}; channel.no = true; struct repack *r = open_channel(x, 1); int k = 1; double s; const double from = clock_now();
    for (int i = 0; k == 1; i++) { struct repack_buf b = {0}; k = repack_piece(r, i, &b, &s); free(b.p); }
    if (k != -1 || channel.calls != 2 || clock_now() - from > 5) { printf("refused channel: %d after %.1f s and %d calls\n", k, clock_now() - from, (int)channel.calls); abort(); }
    close_channel(r); channel.no = false;
}
static void a_channel_leaves_no_hole(const char *second, int from) { // what was missed is missed: what comes next follows at once
    char f[512], g[512]; snprintf(f, sizeof f, "%s", at("live.ts")); snprintf(g, sizeof g, "%s", at(second)); const struct stretch s[] = {{f, 0, 45, false}, {g, from, 100, false}};
    struct repack *r = open_channel(s, 2); const struct seen is = pieces(r, 0, 6);
    if (!(is.ordered && is.worst_gap < .1 && is.video == 300 && fabs(is.v1 - is.v0 - 11.96) < .05 && fabs(is.a1 - is.v1) < .3)) { printf("%s from %d: pictures %d in %.2f, sound until %.2f of %.2f, gap %.3f ordered %d\n", second, from, is.video, is.v1 - is.v0, is.a1, is.v1, is.worst_gap, is.ordered); abort(); }
    close_channel(r);
}
static void a_channel_made_anew_goes_on_too(void) {
    char f[512]; snprintf(f, sizeof f, "%s", at("woven.ts")); const struct stretch s[] = {{f, 0, 45, false}, {f, 25, 100, false}}; struct repack *r = open_channel(s, 2); const struct seen is = pieces(r, 0, 6);
    if (!(channel.calls == 2 && is.video_codec == AV_CODEC_ID_H264 && is.ordered && is.worst_gap < .1 && fabs(is.v1 - is.v0 - is.video * (is.v1 - is.v0) / (is.video - 1)) < .1 && is.v1 - is.v0 > 10)) { printf("woven channel: %d calls, pictures %d in %.2f, gap %.3f ordered %d\n", channel.calls, is.video, is.v1 - is.v0, is.worst_gap, is.ordered); abort(); }
    close_channel(r);
}
// A provider with a list of pieces: whether each of its files was asked for with what the list says, and our own name only where that gives none.
static struct { int door; atomic_int lists, pieces, told, usual; } pieces_line;
static void *list_provider(void *arg) {
    for (int c; (c = accept(pieces_line.door, NULL, NULL)) >= 0; close(c)) {
        char q[2048]; const ssize_t k = recv(c, q, sizeof q - 1, 0); if (k <= 0) continue; q[k] = 0; const bool list = strstr(q, ".m3u8 ") != NULL; if (list) pieces_line.lists++; else pieces_line.pieces++;
        if (strcasestr(q, "User-Agent: Mine/1\r\n") && strcasestr(q, "Referer: http://r/\r\n") && strcasestr(q, "Origin: http://o\r\n") && !strcasestr(q, "User-Agent: t\r\n")) pieces_line.told++;
        if (strcasestr(q, "User-Agent: t\r\n") && !strcasestr(q, "Referer: ") && !strcasestr(q, "Origin: ")) pieces_line.usual++;
        static const char L[] = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:20\n#EXTINF:20,\n0.ts\n#EXT-X-ENDLIST\n"; FILE *f = list ? NULL : fopen(at("live.ts"), "rb"); long all = sizeof L - 1; if (f) { fseek(f, 0, SEEK_END); all = ftell(f); rewind(f); }
        dprintf(c, "HTTP/1.1 200 OK\r\nContent-Type: %s\r\nContent-Length: %ld\r\nConnection: close\r\n\r\n", list ? "application/vnd.apple.mpegurl" : "video/mp2t", all);
        if (list) send(c, L, sizeof L - 1, 0); else { char b[16384]; size_t m; while ((m = fread(b, 1, sizeof b, f)) && send(c, b, m, 0) == (ssize_t)m) {} fclose(f); }
    }
    return NULL;
}
static void each_piece_of_a_list_is_asked_for_as_the_list_says(void) {
    signal(SIGPIPE, SIG_IGN); struct sockaddr_in a = {.sin_family = AF_INET, .sin_addr.s_addr = htonl(INADDR_LOOPBACK)}; socklen_t l = sizeof a; pieces_line.door = socket(AF_INET, SOCK_STREAM, 0);
    assert(!bind(pieces_line.door, (void *)&a, l) && !listen(pieces_line.door, 8) && !getsockname(pieces_line.door, (void *)&a, &l)); pthread_t t; pthread_create(&t, NULL, list_provider, NULL);
    for (int i = 0; i < 4; i++) { // a film and a channel, with and without
        char u[200], why[24] = ""; snprintf(u, sizeof u, "http://127.0.0.1:%d/x.m3u8%s", ntohs(a.sin_port), i & 1 ? "" : "|User-Agent=Mine/1&Referer=http://r/&Origin=http://o"); pieces_line.lists = pieces_line.pieces = pieces_line.told = pieces_line.usual = 0;
        struct repack *r = repack_open(u, "t", (struct repack_want){"tur", REPACK_BEST, REPACK_BEST, i > 1, false, 0}, &no, why); assert(r); repack_close(r);
        const int all = pieces_line.lists + pieces_line.pieces; assert(pieces_line.lists && pieces_line.pieces && pieces_line.told == (i & 1 ? 0 : all) && pieces_line.usual == (i & 1 ? all : 0));
    }
    shutdown(pieces_line.door, SHUT_RDWR); close(pieces_line.door); pthread_join(t, NULL);
}
static void a_channel_that_is_gone_is_given_up(void) { // and its provider is not called again and again
    char f[512]; snprintf(f, sizeof f, "%s", at("live.ts")); const struct stretch s[] = {{f, 0, 45, false}}; struct repack *r = open_channel(s, 1); const double t = clock_now();
    int k = 1; for (int i = 0; k == 1; i++) { struct repack_buf b = {0}; double l; k = repack_piece(r, i, &b, &l); free(b.p); assert(i < 9); }
    const double took = clock_now() - t; const int calls = channel.calls; if (!(k == -1 && took > 10 && took < 20 && calls == 5)) { printf("gone: %d after %.1f s and %d calls\n", k, took, calls); abort(); } close_channel(r);
}
static int all_pieces(struct repack *r, double *longest, double *sum) { // how many until the end; -1 when it failed
    int n = 0; *longest = *sum = 0;
    for (;; n++) { struct repack_buf b = {0}; double s = 0; const int k = repack_piece(r, n, &b, &s); free(b.p); if (k <= 0) return k ? -1 : n; *longest = fmax(*longest, s); *sum += s; }
}
static void sound_that_outlasts_the_picture_is_no_fault(void) { struct repack *r = open_ok("longsound.mkv"); double l, s; const double at = clock_now(); assert(all_pieces(r, &l, &s) == repack_count(r) && clock_now() - at < 10); repack_close(r); }
static void a_channel_may_change_its_clock(void) { // forward by 5000 s, then back to 100
    struct repack *r = open_ok("jumps.ts"); const struct seen want = look(at("j1.ts")), s = pieces(r, 0, 99);
    if (!(s.v1 - s.v0 < 27 && s.a1 - s.a0 < 27 && s.a1 - s.a0 > 22 && s.worst_gap < .5 && s.ordered && s.video > want.video * 3 - 60)) { printf("jumps: picture %.2f-%.2f sound %.2f-%.2f gap %.2f ordered %d pictures %d\n", s.v0, s.v1, s.a0, s.a1, s.worst_gap, s.ordered, s.video); abort(); }
    repack_close(r); r = open_ok("jumps.ts"); double l, sum; assert(all_pieces(r, &l, &sum) > 3 && l < 8 && sum < 27); repack_close(r);
}
static void a_film_without_a_table_is_no_channel(void) { struct repack *r = open_ok("notable.mkv"); assert(!repack_count(r) && !repack_live(r)); repack_close(r); r = open_ok("aac.mkv"); assert(!repack_live(r)); repack_close(r); }
static void pictures_in_avi_keep_their_order(void) { made_anew("h264.avi"); }
static void late_words_go_into_the_next_piece(void) { // edge.mkv: a line that begins 50 ms before the third piece
    struct repack *r = open_ok("edge.mkv"); const int n = repack_count(r); int found = 0;
    for (int i = 0; i < n; i++) { struct repack_buf b = {0}, w = {0}; double s; assert(repack_piece(r, i, &b, &s) == 1); repack_words(r, i, &w); add_end(&w); found += !!strstr((char *)w.p, "kenar"); free(b.p); free(w.p); }
    assert(found == 1); repack_close(r);
}
static void old_letters_become_new_ones(void) { struct repack *r = open_ok("old_words.mkv"); pieces(r, 0, 1); assert(words_are(r, 0, "WEBVTT\n\n00:00:01.250 --> 00:00:02.250\nŞık ığdır İĞ\n\n")); repack_close(r); }
static void refused(const char *n, const char *want) { char why[24] = ""; struct repack *r = repack_open(at(n), "t", BEST, &no, why); if (r || strcmp(why, want)) { printf("%s: %s, wanted %s\n", n, r ? "opened" : why, want); abort(); } }
static void a_channel_comes_piece_by_piece(void) {
    struct repack *r = open_ok("live.ts"); assert(repack_count(r) == 0); int n = 0; double sum = 0, s; struct repack_buf b;
    for (;; n++) { b = (struct repack_buf){0}; int k = repack_piece(r, n, &b, &s); free(b.p); if (k != 1) { assert(k == 0); break; } assert(s > 1 && s < 8); sum += s; } assert(n >= 4 && fabs(sum - 20) < 1); repack_close(r);
    r = open_ok("live.ts"); struct seen t = pieces(r, 0, 99); assert(t.video == look(at("live.ts")).video && t.ordered && t.audio_codec == AV_CODEC_ID_AAC); repack_close(r);
}
static void stop_ends_a_wait(void) { atomic_bool stop = true; char why[24]; assert(!repack_open("http://10.255.255.1/x", "t", BEST, &stop, why)); }
// However the bytes are cut, the words come out the same.
static void words_are_cleaned_in_any_portions(void) {
    char why[24]; struct repack *r = repack_open(at("one.mkv"), "t", (struct repack_want){"tur", REPACK_BEST, REPACK_BEST, false, true, 0}, &no, why); assert(r && repack_whole(r)); const long long size = repack_size(r);
    uint8_t *all = malloc((size_t)size), *out = malloc((size_t)size), *b = malloc(9000); long long n = 0; int k; while (n < size && (k = repack_read(r, -1, n, all + n, 1 << 16)) > 0) n += k; assert(n == size);
    const int cuts[] = {1, 7, 13, 4999}; uint8_t *first = NULL;
    for (int i = 0; i < 4; i++) {
        size_t held = 0, done = 0; for (long long a = 0; a < size;) { const size_t m = size - a < cuts[i] ? (size_t)(size - a) : (size_t)cuts[i]; memcpy(b + held, all + a, m); held += m; a += (long long)m; assert(held < 9000); const size_t g = repack_clean(r, b, held, a == size); memcpy(out + done, b, g); done += g; memmove(b, b + g, held -= g); }
        assert(done == (size_t)size && !held && !memmem(out, done, "{\\an8}", 6)); if (!first) { first = malloc(done); memcpy(first, out, done); } else assert(!memcmp(first, out, done));
    }
    free(first); free(all); free(out); free(b); repack_close(r);
}
int main(int c, char **v) {
    dir = v[1]; const int part = c > 2 ? atoi(v[2]) : 0; av_log_set_level(c > 3 ? AV_LOG_WARNING : AV_LOG_QUIET); int n = 0;
    if (!part || part == 1) { mkv_h264_aac_copies_the_picture(); sound_becomes_aac("ac3.mkv"); sound_becomes_aac("eac3.mkv"); sound_becomes_aac("mp2.mkv"); sound_becomes_aac("ac351.mkv"); sound_becomes_aac("ac3.mp4"); words_are_cleaned_in_any_portions(); a_jump_lands_on_its_own_time(); pieces_join_after_a_jump(); turkish_sound_is_chosen(); made_anew("hevc.mkv"); sound_that_outlasts_the_picture_is_no_fault(); a_channel_may_change_its_clock(); a_film_without_a_table_is_no_channel(); pictures_in_avi_keep_their_order(); late_words_go_into_the_next_piece(); old_letters_become_new_ones(); foreign_sound_brings_turkish_words(); words_can_be_changed_and_refused(); words_stand_where_they_should(); words_come_after_a_jump(); turkish_sound_needs_no_words(); the_codecs_have_a_name(); made_anew("old.avi"); made_anew("woven.mkv"); a_woven_channel_is_made_anew(); refused("huge.mkv", "video_format"); refused("sound.mkv", "no_video"); refused("none.mkv", "not_found"); n += 29; }
    if (!part || part == 2) { ten_seconds_without_a_line_are_survived(); a_refused_film_ends_at_once(); a_refused_channel_ends_at_once(); a_channel_comes_piece_by_piece(); stop_ends_a_wait(); a_channel_leaves_no_hole("live.ts", 60); a_channel_leaves_no_hole("later.ts", 45); a_channel_made_anew_goes_on_too(); each_piece_of_a_list_is_asked_for_as_the_list_says(); n += 9; } // lines that break
    if (!part || part == 3) { a_broken_channel_goes_on_where_it_was(false); a_broken_channel_goes_on_where_it_was(true); a_channel_that_is_gone_is_given_up(); n += 3; }
    struct rusage u; getrusage(RUSAGE_SELF, &u); printf("repack: %d ok, at most %ld MB\n", n, u.ru_maxrss >> 20); return !n;
}
