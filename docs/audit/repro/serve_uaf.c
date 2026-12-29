#include "serve.h"
#include <arpa/inet.h>
#include <netinet/in.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>
static int port;
static int dial(const char *how, const char *path, const char *more) {
    int s = socket(AF_INET, SOCK_STREAM, 0); struct sockaddr_in a = {.sin_family = AF_INET, .sin_port = htons(port), .sin_addr.s_addr = htonl(INADDR_LOOPBACK)};
    if (connect(s, (void *)&a, sizeof a)) { perror("connect"); exit(2); }
    char q[400]; int k = snprintf(q, sizeof q, "%s %s HTTP/1.1\r\nHost: x\r\n%s\r\n", how, path, more); send(s, q, k, 0); return s;
}
int main(int argc, char **argv) {
    port = serve_start("127.0.0.1"); char p[96], q[160], b[4096]; 
    serve_play(argv[1], "t", (struct repack_want){"tur", REPACK_BEST, REPACK_BEST, false, false, 0}, p);
    snprintf(q, sizeof q, "%s", p); strcpy(strrchr(q, '/') + 1, "film.ts");
    int s = dial("HEAD", q, ""); ssize_t n = recv(s, b, sizeof b - 1, MSG_WAITALL); b[n > 0 ? n : 0] = 0; close(s);
    const char *l = strstr(b, "Content-Length: "); if (!l) { printf("no length: %s\n", b); return 2; } long long size = atoll(l + 16);
    char more[80]; snprintf(more, sizeof more, "Range: bytes=%lld-\r\n", size / 10 * 9);
    s = dial("GET", q, more); n = recv(s, b, 600, MSG_WAITALL); printf("size=%lld first answer bytes=%zd: %.24s\n", size, n, b);
    struct timeval t = {.tv_usec = 200000}; setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, &t, sizeof t); long long all = n; while ((n = recv(s, b, sizeof b, 0)) > 0) all += n; printf("read %lld before the pause\n", all);
    serve_drop(); printf("dropped\n"); fflush(stdout);
    for (int i = 0; i < 10; i++) while ((n = recv(s, b, sizeof b, 0)) > 0) {} close(s); usleep(300000); serve_stop(); printf("no report\n"); return 0;
}
