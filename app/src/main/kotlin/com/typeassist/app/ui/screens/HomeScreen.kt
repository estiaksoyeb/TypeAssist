package com.typeassist.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.typeassist.app.MainActivity
import com.typeassist.app.R
import com.typeassist.app.data.AppConfig
import com.typeassist.app.data.VOICE_MODE_SERVER
import com.typeassist.app.data.model.GitHubRelease
import com.typeassist.app.ui.components.AdaptiveContentContainer
import com.typeassist.app.ui.components.SectionHeader
import com.typeassist.app.ui.components.rememberReducedMotion
import com.typeassist.app.voice.VoiceModelStore

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    config: AppConfig,
    context: Context,
    updateInfo: GitHubRelease?,
    onToggle: (Boolean) -> Unit,
    onNavigate: (String) -> Unit
) {
    val activity = context as MainActivity
    var hasPermission by remember { mutableStateOf(activity.isAccessibilityEnabled()) }
    var showApiKeyDialog by remember { mutableStateOf(false) }
    var showTroubleshootDialog by remember { mutableStateOf(false) }
    var showAboutSheet by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val reducedMotion = rememberReducedMotion()

    val prefs = context.getSharedPreferences("GeminiConfig", Context.MODE_PRIVATE)
    val lastSeenVersion = prefs.getInt("did_you_know_version", 0)
    val currentContentVersion = 2
    val hasSeenDidYouKnow = lastSeenVersion >= currentContentVersion

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasPermission = activity.isAccessibilityEnabled()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (showTroubleshootDialog) {
        AlertDialog(
            onDismissRequest = { showTroubleshootDialog = false },
            title = { Text(stringResource(R.string.home_troubleshoot_title)) },
            text = { Text(stringResource(R.string.home_troubleshoot_message)) },
            confirmButton = {
                Button(onClick = {
                    showTroubleshootDialog = false
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }) { Text(stringResource(R.string.action_open_settings)) }
            },
            dismissButton = {
                TextButton(onClick = { showTroubleshootDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showApiKeyDialog) {
        AlertDialog(
            onDismissRequest = { showApiKeyDialog = false },
            title = { Text(stringResource(R.string.home_api_key_required_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.home_api_key_required_message,
                        config.provider.replaceFirstChar { it.uppercase() }
                    )
                )
            },
            confirmButton = {
                Button(onClick = {
                    showApiKeyDialog = false
                    onNavigate("settings:1")
                }) { Text(stringResource(R.string.home_setup_api)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showApiKeyDialog = false
                    onToggle(true)
                }) { Text(stringResource(R.string.home_use_offline)) }
            }
        )
    }

    if (showAboutSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAboutSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                DonationSection()
                DeveloperCreditSection()
            }
        }
    }

    val handleMasterToggle: (Boolean) -> Unit = { newState ->
        if (newState) {
            if (!activity.isAccessibilityEnabled()) {
                Toast.makeText(
                    context,
                    context.getString(R.string.home_enable_accessibility_first),
                    Toast.LENGTH_SHORT
                ).show()
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } else {
                val isLocalReady = config.provider == "local" && config.localLlmConfig.modelPath.isNotBlank()
                val isCustomReady = config.provider == "custom"
                val needsApiKey = !isLocalReady && !isCustomReady && config.apiKey.isBlank()
                if (needsApiKey) {
                    showApiKeyDialog = true
                } else {
                    onToggle(true)
                }
            }
        } else {
            onToggle(false)
        }
    }

    val isProviderConfigured = remember(config) {
        when (config.provider) {
            "gemini" -> config.apiKey.isNotBlank()
            "cloudflare" -> config.cloudflareConfig.apiToken.isNotBlank() && config.cloudflareConfig.accountId.isNotBlank()
            "custom" -> config.customApiConfig.baseUrl.isNotBlank() && config.customApiConfig.model.isNotBlank()
            "local" -> config.localLlmConfig.modelPath.isNotBlank()
            else -> false
        }
    }

    val providerDisplayLabel = remember(config, isProviderConfigured) {
        if (!isProviderConfigured) {
            context.getString(R.string.home_provider_setup_needed)
        } else {
            val name = when (config.provider) {
                "gemini" -> context.getString(R.string.settings_provider_gemini)
                "cloudflare" -> context.getString(R.string.settings_provider_cloudflare)
                "custom" -> context.getString(R.string.settings_provider_custom)
                "local" -> context.getString(R.string.settings_tab_local_llm)
                else -> config.provider.replaceFirstChar { it.uppercase() }
            }
            context.getString(R.string.home_provider_active, name)
        }
    }

    val commandCount = config.triggers.size + config.inlineCommands.size
    val snippetCount = config.snippets.size

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                },
                actions = {
                    IconButton(onClick = { onNavigate("guide") }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                            contentDescription = stringResource(R.string.home_menu_guide),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { onNavigate("settings") }) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = stringResource(R.string.home_menu_settings),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        AdaptiveContentContainer(
            modifier = Modifier
                .padding(innerPadding)
                .navigationBarsPadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. Primary Status & Control Hero Card
                MasterStatusHeroCard(
                    isEnabled = config.isAppEnabled,
                    hasPermission = hasPermission,
                    providerLabel = providerDisplayLabel,
                    isProviderConfigured = isProviderConfigured,
                    onCheckedChange = handleMasterToggle,
                    onProviderClick = {
                        onNavigate(if (config.provider == "local") "settings:2" else "settings:1")
                    },
                    onPermissionClick = {
                        if (hasPermission) showTroubleshootDialog = true
                        else context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
                )

                // Contextual Accessibility Alert (only shown when permission is missing)
                AnimatedVisibility(visible = !hasPermission) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.home_accessibility_needed_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Text(
                                    text = stringResource(R.string.home_accessibility_needed_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
                                )
                            }
                            FilledTonalButton(
                                onClick = {
                                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                }
                            ) {
                                Text(stringResource(R.string.home_action_enable_service))
                            }
                        }
                    }
                }

                // 2. Featured Voice Dictation Entry
                val voiceSubtitle = remember(config.voiceConfig) {
                    val vc = config.voiceConfig
                    if (vc.engineMode == VOICE_MODE_SERVER) {
                        val srv = vc.activeSpeechProfile()
                        if (srv.isConfigured()) context.getString(R.string.voice_card_server_active, srv.name)
                        else context.getString(R.string.voice_card_server_setup)
                    } else {
                        if (vc.selectedModelId.isNotBlank() &&
                            VoiceModelStore.resolveActiveModelFiles(context, vc.selectedModelId) != null
                        ) {
                            context.getString(R.string.voice_card_on_device_active, vc.selectedModelId, vc.language)
                        } else {
                            context.getString(R.string.voice_card_setup_hint)
                        }
                    }
                }

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .clickable(role = Role.Button) { onNavigate("voice") },
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(MaterialTheme.shapes.small)
                                .background(MaterialTheme.colorScheme.tertiaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.GraphicEq,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.voice_card_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = voiceSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // 3. Clean 2x3 Workspace Grid (no duplicated Settings tile)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MenuCard(
                            modifier = Modifier.weight(1f),
                            title = stringResource(R.string.home_menu_commands),
                            subtitle = stringResource(R.string.home_count_saved, commandCount),
                            icon = Icons.Default.Edit,
                            onClick = { onNavigate("commands") }
                        )
                        MenuCard(
                            modifier = Modifier.weight(1f),
                            title = stringResource(R.string.home_menu_snippets),
                            subtitle = stringResource(R.string.home_count_saved, snippetCount),
                            icon = Icons.Default.Favorite,
                            onClick = { onNavigate("snippets") }
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MenuCard(
                            modifier = Modifier.weight(1f),
                            title = stringResource(R.string.home_menu_history),
                            subtitle = stringResource(R.string.home_history_desc),
                            icon = Icons.AutoMirrored.Filled.List,
                            onClick = { onNavigate("history") }
                        )
                        MenuCard(
                            modifier = Modifier.weight(1f),
                            title = stringResource(R.string.home_menu_test_lab),
                            subtitle = stringResource(R.string.home_test_lab_desc),
                            icon = Icons.Default.Science,
                            onClick = { onNavigate("test") }
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MenuCard(
                            modifier = Modifier.weight(1f),
                            title = stringResource(R.string.home_menu_backup),
                            subtitle = stringResource(R.string.home_backup_desc),
                            icon = Icons.Default.Code,
                            onClick = { onNavigate("json") }
                        )
                        MenuCard(
                            modifier = Modifier.weight(1f),
                            title = stringResource(R.string.home_menu_guide),
                            subtitle = stringResource(R.string.home_guide_desc),
                            icon = Icons.AutoMirrored.Filled.MenuBook,
                            onClick = { onNavigate("guide") }
                        )
                    }
                }

                // 4. Unseen Discovery Highlight (only promoted as a card when new tips exist)
                if (!hasSeenDidYouKnow) {
                    DidYouKnowButton(
                        onClick = { onNavigate("did_you_know") },
                        hasSeen = false,
                        reducedMotion = reducedMotion
                    )
                }

                // 5. Compact Utility Footer
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (hasSeenDidYouKnow) {
                        AssistChip(
                            onClick = { onNavigate("did_you_know") },
                            label = { Text(stringResource(R.string.home_did_you_know_title)) },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.Lightbulb,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    }
                    AssistChip(
                        onClick = { showTroubleshootDialog = true },
                        label = { Text(stringResource(R.string.home_footer_troubleshoot)) },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Build,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    )
                    AssistChip(
                        onClick = { showAboutSheet = true },
                        label = { Text(stringResource(R.string.home_footer_about_support)) },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Info,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun MasterStatusHeroCard(
    isEnabled: Boolean,
    hasPermission: Boolean,
    providerLabel: String,
    isProviderConfigured: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onProviderClick: () -> Unit,
    onPermissionClick: () -> Unit
) {
    val active = isEnabled && hasPermission
    val containerColor by animateColorAsState(
        targetValue = if (active) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        label = "MasterHeroContainer"
    )
    val contentColor = if (active) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val secondaryColor = if (active) {
        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = containerColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = if (active) 0.55f else 0.7f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (active) Icons.Default.CheckCircle else Icons.Default.PauseCircle,
                        contentDescription = null,
                        tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.home_master_switch),
                        style = MaterialTheme.typography.titleMedium,
                        color = contentColor
                    )
                    Text(
                        text = when {
                            isEnabled && hasPermission -> stringResource(R.string.home_service_active)
                            isEnabled && !hasPermission -> stringResource(R.string.home_accessibility_needed_title)
                            else -> stringResource(R.string.home_service_paused)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = secondaryColor
                    )
                }
                Switch(
                    checked = isEnabled,
                    onCheckedChange = onCheckedChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                        uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                    )
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StatusPill(
                    icon = Icons.Default.SmartToy,
                    label = providerLabel,
                    isWarning = !isProviderConfigured,
                    onClick = onProviderClick
                )
                if (hasPermission) {
                    StatusPill(
                        icon = Icons.Default.CheckCircle,
                        label = stringResource(R.string.home_accessibility_ok),
                        isWarning = false,
                        onClick = onPermissionClick
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusPill(
    icon: ImageVector,
    label: String,
    isWarning: Boolean,
    onClick: () -> Unit
) {
    val bgColor = if (isWarning) {
        MaterialTheme.colorScheme.tertiaryContainer
    } else {
        MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)
    }
    val fgColor = if (isWarning) {
        MaterialTheme.colorScheme.onTertiaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Surface(
        color = bgColor,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .clickable(role = Role.Button, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fgColor,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = fgColor,
                maxLines = 1
            )
        }
    }
}

@Composable
fun MenuCard(
    modifier: Modifier,
    title: String,
    subtitle: String? = null,
    icon: ImageVector,
    onClick: () -> Unit
) {
    val shape = MaterialTheme.shapes.medium
    Card(
        modifier = modifier
            .defaultMinSize(minHeight = 84.dp)
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick),
        shape = shape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.Start
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun DeveloperCreditSection() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            SectionHeader(
                icon = Icons.Default.Info,
                title = stringResource(R.string.home_developer_title),
                subtitle = stringResource(R.string.home_developer_subtitle)
            )
            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.home_developer_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))
            SocialLink(
                icon = R.drawable.ic_fab_twitter,
                text = stringResource(R.string.home_social_twitter),
                url = "https://twitter.com/estiaksoyeb"
            )
            SocialLink(
                icon = R.drawable.ic_fab_github,
                text = stringResource(R.string.home_social_github),
                url = "https://github.com/estiaksoyeb/TypeAssist"
            )
            SocialLink(
                icon = R.drawable.ic_fab_telegram,
                text = stringResource(R.string.home_social_telegram),
                url = "https://t.me/TypeAssist"
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.home_developer_footer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun SocialLink(icon: Int, text: String, url: String) {
    val uriHandler = LocalUriHandler.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(role = Role.Button) { uriHandler.openUri(url) }
            .padding(horizontal = 8.dp, vertical = 8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(id = icon),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column {
            Text(
                text = text,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.home_social_open_link),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun DonationSection() {
    val context = LocalContext.current

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            SectionHeader(
                icon = Icons.Default.Favorite,
                title = stringResource(R.string.home_support_title),
                subtitle = stringResource(R.string.home_support_subtitle),
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer
            )
            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.home_support_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))
            DonationItem(
                label = stringResource(R.string.home_donation_binance),
                value = "724197813",
                context = context
            )
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.padding(vertical = 8.dp)
            )
            DonationItem(
                label = stringResource(R.string.home_donation_usdt),
                value = "TPP5S7HdV4Hrrtp5Cjz7TNtttUAfZXJz5a",
                context = context
            )
        }
    }
}

@Composable
fun DonationItem(
    label: String,
    value: String,
    context: Context
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        IconButton(onClick = {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, value))
            Toast.makeText(
                context,
                context.getString(R.string.home_toast_copied_item, label),
                Toast.LENGTH_SHORT
            ).show()
        }) {
            Icon(
                Icons.Default.ContentCopy,
                contentDescription = stringResource(R.string.action_copy),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun DidYouKnowButton(
    onClick: () -> Unit,
    hasSeen: Boolean,
    reducedMotion: Boolean = false
) {
    val iconAlpha = if (!hasSeen && !reducedMotion) {
        val infiniteTransition = rememberInfiniteTransition(label = "shine")
        val anim by infiniteTransition.animateFloat(
            initialValue = 0.72f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(900, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "alpha"
        )
        anim
    } else {
        1f
    }

    val containerColor = if (!hasSeen) {
        MaterialTheme.colorScheme.tertiaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = if (!hasSeen) {
        MaterialTheme.colorScheme.onTertiaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 68.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Button, onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = containerColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Lightbulb,
                    contentDescription = null,
                    tint = contentColor.copy(alpha = iconAlpha),
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.home_did_you_know_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = contentColor
                )
                if (!hasSeen) {
                    Text(
                        text = stringResource(R.string.home_did_you_know_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor.copy(alpha = 0.85f)
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                tint = contentColor.copy(alpha = 0.7f)
            )
        }
    }
}
