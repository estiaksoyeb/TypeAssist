package com.typeassist.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.typeassist.app.R
import com.typeassist.app.ui.components.AdaptiveContentContainer
import com.typeassist.app.ui.components.rememberReducedMotion

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GuideScreen(onBack: () -> Unit) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.guide_title)) },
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
    ) { p ->
        AdaptiveContentContainer(modifier = Modifier.padding(p)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Column(modifier = Modifier.padding(bottom = 4.dp)) {
                        Text(
                            text = stringResource(R.string.guide_welcome_title),
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.guide_welcome_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                item {
                    GuideSection(
                        stringResource(R.string.guide_sec1_title),
                        stringResource(R.string.guide_sec1_sub),
                        listOf(
                            GuideItem(".ta", stringResource(R.string.guide_item_ta_title), stringResource(R.string.guide_item_ta_desc)),
                            GuideItem(".g", stringResource(R.string.guide_item_g_title), stringResource(R.string.guide_item_g_desc)),
                            GuideItem(".tr", stringResource(R.string.guide_item_tr_title), stringResource(R.string.guide_item_tr_desc)),
                            GuideItem(".polite", stringResource(R.string.guide_item_polite_title), stringResource(R.string.guide_item_polite_desc))
                        )
                    )
                }

                item {
                    GuideSection(
                        stringResource(R.string.guide_sec2_title),
                        stringResource(R.string.guide_sec2_sub),
                        listOf(
                            GuideItem("(.ta: ... )", stringResource(R.string.guide_item_inline_title), stringResource(R.string.guide_item_inline_desc)),
                            GuideItem(stringResource(R.string.guide_item_custom_trigger), stringResource(R.string.guide_item_custom_title), stringResource(R.string.guide_item_custom_desc))
                        )
                    )
                }

                item {
                    GuideSection(
                        stringResource(R.string.guide_sec3_title),
                        stringResource(R.string.guide_sec3_sub),
                        listOf(
                            GuideItem("...instruction...", stringResource(R.string.guide_item_global_title), stringResource(R.string.guide_item_global_desc)),
                            GuideItem(stringResource(R.string.guide_item_post_trigger), stringResource(R.string.guide_item_post_title), stringResource(R.string.guide_item_post_desc))
                        )
                    )
                }

                item {
                    GuideSection(
                        stringResource(R.string.guide_sec4_title),
                        stringResource(R.string.guide_sec4_sub),
                        listOf(
                            GuideItem("..name", stringResource(R.string.guide_item_snip_expand_title), stringResource(R.string.guide_item_snip_expand_desc)),
                            GuideItem("(.save:name:content)", stringResource(R.string.guide_item_snip_save_title), stringResource(R.string.guide_item_snip_save_desc))
                        )
                    )
                }

                item {
                    GuideSection(
                        stringResource(R.string.guide_sec5_title),
                        stringResource(R.string.guide_sec5_sub),
                        listOf(
                            GuideItem("(.c: math )", stringResource(R.string.guide_item_calc_title), stringResource(R.string.guide_item_calc_desc)),
                            GuideItem(".now", stringResource(R.string.guide_item_now_title), stringResource(R.string.guide_item_now_desc)),
                            GuideItem(".date", stringResource(R.string.guide_item_date_title), stringResource(R.string.guide_item_date_desc)),
                            GuideItem(".pass", stringResource(R.string.guide_item_pass_title), stringResource(R.string.guide_item_pass_desc))
                        )
                    )
                }

                item {
                    GuideSection(
                        stringResource(R.string.guide_sec6_title),
                        stringResource(R.string.guide_sec6_sub),
                        listOf(
                            GuideItem(stringResource(R.string.guide_item_undo_trigger), stringResource(R.string.guide_item_undo_title), stringResource(R.string.guide_item_undo_desc)),
                            GuideItem(stringResource(R.string.guide_item_history_trigger), stringResource(R.string.guide_item_history_title), stringResource(R.string.guide_item_history_desc))
                        )
                    )
                }

                item { Spacer(modifier = Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
fun GuideSection(title: String, subtitle: String, items: List<GuideItem>) {
    var expanded by remember { mutableStateOf(false) }
    val reducedMotion = rememberReducedMotion()
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "GuideSectionChevron"
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Button) { expanded = !expanded },
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.rotate(if (reducedMotion) (if (expanded) 180f else 0f) else chevronRotation)
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(top = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    items.forEach { item ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(
                                modifier = Modifier
                                    .clip(MaterialTheme.shapes.extraSmall)
                                    .background(MaterialTheme.colorScheme.primaryContainer)
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = item.trigger,
                                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = item.desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

data class GuideItem(val trigger: String, val title: String, val desc: String)
