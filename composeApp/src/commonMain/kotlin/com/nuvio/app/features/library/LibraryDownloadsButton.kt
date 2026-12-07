package com.nuvio.app.features.library

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.accentBrush
import com.nuvio.app.core.ui.gradientMask
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.themePalette
import com.nuvio.app.features.downloads.DownloadStatus
import com.nuvio.app.features.downloads.DownloadsRepository
import com.nuvio.app.features.preload.DesktopPreloadManagerRegistry
import com.nuvio.app.features.preload.PreloadUiState
import com.nuvio.app.isDesktop
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_settings_root_downloads_title
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun LibraryDownloadsButton(onClick: () -> Unit) {
    val downloads by remember {
        DownloadsRepository.ensureLoaded()
        DownloadsRepository.uiState
    }.collectAsStateWithLifecycle()
    val hasUnseenCompleted by DownloadsRepository.hasUnseenCompleted.collectAsStateWithLifecycle()
    val preloadController = remember { DesktopPreloadManagerRegistry.current }
    val preloadState by if (preloadController != null) {
        remember(preloadController) {
            preloadController.ensureLoaded()
            preloadController.uiState
        }.collectAsStateWithLifecycle()
    } else {
        remember { mutableStateOf(PreloadUiState()) }
    }

    val isTransferActive = downloads.items.any { it.status == DownloadStatus.Downloading } ||
        preloadState.hasActiveOrQueued
    val hasHighlightedReady = hasUnseenCompleted || preloadState.readyCount > 0

    if (isDesktop && preloadController != null) {
        val tokens = MaterialTheme.nuvio
        val interactionSource = remember { MutableInteractionSource() }
        val isHovered by interactionSource.collectIsHoveredAsState()
        val shape = RoundedCornerShape(999.dp)
        val totalItems = downloads.items.size + preloadState.items.size
        val label = when {
            preloadState.hasActiveOrQueued -> "Preloading (${preloadState.items.size})"
            totalItems > 0 -> "Offline ($totalItems)"
            else -> "Offline Buffer"
        }
        Row(
            modifier = Modifier
                .clip(shape)
                .background(
                    when {
                        isTransferActive || hasHighlightedReady ->
                            tokens.colors.accent.copy(alpha = if (isHovered) 0.24f else 0.16f)
                        isHovered -> tokens.colors.surfaceElevated
                        else -> tokens.colors.surfaceCard
                    },
                )
                .border(
                    width = 1.dp,
                    color = if (isTransferActive || hasHighlightedReady) {
                        tokens.colors.accent.copy(alpha = 0.45f)
                    } else {
                        tokens.colors.borderSubtle
                    },
                    shape = shape,
                )
                .hoverable(interactionSource)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                isTransferActive -> FlowingDownloadIcon(modifier = Modifier.size(18.dp))
                hasHighlightedReady -> DownloadIcon(
                    modifier = Modifier
                        .size(18.dp)
                        .gradientMask(MaterialTheme.themePalette.accentBrush()),
                    tint = Color.White,
                )
                else -> DownloadIcon(
                    modifier = Modifier.size(18.dp),
                    tint = tokens.colors.textSecondary,
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (isTransferActive || hasHighlightedReady) {
                    tokens.colors.accent
                } else {
                    tokens.colors.textPrimary
                },
                maxLines = 1,
            )
        }
        return
    }

    IconButton(onClick = onClick) {
        when {
            isTransferActive -> FlowingDownloadIcon()
            hasHighlightedReady -> DownloadIcon(
                modifier = Modifier.gradientMask(MaterialTheme.themePalette.accentBrush()),
                tint = Color.White,
            )
            else -> DownloadIcon(tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun FlowingDownloadIcon(modifier: Modifier = Modifier) {
    val palette = MaterialTheme.themePalette
    val dimAlpha = MaterialTheme.nuvio.opacity.overlayLight
    val colors = palette.accentGradient.takeIf { it.size >= 2 }
        ?: listOf(palette.secondary, palette.secondary.copy(alpha = dimAlpha))
    val phase by rememberInfiniteTransition(label = "downloadsFlow").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 1600, easing = LinearEasing)),
        label = "downloadsFlowPhase",
    )
    DownloadIcon(
        modifier = modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val offset = phase * size.height * 2f
                drawRect(
                    brush = Brush.linearGradient(
                        colors = colors,
                        start = Offset(0f, offset),
                        end = Offset(0f, offset + size.height),
                        tileMode = TileMode.Mirror,
                    ),
                    blendMode = BlendMode.SrcIn,
                )
            },
        tint = Color.White,
    )
}

@Composable
private fun DownloadIcon(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Icon(
        imageVector = Icons.Rounded.Download,
        contentDescription = stringResource(Res.string.compose_settings_root_downloads_title),
        modifier = modifier,
        tint = tint,
    )
}
