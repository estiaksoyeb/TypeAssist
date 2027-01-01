package com.typeassist.app.service

import android.accessibilityservice.AccessibilityService
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.app.NotificationCompat
import com.google.gson.Gson
import com.typeassist.app.R
import com.typeassist.app.api.AiProvider
import com.typeassist.app.api.CloudflareApiClient
import com.typeassist.app.api.CustomApiClient
import com.typeassist.app.api.GeminiApiClient
import com.typeassist.app.api.LocalLlmClient
import com.typeassist.app.data.AppConfig
import com.typeassist.app.data.HistoryManager
import com.typeassist.app.utils.SnippetMacroEngine
import com.typeassist.app.voice.AccessibilityNodeTextReader
import com.typeassist.app.voice.VoiceAccessibilityBridge
import okhttp3.*
import java.util.regex.Matcher
import java.util.regex.Pattern
import android.util.Log

class MyAccessibilityService : AccessibilityService() {

    private val TAG = "TypeAssistService"
    @Volatile private var isSnippetSelectionVisible = false
    @Volatile private var suppressEventsUntilMs: Long = 0L

    companion object {
        init {
            System.loadLibrary("typeassist")
        }
    }

    external fun stringFromJNI(): String
    external fun loadModel(path: String, useGpu: Boolean): Boolean
    external fun generateResponseNative(prompt: String, temp: Float, topP: Float, maxTokens: Int): String
    external fun stopGenerationNative()
    external fun unloadModel()

    private val client = OkHttpClient()
    private val geminiApiClient = GeminiApiClient(client)
    private val cloudflareApiClient = CloudflareApiClient(client)
    private val customApiClient = CustomApiClient(client)
    private val localLlmClient = LocalLlmClient(this)
    
    private lateinit var overlayManager: OverlayManager
    
    // -- Undo Cache --
    private var lastNode: AccessibilityNodeInfo? = null
    private var originalTextCache: String = ""
    private var undoCacheTimestamp: Long = 0L
    private var allowEmptyUndoCache: Boolean = false

    // -- Debounce --
    private val debounceHandler = Handler(Looper.getMainLooper())
    private var pendingTriggerRunnable: Runnable? = null
    private var servicePrefListener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null
    @Volatile private var cachedMasterEnabled: Boolean = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.d(TAG, "JNI Test: ${stringFromJNI()}")
        overlayManager = OverlayManager(this)
        overlayManager.onUndoAction = { performUndo() }
        overlayManager.onOverlayShown = { 
            Log.d(TAG, "Callback: Overlay Shown")
            isSnippetSelectionVisible = true 
        }
        overlayManager.onOverlayHidden = { 
            Log.d(TAG, "Callback: Overlay Hidden")
            isSnippetSelectionVisible = false 
        }
        val prefs = com.typeassist.app.voice.VoiceSettingsStore.prefs(this)
        cachedMasterEnabled = com.typeassist.app.voice.VoiceSettingsStore.loadAppConfig(this).isAppEnabled
        startPersistentNotification()
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == com.typeassist.app.voice.VoiceSettingsStore.KEY_CONFIG_JSON) {
                debounceHandler.post { applyMasterSwitchState() }
            }
        }
        servicePrefListener = listener
        prefs.registerOnSharedPreferenceChangeListener(listener)
        VoiceAccessibilityBridge.onServiceConnected(
            service = this,
            recordUndoState = { node, previousText, insertedText ->
                recordVoiceUndoAndHistory(node, previousText, insertedText)
            },
            runAiCleanup = { prompt, rawText, callback ->
                runVoiceAiCleanup(prompt, rawText, callback)
            }
        )
        Log.d(TAG, "Service Connected")
    }

    private fun applyMasterSwitchState() {
        val enabled = com.typeassist.app.voice.VoiceSettingsStore.loadAppConfig(this).isAppEnabled
        cachedMasterEnabled = enabled
        if (!enabled) {
            pendingTriggerRunnable?.let { debounceHandler.removeCallbacks(it) }
            pendingTriggerRunnable = null
            debounceHandler.removeCallbacksAndMessages(null)
            if (::overlayManager.isInitialized) {
                overlayManager.hideAll()
            }
            isSnippetSelectionVisible = false
        }
        updatePersistentNotification(enabled)
    }

    private fun startPersistentNotification() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    "typeassist_service",
                    getString(R.string.service_notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = getString(R.string.service_notification_channel_desc)
                    setShowBadge(false)
                }
                val manager = getSystemService(NotificationManager::class.java)
                manager.createNotificationChannel(channel)
            }

            val notification = buildPersistentNotification(cachedMasterEnabled)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(101, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error starting notification", e)
        }
    }

    private fun updatePersistentNotification(isEnabled: Boolean) {
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager?.notify(101, buildPersistentNotification(isEnabled))
        } catch (e: Exception) {
            Log.e(TAG, "Error updating notification", e)
        }
    }

    private fun buildPersistentNotification(isEnabled: Boolean): android.app.Notification {
        val intent = Intent(this, com.typeassist.app.MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        val largeIcon = renderNotificationLargeIcon()
        val title = getString(
            if (isEnabled) R.string.service_notification_title
            else R.string.service_notification_paused_title
        )
        val text = getString(
            if (isEnabled) R.string.service_notification_text
            else R.string.service_notification_paused_text
        )
        return NotificationCompat.Builder(this, "typeassist_service")
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_notification_monochrome)
            .setLargeIcon(largeIcon)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()
    }

    private fun renderNotificationLargeIcon(): android.graphics.Bitmap? = runCatching {
        val drawable = androidx.core.content.ContextCompat.getDrawable(this, R.mipmap.ic_launcher) ?: return@runCatching null
        val sizePx = (48f * resources.displayMetrics.density).toInt().coerceAtLeast(64)
        val bitmap = android.graphics.Bitmap.createBitmap(sizePx, sizePx, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        bitmap
    }.getOrNull()
    private fun suppressEventsFor(durationMs: Long) {
        val until = System.currentTimeMillis() + durationMs
        if (until > suppressEventsUntilMs) {
            suppressEventsUntilMs = until
        }
    }
    private fun tryReadClipboardDirect(): String? {
        return try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
            if (!cm.hasPrimaryClip()) return null
            val clip = cm.primaryClip ?: return null
            if (clip.itemCount <= 0) return null
            val coerced = clip.getItemAt(0)?.coerceToText(this)?.toString()
            if (coerced != null && coerced.isNotEmpty()) coerced else null
        } catch (e: Exception) {
            Log.w(TAG, "Direct clipboard read unavailable: ${e.message}")
            null
        }
    }

    private fun setSelection(node: AccessibilityNodeInfo, pos: Int) {
        try {
            val len = AccessibilityNodeTextReader.readActualText(node).length
            val clamped = pos.coerceIn(0, len)
            val args = Bundle()
            args.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, clamped)
            args.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, clamped)
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args)
        } catch (e: Exception) {
            Log.w(TAG, "setSelection failed: ${e.message}")
        }
    }

    private fun applySnippetWithMacros(
        config: AppConfig,
        inputNode: AccessibilityNodeInfo,
        currentText: String,
        prefix: String,
        rawTemplate: String,
        suffix: String
    ) {
        if (!inputNode.refresh()) {
            Log.e(TAG, "Could not refresh input node for snippet insertion")
            return
        }

        if (!SnippetMacroEngine.containsMacros(rawTemplate)) {
            suppressEventsFor(400L)
            pasteText(inputNode, prefix + rawTemplate + suffix)
            return
        }

        originalTextCache = currentText
        lastNode = inputNode
        undoCacheTimestamp = System.currentTimeMillis()
        if (config.isHistoryEnabled) HistoryManager.add(originalTextCache)

        val directClip = if (rawTemplate.contains(SnippetMacroEngine.CLIPBOARD_TOKEN)) {
            tryReadClipboardDirect()
        } else {
            null
        }
        val plan = SnippetMacroEngine.plan(
            prefix = prefix,
            template = rawTemplate,
            suffix = suffix,
            directClipboard = directClip,
            dateFormatPattern = config.dateFormatPattern,
            timeFormatPattern = config.timeFormatPattern
        )

        if (!plan.needsActionPaste) {
            suppressEventsFor(600L)
            pasteText(inputNode, plan.text)
            if (plan.hasCursor) {
                debounceHandler.postDelayed({
                    if (inputNode.refresh()) {
                        setSelection(inputNode, plan.cursorIndex)
                    }
                }, 50L)
            }
            overlayManager.showUndoButton(config)
            return
        }

        val baseLen = plan.text.length
        suppressEventsFor(1200L)
        pasteText(inputNode, plan.text)
        debounceHandler.postDelayed({
            if (!inputNode.refresh()) return@postDelayed
            setSelection(inputNode, plan.clipInsertIndex)
            debounceHandler.postDelayed({
                if (!inputNode.refresh()) return@postDelayed
                inputNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                if (plan.hasCursor) {
                    debounceHandler.postDelayed({
                        if (!inputNode.refresh()) return@postDelayed
                        val updatedText = AccessibilityNodeTextReader.readActualText(inputNode)
                        val pastedDelta = (updatedText.length - baseLen).coerceAtLeast(0)
                        val targetCursor = SnippetMacroEngine.computeFinalCursor(plan, pastedDelta, updatedText.length)
                        setSelection(inputNode, targetCursor)
                    }, 120L)
                }
            }, 50L)
        }, 50L)
        overlayManager.showUndoButton(config)
    }
    private fun isDarkMode(): Boolean {
        return (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event == null) return

        val currentAppConfig = com.typeassist.app.voice.VoiceSettingsStore.loadAppConfig(this)
        cachedMasterEnabled = currentAppConfig.isAppEnabled
        if (!currentAppConfig.isAppEnabled) {
            VoiceAccessibilityBridge.onMasterDisabled()
            return
        }

        VoiceAccessibilityBridge.onAccessibilityEvent(this, event)

        if (event.packageName?.toString() == packageName) {
            val prefs = getSharedPreferences("GeminiConfig", Context.MODE_PRIVATE)
            val isTesting = prefs.getBoolean("is_testing_active", false)
            if (!isTesting) return
        }

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.refresh()
            return
        }

        if (event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
            if (System.currentTimeMillis() < suppressEventsUntilMs) return
            // Skip processing for internal events with no actual changes
            if (event.addedCount == 0 && event.removedCount == 0) return

            Log.d(TAG, "Event: TYPE_VIEW_TEXT_CHANGED | added: ${event.addedCount} | removed: ${event.removedCount} | text: ${event.text}")

            val inputNode = event.source ?: rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return
            var currentText = com.typeassist.app.voice.AccessibilityNodeTextReader.readActualText(inputNode)
            val nodeHasRawText = !inputNode.text.isNullOrEmpty()
            if (currentText.isEmpty() && !nodeHasRawText && event.text.isNotEmpty()) {
                currentText = event.text.joinToString("")
            }
            if (VoiceAccessibilityBridge.shouldIgnoreTextEvent(currentText)) {
                debounceHandler.removeCallbacksAndMessages(null)
                return
            }

            debounceHandler.removeCallbacksAndMessages(null)
            Log.d(TAG, "Current Text: '$currentText'")

            val prefs = getSharedPreferences("GeminiConfig", Context.MODE_PRIVATE)
            val configJson = prefs.getString("config_json", null)
            if (configJson == null) {
                Log.e(TAG, "config_json is null!")
                return
            }

            try {
                val gson = com.google.gson.GsonBuilder().create()
                val config = gson.fromJson(configJson, AppConfig::class.java)
                
                // Migration: Convert old single content to contents list
                config.snippets?.forEach { snippet ->
                    if (snippet.contents == null) snippet.contents = mutableListOf()
                    if (snippet.content != null && snippet.content.isNotEmpty()) {
                        if (!snippet.contents.contains(snippet.content)) {
                            snippet.contents.add(snippet.content)
                        }
                        snippet.content = ""
                    }
                }
                
                if (!config.isAppEnabled) {
                    return
                }

                // --- 0. Global Inline Transformation ---
                val globalTriggerPattern = config.globalTriggerPattern
                if (globalTriggerPattern.contains("%") && globalTriggerPattern.length >= 3) {
                    val globalRegexStr = buildGlobalTriggerRegex(globalTriggerPattern)
                    val globalTransformRegex = Pattern.compile(globalRegexStr)
                    val globalMatcher = globalTransformRegex.matcher(currentText)
                    if (globalMatcher.find()) {
                        Log.d(TAG, "Global Trigger Match Found")
                        val contextText = globalMatcher.group(1) ?: ""
                        val instruction = globalMatcher.group(2) ?: ""

                        if (contextText.isNotBlank() && instruction.isNotBlank()) {
                            originalTextCache = currentText
                            if (config.isHistoryEnabled) HistoryManager.add(originalTextCache)
                            lastNode = inputNode
                            undoCacheTimestamp = System.currentTimeMillis()

                            overlayManager.showLoading(config)
                            overlayManager.hideUndoButton()

                            val systemPrompt = "Rewrite the following text according to this instruction: $instruction. Return ONLY the rewritten text, no explanations, no chat."
                            
                        performAICall(config, systemPrompt, contextText) { result ->
                            overlayManager.hideLoading()
                            result.onSuccess { aiText ->
                                processAiResult(config, inputNode, currentText, aiText, replaceWhole = true)
                            }.onFailure {
                                overlayManager.showToast(it.message ?: getString(R.string.service_toast_unknown_error))
                            }
                        }

                            return
                        }
                    }
                }

                // -- Snippets Logic --
                val snippetPrefix = config.snippetTriggerPrefix
                val saveSnippetPattern = config.saveSnippetPattern
                val snippets = config.snippets.sortedByDescending { it.trigger.length }

                var matchedAnySnippet = false
                for (s in snippets) {
                    val fullTrigger = snippetPrefix + s.trigger
                    val idx = currentText.lastIndexOf(fullTrigger)
                    if (idx != -1) {
                        val isAtEnd = idx + fullTrigger.length == currentText.length
                        if (config.allowTriggerAnywhere || isAtEnd) {
                            matchedAnySnippet = true
                            Log.d(TAG, "Snippet Match: ${s.trigger}, variations: ${s.contents?.size ?: "null"}")
                            val variations = s.contents?.filter { it.isNotEmpty() } ?: emptyList()
                            if (variations.size > 1) {
                                // Show selection overlay
                                Log.d(TAG, "Showing selection overlay for '${s.trigger}' with ${variations.size} variations")
                                pendingTriggerRunnable?.let { debounceHandler.removeCallbacks(it) }
                                overlayManager.showSnippetSelection(s.trigger, variations, isDarkMode()) { selected ->
                                    Log.d(TAG, "Variation selected: '$selected'")
                                    val prefix = currentText.substring(0, idx)
                                    val suffix = currentText.substring(idx + fullTrigger.length)
                                    applySnippetWithMacros(config, inputNode, currentText, prefix, selected, suffix)
                                }
                                return
                            } else if (variations.isNotEmpty() || s.content.isNotEmpty()) {
                                val replacement = if (variations.isNotEmpty()) variations[0] else s.content
                                Log.d(TAG, "Single variation match. Scheduling auto-replacement for '${s.trigger}'")
                                val runnable = Runnable {
                                    val prefix = currentText.substring(0, idx)
                                    val suffix = currentText.substring(idx + fullTrigger.length)
                                    applySnippetWithMacros(config, inputNode, currentText, prefix, replacement, suffix)
                                }
                                pendingTriggerRunnable = runnable
                                debounceHandler.postDelayed(runnable, config.triggerDebounceMs)
                                return
                            }
                        }
                    }
                }

                if (!matchedAnySnippet && !isSnippetSelectionVisible) {
                    if (overlayManager != null) { 
                         Log.d(TAG, "No snippet match in current text. Hiding selection overlay.")
                         overlayManager.hideSnippetSelection()
                    }
                }

                // Robust check for saveSnippetPattern
                if (saveSnippetPattern.split("%").size == 3 && saveSnippetPattern.length >= 5) {
                    val saveMatcher = Pattern.compile(buildSaveSnippetRegex(saveSnippetPattern)).matcher(currentText)
                    if (saveMatcher.find()) {
                        Log.d(TAG, "Save Snippet Match Found")
                        val fullMatch = saveMatcher.group(0) ?: ""
                        val newTrigger = saveMatcher.group(1)?.trim() ?: ""
                        val newContent = saveMatcher.group(2)?.trim() ?: ""

                        if (newTrigger.isNotEmpty() && newContent.isNotEmpty()) {
                            val existing = config.snippets.find { it.trigger == newTrigger }
                            if (existing != null) {
                                if (!existing.contents.contains(newContent)) {
                                    existing.contents.add(newContent)
                                }
                            } else {
                                config.snippets.add(com.typeassist.app.data.Snippet(newTrigger, contents = mutableListOf(newContent)))
                            }
                            prefs.edit().putString("config_json", gson.toJson(config)).apply()
                            val cleanText = currentText.replace(fullMatch, newContent)
                            pasteText(inputNode, cleanText)
                            overlayManager.showToast(getString(R.string.service_toast_snippet_saved, newTrigger))
                            return
                        }
                    }
                }

                // -- Utility Belt --
                findBalancedCommand(currentText, "(.c:")?.let { (fullMatch, expr) ->
                    val result = com.typeassist.app.utils.UtilityBelt.evaluateMath(expr)
                    originalTextCache = currentText
                    if (config.isHistoryEnabled) HistoryManager.add(originalTextCache)
                    lastNode = inputNode
                    undoCacheTimestamp = System.currentTimeMillis()
                    
                    val idx = currentText.lastIndexOf(fullMatch)
                    if (idx != -1) {
                        val prefix = currentText.substring(0, idx)
                        val suffix = currentText.substring(idx + fullMatch.length)
                        val newText = prefix + result + suffix
                        pasteText(inputNode, newText)
                    }
                    overlayManager.showUndoButton(config)
                    return
                }

                val utilityTriggers = mapOf(
                    ".now" to { com.typeassist.app.utils.UtilityBelt.getTime(config.timeFormatPattern) },
                    ".date" to { com.typeassist.app.utils.UtilityBelt.getDate(config.dateFormatPattern) },
                    ".pass" to { com.typeassist.app.utils.UtilityBelt.generatePassword() }
                )

                for ((uTrigger, uAction) in utilityTriggers) {
                    val idx = currentText.lastIndexOf(uTrigger)
                    if (idx != -1) {
                         val isAtEnd = idx + uTrigger.length == currentText.length
                         if (config.allowTriggerAnywhere || isAtEnd) {
                             val result = uAction()
                             originalTextCache = currentText
                             if (config.isHistoryEnabled) HistoryManager.add(originalTextCache)
                             lastNode = inputNode
                             undoCacheTimestamp = System.currentTimeMillis()
                             
                             val prefix = currentText.substring(0, idx)
                             val suffix = currentText.substring(idx + uTrigger.length)
                             val newText = prefix + result + suffix
                             
                             pasteText(inputNode, newText)
                             overlayManager.showUndoButton(config)
                             return
                         }
                    }
                }

                val undoCommandPattern = config.undoCommandPattern.trim()
                val timeSinceCache = System.currentTimeMillis() - undoCacheTimestamp
                if (currentText.endsWith(undoCommandPattern) && originalTextCache.isNotEmpty() && timeSinceCache < 300000) {
                    suppressEventsFor(1200L)
                    pasteText(inputNode, originalTextCache)
                    return
                }
                
                val triggers = config.triggers
                val inlineCommands = config.inlineCommands

                // -- Process Inline Commands --
                for (inlineCommand in inlineCommands) {
                    val inlinePattern = inlineCommand.pattern
                    val inlinePromptTemplate = inlineCommand.prompt
                    if (inlinePattern.contains("%") && inlinePattern.length >= 3) {
                        val regexPattern = Pattern.compile(buildRegexFromInlinePattern(inlinePattern))
                        val matcher = regexPattern.matcher(currentText)

                        if (matcher.find()) {
                            val fullMatchedString = matcher.group(0) ?: continue
                            val userPrompt = matcher.group(1) ?: continue
                            Log.d(TAG, "Inline Command Match: $inlinePattern | User Prompt: $userPrompt")

                            originalTextCache = currentText
                            if (config.isHistoryEnabled) HistoryManager.add(originalTextCache)
                            lastNode = inputNode

                            overlayManager.showLoading(config)
                            overlayManager.hideUndoButton()

                            performAICall(config, inlinePromptTemplate, userPrompt) { result ->
                                overlayManager.hideLoading()
                                result.onSuccess { aiText ->
                                    Log.d(TAG, "AI Success: ${aiText.take(50)}...")
                                    val newText = currentText.replaceFirst(Pattern.quote(fullMatchedString).toRegex(), Matcher.quoteReplacement(aiText))
                                    processAiResult(config, inputNode, currentText, newText, replaceWhole = true)
                                }.onFailure {
                                    Log.e(TAG, "AI Failure: ${it.message}")
                                    overlayManager.showToast(it.message ?: getString(R.string.service_toast_unknown_error))
                                }
                            }
                            return
                        }
                    }
                }

                // -- Process Trailing Triggers (Debounced) --
                for (trigger in triggers) {
                    val pattern = trigger.pattern
                    val prompt = trigger.prompt

                    val triggerIndex = findTriggerIndex(currentText, pattern, config.allowTriggerAnywhere, config.ignorePrecedingWhitespace)
                    if (triggerIndex != -1) {
                        val textToProcess = currentText.substring(0, triggerIndex).trim()
                        Log.d(TAG, "Trigger Match: $pattern | Input Text: $textToProcess")
                        
                        val suffix = if (currentText.length > triggerIndex + pattern.length) {
                             currentText.substring(triggerIndex + pattern.length)
                        } else { "" }
                        
                        if (textToProcess.length > 1) {
                            val runnable = Runnable {
                                if (!inputNode.refresh()) return@Runnable
                                originalTextCache = textToProcess
                                lastNode = inputNode
                                undoCacheTimestamp = System.currentTimeMillis()
                                if (config.isHistoryEnabled) HistoryManager.add(originalTextCache)

                                overlayManager.showLoading(config)
                                overlayManager.hideUndoButton() 

                                performAICall(config, prompt, textToProcess) { result ->
                                    overlayManager.hideLoading()
                                    result.onSuccess { aiText ->
                                        Log.d(TAG, "AI Success: ${aiText.take(50)}...")
                                        val finalText = aiText + suffix
                                        processAiResult(config, inputNode, null, finalText, replaceWhole = true)
                                    }.onFailure {
                                        Log.e(TAG, "AI Failure: ${it.message}")
                                        overlayManager.showToast(it.message ?: getString(R.string.service_toast_unknown_error))
                                    }
                                }
                            }
                            pendingTriggerRunnable = runnable
                            debounceHandler.postDelayed(runnable, config.triggerDebounceMs)
                        }
                        return
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error in onAccessibilityEvent", e)
            }
        }
    }

    private fun processAiResult(config: AppConfig, node: AccessibilityNodeInfo, currentText: String?, aiText: String, replaceWhole: Boolean) {
        val cleanedText = cleanAiText(aiText)

        if (cleanedText.isBlank()) {
            Log.w(TAG, "AI returned empty result after cleaning. Raw length=${aiText.length}")
            overlayManager.showToast(getString(R.string.service_toast_empty_ai_output))
            return
        }

        val nightModeFlags = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        val isDarkMode = nightModeFlags == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val wordCount = cleanedText.split("\\s+".toRegex()).size

        if (wordCount > 15 && config.enablePreviewDialog) {
            overlayManager.showPreviewDialog(cleanedText, isDarkMode) {
                pasteText(node, cleanedText)
                overlayManager.showUndoButton(config)
            }
        } else {
            pasteText(node, cleanedText)
            overlayManager.showUndoButton(config)
        }
    }

    private fun cleanAiText(text: String): String {
        var result = text.trim()

        // Remove surrounding pipe signs if present
        if (result.startsWith("|") && result.endsWith("|")) {
            result = result.substring(1, result.length - 1).trim()
        }

        // Remove surrounding quotes if present
        if ((result.startsWith("\"") && result.endsWith("\"")) ||
            (result.startsWith("'") && result.endsWith("'"))) {
            result = result.substring(1, result.length - 1).trim()
        }

        return result
    }

    private fun performAICall(config: AppConfig, prompt: String, userText: String, callback: (Result<String>) -> Unit) {
        Log.d(TAG, "Performing AI Call: Provider=${config.provider}, Timeout=${config.apiTimeoutSeconds}s")
        val provider: AiProvider = when (config.provider) {
            "cloudflare" -> cloudflareApiClient
            "custom" -> customApiClient
            "local" -> localLlmClient
            else -> geminiApiClient
        }
        provider.generateResponse(prompt, userText, config) { result ->
            debounceHandler.post { callback(result) }
        }
    }

    private fun findTriggerIndex(text: String, trigger: String, allowAnywhere: Boolean, ignoreWhitespace: Boolean): Int {
        if (!allowAnywhere) {
            if (!text.endsWith(trigger)) return -1
            val triggerStartIndex = text.length - trigger.length
            if (!ignoreWhitespace && triggerStartIndex > 0 && !text[triggerStartIndex - 1].isWhitespace()) return -1
            return triggerStartIndex
        }

        var idx = text.lastIndexOf(trigger)
        while (idx != -1) {
            val startOk = ignoreWhitespace || (idx == 0) || text[idx - 1].isWhitespace()
            val endIdx = idx + trigger.length
            val endOk = (endIdx == text.length) || text[endIdx].isWhitespace()
            
            if (startOk && endOk) return idx
            
            idx = text.lastIndexOf(trigger, idx - 1)
        }
        return -1
    }

    private fun performUndo() {
        val timeSinceCache = System.currentTimeMillis() - undoCacheTimestamp
        val hasRestorableText = originalTextCache.isNotEmpty() || allowEmptyUndoCache
        if (lastNode != null && hasRestorableText && timeSinceCache < 300000) {
            if (lastNode!!.refresh()) {
                suppressEventsFor(1200L)
                pasteText(lastNode!!, originalTextCache)
                overlayManager.showToast(getString(R.string.service_toast_undone))
            }
        }
        allowEmptyUndoCache = false
        overlayManager.hideUndoButton()
    }

    private fun recordVoiceUndoAndHistory(
        node: AccessibilityNodeInfo?,
        previousText: String,
        insertedText: String
    ) {
        val prefs = getSharedPreferences("GeminiConfig", Context.MODE_PRIVATE)
        val configJson = prefs.getString("config_json", null)
        val config = configJson?.let {
            runCatching { Gson().fromJson(it, AppConfig::class.java) }.getOrNull()
        }
        if (config?.isHistoryEnabled != false && insertedText.isNotBlank()) {
            HistoryManager.add(insertedText)
        }
        if (node != null) {
            originalTextCache = previousText
            lastNode = node
            undoCacheTimestamp = System.currentTimeMillis()
            allowEmptyUndoCache = previousText.isEmpty()
            if (config != null) {
                overlayManager.showUndoButton(config)
            }
        }
    }

    private fun runVoiceAiCleanup(
        prompt: String,
        rawText: String,
        callback: (Result<String>) -> Unit
    ) {
        val prefs = getSharedPreferences("GeminiConfig", Context.MODE_PRIVATE)
        val configJson = prefs.getString("config_json", null)
        if (configJson == null) {
            callback(Result.failure(IllegalStateException(getString(R.string.voice_err_config_not_initialized))))
            return
        }
        val config = runCatching { Gson().fromJson(configJson, AppConfig::class.java) }.getOrNull()
        if (config == null) {
            callback(Result.failure(IllegalStateException(getString(R.string.voice_err_invalid_config))))
            return
        }
        performAICall(config, prompt, rawText) { result ->
            callback(result.map { cleanAiText(it) })
        }
    }

    private fun pasteText(node: AccessibilityNodeInfo, text: String) {
        suppressEventsFor(350L)
        val arguments = Bundle()
        arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
    }

    private fun buildRegexFromInlinePattern(inlinePattern: String): String {
        return Pattern.quote(inlinePattern).replace("%", "\\E(.+?)\\Q").replace("\\Q\\E", "")
    }

    private fun buildSaveSnippetRegex(pattern: String): String {
        val parts = pattern.split("%", limit = 3)
        if (parts.size != 3) return Pattern.quote(pattern)
        return Pattern.quote(parts[0]) + "(.+?)" + Pattern.quote(parts[1]) + "(.+?)" + Pattern.quote(parts[2])
    }

    private fun findBalancedCommand(text: String, startPattern: String): Pair<String, String>? {
        val startIndex = text.lastIndexOf(startPattern)
        if (startIndex == -1) return null
        val contentStartIndex = startIndex + startPattern.length
        var balance = 0
        var endIndex = -1
        for (i in contentStartIndex until text.length) {
            when (text[i]) {
                '(' -> balance++
                ')' -> { if (balance == 0) { endIndex = i; break }; balance-- }
            }
        }
        if (endIndex != -1) return Pair(text.substring(startIndex, endIndex + 1), text.substring(contentStartIndex, endIndex))
        return null
    }

    private fun buildGlobalTriggerRegex(pattern: String): String {
        val parts = pattern.split("%", limit = 2)
        if (parts.size != 2) return "(?s)(.*)\\Q${pattern}\\E\\s*$"
        return "(?s)(.*)" + Pattern.quote(parts[0]) + "(.+?)" + Pattern.quote(parts[1]) + "\\s*$"
    }

    override fun onInterrupt() {
        overlayManager.hideAll()
        VoiceAccessibilityBridge.onInterrupt()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        super.onDestroy()
        servicePrefListener?.let { listener ->
            com.typeassist.app.voice.VoiceSettingsStore.prefs(this)
                .unregisterOnSharedPreferenceChangeListener(listener)
        }
        servicePrefListener = null
        debounceHandler.removeCallbacksAndMessages(null)
        VoiceAccessibilityBridge.onDestroy(this)
        unloadModel()
        if (::overlayManager.isInitialized) {
            overlayManager.hideAll()
        }
    }
}
