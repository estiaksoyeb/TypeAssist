package com.typeassist.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.typeassist.app.R
import kotlinx.coroutines.delay

@Composable
fun TypingAnimationPreview() {
    val scenarios = listOf(
        Pair(stringResource(R.string.preview_question), stringResource(R.string.preview_answer)),
        Pair(stringResource(R.string.preview_grammar_query), stringResource(R.string.preview_grammar_answer)),
        Pair(stringResource(R.string.preview_translate_query), stringResource(R.string.preview_translate_answer))
    )
    val reducedMotion = rememberReducedMotion()

    var currentScenarioIndex by remember { mutableIntStateOf(0) }
    var displayedText by remember(reducedMotion, scenarios) {
        mutableStateOf(if (reducedMotion) "${scenarios[0].first}  →  ${scenarios[0].second}" else "")
    }
    var isThinking by remember { mutableStateOf(false) }
    var cursorVisible by remember { mutableStateOf(!reducedMotion) }

    if (!reducedMotion) {
        LaunchedEffect(Unit) {
            while (true) {
                cursorVisible = !cursorVisible
                delay(500)
            }
        }

        LaunchedEffect(Unit) {
            while (true) {
                val (query, answer) = scenarios[currentScenarioIndex]

                displayedText = ""
                isThinking = false
                delay(900)

                for (i in 1..query.length) {
                    displayedText = query.take(i)
                    delay(70)
                }
                delay(450)

                isThinking = true
                delay(1400)

                isThinking = false
                displayedText = answer
                delay(2800)

                currentScenarioIndex = (currentScenarioIndex + 1) % scenarios.size
            }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 136.dp)
                .padding(18.dp)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(bottom = 22.dp)
            ) {
                if (isThinking) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.preview_ai_thinking),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                } else {
                    Text(
                        text = buildAnnotatedString {
                            append(displayedText)
                            if (cursorVisible && !reducedMotion) {
                                withStyle(
                                    SpanStyle(
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold
                                    )
                                ) {
                                    append("|")
                                }
                            }
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .clip(MaterialTheme.shapes.extraSmall)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = stringResource(R.string.preview_live_badge),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
