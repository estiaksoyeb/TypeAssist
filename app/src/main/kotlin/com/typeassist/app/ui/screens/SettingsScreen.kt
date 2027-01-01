package com.typeassist.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import com.typeassist.app.BuildConfig
import com.typeassist.app.R
import com.typeassist.app.api.CloudflareApiClient
import com.typeassist.app.api.CustomApiClient
import com.typeassist.app.data.AppConfig
import com.typeassist.app.data.CloudflareConfig
import com.typeassist.app.data.CustomApiConfig
import com.typeassist.app.data.isReasoningModel
import com.typeassist.app.ui.components.AdaptiveContentContainer
import com.typeassist.app.ui.components.SettingsGroupCard
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    config: AppConfig,
    client: OkHttpClient,
    onSave: (AppConfig) -> Unit,
    onBack: () -> Unit,
    onNavigate: (String) -> Unit,
    initialTab: Int = 0
) {
    var selectedTab by remember { mutableIntStateOf(initialTab.coerceIn(0, 2)) }
    val context = LocalContext.current
    val resources = LocalResources.current

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        }
    ) { innerPadding ->
        AdaptiveContentContainer(modifier = Modifier.padding(innerPadding)) {
            Column(modifier = Modifier.fillMaxSize()) {
                PrimaryTabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = MaterialTheme.colorScheme.background
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text(stringResource(R.string.settings_tab_general)) }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text(stringResource(R.string.settings_tab_ai_provider)) }
                    )
                    Tab(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        text = { Text(stringResource(R.string.settings_tab_local_llm)) }
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    when (selectedTab) {
                        0 -> GeneralSettingsTab(config, onSave, onNavigate)
                        1 -> AiProviderSettingsTab(config, client, onSave)
                        2 -> {
                            LocalLlmSetup(config, onSave)
                            Button(
                                onClick = {
                                    val updatedConfig = config.copy(provider = "local")
                                    onSave(updatedConfig)
                                    Toast.makeText(
                                        context,
                                        resources.getString(R.string.settings_toast_local_activated),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                            ) {
                                Text(stringResource(R.string.settings_set_local_active))
                            }
                            LocalLlmHelp(MaterialTheme.colorScheme.primary)
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 4.dp)
    )
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SettingsNavigationRow(
    title: String,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    trailing: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(MaterialTheme.shapes.small)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (trailing != null) {
            trailing()
        } else {
            Icon(
                Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun GeneralSettingsTab(config: AppConfig, onSave: (AppConfig) -> Unit, onNavigate: (String) -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var enableUndoOverlay by remember { mutableStateOf(config.enableUndoOverlay) }
    var enableLoadingOverlay by remember { mutableStateOf(config.enableLoadingOverlay) }
    var enablePreviewDialog by remember { mutableStateOf(config.enablePreviewDialog) }

    var allowTriggerAnywhere by remember { mutableStateOf(config.allowTriggerAnywhere) }
    var ignorePrecedingWhitespace by remember { mutableStateOf(config.ignorePrecedingWhitespace) }
    var globalTriggerPattern by remember { mutableStateOf(config.globalTriggerPattern) }
    var dateFormatPattern by remember { mutableStateOf(config.dateFormatPattern) }
    var snippetTriggerPrefix by remember { mutableStateOf(config.snippetTriggerPrefix) }
    var isHistoryEnabled by remember { mutableStateOf(config.isHistoryEnabled) }
    var apiTimeoutSeconds by remember { mutableFloatStateOf(config.apiTimeoutSeconds.toFloat()) }

    // Group 1: Overlays & Preview
    SettingsSectionTitle(stringResource(R.string.settings_overlay_section))
    SettingsGroupCard {
        SettingsSwitchRow(
            title = stringResource(R.string.settings_show_undo_title),
            description = stringResource(R.string.settings_show_undo_desc),
            checked = enableUndoOverlay,
            onCheckedChange = {
                enableUndoOverlay = it
                onSave(config.copy(enableUndoOverlay = it))
            }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SettingsSwitchRow(
            title = stringResource(R.string.settings_show_loading_title),
            description = stringResource(R.string.settings_show_loading_desc),
            checked = enableLoadingOverlay,
            onCheckedChange = {
                enableLoadingOverlay = it
                onSave(config.copy(enableLoadingOverlay = it))
            }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SettingsSwitchRow(
            title = stringResource(R.string.settings_enable_preview_title),
            description = stringResource(R.string.settings_enable_preview_desc),
            checked = enablePreviewDialog,
            onCheckedChange = {
                enablePreviewDialog = it
                onSave(config.copy(enablePreviewDialog = it))
            }
        )
    }

    // Group 2: Voice & Troubleshooting
    SettingsSectionTitle(stringResource(R.string.settings_voice_section_title))
    SettingsGroupCard {
        SettingsNavigationRow(
            title = stringResource(R.string.settings_voice_item_title),
            description = stringResource(R.string.settings_voice_item_desc),
            onClick = { onNavigate("voice") }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SettingsNavigationRow(
            title = stringResource(R.string.settings_check_permissions_title),
            description = stringResource(R.string.settings_check_permissions_desc),
            onClick = { onNavigate("permissions") }
        )
    }

    // Group 3: Triggers & Formatting
    SettingsSectionTitle(stringResource(R.string.settings_triggers_history_section))
    SettingsGroupCard {
        SettingsSwitchRow(
            title = stringResource(R.string.settings_trigger_anywhere_title),
            description = stringResource(R.string.settings_trigger_anywhere_desc),
            checked = allowTriggerAnywhere,
            onCheckedChange = {
                allowTriggerAnywhere = it
                onSave(config.copy(allowTriggerAnywhere = it))
            }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SettingsSwitchRow(
            title = stringResource(R.string.settings_ignore_space_title),
            description = stringResource(R.string.settings_ignore_space_desc),
            checked = ignorePrecedingWhitespace,
            onCheckedChange = {
                ignorePrecedingWhitespace = it
                onSave(config.copy(ignorePrecedingWhitespace = it))
            }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.settings_date_format_title), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(R.string.settings_date_format_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = dateFormatPattern,
                onValueChange = { v ->
                    dateFormatPattern = v
                    onSave(config.copy(dateFormatPattern = v))
                },
                label = { Text(stringResource(R.string.settings_date_format_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.settings_snippet_prefix_title), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(R.string.settings_snippet_prefix_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = snippetTriggerPrefix,
                onValueChange = { newValue ->
                    val capped = newValue.take(4)
                    snippetTriggerPrefix = capped
                    onSave(config.copy(snippetTriggerPrefix = capped))
                },
                label = { Text(stringResource(R.string.settings_snippet_prefix_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.settings_global_pattern_title), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(R.string.settings_global_pattern_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = globalTriggerPattern,
                onValueChange = {
                    globalTriggerPattern = it
                    onSave(config.copy(globalTriggerPattern = it))
                },
                label = { Text(stringResource(R.string.settings_global_pattern_label)) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    // Group 4: History & Timeout
    SettingsGroupCard {
        SettingsSwitchRow(
            title = stringResource(R.string.settings_enable_history_title),
            description = stringResource(R.string.settings_enable_history_desc),
            checked = isHistoryEnabled,
            onCheckedChange = {
                isHistoryEnabled = it
                onSave(config.copy(isHistoryEnabled = it))
            }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column {
            Text(stringResource(R.string.settings_api_timeout_title), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(R.string.settings_api_timeout_desc, apiTimeoutSeconds.toInt()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            Slider(
                value = apiTimeoutSeconds,
                onValueChange = { apiTimeoutSeconds = it },
                onValueChangeFinished = {
                    onSave(config.copy(apiTimeoutSeconds = apiTimeoutSeconds.toLong()))
                },
                valueRange = 10f..120f,
                steps = 22
            )
        }
    }

    if (BuildConfig.SHOW_UPDATES) {
        SettingsSectionTitle(stringResource(R.string.settings_updates_section))
        val updateRepository = remember { com.typeassist.app.data.repository.UpdateRepository(context) }
        val scope = rememberCoroutineScope()
        var isCheckingForUpdate by remember { mutableStateOf(false) }

        SettingsGroupCard {
            SettingsNavigationRow(
                title = stringResource(R.string.settings_check_updates_title),
                description = if (isCheckingForUpdate) {
                    stringResource(R.string.settings_checking_updates)
                } else {
                    stringResource(R.string.settings_current_version, BuildConfig.VERSION_NAME)
                },
                enabled = !isCheckingForUpdate,
                onClick = {
                    isCheckingForUpdate = true
                    scope.launch {
                        val result = updateRepository.checkForUpdate("estiaksoyeb", "TypeAssist")
                        isCheckingForUpdate = false
                        result.onSuccess { release ->
                            if (release != null) {
                                Toast.makeText(
                                    context,
                                    resources.getString(R.string.settings_toast_update_available, release.tagName),
                                    Toast.LENGTH_LONG
                                ).show()
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(release.htmlUrl))
                                context.startActivity(intent)
                            } else {
                                Toast.makeText(
                                    context,
                                    resources.getString(R.string.settings_toast_latest_version),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }.onFailure {
                            Toast.makeText(
                                context,
                                resources.getString(R.string.settings_toast_update_check_failed, it.message.orEmpty()),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                },
                trailing = {
                    if (isCheckingForUpdate) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiProviderSettingsTab(config: AppConfig, client: OkHttpClient, onSave: (AppConfig) -> Unit) {
    var selectedProvider by remember { mutableStateOf(config.provider) }

    var geminiKey by remember { mutableStateOf(config.apiKey) }
    var geminiModel by remember { mutableStateOf(config.model) }

    var cfAccountId by remember { mutableStateOf(config.cloudflareConfig.accountId) }
    var cfApiToken by remember { mutableStateOf(config.cloudflareConfig.apiToken) }
    var cfModel by remember { mutableStateOf(config.cloudflareConfig.model) }

    var customBaseUrl by remember { mutableStateOf(config.customApiConfig.baseUrl) }
    var customApiKey by remember { mutableStateOf(config.customApiConfig.apiKey) }
    var customModel by remember { mutableStateOf(config.customApiConfig.model) }

    var isKeyVisible by remember { mutableStateOf(false) }
    var modelExpanded by remember { mutableStateOf(false) }
    var isVerifying by remember { mutableStateOf(false) }
    var verificationResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    val providers = listOf("gemini", "cloudflare", "custom")
    val providerLabels = listOf(
        stringResource(R.string.settings_provider_gemini),
        stringResource(R.string.settings_provider_cloudflare),
        stringResource(R.string.settings_provider_custom)
    )
    val geminiModels = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3.5-flash",
        "gemini-3.6-flash",
        "gemini-2.5-flash",
        "gemma-4-31b-it",
        "gemma-4-26b-a4b-it"
    )
    val context = LocalContext.current
    val resources = LocalResources.current

    fun verifyGemini(k: String) {
        isVerifying = true
        verificationResult = null
        val req = Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models?key=$k").build()
        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                (context as ComponentActivity).runOnUiThread {
                    isVerifying = false
                    val msg = resources.getString(R.string.settings_toast_network_error)
                    verificationResult = false to msg
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    val ok = it.isSuccessful
                    (context as ComponentActivity).runOnUiThread {
                        isVerifying = false
                        val msg = if (ok) {
                            resources.getString(R.string.settings_toast_gemini_verified)
                        } else {
                            resources.getString(R.string.settings_toast_gemini_invalid)
                        }
                        verificationResult = ok to msg
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        })
    }

    fun verifyCloudflare(acc: String, tok: String, mod: String) {
        isVerifying = true
        verificationResult = null
        val cloudflareClient = CloudflareApiClient(client)
        cloudflareClient.callCloudflare(acc, tok, mod, "You are a helpful assistant.", "hi", config.apiTimeoutSeconds) { result ->
            (context as ComponentActivity).runOnUiThread {
                isVerifying = false
                result.onSuccess {
                    val msg = resources.getString(R.string.settings_toast_cloudflare_verified)
                    verificationResult = true to msg
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }.onFailure {
                    val msg = resources.getString(R.string.settings_toast_cloudflare_failed, it.message.orEmpty())
                    verificationResult = false to msg
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun verifyCustomApi(baseUrl: String, apiKey: String, model: String) {
        isVerifying = true
        verificationResult = null
        val customClient = CustomApiClient(client)
        customClient.callCustomApi(baseUrl, apiKey, model, "You are a helpful assistant.", "hi", config.apiTimeoutSeconds) { result ->
            (context as ComponentActivity).runOnUiThread {
                isVerifying = false
                result.onSuccess {
                    val msg = resources.getString(R.string.settings_toast_custom_verified)
                    verificationResult = true to msg
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }.onFailure {
                    val msg = resources.getString(R.string.settings_toast_custom_failed, it.message.orEmpty())
                    verificationResult = false to msg
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val primaryColor = MaterialTheme.colorScheme.primary

    SettingsSectionTitle(stringResource(R.string.settings_ai_provider_label))

    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        providers.forEachIndexed { index, provider ->
            SegmentedButton(
                shape = SegmentedButtonDefaults.itemShape(index = index, count = providers.size),
                selected = selectedProvider == provider,
                onClick = {
                    selectedProvider = provider
                    verificationResult = null
                },
                label = {
                    Text(
                        text = providerLabels[index],
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            )
        }
    }

    if (selectedProvider == "gemini") {
        if (config.savedGeminiConfigs.isNotEmpty()) {
            SettingsGroupCard {
                Text(
                    stringResource(R.string.settings_saved_gemini_configs),
                    style = MaterialTheme.typography.titleSmall,
                    color = primaryColor
                )
                config.savedGeminiConfigs.forEachIndexed { idx, savedConfig ->
                    if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable(role = Role.Button) {
                                geminiKey = savedConfig.apiKey
                                geminiModel = savedConfig.model
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = savedConfig.model.ifBlank { stringResource(R.string.settings_unknown_model) },
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResource(R.string.settings_saved_key_prefix, savedConfig.apiKey.take(4)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = {
                            val newSavedList = config.savedGeminiConfigs.toMutableList()
                            newSavedList.remove(savedConfig)
                            onSave(config.copy(savedGeminiConfigs = newSavedList))
                        }) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = stringResource(R.string.action_delete),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }

        SettingsGroupCard {
            OutlinedTextField(
                value = geminiKey,
                onValueChange = { geminiKey = it },
                label = { Text(stringResource(R.string.settings_gemini_key_label)) },
                modifier = Modifier.fillMaxWidth(),
                visualTransformation = if (isKeyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { isKeyVisible = !isKeyVisible }) {
                        Icon(if (isKeyVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff, null)
                    }
                }
            )
            ExposedDropdownMenuBox(
                expanded = modelExpanded,
                onExpandedChange = { modelExpanded = !modelExpanded },
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = geminiModel,
                    onValueChange = { geminiModel = it },
                    readOnly = false,
                    label = { Text(stringResource(R.string.settings_gemini_model_label)) },
                    placeholder = { Text(stringResource(R.string.settings_gemini_model_hint)) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = modelExpanded) },
                    colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                    modifier = Modifier
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable)
                        .fillMaxWidth()
                )
                ExposedDropdownMenu(
                    expanded = modelExpanded,
                    onDismissRequest = { modelExpanded = false }
                ) {
                    geminiModels.forEach { item ->
                        DropdownMenuItem(
                            text = { Text(text = item) },
                            onClick = {
                                geminiModel = item
                                modelExpanded = false
                            }
                        )
                    }
                }
            }
        }
    } else if (selectedProvider == "cloudflare") {
        if (config.savedCloudflareConfigs.isNotEmpty()) {
            SettingsGroupCard {
                Text(
                    stringResource(R.string.settings_saved_cloudflare_configs),
                    style = MaterialTheme.typography.titleSmall,
                    color = primaryColor
                )
                config.savedCloudflareConfigs.forEachIndexed { idx, savedConfig ->
                    if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable(role = Role.Button) {
                                cfAccountId = savedConfig.accountId
                                cfApiToken = savedConfig.apiToken
                                cfModel = savedConfig.model
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = savedConfig.model.ifBlank { stringResource(R.string.settings_unknown_model) },
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResource(R.string.settings_saved_account_prefix, savedConfig.accountId.take(4)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = {
                            val newSavedList = config.savedCloudflareConfigs.toMutableList()
                            newSavedList.remove(savedConfig)
                            onSave(config.copy(savedCloudflareConfigs = newSavedList))
                        }) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = stringResource(R.string.action_delete),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }

        SettingsGroupCard {
            OutlinedTextField(
                value = cfAccountId,
                onValueChange = { cfAccountId = it },
                label = { Text(stringResource(R.string.settings_cf_account_label)) },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = cfApiToken,
                onValueChange = { cfApiToken = it },
                label = { Text(stringResource(R.string.settings_cf_token_label)) },
                modifier = Modifier.fillMaxWidth(),
                visualTransformation = if (isKeyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { isKeyVisible = !isKeyVisible }) {
                        Icon(if (isKeyVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff, null)
                    }
                }
            )
            OutlinedTextField(
                value = cfModel,
                onValueChange = { cfModel = it },
                label = { Text(stringResource(R.string.settings_cf_model_label)) },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("@cf/meta/llama-3-8b-instruct") }
            )
        }
    } else if (selectedProvider == "custom") {
        if (config.savedCustomConfigs.isNotEmpty()) {
            SettingsGroupCard {
                Text(
                    stringResource(R.string.settings_saved_custom_configs),
                    style = MaterialTheme.typography.titleSmall,
                    color = primaryColor
                )
                config.savedCustomConfigs.forEachIndexed { idx, savedConfig ->
                    if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable(role = Role.Button) {
                                customBaseUrl = savedConfig.baseUrl
                                customApiKey = savedConfig.apiKey
                                customModel = savedConfig.model
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = savedConfig.model.ifBlank { stringResource(R.string.settings_unknown_model) },
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = savedConfig.baseUrl,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = {
                            val newSavedList = config.savedCustomConfigs.toMutableList()
                            newSavedList.remove(savedConfig)
                            onSave(config.copy(savedCustomConfigs = newSavedList))
                        }) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = stringResource(R.string.action_delete),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }

        SettingsGroupCard {
            OutlinedTextField(
                value = customBaseUrl,
                onValueChange = { customBaseUrl = it },
                label = { Text(stringResource(R.string.settings_custom_base_url_label)) },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("https://api.openai.com/v1") }
            )
            OutlinedTextField(
                value = customApiKey,
                onValueChange = { customApiKey = it },
                label = { Text(stringResource(R.string.settings_custom_api_key_label)) },
                modifier = Modifier.fillMaxWidth(),
                visualTransformation = if (isKeyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { isKeyVisible = !isKeyVisible }) {
                        Icon(if (isKeyVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff, null)
                    }
                }
            )
            OutlinedTextField(
                value = customModel,
                onValueChange = { customModel = it },
                label = { Text(stringResource(R.string.settings_custom_model_label)) },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("gpt-3.5-turbo") }
            )
        }
    } else if (selectedProvider == "local") {
        if (config.savedLocalModels.isNotEmpty()) {
            SettingsGroupCard {
                Text(
                    stringResource(R.string.settings_saved_local_models),
                    style = MaterialTheme.typography.titleSmall,
                    color = primaryColor
                )
                config.savedLocalModels.forEachIndexed { idx, savedPath ->
                    if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable(role = Role.Button) {
                                onSave(config.copy(localLlmConfig = config.localLlmConfig.copy(modelPath = savedPath)))
                                Toast.makeText(
                                    context,
                                    resources.getString(R.string.settings_toast_model_selected, getFileName(context, resources, savedPath)),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val isCurrent = config.localLlmConfig.modelPath == savedPath
                        Text(
                            text = getFileName(context, resources, savedPath),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                            color = if (isCurrent) primaryColor else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = {
                            val newSavedList = config.savedLocalModels.toMutableList()
                            newSavedList.remove(savedPath)
                            onSave(config.copy(savedLocalModels = newSavedList))
                        }) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = stringResource(R.string.action_delete),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }

        Text(
            stringResource(R.string.settings_local_tab_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    Button(
        enabled = !isVerifying,
        onClick = {
            val newCustomConfig = CustomApiConfig(
                baseUrl = customBaseUrl.trim(),
                apiKey = customApiKey.trim(),
                model = customModel.trim()
            )
            val newGeminiConfig = com.typeassist.app.data.SavedGeminiConfig(
                apiKey = geminiKey.trim(),
                model = geminiModel.trim()
            )
            val newCloudflareConfig = CloudflareConfig(
                accountId = cfAccountId.trim(),
                apiToken = cfApiToken.trim(),
                model = cfModel.trim()
            )

            val updatedSavedCustom = config.savedCustomConfigs.toMutableList()
            if (selectedProvider == "custom" && customBaseUrl.isNotBlank() && customModel.isNotBlank()) {
                if (updatedSavedCustom.none { it == newCustomConfig }) updatedSavedCustom.add(newCustomConfig)
            }

            val updatedSavedGemini = config.savedGeminiConfigs.toMutableList()
            if (selectedProvider == "gemini" && geminiKey.isNotBlank()) {
                if (updatedSavedGemini.none { it == newGeminiConfig }) updatedSavedGemini.add(newGeminiConfig)
            }

            val updatedSavedCloudflare = config.savedCloudflareConfigs.toMutableList()
            if (selectedProvider == "cloudflare" && cfApiToken.isNotBlank()) {
                if (updatedSavedCloudflare.none { it == newCloudflareConfig }) updatedSavedCloudflare.add(newCloudflareConfig)
            }

            val updatedSavedLocal = config.savedLocalModels.toMutableList()
            if (selectedProvider == "local" && config.localLlmConfig.modelPath.isNotBlank()) {
                if (updatedSavedLocal.none { it == config.localLlmConfig.modelPath }) {
                    updatedSavedLocal.add(config.localLlmConfig.modelPath)
                }
            }

            var newConfig = config.copy(
                provider = selectedProvider,
                apiKey = geminiKey.trim(),
                model = geminiModel.trim(),
                cloudflareConfig = newCloudflareConfig,
                customApiConfig = newCustomConfig,
                localLlmConfig = config.localLlmConfig,
                savedCustomConfigs = updatedSavedCustom,
                savedGeminiConfigs = updatedSavedGemini,
                savedCloudflareConfigs = updatedSavedCloudflare,
                savedLocalModels = updatedSavedLocal
            )

            val hasValidKey = when (selectedProvider) {
                "gemini" -> geminiKey.isNotBlank()
                "cloudflare" -> cfApiToken.isNotBlank()
                "custom" -> customBaseUrl.isNotBlank() && customModel.isNotBlank()
                "local" -> config.localLlmConfig.modelPath.isNotBlank()
                else -> false
            }

            if (!config.isAppEnabled && hasValidKey) {
                newConfig = newConfig.copy(isAppEnabled = true)
            }

            onSave(newConfig)
            Toast.makeText(context, resources.getString(R.string.settings_toast_config_saved), Toast.LENGTH_SHORT).show()

            when (selectedProvider) {
                "gemini" -> if (geminiKey.isNotBlank()) verifyGemini(geminiKey.trim())
                "cloudflare" -> if (cfApiToken.isNotBlank()) verifyCloudflare(cfAccountId.trim(), cfApiToken.trim(), cfModel.trim())
                "custom" -> if (customBaseUrl.isNotBlank()) verifyCustomApi(customBaseUrl.trim(), customApiKey.trim(), customModel.trim())
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
    ) {
        if (isVerifying) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary
            )
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.settings_verifying))
        } else {
            Text(stringResource(R.string.settings_test_and_save))
        }
    }

    verificationResult?.let { (ok, msg) ->
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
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
                modifier = Modifier.padding(14.dp)
            )
        }
    }

    SettingsGroupCard {
        when (selectedProvider) {
            "gemini" -> GeminiHelp(primaryColor)
            "cloudflare" -> CloudflareHelp(primaryColor)
            "custom" -> CustomApiHelp()
            "local" -> LocalLlmHelp(primaryColor)
        }
    }
}

@Composable
fun LocalLlmSetup(config: AppConfig, onSave: (AppConfig) -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var modelPath by remember { mutableStateOf(config.localLlmConfig.modelPath) }
    var temperature by remember { mutableFloatStateOf(config.localLlmConfig.temperature) }
    var topP by remember { mutableFloatStateOf(config.localLlmConfig.topP) }
    var maxTokens by remember { mutableFloatStateOf(config.localLlmConfig.maxTokens.toFloat()) }
    var threads by remember { mutableFloatStateOf(config.localLlmConfig.numThreads.toFloat()) }
    var useGpu by remember { mutableStateOf(config.localLlmConfig.useGpu) }
    var disableReasoning by remember { mutableStateOf(config.localLlmConfig.disableReasoning) }

    val cacheFile = remember(modelPath) { java.io.File(context.cacheDir, "local_model.gguf") }
    var cachedSize by remember(modelPath) { mutableStateOf(if (cacheFile.exists()) cacheFile.length() else 0L) }

    fun clearLocalModelStorage() {
        val freedBytes = if (cacheFile.exists()) cacheFile.length() else 0L
        if (cacheFile.exists()) {
            try {
                cacheFile.delete()
            } catch (e: Exception) {
                android.util.Log.e("SettingsScreen", "Failed to delete cached model file: ${e.message}")
            }
        }
        cachedSize = 0L
        modelPath = ""
        onSave(config.copy(localLlmConfig = config.localLlmConfig.copy(modelPath = "")))
        val freedText = if (freedBytes > 0) {
            resources.getString(R.string.settings_local_freed_suffix, formatFileSize(freedBytes))
        } else {
            ""
        }
        Toast.makeText(
            context,
            resources.getString(R.string.settings_toast_local_cleared, freedText),
            Toast.LENGTH_LONG
        ).show()
    }

    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            try {
                context.contentResolver.takePersistableUriPermission(
                    it,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: Exception) {
                android.util.Log.w("SettingsScreen", "Could not take persistable permission: ${e.message}")
            }
            modelPath = it.toString()
            onSave(config.copy(localLlmConfig = config.localLlmConfig.copy(modelPath = modelPath)))
        }
    }

    SettingsSectionTitle(stringResource(R.string.settings_local_model_section))

    SettingsGroupCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.FolderOpen, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.settings_selected_model_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = getFileName(context, resources, modelPath),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        if (cachedSize > 0L) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.settings_internal_cache_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    formatFileSize(cachedSize),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { launcher.launch(arrayOf("*/*")) },
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.small
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (modelPath.isBlank()) stringResource(R.string.settings_select_model)
                    else stringResource(R.string.settings_change_model)
                )
            }

            if (modelPath.isNotBlank() || cachedSize > 0L) {
                OutlinedButton(
                    onClick = { clearLocalModelStorage() },
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = stringResource(R.string.settings_clear_storage_desc),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_clear_model_cache))
                }
            }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
        ),
        shape = MaterialTheme.shapes.medium
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.size(18.dp)
            )
            Text(
                stringResource(R.string.settings_small_model_warning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer
            )
        }
    }

    val looksLikeReasoningModel = isReasoningModel(modelPath)
    if (looksLikeReasoningModel) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer
            ),
            shape = MaterialTheme.shapes.medium
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    stringResource(R.string.settings_reasoning_detected_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Text(
                    stringResource(R.string.settings_reasoning_detected_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                )
            }
        }
    }

    SettingsGroupCard {
        SettingsSwitchRow(
            title = stringResource(R.string.settings_gpu_title),
            description = stringResource(R.string.settings_gpu_desc),
            checked = useGpu,
            onCheckedChange = {
                useGpu = it
                onSave(config.copy(localLlmConfig = config.localLlmConfig.copy(useGpu = it)))
            }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SettingsSwitchRow(
            title = stringResource(R.string.settings_disable_reasoning_title),
            description = if (looksLikeReasoningModel) {
                stringResource(R.string.settings_disable_reasoning_desc_active)
            } else {
                stringResource(R.string.settings_disable_reasoning_desc_default)
            },
            checked = disableReasoning,
            onCheckedChange = {
                disableReasoning = it
                onSave(config.copy(localLlmConfig = config.localLlmConfig.copy(disableReasoning = it)))
            }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column {
            Text(stringResource(R.string.settings_temperature_label, temperature), style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = temperature,
                onValueChange = {
                    temperature = it
                    onSave(config.copy(localLlmConfig = config.localLlmConfig.copy(temperature = it)))
                },
                valueRange = 0f..2f
            )
        }
        Column {
            Text(stringResource(R.string.settings_top_p_label, topP), style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = topP,
                onValueChange = {
                    topP = it
                    onSave(config.copy(localLlmConfig = config.localLlmConfig.copy(topP = it)))
                },
                valueRange = 0f..1f
            )
        }
        Column {
            Text(stringResource(R.string.settings_max_tokens_label, maxTokens.toInt()), style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = maxTokens,
                onValueChange = {
                    maxTokens = it
                    onSave(config.copy(localLlmConfig = config.localLlmConfig.copy(maxTokens = it.toInt())))
                },
                valueRange = 64f..2048f,
                steps = 31
            )
        }
        Column {
            Text(stringResource(R.string.settings_threads_label, threads.toInt()), style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = threads,
                onValueChange = {
                    threads = it
                    onSave(config.copy(localLlmConfig = config.localLlmConfig.copy(numThreads = it.toInt())))
                },
                valueRange = 1f..8f,
                steps = 7
            )
        }
    }
}

@Composable
fun LocalLlmHelp(primaryColor: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.settings_help_local_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.settings_help_local_subtitle), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.settings_help_local_step1), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.settings_help_local_step2), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.settings_help_local_step3), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.settings_help_local_step4), style = MaterialTheme.typography.bodySmall)
        Text(
            stringResource(R.string.settings_help_local_warning),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
    }
}

@Composable
fun GeminiHelp(primaryColor: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.settings_help_gemini_title), style = MaterialTheme.typography.titleMedium)
        val step1Prefix = stringResource(R.string.settings_help_gemini_step1_prefix)
        val linkText = stringResource(R.string.settings_help_gemini_link_text)
        val restSteps = stringResource(R.string.settings_help_gemini_rest)
        val annotatedString = buildAnnotatedString {
            append(step1Prefix)
            if (!step1Prefix.endsWith(" ")) append(" ")
            withLink(
                LinkAnnotation.Url(
                    url = "https://aistudio.google.com/",
                    styles = TextLinkStyles(
                        style = SpanStyle(
                            color = primaryColor,
                            fontWeight = FontWeight.Bold,
                            textDecoration = TextDecoration.Underline
                        )
                    )
                )
            ) {
                append(linkText)
            }
            append(restSteps)
        }
        Text(
            text = annotatedString,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
fun CloudflareHelp(primaryColor: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.settings_help_cf_title), style = MaterialTheme.typography.titleMedium)
        val step1Prefix = stringResource(R.string.settings_help_cf_step1_prefix)
        val linkText = stringResource(R.string.settings_help_cf_link_text)
        val restSteps = stringResource(R.string.settings_help_cf_rest)
        val annotatedString = buildAnnotatedString {
            append(step1Prefix)
            if (!step1Prefix.endsWith(" ")) append(" ")
            withLink(
                LinkAnnotation.Url(
                    url = "https://dash.cloudflare.com/?to=/:account/ai/workers-ai",
                    styles = TextLinkStyles(
                        style = SpanStyle(
                            color = primaryColor,
                            fontWeight = FontWeight.Bold,
                            textDecoration = TextDecoration.Underline
                        )
                    )
                )
            ) {
                append(linkText)
            }
            append(restSteps)
        }
        Text(
            text = annotatedString,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
fun CustomApiHelp() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.settings_help_custom_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.settings_help_custom_subtitle), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.settings_help_custom_step1), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.settings_help_custom_step2), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.settings_help_custom_step3), style = MaterialTheme.typography.bodySmall)
    }
}

private fun getFileName(
    context: android.content.Context,
    resources: android.content.res.Resources,
    uriOrPath: String
): String {
    if (uriOrPath.isBlank()) return resources.getString(R.string.settings_no_model_selected)
    if (!uriOrPath.startsWith("content://")) {
        return uriOrPath.substringAfterLast("/")
    }
    return try {
        val uri = Uri.parse(uriOrPath)
        var name: String? = null

        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx != -1) {
                    name = cursor.getString(idx)
                }
            }
        }

        if (name.isNullOrBlank()) {
            val lastSeg = Uri.decode(uri.lastPathSegment ?: "")
            name = when {
                lastSeg.contains(":") -> lastSeg.substringAfterLast(":")
                lastSeg.contains("/") -> lastSeg.substringAfterLast("/")
                else -> lastSeg
            }
        }

        if (!name.isNullOrBlank()) name!! else resources.getString(R.string.settings_local_gguf_fallback)
    } catch (e: Exception) {
        val last = uriOrPath.substringAfterLast("/")
        Uri.decode(last).substringAfterLast(":")
    }
}

private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    val digitGroups = (Math.log10(bytes.toDouble()) / Math.log10(1024.0)).toInt()
    val clampedGroup = digitGroups.coerceIn(0, units.size - 1)
    return String.format("%.2f %s", bytes / Math.pow(1024.0, clampedGroup.toDouble()), units[clampedGroup])
}
