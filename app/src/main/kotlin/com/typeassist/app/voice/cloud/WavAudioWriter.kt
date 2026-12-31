package com.typeassist.app.voice.cloud

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object WavAudioWriter {
    const val SAMPLE_RATE_HZ = 16_000

    fun writePcm16Wav(pcm: FloatArray, outFile: File, sampleRate: Int = SAMPLE_RATE_HZ) {
        val dataBytes = pcm.size * 2
        val header = buildWavHeader(dataBytes, sampleRate)
        val pcmBytes = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (sample in pcm) {
            val clamped = sample.coerceIn(-1.0f, 1.0f)
            val s = (clamped * 32767.0f).toInt().toShort()
            pcmBytes.putShort(s)
        }
        FileOutputStream(outFile).use { out ->
            out.write(header)
            out.write(pcmBytes.array())
            out.fd.sync()
        }
    }

    fun silentProbeWavBytes(sampleRate: Int = SAMPLE_RATE_HZ): ByteArray {
        val numSamples = sampleRate / 10 // 100 ms silence
        val dataSize = numSamples * 2
        val out = ByteArrayOutputStream(44 + dataSize)
        out.write(buildWavHeader(dataSize, sampleRate))
        out.write(ByteArray(dataSize))
        return out.toByteArray()
    }

    fun parseMono16kPcm16Wav(wavFile: File): FloatArray {
        val bytes = wavFile.readBytes()
        if (bytes.size < 44) {
            error("WAV file too small (${bytes.size} bytes)")
        }
        val headerTag = String(bytes, 0, 4, Charsets.US_ASCII)
        val waveTag = String(bytes, 8, 4, Charsets.US_ASCII)
        if (headerTag != "RIFF" || waveTag != "WAVE") {
            error("Invalid WAV header")
        }

        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        var audioFormat = -1
        var channels = -1
        var sampleRate = -1
        var bitsPerSample = -1
        var dataOffset = -1
        var dataLength = 0

        while (offset + 8 <= bytes.size) {
            val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
            val chunkSize = buf.getInt(offset + 4).toLong() and 0xFFFFFFFFL
            val payloadOffset = offset + 8
            if (payloadOffset > bytes.size) break

            when (chunkId) {
                "fmt " -> {
                    if (payloadOffset + 16 > bytes.size) error("Truncated WAV fmt chunk")
                    audioFormat = buf.getShort(payloadOffset).toInt() and 0xFFFF
                    channels = buf.getShort(payloadOffset + 2).toInt() and 0xFFFF
                    sampleRate = buf.getInt(payloadOffset + 4)
                    bitsPerSample = buf.getShort(payloadOffset + 14).toInt() and 0xFFFF
                }
                "data" -> {
                    dataOffset = payloadOffset
                    val available = (bytes.size - payloadOffset).toLong()
                    dataLength = minOf(chunkSize, available).toInt()
                    break
                }
            }

            val paddedSize = chunkSize + (chunkSize and 1L)
            val next = payloadOffset + paddedSize
            if (next > Int.MAX_VALUE) break
            offset = next.toInt()
        }

        if (audioFormat != 1 || channels != 1 || sampleRate != SAMPLE_RATE_HZ || bitsPerSample != 16) {
            error("Unsupported WAV format (fmt=$audioFormat, ch=$channels, rate=$sampleRate, bits=$bitsPerSample); expected 16 kHz mono PCM16")
        }
        if (dataOffset < 0 || dataLength < 2) {
            error("WAV file contains no PCM data")
        }

        val sampleCount = dataLength / 2
        val pcm = FloatArray(sampleCount)
        for (i in 0 until sampleCount) {
            pcm[i] = buf.getShort(dataOffset + i * 2) / 32768.0f
        }
        return pcm
    }

    private fun buildWavHeader(dataSize: Int, sampleRate: Int): ByteArray {
        val fileSize = 36 + dataSize
        return ByteBuffer.allocate(44)
            .order(ByteOrder.LITTLE_ENDIAN)
            .apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt(fileSize)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII))
                putInt(16)
                putShort(1) // PCM
                putShort(1) // mono
                putInt(sampleRate)
                putInt(sampleRate * 2)
                putShort(2) // block align
                putShort(16) // bits per sample
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(dataSize)
            }
            .array()
    }
}
