#include "desk.h"
#include "serve.h"
#include <arpa/inet.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <time.h>
#include <unistd.h>

struct order { struct order *next; uint32_t turn; char *url; int sound, words, live, tv, ahead; uint8_t *jpeg; size_t size; }; // neither address nor picture: drop
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER; static pthread_cond_t news = PTHREAD_COND_INITIALIZER;
static struct order *first; static char guest[INET_ADDRSTRLEN]; static desk_says tell;

/// This device's own address on the way to the guest. Nothing is sent.
static bool own_address(const char *to, char out[INET_ADDRSTRLEN]) {
    struct sockaddr_in a = {.sin_family = AF_INET, .sin_port = htons(9)}; socklen_t l = sizeof a; const int s = socket(AF_INET, SOCK_DGRAM, 0);
    const bool ok = s >= 0 && inet_pton(AF_INET, to, &a.sin_addr) == 1 && !connect(s, (struct sockaddr *)&a, sizeof a) && !getsockname(s, (struct sockaddr *)&a, &l) && inet_ntop(AF_INET, &a.sin_addr, out, INET_ADDRSTRLEN);
    if (s >= 0) close(s);
    return ok;
}
static void nap(long ms) { // under the lock
    struct timespec t; clock_gettime(CLOCK_REALTIME, &t); t.tv_nsec += ms * 1000000; t.tv_sec += t.tv_nsec / 1000000000; t.tv_nsec %= 1000000000;
    pthread_cond_timedwait(&news, &lock, &t);
}
static void *work(void *arg) {
    (void)arg; uint32_t turn = 0; char at[180] = "", who[INET_ADDRSTRLEN], mine[INET_ADDRSTRLEN], fed[INET_ADDRSTRLEN] = ""; int port = 0; /* `fed`: whom the door was opened for */ bool open = false, said = false; int flows = 0, given = 0;
    for (;;) {
        pthread_mutex_lock(&lock);
        while (!first || (first->url && !guest[0])) { if (open) { nap(said ? 200 : 50); break; } pthread_cond_wait(&news, &lock); }
        struct order *o = first && (!first->url || guest[0]) ? first : NULL; if (o) first = o->next;
        memcpy(who, guest, sizeof who); pthread_mutex_unlock(&lock);
        if (o && o->jpeg) {
            if (!open && who[0]) {
                char path[96], text[180]; if (!port || strcmp(who, fed)) { port = own_address(who, mine) ? serve_start(who) : 0; strcpy(fed, who); }
                if (port && serve_picture(o->jpeg, o->size, path)) { snprintf(text, sizeof text, "slide\nhttp://%s:%d%s", mine, port, path); tell(o->turn, text); }
            }
        } else if (o && !o->url) { serve_stop(); port = 0; open = false; tell(o->turn, "dropped"); }
        else if (o) {
            char path[96] = ""; turn = o->turn; said = false; flows = given = 0;
            port = own_address(who, mine) ? serve_start(who) : 0; strcpy(fed, who); if (port) serve_play(o->url, "Bullet IPTV", (struct repack_want){"tur", o->sound, o->words, o->live, o->tv, o->ahead}, path);
            open = path[0]; if (open) snprintf(at, sizeof at, "served\nhttp://%s:%d%.*s", mine, port, (int)(strrchr(path, '/') + 1 - path), path); else tell(turn, "broke\nunreachable");
        } else if (open) {
            char why[24], text[40]; bool live; size_t held; const enum serve_state s = serve_now(why, &live, &held);
            if (s == SERVE_FAILED) { open = false; snprintf(text, sizeof text, "broke\n%s", why); tell(turn, text); }
            else if (s == SERVE_READY) {
                long long from; int flow; const long long length = serve_length(&from, &flow);
                if (!said) {
                    said = true; struct repack_buf t = {0}; const bool words = serve_tracks(&t); char *all = malloc(t.n + 240);
                    if (all) { snprintf(all, t.n + 240, "%s\n%lld\n%d\n%.*s", at, length, words, (int)t.n, t.p ? (const char *)t.p : ""); tell(turn, all); }
                    free(all); free(t.p);
                }
                if (flow != flows) { flows = flow; snprintf(text, sizeof text, "from\n%lld", from); tell(turn, text); }
                const int done = serve_given(); if (done == flows && done != given) { given = done; tell(turn, "all"); }
            }
        }
        if (o) { free(o->url); free(o->jpeg); free(o); }
    }
    return NULL;
}
void desk_open(desk_says says) { pthread_t p; tell = says; if (!pthread_create(&p, NULL, work, NULL)) pthread_detach(p); }
void desk_guest(const char *ip) { pthread_mutex_lock(&lock); snprintf(guest, sizeof guest, "%s", ip); pthread_cond_broadcast(&news); pthread_mutex_unlock(&lock); }
void desk_order(uint32_t turn, const char *body, size_t n) {
    const bool drop = n == 4 && !memcmp(body, "drop", 4), open = n > 5 && !memcmp(body, "open\n", 5); if (!drop && !open) return;
    struct order *o = calloc(1, sizeof *o); if (!o) return;
    o->turn = turn; if (open && !(o->url = strndup(body + 5, n - 5))) { free(o); return; }
    o->sound = o->words = REPACK_BEST; char *e = open ? strchr(o->url, '\n') : NULL; if (e) { *e = 0; sscanf(e + 1, "%d\n%d\n%d\n%d\n%d", &o->sound, &o->words, &o->live, &o->tv, &o->ahead); }
    pthread_mutex_lock(&lock); struct order **p = &first; while (*p) p = &(*p)->next;
    if (drop) for (p = &first; *p;) { struct order *x = *p; if (x->url) { *p = x->next; free(x->url); free(x); } else p = &x->next; } // not begun, so never opened
    *p = o; pthread_cond_broadcast(&news); pthread_mutex_unlock(&lock);
}
void desk_picture(uint32_t n, const uint8_t *jpeg, size_t size) {
    struct order *o = calloc(1, sizeof *o); if (!o) return;
    o->turn = n; o->size = size; if (!(o->jpeg = malloc(size ? size : 1))) { free(o); return; } memcpy(o->jpeg, jpeg, size);
    pthread_mutex_lock(&lock); struct order **p = &first; while (*p) p = &(*p)->next;
    *p = o; pthread_cond_broadcast(&news); pthread_mutex_unlock(&lock);
}
