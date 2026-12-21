/* Thin JNI bridge for the cross-platform flat-arena Sports/EPG core. */
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>

#include "nuvio_sports_core.h"

#define MAX_QUERY_OUT 65536

static jintArray to_int_array(JNIEnv *env, const uint32_t *values, int32_t count) {
    if (count < 0) return NULL;
    jintArray out = (*env)->NewIntArray(env, count);
    if (!out) return NULL;
    if (count > 0) {
        (*env)->SetIntArrayRegion(env, out, 0, count, (const jint *)values);
        if ((*env)->ExceptionCheck(env)) { (*env)->DeleteLocalRef(env, out); return NULL; }
    }
    return out;
}

static const char *get_utf8(JNIEnv *env, jstring s, jsize *out_len) {
    if (!s) { *out_len = 0; return NULL; }
    *out_len = (*env)->GetStringUTFLength(env, s);
    return (*env)->GetStringUTFChars(env, s, NULL);
}

JNIEXPORT jlong JNICALL
Java_com_nuvio_tv_livetv_sports_SportsCoreNative_nativeCreateEpg(
    JNIEnv *env, jclass cls, jint channel_hint, jint program_hint, jint string_bytes_hint) {
    (void)env; (void)cls;
    if (channel_hint < 0 || program_hint < 0 || string_bytes_hint < 0) return 0;
    NuvioEpg *epg = nuvio_epg_create(
        (uint32_t)channel_hint, (uint32_t)program_hint, (size_t)string_bytes_hint);
    return (jlong)(intptr_t)epg;
}

JNIEXPORT void JNICALL
Java_com_nuvio_tv_livetv_sports_SportsCoreNative_nativeDestroyEpg(
    JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    if (handle != 0) nuvio_epg_destroy((NuvioEpg *)(intptr_t)handle);
}

JNIEXPORT jint JNICALL
Java_com_nuvio_tv_livetv_sports_SportsCoreNative_nativeAddChannel(
    JNIEnv *env, jclass cls, jlong handle, jstring key, jstring name) {
    (void)cls;
    if (handle == 0 || !key || !name) return NUVIO_ERR_INVALID_ARG;
    jsize key_len = 0, name_len = 0;
    const char *key_utf = get_utf8(env, key, &key_len);
    if (!key_utf) return NUVIO_ERR_OOM;
    const char *name_utf = get_utf8(env, name, &name_len);
    if (!name_utf) { (*env)->ReleaseStringUTFChars(env, key, key_utf); return NUVIO_ERR_OOM; }
    int32_t idx = nuvio_epg_add_channel(
        (NuvioEpg *)(intptr_t)handle, key_utf, (uint32_t)key_len, name_utf, (uint32_t)name_len);
    (*env)->ReleaseStringUTFChars(env, name, name_utf);
    (*env)->ReleaseStringUTFChars(env, key, key_utf);
    return (jint)idx;
}

JNIEXPORT jint JNICALL
Java_com_nuvio_tv_livetv_sports_SportsCoreNative_nativeAddProgram(
    JNIEnv *env, jclass cls, jlong handle, jint channel_idx,
    jlong start_ms, jlong stop_ms, jstring title, jstring desc) {
    (void)cls;
    if (handle == 0 || channel_idx < 0 || !title || !desc) return NUVIO_ERR_INVALID_ARG;
    jsize title_len = 0, desc_len = 0;
    const char *title_utf = get_utf8(env, title, &title_len);
    if (!title_utf) return NUVIO_ERR_OOM;
    const char *desc_utf = get_utf8(env, desc, &desc_len);
    if (!desc_utf) { (*env)->ReleaseStringUTFChars(env, title, title_utf); return NUVIO_ERR_OOM; }
    int rc = nuvio_epg_add_program(
        (NuvioEpg *)(intptr_t)handle, (uint32_t)channel_idx,
        (int64_t)start_ms, (int64_t)stop_ms,
        title_utf, (uint32_t)title_len, desc_utf, (uint32_t)desc_len);
    (*env)->ReleaseStringUTFChars(env, desc, desc_utf);
    (*env)->ReleaseStringUTFChars(env, title, title_utf);
    return (jint)rc;
}

JNIEXPORT jint JNICALL
Java_com_nuvio_tv_livetv_sports_SportsCoreNative_nativeFinalizeEpg(
    JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    if (handle == 0) return NUVIO_ERR_INVALID_ARG;
    return (jint)nuvio_epg_finalize((NuvioEpg *)(intptr_t)handle);
}

JNIEXPORT jintArray JNICALL
Java_com_nuvio_tv_livetv_sports_SportsCoreNative_nativeQueryWindow(
    JNIEnv *env, jclass cls, jlong handle, jlong from_ms, jlong to_ms, jint max_out) {
    (void)cls;
    if (handle == 0 || max_out <= 0 || max_out > MAX_QUERY_OUT) return NULL;
    uint32_t *buf = (uint32_t *)malloc((size_t)max_out * sizeof(uint32_t));
    if (!buf) return NULL;
    int32_t found = nuvio_epg_query_window(
        (const NuvioEpg *)(intptr_t)handle, (int64_t)from_ms, (int64_t)to_ms, buf, (uint32_t)max_out);
    if (found < 0) { free(buf); return NULL; }
    int32_t count = found < max_out ? found : max_out;
    jintArray out = to_int_array(env, buf, count);
    free(buf);
    return out;
}

JNIEXPORT jint JNICALL
Java_com_nuvio_tv_livetv_sports_SportsCoreNative_nativeSaveEpg(
    JNIEnv *env, jclass cls, jlong handle, jstring path) {
    (void)cls;
    if (handle == 0 || !path) return NUVIO_ERR_INVALID_ARG;
    const char *path_utf = (*env)->GetStringUTFChars(env, path, NULL);
    if (!path_utf) return NUVIO_ERR_OOM;
    int rc = nuvio_epg_save((const NuvioEpg *)(intptr_t)handle, path_utf);
    (*env)->ReleaseStringUTFChars(env, path, path_utf);
    return (jint)rc;
}

JNIEXPORT jlong JNICALL
Java_com_nuvio_tv_livetv_sports_SportsCoreNative_nativeLoadEpg(
    JNIEnv *env, jclass cls, jstring path) {
    (void)cls;
    if (!path) return 0;
    const char *path_utf = (*env)->GetStringUTFChars(env, path, NULL);
    if (!path_utf) return 0;
    int err = NUVIO_OK;
    NuvioEpg *epg = nuvio_epg_load(path_utf, &err);
    (*env)->ReleaseStringUTFChars(env, path, path_utf);
    return (err == NUVIO_OK && epg) ? (jlong)(intptr_t)epg : 0;
}

JNIEXPORT jlong JNICALL
Java_com_nuvio_tv_livetv_sports_SportsCoreNative_nativeCreateMatcher(
    JNIEnv *env, jclass cls, jobjectArray terms) {
    (void)cls;
    if (!terms) return 0;
    jsize count = (*env)->GetArrayLength(env, terms);
    if (count <= 0) return 0;
    const char **c_terms = (const char **)calloc((size_t)count, sizeof(const char *));
    jstring *j_terms = (jstring *)calloc((size_t)count, sizeof(jstring));
    if (!c_terms || !j_terms) { free(c_terms); free(j_terms); return 0; }
    jsize acquired = 0;
    for (jsize i = 0; i < count; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, terms, i);
        if (!s) goto cleanup;
        const char *u = (*env)->GetStringUTFChars(env, s, NULL);
        if (!u) { (*env)->DeleteLocalRef(env, s); goto cleanup; }
        j_terms[i] = s;
        c_terms[i] = u;
        acquired++;
    }
    int err = NUVIO_OK;
    NuvioMatcher *m = nuvio_matcher_create(c_terms, (uint32_t)count, &err);
    for (jsize i = 0; i < acquired; i++) {
        (*env)->ReleaseStringUTFChars(env, j_terms[i], c_terms[i]);
        (*env)->DeleteLocalRef(env, j_terms[i]);
    }
    free(c_terms);
    free(j_terms);
    return (err == NUVIO_OK && m) ? (jlong)(intptr_t)m : 0;

cleanup:
    for (jsize i = 0; i < acquired; i++) {
        (*env)->ReleaseStringUTFChars(env, j_terms[i], c_terms[i]);
        (*env)->DeleteLocalRef(env, j_terms[i]);
    }
    free(c_terms);
    free(j_terms);
    return 0;
}

JNIEXPORT void JNICALL
Java_com_nuvio_tv_livetv_sports_SportsCoreNative_nativeDestroyMatcher(
    JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    if (handle != 0) nuvio_matcher_destroy((NuvioMatcher *)(intptr_t)handle);
}

JNIEXPORT jintArray JNICALL
Java_com_nuvio_tv_livetv_sports_SportsCoreNative_nativeScanWindow(
    JNIEnv *env, jclass cls, jlong epg_handle, jlong matcher_handle,
    jlong from_ms, jlong to_ms, jint max_out) {
    (void)cls;
    if (epg_handle == 0 || matcher_handle == 0 || max_out <= 0 || max_out > MAX_QUERY_OUT) return NULL;
    uint32_t *buf = (uint32_t *)malloc((size_t)max_out * sizeof(uint32_t));
    if (!buf) return NULL;
    int32_t found = nuvio_epg_scan_window(
        (const NuvioEpg *)(intptr_t)epg_handle,
        (const NuvioMatcher *)(intptr_t)matcher_handle,
        (int64_t)from_ms, (int64_t)to_ms, buf, (uint32_t)max_out);
    if (found < 0) { free(buf); return NULL; }
    int32_t count = found < max_out ? found : max_out;
    jintArray out = to_int_array(env, buf, count);
    free(buf);
    return out;
}
