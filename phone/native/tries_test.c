// The rule for a broken stream. As in the box's TriesTest.kt, and what only this device's player asks.
#undef NDEBUG
#include <assert.h>
#include <stdio.h>
#include "tries.h"

static double now; static struct tries t; static enum tries_why told;
static double next(bool seen, enum tries_why why) { told = why; return tries_next(&t, now, seen, &told); }
static void new_one(void) { t = (struct tries){0}; now = 1000; }
static void plays(double seconds, bool heard) { const double was = now; for (int i = 0; i < seconds * 2; i++) { now += 0.5; tries_plays(&t, now, true, heard ? now : was); } }
static const double WAITS[] = {1, 2, 4, 8, 15, -1};

static void the_waits_grow_until_it_is_given_up(void) {
    new_one(); for (int i = 0; i < 6; i++) assert(next(true, TRIES_UNAVAILABLE) == WAITS[i]);
    assert(told == TRIES_UNAVAILABLE); // only the waits are used up: nobody else is to blame
}
static void a_steady_stream_starts_at_the_shortest_wait_again(void) {
    new_one(); now += next(true, TRIES_UNAVAILABLE); plays(9, true); assert(next(true, TRIES_UNAVAILABLE) == 2); now += 2; plays(11, true); assert(next(true, TRIES_UNAVAILABLE) == 1);
}
static void standing_still_is_not_steady(void) {
    new_one(); now += next(true, TRIES_UNAVAILABLE); plays(8, true); now += 1; tries_plays(&t, now, false, now); plays(8, true); assert(next(true, TRIES_UNAVAILABLE) == 2);
}
static void playing_from_the_buffer_is_not_steady(void) {
    new_one(); for (int i = 0; i < 6; i++) { assert(next(true, TRIES_UNAVAILABLE) == WAITS[i]); plays(20, false); }
}
/// Another device took the one connection: the provider closes the stream each time after a while.
static void a_stream_that_is_cut_again_and_again_is_given_up(void) {
    new_one(); int n = 0; for (double w; (w = next(true, TRIES_UNAVAILABLE)) >= 0; plays(12, true)) { now += w; n++; assert(n < 50); }
    assert(n == TRIES_MOST && told == TRIES_REFUSED);
    now += TRIES_SPAN; assert(next(true, TRIES_UNAVAILABLE) == 1); // the old calls are forgotten
}
static void a_cut_now_and_then_is_not(void) { new_one(); for (int i = 0; i < 50; i++) { const double w = next(true, TRIES_UNAVAILABLE); assert(w == 1); now += w; plays(90, true); } }
/// Without a network no call reaches the provider, and no other device is to blame.
static void a_network_that_comes_and_goes_is_not_counted(void) {
    new_one(); for (int i = 0; i < 20; i++) { assert(next(true, TRIES_NO_NETWORK) == 1); now += 1; plays(12, true); }
    for (int i = 0; i < 5; i++) assert(next(true, TRIES_NO_NETWORK) == WAITS[i]);
    assert(next(true, TRIES_NO_NETWORK) == -1 && told == TRIES_NO_NETWORK);
}
/// It may still count the connection that this device or another one closed a moment ago.
static void a_refusal_gets_two_tries(void) {
    for (int seen = 0; seen < 2; seen++) { new_one(); assert(next(seen, TRIES_REFUSED) == 1 && next(seen, TRIES_REFUSED) == 2 && next(seen, TRIES_REFUSED) == -1 && told == TRIES_REFUSED); }
}
/// 429: another call is just what it asks not to get.
static void too_many_calls_are_not_answered_with_one_more(void) {
    for (int seen = 0; seen < 2; seen++) { new_one(); assert(next(seen, TRIES_TOO_MANY) == -1 && told == TRIES_REFUSED); }
}
static void what_never_showed_a_picture_is_not_tried_again(void) { new_one(); assert(next(false, TRIES_UNAVAILABLE) == -1 && told == TRIES_UNAVAILABLE && next(false, TRIES_NO_NETWORK) == -1 && told == TRIES_NO_NETWORK); }
static void what_no_try_can_help_ends_at_once(void) { new_one(); assert(next(true, TRIES_NOT_FOUND) == -1 && told == TRIES_NOT_FOUND && next(true, TRIES_UNSUPPORTED) == -1 && told == TRIES_UNSUPPORTED); }
static void a_status_has_its_meaning(void) {
    static const struct { int code; enum tries_why why; } is[] = {{401, TRIES_REFUSED}, {403, TRIES_REFUSED}, {404, TRIES_NOT_FOUND}, {410, TRIES_NOT_FOUND}, {429, TRIES_TOO_MANY}, {400, TRIES_UNAVAILABLE}, {500, TRIES_UNAVAILABLE}, {503, TRIES_UNAVAILABLE}, {200, TRIES_UNSUPPORTED}, {206, TRIES_UNSUPPORTED}, {0, TRIES_UNSUPPORTED}};
    for (unsigned i = 0; i < sizeof is / sizeof *is; i++) assert(tries_status(is[i].code) == is[i].why);
}

int main(void) {
    the_waits_grow_until_it_is_given_up(); a_steady_stream_starts_at_the_shortest_wait_again(); standing_still_is_not_steady(); playing_from_the_buffer_is_not_steady(); a_stream_that_is_cut_again_and_again_is_given_up(); a_cut_now_and_then_is_not(); a_network_that_comes_and_goes_is_not_counted(); a_refusal_gets_two_tries(); too_many_calls_are_not_answered_with_one_more(); what_never_showed_a_picture_is_not_tried_again(); what_no_try_can_help_ends_at_once(); a_status_has_its_meaning();
    puts("tries: 12 ok");
}
