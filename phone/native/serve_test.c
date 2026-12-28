#include "serve.h"
#include <arpa/inet.h>
#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

static int port; static const char *dir;
static size_t get(const char *path, char **body, int *code) { // the whole answer; *code 0 when nothing came
    int s = socket(AF_INET, SOCK_STREAM, 0); struct sockaddr_in a = {.sin_family = AF_INET, .sin_port = htons(port), .sin_addr.s_addr = htonl(INADDR_LOOPBACK)}; *code = 0; if (body) *body = NULL;
    if (connect(s, (void *)&a, sizeof a)) { close(s); return 0; }
    char q[300]; int k = snprintf(q, sizeof q, "GET %s HTTP/1.1\r\nHost: x\r\n\r\n", path); send(s, q, k, 0);
    size_t n = 0, cap = 1 << 16; char *b = malloc(cap + 1); ssize_t r; while ((r = recv(s, b + n, cap - n, 0)) > 0) { n += r; if (n == cap) b = realloc(b, (cap *= 2) + 1); }
    close(s); b[n] = 0; if (n > 12) *code = atoi(b + 9);
    char *e = strstr(b, "\r\n\r\n"); size_t left = e ? n - (e + 4 - b) : 0; if (body && e) { *body = malloc(left + 1); memcpy(*body, e + 4, left + 1); } free(b); return left;
}
static void play(const char *file, char path[96]) { char u[512]; snprintf(u, sizeof u, "%s/%s", dir, file); serve_play(u, "t", (struct repack_want){"tur", REPACK_BEST, REPACK_BEST, strstr(file, ".ts") != NULL}, path); }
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
static void a_new_flow_ends_the_old(void) {
    char p[96], q[300]; int c; play("ac3.mkv", p); get(p, NULL, &c); sibling(p, "0.mkv", q); int s = socket(AF_INET, SOCK_STREAM, 0); struct sockaddr_in a = {.sin_family = AF_INET, .sin_port = htons(port), .sin_addr.s_addr = htonl(INADDR_LOOPBACK)};
    int small = 4096; setsockopt(s, SOL_SOCKET, SO_RCVBUF, &small, sizeof small); assert(!connect(s, (void *)&a, sizeof a)); char r[400]; const int k = snprintf(r, sizeof r, "GET %s HTTP/1.1\r\n\r\n", q); send(s, r, k, 0); usleep(200000); // reads nothing
    char u[128]; sibling(p, "16000.mkv", u); assert(get(u, NULL, &c) > 100000); size_t n = 0; static char z[65536]; ssize_t w; while ((w = recv(s, z, sizeof z, 0)) > 0) n += w; close(s); assert(n < 4000000);
}
int main(int c, char **v) {
    (void)c; dir = v[1]; port = serve_start("127.0.0.1"); assert(port);
    words_come_beside_the_picture(); a_film_without_a_table_waits_for_its_reader(); a_film_is_one_whole_list(); a_slow_reader_slows_the_source(); a_channel_moves_on(); one_stream_from_any_point(); a_channel_flows_too(); a_new_flow_ends_the_old(); a_wrong_path_gets_404(); an_old_stream_is_gone(); a_refusal_has_its_reason(); quick_changes_end_well(); dropped_means_closed(); another_address_gets_nothing();
    puts("serve: 14 ok");
}
