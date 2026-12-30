// The size in a picture's address.
#undef NDEBUG
#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
#include "shell.h"

static void is(const char *from, const char *want) {
    char b[256]; snprintf(b, sizeof b, "%s", from);
    const size_t n = app_sharper(b, sizeof b);
    if (strcmp(b, want) || n != strlen(want)) { printf("%s\n", b); abort(); }
}
static void a_small_one_is_asked_for_larger(void) {
    is("http://image.tmdb.org/t/p/w185/a.jpg", "http://image.tmdb.org/t/p/w500/a.jpg");
    is("https://image.tmdb.org/t/p/w92/a.jpg", "https://image.tmdb.org/t/p/w500/a.jpg");
}
static void all_others_stay(void) {
    const char *same[] = { "", "http://image.tmdb.org/t/p/w500/a.jpg", "http://image.tmdb.org/t/p/w780/a.jpg", "http://image.tmdb.org/t/p/original/a.jpg",
        "http://image.tmdb.org/t/p/w300_and_h450_bestv2/a.jpg", "http://image.tmdb.org/t/p/w/a.jpg", "http://image.tmdb.org/t/p/w185", "http://h/t/p/w185/a.jpg" };
    for (size_t i = 0; i < sizeof same / sizeof *same; i++) is(same[i], same[i]);
}
static void without_room_it_stays(void) { char b[] = "http://image.tmdb.org/t/p/w92/a.jpg"; assert(app_sharper(b, sizeof b) == sizeof b - 1 && strstr(b, "/w92/")); }

int main(void) { a_small_one_is_asked_for_larger(); all_others_stay(); without_room_it_stays(); puts("picture: 3 ok"); }
