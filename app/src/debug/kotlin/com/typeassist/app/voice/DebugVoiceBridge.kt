package com.typeassist.app.voice

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import androidx.core.content.ContextCompat

internal object DebugVoiceBridge {
    private val mainHandler = Handler(Looper.getMainLooper())

    private var serviceRef: AccessibilityService? = null
    private var prefsRef: SharedPreferences? = null
    private var prefListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var screenReceiver: BroadcastReceiver? = null
    private var overlay: FloatingVoiceOverlay? = null
    private var controller: TinyAsrLiveController? = null

    // Focus-gated overlay debounce
    private var focusCheckScheduled = false
    private val focusCheckRunnable = Runnable {
        focusCheckScheduled = false
        refreshOverlayVisibility()
    }

    // Active dictation session state (main thread only)
    private var activeMode: DictationMode? = null
    private var targetNode: AccessibilityNodeInfo? = null
    private var initialFullText: String = ""
    private var initialSelStart: Int = 0
    private var initialSelEnd: Int = 0
    private var prefixBeforeCursor: String = ""
    private var suffixAfterCursor: String = ""
    private var lastWrittenText: String = ""
    private var previousWrittenText: String = ""
    private val recentProgrammaticTexts = ArrayDeque<String>()
    private var latestDictatedText: String = ""
    private var detached: Boolean = false
    private var detachedNotified: Boolean = false
    private var writeGraceUntilMs: Long = 0L

    // 4 Hz throttle for Live mode
    private var lastFieldWriteMs: Long = 0L
    private var pendingLiveText: String? = null
    private val flushLiveRunnable = Runnable { flushThrottledLiveWrite() }

    // Trigger suppression for dictated text
    @Volatile
    private var expectedProgrammaticText: String? = null
    @Volatile
    private var suppressTriggersUntilMs: Long = 0L

    fun onServiceConnected(service: AccessibilityService) {
        serviceRef = service
        val prefs = service.getSharedPreferences(FloatingVoiceOverlay.PREFS_NAME, Context.MODE_PRIVATE)
        prefsRef = prefs

        val ctrl = TinyAsrLiveController(
            appContext = service.applicationContext,
            onStatusChanged = { status -> handleStatusChanged(status) },
            onTextChanged = { text -> handleTextChanged(text) },
            onError = { msg -> handleError(msg) },
            onCompleted = { finalText -> handleCompleted(finalText) },
            onCancelled = { handleCancelled() }
        )
        controller = ctrl

        overlay = FloatingVoiceOverlay(
            context = service,
            onLiveClick = { handleLiveButtonTap() },
            onRecordClick = { handleRecordButtonTap() },
            onRecordConfirmClick = { controller?.stop() },
            onCancelClick = { handleCancelTap() }
        )

        val listener = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
            if (key == FloatingVoiceOverlay.KEY_FLOATING_ENABLED) {
                val enabled = sp.getBoolean(FloatingVoiceOverlay.KEY_FLOATING_ENABLED, false)
                mainHandler.post { applyFloatingEnabled(enabled) }
            }
        }
        prefListener = listener
        prefs.registerOnSharedPreferenceChangeListener(listener)

        if (screenReceiver == null) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    when (intent?.action) {
                        Intent.ACTION_SCREEN_OFF,
                        Intent.ACTION_SCREEN_ON,
                        Intent.ACTION_USER_PRESENT -> {
                            mainHandler.post { refreshOverlayVisibility() }
                        }
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                service.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                service.registerReceiver(receiver, filter)
            }
            screenReceiver = receiver
        }

        val initialEnabled = prefs.getBoolean(FloatingVoiceOverlay.KEY_FLOATING_ENABLED, false)
        mainHandler.post { applyFloatingEnabled(initialEnabled) }
    }

    fun isFloatingEnabled(context: Context): Boolean {
        return context.getSharedPreferences(FloatingVoiceOverlay.PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(FloatingVoiceOverlay.KEY_FLOATING_ENABLED, false)
    }

    fun setFloatingEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FloatingVoiceOverlay.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(FloatingVoiceOverlay.KEY_FLOATING_ENABLED, enabled)
            .apply()
        mainHandler.post {
            if (serviceRef != null) {
                applyFloatingEnabled(enabled)
            }
        }
    }

    private fun applyFloatingEnabled(enabled: Boolean) {
        if (enabled) {
            refreshOverlayVisibility()
        } else {
            mainHandler.removeCallbacks(focusCheckRunnable)
            focusCheckScheduled = false
            if (activeMode != null || TinyAsrLiveController.isAnySessionActive()) {
                controller?.cancel()
            }
            resetTargetState()
            overlay?.updateState(FloatingPillState.Idle)
            overlay?.hide()
        }
    }

    private fun scheduleFocusCheck(delayMs: Long) {
        if (focusCheckScheduled) return
        focusCheckScheduled = true
        mainHandler.postDelayed(focusCheckRunnable, delayMs)
    }

    private fun refreshOverlayVisibility() {
        val service = serviceRef ?: return
        if (!isFloatingEnabled(service)) {
            overlay?.hide()
            return
        }
        if (activeMode != null || TinyAsrLiveController.isAnySessionActive()) {
            overlay?.show()
            return
        }
        if (findFocusedEditableNode(service) != null) {
            overlay?.show()
        } else {
            overlay?.hide()
        }
    }

    fun onAccessibilityEvent(service: AccessibilityService, event: AccessibilityEvent) {
        if (isFloatingEnabled(service) && activeMode == null && !TinyAsrLiveController.isAnySessionActive()) {
            when (event.eventType) {
                AccessibilityEvent.TYPE_VIEW_FOCUSED -> {
                    mainHandler.removeCallbacks(focusCheckRunnable)
                    focusCheckScheduled = false
                    scheduleFocusCheck(FOCUS_FAST_DELAY_MS)
                }
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                    scheduleFocusCheck(FOCUS_DEBOUNCE_MS)
                }
            }
        }

        val mode = activeMode ?: return
        if (detached) return

        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                mainHandler.post {
                    if (activeMode == null || detached) return@post
                    val currentFocus = service.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    if (currentFocus == null || currentFocus != targetNode || !isUsableTarget(currentFocus)) {
                        detachToClipboard(
                            showToastMsg = if (mode == DictationMode.Live) {
                                "Field switched — transcript copied to clipboard"
                            } else {
                                null
                            }
                        )
                    }
                }
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                val added = event.addedCount
                val removed = event.removedCount
                if (added == 0 && removed == 0) return
                val eventText = event.text.joinToString("")
                val eventSource = event.source
                val now = SystemClock.uptimeMillis()
                if (now <= suppressTriggersUntilMs &&
                    (eventText == expectedProgrammaticText || eventText == lastWrittenText)
                ) {
                    return
                }
                mainHandler.post {
                    if (activeMode == null || detached) return@post
                    val node = targetNode ?: return@post
                    if (eventSource != null && eventSource != node) return@post
                    if (!node.refresh()) return@post
                    val actual = readActualNodeText(node)
                    val isManualEdit = LiveFieldEditDetector.isManualFieldEdit(
                        actual = actual,
                        lastWritten = lastWrittenText,
                        previousWritten = previousWrittenText,
                        withinGrace = now <= writeGraceUntilMs,
                        removedMoreThanAdded = removed > added,
                        withinSuppress = now <= suppressTriggersUntilMs,
                        matchesRecentProgrammatic = actual in recentProgrammaticTexts
                    )
                    if (isManualEdit) {
                        Log.d(
                            TAG,
                            "Manual edit via event: actual='$actual' last='$lastWrittenText' prev='$previousWrittenText' grace=${now <= writeGraceUntilMs} add=$added rem=$removed eventText='$eventText'"
                        )
                        if (mode == DictationMode.Live) {
                            stopLiveOnManualEdit()
                        } else {
                            detachToClipboard(showToastMsg = null)
                        }
                    }
                }
            }
        }
    }

    fun shouldIgnoreTextEvent(currentText: String): Boolean {
        val now = SystemClock.uptimeMillis()
        if (now <= suppressTriggersUntilMs) {
            val expected = expectedProgrammaticText
            if (expected == null || currentText == expected || currentText == lastWrittenText) {
                return true
            }
        }
        return false
    }

    fun onInterrupt() {
        mainHandler.post {
            mainHandler.removeCallbacks(focusCheckRunnable)
            focusCheckScheduled = false
            controller?.cancel()
            resetTargetState()
            overlay?.updateState(FloatingPillState.Idle)
            overlay?.hide()
        }
    }

    fun onDestroy(service: AccessibilityService) {
        mainHandler.removeCallbacks(flushLiveRunnable)
        mainHandler.removeCallbacks(focusCheckRunnable)
        focusCheckScheduled = false
        prefListener?.let { listener ->
            prefsRef?.unregisterOnSharedPreferenceChangeListener(listener)
        }
        prefListener = null
        prefsRef = null
        screenReceiver?.let { receiver ->
            try {
                service.unregisterReceiver(receiver)
            } catch (_: Throwable) {
            }
        }
        screenReceiver = null
        controller?.cancel()
        controller = null
        overlay?.hide()
        overlay = null
        resetTargetState()
        serviceRef = null
    }

    private fun handleLiveButtonTap() {
        if (activeMode == DictationMode.Live) {
            controller?.stop()
            return
        }
        if (activeMode != null || TinyAsrLiveController.isAnySessionActive()) {
            showToast("Another voice session is already running")
            return
        }
        startDictation(DictationMode.Live)
    }

    private fun handleRecordButtonTap() {
        if (activeMode != null || TinyAsrLiveController.isAnySessionActive()) {
            showToast("Another voice session is already running")
            return
        }
        startDictation(DictationMode.Record)
    }

    private fun handleCancelTap() {
        val mode = activeMode ?: return
        mainHandler.removeCallbacks(flushLiveRunnable)
        pendingLiveText = null
        if (mode == DictationMode.Live && !detached) {
            restoreOriginalFieldText()
        }
        controller?.cancel()
    }

    private fun startDictation(mode: DictationMode) {
        val service = serviceRef ?: return
        val hasMic = ContextCompat.checkSelfPermission(
            service,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            showToast("Microphone permission off — grant it on TinyASR Test screen")
            return
        }

        captureTargetNode(service)
        Log.d(
            TAG,
            "startDictation mode=$mode pkg=${targetNode?.packageName} initLen=${initialFullText.length} sel=($initialSelStart,$initialSelEnd) detached=$detached"
        )
        activeMode = mode
        latestDictatedText = ""
        pendingLiveText = null
        lastFieldWriteMs = 0L

        val started = controller?.start("", mode) == true
        if (!started) {
            resetTargetState()
            refreshOverlayVisibility()
            showToast("Another voice session is already running")
        }
    }

    private fun captureTargetNode(service: AccessibilityService) {
        val focused = findFocusedEditableNode(service)
        if (focused == null) {
            targetNode = null
            initialFullText = ""
            initialSelStart = 0
            initialSelEnd = 0
            prefixBeforeCursor = ""
            suffixAfterCursor = ""
            lastWrittenText = ""
            previousWrittenText = ""
            detached = true
            detachedNotified = false
            return
        }

        val fullText = readActualNodeText(focused)
        val len = fullText.length
        val rawStart = focused.textSelectionStart
        val rawEnd = focused.textSelectionEnd
        val (selStart, selEnd) = if (rawStart >= 0 && rawEnd >= 0) {
            minOf(rawStart, rawEnd).coerceIn(0, len) to maxOf(rawStart, rawEnd).coerceIn(0, len)
        } else {
            len to len
        }

        targetNode = focused
        initialFullText = fullText
        initialSelStart = selStart
        initialSelEnd = selEnd
        prefixBeforeCursor = fullText.substring(0, selStart)
        suffixAfterCursor = fullText.substring(selEnd)
        lastWrittenText = fullText
        previousWrittenText = fullText
        recentProgrammaticTexts.clear()
        recentProgrammaticTexts.addLast(fullText)
        detached = false
        detachedNotified = false
    }

    private fun findFocusedEditableNode(service: AccessibilityService): AccessibilityNodeInfo? {
        val pm = service.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isInteractive) return null
        val km = service.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (km.isKeyguardLocked) return null

        service.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { node ->
            node.refresh()
            return if (isUsableTarget(node)) node else null
        }

        for (win in service.windows) {
            if (win.type == AccessibilityWindowInfo.TYPE_APPLICATION && (win.isActive || win.isFocused)) {
                win.root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { node ->
                    node.refresh()
                    return if (isUsableTarget(node)) node else null
                }
            }
        }
        return null
    }

    private fun handleStatusChanged(status: LiveDictationStatus) {
        val mode = activeMode
        val pillState = when (status) {
            LiveDictationStatus.Idle -> FloatingPillState.Idle
            LiveDictationStatus.Loading -> {
                if (mode == DictationMode.Record) FloatingPillState.RecordListening else FloatingPillState.LiveLoading
            }
            LiveDictationStatus.Listening -> {
                if (mode == DictationMode.Record) FloatingPillState.RecordListening else FloatingPillState.LiveListening
            }
            LiveDictationStatus.Finishing -> FloatingPillState.LiveFinishing
            LiveDictationStatus.Processing -> FloatingPillState.RecordProcessing
        }
        overlay?.updateState(pillState)
        if (status == LiveDictationStatus.Idle) {
            refreshOverlayVisibility()
        }
    }

    private fun handleTextChanged(dictated: String) {
        if (activeMode != DictationMode.Live) return
        latestDictatedText = dictated
        if (detached) return

        pendingLiveText = dictated
        val now = SystemClock.uptimeMillis()
        val elapsed = now - lastFieldWriteMs
        if (elapsed >= LIVE_WRITE_INTERVAL_MS) {
            mainHandler.removeCallbacks(flushLiveRunnable)
            flushThrottledLiveWrite()
        } else {
            mainHandler.removeCallbacks(flushLiveRunnable)
            mainHandler.postDelayed(flushLiveRunnable, LIVE_WRITE_INTERVAL_MS - elapsed)
        }
    }

    private fun flushThrottledLiveWrite() {
        val text = pendingLiveText ?: return
        pendingLiveText = null
        if (activeMode != DictationMode.Live || detached) return
        lastFieldWriteMs = SystemClock.uptimeMillis()
        writeDictatedTextToTarget(text, isFinal = false)
    }

    private fun handleCompleted(finalDictated: String) {
        val mode = activeMode
        mainHandler.removeCallbacks(flushLiveRunnable)
        pendingLiveText = null
        latestDictatedText = finalDictated

        if (finalDictated.isBlank()) {
            if (mode == DictationMode.Record) {
                showToast("No speech detected")
            }
            resetTargetState()
            refreshOverlayVisibility()
            return
        }

        if (detached || targetNode == null) {
            copyToClipboard(finalDictated)
            val msg = if (targetNode == null) {
                "No editable field — copied transcript to clipboard"
            } else {
                "Transcript copied to clipboard"
            }
            showToast(msg)
        } else {
            writeDictatedTextToTarget(finalDictated, isFinal = true)
        }
        resetTargetState()
        refreshOverlayVisibility()
    }

    private fun handleCancelled() {
        mainHandler.removeCallbacks(flushLiveRunnable)
        pendingLiveText = null
        resetTargetState()
        refreshOverlayVisibility()
    }

    private fun handleError(message: String) {
        mainHandler.removeCallbacks(flushLiveRunnable)
        pendingLiveText = null
        showToast(message)
        resetTargetState()
        refreshOverlayVisibility()
    }

    private fun writeDictatedTextToTarget(dictated: String, isFinal: Boolean) {
        val service = serviceRef ?: return
        val node = targetNode
        if (node == null || !node.refresh() || !isUsableTarget(node)) {
            detachToClipboard("No editable field — copied transcript to clipboard", dictated)
            return
        }

        val currentFocus = service.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (currentFocus == null || currentFocus != node || !isUsableTarget(currentFocus)) {
            detachToClipboard("Field switched — transcript copied to clipboard", dictated)
            return
        }

        val now = SystemClock.uptimeMillis()
        val actualNow = readActualNodeText(node)
        if (now > writeGraceUntilMs && actualNow != lastWrittenText) {
            Log.d(
                TAG,
                "Manual edit via poll: actual='$actualNow' last='$lastWrittenText' prev='$previousWrittenText' dictated='$dictated'"
            )
            if (activeMode == DictationMode.Live) {
                stopLiveOnManualEdit()
            } else {
                detachToClipboard("Field edited — transcript copied to clipboard", dictated)
            }
            return
        }

        val (newFullText, cursorPos) = composeInsertion(prefixBeforeCursor, dictated, suffixAfterCursor)
        if (newFullText == lastWrittenText && !isFinal) {
            return
        }

        previousWrittenText = lastWrittenText
        expectedProgrammaticText = newFullText
        suppressTriggersUntilMs = now + TRIGGER_SUPPRESS_MS
        writeGraceUntilMs = now + WRITE_GRACE_MS
        if (recentProgrammaticTexts.size >= 6) {
            recentProgrammaticTexts.removeFirst()
        }
        recentProgrammaticTexts.addLast(newFullText)

        val setArgs = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newFullText)
        }
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setArgs)
        Log.d(TAG, "ACTION_SET_TEXT ok=$ok isFinal=$isFinal newLen=${newFullText.length} text='$newFullText'")
        if (!ok) {
            detachToClipboard("Couldn't insert text — copied to clipboard", dictated)
            return
        }

        lastWrittenText = newFullText
        val selArgs = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursorPos)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursorPos)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
    }

    private fun restoreOriginalFieldText() {
        val service = serviceRef ?: return
        val node = targetNode ?: return
        if (!node.refresh() || !isUsableTarget(node)) return
        val currentFocus = service.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (currentFocus == null || currentFocus != node) return

        val now = SystemClock.uptimeMillis()
        expectedProgrammaticText = initialFullText
        suppressTriggersUntilMs = now + TRIGGER_SUPPRESS_MS
        writeGraceUntilMs = now + WRITE_GRACE_MS

        val setArgs = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, initialFullText)
        }
        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setArgs)) {
            val selArgs = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, initialSelStart)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, initialSelEnd)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
        }
    }

    private fun stopLiveOnManualEdit() {
        if (activeMode != DictationMode.Live) return
        mainHandler.removeCallbacks(flushLiveRunnable)
        pendingLiveText = null
        controller?.cancel(notify = false)
        resetTargetState()
        overlay?.updateState(FloatingPillState.Idle)
        refreshOverlayVisibility()
        showToast("Live typing stopped")
    }

    private fun detachToClipboard(showToastMsg: String?, overrideText: String? = null) {
        if (detached) return
        detached = true
        mainHandler.removeCallbacks(flushLiveRunnable)
        pendingLiveText = null
        val textToCopy = (overrideText ?: latestDictatedText).trim()
        if (textToCopy.isNotEmpty()) {
            copyToClipboard(textToCopy)
            if (!detachedNotified && showToastMsg != null) {
                detachedNotified = true
                showToast(showToastMsg)
            }
        } else if (!detachedNotified && showToastMsg != null && activeMode == DictationMode.Live) {
            detachedNotified = true
            showToast(showToastMsg)
        }
    }

    private fun resetTargetState() {
        mainHandler.removeCallbacks(flushLiveRunnable)
        activeMode = null
        targetNode = null
        initialFullText = ""
        initialSelStart = 0
        initialSelEnd = 0
        prefixBeforeCursor = ""
        suffixAfterCursor = ""
        lastWrittenText = ""
        previousWrittenText = ""
        recentProgrammaticTexts.clear()
        latestDictatedText = ""
        pendingLiveText = null
        detached = false
        detachedNotified = false
    }

    private fun isUsableTarget(node: AccessibilityNodeInfo): Boolean {
        return node.isEditable && !node.isPassword
    }

    private fun readActualNodeText(node: AccessibilityNodeInfo): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText) {
            return ""
        }
        return node.text?.toString() ?: ""
    }

    private fun composeInsertion(
        prefix: String,
        dictated: String,
        suffix: String
    ): Pair<String, Int> {
        if (dictated.isEmpty()) {
            return (prefix + suffix) to prefix.length
        }
        val leading = if (prefix.isNotEmpty() && !prefix.last().isWhitespace() && !dictated.first().isWhitespace()) {
            " "
        } else {
            ""
        }
        val trailing = if (suffix.isNotEmpty() && !dictated.last().isWhitespace() && !suffix.first().isWhitespace()) {
            " "
        } else {
            ""
        }
        val full = prefix + leading + dictated + trailing + suffix
        val cursor = prefix.length + leading.length + dictated.length
        return full to cursor
    }

    private fun copyToClipboard(text: String) {
        val service = serviceRef ?: return
        val clipboard = service.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("TypeAssist Voice Dictation", text))
    }

    private fun showToast(message: String) {
        val service = serviceRef ?: return
        mainHandler.post {
            Toast.makeText(service, message, Toast.LENGTH_SHORT).show()
        }
    }

    private const val TAG = "DebugVoiceBridge"
    private const val LIVE_WRITE_INTERVAL_MS = 250L
    private const val TRIGGER_SUPPRESS_MS = 800L
    private const val WRITE_GRACE_MS = 350L
    private const val FOCUS_FAST_DELAY_MS = 50L
    private const val FOCUS_DEBOUNCE_MS = 150L
}

internal object LiveFieldEditDetector {
    fun isManualFieldEdit(
        actual: String,
        lastWritten: String,
        previousWritten: String,
        withinGrace: Boolean,
        removedMoreThanAdded: Boolean,
        withinSuppress: Boolean = false,
        matchesRecentProgrammatic: Boolean = false
    ): Boolean {
        if (actual == lastWritten) return false
        if (withinGrace) return false
        val manualDeleteToPrevious = removedMoreThanAdded && previousWritten.length < lastWritten.length
        if (withinSuppress && matchesRecentProgrammatic && !manualDeleteToPrevious) return false
        return true
    }
}
