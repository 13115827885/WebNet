#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include "_cgo_export.h"

#define API(name) Java_io_github_webnetapp_Mesh_##name

// Java passes UTF-8 bytes, not modified JNI UTF-8. Do not pin Java arrays
// while waiting for a remote stream or an interactive connection.
JNIEXPORT jbyteArray JNICALL API(callNative)(JNIEnv *env, jclass cls, jbyteArray data) {
    jsize len = (*env)->GetArrayLength(env, data);
    if (len < 1 || len > 1024 * 1024) return NULL;
    char *text = malloc((size_t)len + 1);
    if (!text) return NULL;
    (*env)->GetByteArrayRegion(env, data, 0, len, (jbyte*)text);
    text[len] = 0;
    char *response = WNCall(text);
    free(text);
    if (!response) return NULL;
    jsize size = (jsize)strlen(response);
    jbyteArray out = (*env)->NewByteArray(env, size);
    if (out) (*env)->SetByteArrayRegion(env, out, 0, size, (jbyte*)response);
    WNFree(response);
    return out;
}

JNIEXPORT jint JNICALL API(transferNative)(JNIEnv *env, jclass cls, jint id,
        jbyteArray bytes, jint offset, jint count, jboolean write) {
    jsize len = (*env)->GetArrayLength(env, bytes);
    if (count < 1 || count > 4194304 || offset < 0 || offset > len - count) return -1;
    jbyte *copy = malloc((size_t)count);
    if (!copy) return -1;
    jint n;
    if (write) {
        (*env)->GetByteArrayRegion(env, bytes, offset, count, copy);
        n = WNWrite(id, copy, count);
    } else {
        n = WNRead(id, copy, count);
        if (n > 0 && n <= count) (*env)->SetByteArrayRegion(env, bytes, offset, n, copy);
    }
    free(copy);
    return n;
}
