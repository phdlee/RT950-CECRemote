/* c2jni.c - Codec2 for the CEC Remote app: decode the radio's frames (the same C as the radio's encoder, ../../codec2) */
#include <jni.h>
#include <stdint.h>
#include "codec2.h"

JNIEXPORT jlong JNICALL Java_com_cec_bleremote_Codec2_create(JNIEnv *e, jclass c, jint mode)
{
    (void)e; (void)c;
    return (jlong)(intptr_t)codec2_create(mode == 2400 ? CODEC2_MODE_2400 : mode == 3200 ? CODEC2_MODE_3200 : CODEC2_MODE_1600);
}
JNIEXPORT void JNICALL Java_com_cec_bleremote_Codec2_destroy(JNIEnv *e, jclass c, jlong h)
{
    (void)e; (void)c;
    if (h) codec2_destroy((struct CODEC2 *)(intptr_t)h);
}
JNIEXPORT jint JNICALL Java_com_cec_bleremote_Codec2_samples(JNIEnv *e, jclass c, jlong h)
{
    (void)e; (void)c; return codec2_samples_per_frame((struct CODEC2 *)(intptr_t)h);
}
/* one frame: bits[off .. off + bytes_per_frame) -> out[0 .. samples) */
JNIEXPORT void JNICALL Java_com_cec_bleremote_Codec2_decode(JNIEnv *e, jclass c, jlong h, jbyteArray bits, jint off, jshortArray out)
{
    (void)c;
    struct CODEC2 *c2 = (struct CODEC2 *)(intptr_t)h;
    jbyte *b = (*e)->GetByteArrayElements(e, bits, NULL);
    jshort *s = (*e)->GetShortArrayElements(e, out, NULL);
    codec2_decode(c2, (short *)s, (const unsigned char *)b + off);
    (*e)->ReleaseShortArrayElements(e, out, s, 0);
    (*e)->ReleaseByteArrayElements(e, bits, b, JNI_ABORT);
}
