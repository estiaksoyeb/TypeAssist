package com.typeassist.app.voice

import androidx.annotation.Keep

@Keep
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

    external fun sessionPush(handle: Long, pcm: FloatArray): String

    external fun sessionFinish(handle: Long): String

    external fun sessionFree(handle: Long)
}
