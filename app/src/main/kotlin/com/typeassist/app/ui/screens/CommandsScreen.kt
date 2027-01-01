package com.typeassist.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FabPosition
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.typeassist.app.R
import com.typeassist.app.data.AppConfig
import com.typeassist.app.data.InlineCommand
import com.typeassist.app.data.Trigger
import com.typeassist.app.ui.components.AdaptiveContentContainer
import com.typeassist.app.ui.components.EmptyStateCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommandsScreen(
    config: AppConfig,
    onSave: (AppConfig) -> Unit,
    onBack: () -> Unit,
    onNavigateLibrary: () -> Unit
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showEditDialog by remember { mutableStateOf(false) }
    var showTip by rememberSaveable { mutableStateOf(true) }
    var tPattern by remember { mutableStateOf("") }
    var tPrompt by remember { mutableStateOf("") }
    var originalPattern by remember { mutableStateOf<String?>(null) }

    var triggerToDelete by remember { mutableStateOf<Trigger?>(null) }
    var inlineToDelete by remember { mutableStateOf<InlineCommand?>(null) }

    val triggers = config.triggers ?: mutableListOf()
    val inlineCommands = config.inlineCommands ?: mutableListOf()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.commands_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back))
                    }
                },
                actions = {
                    IconButton(onClick = onNavigateLibrary) {
                        Icon(
                            Icons.Default.AutoAwesome,
                            stringResource(R.string.commands_browse_gallery_desc),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        },
        floatingActionButtonPosition = FabPosition.End,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    tPattern = if (selectedTab == 0) "@" else "(.ta:%)"
                    tPrompt = ""
                    originalPattern = null
                    showEditDialog = true
                },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.commands_add_fab)) },
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    ) { p ->
        AdaptiveContentContainer(modifier = Modifier.padding(p)) {
            Column(modifier = Modifier.fillMaxSize()) {
                PrimaryTabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = MaterialTheme.colorScheme.background
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text(stringResource(R.string.commands_tab_standard)) }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text(stringResource(R.string.commands_tab_inline)) }
                    )
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (showTip) {
                        item {
                            Card(
                                shape = MaterialTheme.shapes.medium,
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 6.dp)
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Default.Lightbulb,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = stringResource(R.string.commands_tip_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = { showTip = false },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.Close,
                                                stringResource(R.string.commands_tip_dismiss_desc),
                                                tint = MaterialTheme.colorScheme.onSecondaryContainer
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = stringResource(R.string.commands_tip_body),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = stringResource(R.string.commands_tip_example),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
                                    )
                                }
                            }
                        }
                    }

                    if (selectedTab == 0) {
                        if (triggers.isEmpty()) {
                            item {
                                EmptyStateCard(
                                    icon = Icons.Default.Edit,
                                    title = stringResource(R.string.commands_empty_title),
                                    description = stringResource(R.string.commands_empty_standard_desc),
                                    actionLabel = stringResource(R.string.commands_browse_gallery),
                                    onAction = onNavigateLibrary
                                )
                            }
                        } else {
                            items(triggers) { t ->
                                CommandItem(
                                    pattern = t.pattern,
                                    prompt = t.prompt,
                                    onEdit = {
                                        tPattern = t.pattern
                                        tPrompt = t.prompt
                                        originalPattern = t.pattern
                                        showEditDialog = true
                                    },
                                    onDelete = { triggerToDelete = t }
                                )
                            }
                        }
                    } else {
                        if (inlineCommands.isEmpty()) {
                            item {
                                EmptyStateCard(
                                    icon = Icons.Default.AutoAwesome,
                                    title = stringResource(R.string.commands_empty_title),
                                    description = stringResource(R.string.commands_empty_inline_desc),
                                    actionLabel = stringResource(R.string.commands_browse_gallery),
                                    onAction = onNavigateLibrary
                                )
                            }
                        } else {
                            items(inlineCommands) { t ->
                                CommandItem(
                                    pattern = t.pattern,
                                    prompt = t.prompt,
                                    onEdit = {
                                        tPattern = t.pattern
                                        tPrompt = t.prompt
                                        originalPattern = t.pattern
                                        showEditDialog = true
                                    },
                                    onDelete = { inlineToDelete = t }
                                )
                            }
                        }
                    }

                    item { Spacer(modifier = Modifier.height(84.dp)) }
                }
            }
        }

        if (showEditDialog) {
            AlertDialog(
                onDismissRequest = { showEditDialog = false },
                title = {
                    Text(
                        if (originalPattern == null) stringResource(R.string.commands_dialog_new_title)
                        else stringResource(R.string.commands_dialog_edit_title)
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = tPattern,
                            onValueChange = { tPattern = it },
                            label = { Text(stringResource(R.string.commands_pattern_label)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = tPrompt,
                            onValueChange = { tPrompt = it },
                            label = { Text(stringResource(R.string.commands_system_prompt_label)) },
                            minLines = 3,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (selectedTab == 1) {
                            Text(
                                text = stringResource(R.string.commands_inline_placeholder_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        if (selectedTab == 0) {
                            val n = triggers.toMutableList()
                            if (originalPattern != null) n.removeIf { it.pattern == originalPattern }
                            n.removeIf { it.pattern == tPattern }
                            n.add(Trigger(tPattern, tPrompt))
                            onSave(config.copy(triggers = n))
                        } else {
                            val n = inlineCommands.toMutableList()
                            if (originalPattern != null) n.removeIf { it.pattern == originalPattern }
                            n.removeIf { it.pattern == tPattern }
                            n.add(InlineCommand(tPattern, tPrompt))
                            onSave(config.copy(inlineCommands = n))
                        }
                        showEditDialog = false
                    }) { Text(stringResource(R.string.action_save)) }
                },
                dismissButton = {
                    TextButton(onClick = { showEditDialog = false }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            )
        }

        if (triggerToDelete != null) {
            DeleteDialog(
                pattern = triggerToDelete?.pattern ?: "",
                onConfirm = {
                    val n = triggers.toMutableList()
                    n.remove(triggerToDelete)
                    onSave(config.copy(triggers = n))
                    triggerToDelete = null
                },
                onDismiss = { triggerToDelete = null }
            )
        }

        if (inlineToDelete != null) {
            DeleteDialog(
                pattern = inlineToDelete?.pattern ?: "",
                onConfirm = {
                    val n = inlineCommands.toMutableList()
                    n.remove(inlineToDelete)
                    onSave(config.copy(inlineCommands = n))
                    inlineToDelete = null
                },
                onDismiss = { inlineToDelete = null }
            )
        }
    }
}

@Composable
fun CommandItem(pattern: String, prompt: String, onEdit: () -> Unit, onDelete: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Button, onClick = onEdit),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 64.dp, minHeight = 36.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = pattern,
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1
                )
            }
            Text(
                text = prompt,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Default.Delete,
                    stringResource(R.string.action_delete),
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
fun DeleteDialog(pattern: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.commands_delete_title)) },
        text = { Text(stringResource(R.string.commands_delete_message, pattern)) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            ) { Text(stringResource(R.string.action_delete)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}
