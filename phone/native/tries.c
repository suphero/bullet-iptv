#include "tries.h"
#include <string.h>

static const double WAITS[] = {1, 2, 4, 8, 15};
#define STEADY 10.0 // it played for so long: its next break is a first one again

enum tries_why tries_status(int code) {
    return code == 401 || code == 403 ? TRIES_REFUSED : code == 404 || code == 410 ? TRIES_NOT_FOUND : code == 429 ? TRIES_TOO_MANY : code >= 400 ? TRIES_UNAVAILABLE : TRIES_UNSUPPORTED;
}
double tries_next(struct tries *t, double now, bool seen, enum tries_why *why) {
    while (t->made && now - t->calls[0] >= TRIES_SPAN) memmove(t->calls, t->calls + 1, sizeof *t->calls * (size_t)--t->made);
    const bool counts = *why != TRIES_NO_NETWORK; // without a network no call reaches the provider
    const bool spent = counts && t->made == TRIES_MOST;
    // It may still count the connection that this device or another one closed a moment ago, so a refusal is asked about twice.
    const int most = *why == TRIES_REFUSED ? 2 : seen && (*why == TRIES_UNAVAILABLE || *why == TRIES_NO_NETWORK) ? (int)(sizeof WAITS / sizeof *WAITS) : 0;
    if (spent || t->n >= most) {
        // A stream that is cut again and again is most likely watched on another device.
        if (*why == TRIES_TOO_MANY || (spent && *why == TRIES_UNAVAILABLE)) *why = TRIES_REFUSED;
        return -1;
    }
    const double wait = WAITS[t->n++]; t->due = t->since = now + wait;
    if (counts) t->calls[t->made++] = t->due;
    return wait;
}
void tries_plays(struct tries *t, double now, bool on, double heard) { if (!on || heard < t->due) t->since = now; else if (now - t->since > STEADY) t->n = 0; }
