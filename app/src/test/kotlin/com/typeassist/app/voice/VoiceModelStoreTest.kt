package com.typeassist.app.voice

import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

class VoiceModelStoreTest {

    @Test
    fun hasSpaceEnforces16MiBBuffer() {
        assertTrue(VoiceModelStore.hasSpace(32L * 1024 * 1024, 16L * 1024 * 1024))
        assertFalse(VoiceModelStore.hasSpace(20L * 1024 * 1024, 10L * 1024 * 1024))
        assertTrue(VoiceModelStore.hasSpace(100L, 0L))
    }

    @Test
    fun verifySha256AndGunzipExactMatchValidPayloads() {
        val raw = "TinyASR-test-payload-12345".toByteArray()
        val gzBytes = ByteArrayOutputStream().use { baos ->
            GZIPOutputStream(baos).use { gz -> gz.write(raw) }
            baos.toByteArray()
        }
        val expectedGzSha = MessageDigest.getInstance("SHA-256")
            .digest(gzBytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

        val gzFile = File.createTempFile("vm_test", ".gz")
        val outFile = File.createTempFile("vm_test", ".out")
        try {
            gzFile.writeBytes(gzBytes)
            VoiceModelStore.verifyFileSizeAndSha256(
                gzFile,
                gzBytes.size.toLong(),
                expectedGzSha,
                Dispatchers.Unconfined
            )
            VoiceModelStore.gunzipExact(gzFile, outFile, raw.size.toLong(), Dispatchers.Unconfined)
            assertEquals(raw.decodeToString(), outFile.readBytes().decodeToString())
        } finally {
            gzFile.delete()
            outFile.delete()
        }
    }

    @Test(expected = InvalidVoiceModelException::class)
    fun verifyRejectsMismatchedSha256() {
        val tmp = File.createTempFile("vm_bad_sha", ".bin")
        try {
            tmp.writeBytes(byteArrayOf(1, 2, 3, 4))
            VoiceModelStore.verifyFileSizeAndSha256(tmp, 4L, "0".repeat(64), Dispatchers.Unconfined)
        } finally {
            tmp.delete()
        }
    }
}
