package com.typeassist.app.voice

internal object TinyAsrNative {
    init {
        System.loadLibrary("tinyasr_jni")
    }

    external fun transcribe(modelPath: String, vadPath: String, pcm: FloatArray): String

    external fun sessionCreate(modelPath: String, vadPath: String): Long

    external fun sessionPush(handle: Long, pcm: FloatArray): String

    external fun sessionFinish(handle: Long): String

    external fun sessionFree(handle: Long)
}
