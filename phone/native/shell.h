/* What the Blood screens call in both shells, and what the shells call in Blood. */
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>

enum { APP_LIST_READY = 1, APP_LIST_MISSING = 2, APP_POSTER = 3, APP_SCROLL_TEST = 4, APP_OPEN_TAB = 5, APP_LIST_NEWS = 6, APP_LINK = 7, APP_GLASS = 8, APP_BAR = 9, APP_WINDOW = 10, APP_GUIDE_READY = 11, APP_EDGE = 12 };
/* What app_ask asks for; TAKING and UNREADABLE go beside enum list_verdict in APP_LIST_NEWS. */
enum { APP_ASK_CHOOSE = 1, APP_ASK_ACCEPT = 2, APP_ASK_DISCARD = 3, APP_ASK_SCAN = 4, APP_ASK_PRIVACY = 5, APP_ASK_LICENCES = 6, APP_ASK_SETTINGS = 7 /* the system's, where the home's network is allowed */ };
#define APP_PAGE_PRIVACY "https://github.com/suphero/bullet-iptv/blob/main/PRIVACY.md"
#define APP_PAGE_LICENCES "https://github.com/suphero/bullet-iptv/blob/main/THIRD-PARTY-NOTICES.md"
enum { APP_TAKING = 7, APP_UNREADABLE = 8 };
enum { APP_NONE = 0xFFFFFFFF, APP_WAITING = 64 };

/* One line for the log, numbers only. Each shell has its own. */
void app_note(const uint8_t *line, size_t n);
/* A wish of the person, on the thread that draws. Returns at once. */
void app_ask(uint32_t what);

/* First byte of APP_LINK; then the connection's number as u32 (little end first), then what belongs to it. */
enum { APP_LINK_TICK, APP_LINK_CONNECTED, APP_LINK_BYTES, APP_LINK_CLOSED, APP_LINK_FOUND, APP_LINK_OPEN, APP_LINK_CODE, APP_LINK_SLEEP, APP_LINK_WAKE, APP_LINK_NO_CAMERA, APP_LINK_PRESS, APP_LINK_OWN, APP_LINK_ASK, APP_LINK_HOUSE, APP_LINK_LIST, APP_LINK_CAST_FOUND, APP_LINK_CAST_UP, APP_LINK_CAST_SAID, APP_LINK_CAST_DOWN, APP_LINK_SERVED, APP_LINK_FILE, APP_LINK_NETWORK /* number 1: the system hides the home's network from this app, 0: it does not */ };
enum { APP_LINK_DIAL = 1, APP_LINK_SEND = 2, APP_LINK_HANG_UP = 3, APP_LINK_BROWSE = 4, APP_LINK_KEEP = 5, APP_LINK_FORGET = 6, APP_LINK_NOW = 7 /* what plays, for the lock screen; number 1: on this device itself, 0: on a TV */, APP_LINK_PLAYER = 8, APP_LINK_BARS = 9, APP_LINK_KEEP_HOUSE = 10, APP_LINK_LISTS = 11, APP_LINK_CAST_DIAL = 12, APP_LINK_CAST_SEND = 13, APP_LINK_CAST_HANG_UP = 14, APP_LINK_SERVE = 15, APP_LINK_CAST_FIND = 16, APP_LINK_SHARE = 17, APP_LINK_SPEAK = 18, APP_LINK_SLIDE = 19, APP_LINK_BACKUP = 21 /* 1 saves the body (the file's name, a line end, the file), 2 reads one: APP_LINK_FILE gets "saved", "failed", "big" or "text" and the file behind a line end */, APP_LINK_LATER = 20 /* one more tick, after as many milliseconds as the number says */ };
/* The number of an APP_LINK_LISTS order; see renew.blood, guide.blood and lists.blood. */
enum { APP_LIST_GET = 1, APP_LIST_PUT, APP_LIST_FETCH, APP_LIST_ADDRESS, APP_LIST_ENTER, APP_LIST_TELL, APP_LIST_STOP, APP_GUIDE_GET, APP_GUIDE_FETCH, APP_GUIDE_ADDRESS, APP_GUIDE_ENTER, APP_GUIDE_TELL, APP_GUIDE_STOP, APP_LIST_USE, APP_LIST_DROP, APP_LIST_PLACE, APP_LIST_NAME, APP_LIST_GUIDE, APP_LIST_ENDS };
/* What the connection to the box needs. Returns at once. The data may hold the token: never log it. */
void app_link(uint32_t op, uint32_t gen, const uint8_t *data, size_t n);

/* Decodes the index of the list in use, on any thread. Fills in the payload of APP_LIST_READY; false when there is no list. */
bool app_list_ready(uint8_t payload[12]);

/* Lists name TMDB's pictures in sizes down to 92 points wide. The same picture is there with 500; larger ones stay. Gives the length. */
static inline size_t app_sharper(char *url, size_t cap) {
    const size_t n = strlen(url);
    char *w = strstr(url, "://image.tmdb.org/t/p/w");
    if (!w) return n;
    w += 23;
    size_t digits = 0; int wide = 0;
    while (digits < 4 && w[digits] >= '0' && w[digits] <= '9') wide = wide * 10 + w[digits++] - '0';
    if (!digits || w[digits] != '/' || wide >= 500 || n - digits + 3 >= cap) return n;
    memmove(w + 3, w + digits, strlen(w + digits) + 1);
    memcpy(w, "500", 3);
    return n - digits + 3;
}

struct app_picture { uint32_t rec, version, at, len; };
/* Queues a picture. When 64 wait already, the oldest is thrown away and its entry returned, else APP_NONE. */
uint32_t app_want_poster(uint32_t rec, uint32_t version, uint32_t at, uint32_t len);
/* Writes the address of an entry; how long it is, 0 without one that can be used. */
extern const char *app_instead; // for measuring: the address given for every entry; "-": the real ones. Set: nothing is kept, the box is never dialed
uint32_t app_address(uint32_t version, uint32_t at, uint32_t len, uint8_t *out, size_t cap);
/* The same for a picture of the list, whatever is measured. */
size_t app_picture_address(uint32_t version, uint32_t at, uint32_t len, char *out, size_t cap);
/* Waits for the newest request and gives its address; an empty one when it has none that can be used. */
struct app_picture app_next_poster(char *url, size_t cap);
