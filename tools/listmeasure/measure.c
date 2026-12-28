#include "measure.h"
#include "../../core/native/list_store.h"

#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include <sys/stat.h>
#include <unistd.h>

extern uint64_t measure_searches(const uint8_t *index, size_t len, uint64_t source_len, uint64_t *out, size_t cap);
extern int32_t blood_thread_enter(void);
extern void blood_thread_leave(void);

#ifdef __APPLE__
#include <mach/mach.h>
static long memory_kb(void) {
    task_vm_info_data_t i; mach_msg_type_number_t n = TASK_VM_INFO_COUNT;
    return task_info(mach_task_self(), TASK_VM_INFO, (task_info_t)&i, &n) == 0 ? (long)(i.phys_footprint / 1024) : -1;
}
#else
static long memory_kb(void) {
    FILE *f = fopen("/proc/self/status", "r"); char line[128]; long kb = -1;
    while (f && fgets(line, sizeof line, f)) if (sscanf(line, "RssAnon: %ld", &kb) == 1) break;
    if (f) fclose(f);
    return kb;
}
#endif

static double ms(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1e3 + t.tv_nsec / 1e6; }
static atomic_long peak; static atomic_bool done;
static void *watch(void *a) { (void)a; while (!done) { long k = memory_kb(); if (k > peak) peak = k; usleep(1000); } return NULL; }

/* What the app does at every start: a fresh process, the list and its index already there. */
void measure_start(const char *dir, void (*say)(const char *)) {
    char line[200]; long base = memory_kb();
    pthread_t w; pthread_create(&w, NULL, watch, NULL);
    double t0 = ms(); int r = list_open(dir); double t1 = ms();
    size_t len = 0; uint64_t src = 0; const uint8_t *idx = list_index(list_version(), &len, &src);
    uint64_t out[64] = {0}; blood_thread_enter(); if (idx) measure_searches(idx, len, src, out, 64); blood_thread_leave();
    snprintf(line, sizeof line, "start result %d open_ms %.0f decode_ms %.1f first_search_ms %.1f peak_kb %ld", r, t1 - t0, out[0] / 1e6, out[2] / 1e6, peak - base); say(line);
    done = true; pthread_join(w, NULL); say("done");
}

void measure(const char *list, const char *dir, void (*say)(const char *)) {
    char line[200]; struct list_offer o; long base = memory_kb();
    pthread_t w; pthread_create(&w, NULL, watch, NULL);
    for (int i = 0; i < 5; i++) {
        char d[600]; snprintf(d, sizeof d, "%s/m%d", dir, i); 
        char cmd[700]; snprintf(cmd, sizeof cmd, "%s/current", d); unlink(cmd);
        mkdir(d, 0700);
        list_open(d); peak = 0;
        double t0 = ms(); int r = list_offer(d, list, &o); int a = list_accept(d); double t1 = ms();
        long import_peak = peak; double t2 = ms(); int again = list_open(d); double t3 = ms();
        size_t len = 0; uint64_t src = 0; const uint8_t *idx = list_index(list_version(), &len, &src);
        uint64_t out[64] = {0}; blood_thread_enter(); peak = 0;
        uint64_t n = idx ? measure_searches(idx, len, src, out, 64) : 0; long hold = peak; blood_thread_leave();
        snprintf(line, sizeof line, "run %d results %d %d %d verdict %d entries %llu import_ms %.0f open_ms %.0f decode_ms %.1f import_peak_kb %ld in_use_kb %ld",
                 i, r, a, again, o.verdict, (unsigned long long)o.now, t1 - t0, t3 - t2, out[0] / 1e6, import_peak - base, hold - base); say(line);
        uint64_t worst = 0; for (uint64_t q = 0; q < n; q++) { if (out[2 + q * 2] > worst) worst = out[2 + q * 2]; }
        int at = snprintf(line, sizeof line, "run %d slowest_ms %.1f medians", i, worst / 1e6);
        for (uint64_t q = 0; q < n && at < 180; q++) at += snprintf(line + at, sizeof line - (size_t)at, " %.1f", out[1 + q * 2] / 1e6);
        say(line); list_close();
        if (i == 4) { char kept[600]; snprintf(kept, sizeof kept, "%s/kept", dir); rename(d, kept); break; }
        for (int k = 0; k < 2; k++) { snprintf(cmd, sizeof cmd, k ? "%s/list-1.idx" : "%s/list-1.m3u", d); unlink(cmd); }
        snprintf(cmd, sizeof cmd, "%s/current", d); unlink(cmd); rmdir(d);
    }
    done = true; pthread_join(w, NULL); say("done");
}
