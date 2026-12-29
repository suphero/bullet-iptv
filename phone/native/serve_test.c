#include "serve.h"
#include <arpa/inet.h>
#include <assert.h>
#include <libavformat/avformat.h>
#include <math.h>
#include <netinet/in.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

static int port; static const char *dir;
static char top[1024]; // the head of the last answer
static char more[80]; // a line more in the next questions
static size_t ask(const char *how, const char *path, char **body, int *code) { // the whole answer; *code 0 when nothing came
    int s = socket(AF_INET, SOCK_STREAM, 0); struct sockaddr_in a = {.sin_family = AF_INET, .sin_port = htons(port), .sin_addr.s_addr = htonl(INADDR_LOOPBACK)}; *code = 0; if (body) *body = NULL;
    if (connect(s, (void *)&a, sizeof a)) { close(s); return 0; }
    char q[300]; int k = snprintf(q, sizeof q, "%s %s HTTP/1.1\r\nHost: x\r\n%s\r\n", how, path, more); send(s, q, k, 0);
    size_t n = 0, cap = 1 << 16; char *b = malloc(cap + 1); ssize_t r; while ((r = recv(s, b + n, cap - n, 0)) > 0) { n += r; if (n == cap) b = realloc(b, (cap *= 2) + 1); }
    close(s); b[n] = 0; if (n > 12) *code = atoi(b + 9);
    char *e = strstr(b, "\r\n\r\n"); snprintf(top, sizeof top, "%.*s", e ? (int)(e - b) : 0, b); size_t left = e ? n - (e + 4 - b) : 0; if (body && e) { *body = malloc(left + 1); memcpy(*body, e + 4, left + 1); } free(b); return left;
}
static size_t get(const char *path, char **body, int *code) { return ask("GET", path, body, code); }
static void play(const char *file, char path[96]) { char u[512]; snprintf(u, sizeof u, "%s/%s", dir, file); serve_play(u, "t", (struct repack_want){"tur", REPACK_BEST, REPACK_BEST, strstr(file, ".ts") != NULL, false, 0}, path); }
static void sibling(const char *path, const char *name, char out[128]) { snprintf(out, 128, "%s", path); strcpy(strrchr(out, '/') + 1, name); }
static int count(const char *s, const char *w) { int n = 0; while ((s = strstr(s, w))) n++, s++; return n; }

static void a_film_is_one_whole_list(void) {
    char p[96], q[128], *b; int c; play("ac3.mkv", p); get(p, &b, &c); assert(c == 200 && strstr(b, "#EXT-X-ENDLIST") && strstr(b, "#EXT-X-MAP:URI=\"h.mp4\"") && count(b, "#EXTINF") >= 4); free(b);
    sibling(p, "h.mp4", q); assert(get(q, &b, &c) > 500 && c == 200 && !memcmp(b + 4, "ftyp", 4)); free(b);
    sibling(p, "3.m4s", q); assert(get(q, &b, &c) > 100000 && c == 200 && !memcmp(b + 4, "moof", 4)); free(b);
    sibling(p, "0.m4s", q); assert(get(q, NULL, &c) > 100000 && c == 200);
    sibling(p, "99.m4s", q); get(q, NULL, &c); assert(c == 404);
}
static void words_come_beside_the_picture(void) {
    char p[96], q[128], *b; int c; play("words.mkv", p); get(p, &b, &c); assert(c == 200 && strstr(b, "TYPE=SUBTITLES") && strstr(b, "w.m3u8") && strstr(b, "CODECS=\"avc1.64") && strstr(b, "\nv.m3u8")); free(b);
    sibling(p, "v.m3u8", q); get(q, &b, &c); assert(c == 200 && count(b, ".m4s") >= 4 && strstr(b, "#EXT-X-MAP")); const int n = count(b, "#EXTINF"); free(b);
    sibling(p, "w.m3u8", q); get(q, &b, &c); assert(c == 200 && count(b, ".vtt") == n && !strstr(b, "#EXT-X-MAP")); free(b);
    sibling(p, "3.vtt", q); get(q, &b, &c); assert(c == 200 && !strncmp(b, "WEBVTT\n", 7) && strstr(b, "son")); free(b); // asked for before its picture
    sibling(p, "3.m4s", q); assert(get(q, NULL, &c) > 100000 && c == 200); sibling(p, "99.vtt", q); get(q, NULL, &c); assert(c == 404);
    struct repack_buf t = {0}; assert(serve_tracks(&t) && t.n > 20 && t.p[0] == 'a'); free(t.p);
    play("ac3.mkv", p); sibling(p, "0.vtt", q); get(q, NULL, &c); assert(c == 404); t = (struct repack_buf){0}; assert(!serve_tracks(&t)); free(t.p);
}
static void a_film_without_a_table_waits_for_its_reader(void) {
    char p[96], q[128], w[24], *b; int c; bool l; size_t h; play("notable.mkv", p); usleep(1500000); assert(serve_now(w, &l, &h) == SERVE_READY && !l && h < 4 << 20); long long from; int flow; assert(!serve_length(&from, &flow));
    sibling(p, "9000.mkv", q); const size_t n = get(q, &b, &c); free(b); play("aac.mkv", p); sibling(p, "0.mkv", q); const size_t whole = get(q, &b, &c); free(b); // the same film with its table
    if (n < whole * 98 / 100) { printf("notable: %zu bytes of %zu\n", n, whole); abort(); }
}
static void a_slow_reader_slows_the_source(void) { char w[24]; bool l; size_t h; usleep(700000); assert(serve_now(w, &l, &h) == SERVE_READY && !l && h > 0 && h < 6 << 20); }
static void a_channel_moves_on(void) { char p[96], *b; int c; play("live.ts", p); get(p, &b, &c); assert(c == 200 && !strstr(b, "VOD") && count(b, "#EXTINF") >= 1); free(b); char w[24]; bool l; size_t h; serve_now(w, &l, &h); assert(l); }
static void a_wrong_path_gets_404(void) { int c; get("/", NULL, &c); assert(c == 404); get("/00000000000000000000000000000000/1/m.m3u8", NULL, &c); assert(c == 404); get("/../../etc/passwd", NULL, &c); assert(c == 404); }
static void an_old_stream_is_gone(void) { char p[96], q[96]; int c; play("ac3.mkv", p); play("mp2.mkv", q); assert(strcmp(p, q)); get(p, NULL, &c); assert(c == 404); get(q, NULL, &c); assert(c == 200); }
static void a_refusal_has_its_reason(void) { char p[96], w[24]; bool l; size_t h; int c; play("huge.mkv", p); get(p, NULL, &c); assert(c == 404 || c == 503); assert(serve_now(w, &l, &h) == SERVE_FAILED && !strcmp(w, "video_format")); }
static void quick_changes_end_well(void) { char p[96]; int c; for (int i = 0; i < 15; i++) { play(i & 1 ? "ac3.mkv" : "live.ts", p); usleep(i * 7000); } play("mp2.mkv", p); get(p, NULL, &c); assert(c == 200); }
static void dropped_means_closed(void) { serve_drop(); char w[24]; bool l; size_t h; assert(serve_now(w, &l, &h) == SERVE_IDLE && !h); }
static void another_address_gets_nothing(void) { serve_stop(); port = serve_start("192.0.2.1"); assert(port); char p[96]; int c; play("ac3.mkv", p); assert(!get(p, NULL, &c) && !c); serve_stop(); }
static int probe(const char *path, const char *show, char out[200]) { // what ffprobe says of the stream
    char q[600]; snprintf(q, sizeof q, "ffprobe -v error -show_entries %s -of csv=p=0 http://127.0.0.1:%d%s", show, port, path); FILE *f = popen(q, "r"); size_t n = fread(out, 1, 199, f); out[n] = 0; return pclose(f);
}
static void one_stream_from_any_point(void) {
    char p[96], q[128], o[200], *b; int c, flow; long long from; play("ac3.mkv", p); get(p, NULL, &c); assert(serve_length(&from, &flow) > 19500 && flow == 0);
    sibling(p, "0.mkv", q); const size_t whole = get(q, &b, &c); assert(c == 200 && whole > 4000000 && !memcmp(b, "\x1A\x45\xDF\xA3", 4)); free(b); assert(serve_length(&from, &flow) > 0 && from == 0 && flow == 1);
    sibling(p, "12500.mkv", q); const size_t rest = get(q, NULL, &c); assert(rest > whole / 5 && rest < whole / 2); serve_length(&from, &flow); assert(from == 12000 && flow == 2);
    sibling(p, "99000000.mkv", q); assert(get(q, NULL, &c) > 100000); sibling(p, "x.mkv", q); get(q, NULL, &c); assert(c == 404);
    sibling(p, "8000.mkv", q); assert(!probe(q, "stream=codec_name", o) && strstr(o, "h264") && strstr(o, "aac"));
    { const int e = probe(q, "format=start_time", o); if (e || atof(o) > 0.2) printf("start: %d %s\n", e, o); assert(!e && atof(o) < 0.2); }
}
static void a_channel_flows_too(void) { char p[96], q[128], *b; int c; play("live.ts", p); sibling(p, "0.mkv", q); assert(get(q, &b, &c) > 500000 && c == 200 && !memcmp(b, "\x1A\x45\xDF\xA3", 4)); free(b); }
static void play_channel(const char *url, int ahead, char q[128]) { char p[96]; serve_play(url, "t", (struct repack_want){"tur", REPACK_BEST, REPACK_BEST, true, false, ahead}, p); sibling(p, "0.mkv", q); }
static void what_is_there_already_goes_to_the_tv(void) { // the file comes at once, as many a provider's first seconds do
    char u[512], q[128]; int c; snprintf(u, sizeof u, "%s/live.ts", dir); size_t n[2];
    for (int i = 0; i < 2; i++) { play_channel(u, i * 10, q); usleep(1500000); n[i] = get(q, NULL, &c); assert(c == 200); }
    if (!(n[0] > 300000 && n[1] > n[0] * 3)) { printf("in hand: %zu bytes without, %zu with ten seconds\n", n[0], n[1]); abort(); }
}
// A provider that sends only as fast as it is watched, so what is missing has to be waited for.
static void *slow_provider(void *arg) {
    const int d = (int)(intptr_t)arg; char f[512]; snprintf(f, sizeof f, "%s/live.ts", dir);
    for (int c; (c = accept(d, NULL, NULL)) >= 0; close(c)) {
        char b[4096]; setsockopt(c, SOL_SOCKET, SO_NOSIGPIPE, &(int){1}, sizeof(int)); recv(c, b, sizeof b, 0); dprintf(c, "HTTP/1.1 200 OK\r\nContent-Type: video/mp2t\r\nConnection: close\r\n\r\n");
        FILE *in = fopen(f, "rb"); fseek(in, 0, SEEK_END); const size_t tenth = (size_t)ftell(in) / 200; rewind(in); char *t = malloc(tenth); size_t k; while ((k = fread(t, 1, tenth, in)) && send(c, t, k, 0) == (ssize_t)k) usleep(100000); free(t); fclose(in);
    }
    return NULL;
}
static double until_it_plays(const char *path, double *head) { // seconds until the TV has the beginning of the picture
    struct timespec a, b; clock_gettime(CLOCK_MONOTONIC, &a); const int s = socket(AF_INET, SOCK_STREAM, 0); struct sockaddr_in to = {.sin_family = AF_INET, .sin_port = htons(port), .sin_addr.s_addr = htonl(INADDR_LOOPBACK)}; assert(!connect(s, (void *)&to, sizeof to));
    dprintf(s, "GET %s HTTP/1.1\r\nHost: x\r\n\r\n", path); char t[16384]; size_t n = 0; double at = 0; *head = 0;
    for (ssize_t k; n < 100000 && (k = recv(s, t, sizeof t, 0)) > 0;) { clock_gettime(CLOCK_MONOTONIC, &b); at = (double)(b.tv_sec - a.tv_sec) + (double)(b.tv_nsec - a.tv_nsec) / 1e9; if (!n) *head = at; n += (size_t)k; }
    close(s); assert(n >= 100000); return at;
}
static void a_channel_waits_for_its_seconds_in_hand(void) {
    const int d = socket(AF_INET, SOCK_STREAM, 0); struct sockaddr_in a = {.sin_family = AF_INET, .sin_addr.s_addr = htonl(INADDR_LOOPBACK)}; socklen_t l = sizeof a; assert(!bind(d, (void *)&a, l) && !listen(d, 8) && !getsockname(d, (void *)&a, &l));
    pthread_t t; pthread_create(&t, NULL, slow_provider, (void *)(intptr_t)d); pthread_detach(t); char u[64], q[128], p[96]; snprintf(u, sizeof u, "http://127.0.0.1:%d/1", ntohs(a.sin_port)); double head[2], at[2];
    for (int i = 0; i < 2; i++) { play_channel(u, i * 8, q); at[i] = until_it_plays(q, &head[i]); }
    if (!(at[1] > at[0] + 2 && at[1] < at[0] + 9 && head[1] < head[0] + 1)) { printf("in hand: plays after %.1f s, with eight seconds after %.1f s; first word after %.1f and %.1f s\n", at[0], at[1], head[0], head[1]); abort(); }
    play("aac.mkv", p); int c; get(p, NULL, &c); assert(c == 200); shutdown(d, SHUT_RDWR); close(d); // the slow one is let go
}
static void a_question_before_the_stream_starts_none(void) { // a TV asks with HEAD first, more than once
    char p[96], q[128]; int c, flow; long long from; play("ac3.mkv", p); get(p, NULL, &c); sibling(p, "0.mkv", q);
    for (int i = 0; i < 2; i++) assert(!ask("HEAD", q, NULL, &c) && c == 200 && strstr(top, "video/x-matroska") && strstr(top, "contentFeatures.dlna.org: "));
    serve_length(&from, &flow); assert(flow == 0); assert(get(q, NULL, &c) > 4000000 && strstr(top, "contentFeatures.dlna.org: "));
    assert(!ask("HEAD", "/x/1/0.mkv", NULL, &c) && c == 404);
}
static void a_tv_gets_it_as_a_broadcast(void) { // an old Samsung takes no Matroska without an end
    char p[96], q[128], o[200], *b; int c, flow; long long from; play("ac3.mkv", p); get(p, NULL, &c); sibling(p, "12500.ts", q);
    assert(!ask("HEAD", q, NULL, &c) && c == 200 && strstr(top, "video/mpeg")); serve_length(&from, &flow); assert(flow == 0);
    const size_t n = get(q, &b, &c); assert(c == 200 && strstr(top, "video/mpeg") && n > 500000 && !(n % 188) && b[0] == 0x47 && b[188] == 0x47); free(b); serve_length(&from, &flow); assert(from == 12000 && flow == 1);
    assert(!probe(q, "stream=codec_name", o) && strstr(o, "h264") && strstr(o, "aac"));
    play("hevc.mkv", p); sibling(p, "0.ts", q); assert(!probe(q, "stream=codec_name", o) && strstr(o, "h264"));
    play("live.ts", p); sibling(p, "0.ts", q); assert(get(q, &b, &c) > 500000 && c == 200 && b[0] == 0x47); free(b);
}
static double stamp(const char *b, size_t n, bool last) { // the first or last time of a picture in a broadcast, in seconds
    double t = -1;
    for (size_t i = 0; i + 188 <= n; i += 188) {
        const uint8_t *p = (const uint8_t *)b + i; assert(p[0] == 0x47); if (!(p[1] & 0x40) || !(p[3] & 0x10)) continue;
        const uint8_t *e = p + 4 + (p[3] & 0x20 ? 1 + p[4] : 0); if (e + 14 > p + 188 || e[0] || e[1] || e[2] != 1 || (e[3] & 0xF0) != 0xE0 || !(e[7] & 0x80)) continue;
        t = (double)(((int64_t)(e[9] >> 1 & 7) << 30) | e[10] << 22 | (e[11] >> 1) << 15 | e[12] << 7 | e[13] >> 1) / 9e4; if (!last) return t;
    }
    return t;
}
static void a_tv_gets_a_film_as_one_file(void) { // an old Samsung shows a length only when it can look at the end of a file
    char p[96], q[128], *b; int c, flow; long long from, all = 0; play("ac3.mkv", p); get(p, NULL, &c); sibling(p, "film.ts", q); const double length = (double)serve_length(&from, &flow) / 1e3;
    assert(!ask("HEAD", q, NULL, &c) && c == 200 && strstr(top, "DLNA.ORG_OP=01") && strstr(top, "Accept-Ranges: bytes") && sscanf(strstr(top, "Content-Length: "), "Content-Length: %lld", &all) == 1 && !(all % 188));
    size_t n = get(q, &b, &c); assert(c == 200 && n == (size_t)all); const double zero = stamp(b, n, false); assert(fabs(stamp(b, n, true) - zero - length) < 0.5);
    // It gets all it was promised, or a TV blames the network; and every byte stands for its time, not only the first and the last.
    for (int k = 1; k < 4; k++) { const size_t at = n / 188 * (size_t)k / 4 * 188; const double t = stamp(b + at, n - at, false) - zero; if (fabs(t - length * k / 4) > 4) { printf("%d: %f of %f\n", k, t, length); abort(); } }
    free(b);
    assert(serve_given() == 1); serve_length(&from, &flow); assert(from == 0 && flow == 1);
    snprintf(more, sizeof more, "Range: bytes=%lld-\r\n", all - 250000); n = get(q, &b, &c); assert(c == 206 && n == 250000 && strstr(top, "Content-Range: bytes "));
    const size_t cut = n % 188; assert(fabs(stamp(b + cut, n - cut, true) - zero - length) < 0.5); free(b); serve_length(&from, &flow); assert(flow == 1); // its end is made up: nobody reads the source for it
    const long long most = (all / 10 * 9 / 188 + 1) * 188; int before; serve_length(&from, &before); // it looks there before it goes anywhere
    { int s = socket(AF_INET, SOCK_STREAM, 0); struct sockaddr_in a = {.sin_family = AF_INET, .sin_port = htons(port), .sin_addr.s_addr = htonl(INADDR_LOOPBACK)}; assert(!connect(s, (void *)&a, sizeof a)); char r[300]; int k = snprintf(r, sizeof r, "GET %s HTTP/1.1\r\nRange: bytes=%lld-\r\n\r\n", q, most); send(s, r, (size_t)k, 0);
      static char z[132000]; size_t got = 0; ssize_t w; while (got < sizeof z && (w = recv(s, z + got, sizeof z - got, 0)) > 0) got += (size_t)w; serve_length(&from, &flow); close(s); const char *e = strstr(z, "\r\n\r\n") + 4; const size_t skip = (size_t)(188 - most % 188) % 188, left = (sizeof z - (size_t)(e - z) - skip) / 188 * 188;
      assert(got == sizeof z && fabs(stamp(e + skip, left, false) - zero - length * 0.9) < 0.5); assert(flow == before); }
    snprintf(more, sizeof more, "range: bytes=%lld-\r\n", all / 2 + 7); n = get(q, &b, &c); assert(c == 206 && n == (size_t)(all - (all / 2 + 7)));
    const size_t odd = (size_t)(188 - (all / 2 + 7) % 188) % 188; assert(fabs(stamp(b + odd, n - odd, false) - zero - length / 2) < 3); free(b);
    snprintf(more, sizeof more, "Range: bytes=0-999\r\n"); assert(get(q, NULL, &c) == 1000 && c == 206);
    snprintf(more, sizeof more, "Range: bytes=%lld-\r\n", all); get(q, NULL, &c); assert(c == 416);
    snprintf(more, sizeof more, "Range: bytes=-250000\r\n"); n = get(q, &b, &c); assert(c == 206 && n == 250000); char all_of[60], *e; snprintf(all_of, sizeof all_of, "Content-Range: bytes %lld-%lld/%lld", all - 250000, all - 1, all); assert(strstr(top, all_of)); // the last so many
    const long long parts[][2] = {{all - 250000, all - 1}, {all - 250000, all - 200000}, {all - 100001, all - 50}, {all - 1, all - 1}}; // a part of its end, with a place to stop
    for (int i = 0; i < 4; i++) { const long long f = parts[i][0], u = parts[i][1]; snprintf(more, sizeof more, "Range: bytes=%lld-%lld\r\n", f, u); n = get(q, &e, &c); if (c != 206 || n != (size_t)(u - f + 1) || memcmp(e, b + (f - (all - 250000)), n)) { printf("end %d: %d with %zu bytes\n", i, c, n); abort(); } free(e); }
    free(b); snprintf(more, sizeof more, "Range: bytes=-0\r\n"); get(q, NULL, &c); assert(c == 416); *more = 0;
    play("live.ts", p); sibling(p, "film.ts", q); get(q, NULL, &c); assert(c == 404);
}
static void with_empty_words(const char *from, const char *to) { // every key picture begins with a unit of one byte, as some films have it
    char u[512]; AVFormatContext *in = NULL, *out = NULL; snprintf(u, sizeof u, "%s/%s", dir, from); assert(!avformat_open_input(&in, u, NULL, NULL) && avformat_find_stream_info(in, NULL) >= 0);
    snprintf(u, sizeof u, "%s/%s", dir, to); assert(avformat_alloc_output_context2(&out, NULL, "matroska", u) >= 0 && avio_open(&out->pb, u, AVIO_FLAG_WRITE) >= 0);
    for (unsigned i = 0; i < in->nb_streams; i++) { AVStream *s = avformat_new_stream(out, NULL); assert(s && avcodec_parameters_copy(s->codecpar, in->streams[i]->codecpar) >= 0); s->codecpar->codec_tag = 0; }
    assert(avformat_write_header(out, NULL) >= 0); AVPacket *p = av_packet_alloc();
    while (av_read_frame(in, p) >= 0) {
        const AVStream *s = in->streams[p->stream_index];
        if (s->codecpar->codec_type == AVMEDIA_TYPE_VIDEO && p->flags & AV_PKT_FLAG_KEY) { const int n = p->size; assert(!av_grow_packet(p, 5) && !av_packet_make_writable(p)); memmove(p->data + 5, p->data, (size_t)n); memcpy(p->data, "\0\0\0\1\6", 5); }
        av_packet_rescale_ts(p, s->time_base, out->streams[p->stream_index]->time_base); p->pos = -1; assert(av_interleaved_write_frame(out, p) >= 0);
    }
    av_write_trailer(out); av_packet_free(&p); avio_closep(&out->pb); avformat_free_context(out); avformat_close_input(&in);
}
static void a_film_with_empty_units_is_still_a_picture(void) { // the muxer took their length for a start code and left the picture as it was
    char p[96], q[128], o[200]; with_empty_words("ac3.mkv", "units.mkv"); play("units.mkv", p); get(p, NULL, &(int){0});
    sibling(p, "0.ts", q); probe(q, "stream=width", o); assert(atoi(o) > 100); sibling(p, "film.ts", q); probe(q, "stream=width", o); assert(atoi(o) > 100);
}
static void a_new_flow_ends_the_old(void) {
    char p[96], q[300]; int c; play("ac3.mkv", p); get(p, NULL, &c); sibling(p, "0.mkv", q); int s = socket(AF_INET, SOCK_STREAM, 0); struct sockaddr_in a = {.sin_family = AF_INET, .sin_port = htons(port), .sin_addr.s_addr = htonl(INADDR_LOOPBACK)};
    int small = 4096; setsockopt(s, SOL_SOCKET, SO_RCVBUF, &small, sizeof small); assert(!connect(s, (void *)&a, sizeof a)); char r[400]; const int k = snprintf(r, sizeof r, "GET %s HTTP/1.1\r\n\r\n", q); send(s, r, k, 0); usleep(200000); // reads nothing
    char u[128]; sibling(p, "16000.mkv", u); assert(get(u, NULL, &c) > 100000); size_t n = 0; static char z[65536]; ssize_t w; while ((w = recv(s, z, sizeof z, 0)) > 0) n += w; close(s); assert(n < 4000000);
}
/// What stands in a film: a sum over its picture, and its words one after another.
static uint64_t inside(const char *file, int words, char out[400]) {
    AVFormatContext *in = NULL; assert(!avformat_open_input(&in, file, NULL, NULL)); AVPacket *p = av_packet_alloc(); uint64_t sum = 0; *out = 0;
    while (av_read_frame(in, p) >= 0) { if (!p->stream_index) for (int i = 0; i < p->size; i++) sum = sum * 31 + p->data[i]; else if (p->stream_index == words) snprintf(out + strlen(out), 400 - strlen(out), "%.*s|", p->size, p->data); av_packet_unref(p); }
    av_packet_free(&p); avformat_close_input(&in); return sum;
}
static void a_tv_gets_a_film_with_its_words_as_it_is(void) {
    char u[512], p[96], q[128], *b, *is; int c; bool l; char w[24]; size_t h; snprintf(u, sizeof u, "%s/many.mkv", dir); FILE *f = fopen(u, "rb"); fseek(f, 0, SEEK_END); const size_t size = (size_t)ftell(f); rewind(f); is = malloc(size); assert(fread(is, 1, size, f) == size); fclose(f);
    serve_play(u, "t", (struct repack_want){"tur", 2, REPACK_BEST, false, true, 0}, p); sibling(p, "film.mkv", q);
    ask("HEAD", q, NULL, &c); char want[60]; snprintf(want, sizeof want, "Content-Length: %zu\r\n", size); assert(c == 200 && strstr(top, want) && strstr(top, "video/x-mkv"));
    struct repack_buf t = {0}; assert(serve_tracks(&t)); assert(memmem(t.p, t.n, "a\t2\tfre\t\t1", 10) && memmem(t.p, t.n, "s\t3\teng\t\t0", 10) && memmem(t.p, t.n, "s\t4\ttur\t\t1", 10)); free(t.p);
    assert(get(q, &b, &c) == size && c == 200); size_t other = 0; for (size_t i = 0; i < size; i++) other += b[i] != is[i]; assert(other > 1 && other < 199);
    snprintf(u, sizeof u, "%s/got.mkv", dir); f = fopen(u, "wb"); fwrite(b, 1, size, f); fclose(f); AVFormatContext *in = NULL; assert(!avformat_open_input(&in, u, NULL, NULL) && in->nb_streams == 3);
    assert(in->streams[1]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO && !strcmp(av_dict_get(in->streams[1]->metadata, "language", NULL, 0)->value, "fre") && !strcmp(av_dict_get(in->streams[2]->metadata, "language", NULL, 0)->value, "tur") && in->streams[2]->disposition & AV_DISPOSITION_DEFAULT); avformat_close_input(&in);
    char *e; snprintf(more, sizeof more, "Range: bytes=%zu-\r\n", size / 2); assert(get(q, &e, &c) == size - size / 2 && c == 206 && !memcmp(e, b + size / 2, size - size / 2)); free(e); snprintf(more, sizeof more, "Range: bytes=-1000\r\n"); assert(get(q, &e, &c) == 1000 && c == 206 && !memcmp(e, b + size - 1000, 1000)); free(e); snprintf(more, sizeof more, "Range: bytes=-%zu\r\n", size * 2); assert(get(q, NULL, &c) == size && c == 206); snprintf(more, sizeof more, "Range: bytes=%zu-\r\n", size); get(q, NULL, &c); assert(c == 416); more[0] = 0;
    serve_now(w, &l, &h); assert(!h); // no pieces were made for it
    sibling(p, "8000.ts", q); assert(get(q, &e, &c) > 1000000 && c == 200 && e[0] == 0x47); free(e); free(b); free(is); // the old way still goes
    play("many.mkv", p); sibling(p, "film.mkv", q); get(q, NULL, &c); assert(c == 404); snprintf(u, sizeof u, "%s/many.mkv", dir); serve_play(u, "t", (struct repack_want){"tur", REPACK_BEST, REPACK_NONE, false, true, 0}, p); sibling(p, "film.mkv", q); get(q, NULL, &c); assert(c == 404); t = (struct repack_buf){0}; assert(!serve_tracks(&t) && memmem(t.p, t.n, "s\t4\ttur\t\t0", 10)); free(t.p);
}
static void a_tv_gets_words_without_commands(void) {
    char from[512], to[512], p[96], q[128], was[400], got[400], *b; int c; snprintf(from, sizeof from, "%s/one.mkv", dir); snprintf(to, sizeof to, "%s/one_got.mkv", dir);
    serve_play(from, "t", (struct repack_want){"tur", REPACK_BEST, REPACK_BEST, false, true, 0}, p); sibling(p, "film.mkv", q); const size_t n = get(q, &b, &c); assert(c == 200); FILE *f = fopen(to, "wb"); fwrite(b, 1, n, f); fclose(f); free(b);
    const uint64_t picture = inside(from, 2, was); assert(picture && !strcmp(was, "<i>Şu</i> <çok> iyi\n{\\an8}iki satır & bir|ğüöı|son|")); assert(inside(to, 2, got) == picture && !strcmp(got, "<i>Şu</i> <çok> iyi\niki satır & bir|ğüöı|son|"));
}
static int knock(const char *path, const char *line, int patience) { // asks, and leaves the answer lying there; `patience` in ms for each reading
    const int s = socket(AF_INET, SOCK_STREAM, 0); struct sockaddr_in a = {.sin_family = AF_INET, .sin_port = htons(port), .sin_addr.s_addr = htonl(INADDR_LOOPBACK)}; assert(!connect(s, (void *)&a, sizeof a));
    const struct timeval t = {.tv_sec = patience / 1000, .tv_usec = patience % 1000 * 1000}; setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, &t, sizeof t); dprintf(s, "GET %s HTTP/1.1\r\nHost: x\r\n%s\r\n", path, line); return s;
}
static double clock_now(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return (double)t.tv_sec + (double)t.tv_nsec / 1e9; }
static void a_tv_that_looks_ahead_is_let_go(void) { // between its look at nine tenths and the film from there the source was closed, and then read
    char p[96], q[128], b[4096], l[80]; int c; long long all = 0; play("ac3.mkv", p); sibling(p, "film.ts", q); assert(!ask("HEAD", q, NULL, &c) && c == 200); sscanf(strstr(top, "Content-Length: "), "Content-Length: %lld", &all);
    snprintf(l, sizeof l, "Range: bytes=%lld-\r\n", all / 10 * 9); const int s = knock(q, l, 9000); assert(recv(s, b, sizeof b, 0) > 0); const struct timeval t = {.tv_usec = 200000}; setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, &t, sizeof t); while (recv(s, b, sizeof b, 0) > 0) {}
    serve_drop(); usleep(1500000); close(s);
}
static void a_tv_that_pauses_holds_no_line(void) { // it takes nothing for minutes; the source is closed at once all the same
    char p[96], q[128]; play("ac3.mkv", p); sibling(p, "0.ts", q); const int s = knock(q, "", 200); usleep(1500000); const double from = clock_now(); serve_drop(); assert(clock_now() - from < 2); close(s);
}
// A provider that keeps the line but sends no more after `most` bytes; from the word `no` on it hangs up and refuses everybody.
static struct { const char *file; long most; int door; atomic_bool no; atomic_int refused, lines; } strict;
static void *strict_line(void *arg) {
    const int c = (int)(intptr_t)arg; char q[2048]; size_t n = 0; ssize_t k; setsockopt(c, SOL_SOCKET, SO_NOSIGPIPE, &(int){1}, sizeof(int)); while (n < sizeof q - 1 && (k = recv(c, q + n, sizeof q - 1 - n, 0)) > 0) { n += (size_t)k; q[n] = 0; if (strstr(q, "\r\n\r\n")) break; }
    if (strict.no) { strict.refused++; dprintf(c, "HTTP/1.1 403 No\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"); shutdown(c, SHUT_WR); usleep(100000); close(c); strict.lines--; return NULL; }
    char u[512]; snprintf(u, sizeof u, "%s/%s", dir, strict.file); FILE *f = fopen(u, "rb"); fseek(f, 0, SEEK_END); const long all = ftell(f); long at = 0; const char *r = strcasestr(q, "range: bytes="); if (r) at = atol(r + 13);
    if (strict.most) dprintf(c, "HTTP/1.1 200 OK\r\nContent-Type: video/mp2t\r\nConnection: close\r\n\r\n"); else dprintf(c, "HTTP/1.1 206 Part\r\nContent-Range: bytes %ld-%ld/%ld\r\nContent-Length: %ld\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n", at, all - 1, all, all - at);
    fseek(f, at, SEEK_SET); char b[4096]; size_t m; while (!strict.no && !(strict.most && at >= strict.most) && (m = fread(b, 1, sizeof b, f)) && send(c, b, m, 0) == (ssize_t)m) at += (long)m;
    while (!strict.no && strict.most && recv(c, b, 1, MSG_DONTWAIT)) usleep(20000);
    fclose(f); close(c); strict.lines--; return NULL;
}
static void *strict_provider(void *arg) { const int d = (int)(intptr_t)arg; for (int c; (c = accept(d, NULL, NULL)) >= 0;) { strict.lines++; pthread_t t; pthread_create(&t, NULL, strict_line, (void *)(intptr_t)c); pthread_detach(t); } return NULL; }
static void open_strict(const char *file, long most, char u[64]) {
    struct sockaddr_in a = {.sin_family = AF_INET, .sin_addr.s_addr = htonl(INADDR_LOOPBACK)}; socklen_t l = sizeof a; strict.door = socket(AF_INET, SOCK_STREAM, 0); strict.file = file; strict.most = most; strict.no = false; strict.refused = 0;
    assert(!bind(strict.door, (void *)&a, l) && !listen(strict.door, 8) && !getsockname(strict.door, (void *)&a, &l)); pthread_t t; pthread_create(&t, NULL, strict_provider, (void *)(intptr_t)strict.door); pthread_detach(t); snprintf(u, 64, "http://127.0.0.1:%d/1", ntohs(a.sin_port));
}
static void close_strict(void) { serve_drop(); shutdown(strict.door, SHUT_RDWR); close(strict.door); while (strict.lines) usleep(20000); }
static void has_failed(const char *want, double within) {
    const double from = clock_now(); char w[24]; bool l; size_t h; while (serve_now(w, &l, &h) != SERVE_FAILED && clock_now() < from + within) usleep(20000);
    if (serve_now(w, &l, &h) != SERVE_FAILED || strcmp(w, want) || strict.refused != 1) { printf("refused: state %d '%s' after %.1f s and %d calls\n", serve_now(w, &l, &h), w, clock_now() - from, (int)strict.refused); abort(); }
}
static void a_refusal_on_the_way_ends_it_at_once(void) { // the word tells the app that asking again is of no use
    char u[64], p[96], q[128]; int c; open_strict("many.mkv", 0, u); serve_play(u, "t", (struct repack_want){"tur", 2, REPACK_BEST, false, true, 0}, p); sibling(p, "film.mkv", q); assert(!ask("HEAD", q, NULL, &c) && c == 200);
    strict.no = true; const double from = clock_now(); get(q, NULL, &c); assert(c == 200 && clock_now() - from < 5); has_failed("refused", 1); close_strict();
    open_strict("ac3.mkv", 0, u); serve_play(u, "t", (struct repack_want){"tur", REPACK_BEST, REPACK_BEST, false, false, 0}, p); get(p, NULL, &c); assert(c == 200); strict.no = true; sibling(p, "0.mkv", q); get(q, NULL, &c); has_failed("refused", 5); close_strict();
}
static void a_reader_who_waits_sees_the_end(void) { // no piece has come yet when the source is closed
    char u[64], p[96], q[128], w[24], b[400]; bool l; size_t h; struct stat st; snprintf(b, sizeof b, "%s/live.ts", dir); assert(!stat(b, &st)); open_strict("live.ts", st.st_size / 12, u);
    serve_play(u, "t", (struct repack_want){"tur", REPACK_BEST, REPACK_BEST, true, false, 0}, p); sibling(p, "0.ts", q); for (int i = 0; i < 400 && serve_now(w, &l, &h) == SERVE_OPENING; i++) usleep(20000);
    if (serve_now(w, &l, &h) != SERVE_READY || h) { printf("waiting: state %d '%s', %zu bytes\n", serve_now(w, &l, &h), w, h); abort(); }
    int s[4]; for (int i = 0; i < 4; i++) s[i] = knock(q, "", 5000); usleep(300000); strict.no = true; has_failed("refused", 5); for (int i = 0; i < 4; i++) { const ssize_t n = recv(s[i], b, 12, 0); assert(n == 12 && !memcmp(b + 9, "503", 3)); close(s[i]); } close_strict();
}
int main(int c, char **v) { // DIR [PART]: 2 is the one that mostly waits, 1 the others
    dir = v[1]; const int part = c > 2 ? atoi(v[2]) : 0; port = serve_start("127.0.0.1"); assert(port); int n = 0;
    if (!part || part == 2) { a_channel_waits_for_its_seconds_in_hand(); n++; }
    if (!part || part == 1) { words_come_beside_the_picture(); a_film_without_a_table_waits_for_its_reader(); a_film_is_one_whole_list(); a_slow_reader_slows_the_source(); a_channel_moves_on(); one_stream_from_any_point(); a_channel_flows_too(); what_is_there_already_goes_to_the_tv(); a_question_before_the_stream_starts_none(); a_tv_gets_it_as_a_broadcast(); a_tv_gets_a_film_as_one_file(); a_film_with_empty_units_is_still_a_picture(); a_tv_gets_a_film_with_its_words_as_it_is(); a_tv_gets_words_without_commands(); a_new_flow_ends_the_old(); a_tv_that_looks_ahead_is_let_go(); a_tv_that_pauses_holds_no_line(); a_refusal_on_the_way_ends_it_at_once(); a_reader_who_waits_sees_the_end(); a_wrong_path_gets_404(); an_old_stream_is_gone(); a_refusal_has_its_reason(); quick_changes_end_well(); dropped_means_closed(); another_address_gets_nothing(); n += 25; }
    printf("serve: %d ok\n", n); return !n;
}
