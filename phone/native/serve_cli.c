// The phone's server on the Mac, for trying it with a real Chromecast. usage: serve_cli CHROMECAST_IP     then lines on stdin: a URL to serve, or "drop"
#include "serve.h"
#include <stdio.h>
#include <string.h>
#include <sys/resource.h>
int main(int c, char **v) {
    const int port = serve_start(c > 1 ? v[1] : "127.0.0.1"); setvbuf(stdout, NULL, _IOLBF, 0); printf("port %d\n", port); char l[2048], p[96], w[24]; bool live; size_t held;
    while (port && fgets(l, sizeof l, stdin)) {
        l[strcspn(l, "\n")] = 0; struct rusage u; getrusage(RUSAGE_SELF, &u);
        if (!strcmp(l, "drop")) { serve_drop(); puts("dropped"); }
        else if (!strcmp(l, "state")) { const int s = serve_now(w, &live, &held); printf("state %d %s live=%d held=%zu MB most=%ld MB\n", s, w, live, held >> 20, u.ru_maxrss >> 20); }
        else { serve_play(l, "Bullet IPTV", (struct repack_want){.lang = "tur", .sound = REPACK_BEST, .words = REPACK_BEST}, p); printf("path %s\n", p); }
    }
    serve_stop(); return 0;
}
