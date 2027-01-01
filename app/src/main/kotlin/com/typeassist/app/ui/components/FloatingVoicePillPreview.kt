package com.typeassist.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.typeassist.app.R

/** Visual states for the non-interactive floating voice pill preview. */
enum class VoicePillPreviewMode {
    Idle,
    Recording,
    Processing
}

/** Compact floating voice pill preview matching the two-button live overlay HUD. */
@Composable
fun FloatingVoicePillPreview(mode: VoicePillPreviewMode) {
    val isGlowing = mode == VoicePillPreviewMode.Recording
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
                VoicePillPreviewMode.Idle -> {
                    PillTextChip(
                        text = stringResource(R.string.voice_pill_live),
                        containerColor = Color(0xEB4A4458),
                        contentColor = Color(0xFFE8DEF8)
                    )
                    PillTextChip(
                        text = stringResource(R.string.voice_pill_rec),
                        containerColor = Color(0xF2AAC7FF),
                        contentColor = Color(0xFF0A305F)
                    )
                }
                VoicePillPreviewMode.Recording -> {
                    PillTextChip(
                        text = stringResource(R.string.voice_pill_cancel),
                        containerColor = Color(0xEB93000A),
                        contentColor = Color(0xFFFFDAD6)
                    )
                    PillTextChip(
                        text = stringResource(R.string.voice_pill_confirm),
                        containerColor = Color(0xF2AAC7FF),
                        contentColor = Color(0xFF0A305F),
                        horizontalPadding = 16.dp
                    )
                }
                VoicePillPreviewMode.Processing -> {
                    PillTextChip(
                        text = stringResource(R.string.voice_pill_cancel),
                        containerColor = Color(0xEB93000A),
                        contentColor = Color(0xFFFFDAD6)
                    )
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

@Composable
private fun PillTextChip(
    text: String,
    containerColor: Color,
    contentColor: Color,
    horizontalPadding: Dp = 10.dp
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = containerColor
    ) {
        Text(
            text = text,
            color = contentColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = horizontalPadding, vertical = 4.dp)
        )
    }
}
