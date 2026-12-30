#include "guide_store.h"
#include "list_store.h"
#include "shell.h"
#include <android/log.h>
#include <jni.h>

void app_note(const uint8_t *line, size_t n) {
    __android_log_print(ANDROID_LOG_INFO, "IPTV", "%.*s", (int)n, (const char *)line);
}

extern float app_zoom(uint32_t percent, float side);
static jfloat JNICALL screen_zoom(JNIEnv *env, jclass c, jint percent, jfloat side) {
    (void)env; (void)c;
    return app_zoom((uint32_t)percent, side);
}

static void JNICALL instead(JNIEnv *env, jclass c, jstring address) { (void)c; app_instead = (*env)->GetStringUTFChars(env, address, NULL); }
static jint JNICALL open_list(JNIEnv *env, jclass c, jstring dir) {
    (void)c;
    const char *d = (*env)->GetStringUTFChars(env, dir, NULL);
    if (!d) return LIST_IO;
    const jint r = (jint)list_open(d);
    (*env)->ReleaseStringUTFChars(env, dir, d);
    return r;
}
static jint JNICALL use_list(JNIEnv *env, jclass c, jstring dir) {
    (void)c;
    const char *d = (*env)->GetStringUTFChars(env, dir, NULL);
    if (!d) return LIST_IO;
    const jint r = (jint)list_use(d);
    (*env)->ReleaseStringUTFChars(env, dir, d);
    return r;
}
static JavaVM *the_vm;
static jclass native_class;
static jmethodID ask_method, link_method;
void app_ask(uint32_t what) {
    JNIEnv *env = NULL;
    if (!the_vm || (*the_vm)->GetEnv(the_vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK) return;
    (*env)->CallStaticVoidMethod(env, native_class, ask_method, (jint)what);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
}

void app_link(uint32_t op, uint32_t gen, const uint8_t *data, size_t n) {
    if (app_instead && (op == APP_LINK_KEEP_HOUSE || op == APP_LINK_DIAL)) return; // a measurement leaves no trace in what the person watched, and never plays on the box
    JNIEnv *env = NULL;
    if (!the_vm || (*the_vm)->GetEnv(the_vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK) return;
    jbyteArray b = (*env)->NewByteArray(env, (jsize)n);
    if (b) {
        (*env)->SetByteArrayRegion(env, b, 0, (jsize)n, (const jbyte *)data);
        (*env)->CallStaticVoidMethod(env, native_class, link_method, (jint)op, (jint)gen, b);
        (*env)->DeleteLocalRef(env, b);
    }
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
}

/* The list in use as it was given, for reading; NULL without one. Good until the second list from now. */
static jobject JNICALL list_as_bytes(JNIEnv *env, jclass c) {
    (void)c;
    size_t len;
    const uint8_t *at = list_bytes(list_version(), &len);
    return at && len ? (*env)->NewDirectByteBuffer(env, (void *)at, (jlong)len) : NULL;
}

/* answer: the file with what the account said about its series, or NULL. counts: how many entries there were and are. announced: the length its sender gave, -1 when unknown, -2 for a file of this device. */
static jint JNICALL offer(JNIEnv *env, jclass c, jstring dir, jstring file, jlong announced, jstring answer, jlongArray counts) {
    (void)c;
    const char *d = (*env)->GetStringUTFChars(env, dir, NULL);
    const char *f = d ? (*env)->GetStringUTFChars(env, file, NULL) : NULL;
    const char *a = f && answer ? (*env)->GetStringUTFChars(env, answer, NULL) : NULL;
    struct list_offer out = { 0 };
    const enum list_result r = f ? (announced == -2 ? list_offer(d, f, &out) : list_arrived_with(d, f, announced, a, &out)) : LIST_IO;
    if (a) (*env)->ReleaseStringUTFChars(env, answer, a);
    if (f) (*env)->ReleaseStringUTFChars(env, file, f);
    if (d) (*env)->ReleaseStringUTFChars(env, dir, d);
    const jlong n[2] = { (jlong)out.before, (jlong)out.now };
    (*env)->SetLongArrayRegion(env, counts, 0, 2, n);
    return r == LIST_OK ? (jint)out.verdict : -1;
}
static jint JNICALL accept_list(JNIEnv *env, jclass c, jstring dir) {
    (void)c;
    const char *d = (*env)->GetStringUTFChars(env, dir, NULL);
    if (!d) return LIST_IO;
    const jint r = (jint)list_accept(d);
    (*env)->ReleaseStringUTFChars(env, dir, d);
    return r;
}
static void JNICALL discard(JNIEnv *env, jclass c, jstring dir) {
    (void)c;
    const char *d = (*env)->GetStringUTFChars(env, dir, NULL);
    if (!d) return;
    list_discard(d);
    (*env)->ReleaseStringUTFChars(env, dir, d);
}
static jbyteArray JNICALL ready(JNIEnv *env, jclass c) {
    (void)c;
    uint8_t p[12];
    if (!app_list_ready(p)) return NULL;
    jbyteArray out = (*env)->NewByteArray(env, sizeof p);
    if (out) (*env)->SetByteArrayRegion(env, out, 0, sizeof p, (const jbyte *)p);
    return out;
}
static jstring JNICALL picture(JNIEnv *env, jclass c, jint version, jint at, jint len) {
    (void)c;
    char url[2048];
    return app_picture_address((uint32_t)version, (uint32_t)at, (uint32_t)len, url, sizeof url) ? (*env)->NewStringUTF(env, url) : NULL;
}
static jstring JNICALL next(JNIEnv *env, jclass c, jintArray rec) {
    (void)c;
    char url[2048];
    const struct app_picture p = app_next_poster(url, sizeof url);
    const jint r[2] = { (jint)p.rec, (jint)p.version };
    (*env)->SetIntArrayRegion(env, rec, 0, 2, r);
    return url[0] ? (*env)->NewStringUTF(env, url) : NULL;
}

static jint JNICALL make_guide(JNIEnv *env, jclass c, jobjectArray files, jlong now_s, jlong past_s, jstring out) {
    (void)c;
    enum { MOST = 4 };
    const char *f[MOST];
    jstring names[MOST];
    jint n = 0, r = GUIDE_IO;
    const jint all = (*env)->GetArrayLength(env, files);
    const char *o = (*env)->GetStringUTFChars(env, out, NULL);
    for (; o && n < all && n < MOST; n++) {
        names[n] = (jstring)(*env)->GetObjectArrayElement(env, files, n);
        f[n] = names[n] ? (*env)->GetStringUTFChars(env, names[n], NULL) : NULL;
        if (!f[n]) break;
    }
    if (n && n == all) r = (jint)guide_make(f, (size_t)n, (uint64_t)now_s, (uint64_t)past_s, o);
    while (n--) (*env)->ReleaseStringUTFChars(env, names[n], f[n]);
    if (o) (*env)->ReleaseStringUTFChars(env, out, o);
    return r;
}
static jbyteArray url_for(JNIEnv *env, jbyteArray address, size_t (*what)(const uint8_t *, size_t, uint8_t *, size_t)) {
    uint8_t out[8192];
    const jsize n = (*env)->GetArrayLength(env, address);
    jbyte *a = (*env)->GetByteArrayElements(env, address, NULL);
    const size_t len = a ? what((const uint8_t *)a, (size_t)n, out, sizeof out) : 0;
    if (a) (*env)->ReleaseByteArrayElements(env, address, a, JNI_ABORT);
    jbyteArray r = (*env)->NewByteArray(env, (jsize)len);
    if (r) (*env)->SetByteArrayRegion(env, r, 0, (jsize)len, (const jbyte *)out);
    return r;
}
/// Where an account can be asked when it ends, or nothing; and what it answered.
static jbyteArray JNICALL ends_url(JNIEnv *env, jclass c, jbyteArray address) { (void)c; return url_for(env, address, list_ends_url); }
/// Where the same account tells about its series.
static jbyteArray JNICALL covers_url(JNIEnv *env, jclass c, jbyteArray address) { (void)c; return url_for(env, address, list_covers_url); }
static jlong JNICALL ends_in(JNIEnv *env, jclass c, jbyteArray answer) {
    (void)c;
    const jsize n = (*env)->GetArrayLength(env, answer);
    jbyte *a = (*env)->GetByteArrayElements(env, answer, NULL);
    const uint64_t at = a ? list_ends_in((const uint8_t *)a, (size_t)n) : LIST_ENDS_ODD;
    if (a) (*env)->ReleaseByteArrayElements(env, answer, a, JNI_ABORT);
    return (jlong)at; // the two that are no time come as -1 and -2
}

static jint JNICALL take_guide(JNIEnv *env, jclass c, jstring file, jstring out) {
    (void)c;
    const char *f = (*env)->GetStringUTFChars(env, file, NULL), *o = f ? (*env)->GetStringUTFChars(env, out, NULL) : NULL;
    const jint r = o ? (jint)guide_take(f, o) : GUIDE_IO;
    if (o) (*env)->ReleaseStringUTFChars(env, out, o);
    if (f) (*env)->ReleaseStringUTFChars(env, file, f);
    return r;
}

/* The library hides its symbols, so natives are registered instead of looked up. */
int32_t app_register(uint64_t vm_bits) {
    JavaVM *vm = (JavaVM *)(uintptr_t)vm_bits;
    JNIEnv *env = NULL;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK) return -1;
    jclass c = (*env)->FindClass(env, "ev/iptv/app/Native");
    if (!c) return -1;
    the_vm = vm;
    native_class = (*env)->NewGlobalRef(env, c);
    ask_method = (*env)->GetStaticMethodID(env, c, "ask", "(I)V");
    link_method = (*env)->GetStaticMethodID(env, c, "link", "(II[B)V");
    if (!native_class || !ask_method || !link_method) return -1;
    static const JNINativeMethod natives[] = {
        { "zoom", "(IF)F", (void *)screen_zoom },
        { "listOpen", "(Ljava/lang/String;)I", (void *)open_list },
        { "listUse", "(Ljava/lang/String;)I", (void *)use_list },
        { "listOffer", "(Ljava/lang/String;Ljava/lang/String;JLjava/lang/String;[J)I", (void *)offer },
        { "listBytes", "()Ljava/nio/ByteBuffer;", (void *)list_as_bytes },
        { "listDiscard", "(Ljava/lang/String;)V", (void *)discard },
        { "listAccept", "(Ljava/lang/String;)I", (void *)accept_list },
        { "listReady", "()[B", (void *)ready },
        { "guideMake", "([Ljava/lang/String;JJLjava/lang/String;)I", (void *)make_guide },
        { "endsUrl", "([B)[B", (void *)ends_url },
        { "coversUrl", "([B)[B", (void *)covers_url },
        { "endsIn", "([B)J", (void *)ends_in },
        { "guideTake", "(Ljava/lang/String;Ljava/lang/String;)I", (void *)take_guide },
        { "instead", "(Ljava/lang/String;)V", (void *)instead },
        { "picture", "(III)Ljava/lang/String;", (void *)picture },
        { "nextPoster", "([I)Ljava/lang/String;", (void *)next },
    };
    return (*env)->RegisterNatives(env, c, natives, sizeof natives / sizeof natives[0]);
}
