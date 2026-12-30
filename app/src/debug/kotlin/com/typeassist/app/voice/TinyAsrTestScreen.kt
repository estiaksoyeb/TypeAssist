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
import androidx.compose.material3.LinearProgressIndicator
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
    var maxRecordingSec by remember { mutableIntStateOf(TinyAsrDebugPrefs.getMaxRecordingSeconds(context)) }
    var voiceHistoryEnabled by remember { mutableStateOf(TinyAsrDebugPrefs.isVoiceHistoryEnabled(context)) }
    var aiCleanupEnabled by remember { mutableStateOf(TinyAsrDebugPrefs.isAiCleanupEnabled(context)) }
    var aiCleanupPrompt by remember { mutableStateOf(TinyAsrDebugPrefs.getAiCleanupPrompt(context)) }
    var availableLanguages by remember { mutableStateOf(listOf("en", "ru", "uk")) }

    var installedModels by remember { mutableStateOf<List<InstalledVoiceModel>>(emptyList()) }
    var activeModelName by remember { mutableStateOf(TinyAsrDebugPrefs.getActiveModelFile(context)) }
    var showCatalog by remember { mutableStateOf(false) }
    var catalogQuery by remember { mutableStateOf("") }
    var modelBusyLabel by remember { mutableStateOf<String?>(null) }
    var downloadProgress by remember { mutableStateOf<Float?>(null) }
    var tinyParInstalled by remember { mutableStateOf(VoiceModelStore.isTinyParInstalled(context)) }
    var tinyParEnabled by remember { mutableStateOf(TinyAsrDebugPrefs.isTinyParEnabled(context)) }

    suspend fun reloadModelState() {
        val (models, langs, parReady) = withContext(Dispatchers.IO) {
            val list = VoiceModelStore.listInstalledModels(context.applicationContext)
            val (modelFile, vadFile) = VoiceModelStore.resolveActiveModelFiles(context.applicationContext)
            val probed = TinyAsrTester.probeModelLanguages(modelFile, vadFile).getOrNull().orEmpty()
            val par = VoiceModelStore.isTinyParInstalled(context.applicationContext)
            Triple(list, probed, par)
        }
        installedModels = models
        activeModelName = TinyAsrDebugPrefs.getActiveModelFile(context)
        tinyParInstalled = parReady
        if (langs.isNotEmpty()) {
            availableLanguages = langs
            if (selectedLanguage !in langs) {
                selectedLanguage = langs.first()
                TinyAsrDebugPrefs.setSelectedLanguage(context, selectedLanguage)
            }
        }
    }

    LaunchedEffect(Unit) {
        reloadModelState()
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
            onError = { err -> errorMessage = err },
            onMaxDurationReached = {
                errorMessage = "Max recording limit (${maxRecordingSec}s) reached — stopped cleanly"
            }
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

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        errorMessage = null
        modelBusyLabel = "Importing…"
        downloadProgress = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                VoiceModelStore.importFromUri(context.applicationContext, uri)
            }
            res.onSuccess { imported ->
                withContext(Dispatchers.IO) {
                    VoiceModelStore.activateModel(context.applicationContext, imported.fileName)
                }
                reloadModelState()
            }.onFailure { err ->
                errorMessage = err.message ?: err.toString()
            }
            modelBusyLabel = null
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
                                enabled = !isDictating && !isWavRunning && modelBusyLabel == null,
                                onClick = {
                                    threadCount = count
                                    TinyAsrDebugPrefs.setThreadCount(context, count)
                                },
                                label = { Text(label) }
                            )
                        }
                    }

                    Text(
                        text = "Max recording cap",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            120 to "2m",
                            300 to "5m",
                            600 to "10m",
                            0 to "No limit"
                        ).forEach { (sec, label) ->
                            FilterChip(
                                selected = maxRecordingSec == sec,
                                enabled = !isDictating && !isWavRunning && modelBusyLabel == null,
                                onClick = {
                                    maxRecordingSec = sec
                                    TinyAsrDebugPrefs.setMaxRecordingSeconds(context, sec)
                                },
                                label = { Text(label) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Save to TypeAssist History & Undo",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Log final dictation to History and show Undo overlay",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = voiceHistoryEnabled,
                            onCheckedChange = { checked ->
                                voiceHistoryEnabled = checked
                                TinyAsrDebugPrefs.setVoiceHistoryEnabled(context, checked)
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "AI cleanup after dictation",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Post-process using TypeAssist's configured AI provider",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = aiCleanupEnabled,
                            onCheckedChange = { checked ->
                                aiCleanupEnabled = checked
                                TinyAsrDebugPrefs.setAiCleanupEnabled(context, checked)
                            }
                        )
                    }

                    if (aiCleanupEnabled) {
                        OutlinedTextField(
                            value = aiCleanupPrompt,
                            onValueChange = { updated ->
                                aiCleanupPrompt = updated
                                TinyAsrDebugPrefs.setAiCleanupPrompt(context, updated)
                            },
                            label = { Text("AI cleanup prompt") },
                            minLines = 2,
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Model Pack: $activeModelName",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "${installedModels.size} installed • ${TinyCatalog.packs.size} in catalog",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(
                                enabled = modelBusyLabel == null && !isDictating && !isWavRunning,
                                onClick = { importLauncher.launch(arrayOf("*/*")) }
                            ) {
                                Text("Import")
                            }
                            TextButton(
                                enabled = modelBusyLabel == null,
                                onClick = { showCatalog = !showCatalog }
                            ) {
                                Text(if (showCatalog) "Hide" else "Packs")
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "TinyPAR line/paragraph formatting",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (tinyParInstalled) {
                                    "tinypar.tpar installed"
                                } else {
                                    "Optional (~0.8 MB download)"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (tinyParInstalled) {
                            Switch(
                                checked = tinyParEnabled,
                                enabled = !isDictating && !isWavRunning && modelBusyLabel == null,
                                onCheckedChange = { checked ->
                                    tinyParEnabled = checked
                                    TinyAsrDebugPrefs.setTinyParEnabled(context, checked)
                                }
                            )
                        } else {
                            TextButton(
                                enabled = modelBusyLabel == null && !isDictating && !isWavRunning,
                                onClick = {
                                    errorMessage = null
                                    modelBusyLabel = "Downloading tinypar.tpar…"
                                    downloadProgress = null
                                    scope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            VoiceModelStore.downloadTinyPar(context.applicationContext) { dl, total ->
                                                if (total > 0) downloadProgress = dl.toFloat() / total.toFloat()
                                            }
                                        }
                                        res.onSuccess {
                                            tinyParEnabled = true
                                            TinyAsrDebugPrefs.setTinyParEnabled(context, true)
                                            reloadModelState()
                                        }.onFailure { err ->
                                            errorMessage = err.message ?: err.toString()
                                        }
                                        downloadProgress = null
                                        modelBusyLabel = null
                                    }
                                }
                            ) {
                                Text("Get")
                            }
                        }
                    }

                    modelBusyLabel?.let { label ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            val prog = downloadProgress
                            if (prog != null) {
                                LinearProgressIndicator(
                                    progress = { prog.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }

                    if (showCatalog) {
                        HorizontalDivider()
                        installedModels.forEach { installed ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = installed.fileName + if (installed.isActive) " (Active)" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    val mb = installed.sizeBytes / (1024.0 * 1024.0)
                                    Text(
                                        text = String.format(Locale.US, "%.1f MB", mb),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row {
                                    if (!installed.isActive) {
                                        TextButton(
                                            enabled = modelBusyLabel == null && !isDictating && !isWavRunning,
                                            onClick = {
                                                errorMessage = null
                                                modelBusyLabel = "Switching…"
                                                scope.launch {
                                                    val res = withContext(Dispatchers.IO) {
                                                        VoiceModelStore.activateModel(
                                                            context.applicationContext,
                                                            installed.fileName
                                                        )
                                                    }
                                                    res.onSuccess { reloadModelState() }
                                                        .onFailure { errorMessage = it.message ?: it.toString() }
                                                    modelBusyLabel = null
                                                }
                                            }
                                        ) { Text("Use") }
                                        if (!installed.isBundled) {
                                            TextButton(
                                                enabled = modelBusyLabel == null,
                                                onClick = {
                                                    errorMessage = null
                                                    scope.launch {
                                                        val res = withContext(Dispatchers.IO) {
                                                            VoiceModelStore.deleteModel(
                                                                context.applicationContext,
                                                                installed.fileName
                                                            )
                                                        }
                                                        res.onSuccess { reloadModelState() }
                                                            .onFailure { errorMessage = it.message ?: it.toString() }
                                                    }
                                                }
                                            ) { Text("Del") }
                                        }
                                    }
                                }
                            }
                        }

                        HorizontalDivider()
                        OutlinedTextField(
                            value = catalogQuery,
                            onValueChange = { catalogQuery = it },
                            label = { Text("Search catalog (language or pack)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        val installedNames = installedModels.map { it.fileName }.toSet()
                        val catalogMatches = remember(catalogQuery, installedNames) {
                            TinyCatalog.search(catalogQuery)
                                .filter { it.fileName !in installedNames }
                                .take(8)
                        }
                        catalogMatches.forEach { pack ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${pack.displayName} (${pack.fileName})",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = "${pack.languages.joinToString(", ")} • ~${pack.approxSizeMb} MB",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(
                                    enabled = modelBusyLabel == null && !isDictating && !isWavRunning,
                                    onClick = {
                                        errorMessage = null
                                        modelBusyLabel = "Downloading ${pack.fileName}…"
                                        downloadProgress = 0f
                                        scope.launch {
                                            val res = withContext(Dispatchers.IO) {
                                                VoiceModelStore.downloadPack(
                                                    context.applicationContext,
                                                    pack
                                                ) { dl, total ->
                                                    if (total > 0) {
                                                        downloadProgress = dl.toFloat() / total.toFloat()
                                                    }
                                                }
                                            }
                                            res.onSuccess {
                                                withContext(Dispatchers.IO) {
                                                    VoiceModelStore.activateModel(
                                                        context.applicationContext,
                                                        pack.fileName
                                                    )
                                                }
                                                reloadModelState()
                                            }.onFailure { err ->
                                                errorMessage = err.message ?: err.toString()
                                            }
                                            downloadProgress = null
                                            modelBusyLabel = null
                                        }
                                    }
                                ) { Text("Get") }
                            }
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
