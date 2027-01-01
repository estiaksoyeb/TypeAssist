package com.typeassist.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.typeassist.app.R
import com.typeassist.app.data.AppConfig
import com.typeassist.app.data.CommandLibrary
import com.typeassist.app.data.CommandTemplate
import com.typeassist.app.data.InlineCommand
import com.typeassist.app.data.Trigger
import com.typeassist.app.ui.components.AdaptiveContentContainer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommandLibraryScreen(config: AppConfig, onSave: (AppConfig) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var selectedTemplate by remember { mutableStateOf<CommandTemplate?>(null) }

    val currentTriggers = config.triggers ?: mutableListOf()
    val currentInline = config.inlineCommands ?: mutableListOf()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.library_title)) },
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
    ) { padding ->
        AdaptiveContentContainer(modifier = Modifier.padding(padding)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Column(modifier = Modifier.padding(bottom = 4.dp)) {
                        Text(
                            text = stringResource(R.string.library_heading),
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.library_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                items(CommandLibrary.templates) { template ->
                    val exists = if (template.isInline) {
                        currentInline.any { it.pattern == template.recommendedTrigger }
                    } else {
                        currentTriggers.any { it.pattern == template.recommendedTrigger }
                    }

                    TemplateCard(
                        template = template,
                        isInstalled = exists,
                        onAdd = {
                            if (exists) {
                                Toast.makeText(
                                    context,
                                    resources.getString(R.string.library_toast_trigger_exists, template.recommendedTrigger),
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                if (template.isInline) {
                                    val newList = currentInline.toMutableList()
                                    newList.add(InlineCommand(template.recommendedTrigger, template.systemPrompt))
                                    onSave(config.copy(inlineCommands = newList))
                                } else {
                                    val newList = currentTriggers.toMutableList()
                                    newList.add(Trigger(template.recommendedTrigger, template.systemPrompt))
                                    onSave(config.copy(triggers = newList))
                                }
                                Toast.makeText(
                                    context,
                                    resources.getString(R.string.library_toast_added, resources.getString(template.titleRes)),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        onViewInfo = { selectedTemplate = template }
                    )
                }

                item { Spacer(modifier = Modifier.height(24.dp)) }
            }
        }

        selectedTemplate?.let { tmpl ->
            AlertDialog(
                onDismissRequest = { selectedTemplate = null },
                title = { Text(stringResource(tmpl.titleRes)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(tmpl.descriptionRes),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.library_trigger_heading),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = tmpl.recommendedTrigger,
                            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.commands_system_prompt_label),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = tmpl.systemPrompt,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    Button(onClick = { selectedTemplate = null }) {
                        Text(stringResource(R.string.action_close))
                    }
                }
            )
        }
    }
}

@Composable
fun TemplateCard(
    template: CommandTemplate,
    isInstalled: Boolean = false,
    onAdd: () -> Unit,
    onViewInfo: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = if (isInstalled) {
                MaterialTheme.colorScheme.surfaceContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        )
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(template.titleRes),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (template.isInline) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = MaterialTheme.shapes.extraSmall
                        ) {
                            Text(
                                text = stringResource(R.string.library_inline_badge),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                    if (isInstalled) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = MaterialTheme.shapes.extraSmall
                        ) {
                            Text(
                                text = stringResource(R.string.library_added_badge),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
                Text(
                    text = stringResource(template.descriptionRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = stringResource(R.string.library_trigger_line, template.recommendedTrigger),
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.primary
                )
            }

            IconButton(onClick = onViewInfo) {
                Icon(
                    Icons.Default.Info,
                    stringResource(R.string.library_info_desc),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            FilledTonalIconButton(
                onClick = onAdd,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = if (isInstalled) {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    },
                    contentColor = if (isInstalled) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    }
                )
            ) {
                Icon(
                    imageVector = if (isInstalled) Icons.Default.Check else Icons.Default.Add,
                    contentDescription = stringResource(R.string.snippets_add_desc_short),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
