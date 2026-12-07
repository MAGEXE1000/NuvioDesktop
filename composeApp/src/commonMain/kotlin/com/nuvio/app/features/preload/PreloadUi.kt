package com.nuvio.app.features.preload

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioActionLabel
import com.nuvio.app.core.ui.NuvioProgressBar
import com.nuvio.app.core.ui.NuvioSectionLabel
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioTypeScale
import com.nuvio.app.features.streams.StreamItem
import kotlin.math.roundToInt

@Composable
internal fun PreloadTargetPickerDialog(
    title: String,
    episodeLabel: String?,
    stream: StreamItem,
    existingItem: PreloadItem?,
    onSelectTarget: (targetPercent: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val estimatedSizeBytes = remember(stream, existingItem) {
        existingItem?.totalBytes?.takeIf { it > 0L } ?: estimateStreamSizeBytes(stream)
    }
    val qualityBadge = remember(stream) { extractPreloadQualityBadge(stream) }
    val isTorrent = remember(stream) { stream.playableDirectUrl == null && !stream.p2pInfoHash.isNullOrBlank() }
    val defaultPreset = remember(existingItem) {
        when {
            existingItem == null -> PreloadTargetPreset.Quick25
            existingItem.targetPercent < 50 -> PreloadTargetPreset.Half50
            else -> PreloadTargetPreset.Full100
        }
    }
    var selectedPreset by remember(stream, existingItem) { mutableStateOf(defaultPreset) }

    DialogSurface(
        onDismissRequest = onDismiss,
        title = "Preload for Smooth Playback",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = listOfNotNull(title.takeIf { it.isNotBlank() }, episodeLabel).joinToString(" • "),
                    style = MaterialTheme.typography.titleSmall,
                    color = tokens.colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (qualityBadge != null) {
                        PreloadMetaPill(
                            text = qualityBadge,
                            containerColor = tokens.colors.accent.copy(alpha = 0.18f),
                            contentColor = tokens.colors.accent,
                        )
                    }
                    PreloadMetaPill(
                        text = if (isTorrent) "P2P Torrent" else "Direct Stream",
                        containerColor = tokens.colors.surfaceElevated,
                        contentColor = tokens.colors.textSecondary,
                    )
                    if (estimatedSizeBytes != null && estimatedSizeBytes > 0L) {
                        PreloadMetaPill(
                            text = formatPreloadBytes(estimatedSizeBytes),
                            containerColor = tokens.colors.surfaceElevated,
                            contentColor = tokens.colors.textSecondary,
                        )
                    }
                }
                if (existingItem != null) {
                    val cachedText = if (existingItem.downloadedBytes > 0L) {
                        " (${formatPreloadBytes(existingItem.downloadedBytes)} cached)"
                    } else {
                        ""
                    }
                    Text(
                        text = "Currently set to ${existingItem.targetPercent}%$cachedText",
                        style = MaterialTheme.nuvioTypeScale.bodySm,
                        color = tokens.colors.accent,
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PreloadTargetPreset.entries.forEach { preset ->
                    val targetBytes = remember(estimatedSizeBytes, preset) {
                        computePreloadTargetBytes(estimatedSizeBytes, preset.targetPercent)
                    }
                    val sizeHint = when {
                        targetBytes != null && estimatedSizeBytes != null ->
                            if (preset == PreloadTargetPreset.Full100) {
                                formatPreloadBytes(targetBytes)
                            } else {
                                "~${formatPreloadBytes(targetBytes)}"
                            }
                        targetBytes != null -> "~${formatPreloadBytes(targetBytes)}"
                        else -> "Full file"
                    }
                    PreloadPresetOptionCard(
                        preset = preset,
                        sizeHint = sizeHint,
                        selected = selectedPreset == preset,
                        onClick = { selectedPreset = preset },
                    )
                }
            }

            DialogButtons {
                DialogButton(
                    text = "Cancel",
                    style = DialogButtonStyle.Secondary,
                    onClick = onDismiss,
                )
                DialogButton(
                    text = if (existingItem != null && selectedPreset.targetPercent > existingItem.targetPercent) {
                        "Preload to ${selectedPreset.shortLabel}"
                    } else {
                        "Start Preload"
                    },
                    style = DialogButtonStyle.Primary,
                    onClick = { onSelectTarget(selectedPreset.targetPercent) },
                )
            }
        }
    }
}

@Composable
private fun PreloadPresetOptionCard(
    preset: PreloadTargetPreset,
    sizeHint: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val shape = RoundedCornerShape(NuvioTokens.Radius.lg)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val icon = when (preset) {
        PreloadTargetPreset.Quick25 -> Icons.Rounded.Bolt
        PreloadTargetPreset.Half50 -> Icons.Rounded.DownloadForOffline
        PreloadTargetPreset.Full100 -> Icons.Rounded.OfflinePin
    }
    val containerColor = when {
        selected -> tokens.colors.accent.copy(alpha = 0.16f)
        isHovered -> tokens.colors.surfaceElevated
        else -> tokens.colors.surfaceCard
    }
    val borderColor = when {
        selected -> tokens.colors.accent.copy(alpha = 0.72f)
        isHovered -> tokens.colors.borderStrong
        else -> tokens.colors.borderSubtle
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(containerColor)
            .border(width = 1.dp, color = borderColor, shape = shape)
            .hoverable(interactionSource)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    if (selected) tokens.colors.accent.copy(alpha = 0.24f) else tokens.colors.surfaceElevated,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) tokens.colors.accent else tokens.colors.textSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = preset.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = tokens.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = preset.description,
                style = MaterialTheme.nuvioTypeScale.bodySm,
                color = tokens.colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = sizeHint,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) tokens.colors.accent else tokens.colors.textSecondary,
            maxLines = 1,
        )
    }
}

@Composable
internal fun StreamCardPreloadAction(
    preloadItem: PreloadItem?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(999.dp)

    if (preloadItem == null) {
        Box(
            modifier = modifier
                .size(34.dp)
                .clip(shape)
                .background(
                    if (isHovered) {
                        tokens.colors.accent.copy(alpha = 0.20f)
                    } else {
                        Color.White.copy(alpha = 0.06f)
                    },
                )
                .border(
                    width = 1.dp,
                    color = if (isHovered) {
                        tokens.colors.accent.copy(alpha = 0.55f)
                    } else {
                        Color.White.copy(alpha = 0.10f)
                    },
                    shape = shape,
                )
                .hoverable(interactionSource)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.DownloadForOffline,
                contentDescription = "Preload for Smooth Playback",
                tint = if (isHovered) tokens.colors.accent else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        return
    }

    val (label, tint, container) = when (preloadItem.status) {
        PreloadStatus.Ready -> if (preloadItem.isFullyPreloaded) {
            Triple("Offline", tokens.colors.success, tokens.colors.success.copy(alpha = 0.18f))
        } else {
            Triple("${preloadItem.targetPercent}% Ready", tokens.colors.accent, tokens.colors.accent.copy(alpha = 0.18f))
        }
        PreloadStatus.Preloading -> {
            val pct = (preloadItem.progressTowardTargetFraction * 100f).roundToInt().coerceIn(0, 100)
            Triple("$pct%", tokens.colors.accent, tokens.colors.accent.copy(alpha = 0.18f))
        }
        PreloadStatus.Queued -> Triple("Queued", tokens.colors.textSecondary, Color.White.copy(alpha = 0.08f))
        PreloadStatus.Paused -> Triple("Paused", tokens.colors.textSecondary, Color.White.copy(alpha = 0.08f))
        PreloadStatus.Failed -> Triple("Retry", tokens.colors.danger, tokens.colors.danger.copy(alpha = 0.16f))
    }

    Row(
        modifier = modifier
            .clip(shape)
            .background(if (isHovered) tint.copy(alpha = 0.26f) else container)
            .border(width = 1.dp, color = tint.copy(alpha = 0.45f), shape = shape)
            .hoverable(interactionSource)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (preloadItem.status == PreloadStatus.Preloading) {
            CircularProgressIndicator(
                progress = { preloadItem.progressTowardTargetFraction.coerceAtLeast(0.08f) },
                modifier = Modifier.size(13.dp),
                color = tint,
                strokeWidth = 2.dp,
                trackColor = tint.copy(alpha = 0.22f),
            )
        } else {
            val icon = when (preloadItem.status) {
                PreloadStatus.Ready -> if (preloadItem.isFullyPreloaded) Icons.Rounded.OfflinePin else Icons.Rounded.Bolt
                PreloadStatus.Queued -> Icons.Rounded.Schedule
                PreloadStatus.Paused -> Icons.Rounded.Pause
                PreloadStatus.Failed -> Icons.Rounded.Refresh
                PreloadStatus.Preloading -> Icons.Rounded.Download
            }
            Icon(
                imageVector = icon,
                contentDescription = "Preload status: $label",
                tint = tint,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            color = tint,
            maxLines = 1,
        )
    }
}

internal fun LazyListScope.preloadedOfflineBufferSection(
    state: PreloadUiState,
    onPlay: ((PreloadItem) -> Unit)?,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onFinishTo100: (String) -> Unit,
    onRemove: (PreloadItem) -> Unit,
    onClearAll: (() -> Unit)? = null,
) {
    if (state.items.isEmpty()) return

    item(key = "preload_section_header") {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = NuvioTokens.Space.s8),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                NuvioSectionLabel(text = "PRELOADED / OFFLINE BUFFER")
                val countLabel = if (state.items.size == 1) "1 item" else "${state.items.size} items"
                val sizeLabel = if (state.totalCacheBytes > 0L) {
                    " • ${formatPreloadBytes(state.totalCacheBytes)} cached"
                } else {
                    ""
                }
                Text(
                    text = "$countLabel$sizeLabel",
                    style = MaterialTheme.nuvioTypeScale.bodySm,
                    color = MaterialTheme.nuvio.colors.textMuted,
                )
            }
            if (onClearAll != null && state.items.size >= 2) {
                NuvioActionLabel(
                    text = "Clear All",
                    onClick = onClearAll,
                )
            }
        }
    }

    items(items = state.items, key = { "preload_${it.id}" }) { item ->
        PreloadItemCard(
            item = item,
            onPlay = onPlay?.let { callback -> { callback(item) } },
            onPause = { onPause(item.id) },
            onResume = { onResume(item.id) },
            onFinishTo100 = { onFinishTo100(item.id) },
            onRemove = { onRemove(item) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PreloadItemCard(
    item: PreloadItem,
    onPlay: (() -> Unit)?,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onFinishTo100: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    val cardShape = RoundedCornerShape(NuvioTokens.Radius.lg)
    val animatedProgress by animateFloatAsState(
        targetValue = item.progressTowardTargetFraction,
        label = "preloadProgress_${item.id}",
    )
    val statusAccent = when (item.status) {
        PreloadStatus.Ready -> if (item.isFullyPreloaded) tokens.colors.success else tokens.colors.accent
        PreloadStatus.Preloading -> tokens.colors.accent
        PreloadStatus.Failed -> tokens.colors.danger
        PreloadStatus.Queued, PreloadStatus.Paused -> tokens.colors.textMuted
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = cardShape,
        color = tokens.colors.surfaceCard,
        border = BorderStroke(
            width = 1.dp,
            color = if (item.status == PreloadStatus.Preloading) {
                tokens.colors.accent.copy(alpha = 0.36f)
            } else {
                tokens.colors.borderSubtle
            },
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            PreloadArtworkThumb(item = item)

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = tokens.colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val epLabel = item.episodeLabel()
                    if (!epLabel.isNullOrBlank()) {
                        Text(
                            text = epLabel,
                            style = MaterialTheme.nuvioTypeScale.bodySm,
                            color = tokens.colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    item.qualityBadge?.let { badge ->
                        PreloadMetaPill(
                            text = badge,
                            containerColor = tokens.colors.accent.copy(alpha = 0.16f),
                            contentColor = tokens.colors.accent,
                        )
                    }
                    PreloadMetaPill(
                        text = if (item.sourceKind == PreloadSourceKind.P2P_TORRENT) "P2P" else "Direct",
                        containerColor = tokens.colors.surfaceElevated,
                        contentColor = tokens.colors.textSecondary,
                    )
                    val targetPillText = when {
                        item.isFullyPreloaded -> "100% Offline Ready"
                        item.status == PreloadStatus.Ready -> "${item.targetPercent}% Buffered"
                        else -> "Target ${item.targetPercent}%"
                    }
                    PreloadMetaPill(
                        text = targetPillText,
                        containerColor = statusAccent.copy(alpha = 0.16f),
                        contentColor = statusAccent,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    NuvioProgressBar(
                        progress = animatedProgress,
                        height = 5.dp,
                        trackColor = tokens.colors.borderSubtle,
                        fillColor = statusAccent,
                    )
                    Text(
                        text = preloadTelemetryText(item),
                        style = MaterialTheme.nuvioTypeScale.bodySm,
                        color = if (item.status == PreloadStatus.Failed) {
                            tokens.colors.danger
                        } else {
                            tokens.colors.textSecondary
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(modifier = Modifier.height(2.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (onPlay != null && item.canPlayNow) {
                        PreloadActionButton(
                            label = if (item.isFullyPreloaded && item.sourceKind == PreloadSourceKind.DIRECT_HTTP) {
                                "Play Offline"
                            } else {
                                "Play Now"
                            },
                            icon = Icons.Rounded.PlayArrow,
                            emphasized = true,
                            onClick = onPlay,
                        )
                    }

                    when (item.status) {
                        PreloadStatus.Preloading, PreloadStatus.Queued -> PreloadActionButton(
                            label = "Pause",
                            icon = Icons.Rounded.Pause,
                            onClick = onPause,
                        )
                        PreloadStatus.Paused -> PreloadActionButton(
                            label = "Resume",
                            icon = Icons.Rounded.Download,
                            onClick = onResume,
                        )
                        PreloadStatus.Failed -> PreloadActionButton(
                            label = "Retry",
                            icon = Icons.Rounded.Refresh,
                            onClick = onResume,
                        )
                        PreloadStatus.Ready -> Unit
                    }

                    if (item.canFinishTo100) {
                        PreloadActionButton(
                            label = "Finish to 100%",
                            icon = Icons.Rounded.OfflinePin,
                            onClick = onFinishTo100,
                        )
                    }

                    PreloadActionButton(
                        label = "Remove",
                        icon = Icons.Rounded.DeleteOutline,
                        destructive = true,
                        onClick = onRemove,
                    )
                }
            }
        }
    }
}

@Composable
private fun PreloadArtworkThumb(
    item: PreloadItem,
    modifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    val imageUrl = item.artworkUrl()
    val shape = RoundedCornerShape(10.dp)
    val thumbModifier = if (item.isEpisode) {
        modifier
            .width(104.dp)
            .aspectRatio(16f / 9f)
    } else {
        modifier
            .width(64.dp)
            .aspectRatio(2f / 3f)
    }

    Box(
        modifier = thumbModifier
            .clip(shape)
            .background(tokens.colors.surfaceElevated),
        contentAlignment = Alignment.Center,
    ) {
        if (imageUrl != null) {
            AsyncImage(
                model = imageUrl,
                contentDescription = item.title,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Movie,
                contentDescription = null,
                tint = tokens.colors.textMuted,
                modifier = Modifier.size(22.dp),
            )
        }
        if (item.status == PreloadStatus.Ready) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(2.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = if (item.isFullyPreloaded) tokens.colors.success else tokens.colors.accent,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@Composable
private fun PreloadMetaPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(containerColor)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            color = contentColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun PreloadActionButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    emphasized: Boolean = false,
    destructive: Boolean = false,
) {
    val tokens = MaterialTheme.nuvio
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(999.dp)
    val containerColor = when {
        emphasized -> if (isHovered) tokens.colors.accentStrong else tokens.colors.accent
        destructive -> if (isHovered) tokens.colors.danger.copy(alpha = 0.22f) else tokens.colors.surfaceElevated
        else -> if (isHovered) tokens.colors.borderStrong.copy(alpha = 0.35f) else tokens.colors.surfaceElevated
    }
    val contentColor = when {
        emphasized -> tokens.colors.onAccent
        destructive -> tokens.colors.danger
        else -> tokens.colors.textPrimary
    }

    Row(
        modifier = Modifier
            .clip(shape)
            .background(containerColor)
            .hoverable(interactionSource)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            maxLines = 1,
        )
    }
}

internal fun preloadTelemetryText(item: PreloadItem): String {
    val pctOfTarget = (item.progressTowardTargetFraction * 100f).roundToInt().coerceIn(0, 100)
    val targetBytes = item.effectiveTargetBytes
    val bytesPart = when {
        targetBytes != null && targetBytes > 0L ->
            "${formatPreloadBytes(item.downloadedBytes)} / ${formatPreloadBytes(targetBytes)}"
        item.downloadedBytes > 0L ->
            formatPreloadBytes(item.downloadedBytes)
        else -> null
    }
    return when (item.status) {
        PreloadStatus.Preloading -> buildList {
            add("$pctOfTarget% of ${item.targetPercent}% target")
            bytesPart?.let(::add)
            if (item.speedBytesPerSec > 0L) {
                add(formatPreloadSpeed(item.speedBytesPerSec))
            }
            if (item.sourceKind == PreloadSourceKind.P2P_TORRENT && (item.peers > 0 || item.seeds > 0)) {
                add("${item.peers} peers (${item.seeds} seeds)")
            }
        }.joinToString(" • ")

        PreloadStatus.Queued -> buildList {
            add("Queued")
            if (item.downloadedBytes > 0L && targetBytes != null) {
                add("${formatPreloadBytes(item.downloadedBytes)} / ${formatPreloadBytes(targetBytes)}")
            } else if (targetBytes != null) {
                add("Target ${formatPreloadBytes(targetBytes)}")
            }
        }.joinToString(" • ")

        PreloadStatus.Paused -> buildList {
            add("Paused ($pctOfTarget%)")
            bytesPart?.let(::add)
        }.joinToString(" • ")

        PreloadStatus.Ready -> buildList {
            if (item.isFullyPreloaded) {
                add("Ready offline")
                val cached = item.downloadedBytes.takeIf { it > 0L } ?: item.totalBytes
                cached?.let { add("${formatPreloadBytes(it)} cached") }
            } else {
                add("${item.targetPercent}% preloaded")
                if (item.totalBytes != null && item.totalBytes > 0L) {
                    add("${formatPreloadBytes(item.downloadedBytes)} / ${formatPreloadBytes(item.totalBytes)}")
                } else {
                    bytesPart?.let(::add)
                }
            }
        }.joinToString(" • ")

        PreloadStatus.Failed -> item.errorMessage?.takeIf { it.isNotBlank() } ?: "Preload failed"
    }
}
