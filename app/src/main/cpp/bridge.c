#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "tinyasr.h"
#include "tinylid.h"
#define FN(r, n) JNIEXPORT r JNICALL Java_app_tasr_Native_##n
#define STR(s) (*e)->GetStringUTFChars(e, s, NULL)
#define REL(j, c) (*e)->ReleaseStringUTFChars(e, j, c)

static void fail(JNIEnv *e, const char *msg) {
    (*e)->ThrowNew(e, (*e)->FindClass(e, "java/lang/RuntimeException"), msg);
}
static uint8_t *slurp(const char *path, size_t *len) {
    FILE *f = fopen(path, "rb");
    if (!f) return NULL;
    fseek(f, 0, SEEK_END); long n = ftell(f); rewind(f);
    uint8_t *b = malloc(n);
    if (b && fread(b, 1, n, f) != (size_t)n) { free(b); b = NULL; }
    fclose(f); *len = n; return b;
}
FN(jlong, load)(JNIEnv *e, jobject o, jstring asr, jstring vad) {
    char err[512] = "model load failed";
    const char *a = STR(asr), *v = STR(vad);
    tinyasr_models *m = tinyasr_load_file(a, v, err, sizeof err);
    REL(asr, a); REL(vad, v);
    if (!m) fail(e, err); else tinyasr_set_threads(m, 2);
    return (jlong)(intptr_t)m;
}
FN(void, free)(JNIEnv *e, jobject o, jlong m) { tinyasr_free((tinyasr_models *)(intptr_t)m); }

FN(jstring, detect)(JNIEnv *e, jobject o, jstring lid, jstring vad, jfloatArray pcm, jint n) {
    const char *lp = STR(lid), *vp = STR(vad);
    size_t ll = 0, vl = 0;
    uint8_t *lb = slurp(lp, &ll), *vb = slurp(vp, &vl);
    REL(lid, lp); REL(vad, vp);
    char lang[32] = ""; float p;
    TinylidModel *m = lb ? tinylid_load(lb, ll) : NULL;
    if (m) {
        if (vb) tinylid_set_vad(m, vb, vl);
        jfloat *a = (*e)->GetFloatArrayElements(e, pcm, NULL);
        tinylid_detect(m, a, n, "fa,en,ar", lang, sizeof lang, &p);
        (*e)->ReleaseFloatArrayElements(e, pcm, a, JNI_ABORT);
        tinylid_free(m);
    }
    free(lb); free(vb);
    return (*e)->NewStringUTF(e, lang);
}
FN(jlong, start)(JNIEnv *e, jobject o, jlong m, jstring lang) {
    char err[512] = "cannot start";
    const char *l = STR(lang);
    tinyasr_file *f = tinyasr_file_new((tinyasr_models *)(intptr_t)m, l, 0, err, sizeof err);
    REL(lang, l);
    if (!f) fail(e, err);
    return (jlong)(intptr_t)f;
}
FN(void, push)(JNIEnv *e, jobject o, jlong f, jfloatArray pcm, jint n) {
    jfloat *a = (*e)->GetFloatArrayElements(e, pcm, NULL);
    tinyasr_file_push((tinyasr_file *)(intptr_t)f, a, n);
    (*e)->ReleaseFloatArrayElements(e, pcm, a, JNI_ABORT);
}
FN(void, finish)(JNIEnv *e, jobject o, jlong f) { tinyasr_file_finish((tinyasr_file *)(intptr_t)f); }
FN(jbyteArray, next)(JNIEnv *e, jobject o, jlong f) {
    const char *s = tinyasr_file_next((tinyasr_file *)(intptr_t)f);
    if (!s) return NULL;
    jsize n = strlen(s);
    jbyteArray r = (*e)->NewByteArray(e, n);
    (*e)->SetByteArrayRegion(e, r, 0, n, (const jbyte *)s);
    return r;
}
FN(void, close)(JNIEnv *e, jobject o, jlong f) { tinyasr_file_free((tinyasr_file *)(intptr_t)f); }

static jbyteArray bytes(JNIEnv *e, const char *s) {
    if (!s) return NULL;
    jsize n = strlen(s);
    jbyteArray r = (*e)->NewByteArray(e, n);
    (*e)->SetByteArrayRegion(e, r, 0, n, (const jbyte *)s);
    return r;
}
FN(jlong, sNew)(JNIEnv *e, jobject o, jlong m, jstring lang) {
    char err[512] = "cannot start";
    const char *l = STR(lang);
    tinyasr_session *s = tinyasr_session_new((tinyasr_models *)(intptr_t)m, l, NULL, 0, 0, err, sizeof err);
    REL(lang, l);
    if (!s) fail(e, err);
    return (jlong)(intptr_t)s;
}
FN(jbyteArray, sPush)(JNIEnv *e, jobject o, jlong s, jfloatArray pcm, jint n) {
    jfloat *a = (*e)->GetFloatArrayElements(e, pcm, NULL);
    const char *r = tinyasr_session_push((tinyasr_session *)(intptr_t)s, a, n);
    (*e)->ReleaseFloatArrayElements(e, pcm, a, JNI_ABORT);
    return bytes(e, r);
}
FN(jbyteArray, sFinish)(JNIEnv *e, jobject o, jlong s) { return bytes(e, tinyasr_session_finish((tinyasr_session *)(intptr_t)s)); }
FN(void, sFree)(JNIEnv *e, jobject o, jlong s) { tinyasr_session_free((tinyasr_session *)(intptr_t)s); }
