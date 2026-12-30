package com.typeassist.app.voice

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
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
import android.text.InputType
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
    private var recordUndoStateFn: ((AccessibilityNodeInfo?, String, String) -> Unit)? = null
    private var runAiCleanupFn: ((String, String, (Result<String>) -> Unit) -> Unit)? = null

    // Focus-gated overlay debounce
    private var focusCheckScheduled = false
    private val focusCheckRunnable = Runnable {
        focusCheckScheduled = false
        refreshOverlayVisibility()
    }

    // Active dictation session state (main thread only)
    private var activeMode: DictationMode? = null
    private var targetNode: AccessibilityNodeInfo? = null
    private var fallbackTargetNode: AccessibilityNodeInfo? = null
    private var capturePackageName: String? = null
    private var captureWasPassword: Boolean = false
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
    private var isAiCleaning: Boolean = false
    private var aiCleanupGeneration: Long = 0L

    // 4 Hz throttle for Live mode
    private var lastFieldWriteMs: Long = 0L
    private var pendingLiveText: String? = null
    private val flushLiveRunnable = Runnable { flushThrottledLiveWrite() }

    // Trigger suppression for dictated text
    @Volatile
    private var expectedProgrammaticText: String? = null
    @Volatile
    private var suppressTriggersUntilMs: Long = 0L

    fun onServiceConnected(
        service: AccessibilityService,
        recordUndoState: (AccessibilityNodeInfo?, String, String) -> Unit = { _, _, _ -> },
        runAiCleanup: (String, String, (Result<String>) -> Unit) -> Unit = { _, _, _ -> }
    ) {
        serviceRef = service
        recordUndoStateFn = recordUndoState
        runAiCleanupFn = runAiCleanup
        ensureImeFlagIfSupported(service)
        val prefs = service.getSharedPreferences(FloatingVoiceOverlay.PREFS_NAME, Context.MODE_PRIVATE)
        prefsRef = prefs

        val ctrl = TinyAsrLiveController(
            appContext = service.applicationContext,
            onStatusChanged = { status -> handleStatusChanged(status) },
            onTextChanged = { text -> handleTextChanged(text) },
            onError = { msg -> handleError(msg) },
            onCompleted = { finalText -> handleCompleted(finalText) },
            onCancelled = { handleCancelled() },
            onMaxDurationReached = { showToast("Max recording limit reached — finishing") }
        )
        controller = ctrl

        overlay = FloatingVoiceOverlay(
            context = service,
            onLiveClick = { handleLiveButtonTap() },
            onRecordClick = { handleRecordButtonTap() },
            onRecordConfirmClick = { controller?.stop("overlay_record_confirm") },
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

    private fun ensureImeFlagIfSupported(service: AccessibilityService) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                service.serviceInfo?.let { info ->
                    if ((info.flags and AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR) == 0) {
                        info.flags = info.flags or AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR
                        service.serviceInfo = info
                        Log.i(TAG, "Added FLAG_INPUT_METHOD_EDITOR at runtime")
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to update serviceInfo IME flag: ${t.message}")
            }
        }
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
            if (activeMode != null || isAiCleaning || TinyAsrLiveController.isAnySessionActive()) {
                aiCleanupGeneration += 1
                isAiCleaning = false
                controller?.cancel(reason = "floating_toggle_off")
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
        if (activeMode != null || isAiCleaning || TinyAsrLiveController.isAnySessionActive()) {
            overlay?.show()
            return
        }
        if (shouldShowOverlayWhenIdle(service)) {
            overlay?.show()
        } else {
            overlay?.hide()
        }
    }

    private fun shouldShowOverlayWhenIdle(service: AccessibilityService): Boolean {
        val pm = service.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isInteractive) return false
        val km = service.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (km.isKeyguardLocked) return false

        if (isFocusedNodePassword(service)) return false
        if (findFocusedEditableNode(service) != null) return true

        if (isInputMethodWindowVisible(service)) {
            if (isCurrentEditorPassword(service)) {
                return false
            }
            return true
        }
        return false
    }

    private fun isInputMethodWindowVisible(service: AccessibilityService): Boolean {
        return service.windows.any { win ->
            win.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD
        }
    }

    fun onAccessibilityEvent(service: AccessibilityService, event: AccessibilityEvent) {
        if (isFloatingEnabled(service) && activeMode == null && !isAiCleaning && !TinyAsrLiveController.isAnySessionActive()) {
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
                    val node = targetNode
                    if (node == null) {
                        val currentPkg = activeRootPackage(service)
                        if (capturePackageName != null && currentPkg != null && currentPkg != capturePackageName) {
                            detachToClipboard(showToastMsg = null)
                        }
                        return@post
                    }
                    val currentFocus = service.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    if (currentFocus == null || currentFocus != node || !isUsableTarget(currentFocus)) {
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
            aiCleanupGeneration += 1
            isAiCleaning = false
            controller?.cancel(reason = "service_interrupt")
            resetTargetState()
            overlay?.updateState(FloatingPillState.Idle)
            overlay?.hide()
        }
    }

    fun onDestroy(service: AccessibilityService) {
        mainHandler.removeCallbacks(flushLiveRunnable)
        mainHandler.removeCallbacks(focusCheckRunnable)
        focusCheckScheduled = false
        aiCleanupGeneration += 1
        isAiCleaning = false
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
        controller?.cancel(reason = "service_destroy")
        controller = null
        overlay?.hide()
        overlay = null
        recordUndoStateFn = null
        runAiCleanupFn = null
        resetTargetState()
        serviceRef = null
    }

    private fun handleLiveButtonTap() {
        if (isAiCleaning) return
        if (activeMode == DictationMode.Live) {
            controller?.stop("overlay_live_stop")
            return
        }
        if (activeMode != null || TinyAsrLiveController.isAnySessionActive()) {
            showToast("Another voice session is already running")
            return
        }
        startDictation(DictationMode.Live)
    }

    private fun handleRecordButtonTap() {
        if (activeMode != null || isAiCleaning || TinyAsrLiveController.isAnySessionActive()) {
            showToast("Another voice session is already running")
            return
        }
        startDictation(DictationMode.Record)
    }

    private fun handleCancelTap() {
        val mode = activeMode ?: return
        mainHandler.removeCallbacks(flushLiveRunnable)
        pendingLiveText = null
        if (isAiCleaning) {
            aiCleanupGeneration += 1
            isAiCleaning = false
            if (mode == DictationMode.Live && !detached) {
                restoreOriginalFieldText()
            }
            resetTargetState()
            overlay?.updateState(FloatingPillState.Idle)
            refreshOverlayVisibility()
            return
        }
        if (mode == DictationMode.Live && !detached) {
            restoreOriginalFieldText()
        }
        controller?.cancel(reason = "overlay_cancel_button")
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
            "startDictation mode=$mode pkg=$capturePackageName editable=${targetNode != null} fallbackClass=${fallbackTargetNode?.className} isPassword=$captureWasPassword"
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
        capturePackageName = activeRootPackage(service)
        captureWasPassword = isFocusedNodePassword(service) || isCurrentEditorPassword(service)
        fallbackTargetNode = findAnyFocusedNode(service) ?: service.rootInActiveWindow

        val focused = if (captureWasPassword) null else findFocusedEditableNode(service)
        if (focused == null) {
            targetNode = null
            initialFullText = ""
            initialSelStart = 0
            initialSelEnd = 0
            prefixBeforeCursor = ""
            suffixAfterCursor = ""
            lastWrittenText = ""
            previousWrittenText = ""
            recentProgrammaticTexts.clear()
            detached = false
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

    private fun activeRootPackage(service: AccessibilityService): String? {
        service.rootInActiveWindow?.packageName?.toString()?.let { return it }
        for (win in service.windows) {
            if (win.type == AccessibilityWindowInfo.TYPE_APPLICATION && (win.isActive || win.isFocused)) {
                return win.root?.packageName?.toString()
            }
        }
        return null
    }

    private fun findAnyFocusedNode(service: AccessibilityService): AccessibilityNodeInfo? {
        service.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { node ->
            node.refresh()
            return node
        }
        for (win in service.windows) {
            if (win.type == AccessibilityWindowInfo.TYPE_APPLICATION && (win.isActive || win.isFocused)) {
                win.root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { node ->
                    node.refresh()
                    return node
                }
            }
        }
        return null
    }

    private fun isFocusedNodePassword(service: AccessibilityService): Boolean {
        val node = findAnyFocusedNode(service) ?: return false
        return node.isPassword
    }

    private fun isCurrentEditorPassword(service: AccessibilityService): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val editorInfo = service.inputMethod?.currentInputEditorInfo ?: return false
        return isPasswordInputType(editorInfo.inputType)
    }

    private fun isPasswordInputType(inputType: Int): Boolean {
        val klass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (klass) {
            InputType.TYPE_CLASS_TEXT ->
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            InputType.TYPE_CLASS_NUMBER ->
                variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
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
        if (detached || targetNode == null) return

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
        if (activeMode != DictationMode.Live || detached || targetNode == null) return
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

        val service = serviceRef
        if (captureWasPassword || (service != null && (isFocusedNodePassword(service) || isCurrentEditorPassword(service)))) {
            copyToClipboard(finalDictated)
            showToast("Password field — copied transcript to clipboard")
            resetTargetState()
            refreshOverlayVisibility()
            return
        }

        val cleanupFn = runAiCleanupFn
        val aiEnabled = service != null && TinyAsrDebugPrefs.isAiCleanupEnabled(service) && cleanupFn != null
        if (aiEnabled && mode != null && (!detached || mode == DictationMode.Live)) {
            if (mode == DictationMode.Live && !detached && targetNode != null) {
                // Keep raw dictated text safely in field before starting async AI cleanup.
                writeDictatedTextToTarget(finalDictated, isFinal = true)
                if (activeMode == null) {
                    return
                }
            }
            isAiCleaning = true
            val gen = ++aiCleanupGeneration
            overlay?.updateState(FloatingPillState.AiCleaning)
            val prompt = TinyAsrDebugPrefs.getAiCleanupPrompt(service)
            cleanupFn(prompt, finalDictated) { result ->
                mainHandler.post {
                    if (gen != aiCleanupGeneration || activeMode != mode) return@post
                    isAiCleaning = false
                    val cleaned = result.getOrNull()?.trim().orEmpty()
                    val textToUse = if (result.isSuccess && cleaned.isNotEmpty()) {
                        cleaned
                    } else {
                        showToast("AI cleanup failed — kept raw transcript")
                        finalDictated
                    }
                    finalizeDictationOutput(mode, textToUse)
                    overlay?.updateState(FloatingPillState.Idle)
                    resetTargetState()
                    refreshOverlayVisibility()
                }
            }
            return
        }

        finalizeDictationOutput(mode, finalDictated)
        resetTargetState()
        refreshOverlayVisibility()
    }

    private fun finalizeDictationOutput(mode: DictationMode?, finalDictated: String) {
        val service = serviceRef
        var insertedIntoTargetNode: AccessibilityNodeInfo? = null

        if (mode == DictationMode.Record) {
            if (!detached && targetNode != null) {
                val ok = writeDictatedTextToTarget(finalDictated, isFinal = true, allowFallbackOnFail = false)
                if (ok) {
                    insertedIntoTargetNode = targetNode
                } else if (!detached && service != null) {
                    insertWithFallback(service, finalDictated, targetNode, capturePackageName)
                }
            } else if (!detached && targetNode == null && service != null) {
                insertWithFallback(service, finalDictated, fallbackTargetNode, capturePackageName)
            } else {
                copyToClipboard(finalDictated)
                showToast("Transcript copied to clipboard")
            }
        } else {
            if (detached || targetNode == null) {
                copyToClipboard(finalDictated)
                val msg = if (targetNode == null) {
                    "No editable field — copied transcript to clipboard"
                } else {
                    "Transcript copied to clipboard"
                }
                showToast(msg)
            } else {
                val ok = writeDictatedTextToTarget(finalDictated, isFinal = true)
                if (ok) {
                    insertedIntoTargetNode = targetNode
                }
            }
        }

        if (service != null && TinyAsrDebugPrefs.isVoiceHistoryEnabled(service)) {
            recordUndoStateFn?.invoke(insertedIntoTargetNode, initialFullText, finalDictated)
        }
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

    private fun writeDictatedTextToTarget(
        dictated: String,
        isFinal: Boolean,
        allowFallbackOnFail: Boolean = true
    ): Boolean {
        val service = serviceRef ?: return false
        val node = targetNode
        if (node == null || !node.refresh() || !isUsableTarget(node)) {
            if (allowFallbackOnFail) {
                detachToClipboard("No editable field — copied transcript to clipboard", dictated)
            }
            return false
        }

        val currentFocus = service.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (currentFocus == null || currentFocus != node || !isUsableTarget(currentFocus)) {
            detachToClipboard("Field switched — transcript copied to clipboard", dictated)
            return false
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
            return false
        }

        val (newFullText, cursorPos) = composeInsertion(prefixBeforeCursor, dictated, suffixAfterCursor)
        if (newFullText == lastWrittenText && !isFinal) {
            return true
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
        Log.d(TAG, "ACTION_SET_TEXT ok=$ok isFinal=$isFinal newLen=${newFullText.length}")
        if (!ok) {
            if (allowFallbackOnFail) {
                detachToClipboard("Couldn't insert text — copied to clipboard", dictated)
            }
            return false
        }

        lastWrittenText = newFullText
        val selArgs = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursorPos)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursorPos)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
        return true
    }

    private fun insertWithFallback(
        service: AccessibilityService,
        rawText: String,
        preferredNode: AccessibilityNodeInfo?,
        pkg: String?
    ) {
        val textToInsert = sanitizeForTarget(rawText, pkg)
        if (textToInsert.isBlank()) {
            showToast("No speech detected")
            return
        }

        val candidateNode = preferredNode?.also { it.refresh() }
            ?: findAnyFocusedNode(service)
            ?: service.rootInActiveWindow
        val nodeActions = candidateNode?.actionList?.joinToString(",") { it.id.toString() } ?: "none"
        Log.i(
            TAG,
            "Fallback insertion pkg=$pkg nodeClass=${candidateNode?.className} editable=${candidateNode?.isEditable} focusable=${candidateNode?.isFocusable} password=${candidateNode?.isPassword} actions=[$nodeActions]"
        )

        if (candidateNode?.isPassword == true || isFocusedNodePassword(service) || isCurrentEditorPassword(service)) {
            copyToClipboard(textToInsert)
            showToast("Password field — copied transcript to clipboard")
            return
        }

        // 1. Try Android 13+ AccessibilityService InputMethod API
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                val im = service.inputMethod
                val ic = im?.currentInputConnection
                val ei = im?.currentInputEditorInfo
                Log.i(
                    TAG,
                    "InputMethod check im=${im != null} ic=${ic != null} editorPkg=${ei?.packageName} inputType=${ei?.inputType}"
                )
                if (ic != null && !isPasswordInputType(ei?.inputType ?: 0)) {
                    expectedProgrammaticText = textToInsert
                    suppressTriggersUntilMs = SystemClock.uptimeMillis() + TRIGGER_SUPPRESS_MS
                    ic.commitText(textToInsert, 1, null)
                    Log.i(TAG, "Inserted via AccessibilityInputConnection.commitText pkg=$pkg len=${textToInsert.length}")
                    return
                }
            } catch (t: Throwable) {
                Log.w(TAG, "AccessibilityInputConnection.commitText failed: ${t.message}", t)
            }
        }

        // 2. Try clipboard + ACTION_PASTE
        copyToClipboard(textToInsert)
        if (candidateNode != null && !candidateNode.isPassword) {
            val supportsPaste = candidateNode.actionList.any { it.id == AccessibilityNodeInfo.ACTION_PASTE }
            if (supportsPaste) {
                suppressTriggersUntilMs = SystemClock.uptimeMillis() + TRIGGER_SUPPRESS_MS
                val pasted = candidateNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                Log.i(TAG, "ACTION_PASTE supportsPaste=true result=$pasted pkg=$pkg")
                if (pasted) {
                    return
                }
            } else {
                Log.i(TAG, "ACTION_PASTE not supported on node pkg=$pkg")
            }
        }

        // 3. Final fallback: already copied to clipboard; notify user
        showToast("Copied transcript to clipboard")
    }

    internal fun sanitizeForTarget(text: String, pkg: String?): String {
        return LiveFieldEditDetector.sanitizeForTarget(text, pkg)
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
        aiCleanupGeneration += 1
        isAiCleaning = false
        controller?.cancel(notify = false, reason = "manual_edit")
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
        fallbackTargetNode = null
        capturePackageName = null
        captureWasPassword = false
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
        isAiCleaning = false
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

    fun sanitizeForTarget(text: String, pkg: String?): String {
        if (!isTerminalPackage(pkg)) return text
        return text
            .replace("\r\n", " ")
            .replace("\n", " ")
            .replace("\r", " ")
            .replace(Regex(" {2,}"), " ")
            .trim()
    }

    fun isTerminalPackage(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        return pkg == "com.termux" || pkg.startsWith("com.termux.")
    }
}
