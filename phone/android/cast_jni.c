// Between Cast.kt and the parts that feed a Chromecast (phone/native: desk, serve, flow, repack, castwire).
#include "castwire.h"
#include "desk.h"
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>

// ffmpeg's TLS wants these two for its DTLS part, which nothing here can open: UDP is left out of the build.
struct URLContext; struct sockaddr_storage;
void ff_udp_get_last_recv_addr(struct URLContext *h, struct sockaddr_storage *a, socklen_t *n); int ff_udp_set_remote_addr(struct URLContext *h, const struct sockaddr *a, socklen_t n, int connect);
void ff_udp_get_last_recv_addr(struct URLContext *h, struct sockaddr_storage *a, socklen_t *n) { (void)h; (void)a; *n = 0; }
int ff_udp_set_remote_addr(struct URLContext *h, const struct sockaddr *a, socklen_t n, int connect) { (void)h; (void)a; (void)n; (void)connect; return -1; }

static JavaVM *vm; static jclass wire; static jmethodID told;

static void says(uint32_t turn, const char *text) { // on the desk's own thread, which stays attached
    static _Thread_local JNIEnv *env;
    if (!env && (*vm)->AttachCurrentThreadAsDaemon(vm, &env, NULL) != JNI_OK) { env = NULL; return; }
    jstring t = (*env)->NewStringUTF(env, text); if (!t) { (*env)->ExceptionClear(env); return; }
    (*env)->CallStaticVoidMethod(env, wire, told, (jint)turn, t);
    if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionDescribe(env); (*env)->ExceptionClear(env); }
    (*env)->DeleteLocalRef(env, t);
}
static void JNICALL start(JNIEnv *e, jclass c) { (void)e; (void)c; desk_open(says); }
static void JNICALL set_guest(JNIEnv *e, jclass c, jstring ip) {
    (void)c; const char *s = (*e)->GetStringUTFChars(e, ip, NULL); if (s) { desk_guest(s); (*e)->ReleaseStringUTFChars(e, ip, s); }
}
static void JNICALL order(JNIEnv *e, jclass c, jint turn, jbyteArray body) {
    (void)c; const jsize n = (*e)->GetArrayLength(e, body); jbyte *b = (*e)->GetByteArrayElements(e, body, NULL);
    if (b) { desk_order((uint32_t)turn, (const char *)b, (size_t)n); (*e)->ReleaseByteArrayElements(e, body, b, JNI_ABORT); }
}
static void JNICALL picture(JNIEnv *e, jclass c, jint n, jbyteArray jpeg) {
    (void)c; const jsize k = (*e)->GetArrayLength(e, jpeg); jbyte *b = (*e)->GetByteArrayElements(e, jpeg, NULL);
    if (b) { desk_picture((uint32_t)n, (const uint8_t *)b, (size_t)k); (*e)->ReleaseByteArrayElements(e, jpeg, b, JNI_ABORT); }
}
/// "to\nlanguage\nmessage" as one message for the line, or null.
static jbyteArray JNICALL pack(JNIEnv *e, jclass c, jbyteArray body) {
    (void)c; const jsize n = (*e)->GetArrayLength(e, body); char *b = malloc((size_t)n + 1); uint8_t *o = malloc((size_t)n + 256); jbyteArray r = NULL;
    if (b && o) {
        (*e)->GetByteArrayRegion(e, body, 0, n, (jbyte *)b); b[n] = 0;
        char *ns = strchr(b, '\n'), *json = ns ? strchr(ns + 1, '\n') : NULL;
        if (json) { *ns++ = 0; *json++ = 0; const size_t k = cast_pack(ns, b, json, o, (size_t)n + 256); if (k && (r = (*e)->NewByteArray(e, (jsize)k))) (*e)->SetByteArrayRegion(e, r, 0, (jsize)k, (jbyte *)o); }
    }
    free(b); free(o); return r;
}
/// The first message in the first `n` bytes as "language\nmessage". used[0]: how long it was, 0 when it is not whole yet, -1 when broken.
static jbyteArray JNICALL unpack(JNIEnv *e, jclass c, jbyteArray from, jint n, jintArray used) {
    (void)c; jbyteArray r = NULL; struct cast_msg m; size_t k = 0; jint u = 0; jbyte *b = (*e)->GetByteArrayElements(e, from, NULL); if (!b) return NULL;
    const int got = cast_unpack((const uint8_t *)b, (size_t)n, &m, &k);
    if (got < 0) u = -1;
    else if (got && (r = (*e)->NewByteArray(e, (jsize)(m.ns_len + 1 + m.body_len)))) {
        u = (jint)k; (*e)->SetByteArrayRegion(e, r, 0, (jsize)m.ns_len, (const jbyte *)m.ns); (*e)->SetByteArrayRegion(e, r, (jsize)m.ns_len, 1, (const jbyte *)"\n");
        (*e)->SetByteArrayRegion(e, r, (jsize)m.ns_len + 1, (jsize)m.body_len, (const jbyte *)m.body);
    }
    (*e)->ReleaseByteArrayElements(e, from, b, JNI_ABORT); (*e)->SetIntArrayRegion(e, used, 0, 1, &u); return r;
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *v, void *x) {
    (void)x; vm = v; JNIEnv *e; if ((*v)->GetEnv(v, (void **)&e, JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass c = (*e)->FindClass(e, "ev/iptv/app/CastWire"); if (!c || !(wire = (*e)->NewGlobalRef(e, c)) || !(told = (*e)->GetStaticMethodID(e, c, "told", "(ILjava/lang/String;)V"))) return JNI_ERR;
    const JNINativeMethod all[] = {{"start", "()V", start}, {"guest", "(Ljava/lang/String;)V", set_guest}, {"order", "(I[B)V", order}, {"picture", "(I[B)V", picture}, {"pack", "([B)[B", pack}, {"unpack", "([BI[I)[B", unpack}};
    return (*e)->RegisterNatives(e, c, all, sizeof all / sizeof *all) ? JNI_ERR : JNI_VERSION_1_6;
}
