package com.cec.bleremote

/* Codec2.kt - the native Codec2 decoder (src/main/jni/c2jni.c) */
object Codec2 {
    init { System.loadLibrary("c2jni") }
    @JvmStatic external fun create(mode: Int): Long
    @JvmStatic external fun destroy(h: Long)
    @JvmStatic external fun samples(h: Long): Int
    @JvmStatic external fun decode(h: Long, bits: ByteArray, off: Int, out: ShortArray)
}
