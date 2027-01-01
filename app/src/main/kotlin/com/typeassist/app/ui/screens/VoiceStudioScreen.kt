package com.typeassist.app.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.typeassist.app.R
import com.typeassist.app.data.AppConfig
import com.typeassist.app.data.SpeechServerProfile
import com.typeassist.app.data.VOICE_MODE_ON_DEVICE
import com.typeassist.app.data.VOICE_MODE_SERVER
import com.typeassist.app.data.VoiceConfig
import com.typeassist.app.ui.components.AdaptiveContentContainer
import com.typeassist.app.voice.DictationMode
import com.typeassist.app.voice.InstalledVoiceModel
import com.typeassist.app.voice.LanguagePlan
import com.typeassist.app.voice.LiveDictationStatus
import com.typeassist.app.voice.TinyAsrLiveController
import com.typeassist.app.voice.TinyCatalog
import com.typeassist.app.voice.TinyModelPack
import com.typeassist.app.voice.TransferPhase
import com.typeassist.app.voice.VoiceBenchmarkResult
import com.typeassist.app.voice.VoiceLanguageSwitcher
import com.typeassist.app.voice.VoiceModelStore
import com.typeassist.app.voice.VoiceSpeedBenchmark
import com.typeassist.app.voice.cloud.SpeechProviderPresets
import com.typeassist.app.voice.cloud.SpeechServerClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceStudioScreen(
    config: AppConfig,
    onSave: (AppConfig) -> Unit,
    onBack: () -> Unit,
    initialTab: Int = 0
) {
    val context = LocalContext.current
    val resources = LocalResources.current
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

    var voiceConfig by remember(config) { mutableStateOf(config.voiceConfig) }
    fun updateVoiceConfig(mutator: (VoiceConfig) -> VoiceConfig) {
        val updated = mutator(voiceConfig.copy(
            speechProfiles = voiceConfig.speechProfiles.map { it.copy() }.toMutableList()
        ))
        voiceConfig = updated
        onSave(config.copy(voiceConfig = updated))
    }

    var selectedTab by remember { mutableIntStateOf(initialTab.coerceIn(0, 2)) }
    var isAccessibilityOn by remember { mutableStateOf(checkAccessibility()) }
    var hasMicPermission by remember { mutableStateOf(checkMicPermission()) }

    var installedModels by remember { mutableStateOf<List<InstalledVoiceModel>>(emptyList()) }
    var vadInstalled by remember { mutableStateOf(VoiceModelStore.isVadInstalled(context)) }
    var tinyParInstalled by remember { mutableStateOf(VoiceModelStore.isTinyParInstalled(context)) }
    var transferJob by remember { mutableStateOf<Job?>(null) }
    var activeTransferId by remember { mutableStateOf<String?>(null) }
    var transferStatusText by remember { mutableStateOf<String?>(null) }
    var transferProgress by remember { mutableStateOf<Float?>(null) }
    var benchmarkBusyId by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var pendingImportPack by remember { mutableStateOf<TinyModelPack?>(null) }
    var showNoticesDialog by remember { mutableStateOf(false) }

    var showTestBox by remember { mutableStateOf(false) }
    var showQuickLangPicker by remember { mutableStateOf(false) }
    var testText by remember { mutableStateOf("") }
    var testStatus by remember { mutableStateOf(LiveDictationStatus.Idle) }
    val latestTestText by rememberUpdatedState(testText)
    var startTestAfterPermission by remember { mutableStateOf(false) }

    suspend fun refreshStoreState() {
        val (models, hasVad, hasPar) = withContext(Dispatchers.IO) {
            VoiceModelStore.cleanInterruptedImports(context.applicationContext)
            Triple(
                VoiceModelStore.listInstalledModels(context.applicationContext, voiceConfig.selectedModelId),
                VoiceModelStore.isVadInstalled(context.applicationContext),
                VoiceModelStore.isTinyParInstalled(context.applicationContext)
            )
        }
        installedModels = models
        vadInstalled = hasVad
        tinyParInstalled = hasPar
    }

    LaunchedEffect(voiceConfig.selectedModelId) {
        refreshStoreState()
    }

    val controller = remember(context.applicationContext) {
        TinyAsrLiveController(
            appContext = context.applicationContext,
            onStatusChanged = { testStatus = it },
            onTextChanged = { testText = it },
            onError = { errorMessage = it }
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        val shouldStart = startTestAfterPermission
        startTestAfterPermission = false
        if (granted) {
            errorMessage = null
            if (shouldStart) {
                val mode = if (voiceConfig.engineMode == VOICE_MODE_SERVER) {
                    DictationMode.ServerRecord
                } else {
                    DictationMode.Live
                }
                controller.start(latestTestText, mode, voiceConfig)
            }
        } else {
            errorMessage = resources.getString(R.string.voice_mic_permission_denied)
        }
    }

    val modelImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val expectedPack = pendingImportPack
        pendingImportPack = null
        if (uri == null || transferJob != null) return@rememberLauncherForActivityResult
        errorMessage = null
        activeTransferId = expectedPack?.id ?: "import"
        transferProgress = null
        transferStatusText = resources.getString(R.string.voice_import_in_progress)
        transferJob = scope.launch {
            val res = VoiceModelStore.importModelFromUri(context.applicationContext, uri, expectedPack) { phase ->
                transferStatusText = formatPhase(resources, phase)
                transferProgress = (phase as? TransferPhase.Downloading)?.percent?.div(100f)
            }
            res.onSuccess { imported ->
                val resolvedLang = LanguagePlan.resolveLanguageForPack(voiceConfig.language, imported.languages)
                updateVoiceConfig {
                    it.copy(
                        engineMode = VOICE_MODE_ON_DEVICE,
                        selectedModelId = imported.id,
                        language = resolvedLang
                    )
                }
                refreshStoreState()
            }.onFailure { err ->
                if (err !is CancellationException) {
                    errorMessage = err.message ?: err.toString()
                }
            }
            activeTransferId = null
            transferStatusText = null
            transferProgress = null
            transferJob = null
        }
    }

    val vadImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null || transferJob != null) return@rememberLauncherForActivityResult
        errorMessage = null
        activeTransferId = "vad"
        transferStatusText = resources.getString(R.string.voice_importing_vad)
        transferJob = scope.launch {
            VoiceModelStore.importVadFromUri(context.applicationContext, uri)
                .onSuccess { refreshStoreState() }
                .onFailure { if (it !is CancellationException) errorMessage = it.message ?: it.toString() }
            activeTransferId = null
            transferStatusText = null
            transferJob = null
        }
    }

    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isAccessibilityOn = checkAccessibility()
                hasMicPermission = checkMicPermission()
            } else if (event == Lifecycle.Event.ON_STOP) {
                controller.stop("lifecycle_stop")
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            controller.stop("dispose")
        }
    }

    fun startPackDownload(pack: TinyModelPack) {
        if (transferJob != null) return
        errorMessage = null
        activeTransferId = pack.id
        transferProgress = null
        transferStatusText = resources.getString(R.string.voice_transfer_preparing)
        transferJob = scope.launch {
            val res = VoiceModelStore.downloadPack(context.applicationContext, pack) { phase ->
                transferStatusText = formatPhase(resources, phase)
                transferProgress = (phase as? TransferPhase.Downloading)?.percent?.div(100f)
            }
            res.onSuccess { installed ->
                val resolvedLang = LanguagePlan.resolveLanguageForPack(voiceConfig.language, installed.languages)
                updateVoiceConfig {
                    it.copy(
                        engineMode = VOICE_MODE_ON_DEVICE,
                        selectedModelId = installed.id,
                        language = resolvedLang
                    )
                }
                refreshStoreState()
            }.onFailure { err ->
                if (err !is CancellationException) {
                    errorMessage = err.message ?: err.toString()
                }
                refreshStoreState()
            }
            activeTransferId = null
            transferStatusText = null
            transferProgress = null
            transferJob = null
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.voice_studio_title)) },
                navigationIcon = {
                    IconButton(onClick = {
                        controller.stop("back")
                        onBack()
                    }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.voice_nav_back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        }
    ) { padding ->
        AdaptiveContentContainer(modifier = Modifier.padding(padding)) {
            Column(modifier = Modifier.fillMaxSize()) {
                PrimaryTabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = MaterialTheme.colorScheme.background
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text(stringResource(R.string.voice_tab_options)) }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text(stringResource(R.string.voice_tab_server)) }
                    )
                    Tab(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        text = { Text(stringResource(R.string.voice_tab_models)) }
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                errorMessage?.let { msg ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SelectionContainer(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                            TextButton(onClick = { errorMessage = null }) {
                                Text(stringResource(R.string.voice_action_dismiss))
                            }
                        }
                    }
                }

                when (selectedTab) {
                    0 -> {
                        VoiceHeaderCard(
                            voiceConfig = voiceConfig,
                            installedModels = installedModels,
                            vadInstalled = vadInstalled,
                            isMasterEnabled = config.isAppEnabled,
                            isAccessibilityOn = isAccessibilityOn,
                            hasMicPermission = hasMicPermission,
                            showTestBox = showTestBox,
                            testText = testText,
                            testStatus = testStatus,
                            onToggleFloating = { enabled ->
                                updateVoiceConfig { it.copy(enabled = enabled) }
                            },
                            onSelectEngineMode = { mode ->
                                updateVoiceConfig { it.copy(engineMode = mode) }
                            },
                            onOpenQuickLangPicker = { showQuickLangPicker = true },
                            onSelectQuickLanguage = { code ->
                                val resolvedModel = if (voiceConfig.engineMode == VOICE_MODE_ON_DEVICE) {
                                    VoiceLanguageSwitcher.resolveModelIdForLanguage(
                                        code,
                                        voiceConfig.selectedModelId,
                                        installedModels
                                    ) ?: voiceConfig.selectedModelId
                                } else {
                                    voiceConfig.selectedModelId
                                }
                                updateVoiceConfig {
                                    it.copy(language = code, selectedModelId = resolvedModel)
                                }
                            },
                            onEnableMaster = {
                                if (checkAccessibility()) {
                                    isAccessibilityOn = true
                                    onSave(config.copy(isAppEnabled = true, voiceConfig = voiceConfig))
                                } else {
                                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                }
                            },
                            onOpenAccessibility = {
                                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            },
                            onRequestMic = {
                                startTestAfterPermission = false
                                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            },
                            onToggleTestBox = { showTestBox = !showTestBox },
                            onTestTextChanged = { testText = it },
                            onStartOrStopTest = {
                                when (testStatus) {
                                    LiveDictationStatus.Idle -> {
                                        errorMessage = null
                                        if (checkMicPermission()) {
                                            val mode = if (voiceConfig.engineMode == VOICE_MODE_SERVER) {
                                                DictationMode.ServerRecord
                                            } else {
                                                DictationMode.Live
                                            }
                                            if (!controller.start(testText, mode, voiceConfig)) {
                                                errorMessage = resources.getString(R.string.voice_session_already_running)
                                            }
                                        } else {
                                            startTestAfterPermission = true
                                            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        }
                                    }
                                    LiveDictationStatus.Loading, LiveDictationStatus.Listening -> controller.stop("ui_test")
                                    else -> Unit
                                }
                            }
                        )
                        VoiceOptionsTab(
                            voiceConfig = voiceConfig,
                            onUpdateVoiceConfig = { mutator -> updateVoiceConfig(mutator) }
                        )
                    }

                    1 -> VoiceServerTab(
                        voiceConfig = voiceConfig,
                        onUpdateVoiceConfig = { mutator -> updateVoiceConfig(mutator) }
                    )

                    2 -> VoiceModelsTab(
                        voiceConfig = voiceConfig,
                        installedModels = installedModels,
                        vadInstalled = vadInstalled,
                        tinyParInstalled = tinyParInstalled,
                        activeTransferId = activeTransferId,
                        transferStatusText = transferStatusText,
                        transferProgress = transferProgress,
                        benchmarkBusyId = benchmarkBusyId,
                        isTestBusy = testStatus != LiveDictationStatus.Idle,
                        onActivateModel = { model, lang ->
                            updateVoiceConfig {
                                it.copy(
                                    engineMode = VOICE_MODE_ON_DEVICE,
                                    selectedModelId = model.id,
                                    language = lang
                                )
                            }
                        },
                        onSelectLanguage = { lang ->
                            updateVoiceConfig { it.copy(language = lang) }
                        },
                        onDownloadPack = { pack -> startPackDownload(pack) },
                        onPauseOrCancelTransfer = {
                            transferJob?.cancel()
                            transferJob = null
                        },
                        onImportPack = { pack ->
                            pendingImportPack = pack
                            modelImportLauncher.launch(arrayOf("*/*"))
                        },
                        onDeletePack = { packId ->
                            scope.launch {
                                VoiceModelStore.deleteModel(context.applicationContext, packId)
                                    .onSuccess {
                                        if (voiceConfig.selectedModelId == packId) {
                                            val remaining = VoiceModelStore.listInstalledModels(context.applicationContext, "")
                                            val fallback = remaining.firstOrNull()
                                            updateVoiceConfig {
                                                it.copy(
                                                    selectedModelId = fallback?.id.orEmpty(),
                                                    language = fallback?.languages?.firstOrNull() ?: "en"
                                                )
                                            }
                                        }
                                        refreshStoreState()
                                    }
                                    .onFailure { errorMessage = it.message ?: it.toString() }
                            }
                        },
                        onDeletePartial = { packId ->
                            VoiceModelStore.deletePartialDownload(context.applicationContext, packId)
                            scope.launch { refreshStoreState() }
                        },
                        onRunBenchmark = { modelId, lang ->
                            if (benchmarkBusyId != null || transferJob != null) return@VoiceModelsTab
                            benchmarkBusyId = modelId
                            errorMessage = null
                            scope.launch {
                                VoiceSpeedBenchmark.run(
                                    context.applicationContext,
                                    modelId,
                                    lang,
                                    voiceConfig.threads
                                ).onFailure {
                                    errorMessage = it.message ?: it.toString()
                                }
                                benchmarkBusyId = null
                            }
                        },
                        onDownloadVad = {
                            if (transferJob != null) return@VoiceModelsTab
                            errorMessage = null
                            activeTransferId = "vad"
                            transferStatusText = resources.getString(R.string.voice_transfer_downloading_vad)
                            transferJob = scope.launch {
                                VoiceModelStore.downloadVad(context.applicationContext) { phase ->
                                    transferStatusText = formatPhase(resources, phase)
                                }.onSuccess {
                                    refreshStoreState()
                                }.onFailure {
                                    if (it !is CancellationException) errorMessage = it.message ?: it.toString()
                                }
                                activeTransferId = null
                                transferStatusText = null
                                transferJob = null
                            }
                        },
                        onImportVad = { vadImportLauncher.launch(arrayOf("*/*")) },
                        onDownloadTinyPar = {
                            if (transferJob != null) return@VoiceModelsTab
                            errorMessage = null
                            activeTransferId = "tinypar"
                            transferStatusText = resources.getString(R.string.voice_transfer_preparing)
                            transferJob = scope.launch {
                                VoiceModelStore.downloadTinyPar(context.applicationContext) { phase ->
                                    transferStatusText = formatPhase(resources, phase)
                                    transferProgress = (phase as? TransferPhase.Downloading)?.percent?.div(100f)
                                }.onSuccess {
                                    updateVoiceConfig { it.copy(tinyParEnabled = true) }
                                    refreshStoreState()
                                }.onFailure {
                                    if (it !is CancellationException) errorMessage = it.message ?: it.toString()
                                }
                                activeTransferId = null
                                transferStatusText = null
                                transferProgress = null
                                transferJob = null
                            }
                        },
                        onToggleTinyPar = { enabled ->
                            updateVoiceConfig { it.copy(tinyParEnabled = enabled) }
                        },
                        onShowNotices = { showNoticesDialog = true }
                    )
                }
            }
        }
        }
    }

    if (showQuickLangPicker) {
        QuickLanguagesPickerDialog(
            voiceConfig = voiceConfig,
            installedModels = installedModels,
            onUpdateQuickLanguages = { nextQuick ->
                val activeInQuick = nextQuick.firstOrNull {
                    it.equals(voiceConfig.language, ignoreCase = true)
                }
                val targetActive = activeInQuick ?: nextQuick.firstOrNull() ?: voiceConfig.language
                val resolvedModel = if (voiceConfig.engineMode == VOICE_MODE_ON_DEVICE) {
                    VoiceLanguageSwitcher.resolveModelIdForLanguage(
                        targetActive,
                        voiceConfig.selectedModelId,
                        installedModels
                    ) ?: voiceConfig.selectedModelId
                } else {
                    voiceConfig.selectedModelId
                }
                updateVoiceConfig {
                    it.copy(
                        language = targetActive,
                        selectedModelId = resolvedModel,
                        quickLanguages = nextQuick.toMutableList()
                    )
                }
            },
            onDismiss = { showQuickLangPicker = false }
        )
    }

    if (showNoticesDialog) {
        val fallbackNotices = stringResource(R.string.voice_notices_fallback)
        val noticeText = remember(fallbackNotices) {
            runCatching {
                context.assets.open("third_party_notices.txt").bufferedReader().use { it.readText() }
            }.getOrElse { fallbackNotices }
        }
        AlertDialog(
            onDismissRequest = { showNoticesDialog = false },
            title = { Text(stringResource(R.string.voice_notices_title)) },
            text = {
                SelectionContainer {
                    Text(text = noticeText, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = { showNoticesDialog = false }) {
                    Text(stringResource(R.string.voice_action_close))
                }
            }
        )
    }
}

@Composable
private fun VoiceHeaderCard(
    voiceConfig: VoiceConfig,
    installedModels: List<InstalledVoiceModel>,
    vadInstalled: Boolean,
    isMasterEnabled: Boolean,
    isAccessibilityOn: Boolean,
    hasMicPermission: Boolean,
    showTestBox: Boolean,
    testText: String,
    testStatus: LiveDictationStatus,
    onToggleFloating: (Boolean) -> Unit,
    onSelectEngineMode: (String) -> Unit,
    onOpenQuickLangPicker: () -> Unit,
    onSelectQuickLanguage: (String) -> Unit,
    onEnableMaster: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onRequestMic: () -> Unit,
    onToggleTestBox: () -> Unit,
    onTestTextChanged: (String) -> Unit,
    onStartOrStopTest: () -> Unit
) {
    val activeModel = installedModels.firstOrNull { it.id == voiceConfig.selectedModelId }
    val quickLanguages = VoiceLanguageSwitcher.effectiveQuickLanguages(voiceConfig)
    val activeServer = voiceConfig.activeSpeechProfile()
    val statusSummary = if (voiceConfig.engineMode == VOICE_MODE_SERVER) {
        if (activeServer.isConfigured()) {
            stringResource(R.string.voice_status_server_ready, activeServer.name)
        } else {
            stringResource(R.string.voice_status_server_unconfigured)
        }
    } else {
        if (activeModel != null && vadInstalled) {
            stringResource(R.string.voice_status_on_device_ready, activeModel.id, voiceConfig.language)
        } else {
            stringResource(R.string.voice_status_on_device_empty)
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.voice_floating_buttons_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = statusSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = voiceConfig.enabled,
                    onCheckedChange = onToggleFloating
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = voiceConfig.engineMode == VOICE_MODE_ON_DEVICE,
                    enabled = testStatus == LiveDictationStatus.Idle,
                    onClick = { onSelectEngineMode(VOICE_MODE_ON_DEVICE) },
                    label = { Text(stringResource(R.string.voice_mode_on_device), maxLines = 1) }
                )
                FilterChip(
                    selected = voiceConfig.engineMode == VOICE_MODE_SERVER,
                    enabled = testStatus == LiveDictationStatus.Idle,
                    onClick = { onSelectEngineMode(VOICE_MODE_SERVER) },
                    label = { Text(stringResource(R.string.voice_mode_cloud_server), maxLines = 1) }
                )
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.voice_quick_langs_title),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = onOpenQuickLangPicker) {
                    Text(stringResource(R.string.voice_action_choose_languages))
                }
            }
            Text(
                text = stringResource(
                    if (quickLanguages.size >= 2) {
                        R.string.voice_quick_langs_hint_active
                    } else {
                        R.string.voice_quick_langs_hint_hidden
                    }
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (quickLanguages.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    quickLanguages.forEach { code ->
                        val isCurrent = code.equals(voiceConfig.language, ignoreCase = true)
                        val shortCode = LanguagePlan.shortLabel(code)
                        FilterChip(
                            selected = isCurrent,
                            enabled = testStatus == LiveDictationStatus.Idle,
                            onClick = { onSelectQuickLanguage(code) },
                            label = {
                                Text(
                                    if (isCurrent) {
                                        stringResource(R.string.voice_quick_langs_current_chip, shortCode)
                                    } else {
                                        shortCode
                                    }
                                )
                            }
                        )
                    }
                }
            }

            if (!isMasterEnabled || !isAccessibilityOn || !hasMicPermission) {
                HorizontalDivider()
                if (!isMasterEnabled) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.voice_master_switch_off),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onEnableMaster) {
                            Text(stringResource(R.string.voice_action_enable))
                        }
                    }
                }
                if (!isAccessibilityOn) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.voice_accessibility_off),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onOpenAccessibility) {
                            Text(stringResource(R.string.voice_action_enable))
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
                            text = stringResource(R.string.voice_mic_permission_off),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onRequestMic) {
                            Text(stringResource(R.string.voice_action_grant))
                        }
                    }
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.voice_quick_test_title),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = onToggleTestBox) {
                    Text(
                        stringResource(
                            if (showTestBox) R.string.voice_action_hide else R.string.voice_action_try_here
                        )
                    )
                }
            }

            if (showTestBox) {
                val busy = testStatus != LiveDictationStatus.Idle
                OutlinedTextField(
                    value = testText,
                    onValueChange = onTestTextChanged,
                    readOnly = busy,
                    label = { Text(stringResource(R.string.voice_test_field_label)) },
                    placeholder = { Text(stringResource(R.string.voice_test_field_placeholder)) },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
                val statusLabel = stringResource(
                    when (testStatus) {
                        LiveDictationStatus.Idle -> R.string.voice_status_idle
                        LiveDictationStatus.Loading -> R.string.voice_status_loading
                        LiveDictationStatus.Listening -> R.string.voice_status_listening
                        LiveDictationStatus.Finishing -> R.string.voice_status_finishing
                        LiveDictationStatus.Processing -> R.string.voice_status_processing
                        LiveDictationStatus.Uploading -> R.string.voice_status_uploading
                    }
                )
                Button(
                    onClick = onStartOrStopTest,
                    enabled = testStatus == LiveDictationStatus.Idle ||
                        testStatus == LiveDictationStatus.Loading ||
                        testStatus == LiveDictationStatus.Listening,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    when (testStatus) {
                        LiveDictationStatus.Idle -> Text(
                            stringResource(
                                if (voiceConfig.engineMode == VOICE_MODE_SERVER) {
                                    R.string.voice_test_start_server
                                } else {
                                    R.string.voice_test_start_live
                                }
                            )
                        )
                        LiveDictationStatus.Loading, LiveDictationStatus.Listening -> {
                            Text(stringResource(R.string.voice_action_stop))
                        }
                        else -> {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(statusLabel)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceModelsTab(
    voiceConfig: VoiceConfig,
    installedModels: List<InstalledVoiceModel>,
    vadInstalled: Boolean,
    tinyParInstalled: Boolean,
    activeTransferId: String?,
    transferStatusText: String?,
    transferProgress: Float?,
    benchmarkBusyId: String?,
    isTestBusy: Boolean,
    onActivateModel: (InstalledVoiceModel, String) -> Unit,
    onSelectLanguage: (String) -> Unit,
    onDownloadPack: (TinyModelPack) -> Unit,
    onPauseOrCancelTransfer: () -> Unit,
    onImportPack: (TinyModelPack?) -> Unit,
    onDeletePack: (String) -> Unit,
    onDeletePartial: (String) -> Unit,
    onRunBenchmark: (String, String) -> Unit,
    onDownloadVad: () -> Unit,
    onImportVad: () -> Unit,
    onDownloadTinyPar: () -> Unit,
    onToggleTinyPar: (Boolean) -> Unit,
    onShowNotices: () -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var showDownloadedOnly by remember { mutableStateOf(false) }
    var browseLanguage by remember(voiceConfig.language) {
        mutableStateOf(voiceConfig.language.ifBlank { "en" })
    }
    var showLangPicker by remember { mutableStateOf(false) }
    var deleteConfirmPack by remember { mutableStateOf<InstalledVoiceModel?>(null) }

    val activeInstalled = installedModels.firstOrNull { it.id == voiceConfig.selectedModelId }
    val installedIds = remember(installedModels) { installedModels.map { it.id }.toSet() }
    val installedCoveredLangs = remember(installedModels) {
        installedModels.flatMap { it.languages }.toSet()
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = if (activeInstalled != null) {
                    stringResource(R.string.voice_active_model, activeInstalled.catalogPack?.title ?: activeInstalled.id)
                } else {
                    stringResource(R.string.voice_no_model_installed)
                },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            if (activeInstalled == null) {
                Text(
                    text = stringResource(R.string.voice_empty_models_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(
                    text = stringResource(R.string.voice_language_single_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    activeInstalled.languages.forEach { lang ->
                        FilterChip(
                            selected = voiceConfig.language == lang,
                            enabled = !isTestBusy && activeTransferId == null,
                            onClick = { onSelectLanguage(lang) },
                            label = {
                                Text(
                                    stringResource(
                                        R.string.voice_language_chip_format,
                                        LanguagePlan.displayName(context, lang),
                                        lang
                                    )
                                )
                            }
                        )
                    }
                }
                val bench = remember(activeInstalled.id, benchmarkBusyId) {
                    VoiceSpeedBenchmark.saved(context, activeInstalled.id)
                }
                if (bench != null) {
                    Text(
                        text = VoiceSpeedBenchmark.formatSummary(context, bench),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }

    val savedCount = TinyCatalog.packs.count {
        it.id in installedIds || VoiceModelStore.partialBytes(context, it) > 0L
    } + installedModels.count { it.catalogPack == null }

    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        SegmentedButton(
            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
            selected = !showDownloadedOnly,
            onClick = { showDownloadedOnly = false },
            label = { Text(stringResource(R.string.voice_tab_by_language), maxLines = 1) }
        )
        SegmentedButton(
            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
            selected = showDownloadedOnly,
            onClick = { showDownloadedOnly = true },
            label = { Text(stringResource(R.string.voice_tab_downloaded, savedCount), maxLines = 1) }
        )
    }

    if (!showDownloadedOnly) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilledTonalButton(
                onClick = { showLangPicker = true },
                modifier = Modifier.weight(1f),
                shape = MaterialTheme.shapes.small
            ) {
                Icon(
                    imageVector = Icons.Default.Language,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(
                        R.string.voice_language_button,
                        LanguagePlan.displayName(context, browseLanguage),
                        browseLanguage
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            OutlinedButton(
                enabled = activeTransferId == null,
                onClick = { onImportPack(null) },
                shape = MaterialTheme.shapes.small
            ) {
                Icon(
                    imageVector = Icons.Default.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.voice_action_import_file),
                    maxLines = 1
                )
            }
        }
    }

    val packsToShow: List<TinyModelPack> = remember(showDownloadedOnly, browseLanguage, installedIds, activeTransferId) {
        if (showDownloadedOnly) {
            TinyCatalog.packs.filter {
                it.id in installedIds ||
                    VoiceModelStore.partialBytes(context, it) > 0L ||
                    it.id == activeTransferId
            }
        } else {
            LanguagePlan.packsForLanguage(browseLanguage)
        }
    }

    val customInstalled = remember(installedModels, showDownloadedOnly) {
        if (showDownloadedOnly) installedModels.filter { it.catalogPack == null } else emptyList()
    }

    if (packsToShow.isEmpty() && customInstalled.isEmpty()) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(
                        if (showDownloadedOnly) R.string.voice_no_models_downloaded else R.string.voice_no_packs_matching
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
                if (showDownloadedOnly) {
                    Button(onClick = { showDownloadedOnly = false }) {
                        Text(stringResource(R.string.voice_action_browse_language))
                    }
                }
            }
        }
    }

    packsToShow.forEachIndexed { idx, pack ->
        val installed = installedModels.firstOrNull { it.id == pack.id }
        val partialBytes = if (installed == null) VoiceModelStore.partialBytes(context, pack) else 0L
        val isRecommended = !showDownloadedOnly && idx == 0
        val isTransferring = activeTransferId == pack.id
        val isChosen = installed != null && voiceConfig.selectedModelId == pack.id && voiceConfig.engineMode == VOICE_MODE_ON_DEVICE
        val savedBench: VoiceBenchmarkResult? = remember(pack.id, benchmarkBusyId) {
            if (installed != null) VoiceSpeedBenchmark.saved(context, pack.id) else null
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            colors = CardDefaults.cardColors(
                containerColor = if (isChosen) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                }
            )
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (isRecommended) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = MaterialTheme.shapes.extraSmall
                            ) {
                                Text(
                                    text = stringResource(R.string.voice_badge_recommended),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.voice_pack_title_size, pack.title, pack.approxSizeMb),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = pack.languages.joinToString(", ") { lang ->
                                resources.getString(
                                    R.string.voice_language_chip_format,
                                    LanguagePlan.displayName(context, lang),
                                    lang
                                )
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (savedBench != null) {
                    Text(
                        text = VoiceSpeedBenchmark.formatSummary(context, savedBench),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                if (isTransferring) {
                    Text(
                        text = transferStatusText ?: stringResource(R.string.voice_transfer_preparing),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (transferProgress != null) {
                        LinearProgressIndicator(
                            progress = { transferProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    OutlinedButton(
                        onClick = onPauseOrCancelTransfer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.voice_action_pause))
                    }
                } else if (installed != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = activeTransferId == null && !isChosen,
                            onClick = {
                                val targetLang = if (!showDownloadedOnly && browseLanguage in installed.languages) {
                                    browseLanguage
                                } else {
                                    LanguagePlan.resolveLanguageForPack(voiceConfig.language, installed.languages)
                                }
                                onActivateModel(installed, targetLang)
                            }
                        ) {
                            Text(
                                stringResource(
                                    if (isChosen) R.string.voice_action_active else R.string.voice_action_use
                                )
                            )
                        }
                        OutlinedButton(
                            enabled = activeTransferId == null && benchmarkBusyId == null && vadInstalled,
                            onClick = {
                                val targetLang = LanguagePlan.resolveLanguageForPack(browseLanguage, installed.languages)
                                onRunBenchmark(installed.id, targetLang)
                            }
                        ) {
                            Text(
                                stringResource(
                                    if (benchmarkBusyId == installed.id) R.string.voice_action_testing else R.string.voice_action_test_speed
                                )
                            )
                        }
                        TextButton(
                            enabled = activeTransferId == null,
                            onClick = { deleteConfirmPack = installed }
                        ) {
                            Text(stringResource(R.string.voice_action_remove))
                        }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val btnLabel = if (partialBytes > 0L) {
                            val pct = ((partialBytes * 100L) / pack.compressedBytes).toInt()
                            stringResource(R.string.voice_action_resume_percent, pct)
                        } else {
                            stringResource(R.string.voice_action_download)
                        }
                        Button(
                            enabled = activeTransferId == null,
                            onClick = { onDownloadPack(pack) }
                        ) {
                            Text(btnLabel)
                        }
                        OutlinedButton(
                            enabled = activeTransferId == null,
                            onClick = { onImportPack(pack) }
                        ) {
                            Text(stringResource(R.string.voice_action_import))
                        }
                        if (partialBytes > 0L) {
                            TextButton(
                                enabled = activeTransferId == null,
                                onClick = { onDeletePartial(pack.id) }
                            ) {
                                Text(stringResource(R.string.voice_action_discard))
                            }
                        }
                    }
                }
            }
        }
    }

    customInstalled.forEach { custom ->
        val isChosen = voiceConfig.selectedModelId == custom.id && voiceConfig.engineMode == VOICE_MODE_ON_DEVICE
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.voice_imported_pack_title, custom.fileName, custom.sizeBytes / 1e6),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = activeTransferId == null && !isChosen,
                        onClick = { onActivateModel(custom, custom.languages.firstOrNull() ?: "en") }
                    ) {
                        Text(
                            stringResource(
                                if (isChosen) R.string.voice_action_active else R.string.voice_action_use
                            )
                        )
                    }
                    TextButton(
                        enabled = activeTransferId == null,
                        onClick = { deleteConfirmPack = custom }
                    ) { Text(stringResource(R.string.voice_action_remove)) }
                }
            }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.voice_support_components_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.voice_silero_vad_title),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        stringResource(if (vadInstalled) R.string.voice_silero_vad_ready else R.string.voice_silero_vad_needed),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (!vadInstalled) {
                    Row {
                        TextButton(enabled = activeTransferId == null, onClick = onDownloadVad) {
                            Text(stringResource(R.string.voice_action_get))
                        }
                        TextButton(enabled = activeTransferId == null, onClick = onImportVad) {
                            Text(stringResource(R.string.voice_action_import))
                        }
                    }
                }
            }
            if (activeTransferId == "vad" || activeTransferId == "tinypar") {
                Text(
                    transferStatusText ?: stringResource(R.string.voice_transfer_preparing),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            HorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.voice_tinypar_title),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        stringResource(if (tinyParInstalled) R.string.voice_tinypar_installed else R.string.voice_tinypar_optional),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (tinyParInstalled) {
                    Switch(checked = voiceConfig.tinyParEnabled, onCheckedChange = onToggleTinyPar)
                } else {
                    TextButton(enabled = activeTransferId == null, onClick = onDownloadTinyPar) {
                        Text(stringResource(R.string.voice_action_get))
                    }
                }
            }
            OutlinedButton(onClick = onShowNotices, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.voice_action_third_party_notices))
            }
        }
    }

    if (showLangPicker) {
        var langQuery by remember { mutableStateOf("") }
        val filtered = remember(langQuery) {
            val q = langQuery.trim().lowercase()
            if (q.isEmpty()) LanguagePlan.allCodes
            else LanguagePlan.allCodes.filter {
                it.lowercase().contains(q) || LanguagePlan.displayName(context, it).lowercase().contains(q)
            }
        }
        AlertDialog(
            onDismissRequest = { showLangPicker = false },
            title = { Text(stringResource(R.string.voice_lang_picker_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = langQuery,
                        onValueChange = { langQuery = it },
                        label = { Text(stringResource(R.string.voice_lang_picker_search)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    LazyColumn(modifier = Modifier.height(280.dp)) {
                        items(filtered) { code ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(
                                    onClick = {
                                        browseLanguage = code
                                        showLangPicker = false
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            stringResource(
                                                R.string.voice_language_chip_format,
                                                LanguagePlan.displayName(context, code),
                                                code
                                            )
                                        )
                                        if (code in installedCoveredLangs) {
                                            Text(
                                                stringResource(R.string.voice_badge_installed),
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLangPicker = false }) {
                    Text(stringResource(R.string.voice_action_close))
                }
            }
        )
    }

    deleteConfirmPack?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteConfirmPack = null },
            title = {
                Text(stringResource(R.string.voice_delete_pack_title, target.catalogPack?.title ?: target.fileName))
            },
            text = { Text(stringResource(R.string.voice_delete_pack_message)) },
            confirmButton = {
                Button(onClick = {
                    val id = target.id
                    deleteConfirmPack = null
                    onDeletePack(id)
                }) { Text(stringResource(R.string.voice_action_remove)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmPack = null }) {
                    Text(stringResource(R.string.voice_action_cancel))
                }
            }
        )
    }
}

@Composable
private fun VoiceServerTab(
    voiceConfig: VoiceConfig,
    onUpdateVoiceConfig: ((VoiceConfig) -> VoiceConfig) -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val profiles = voiceConfig.speechProfiles
    val activeProfile = voiceConfig.activeSpeechProfile()

    var draftName by remember(activeProfile.id) { mutableStateOf(activeProfile.name) }
    var draftEndpoint by remember(activeProfile.id) { mutableStateOf(activeProfile.endpoint) }
    var draftApiKey by remember(activeProfile.id) { mutableStateOf(activeProfile.apiKey) }
    var draftModel by remember(activeProfile.id) { mutableStateOf(activeProfile.model) }
    var draftNoKey by remember(activeProfile.id) { mutableStateOf(activeProfile.noApiKeyNeeded) }
    var draftLanguages by remember(activeProfile.id) { mutableStateOf(activeProfile.languages) }
    var draftPrompt by remember(activeProfile.id) { mutableStateOf(activeProfile.prompt) }
    var draftBackupId by remember(activeProfile.id) { mutableStateOf(activeProfile.backupProfileId) }
    var showApiKey by remember { mutableStateOf(false) }

    var testing by remember { mutableStateOf(false) }
    var testMessage by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var showNewProfileDialog by remember { mutableStateOf(false) }
    var newProfileName by remember { mutableStateOf("") }

    fun buildDraftProfile(): SpeechServerProfile {
        return SpeechServerProfile(
            id = activeProfile.id,
            name = draftName.trim().ifBlank { resources.getString(R.string.voice_default_server_name) },
            endpoint = draftEndpoint.trim(),
            apiKey = draftApiKey.trim(),
            model = draftModel.trim(),
            noApiKeyNeeded = draftNoKey,
            languages = draftLanguages.trim(),
            prompt = draftPrompt.trim(),
            backupProfileId = draftBackupId
        )
    }

    fun saveDraft(activateServerMode: Boolean = false) {
        val saved = buildDraftProfile()
        onUpdateVoiceConfig { vc ->
            val updatedList = vc.speechProfiles.map { if (it.id == saved.id) saved else it }.toMutableList()
            vc.copy(
                engineMode = if (activateServerMode) VOICE_MODE_SERVER else vc.engineMode,
                speechProfiles = updatedList
            )
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.voice_server_profiles_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { showNewProfileDialog = true }) {
                        Text(stringResource(R.string.voice_action_new_profile))
                    }
                    if (profiles.size > 1) {
                        TextButton(onClick = {
                            onUpdateVoiceConfig { vc ->
                                val filtered = vc.speechProfiles.filterNot { it.id == activeProfile.id }.toMutableList()
                                val cleaned = filtered.map {
                                    if (it.backupProfileId == activeProfile.id) it.copy(backupProfileId = null) else it
                                }.toMutableList()
                                vc.copy(
                                    activeSpeechProfileId = cleaned.first().id,
                                    speechProfiles = cleaned
                                )
                            }
                        }) { Text(stringResource(R.string.voice_action_delete)) }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                profiles.forEach { profile ->
                    FilterChip(
                        selected = profile.id == activeProfile.id,
                        onClick = {
                            testMessage = null
                            onUpdateVoiceConfig { it.copy(activeSpeechProfileId = profile.id) }
                        },
                        label = { Text(profile.name) }
                    )
                }
            }

            Text(
                stringResource(R.string.voice_provider_presets_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val matchedPresetIndex = SpeechProviderPresets.indexOf(draftEndpoint)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SpeechProviderPresets.speechToText.forEachIndexed { index, preset ->
                    FilterChip(
                        selected = matchedPresetIndex == index,
                        onClick = {
                            draftEndpoint = preset.endpoint
                            draftModel = preset.model
                            if (draftName == "Default Server" || SpeechProviderPresets.speechToText.any { it.name == draftName }) {
                                draftName = preset.name
                            }
                            testMessage = null
                        },
                        label = { Text(preset.name) }
                    )
                }
                FilterChip(
                    selected = matchedPresetIndex == -1,
                    onClick = {
                        if (matchedPresetIndex != -1) {
                            draftEndpoint = ""
                            draftModel = ""
                        }
                        testMessage = null
                    },
                    label = { Text(stringResource(R.string.voice_preset_custom)) }
                )
            }

            if (SpeechProviderPresets.isOpenRouter(draftEndpoint)) {
                Text(
                    stringResource(R.string.voice_openrouter_suggestions_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SpeechProviderPresets.openRouterSpeechModels.forEach { suggestion ->
                        FilterChip(
                            selected = draftModel == suggestion.id,
                            onClick = { draftModel = suggestion.id },
                            label = { Text(suggestion.name) }
                        )
                    }
                }
            }

            OutlinedTextField(
                value = draftName,
                onValueChange = { draftName = it },
                label = { Text(stringResource(R.string.voice_profile_name_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = draftEndpoint,
                onValueChange = { draftEndpoint = it; testMessage = null },
                label = { Text(stringResource(R.string.voice_endpoint_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.voice_no_api_key_title),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        stringResource(R.string.voice_no_api_key_desc),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = draftNoKey, onCheckedChange = { draftNoKey = it; testMessage = null })
            }

            if (!draftNoKey) {
                val toggleDesc = stringResource(R.string.voice_toggle_api_key_visibility)
                OutlinedTextField(
                    value = draftApiKey,
                    onValueChange = { draftApiKey = it; testMessage = null },
                    label = { Text(stringResource(R.string.voice_api_key_label)) },
                    singleLine = true,
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showApiKey = !showApiKey }) {
                            Icon(
                                imageVector = if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = toggleDesc
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            OutlinedTextField(
                value = draftModel,
                onValueChange = { draftModel = it; testMessage = null },
                label = { Text(stringResource(R.string.voice_model_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = draftLanguages,
                onValueChange = { draftLanguages = it },
                label = { Text(stringResource(R.string.voice_server_languages_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = draftPrompt,
                onValueChange = { draftPrompt = it },
                label = { Text(stringResource(R.string.voice_prompt_hint_label)) },
                minLines = 2,
                maxLines = 3,
                modifier = Modifier.fillMaxWidth()
            )

            val backupCandidates = profiles.filter { it.id != activeProfile.id && it.isConfigured() }
            if (backupCandidates.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.voice_backup_server_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = draftBackupId == null,
                        onClick = { draftBackupId = null },
                        label = { Text(stringResource(R.string.voice_backup_server_off)) }
                    )
                    backupCandidates.forEach { candidate ->
                        FilterChip(
                            selected = draftBackupId == candidate.id,
                            onClick = { draftBackupId = candidate.id },
                            label = {
                                Text(
                                    stringResource(
                                        R.string.voice_backup_server_option,
                                        candidate.name,
                                        SpeechProviderPresets.redactOrigin(candidate.endpoint)
                                    )
                                )
                            }
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    enabled = !testing,
                    onClick = {
                        saveDraft(activateServerMode = false)
                        testing = true
                        testMessage = null
                        val profileToTest = buildDraftProfile()
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                SpeechServerClient.testConnection(
                                    context.applicationContext,
                                    profileToTest,
                                    context.cacheDir
                                )
                            }
                            testMessage = res.fold(
                                onSuccess = { true to it },
                                onFailure = { false to (it.message ?: it.toString()) }
                            )
                            testing = false
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    if (testing) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(stringResource(R.string.voice_action_test))
                }
                Button(
                    onClick = {
                        saveDraft(activateServerMode = true)
                        testMessage = true to resources.getString(R.string.voice_server_saved_toast)
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.voice_action_save_use_server))
                }
            }

            testMessage?.let { (ok, msg) ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (ok) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.errorContainer
                        }
                    )
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (ok) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onErrorContainer
                        },
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }
    }

    if (showNewProfileDialog) {
        AlertDialog(
            onDismissRequest = { showNewProfileDialog = false },
            title = { Text(stringResource(R.string.voice_new_profile_dialog_title)) },
            text = {
                OutlinedTextField(
                    value = newProfileName,
                    onValueChange = { newProfileName = it },
                    label = { Text(stringResource(R.string.voice_new_profile_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    val created = SpeechServerProfile(
                        id = UUID.randomUUID().toString().take(8),
                        name = newProfileName.trim().ifBlank { resources.getString(R.string.voice_custom_server_name) },
                        endpoint = SpeechProviderPresets.speechToText.first().endpoint,
                        model = SpeechProviderPresets.speechToText.first().model
                    )
                    onUpdateVoiceConfig { vc ->
                        vc.copy(
                            activeSpeechProfileId = created.id,
                            speechProfiles = (vc.speechProfiles + created).toMutableList()
                        )
                    }
                    newProfileName = ""
                    showNewProfileDialog = false
                }) { Text(stringResource(R.string.voice_action_create)) }
            },
            dismissButton = {
                TextButton(onClick = { showNewProfileDialog = false }) {
                    Text(stringResource(R.string.voice_action_cancel))
                }
            }
        )
    }
}

@Composable
private fun VoiceOptionsTab(
    voiceConfig: VoiceConfig,
    onUpdateVoiceConfig: ((VoiceConfig) -> VoiceConfig) -> Unit
) {
    var promptDraft by remember(voiceConfig.aiCleanupPrompt) { mutableStateOf(voiceConfig.aiCleanupPrompt) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                stringResource(R.string.voice_options_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )

            Text(
                stringResource(R.string.voice_threads_label),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val autoLabel = stringResource(R.string.voice_thread_auto)
                listOf(0 to autoLabel, 1 to "1", 2 to "2", 4 to "4").forEach { (count, label) ->
                    FilterChip(
                        selected = voiceConfig.threads == count,
                        onClick = { onUpdateVoiceConfig { it.copy(threads = count) } },
                        label = { Text(label) }
                    )
                }
            }

            Text(
                stringResource(R.string.voice_max_duration_label),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val d2m = stringResource(R.string.voice_duration_2m)
                val d5m = stringResource(R.string.voice_duration_5m)
                val d10m = stringResource(R.string.voice_duration_10m)
                val dUnl = stringResource(R.string.voice_duration_unlimited)
                listOf(120 to d2m, 300 to d5m, 600 to d10m, 0 to dUnl).forEach { (sec, label) ->
                    FilterChip(
                        selected = voiceConfig.maxRecordingSeconds == sec,
                        onClick = { onUpdateVoiceConfig { it.copy(maxRecordingSeconds = sec) } },
                        label = { Text(label) }
                    )
                }
            }

            Text(
                stringResource(R.string.voice_swipe_hide_label),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val activeMinutes = if (voiceConfig.swipeDismissMinutes > 0) voiceConfig.swipeDismissMinutes else 10
                listOf(
                    1 to stringResource(R.string.voice_duration_1m),
                    5 to stringResource(R.string.voice_duration_5m),
                    10 to stringResource(R.string.voice_duration_10m),
                    15 to stringResource(R.string.voice_duration_15m),
                    30 to stringResource(R.string.voice_duration_30m),
                    60 to stringResource(R.string.voice_duration_1h)
                ).forEach { (mins, label) ->
                    FilterChip(
                        selected = activeMinutes == mins,
                        onClick = { onUpdateVoiceConfig { it.copy(swipeDismissMinutes = mins) } },
                        label = { Text(label) }
                    )
                }
            }

            HorizontalDivider()

            VoiceOptionSwitchRow(
                title = stringResource(R.string.voice_show_on_focus_title),
                description = stringResource(R.string.voice_show_on_focus_desc),
                checked = voiceConfig.isShowOnFieldFocusEnabled(),
                onCheckedChange = { checked -> onUpdateVoiceConfig { it.copy(showOnFieldFocus = checked) } }
            )

            VoiceOptionSwitchRow(
                title = stringResource(R.string.voice_show_on_keyboard_title),
                description = stringResource(R.string.voice_show_on_keyboard_desc),
                checked = voiceConfig.isShowOnKeyboardVisibleEnabled(),
                onCheckedChange = { checked -> onUpdateVoiceConfig { it.copy(showOnKeyboardVisible = checked) } }
            )

            VoiceOptionSwitchRow(
                title = stringResource(R.string.voice_show_live_button_title),
                description = stringResource(R.string.voice_show_live_button_desc),
                checked = voiceConfig.isLiveButtonEnabled(),
                onCheckedChange = { checked -> onUpdateVoiceConfig { it.copy(showLiveButton = checked) } }
            )

            HorizontalDivider()

            VoiceOptionSwitchRow(
                title = stringResource(R.string.voice_history_undo_title),
                description = stringResource(R.string.voice_history_undo_desc),
                checked = voiceConfig.saveToHistoryAndUndo,
                onCheckedChange = { checked -> onUpdateVoiceConfig { it.copy(saveToHistoryAndUndo = checked) } }
            )

            VoiceOptionSwitchRow(
                title = stringResource(R.string.voice_ai_cleanup_title),
                description = stringResource(R.string.voice_ai_cleanup_desc),
                checked = voiceConfig.aiCleanupEnabled,
                onCheckedChange = { checked -> onUpdateVoiceConfig { it.copy(aiCleanupEnabled = checked) } }
            )

            if (voiceConfig.aiCleanupEnabled) {
                OutlinedTextField(
                    value = promptDraft,
                    onValueChange = { updated ->
                        promptDraft = updated
                        onUpdateVoiceConfig { it.copy(aiCleanupPrompt = updated) }
                    },
                    label = { Text(stringResource(R.string.voice_ai_cleanup_prompt_label)) },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun VoiceOptionSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                description,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

private fun formatPhase(resources: android.content.res.Resources, phase: TransferPhase): String = when (phase) {
    TransferPhase.Preparing -> resources.getString(R.string.voice_transfer_preparing)
    TransferPhase.DownloadingVad -> resources.getString(R.string.voice_transfer_downloading_vad)
    is TransferPhase.Downloading -> resources.getString(
        R.string.voice_transfer_downloading_pct,
        phase.percent,
        phase.downloadedBytes / 1e6,
        phase.totalBytes / 1e6
    )
    TransferPhase.Verifying -> resources.getString(R.string.voice_transfer_verifying)
    TransferPhase.Unpacking -> resources.getString(R.string.voice_transfer_unpacking)
}

@Composable
private fun QuickLanguagesPickerDialog(
    voiceConfig: VoiceConfig,
    installedModels: List<InstalledVoiceModel>,
    onUpdateQuickLanguages: (List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var search by remember { mutableStateOf("") }
    val selected = remember(voiceConfig.quickLanguages) {
        VoiceLanguageSwitcher.effectiveQuickLanguages(voiceConfig)
    }
    val installedCoveredLangs = remember(installedModels) {
        installedModels.flatMap { it.languages }.toSet()
    }
    val orderedCodes = remember(search, selected, installedCoveredLangs) {
        val q = search.trim().lowercase()
        val matching = if (q.isEmpty()) {
            LanguagePlan.allCodes
        } else {
            LanguagePlan.allCodes.filter {
                it.lowercase().contains(q) ||
                    LanguagePlan.shortLabel(it).lowercase().contains(q) ||
                    LanguagePlan.displayName(context, it).lowercase().contains(q)
            }
        }
        matching.sortedWith(
            compareByDescending<String> { c -> selected.any { it.equals(c, ignoreCase = true) } }
                .thenByDescending { c ->
                    VoiceLanguageSwitcher.supportsLanguage(installedCoveredLangs.toList(), c)
                }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.voice_quick_langs_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text(stringResource(R.string.voice_lang_picker_search)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(modifier = Modifier.height(300.dp)) {
                    items(orderedCodes) { code ->
                        val isChecked = selected.any { it.equals(code, ignoreCase = true) }
                        val isInstalled = VoiceLanguageSwitcher.supportsLanguage(
                            installedCoveredLangs.toList(),
                            code
                        )
                        val toggle = {
                            val next = if (isChecked) {
                                selected.filterNot { it.equals(code, ignoreCase = true) }
                            } else {
                                selected + code
                            }
                            onUpdateQuickLanguages(next)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { toggle() }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = isChecked,
                                onCheckedChange = { toggle() }
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = LanguagePlan.displayName(context, code),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = LanguagePlan.shortLabel(code),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (isInstalled) {
                                Text(
                                    text = stringResource(R.string.voice_badge_installed),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text(stringResource(R.string.voice_quick_langs_done))
            }
        },
        dismissButton = {
            if (selected.isNotEmpty()) {
                TextButton(onClick = { onUpdateQuickLanguages(emptyList()) }) {
                    Text(stringResource(R.string.voice_quick_langs_clear))
                }
            }
        }
    )
}
