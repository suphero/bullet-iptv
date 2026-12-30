// Between Kotlin and the TV's list part, which Blood compiles to WebAssembly and wasm2c to C: Blood itself has no 32-bit ARM.
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include "tvlist.h"
#include "wasm-rt-exceptions.h"
#include "wasm-rt-impl.h"

enum { PIECE = 512 * 1024, HOUSE = 4 << 20, TEXT = 256 * 1024, GUIDE = 10 << 20 };

typedef struct {
  w2c_tvlist core;
  u64 tv, guide, count; // guide: the one that is being made, count: the list that is being judged; 0 without one
  u32 in, in_len, out, out_len;
  int dead;
} Tv;

// Growth can move the memory, so its base is read again on every use.
static u8 *at(Tv *t, u32 p) { return w2c_tvlist_memory(&t->core)->data + p; }

static void fail(JNIEnv *env, const char *why) { (*env)->ThrowNew(env, (*env)->FindClass(env, "java/lang/IllegalStateException"), why); }

// Runs what follows; a trap in Blood lands here. What it was changing is half done then, so the whole list has to be read anew.
#define GUARD(ret)                                                     \
  if (t->dead) { fail(env, "gone"); return ret; }                      \
  wasm_rt_trap_t trap = wasm_rt_impl_try();                            \
  if (trap) { t->dead = 1; fail(env, wasm_rt_strerror(trap)); return ret; }

// A buffer of at least n bytes inside the WebAssembly memory; 0 when there is no room.
static u32 room(Tv *t, u32 *p, u32 *len, u32 n) {
  if (*len >= n) return *p;
  if (*p) w2c_tvlist_blood_free(&t->core, *p, *len);
  *p = w2c_tvlist_blood_alloc(&t->core, n, 16);
  *len = *p ? n : 0;
  return *p;
}

// Puts bytes from Kotlin into the memory. Only called under GUARD; returns -1 when they do not fit.
static int put(JNIEnv *env, Tv *t, jbyteArray b, jint len) {
  if (!room(t, &t->in, &t->in_len, len > 0 ? len : 16)) { fail(env, "out of memory"); return -1; }
  (*env)->GetByteArrayRegion(env, b, 0, len, (jbyte *)at(t, t->in));
  return (*env)->ExceptionCheck(env) ? -1 : 0;
}

#define J(name) Java_ev_iptv_box_list_Native_##name

JNIEXPORT jlong JNICALL J(open)(JNIEnv *env, jobject self) {
  if (!wasm_rt_is_initialized()) wasm_rt_init();
  Tv *t = calloc(1, sizeof *t);
  if (!t) { fail(env, "out of memory"); return 0; }
  wasm_rt_trap_t trap = wasm_rt_impl_try();
  if (trap) { fail(env, wasm_rt_strerror(trap)); free(t); return 0; }
  wasm2c_tvlist_instantiate(&t->core);
  w2c_tvlist_0x5F_wasm_call_ctors(&t->core);
  t->tv = w2c_tvlist_tv_open(&t->core);
  return (jlong)(intptr_t)t;
}

JNIEXPORT void JNICALL J(close)(JNIEnv *env, jobject self, jlong h) {
  Tv *t = (Tv *)(intptr_t)h;
  wasm2c_tvlist_free(&t->core);
  free(t);
}

JNIEXPORT jint JNICALL J(feed)(JNIEnv *env, jobject self, jlong h, jbyteArray piece, jint len, jboolean last) {
  Tv *t = (Tv *)(intptr_t)h;
  GUARD(0)
  if (put(env, t, piece, len)) return 0;
  return (jint)w2c_tvlist_tv_feed(&t->core, t->tv, t->in, len, last);
}

JNIEXPORT jboolean JNICALL J(house)(JNIEnv *env, jobject self, jlong h, jbyteArray text) {
  Tv *t = (Tv *)(intptr_t)h;
  jint len = (*env)->GetArrayLength(env, text);
  if (len > HOUSE) return 0;
  GUARD(0)
  if (put(env, t, text, len)) return 0;
  return (jboolean)w2c_tvlist_tv_house(&t->core, t->tv, t->in, len);
}

JNIEXPORT jintArray JNICALL J(ask)(JNIEnv *env, jobject self, jlong h, jint what, jint a, jint b, jbyteArray text) {
  Tv *t = (Tv *)(intptr_t)h;
  jint len = (*env)->GetArrayLength(env, text);
  GUARD(0)
  if (put(env, t, text, len)) return 0;
  u32 n = 1024;
  for (int turn = 0; turn < 2; turn++) {
    if (!room(t, &t->out, &t->out_len, n * 4)) { fail(env, "out of memory"); return 0; }
    n = w2c_tvlist_tv_ask(&t->core, t->tv, what, a, b, t->in, len, t->out, t->out_len / 4);
    if (n * 4 <= t->out_len) break;
  }
  jintArray r = (*env)->NewIntArray(env, n);
  if (r) (*env)->SetIntArrayRegion(env, r, 0, n, (jint *)at(t, t->out));
  return r;
}

JNIEXPORT jbyteArray JNICALL J(text)(JNIEnv *env, jobject self, jlong h, jint what, jint id) {
  Tv *t = (Tv *)(intptr_t)h;
  GUARD(0)
  if (!room(t, &t->out, &t->out_len, TEXT)) { fail(env, "out of memory"); return 0; }
  u32 n = w2c_tvlist_tv_text(&t->core, t->tv, what, id, t->out, t->out_len);
  if (n > t->out_len) n = t->out_len;
  jbyteArray r = (*env)->NewByteArray(env, n);
  if (r) (*env)->SetByteArrayRegion(env, r, 0, n, (jbyte *)at(t, t->out));
  return r;
}

JNIEXPORT jint JNICALL J(countFeed)(JNIEnv *env, jobject self, jlong h, jbyteArray piece, jint len, jboolean last) {
  Tv *t = (Tv *)(intptr_t)h;
  GUARD(0)
  if (!t->count) t->count = w2c_tvlist_liste_count_open(&t->core);
  if (put(env, t, piece, len)) return 0;
  return (jint)w2c_tvlist_liste_count_feed(&t->core, t->count, t->in, len, last);
}

// How many entries were counted, and the verdict, once the last piece was given.
JNIEXPORT jintArray JNICALL J(countEnd)(JNIEnv *env, jobject self, jlong h, jlong before, jboolean sized) {
  Tv *t = (Tv *)(intptr_t)h;
  GUARD(0)
  if (!t->count) t->count = w2c_tvlist_liste_count_open(&t->core);
  jint v[2] = {w2c_tvlist_liste_count_of(&t->core, t->count), w2c_tvlist_liste_count_judge(&t->core, t->count, before, sized)};
  w2c_tvlist_liste_count_close(&t->core, t->count);
  t->count = 0;
  jintArray r = (*env)->NewIntArray(env, 2);
  if (r) (*env)->SetIntArrayRegion(env, r, 0, 2, v);
  return r;
}

JNIEXPORT jbyteArray JNICALL J(account)(JNIEnv *env, jobject self, jlong h, jbyteArray text) {
  Tv *t = (Tv *)(intptr_t)h;
  GUARD(0)
  if (put(env, t, text, (*env)->GetArrayLength(env, text))) return 0;
  if (!room(t, &t->out, &t->out_len, TEXT)) { fail(env, "out of memory"); return 0; }
  u32 n = w2c_tvlist_tv_account(&t->core, t->in, (*env)->GetArrayLength(env, text), t->out, t->out_len);
  if (n > t->out_len) n = 0;
  jbyteArray r = (*env)->NewByteArray(env, n);
  if (r) (*env)->SetByteArrayRegion(env, r, 0, n, (jbyte *)at(t, t->out));
  return r;
}

typedef u32 (*asks)(w2c_tvlist *, u32, u32, u32, u32);
static jbyteArray url_for(JNIEnv *env, Tv *t, jbyteArray address, asks what) {
  GUARD(0)
  if (put(env, t, address, (*env)->GetArrayLength(env, address))) return 0;
  if (!room(t, &t->out, &t->out_len, TEXT)) { fail(env, "out of memory"); return 0; }
  u32 n = what(&t->core, t->in, (*env)->GetArrayLength(env, address), t->out, t->out_len);
  if (n > t->out_len) n = 0;
  jbyteArray r = (*env)->NewByteArray(env, n);
  if (r) (*env)->SetByteArrayRegion(env, r, 0, n, (jbyte *)at(t, t->out));
  return r;
}

JNIEXPORT jbyteArray JNICALL J(endsUrl)(JNIEnv *env, jobject self, jlong h, jbyteArray address) { return url_for(env, (Tv *)(intptr_t)h, address, w2c_tvlist_tv_ends_url); }
JNIEXPORT jbyteArray JNICALL J(coversUrl)(JNIEnv *env, jobject self, jlong h, jbyteArray address) { return url_for(env, (Tv *)(intptr_t)h, address, w2c_tvlist_liste_covers_url); }

// The lines for what the account said about its series; empty when that is no good.
JNIEXPORT jbyteArray JNICALL J(covers)(JNIEnv *env, jobject self, jlong h, jbyteArray answer, jint len) {
  Tv *t = (Tv *)(intptr_t)h;
  GUARD(0)
  if (put(env, t, answer, len)) return 0;
  // A line says less than its part of the answer.
  if (!room(t, &t->out, &t->out_len, len > 0 ? len : 16)) { fail(env, "out of memory"); return 0; }
  u64 n = w2c_tvlist_liste_covers(&t->core, t->in, len, t->out, t->out_len);
  if (n > t->out_len) n = 0;
  jbyteArray r = (*env)->NewByteArray(env, (jsize)n);
  if (r) (*env)->SetByteArrayRegion(env, r, 0, (jsize)n, (jbyte *)at(t, t->out));
  return r;
}

JNIEXPORT jlong JNICALL J(endsIn)(JNIEnv *env, jobject self, jlong h, jbyteArray answer) {
  Tv *t = (Tv *)(intptr_t)h;
  GUARD(-1)
  if (put(env, t, answer, (*env)->GetArrayLength(env, answer))) return -1;
  return (jlong)w2c_tvlist_tv_ends_in(&t->core, t->in, (*env)->GetArrayLength(env, answer)); // the two that are no time come as -1 and -2
}

JNIEXPORT void JNICALL J(guideOpen)(JNIEnv *env, jobject self, jlong h, jlong now_s, jlong past_s) {
  Tv *t = (Tv *)(intptr_t)h;
  GUARD()
  if (t->guide) w2c_tvlist_liste_guide_close(&t->core, t->guide);
  t->guide = w2c_tvlist_liste_guide_open(&t->core, now_s);
  if (past_s) w2c_tvlist_liste_guide_past(&t->core, t->guide, past_s);
}

JNIEXPORT jint JNICALL J(guideFeed)(JNIEnv *env, jobject self, jlong h, jbyteArray piece, jint len, jboolean last) {
  Tv *t = (Tv *)(intptr_t)h;
  GUARD(0)
  if (put(env, t, piece, len)) return 0;
  return (jint)w2c_tvlist_liste_guide_feed(&t->core, t->guide, t->in, len, last);
}

JNIEXPORT void JNICALL J(guideNext)(JNIEnv *env, jobject self, jlong h) {
  Tv *t = (Tv *)(intptr_t)h;
  GUARD()
  w2c_tvlist_liste_guide_next(&t->core, t->guide);
}

// The small guide, empty when there is nothing to show; null when it would be too big.
JNIEXPORT jbyteArray JNICALL J(guideTake)(JNIEnv *env, jobject self, jlong h) {
  Tv *t = (Tv *)(intptr_t)h;
  GUARD(0)
  u64 n = 1 << 20;
  for (int turn = 0; turn < 2; turn++) {
    if (!room(t, &t->out, &t->out_len, n)) { fail(env, "out of memory"); return 0; }
    n = w2c_tvlist_liste_guide_take(&t->core, t->guide, t->out, t->out_len);
    if (n > GUIDE) return 0;
    if (n <= t->out_len) break;
  }
  jbyteArray r = (*env)->NewByteArray(env, n);
  if (r) (*env)->SetByteArrayRegion(env, r, 0, n, (jbyte *)at(t, t->out));
  return r;
}

JNIEXPORT jboolean JNICALL J(guide)(JNIEnv *env, jobject self, jlong h, jbyteArray d) {
  Tv *t = (Tv *)(intptr_t)h;
  jint len = (*env)->GetArrayLength(env, d);
  if (len > GUIDE) return 0;
  GUARD(0)
  if (put(env, t, d, len)) return 0;
  return (jboolean)w2c_tvlist_tv_guide(&t->core, t->tv, t->in, len);
}
