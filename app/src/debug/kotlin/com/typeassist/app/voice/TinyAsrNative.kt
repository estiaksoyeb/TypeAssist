package com.typeassist.app.voice

internal object TinyAsrNative {
    init {
        System.loadLibrary("tinyasr_jni")
    }

    external fun getModelLanguages(modelPath: String, vadPath: String): String

    external fun transcribe(
        modelPath: String,
        vadPath: String,
        paraPath: String?,
        lang: String,
        threads: Int,
        pcm: FloatArray
    ): String

    external fun sessionCreate(
        modelPath: String,
        vadPath: String,
        paraPath: String?,
        lang: String,
        threads: Int
    ): Long

    fun transcribe(modelPath: String, vadPath: String, pcm: FloatArray): String =
        transcribe(modelPath, vadPath, null, "en", 0, pcm)

    fun sessionCreate(modelPath: String, vadPath: String): Long =
        sessionCreate(modelPath, vadPath, null, "en", 0)

    external fun sessionPush(handle: Long, pcm: FloatArray): String

    external fun sessionFinish(handle: Long): String

    external fun sessionFree(handle: Long)
}
