package com.typeassist.app.voice

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TinyAsrTestScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    fun checkAccessibility(): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        )
        return enabled?.contains("${context.packageName}/com.typeassist.app.service.MyAccessibilityService") == true
    }

    fun checkMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    var floatingEnabled by remember { mutableStateOf(DebugVoiceBridge.isFloatingEnabled(context)) }
    var isAccessibilityOn by remember { mutableStateOf(checkAccessibility()) }
    var hasMicPermission by remember { mutableStateOf(checkMicPermission()) }

    var selectedLanguage by remember { mutableStateOf(TinyAsrDebugPrefs.getSelectedLanguage(context)) }
    var threadCount by remember { mutableIntStateOf(TinyAsrDebugPrefs.getThreadCount(context)) }
    var availableLanguages by remember { mutableStateOf(listOf("en", "ru", "uk")) }

    LaunchedEffect(Unit) {
        val probed = withContext(Dispatchers.IO) {
            runCatching {
                val (modelFile, vadFile) = TinyAsrTester.ensureModelAndVadFiles(context.applicationContext)
                TinyAsrTester.probeModelLanguages(modelFile, vadFile).getOrNull()
            }.getOrNull()
        }
        if (!probed.isNullOrEmpty()) {
            availableLanguages = probed
            if (selectedLanguage !in probed) {
                selectedLanguage = probed.first()
                TinyAsrDebugPrefs.setSelectedLanguage(context, selectedLanguage)
            }
        }
    }

    var liveText by remember { mutableStateOf("") }
    var liveStatus by remember { mutableStateOf(LiveDictationStatus.Idle) }
    var liveCycles by remember { mutableIntStateOf(0) }

    var isWavRunning by remember { mutableStateOf(false) }
    var wavRunCount by remember { mutableIntStateOf(0) }
    var wavResult by remember { mutableStateOf<TinyAsrRunResult?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val latestLiveText by rememberUpdatedState(liveText)
    var startAfterPermission by remember { mutableStateOf(false) }

    val controller = remember(context.applicationContext) {
        TinyAsrLiveController(
            appContext = context.applicationContext,
            onStatusChanged = { newStatus ->
                if (liveStatus != LiveDictationStatus.Idle && newStatus == LiveDictationStatus.Idle) {
                    liveCycles += 1
                }
                liveStatus = newStatus
            },
            onTextChanged = { updated -> liveText = updated },
            onError = { err -> errorMessage = err }
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        val shouldStart = startAfterPermission
        startAfterPermission = false
        if (granted) {
            errorMessage = null
            if (shouldStart && !controller.start(latestLiveText, DictationMode.Live)) {
                errorMessage = "Another voice session is already running"
            }
        } else {
            errorMessage = "Microphone permission denied. Grant RECORD_AUDIO permission to dictate."
        }
    }

    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isAccessibilityOn = checkAccessibility()
                hasMicPermission = checkMicPermission()
                floatingEnabled = DebugVoiceBridge.isFloatingEnabled(context)
            } else if (event == Lifecycle.Event.ON_STOP) {
                controller.stop()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            controller.stop()
        }
    }

    val isDictating = liveStatus != LiveDictationStatus.Idle

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("TinyASR Test (Debug)") },
                navigationIcon = {
                    IconButton(onClick = {
                        controller.stop()
                        onBack()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.primary,
                    navigationIconContentColor = MaterialTheme.colorScheme.primary
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Floating Voice Buttons",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Show Live & Record overlay when a text field is focused",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = floatingEnabled,
                            onCheckedChange = { checked ->
                                floatingEnabled = checked
                                DebugVoiceBridge.setFloatingEnabled(context, checked)
                            }
                        )
                    }

                    if (!isAccessibilityOn || !hasMicPermission) {
                        HorizontalDivider()
                        if (!isAccessibilityOn) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Accessibility Service is off",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = {
                                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                }) {
                                    Text("Enable")
                                }
                            }
                        }
                        if (!hasMicPermission) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Microphone permission is off",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = {
                                    startAfterPermission = false
                                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }) {
                                    Text("Grant")
                                }
                            }
                        }
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Language & Threads",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Language (one per session, from active model)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        availableLanguages.forEach { lang ->
                            FilterChip(
                                selected = selectedLanguage == lang,
                                enabled = !isDictating && !isWavRunning,
                                onClick = {
                                    selectedLanguage = lang
                                    TinyAsrDebugPrefs.setSelectedLanguage(context, lang)
                                },
                                label = { Text(lang) }
                            )
                        }
                    }
                    Text(
                        text = "Threads (0 = Auto big cores)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(0 to "Auto", 1 to "1", 2 to "2", 4 to "4").forEach { (count, label) ->
                            FilterChip(
                                selected = threadCount == count,
                                enabled = !isDictating && !isWavRunning,
                                onClick = {
                                    threadCount = count
                                    TinyAsrDebugPrefs.setThreadCount(context, count)
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                }
            }

            Text(
                text = "Live Voice Typing (TinyASR session, $selectedLanguage)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            OutlinedTextField(
                value = liveText,
                onValueChange = { liveText = it },
                readOnly = isDictating,
                label = { Text("Dictation box") },
                placeholder = { Text("Type or tap Start to dictate...") },
                minLines = 4,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth()
            )

            val statusLabel = when (liveStatus) {
                LiveDictationStatus.Idle -> "Idle"
                LiveDictationStatus.Loading -> "Loading…"
                LiveDictationStatus.Listening -> "Listening"
                LiveDictationStatus.Finishing -> "Finishing…"
                LiveDictationStatus.Processing -> "Processing…"
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Status: $statusLabel",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = when (liveStatus) {
                        LiveDictationStatus.Listening -> MaterialTheme.colorScheme.primary
                        LiveDictationStatus.Loading,
                        LiveDictationStatus.Finishing,
                        LiveDictationStatus.Processing -> MaterialTheme.colorScheme.tertiary
                        LiveDictationStatus.Idle -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                if (liveCycles > 0) {
                    Text(
                        text = "Cycles: $liveCycles",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Button(
                onClick = {
                    when (liveStatus) {
                        LiveDictationStatus.Idle -> {
                            errorMessage = null
                            if (checkMicPermission()) {
                                if (!controller.start(liveText, DictationMode.Live)) {
                                    errorMessage = "Another voice session is already running"
                                }
                            } else {
                                startAfterPermission = true
                                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                        LiveDictationStatus.Loading, LiveDictationStatus.Listening -> {
                            controller.stop()
                        }
                        LiveDictationStatus.Finishing, LiveDictationStatus.Processing -> Unit
                    }
                },
                enabled = !isWavRunning &&
                    liveStatus != LiveDictationStatus.Finishing &&
                    liveStatus != LiveDictationStatus.Processing,
                modifier = Modifier.fillMaxWidth()
            ) {
                when (liveStatus) {
                    LiveDictationStatus.Idle -> Text("Start")
                    LiveDictationStatus.Loading, LiveDictationStatus.Listening -> Text("Stop")
                    LiveDictationStatus.Finishing, LiveDictationStatus.Processing -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("Stopping…")
                    }
                }
            }

            errorMessage?.let { msg ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Error",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Spacer(Modifier.height(6.dp))
                        SelectionContainer {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            Text(
                text = "WAV File Test (sample_en.wav, file API)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            OutlinedButton(
                onClick = {
                    if (isWavRunning || isDictating || TinyAsrLiveController.isAnySessionActive()) return@OutlinedButton
                    isWavRunning = true
                    errorMessage = null
                    scope.launch {
                        val outcome = withContext(Dispatchers.IO) {
                            TinyAsrTester.transcribeSample(context.applicationContext)
                        }
                        outcome
                            .onSuccess { res ->
                                wavRunCount += 1
                                wavResult = res
                            }
                            .onFailure { err ->
                                errorMessage = err.message ?: err.toString()
                            }
                        isWavRunning = false
                    }
                },
                enabled = !isWavRunning && !isDictating,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isWavRunning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("Transcribing...")
                } else {
                    Text("Transcribe")
                }
            }

            if (wavRunCount > 0) {
                Text(
                    text = "Completed runs: $wavRunCount",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            wavResult?.let { res ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Transcript",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        SelectionContainer {
                            Text(
                                text = res.transcript.ifBlank { "(empty)" },
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Timings",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        MetricRow(
                            label = "Model load time",
                            value = String.format(Locale.US, "%.0f ms", res.modelLoadMs)
                        )
                        MetricRow(
                            label = "Decode time",
                            value = String.format(Locale.US, "%.0f ms", res.decodeMs)
                        )
                        MetricRow(
                            label = "Audio duration",
                            value = String.format(Locale.US, "%.2f s", res.audioDurationSec)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
    }
}
