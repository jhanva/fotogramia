package dev.fotogramia.engine.speech

import android.content.res.AssetManager

/** Funciones de `libfotogramia_whisper.so` (whisper_jni.cpp). */
internal object WhisperNative {
    init {
        System.loadLibrary("fotogramia_whisper")
    }

    @JvmStatic external fun initFromAsset(assets: AssetManager, path: String): Long
    @JvmStatic external fun initFromFile(path: String): Long
    @JvmStatic external fun free(handle: Long)
    @JvmStatic external fun systemInfo(): String
    @JvmStatic external fun newAbortFlag(): Long
    @JvmStatic external fun setAbort(flag: Long)
    @JvmStatic external fun freeAbortFlag(flag: Long)
    @JvmStatic external fun progress(flag: Long): Int

    @JvmStatic external fun transcribe(
        handle: Long,
        samples: FloatArray,
        language: String,
        threads: Int,
        vadModelPath: String?,
        abortFlag: Long,
    ): Int

    @JvmStatic external fun segmentTimes(handle: Long): LongArray
    @JvmStatic external fun segmentText(handle: Long, index: Int): ByteArray
    @JvmStatic external fun tokenTimes(handle: Long, segment: Int): LongArray
    @JvmStatic external fun tokenText(handle: Long, segment: Int): ByteArray
}
