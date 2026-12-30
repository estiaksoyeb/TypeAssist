package com.typeassist.app.voice

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

internal object DebugVoiceBridge {
    fun onServiceConnected(
        service: AccessibilityService,
        recordUndoState: (AccessibilityNodeInfo?, String, String) -> Unit = { _, _, _ -> },
        runAiCleanup: (String, String, (Result<String>) -> Unit) -> Unit = { _, _, _ -> }
    ) {}
    fun onAccessibilityEvent(service: AccessibilityService, event: AccessibilityEvent) {}
    fun shouldIgnoreTextEvent(currentText: String): Boolean = false
    fun onInterrupt() {}
    fun onDestroy(service: AccessibilityService) {}
}
