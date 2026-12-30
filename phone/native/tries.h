#pragma once
#include <stdbool.h>

/// How this device's own player takes up a broken stream again: the box's rule (Tries in play/Retry.kt), so that no device dials a provider without end.
/// Every time is in seconds, on a clock that only goes forward. It is all zeros for a stream that a person has just chosen.
enum { TRIES_MOST = 10 };
#define TRIES_SPAN 600.0 // so many calls in so many seconds, whatever happened in between
struct tries { int n, made; double calls[TRIES_MOST], due, since; };

enum tries_why { TRIES_UNAVAILABLE, TRIES_NO_NETWORK, TRIES_REFUSED, TRIES_TOO_MANY, TRIES_NOT_FOUND, TRIES_UNSUPPORTED };
/// What an HTTP status means; below 400 the server gave something that is no stream.
enum tries_why tries_status(int code);
/// Seconds to wait before the next call, or -1 to give up: `why` is then what to tell. `seen`: the stream had a picture.
double tries_next(struct tries *t, double now, bool seen, enum tries_why *why);
/// Told every moment whether it plays and when data last came: after a while the waits begin anew. What plays from its buffer proves nothing.
void tries_plays(struct tries *t, double now, bool on, double heard);
