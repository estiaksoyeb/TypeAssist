package com.typeassist.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.typeassist.app.R
import com.typeassist.app.ui.components.AdaptiveContentContainer
import com.typeassist.app.ui.components.rememberReducedMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WelcomeScreen(onFinished: () -> Unit) {
    val pagerState = rememberPagerState(pageCount = { 2 })
    val coroutineScope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotion()

    BackHandler(enabled = pagerState.currentPage > 0) {
        coroutineScope.launch {
            if (reducedMotion) {
                pagerState.scrollToPage(0)
            } else {
                pagerState.animateScrollToPage(0)
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f),
                userScrollEnabled = false // Force users to use buttons to ensure flow
            ) { page ->
                when (page) {
                    0 -> WelcomeContent(
                        isCurrentPage = pagerState.currentPage == 0,
                        onNext = {
                            coroutineScope.launch {
                                if (reducedMotion) {
                                    pagerState.scrollToPage(1)
                                } else {
                                    pagerState.animateScrollToPage(1)
                                }
                            }
                        }
                    )
                    1 -> PermissionsScreen(
                        onFinished = onFinished,
                        isStandalone = false
                    )
                }
            }

            // Expressive Pill Page Indicators
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 18.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(2) { iteration ->
                    val isSelected = pagerState.currentPage == iteration
                    val width by animateDpAsState(
                        targetValue = if (isSelected) 24.dp else 8.dp,
                        label = "WelcomeIndicatorWidth"
                    )
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .height(8.dp)
                            .width(if (reducedMotion) (if (isSelected) 24.dp else 8.dp) else width)
                            .clip(CircleShape)
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceVariant
                            )
                    )
                }
            }
        }
    }
}

private enum class DemoPillMode {
    Idle,
    Recording,
    Processing
}

@Composable
fun WelcomeContent(
    isCurrentPage: Boolean = true,
    onNext: () -> Unit
) {
    AdaptiveContentContainer {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(top = 6.dp, bottom = 14.dp)
            ) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.welcome_headline),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            OnboardingPhoneShowcase(
                isActive = isCurrentPage,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )

            Spacer(modifier = Modifier.height(14.dp))

            Button(
                onClick = onNext,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
            ) {
                Text(stringResource(R.string.welcome_next))
                Spacer(modifier = Modifier.width(8.dp))
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
            }
        }
    }
}

@Composable
private fun OnboardingPhoneShowcase(
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    val reducedMotion = rememberReducedMotion()
    val isDark = isSystemInDarkTheme()

    val contactName = "David Miller"
    val contactRole = "Product Manager"
    val incomingMsg = "Hi, can you share an update on the Q3 report and confirm your contact email?"
    val s1RawMarked = "|sory| for the |delai|, i am |finalzing| the |repot| and will send it shortly"
    val s1Fixed = "Sorry for the delay, I am finalizing the report and will send it shortly."
    val s2Prompt = " My email is ..email"
    val s2Expanded = " My email is alex.chen@company.com."
    val s3Spoken = "I have also uploaded the updated revenue breakdown and summary slides to the shared folder so the team can review everything before tomorrow's call."

    val primaryColor = MaterialTheme.colorScheme.primary
    val errorColor = MaterialTheme.colorScheme.error
    val onSurface = MaterialTheme.colorScheme.onSurface

    val completeDemoMessage = "$s1Fixed$s2Expanded\n\n$s3Spoken"

    var composeDisplay by remember(reducedMotion, completeDemoMessage) {
        mutableStateOf(
            if (reducedMotion) AnnotatedString("") else buildMistypedDraftText(s1RawMarked, "", false, null, primaryColor, errorColor)
        )
    }
    var showCursor by remember { mutableStateOf(false) }
    var showLoadingOverlay by remember { mutableStateOf(false) }
    var pillMode by remember { mutableStateOf(DemoPillMode.Idle) }
    var isInputFocused by remember { mutableStateOf(!reducedMotion) }
    var isSendReady by remember { mutableStateOf(!reducedMotion) }
    var isSendPressed by remember { mutableStateOf(false) }
    var sentMessage by remember(reducedMotion, completeDemoMessage) {
        mutableStateOf<String?>(if (reducedMotion) completeDemoMessage else null)
    }

    val composeScrollState = rememberScrollState()
    val chatScrollState = rememberScrollState()

    LaunchedEffect(composeDisplay) {
        composeScrollState.scrollTo(composeScrollState.maxValue)
    }

    LaunchedEffect(sentMessage) {
        if (sentMessage != null) {
            chatScrollState.scrollTo(chatScrollState.maxValue)
        }
    }

    LaunchedEffect(isActive, reducedMotion, s1RawMarked, s1Fixed, s2Prompt, s2Expanded, s3Spoken) {
        if (reducedMotion) {
            showLoadingOverlay = false
            pillMode = DemoPillMode.Idle
            isInputFocused = false
            isSendReady = false
            composeDisplay = AnnotatedString("")
            sentMessage = completeDemoMessage
            return@LaunchedEffect
        }
        if (!isActive) return@LaunchedEffect

        val s1Trigger = " .g"
        while (true) {
            // Initial resting state (> 3s): mistyped draft already visible with red spellcheck lines
            showLoadingOverlay = false
            sentMessage = null
            isSendReady = true
            isSendPressed = false
            isInputFocused = true
            pillMode = DemoPillMode.Idle
            showCursor = true
            composeDisplay = buildMistypedDraftText(s1RawMarked, "", showCursor = true, tokenHighlight = null, primaryColor = primaryColor, errorColor = errorColor)
            delay(3400L)

            // Part 1: Type .g AI trigger at end of mistyped draft
            for (i in 1..s1Trigger.length) {
                val suffix = s1Trigger.substring(0, i)
                val tok = if (suffix.endsWith(".g")) ".g" else null
                composeDisplay = buildMistypedDraftText(s1RawMarked, suffix, showCursor = true, tokenHighlight = tok, primaryColor = primaryColor, errorColor = errorColor)
                delay(110L)
            }
            delay(380L)

            // Floating loading circle in bottom portion while draft remains in box
            showLoadingOverlay = true
            delay(950L)

            showLoadingOverlay = false
            composeDisplay = buildAnnotatedComposeText(s1Fixed, showCursor = true, tokenHighlight = null, primaryColor = primaryColor)
            delay(650L)

            // Part 2: Type ..email snippet
            for (i in 1..s2Prompt.length) {
                val current = s1Fixed + s2Prompt.substring(0, i)
                val tok = if (current.endsWith("..email")) "..email" else null
                composeDisplay = buildAnnotatedComposeText(current, showCursor = true, tokenHighlight = tok, primaryColor = primaryColor)
                delay(45L)
            }
            delay(360L)

            // Instant snippet expansion (no loading)
            val baseAfterSnippet = s1Fixed + s2Expanded
            composeDisplay = buildAnnotatedComposeText(baseAfterSnippet, showCursor = true, tokenHighlight = null, primaryColor = primaryColor)
            delay(550L)

            // Press Enter twice -> fixed-height box scrolls first paragraph upward out of sight
            composeDisplay = buildAnnotatedComposeText("$baseAfterSnippet\n", showCursor = true, tokenHighlight = null, primaryColor = primaryColor)
            delay(240L)

            val baseWithNewline = "$baseAfterSnippet\n\n"
            composeDisplay = buildAnnotatedComposeText(baseWithNewline, showCursor = true, tokenHighlight = null, primaryColor = primaryColor)
            delay(420L)

            // Part 3: Realistic Rec flow (recording -> processing spinner -> idle -> insert text)
            pillMode = DemoPillMode.Recording
            delay(1400L)

            pillMode = DemoPillMode.Processing
            delay(950L)

            pillMode = DemoPillMode.Idle
            val finalMsg = "$baseWithNewline$s3Spoken"
            showCursor = false
            composeDisplay = buildAnnotatedComposeText(finalMsg, showCursor = false, tokenHighlight = null, primaryColor = primaryColor)
            delay(900L)

            // Part 4: Send completed message bubble & hold before looping
            isSendPressed = true
            delay(150L)
            isSendReady = false
            isSendPressed = false
            isInputFocused = false
            composeDisplay = AnnotatedString("")
            sentMessage = finalMsg
            delay(3000L)
        }
    }

    val screenBackground = if (isDark) Color(0xFF16181D) else MaterialTheme.colorScheme.surfaceContainerLowest

    // Open-bottom phone bezel spanning down to the CTA button
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
        color = Color(0xFF1C1E24),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 10.dp, end = 10.dp, top = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top chassis speaker slit
            Box(
                modifier = Modifier
                    .width(46.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF383B44))
            )
            Spacer(modifier = Modifier.height(6.dp))

            // Inner phone screen (open bottom)
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = screenBackground
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        // Phone status bar with front camera punch-hole
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = "9:41",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = onSurface,
                                modifier = Modifier.align(Alignment.CenterStart)
                            )
                            Box(
                                modifier = Modifier
                                    .size(13.dp)
                                    .align(Alignment.Center)
                                    .clip(CircleShape)
                                    .background(Color(0xFF14161B))
                                    .border(2.dp, Color(0xFF2A2D35), CircleShape)
                            )
                            Row(
                                modifier = Modifier.align(Alignment.CenterEnd),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Wifi,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(13.dp)
                                )
                                Icon(
                                    imageVector = Icons.Default.BatteryFull,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }

                        // Messaging chat header bar
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primaryContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "DM",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                                Column {
                                    Text(
                                        text = contactName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = onSurface
                                    )
                                    Text(
                                        text = contactRole,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        // Chat thread + Compose bar
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 14.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .verticalScroll(chatScrollState),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(18.dp, 18.dp, 18.dp, 6.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.widthIn(max = 260.dp)
                                ) {
                                    Text(
                                        text = incomingMsg,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontSize = 13.sp,
                                        lineHeight = 18.sp,
                                        color = onSurface,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                                    )
                                }

                                AnimatedVisibility(
                                    visible = sentMessage != null,
                                    enter = fadeIn(tween(200)) + slideInVertically(tween(200)) { it / 4 },
                                    exit = fadeOut(tween(150)),
                                    modifier = Modifier.align(Alignment.End)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(18.dp, 18.dp, 6.dp, 18.dp),
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.widthIn(max = 270.dp)
                                    ) {
                                        Text(
                                            text = sentMessage.orEmpty(),
                                            style = MaterialTheme.typography.bodySmall,
                                            fontSize = 13.sp,
                                            lineHeight = 18.sp,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.CenterEnd
                                ) {
                                    MockFloatingVoicePill(mode = pillMode)
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(74.dp),
                                        shape = RoundedCornerShape(20.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        border = BorderStroke(
                                            width = 1.dp,
                                            color = if (isInputFocused) primaryColor else MaterialTheme.colorScheme.outlineVariant
                                        )
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .verticalScroll(composeScrollState)
                                                .padding(horizontal = 13.dp, vertical = 10.dp)
                                        ) {
                                            Text(
                                                text = composeDisplay,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontSize = 13.sp,
                                                lineHeight = 18.sp,
                                                color = onSurface
                                            )
                                        }
                                    }

                                    val sendBg by animateColorAsState(
                                        targetValue = if (isSendReady) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHighest
                                        },
                                        label = "MockSendBg"
                                    )
                                    val sendTint = if (isSendReady) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .scale(if (isSendPressed) 0.9f else 1f)
                                            .clip(CircleShape)
                                            .background(sendBg),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ArrowUpward,
                                            contentDescription = null,
                                            tint = sendTint,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Bottom-portion floating loading circle overlay matching OverlayManager.showLoading
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 112.dp)
                    ) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = showLoadingOverlay,
                            enter = fadeIn(tween(150)) + scaleIn(tween(150), initialScale = 0.9f),
                            exit = fadeOut(tween(150)) + scaleOut(tween(150), targetScale = 0.9f)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = Color(0xE0282A2F),
                                border = BorderStroke(1.dp, Color(0x738E9099)),
                                shadowElevation = 6.dp
                            ) {
                                Box(modifier = Modifier.padding(13.dp)) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        strokeWidth = 2.5.dp,
                                        color = Color(0xFFAAC7FF)
                                    )
                                }
                            }
                        }
                    }

                    // Soft bottom fade blending the open phone edge into the welcome background
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(16.dp)
                            .align(Alignment.BottomCenter)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        MaterialTheme.colorScheme.background
                                    )
                                )
                            )
                    )
                }
            }
        }
    }
}

@Composable
private fun MockFloatingVoicePill(mode: DemoPillMode) {
    val isGlowing = mode == DemoPillMode.Recording
    val containerBg = if (isGlowing) Color(0xF02E3342) else Color(0xE62B2930)
    val borderColor = if (isGlowing) Color(0xFFAAC7FF) else Color(0x8C79747E)
    val borderWidth = if (isGlowing) 2.dp else 1.5.dp

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = containerBg,
        border = BorderStroke(borderWidth, borderColor),
        shadowElevation = if (isGlowing) 8.dp else 4.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = "⋮",
                color = if (isGlowing) Color(0xFFAAC7FF) else Color(0xFFCAC4D0),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 2.dp)
            )

            when (mode) {
                DemoPillMode.Idle -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xEB4A4458)
                    ) {
                        Text(
                            text = stringResource(R.string.voice_pill_live),
                            color = Color(0xFFE8DEF8),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xF2AAC7FF)
                    ) {
                        Text(
                            text = stringResource(R.string.voice_pill_rec),
                            color = Color(0xFF0A305F),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                DemoPillMode.Recording -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xEB93000A)
                    ) {
                        Text(
                            text = stringResource(R.string.voice_pill_cancel),
                            color = Color(0xFFFFDAD6),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xF2AAC7FF)
                    ) {
                        Text(
                            text = stringResource(R.string.voice_pill_confirm),
                            color = Color(0xFF0A305F),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                        )
                    }
                }
                DemoPillMode.Processing -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xEB93000A)
                    ) {
                        Text(
                            text = stringResource(R.string.voice_pill_cancel),
                            color = Color(0xFFFFDAD6),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xEB4A4458)
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 2.dp,
                                color = Color(0xFFE8DEF8)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun buildMistypedDraftText(
    markedRaw: String,
    suffix: String,
    showCursor: Boolean,
    tokenHighlight: String?,
    primaryColor: Color,
    errorColor: Color
): AnnotatedString = buildAnnotatedString {
    val parts = markedRaw.split('|')
    parts.forEachIndexed { idx, segment ->
        if (idx % 2 == 1) {
            withStyle(
                SpanStyle(
                    color = errorColor,
                    textDecoration = TextDecoration.Underline
                )
            ) {
                append(segment)
            }
        } else {
            append(segment)
        }
    }
    if (suffix.isNotEmpty()) {
        if (tokenHighlight != null && suffix.endsWith(tokenHighlight)) {
            append(suffix.substring(0, suffix.length - tokenHighlight.length))
            withStyle(SpanStyle(color = primaryColor, fontWeight = FontWeight.Bold)) {
                append(tokenHighlight)
            }
        } else {
            append(suffix)
        }
    }
    if (showCursor) {
        withStyle(SpanStyle(color = primaryColor, fontWeight = FontWeight.Bold)) {
            append("|")
        }
    }
}

private fun buildAnnotatedComposeText(
    text: String,
    showCursor: Boolean,
    tokenHighlight: String?,
    primaryColor: Color
): AnnotatedString = buildAnnotatedString {
    if (tokenHighlight != null && text.endsWith(tokenHighlight)) {
        append(text.substring(0, text.length - tokenHighlight.length))
        withStyle(SpanStyle(color = primaryColor, fontWeight = FontWeight.Bold)) {
            append(tokenHighlight)
        }
    } else {
        append(text)
    }
    if (showCursor) {
        withStyle(SpanStyle(color = primaryColor, fontWeight = FontWeight.Bold)) {
            append("|")
        }
    }
}
