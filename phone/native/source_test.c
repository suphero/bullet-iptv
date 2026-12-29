#include "source.h"
#include <arpa/inet.h>
#include <assert.h>
#include <libavutil/error.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

// A provider that counts its lines. "/go" sends to "/film"; with `slow` an answer from the middle says nothing for a while.
enum { SIZE = 12 << 20 };
static int port; static atomic_int lines, most, asked, went, stale; static atomic_int told, usual, named; static atomic_bool slow, no; // `told`: how often it was told all that the list says; `usual`: how often our own name and nothing else. `stale`: the addresses it was sent to so far, up to this one, are good no more
static uint8_t at(int64_t i) { return (uint8_t)(i * 31 + (i >> 9)); }
static bool has(const char *q, const char *name, const char *value) { // once, and just this
    const char *at = strcasestr(q, name); const size_t n = strlen(name), v = strlen(value); return at && !strncmp(at + n, value, v) && at[n + v] == '\r' && !strcasestr(at + n, name);
}
static void *line(void *o) {
    const int c = (int)(intptr_t)o; const int now = ++lines; if (now > most) most = now;
    char q[2048]; size_t n = 0; ssize_t k; while (n < sizeof q - 1 && (k = recv(c, q + n, sizeof q - 1 - n, 0)) > 0) { n += (size_t)k; q[n] = 0; if (strstr(q, "\r\n\r\n")) break; }
    long long from = 0; const char *r = strcasestr(q, "Range: bytes="); if (r) from = atoll(r + 13); char h[300]; asked++; named += has(q, "User-Agent: ", "t") && has(q, "Referer: ", "http://r/"); told += has(q, "User-Agent: ", "Mine/1.0 (x)") && has(q, "Referer: ", "http://r/?a=b,c") && has(q, "Cookie: ", "k=v; l=w") && has(q, "Authorization: ", "Basic eA=="); usual += has(q, "User-Agent: ", "t") && !strcasestr(q, "Referer: ") && !strcasestr(q, "Cookie: ") && !strcasestr(q, "Authorization: ");
    const char *token = strstr(q, "/film?");
    if (no || (token && atoi(token + 6) <= stale)) { k = snprintf(h, sizeof h, "HTTP/1.1 403 No\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"); send(c, h, (size_t)k, 0); }
    else if (!strncmp(q, "GET /go", 7)) { went++; k = snprintf(h, sizeof h, "HTTP/1.1 302 Go\r\nLocation: http://127.0.0.1:%d/film?%d\r\nContent-Length: 0\r\nConnection: close\r\n\r\n", port, (int)went); send(c, h, (size_t)k, 0); }
    else {
        k = snprintf(h, sizeof h, "HTTP/1.1 206 Part\r\nContent-Range: bytes %lld-%d/%d\r\nAccept-Ranges: bytes\r\nContent-Length: %lld\r\nConnection: close\r\n\r\n", from, SIZE - 1, SIZE, SIZE - from); send(c, h, (size_t)k, 0);
        if (slow && from) sleep(3);
        uint8_t b[4096]; while (from < SIZE) { int m = 0; for (; m < (int)sizeof b && from + m < SIZE; m++) b[m] = at(from + m); if (send(c, b, (size_t)m, 0) <= 0) break; from += m; }
    }
    shutdown(c, SHUT_WR); char x; while (recv(c, &x, 1, 0) > 0) {} lines--; close(c); return NULL; // it counts until the other side is gone
}
static void *door(void *o) {
    for (;;) { const int c = accept((int)(intptr_t)o, NULL, NULL), on = 1; if (c < 0) return NULL; setsockopt(c, SOL_SOCKET, SO_NOSIGPIPE, &on, sizeof on); pthread_t t; pthread_create(&t, NULL, line, (void *)(intptr_t)c); pthread_detach(t); }
}
static struct source *film(const char *path) { char u[300]; int e; snprintf(u, sizeof u, "http://127.0.0.1:%d%s", port, path); most = asked = went = told = usual = named = 0; struct source *s = source_open(u, "t", NULL, &e); assert(s && source_size(s) == SIZE); return s; }
static void right(struct source *s, int turn, int64_t from, int n) { uint8_t b[50000]; while (n > 0) { const int k = source_read(s, turn, from, b, n < (int)sizeof b ? n : (int)sizeof b); assert(k > 0); for (int i = 0; i < k; i++) assert(b[i] == at(from + i)); from += k; n -= k; } }
static void rest(void) { for (int i = 0; i < 300 && lines; i++) usleep(10000); assert(!lines); }

static void there_is_never_a_second_line(void) {
    struct source *s = film("/film"); right(s, SOURCE_ANY, 0, 300000); right(s, SOURCE_ANY, 8 << 20, 100000); right(s, SOURCE_ANY, 6 << 20, 100000); right(s, SOURCE_ANY, SIZE - 9, 9);
    uint8_t b; assert(source_read(s, SOURCE_ANY, SIZE, &b, 1) == AVERROR_EOF); source_close(s); rest(); assert(asked == 4 && most == 1);
}
static void beginning_and_end_are_asked_for_once(void) {
    struct source *s = film("/film"); right(s, SOURCE_ANY, 0, 100000); right(s, SOURCE_ANY, SIZE - 70000, 10); source_finish(s); assert(asked == 2);
    for (int i = 0; i < 3; i++) { right(s, SOURCE_KEPT, 0, 100000); right(s, SOURCE_KEPT, SIZE - 70000, 70000); }
    uint8_t b; assert(!source_read(s, SOURCE_KEPT, 5 << 20, &b, 1)); assert(asked == 2); right(s, 0, 50, 3 << 20); assert(asked == 3); source_close(s); rest(); assert(most == 1);
}
static void a_little_ahead_is_read_over(void) { struct source *s = film("/film"); right(s, SOURCE_ANY, 5 << 20, 1000); right(s, SOURCE_ANY, (5 << 20) + 300000, 1000); assert(asked == 2); source_close(s); rest(); }
static void it_remembers_where_it_was_sent(void) { struct source *s = film("/go"); right(s, SOURCE_ANY, 7 << 20, 10); right(s, SOURCE_ANY, 5 << 20, 10); assert(went == 1 && asked == 4); source_close(s); rest(); assert(most == 1); }
static void *older(void *o) { uint8_t b[10]; return (void *)(intptr_t)source_read(o, 1, 5 << 20, b, 10); }
static void a_newer_reader_need_not_wait(void) {
    struct source *s = film("/film"); source_turn(s, 1); slow = true; pthread_t t; pthread_create(&t, NULL, older, s); usleep(500000); slow = false;
    source_turn(s, 2); right(s, 2, 7 << 20, 10); void *was; pthread_join(t, &was); assert((intptr_t)was < 0); source_close(s); usleep(2700000); rest();
}
static void a_refusal_is_told(void) { char u[80]; int e = 0; snprintf(u, sizeof u, "http://127.0.0.1:%d/film", port); no = true; assert(!source_open(u, "t", NULL, &e) && e == AVERROR_HTTP_FORBIDDEN); no = false; rest(); }
static void a_refusal_is_not_asked_for_again(void) {
    struct source *s = film("/film"); right(s, SOURCE_ANY, 0, 1000); no = true; uint8_t b; const int e = source_read(s, SOURCE_ANY, 7 << 20, &b, 1), had = asked;
    assert(e == AVERROR_HTTP_FORBIDDEN && had == 2); for (int i = 0; i < 3; i++) assert(source_read(s, SOURCE_ANY, (5 + i) << 20, &b, 1) == e); assert(asked == had); right(s, SOURCE_ANY, 0, 1000); no = false; source_close(s); rest();
}
static void where_it_was_sent_may_be_good_for_a_while_only(void) { // then the provider itself has not refused yet
    struct source *s = film("/go"); stale = 1; uint8_t b; assert(source_read(s, SOURCE_ANY, 7 << 20, &b, 1) < 0); right(s, SOURCE_ANY, 7 << 20, 10); assert(went == 2); stale = 0; source_close(s); rest(); assert(most == 1);
}
#define SAID "|User-Agent=Mine/1.0%20(x)&Referer=http://r/?a%3Db%2Cc&Cookie=k%3Dv; l%3Dw&Authorization=Basic%20eA%3D%3D"
static void the_server_is_told_what_the_list_says(void) { // when it is asked first, where it sends to, after a jump, and when it is asked anew
    struct source *s = film("/go" SAID); assert(asked == 2 && told == 2); right(s, SOURCE_ANY, 7 << 20, 10); assert(asked == 3 && told == 3);
    stale = went; uint8_t b; assert(source_read(s, SOURCE_ANY, 5 << 20, &b, 1) < 0); right(s, SOURCE_ANY, 5 << 20, 10); assert(went == 2 && asked == 6 && told == 6 && !usual); stale = 0; source_close(s); rest();
    s = film("/film|Referer=http://r/"); assert(asked == 1 && named == 1 && !usual); source_close(s); rest(); // our own name goes along
    s = film("/go"); right(s, SOURCE_ANY, 7 << 20, 10); assert(asked == 3 && usual == 3 && !told); source_close(s); rest(); assert(most == 1);
}
static void the_rule_for_a_broken_film(void) { // waits that grow, and an end; what moves on begins anew
    struct source_tries t = {0}; double now = 1000, all = 0, w; int n = 0; while ((w = source_again(&t, now)) >= 0) { assert(w == (n < 4 ? n + 1 : 5)); now += w; all += w; n++; } assert(all > 40 && all < 50 && n < 12 && !t.spent); t.n = 0; assert(source_again(&t, now) == 1);
}
static void the_rule_for_a_broken_channel(void) {
    struct source_tries t = {.live = true, .joined = 1000}; double now = 1001; const double want[] = {0.5, 2, 4, 8, -1}; for (int i = 0; i < 5; i++) { assert(source_again(&t, now) == want[i]); t.joined = now; now += 5; } assert(!t.spent); // it does not come back
    t = (struct source_tries){.live = true, .joined = now = 5000}; int n = 0; while (source_again(&t, now += 25) == 0.5 && ++n < 99) t.joined = now; assert(n == SOURCE_CALLS && t.spent); // it holds for a while each time, but never for long
    t = (struct source_tries){.live = true, .joined = now = 5000}; for (n = 0; n < 99 && source_again(&t, now += 90) == 0.5; n++) t.joined = now; assert(n == 99 && !t.spent); // now and then is no harm
}
static void a_demuxers_jumps_cost_nothing(void) {
    struct source *s = film("/film"); AVIOContext *io = source_avio(s); uint8_t b[16]; assert(avio_size(io) == SIZE && avio_read(io, b, 16) == 16 && b[5] == at(5));
    for (int i = 1; i < 9; i++) assert(avio_seek(io, i << 20, SEEK_SET) == i << 20); assert(asked == 1); assert(avio_read(io, b, 16) == 16 && b[0] == at(8 << 20) && asked == 2); source_avio_free(&io); source_close(s); rest();
}
int main(void) {
    const int d = socket(AF_INET, SOCK_STREAM, 0); struct sockaddr_in a = {.sin_family = AF_INET, .sin_addr.s_addr = htonl(INADDR_LOOPBACK)}; socklen_t l = sizeof a; assert(!bind(d, (void *)&a, sizeof a) && !listen(d, 9) && !getsockname(d, (void *)&a, &l)); port = ntohs(a.sin_port);
    pthread_t t; pthread_create(&t, NULL, door, (void *)(intptr_t)d); pthread_detach(t);
    there_is_never_a_second_line(); beginning_and_end_are_asked_for_once(); a_little_ahead_is_read_over(); it_remembers_where_it_was_sent(); a_newer_reader_need_not_wait(); a_refusal_is_told(); a_refusal_is_not_asked_for_again(); the_server_is_told_what_the_list_says(); where_it_was_sent_may_be_good_for_a_while_only(); the_rule_for_a_broken_film(); the_rule_for_a_broken_channel(); a_demuxers_jumps_cost_nothing();
    puts("source: 12 ok"); return 0;
}
