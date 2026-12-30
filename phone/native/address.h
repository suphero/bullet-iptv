#pragma once
/// What a player is given to open: an address, and behind it what its server wants to be told, as "http://...|User-Agent=x&Referer=y" with the values
/// escaped (core/extra.blood; the box reads it in play/Address.kt). Neither is ever logged. All of it is here, so a build needs no file more for it.
#include <stdbool.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>

enum { ADDRESS_MOST = 16 };
struct address { const char *url; int n; struct { const char *name, *value; } said[ADDRESS_MOST]; char text[]; }; // everything points into `text`

static inline int address_hex(char c) { return c >= '0' && c <= '9' ? c - '0' : (c | 32) >= 'a' && (c | 32) <= 'f' ? (c | 32) - 'a' + 10 : -1; }
static inline bool address_name(const char *s) { for (; *s; s++) if (!((*s | 32) >= 'a' && (*s | 32) <= 'z') && *s != '-') return false; return true; }
/// Takes the escapes out where it stands. False when nothing is left, or something that is no header: a line end would begin one of its own.
static inline bool address_value(char *s) {
    char *to = s; const char *from = s;
    while (*from) {
        char c = *from++;
        if (c == '%') { const int a = address_hex(*from), b = a < 0 ? -1 : address_hex(from[1]); if (b < 0) return false; c = (char)(a * 16 + b); from += 2; }
        if (c < ' ' || c > '~') return false;
        *to++ = c;
    }
    *to = 0; return to > s;
}
/// Freed with free(). NULL only without memory.
static inline struct address *address_of(const char *text) {
    const size_t n = strlen(text) + 1; struct address *a = calloc(1, sizeof *a + n); if (!a) return NULL;
    memcpy(a->text, text, n); a->url = a->text;
    char *x = strchr(a->text, '|'); if (!x || !strchr(x, '=')) return a; // a bar without a header belongs to the address
    *x++ = 0;
    for (char *next; x; x = next) {
        if ((next = strchr(x, '&'))) *next++ = 0;
        char *v = strchr(x, '='); if (!v || v == x) continue;
        *v++ = 0; if (!address_name(x) || !address_value(v)) continue;
        int i = 0; while (i < a->n && strcasecmp(a->said[i].name, x)) i++;
        if (i == ADDRESS_MOST) continue;
        a->said[i].name = x; a->said[i].value = v; if (i == a->n) a->n++; // the last one counts: none goes out twice
    }
    return a;
}
/// The value of this header, or NULL.
static inline const char *address_says(const struct address *a, const char *name) { for (int i = 0; i < a->n; i++) if (!strcasecmp(a->said[i].name, name)) return a->said[i].value; return NULL; }
