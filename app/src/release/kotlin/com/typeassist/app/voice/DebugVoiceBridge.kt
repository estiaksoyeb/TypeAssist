package com.typeassist.app.voice

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

internal object DebugVoiceBridge {
    fun onServiceConnected(service: AccessibilityService) {}
    fun onAccessibilityEvent(service: AccessibilityService, event: AccessibilityEvent) {}
    fun shouldIgnoreTextEvent(currentText: String): Boolean = false
    fun onInterrupt() {}
    fun onDestroy(service: AccessibilityService) {}
}
