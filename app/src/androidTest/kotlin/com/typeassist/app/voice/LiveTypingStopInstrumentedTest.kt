package com.typeassist.app.voice

import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class LiveTypingStopInstrumentedTest {

    @Test
    fun silentCancelStopsSessionSuppressesLateCallbacksAndAllowsImmediateRestart() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(
            "RECORD_AUDIO permission required for controller lifecycle test",
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
        val voiceConfig = VoiceSettingsStore.loadVoiceConfig(context)
        val modelId = voiceConfig.selectedModelId.ifBlank { "en-ru-uk" }
        assumeTrue(
            "Download a TinyASR model + VAD first to run live controller lifecycle test",
            VoiceModelStore.resolveActiveModelFiles(context, modelId) != null
        )

        val inSecondRun = AtomicBoolean(false)
        val firstCallbacksAfterCancel = CopyOnWriteArrayList<String>()
        val captureFirstCallbacks = AtomicBoolean(false)
        val firstListeningLatch = CountDownLatch(1)
        val secondIdleLatch = CountDownLatch(1)
        val secondStatuses = CopyOnWriteArrayList<LiveDictationStatus>()
        val secondErrors = CopyOnWriteArrayList<String>()

        val controller = TinyAsrLiveController(
            appContext = context.applicationContext,
            onStatusChanged = { status ->
                if (!inSecondRun.get()) {
                    if (captureFirstCallbacks.get()) {
                        firstCallbacksAfterCancel.add("status:$status")
                    }
                    if (status == LiveDictationStatus.Listening) {
                        firstListeningLatch.countDown()
                    }
                } else {
                    secondStatuses.add(status)
                    if (status == LiveDictationStatus.Idle) {
                        secondIdleLatch.countDown()
                    }
                }
            },
            onTextChanged = { text ->
                if (!inSecondRun.get() && captureFirstCallbacks.get()) {
                    firstCallbacksAfterCancel.add("text:$text")
                }
            },
            onError = { err ->
                if (!inSecondRun.get()) {
                    if (captureFirstCallbacks.get()) firstCallbacksAfterCancel.add("error:$err")
                } else {
                    secondErrors.add(err)
                }
            },
            onCompleted = { text ->
                if (!inSecondRun.get() && captureFirstCallbacks.get()) {
                    firstCallbacksAfterCancel.add("completed:$text")
                }
            },
            onCancelled = {
                if (!inSecondRun.get() && captureFirstCallbacks.get()) {
                    firstCallbacksAfterCancel.add("cancelled")
                }
            }
        )

        assertTrue(controller.start("Existing", DictationMode.Live))
        assertTrue("First session should reach Listening", firstListeningLatch.await(10, TimeUnit.SECONDS))

        // Simulate manual edit: silent cancel must release busy immediately & suppress late callbacks
        captureFirstCallbacks.set(true)
        controller.cancel(notify = false)
        assertFalse("isAnySessionActive must be false immediately after cancel(notify=false)", TinyAsrLiveController.isAnySessionActive())

        Thread.sleep(250)
        assertEquals(emptyList<String>(), firstCallbacksAfterCancel)

        // Immediate restart must succeed cleanly
        inSecondRun.set(true)
        assertTrue("Immediate restart after silent cancel must succeed", controller.start("Existing edited", DictationMode.Live))
        Thread.sleep(800)
        controller.stop()
        assertTrue("Restarted session should return to Idle", secondIdleLatch.await(10, TimeUnit.SECONDS))
        assertEquals(emptyList<String>(), secondErrors)
        assertTrue(secondStatuses.contains(LiveDictationStatus.Loading))
        assertEquals(LiveDictationStatus.Idle, secondStatuses.last())
        assertFalse(TinyAsrLiveController.isAnySessionActive())
    }
}
