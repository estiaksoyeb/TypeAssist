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
import com.typeassist.app.R
import com.typeassist.app.data.VOICE_MODE_ON_DEVICE
import com.typeassist.app.data.VOICE_MODE_SERVER
import com.typeassist.app.data.VoiceConfig

internal object VoiceAccessibilityBridge {
    private val mainHandler = Handler(Looper.getMainLooper())

    private var serviceRef: AccessibilityService? = null
    private var prefsRef: SharedPreferences? = null
    private var prefListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var screenReceiver: BroadcastReceiver? = null
    private var overlay: FloatingVoiceOverlay? = null
    private var controller: TinyAsrLiveController? = null
    private var recordUndoStateFn: ((AccessibilityNodeInfo?, String, String) -> Unit)? = null
    private var runAiCleanupFn: ((String, String, (Result<String>) -> Unit) -> Unit)? = null

    private var lastOverlayActiveState: Boolean? = null
    private var snoozeResumeScheduledUntilMs: Long = 0L
    private val snoozeResumeRunnable = Runnable {
        snoozeResumeScheduledUntilMs = 0L
        serviceRef?.let { clearSnooze(it) }
        refreshOverlayVisibility()
    }

    private var focusCheckScheduled = false
    private val focusCheckRunnable = Runnable {
        focusCheckScheduled = false
        refreshOverlayVisibility()
    }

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

    private var lastFieldWriteMs: Long = 0L
    private var pendingLiveText: String? = null
    private val flushLiveRunnable = Runnable { flushThrottledLiveWrite() }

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
        val prefs = VoiceSettingsStore.prefs(service)
        prefsRef = prefs

        controller = TinyAsrLiveController(
            appContext = service.applicationContext,
            onStatusChanged = { status -> handleStatusChanged(status) },
            onTextChanged = { text -> handleTextChanged(text) },
            onError = { msg -> handleError(msg) },
            onCompleted = { finalText -> handleCompleted(finalText) },
            onCancelled = { handleCancelled() },
            onMaxDurationReached = { showToastRes(R.string.voice_toast_max_duration) },
            onInfoToast = { msg -> showToast(msg) },
            onAudioLevel = { level -> overlay?.updateAudioLevel(level) }
        )

        overlay = FloatingVoiceOverlay(
            context = service,
            onLiveClick = { handleLiveButtonTap() },
            onRecordClick = { handleRecordButtonTap() },
            onRecordConfirmClick = { controller?.stop("overlay_record_confirm") },
            onCancelClick = { handleCancelTap() },
            onLanguageClick = { handleLanguageButtonTap() },
            onSwipeDismiss = { handleSwipeDismiss() }
        )
        lastOverlayActiveState = VoiceSettingsStore.loadAppConfig(service).isVoiceOverlayActive()

        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == VoiceSettingsStore.KEY_CONFIG_JSON) {
                mainHandler.post { applyVoiceConfigChange() }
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

        mainHandler.post { applyVoiceConfigChange() }
    }

    private fun ensureImeFlagIfSupported(service: AccessibilityService) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                service.serviceInfo?.let { info ->
                    if ((info.flags and AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR) == 0) {
                        info.flags = info.flags or AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR
                        service.serviceInfo = info
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to update serviceInfo IME flag: ${t.message}")
            }
        }
    }

    private fun currentPillMode(config: VoiceConfig): FloatingPillMode {
        return when {
            config.engineMode == VOICE_MODE_SERVER -> FloatingPillMode.Server
            !config.isLiveButtonEnabled() -> FloatingPillMode.OnDeviceRecordOnly
            else -> FloatingPillMode.OnDevice
        }
    }

    private fun updateIdleOverlay(voiceConfig: VoiceConfig) {
        overlay?.updateState(
            state = FloatingPillState.Idle,
            mode = currentPillMode(voiceConfig),
            languageLabel = VoiceLanguageSwitcher.floatingPillLabel(voiceConfig)
        )
    }

    private fun snoozePrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(FloatingVoiceOverlay.PREFS_NAME, Context.MODE_PRIVATE)

    private fun remainingSnoozeMs(context: Context): Long {
        val until = snoozePrefs(context).getLong(KEY_SNOOZED_UNTIL_MS, 0L)
        val remaining = VoiceOverlaySnooze.remainingSnoozeMs(System.currentTimeMillis(), until)
        if (until > 0L && remaining == 0L) {
            clearSnooze(context)
        }
        return remaining
    }

    private fun clearSnooze(context: Context) {
        mainHandler.removeCallbacks(snoozeResumeRunnable)
        snoozeResumeScheduledUntilMs = 0L
        snoozePrefs(context).edit().remove(KEY_SNOOZED_UNTIL_MS).apply()
    }

    private fun scheduleSnoozeResume(delayMs: Long, untilMs: Long) {
        if (snoozeResumeScheduledUntilMs == untilMs) return
        mainHandler.removeCallbacks(snoozeResumeRunnable)
        snoozeResumeScheduledUntilMs = untilMs
        mainHandler.postDelayed(snoozeResumeRunnable, delayMs)
    }

    private fun handleSwipeDismiss() {
        val service = serviceRef ?: return
        val voiceConfig = VoiceSettingsStore.loadVoiceConfig(service)
        val minutes = VoiceOverlaySnooze.effectiveMinutes(voiceConfig.swipeDismissMinutes)
        val durationMs = VoiceOverlaySnooze.durationMsForMinutes(minutes)
        val untilMs = System.currentTimeMillis() + durationMs
        snoozePrefs(service).edit().putLong(KEY_SNOOZED_UNTIL_MS, untilMs).apply()
        scheduleSnoozeResume(durationMs, untilMs)
        disableVoiceOverlay(
            pillMode = currentPillMode(voiceConfig),
            reason = "swipe_dismiss_snooze"
        )
        val durationLabel = when {
            minutes == 1 -> service.getString(R.string.voice_snooze_1m)
            minutes == 60 -> service.getString(R.string.voice_snooze_1h)
            else -> service.getString(R.string.voice_snooze_minutes, minutes)
        }
        showToast(service.getString(R.string.voice_toast_snoozed_duration, durationLabel))
    }

    private fun applyVoiceConfigChange() {
        val service = serviceRef ?: return
        val appConfig = VoiceSettingsStore.loadAppConfig(service)
        val voiceConfig = appConfig.voiceConfig
        val pillMode = currentPillMode(voiceConfig)
        val overlayActive = appConfig.isVoiceOverlayActive()
        val wasActive = lastOverlayActiveState
        lastOverlayActiveState = overlayActive
        // Re-enabling Master Switch or Floating Voice Buttons clears any remaining 10-minute snooze.
        if (overlayActive && wasActive == false) {
            clearSnooze(service)
        }
        if (overlayActive) {
            if (activeMode == null && !isAiCleaning && !TinyAsrLiveController.isAnySessionActive()) {
                updateIdleOverlay(voiceConfig)
            }
            refreshOverlayVisibility()
        } else {
            disableVoiceOverlay(
                pillMode = pillMode,
                reason = if (!appConfig.isAppEnabled) "master_switch_off" else "floating_toggle_off"
            )
        }
    }

    fun onMasterDisabled() {
        val service = serviceRef ?: return
        val voiceConfig = VoiceSettingsStore.loadVoiceConfig(service)
        mainHandler.post {
            disableVoiceOverlay(currentPillMode(voiceConfig), "master_switch_off")
        }
    }

    private fun disableVoiceOverlay(pillMode: FloatingPillMode, reason: String) {
        mainHandler.removeCallbacks(focusCheckRunnable)
        focusCheckScheduled = false
        if (activeMode != null || isAiCleaning || TinyAsrLiveController.isAnySessionActive()) {
            aiCleanupGeneration += 1
            isAiCleaning = false
            controller?.cancel(reason = reason)
        }
        resetTargetState()
        overlay?.updateState(FloatingPillState.Idle, pillMode, languageLabel = null)
        overlay?.hide()
    }

    private fun scheduleFocusCheck(delayMs: Long) {
        if (focusCheckScheduled) return
        focusCheckScheduled = true
        mainHandler.postDelayed(focusCheckRunnable, delayMs)
    }

    private fun refreshOverlayVisibility() {
        val service = serviceRef ?: return
        val appConfig = VoiceSettingsStore.loadAppConfig(service)
        val voiceConfig = appConfig.voiceConfig
        if (!appConfig.isVoiceOverlayActive()) {
            overlay?.hide()
            return
        }
        if (activeMode != null || isAiCleaning || TinyAsrLiveController.isAnySessionActive()) {
            overlay?.show()
            return
        }
        val snoozeRemaining = remainingSnoozeMs(service)
        if (snoozeRemaining > 0L) {
            val until = snoozePrefs(service).getLong(KEY_SNOOZED_UNTIL_MS, 0L)
            scheduleSnoozeResume(snoozeRemaining, until)
            overlay?.hide()
            return
        }
        if (shouldShowOverlayWhenIdle(service, voiceConfig)) {
            updateIdleOverlay(voiceConfig)
            overlay?.show()
        } else {
            overlay?.hide()
        }
    }

    private fun shouldShowOverlayWhenIdle(service: AccessibilityService, voiceConfig: VoiceConfig): Boolean {
        val pm = service.getSystemService(Context.POWER_SERVICE) as PowerManager
        val isInteractive = pm.isInteractive
        val km = service.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val isKeyguardLocked = km.isKeyguardLocked
        if (!isInteractive || isKeyguardLocked) return false

        val hasFocusedPassword = isFocusedNodePassword(service)
        val hasFocusedEditable = !hasFocusedPassword && findFocusedEditableNode(service) != null
        val isKeyboardVisible = isInputMethodWindowVisible(service)
        val isEditorPassword = isKeyboardVisible && isCurrentEditorPassword(service)

        return FloatingVisibilityPolicy.shouldShowWhenIdle(
            showOnFieldFocus = voiceConfig.isShowOnFieldFocusEnabled(),
            showOnKeyboardVisible = voiceConfig.isShowOnKeyboardVisibleEnabled(),
            isInteractive = isInteractive,
            isKeyguardLocked = isKeyguardLocked,
            hasFocusedPassword = hasFocusedPassword,
            hasFocusedEditable = hasFocusedEditable,
            isKeyboardVisible = isKeyboardVisible,
            isEditorPassword = isEditorPassword
        )
    }

    private fun isInputMethodWindowVisible(service: AccessibilityService): Boolean {
        return service.windows.any { win ->
            win.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD
        }
    }

    fun onAccessibilityEvent(service: AccessibilityService, event: AccessibilityEvent) {
        val appConfig = VoiceSettingsStore.loadAppConfig(service)
        if (!appConfig.isAppEnabled) {
            disableVoiceOverlay(currentPillMode(appConfig.voiceConfig), "master_switch_off")
            return
        }
        val voiceConfig = appConfig.voiceConfig
        if (voiceConfig.enabled && activeMode == null && !isAiCleaning && !TinyAsrLiveController.isAnySessionActive()) {
            if (remainingSnoozeMs(service) > 0L) {
                return
            }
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
                                service.getString(R.string.voice_toast_field_switched)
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
        mainHandler.removeCallbacks(snoozeResumeRunnable)
        snoozeResumeScheduledUntilMs = 0L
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
            showToastRes(R.string.voice_session_already_running)
            return
        }
        startDictation(DictationMode.Live)
    }

    private fun handleRecordButtonTap() {
        val service = serviceRef ?: return
        if (activeMode != null || isAiCleaning || TinyAsrLiveController.isAnySessionActive()) {
            showToastRes(R.string.voice_session_already_running)
            return
        }
        val voiceConfig = VoiceSettingsStore.loadVoiceConfig(service)
        val mode = if (voiceConfig.engineMode == VOICE_MODE_SERVER) {
            DictationMode.ServerRecord
        } else {
            DictationMode.Record
        }
        startDictation(mode)
    }

    private fun handleLanguageButtonTap() {
        val service = serviceRef ?: return
        if (activeMode != null || isAiCleaning || TinyAsrLiveController.isAnySessionActive()) {
            return
        }
        val appConfig = VoiceSettingsStore.loadAppConfig(service)
        if (!appConfig.isVoiceOverlayActive()) {
            disableVoiceOverlay(
                pillMode = currentPillMode(appConfig.voiceConfig),
                reason = if (!appConfig.isAppEnabled) "master_switch_off" else "floating_toggle_off"
            )
            return
        }
        val voiceConfig = appConfig.voiceConfig
        val nextLang = VoiceLanguageSwitcher.nextLanguage(
            current = voiceConfig.language,
            quickLanguages = voiceConfig.quickLanguages
        )
        if (nextLang == null) {
            refreshOverlayVisibility()
            return
        }

        val updatedModelId = if (voiceConfig.engineMode == VOICE_MODE_ON_DEVICE) {
            val installed = VoiceModelStore.listInstalledModels(service, voiceConfig.selectedModelId)
            val resolved = VoiceLanguageSwitcher.resolveModelIdForLanguage(
                targetUiCode = nextLang,
                currentModelId = voiceConfig.selectedModelId,
                installed = installed
            )
            if (resolved == null) {
                showToast(
                    service.getString(
                        R.string.voice_toast_no_model_for_lang,
                        LanguagePlan.shortLabel(nextLang)
                    )
                )
                return
            }
            resolved
        } else {
            voiceConfig.selectedModelId
        }

        val updated = voiceConfig.copy(
            language = nextLang,
            selectedModelId = updatedModelId
        )
        VoiceSettingsStore.saveVoiceConfig(service, updated)
        updateIdleOverlay(updated)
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
            val vc = serviceRef?.let { VoiceSettingsStore.loadVoiceConfig(it) }
            if (vc != null) {
                updateIdleOverlay(vc)
            } else {
                overlay?.updateState(FloatingPillState.Idle, FloatingPillMode.OnDevice, null)
            }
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
        val appConfig = VoiceSettingsStore.loadAppConfig(service)
        if (!appConfig.isAppEnabled) {
            showToastRes(R.string.voice_toast_master_switch_off)
            disableVoiceOverlay(currentPillMode(appConfig.voiceConfig), "master_switch_off")
            return
        }
        val hasMic = ContextCompat.checkSelfPermission(
            service,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            showToastRes(R.string.voice_toast_mic_off)
            return
        }

        val voiceConfig = appConfig.voiceConfig
        if (mode == DictationMode.ServerRecord) {
            if (!voiceConfig.activeSpeechProfile().isConfigured()) {
                showToastRes(R.string.voice_toast_server_not_configured)
                return
            }
        } else {
            if (VoiceModelStore.resolveActiveModelFiles(service, voiceConfig.selectedModelId) == null) {
                showToastRes(R.string.voice_toast_no_model)
                return
            }
        }

        captureTargetNode(service)
        activeMode = mode
        latestDictatedText = ""
        pendingLiveText = null
        lastFieldWriteMs = 0L

        val started = controller?.start("", mode, voiceConfig) == true
        if (!started) {
            resetTargetState()
            refreshOverlayVisibility()
            showToastRes(R.string.voice_session_already_running)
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
        val pillMode = serviceRef?.let { currentPillMode(VoiceSettingsStore.loadVoiceConfig(it)) }
            ?: FloatingPillMode.OnDevice
        val pillState = when (status) {
            LiveDictationStatus.Idle -> FloatingPillState.Idle
            LiveDictationStatus.Loading -> when (mode) {
                DictationMode.Record, DictationMode.ServerRecord -> FloatingPillState.RecordListening
                else -> FloatingPillState.LiveLoading
            }
            LiveDictationStatus.Listening -> when (mode) {
                DictationMode.Record, DictationMode.ServerRecord -> FloatingPillState.RecordListening
                else -> FloatingPillState.LiveListening
            }
            LiveDictationStatus.Finishing -> FloatingPillState.LiveFinishing
            LiveDictationStatus.Processing -> FloatingPillState.RecordProcessing
            LiveDictationStatus.Uploading -> FloatingPillState.Uploading
        }
        overlay?.updateState(pillState, pillMode)
        if (pillState != FloatingPillState.LiveListening &&
            pillState != FloatingPillState.RecordListening
        ) {
            overlay?.updateAudioLevel(0f)
        }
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
            if (mode == DictationMode.Record || mode == DictationMode.ServerRecord) {
                showToastRes(R.string.voice_toast_no_speech)
            }
            resetTargetState()
            refreshOverlayVisibility()
            return
        }

        val service = serviceRef
        if (captureWasPassword || (service != null && (isFocusedNodePassword(service) || isCurrentEditorPassword(service)))) {
            copyToClipboard(finalDictated)
            showToastRes(R.string.voice_toast_password_copied)
            resetTargetState()
            refreshOverlayVisibility()
            return
        }

        val voiceConfig = service?.let { VoiceSettingsStore.loadVoiceConfig(it) }
        val cleanupFn = runAiCleanupFn
        val aiEnabled = voiceConfig != null && voiceConfig.aiCleanupEnabled && cleanupFn != null
        if (aiEnabled && mode != null && (!detached || mode == DictationMode.Live)) {
            if (mode == DictationMode.Live && !detached && targetNode != null) {
                writeDictatedTextToTarget(finalDictated, isFinal = true)
                if (activeMode == null) {
                    return
                }
            }
            isAiCleaning = true
            val gen = ++aiCleanupGeneration
            val pillMode = currentPillMode(voiceConfig)
            overlay?.updateState(FloatingPillState.AiCleaning, pillMode)
            cleanupFn(voiceConfig.aiCleanupPrompt, finalDictated) { result ->
                mainHandler.post {
                    if (gen != aiCleanupGeneration || activeMode != mode) return@post
                    isAiCleaning = false
                    val cleaned = result.getOrNull()?.trim().orEmpty()
                    val textToUse = if (result.isSuccess && cleaned.isNotEmpty()) {
                        cleaned
                    } else {
                        showToastRes(R.string.voice_toast_ai_cleanup_failed)
                        finalDictated
                    }
                    finalizeDictationOutput(mode, textToUse)
                    updateIdleOverlay(voiceConfig)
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

        if (mode == DictationMode.Record || mode == DictationMode.ServerRecord) {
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
                showToastRes(R.string.voice_toast_copied)
            }
        } else {
            if (detached || targetNode == null) {
                copyToClipboard(finalDictated)
                val msgId = if (targetNode == null) {
                    R.string.voice_toast_no_editable_field
                } else {
                    R.string.voice_toast_copied
                }
                showToastRes(msgId)
            } else {
                val ok = writeDictatedTextToTarget(finalDictated, isFinal = true)
                if (ok) {
                    insertedIntoTargetNode = targetNode
                }
            }
        }

        val saveHistory = service?.let { VoiceSettingsStore.loadVoiceConfig(it).saveToHistoryAndUndo } ?: false
        if (saveHistory) {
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
                detachToClipboard(service.getString(R.string.voice_toast_no_editable_field), dictated)
            }
            return false
        }

        val currentFocus = service.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (currentFocus == null || currentFocus != node || !isUsableTarget(currentFocus)) {
            detachToClipboard(service.getString(R.string.voice_toast_field_switched), dictated)
            return false
        }

        val now = SystemClock.uptimeMillis()
        val actualNow = readActualNodeText(node)
        if (now > writeGraceUntilMs && actualNow != lastWrittenText) {
            if (activeMode == DictationMode.Live) {
                stopLiveOnManualEdit()
            } else {
                detachToClipboard(service.getString(R.string.voice_toast_field_edited), dictated)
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
        if (!ok) {
            if (allowFallbackOnFail) {
                detachToClipboard(service.getString(R.string.voice_toast_insert_failed), dictated)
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
        val textToInsert = LiveFieldEditDetector.sanitizeForTarget(rawText, pkg)
        if (textToInsert.isBlank()) {
            showToastRes(R.string.voice_toast_no_speech)
            return
        }

        val candidateNode = preferredNode?.also { it.refresh() }
            ?: findAnyFocusedNode(service)
            ?: service.rootInActiveWindow

        if (candidateNode?.isPassword == true || isFocusedNodePassword(service) || isCurrentEditorPassword(service)) {
            copyToClipboard(textToInsert)
            showToastRes(R.string.voice_toast_password_copied)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                val im = service.inputMethod
                val ic = im?.currentInputConnection
                val ei = im?.currentInputEditorInfo
                if (ic != null && !isPasswordInputType(ei?.inputType ?: 0)) {
                    expectedProgrammaticText = textToInsert
                    suppressTriggersUntilMs = SystemClock.uptimeMillis() + TRIGGER_SUPPRESS_MS
                    ic.commitText(textToInsert, 1, null)
                    return
                }
            } catch (t: Throwable) {
                Log.w(TAG, "AccessibilityInputConnection.commitText failed: ${t.message}", t)
            }
        }

        copyToClipboard(textToInsert)
        if (candidateNode != null && !candidateNode.isPassword) {
            val supportsPaste = candidateNode.actionList.any { it.id == AccessibilityNodeInfo.ACTION_PASTE }
            if (supportsPaste) {
                suppressTriggersUntilMs = SystemClock.uptimeMillis() + TRIGGER_SUPPRESS_MS
                if (candidateNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                    return
                }
            }
        }

        showToastRes(R.string.voice_toast_copied)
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
        val pillMode = serviceRef?.let { currentPillMode(VoiceSettingsStore.loadVoiceConfig(it)) }
            ?: FloatingPillMode.OnDevice
        overlay?.updateState(FloatingPillState.Idle, pillMode)
        refreshOverlayVisibility()
        showToastRes(R.string.voice_toast_live_stopped)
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
        return AccessibilityNodeTextReader.readActualText(node)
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
        clipboard.setPrimaryClip(ClipData.newPlainText(service.getString(R.string.voice_clipboard_label), text))
    }

    private fun showToastRes(resId: Int) {
        val service = serviceRef ?: return
        showToast(service.getString(resId))
    }

    private fun showToast(message: String) {
        val service = serviceRef ?: return
        mainHandler.post {
            Toast.makeText(service, message, Toast.LENGTH_SHORT).show()
        }
    }

    private const val TAG = "VoiceAccessibility"
    private const val KEY_SNOOZED_UNTIL_MS = "snoozed_until_ms"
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

internal object AccessibilityNodeTextReader {
    fun readActualText(node: AccessibilityNodeInfo): String {
        val rawText = node.text?.toString() ?: ""
        val isHintFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText
        val hintText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) node.hintText?.toString() else null
        val contentDesc = node.contentDescription?.toString()
        val actions = node.actionList
        val supportsSetSelection = actions.any { it.id == AccessibilityNodeInfo.ACTION_SET_SELECTION }
        val supportsMovementGranularity = actions.any {
            it.id == AccessibilityNodeInfo.ACTION_NEXT_AT_MOVEMENT_GRANULARITY ||
                it.id == AccessibilityNodeInfo.ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY
        }
        return resolveActualText(
            rawText = rawText,
            isShowingHintText = isHintFlag,
            hintText = hintText,
            contentDescription = contentDesc,
            selectionStart = node.textSelectionStart,
            selectionEnd = node.textSelectionEnd,
            supportsSetSelection = supportsSetSelection,
            supportsMovementGranularity = supportsMovementGranularity
        )
    }

    fun resolveActualText(
        rawText: String,
        isShowingHintText: Boolean,
        hintText: String?,
        contentDescription: String?,
        selectionStart: Int,
        selectionEnd: Int,
        supportsSetSelection: Boolean,
        supportsMovementGranularity: Boolean
    ): String {
        if (rawText.isEmpty() || isShowingHintText) return ""
        val collapsedAtStart = selectionStart <= 0 && selectionEnd <= 0
        if (collapsedAtStart) {
            if (!hintText.isNullOrEmpty() && rawText == hintText) return ""
            if (!contentDescription.isNullOrEmpty() && rawText == contentDescription) return ""
            // Custom EditTexts (such as Telegram's EditTextBoldCursor) copy placeholder text
            // into info.setText() when empty without setting isShowingHintText or hintText.
            // AOSP TextView only populates selection/granularity actions and positive indices
            // when the underlying Editable buffer is non-empty.
            if (!supportsSetSelection && !supportsMovementGranularity) return ""
        }
        return rawText
    }
}

internal object FloatingVisibilityPolicy {
    fun shouldShowWhenIdle(
        showOnFieldFocus: Boolean,
        showOnKeyboardVisible: Boolean,
        isInteractive: Boolean,
        isKeyguardLocked: Boolean,
        hasFocusedPassword: Boolean,
        hasFocusedEditable: Boolean,
        isKeyboardVisible: Boolean,
        isEditorPassword: Boolean
    ): Boolean {
        if (!isInteractive || isKeyguardLocked) return false
        if (hasFocusedPassword) return false
        if (showOnFieldFocus && hasFocusedEditable) return true
        if (showOnKeyboardVisible && isKeyboardVisible && !isEditorPassword) return true
        return false
    }
}
