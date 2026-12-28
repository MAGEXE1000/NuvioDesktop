package com.nuvio.app.features.p2p

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.player_torrent_stats
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

private val P2pGlassBgBrush = Brush.verticalGradient(
    0.0f to Color(0xEB1D202A),
    0.45f to Color(0xF013151C),
    1.0f to Color(0xF50C0E14),
)

private val P2pSpecularBorderBrush = Brush.verticalGradient(
    0.0f to Color.White.copy(alpha = 0.24f),
    0.35f to Color.White.copy(alpha = 0.10f),
    1.0f to Color.White.copy(alpha = 0.05f),
)

@Composable
fun P2pStatsOverlay(
    visible: Boolean,
    downloadSpeed: Long,
    uploadSpeed: Long,
    peers: Int,
    seeds: Int,
    totalProgress: Float,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(140)),
        modifier = modifier,
    ) {
        val pulseTransition = rememberInfiniteTransition(label = "p2pLivePulse")
        val dotAlpha by pulseTransition.animateFloat(
            initialValue = 0.52f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "p2pLiveDotAlpha",
        )
        val cardShape = RoundedCornerShape(12.dp)
        Surface(
            shape = cardShape,
            color = Color.Transparent,
            shadowElevation = 10.dp,
        ) {
            Column(
                modifier = Modifier
                    .clip(cardShape)
                    .background(P2pGlassBgBrush)
                    .border(BorderStroke(1.dp, P2pSpecularBorderBrush), cardShape)
                    .padding(horizontal = 13.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF4ADE80).copy(alpha = dotAlpha)),
                        )
                        Text(
                            text = "P2P",
                            color = Color(0xFF4ADE80),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.4.sp,
                        )
                    }
                    Text(
                        text = "↓ ${formatP2pSpeed(downloadSpeed)}",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                    Text(
                        text = "↑ ${formatP2pSpeed(uploadSpeed)}",
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
                Text(
                    text = stringResource(
                        Res.string.player_torrent_stats,
                        peers,
                        seeds,
                        (totalProgress * 100).toInt(),
                    ),
                    color = Color.White.copy(alpha = 0.64f),
                    fontSize = 10.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

@Composable
fun P2pLoadingStatus(
    message: String?,
    progress: Float?,
    modifier: Modifier = Modifier,
    visible: Boolean = message != null || progress != null,
) {
    if (!visible) return

    val displayMessage = message?.replace("Seeking...", "Seeking…")?.trim().orEmpty()
    val isSeekingStatus = displayMessage.startsWith("Seeking", ignoreCase = true)
    val meaningfulProgress = progress?.takeIf { !isSeekingStatus && it > 0.02f }?.coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = meaningfulProgress ?: 0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "p2pBufferProgress",
    )
    val pillShape = RoundedCornerShape(if (meaningfulProgress != null) 14.dp else 999.dp)

    Column(
        modifier = modifier
            .padding(horizontal = 24.dp)
            .widthIn(max = 360.dp)
            .clip(pillShape)
            .background(Color.Black.copy(alpha = 0.58f))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CircularProgressIndicator(
                color = Color.White.copy(alpha = 0.90f),
                trackColor = Color.White.copy(alpha = 0.20f),
                strokeWidth = 2.dp,
                modifier = Modifier.size(14.dp),
            )
            if (displayMessage.isNotEmpty()) {
                Text(
                    text = displayMessage,
                    color = Color.White.copy(alpha = 0.90f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (meaningfulProgress != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White.copy(alpha = 0.16f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(animatedProgress)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.White.copy(alpha = 0.86f)),
                )
            }
        }
    }
}
