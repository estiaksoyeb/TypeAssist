package com.typeassist.app.ui.screens

import android.app.Activity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.typeassist.app.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GuideScreen(onBack: () -> Unit) {
    val view = LocalView.current
    val primaryColor = MaterialTheme.colorScheme.primary

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.guide_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, stringResource(R.string.action_back)) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface, titleContentColor = MaterialTheme.colorScheme.primary, navigationIconContentColor = MaterialTheme.colorScheme.primary)
            )
        }
    ) { p ->
        LazyColumn(modifier = Modifier.padding(p).padding(16.dp)) {
            item {
                Text(
                    stringResource(R.string.guide_welcome_title),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    stringResource(R.string.guide_welcome_subtitle),
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 16.dp)
                )
            }

            item { GuideSection(stringResource(R.string.guide_sec1_title), stringResource(R.string.guide_sec1_sub), 
                listOf(
                    GuideItem(".ta", stringResource(R.string.guide_item_ta_title), stringResource(R.string.guide_item_ta_desc)),
                    GuideItem(".g", stringResource(R.string.guide_item_g_title), stringResource(R.string.guide_item_g_desc)),
                    GuideItem(".tr", stringResource(R.string.guide_item_tr_title), stringResource(R.string.guide_item_tr_desc)),
                    GuideItem(".polite", stringResource(R.string.guide_item_polite_title), stringResource(R.string.guide_item_polite_desc))
                )) 
            }

            item { GuideSection(stringResource(R.string.guide_sec2_title), stringResource(R.string.guide_sec2_sub), 
                listOf(
                    GuideItem("(.ta: ... )", stringResource(R.string.guide_item_inline_title), stringResource(R.string.guide_item_inline_desc)),
                    GuideItem(stringResource(R.string.guide_item_custom_trigger), stringResource(R.string.guide_item_custom_title), stringResource(R.string.guide_item_custom_desc))
                ))
            }

            item { GuideSection(stringResource(R.string.guide_sec3_title), stringResource(R.string.guide_sec3_sub), 
                listOf(
                    GuideItem("...instruction...", stringResource(R.string.guide_item_global_title), stringResource(R.string.guide_item_global_desc)),
                    GuideItem(stringResource(R.string.guide_item_post_trigger), stringResource(R.string.guide_item_post_title), stringResource(R.string.guide_item_post_desc))
                ))
            }

            item { GuideSection(stringResource(R.string.guide_sec4_title), stringResource(R.string.guide_sec4_sub), 
                listOf(
                    GuideItem("..name", stringResource(R.string.guide_item_snip_expand_title), stringResource(R.string.guide_item_snip_expand_desc)),
                    GuideItem("(.save:name:content)", stringResource(R.string.guide_item_snip_save_title), stringResource(R.string.guide_item_snip_save_desc))
                ))
            }

            item { GuideSection(stringResource(R.string.guide_sec5_title), stringResource(R.string.guide_sec5_sub), 
                listOf(
                    GuideItem("(.c: math )", stringResource(R.string.guide_item_calc_title), stringResource(R.string.guide_item_calc_desc)),
                    GuideItem(".now", stringResource(R.string.guide_item_now_title), stringResource(R.string.guide_item_now_desc)),
                    GuideItem(".date", stringResource(R.string.guide_item_date_title), stringResource(R.string.guide_item_date_desc)),
                    GuideItem(".pass", stringResource(R.string.guide_item_pass_title), stringResource(R.string.guide_item_pass_desc))
                ))
            }

            item { GuideSection(stringResource(R.string.guide_sec6_title), stringResource(R.string.guide_sec6_sub), 
                listOf(
                    GuideItem(stringResource(R.string.guide_item_undo_trigger), stringResource(R.string.guide_item_undo_title), stringResource(R.string.guide_item_undo_desc)),
                    GuideItem(stringResource(R.string.guide_item_history_trigger), stringResource(R.string.guide_item_history_title), stringResource(R.string.guide_item_history_desc))
                ))
            }
            
            item { Spacer(modifier = Modifier.height(40.dp)) }
        }
    }
}

@Composable
fun GuideSection(title: String, subtitle: String, items: List<GuideItem>) {
    var expanded by remember { mutableStateOf(false) }
    
    Card(
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp).clickable { expanded = !expanded },
        elevation = CardDefaults.cardElevation(2.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            
            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(top = 16.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
                    items.forEach { item ->
                        Column(modifier = Modifier.padding(vertical = 8.dp)) {
                            Text(item.trigger, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
                            Text(item.title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(item.desc, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 18.sp)
                        }
                    }
                }
            }
        }
    }
}

data class GuideItem(val trigger: String, val title: String, val desc: String)
