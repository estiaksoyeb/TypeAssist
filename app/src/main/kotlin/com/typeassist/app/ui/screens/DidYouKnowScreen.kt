package com.typeassist.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.typeassist.app.R
import com.typeassist.app.ui.components.AdaptiveContentContainer
import com.typeassist.app.ui.components.FloatingVoicePillPreview
import com.typeassist.app.ui.components.VoicePillPreviewMode
import com.typeassist.app.ui.components.rememberReducedMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DidYouKnowScreen(onFinished: () -> Unit) {
    val reducedMotion = rememberReducedMotion()
    val features = listOf(
        DiscoveryFeature(
            title = stringResource(R.string.dyk_voice_title),
            subtitle = stringResource(R.string.dyk_voice_subtitle),
            description = stringResource(R.string.dyk_voice_desc),
            examples = listOf(
                stringResource(R.string.dyk_demo_voice_1) to "",
                stringResource(R.string.dyk_demo_voice_2) to ""
            ),
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            previewKind = DiscoveryPreviewKind.VOICE
        ),
        DiscoveryFeature(
            title = stringResource(R.string.dyk_prompt_anywhere_title),
            subtitle = stringResource(R.string.dyk_prompt_anywhere_subtitle),
            description = stringResource(R.string.dyk_prompt_anywhere_desc),
            examples = listOf(
                stringResource(R.string.dyk_demo_formal_in) to stringResource(R.string.dyk_demo_formal_out),
                stringResource(R.string.dyk_demo_translate_in) to stringResource(R.string.dyk_demo_translate_out),
                stringResource(R.string.dyk_demo_calendar_in) to stringResource(R.string.dyk_demo_calendar_out)
            ),
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
        ),
        DiscoveryFeature(
            title = stringResource(R.string.dyk_instant_math_title),
            subtitle = stringResource(R.string.dyk_instant_math_subtitle),
            description = stringResource(R.string.dyk_instant_math_desc),
            examples = listOf(
                stringResource(R.string.dyk_demo_math_total_in) to stringResource(R.string.dyk_demo_math_total_out),
                stringResource(R.string.dyk_demo_math_share_in) to stringResource(R.string.dyk_demo_math_share_out),
                stringResource(R.string.dyk_demo_math_area_in) to stringResource(R.string.dyk_demo_math_area_out)
            ),
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
        ),
        DiscoveryFeature(
            title = stringResource(R.string.dyk_snippets_title),
            subtitle = stringResource(R.string.dyk_snippets_subtitle),
            description = stringResource(R.string.dyk_snippets_desc),
            examples = listOf(
                stringResource(R.string.dyk_demo_email_in) to stringResource(R.string.dyk_demo_email_out),
                stringResource(R.string.dyk_demo_addr_in) to stringResource(R.string.dyk_demo_addr_out),
                stringResource(R.string.dyk_demo_save_in) to stringResource(R.string.dyk_demo_save_out)
            ),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        DiscoveryFeature(
            title = stringResource(R.string.dyk_language_title),
            subtitle = stringResource(R.string.dyk_language_subtitle),
            description = stringResource(R.string.dyk_language_desc),
            examples = emptyList(),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            previewKind = DiscoveryPreviewKind.STATIC
        )
    )

    val pagerState = rememberPagerState(pageCount = { features.size })
    val scope = rememberCoroutineScope()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    if (pagerState.currentPage < features.size - 1) {
                        scope.launch {
                            if (reducedMotion) {
                                pagerState.scrollToPage(pagerState.currentPage + 1)
                            } else {
                                pagerState.animateScrollToPage(pagerState.currentPage + 1)
                            }
                        }
                    } else {
                        onFinished()
                    }
                },
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            ) {
                if (pagerState.currentPage < features.size - 1) {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, stringResource(R.string.did_you_know_next_desc))
                } else {
                    Icon(Icons.Default.Check, stringResource(R.string.did_you_know_done_desc))
                }
            }
        }
    ) { innerPadding ->
        AdaptiveContentContainer(modifier = Modifier.padding(innerPadding)) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    IconButton(onClick = onFinished) {
                        Icon(
                            Icons.Default.Close,
                            stringResource(R.string.action_close),
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.did_you_know_screen_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 24.dp)
                )

                Spacer(Modifier.height(16.dp))

                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 24.dp),
                    pageSpacing = 16.dp
                ) { page ->
                    FeatureDiscoveryCard(features[page], reducedMotion = reducedMotion)
                }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(features.size) { iteration ->
                        val isSelected = pagerState.currentPage == iteration
                        val animatedWidth by animateDpAsState(
                            targetValue = if (isSelected) 24.dp else 8.dp,
                            label = "DiscoveryIndicatorWidth"
                        )
                        val color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                        }
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .height(8.dp)
                                .width(if (reducedMotion) (if (isSelected) 24.dp else 8.dp) else animatedWidth)
                                .clip(CircleShape)
                                .background(color)
                        )
                    }
                }
            }
        }
    }
}

enum class DiscoveryPreviewKind {
    TYPING,
    VOICE,
    STATIC
}

data class DiscoveryFeature(
    val title: String,
    val subtitle: String,
    val description: String,
    val examples: List<Pair<String, String>>,
    val containerColor: Color,
    val contentColor: Color,
    val previewKind: DiscoveryPreviewKind = DiscoveryPreviewKind.TYPING
)

@Composable
fun FeatureDiscoveryCard(feature: DiscoveryFeature, reducedMotion: Boolean = false) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = feature.containerColor),
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = feature.title,
                style = MaterialTheme.typography.headlineSmall,
                color = feature.contentColor
            )
            Text(
                text = feature.subtitle,
                style = MaterialTheme.typography.titleMedium,
                color = feature.contentColor.copy(alpha = 0.85f)
            )

            if (feature.examples.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                when (feature.previewKind) {
                    DiscoveryPreviewKind.TYPING -> LivePreviewBox(feature.examples, reducedMotion = reducedMotion)
                    DiscoveryPreviewKind.VOICE -> VoiceDiscoveryPreviewBox(
                        samples = feature.examples.map { it.first },
                        reducedMotion = reducedMotion
                    )
                    DiscoveryPreviewKind.STATIC -> StaticExamplesBox(feature.examples)
                }
            }

            Spacer(Modifier.height(4.dp))

            Text(
                text = feature.description,
                style = MaterialTheme.typography.bodyLarge,
                color = feature.contentColor.copy(alpha = 0.9f)
            )
        }
    }
}

@Composable
fun StaticExamplesBox(examples: List<Pair<String, String>>) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 140.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            examples.forEach { (input, output) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = input,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowForward,
                        null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = output,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
fun LivePreviewBox(examples: List<Pair<String, String>>, reducedMotion: Boolean = false) {
    var displayedText by remember(reducedMotion, examples) {
        mutableStateOf(
            if (reducedMotion && examples.isNotEmpty()) "${examples[0].first}\n→ ${examples[0].second}" else ""
        )
    }
    var isTyping by remember { mutableStateOf(!reducedMotion) }
    var currentExampleIndex by remember { mutableIntStateOf(0) }

    val processingLabel = stringResource(R.string.did_you_know_processing)

    if (!reducedMotion) {
        LaunchedEffect(examples) {
            while (true) {
                val (input, output) = examples[currentExampleIndex]

                isTyping = true
                displayedText = ""
                for (i in 1..input.length) {
                    displayedText = input.take(i)
                    delay(75)
                }
                delay(450)

                isTyping = false
                displayedText = processingLabel
                delay(750)

                displayedText = output
                delay(2000)

                currentExampleIndex = (currentExampleIndex + 1) % examples.size
            }
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 140.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 140.dp)
                .padding(16.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = buildAnnotatedString {
                    if (displayedText == processingLabel) {
                        withStyle(
                            SpanStyle(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontStyle = FontStyle.Italic
                            )
                        ) {
                            append(displayedText)
                        }
                    } else {
                        append(displayedText)
                        if (isTyping) {
                            withStyle(
                                SpanStyle(
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                            ) { append("|") }
                        }
                    }
                },
                style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

private enum class VoicePreviewPhase {
    IDLE,
    LISTENING,
    PROCESSING,
    DONE
}

@Composable
fun VoiceDiscoveryPreviewBox(samples: List<String>, reducedMotion: Boolean = false) {
    var phase by remember(reducedMotion) {
        mutableStateOf(if (reducedMotion) VoicePreviewPhase.DONE else VoicePreviewPhase.IDLE)
    }
    var sampleIndex by remember { mutableIntStateOf(0) }

    if (!reducedMotion && samples.isNotEmpty()) {
        LaunchedEffect(samples) {
            while (true) {
                phase = VoicePreviewPhase.IDLE
                delay(650)
                phase = VoicePreviewPhase.LISTENING
                delay(1250)
                phase = VoicePreviewPhase.PROCESSING
                delay(700)
                phase = VoicePreviewPhase.DONE
                delay(2200)
                sampleIndex = (sampleIndex + 1) % samples.size
            }
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 140.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 140.dp)
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val pillMode = when (phase) {
                    VoicePreviewPhase.IDLE, VoicePreviewPhase.DONE -> VoicePillPreviewMode.Idle
                    VoicePreviewPhase.LISTENING -> VoicePillPreviewMode.Recording
                    VoicePreviewPhase.PROCESSING -> VoicePillPreviewMode.Processing
                }
                FloatingVoicePillPreview(mode = pillMode)

                when (phase) {
                    VoicePreviewPhase.LISTENING -> Text(
                        text = stringResource(R.string.voice_status_listening),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Medium
                    )
                    VoicePreviewPhase.PROCESSING -> Text(
                        text = stringResource(R.string.voice_status_processing),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontStyle = FontStyle.Italic
                    )
                    else -> Unit
                }
            }

            Spacer(Modifier.height(12.dp))

            AnimatedContent(
                targetState = if (phase == VoicePreviewPhase.DONE) samples.getOrElse(sampleIndex) { "" } else "",
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "VoicePreviewText"
            ) { text ->
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
