package com.typeassist.app.voice

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

object DebugVoiceEntry {
    @Composable
    fun HomeMenuSection(onOpen: () -> Unit) {
        // Debug-only feature; intentionally empty in release builds.
    }

    @Composable
    fun Screen(onBack: () -> Unit) {
        LaunchedEffect(Unit) { onBack() }
    }
}
