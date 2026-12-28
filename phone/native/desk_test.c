#include "desk.h"
#include "serve.h"
#include <arpa/inet.h>
#include <assert.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER; static char said[4000], served[4000]; static uint32_t of; static int times; static const char *dir;
static void says(uint32_t turn, const char *t) { pthread_mutex_lock(&lock); of = turn; times++; snprintf(said, sizeof said, "%s", t); if (!strncmp(t, "served", 6)) strcpy(served, said); pthread_mutex_unlock(&lock); }
static bool heard(uint32_t turn, const char *start) { // within five seconds
    for (int i = 0; i < 500; i++) { pthread_mutex_lock(&lock); const bool y = of == turn && !strncmp(said, start, strlen(start)); pthread_mutex_unlock(&lock); if (y) return true; usleep(10000); }
    printf("turn %u: wanted '%s', have %u '%s'\n", turn, start, of, said); return false;
}
static bool heard_now(uint32_t turn) { pthread_mutex_lock(&lock); const bool y = of == turn; pthread_mutex_unlock(&lock); return y; }
static void open_(uint32_t turn, const char *file) { char b[600]; const int n = snprintf(b, sizeof b, "open\n%s/%s", dir, file); desk_order(turn, b, (size_t)n); }
static void drop(uint32_t turn) { desk_order(turn, "drop", 4); }
static int code(void) { // of the address that was said
    int p = 0; char path[200], b[64] = "", q[300]; if (sscanf(served, "served\nhttp://127.0.0.1:%d%180s", &p, path) != 2) return -1;
    strcat(path, "6000.mkv"); const int s = socket(AF_INET, SOCK_STREAM, 0); struct sockaddr_in a = {.sin_family = AF_INET, .sin_port = htons(p), .sin_addr.s_addr = htonl(INADDR_LOOPBACK)};
    if (connect(s, (void *)&a, sizeof a)) { close(s); return 0; }
    const int k = snprintf(q, sizeof q, "GET %s HTTP/1.1\r\n\r\n", path); send(s, q, k, 0); recv(s, b, 63, 0); close(s); int c = 0; sscanf(b, "HTTP/1.1 %d", &c); return c;
}

static void a_stream_waits_for_the_address(void) { open_(1, "ac3.mkv"); usleep(300000); assert(times == 0); desk_guest("127.0.0.1"); assert(heard(1, "served\nhttp://127.0.0.1:")); int w; long long l; assert(sscanf(served, "served\n%*s\n%lld\n%d", &l, &w) == 2 && l > 19500 && !w && strstr(served, "\na\t1\t")); assert(code() == 200); assert(heard(1, "from\n")); assert(atoi(said + 5) == 4000 || atoi(said + 5) == 8000); }
static void dropped_closes_the_door_too(void) { drop(1); assert(heard(1, "dropped")); assert(code() == 0); }
static void a_drop_is_answered_even_with_nothing_open(void) { drop(2); assert(heard(2, "dropped")); }
static void the_last_byte_is_told(void) { // a TV does not say whether a stream ran out or was switched off
    open_(5, "ac3.mkv"); assert(heard(5, "served\n")); assert(code() == 200); usleep(600000); assert(!strncmp(said, "from\n", 5)); // hung up on in the middle
    char q[400], url[200]; assert(sscanf(served, "served\n%180s", url) == 1); snprintf(q, sizeof q, "curl -s -o /dev/null %s16000.ts", url); assert(!system(q)); assert(heard(5, "all")); drop(5); assert(heard(5, "dropped"));
}
static void a_bad_format_says_why(void) { open_(3, "huge.mkv"); assert(heard(3, "broke\nvideo_format")); drop(3); assert(heard(3, "dropped")); }
static void nothing_there_says_why(void) { open_(4, "none.mkv"); assert(heard(4, "broke\n")); drop(4); assert(heard(4, "dropped")); }
static void quick_ones_end_with_the_last(void) { for (uint32_t i = 10; i < 20; i++) { open_(i, i & 1 ? "live.ts" : "ac3.mkv"); usleep(i * 3000); drop(i); } open_(20, "mp2.mkv"); assert(heard(20, "served\n")); assert(code() == 200); drop(20); assert(heard(20, "dropped")); }
static int fetch(const char *url, uint8_t *to, int cap) { // the status, and the body in `to`
    int p = 0; char path[200], q[300]; static uint8_t b[4096]; if (sscanf(url, "http://127.0.0.1:%d%180s", &p, path) != 2) return -1;
    const int s = socket(AF_INET, SOCK_STREAM, 0); struct sockaddr_in a = {.sin_family = AF_INET, .sin_port = htons(p), .sin_addr.s_addr = htonl(INADDR_LOOPBACK)};
    if (connect(s, (void *)&a, sizeof a)) { close(s); return 0; }
    const int k = snprintf(q, sizeof q, "GET %s HTTP/1.1\r\n\r\n", path); send(s, q, k, 0); size_t n = 0; ssize_t g; while (n < sizeof b - 1 && (g = recv(s, b + n, sizeof b - 1 - n, 0)) > 0) n += (size_t)g; b[n] = 0; close(s);
    int c = 0; sscanf((char *)b, "HTTP/1.1 %d", &c); const uint8_t *body = (uint8_t *)strstr((char *)b, "\r\n\r\n"); if (body && strstr((char *)b, "image/jpeg")) memcpy(to, body + 4, (size_t)cap); return c;
}
static void pictures_are_given_out(void) {
    char one[200], two[200]; uint8_t got[3]; desk_picture(30, (const uint8_t *)"\xff\xd8" "a", 3); assert(heard(30, "slide\nhttp://127.0.0.1:")); strcpy(one, said + 6); assert(fetch(one, got, 3) == 200 && !memcmp(got, "\xff\xd8" "a", 3));
    desk_picture(31, (const uint8_t *)"\xff\xd8" "b", 3); assert(heard(31, "slide\n")); strcpy(two, said + 6); assert(strcmp(one, two)); assert(fetch(two, got, 3) == 200 && got[2] == 'b'); assert(fetch(one, got, 3) == 200 && got[2] == 'a');
    desk_picture(32, (const uint8_t *)"\xff\xd8" "c", 3); assert(heard(32, "slide\n")); assert(fetch(one, got, 3) == 404);
    open_(33, "ac3.mkv"); assert(heard(33, "served\n")); assert(code() == 200); desk_picture(34, (const uint8_t *)"x", 1); usleep(200000); assert(!heard_now(34)); // a film is on
    drop(33); assert(heard(33, "dropped")); desk_picture(35, (const uint8_t *)"\xff\xd8" "d", 3); assert(heard(35, "slide\n")); drop(35); assert(heard(35, "dropped")); assert(fetch(two, got, 3) <= 0);
    desk_guest(""); desk_picture(36, (const uint8_t *)"x", 1); drop(37); assert(heard(37, "dropped")); desk_guest("127.0.0.1");
}
static void a_choice_goes_along(void) {
    char b[600]; int n = snprintf(b, sizeof b, "open\n%s/words.mkv\n-1\n4", dir); desk_order(21, b, (size_t)n); assert(heard(21, "served\n") && strstr(served, "\n1\na\t1") && strstr(served, "\ns\t4\ttur\t\t1\n") && strstr(served, "\ns\t3\ttur\tTam\t0\n"));
    n = snprintf(b, sizeof b, "open\n%s/words.mkv\n-1\n-2", dir); desk_order(22, b, (size_t)n); assert(heard(22, "served\n") && strstr(served, "\n0\na\t1")); drop(22); assert(heard(22, "dropped"));
}
static void another_guest_is_waited_for(void) { desk_guest(""); open_(23, "ac3.mkv"); usleep(300000); pthread_mutex_lock(&lock); const uint32_t was = of; pthread_mutex_unlock(&lock); assert(was != 23); desk_guest("127.0.0.1"); assert(heard(23, "served\n")); drop(23); assert(heard(23, "dropped")); }
static void nonsense_is_left_alone(void) { const int t = times; desk_order(30, "", 0); desk_order(30, "open", 4); desk_order(30, "dro", 3); usleep(300000); assert(times == t); }

int main(int c, char **v) {
    (void)c; dir = v[1]; desk_open(says);
    a_stream_waits_for_the_address(); dropped_closes_the_door_too(); a_drop_is_answered_even_with_nothing_open(); the_last_byte_is_told(); a_bad_format_says_why(); nothing_there_says_why(); quick_ones_end_with_the_last(); a_choice_goes_along(); another_guest_is_waited_for(); nonsense_is_left_alone(); pictures_are_given_out();
    serve_stop(); puts("11 tests ok"); return 0;
}
