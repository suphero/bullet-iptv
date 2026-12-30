#include "shell.h"
#include "list_store.h"
#include <pthread.h>
#include <string.h>

/* The Blood runtime: a thread of ours enters it before calling Blood. */
extern int32_t blood_thread_enter(void);
extern void blood_thread_leave(void);
extern int32_t blood_last_trap_code(void);
extern uint64_t app_catalog(const uint8_t *index, size_t len, uint64_t source_len);

bool app_list_ready(uint8_t payload[12]) {
    const uint32_t version = list_version();
    size_t len = 0;
    uint64_t source = 0;
    const uint8_t *index = version ? list_index(version, &len, &source) : NULL;
    if (!index || blood_thread_enter() != 0) return false;
    const uint64_t box = app_catalog(index, len, source);
    const bool ok = box && blood_last_trap_code() == 0;
    blood_thread_leave();
    memcpy(payload, &box, 8);
    memcpy(payload + 8, &version, 4);
    return ok;
}

static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t more = PTHREAD_COND_INITIALIZER;
static struct app_picture waiting[APP_WAITING];
static size_t count;

uint32_t app_want_poster(uint32_t rec, uint32_t version, uint32_t at, uint32_t len) {
    uint32_t lost = APP_NONE;
    pthread_mutex_lock(&lock);
    if (count == APP_WAITING) {
        lost = waiting[0].rec;
        memmove(waiting, waiting + 1, --count * sizeof *waiting);
    }
    waiting[count++] = (struct app_picture){ rec, version, at, len };
    pthread_cond_signal(&more);
    pthread_mutex_unlock(&lock);
    return lost;
}

/* Only plain characters: a space or a letter outside ASCII is no address. */
static size_t plain_url(uint32_t version, uint32_t at, uint32_t len, char *url, size_t cap) {
    url[0] = 0;
    if (!list_url(version, at, len, url, cap)) url[0] = 0;
    size_t n = 0;
    for (; url[n]; n++) if ((unsigned char)url[n] <= ' ' || (unsigned char)url[n] > 126) { url[0] = 0; return 0; }
    return n;
}
size_t app_picture_address(uint32_t version, uint32_t at, uint32_t len, char *out, size_t cap) { return len && plain_url(version, at, len, out, cap) ? app_sharper(out, cap) : (size_t)(out[0] = 0); }
const char *app_instead;
uint32_t app_address(uint32_t version, uint32_t at, uint32_t len, uint8_t *out, size_t cap) {
    if (app_instead && strcmp(app_instead, "-") && strlen(app_instead) <= cap) { memcpy(out, app_instead, strlen(app_instead)); return (uint32_t)strlen(app_instead); }
    return cap ? (uint32_t)plain_url(version, at, len, (char *)out, cap) : 0;
}

struct app_picture app_next_poster(char *url, size_t cap) {
    pthread_mutex_lock(&lock);
    while (count == 0) pthread_cond_wait(&more, &lock);
    const struct app_picture p = waiting[--count];
    pthread_mutex_unlock(&lock);
    app_picture_address(p.version, p.at, p.len, url, cap);
    return p;
}
