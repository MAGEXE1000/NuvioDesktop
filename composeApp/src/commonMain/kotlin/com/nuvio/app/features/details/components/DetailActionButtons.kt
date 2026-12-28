package com.nuvio.app.features.details.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.controller.rememberIsControllerNavigationActive
import com.nuvio.app.core.ui.AppIconResource
import com.nuvio.app.core.ui.appIconPainter
import com.nuvio.app.core.ui.nuvioFocusBorder
import com.nuvio.app.core.ui.secondaryClick
import com.nuvio.app.core.ui.backdropControlColor
import com.nuvio.app.isDesktop
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_play
import nuvio.composeapp.generated.resources.details_actions_menu_label
import nuvio.composeapp.generated.resources.hero_add_to_library
import nuvio.composeapp.generated.resources.hero_mark_unwatched
import nuvio.composeapp.generated.resources.hero_mark_watched
import nuvio.composeapp.generated.resources.hero_remove_from_library
import nuvio.composeapp.generated.resources.playback_unavailable
import nuvio.composeapp.generated.resources.random_episode_title
import nuvio.composeapp.generated.resources.shuffle_stop
import org.jetbrains.compose.resources.stringResource

data class DetailSecondaryAction(
    val label: String,
    val icon: ImageVector,
    val isActive: Boolean = false,
    val onClick: () -> Unit = {},
    val onLongClick: (() -> Unit)? = null,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DetailActionButtons(
    modifier: Modifier = Modifier,
    playLabel: String = stringResource(Res.string.action_play),
    playEnabled: Boolean = true,
    pinnedAction: DetailSecondaryAction? = null,
    secondaryActions: List<DetailSecondaryAction> = emptyList(),
    actionsMenuLabel: String = stringResource(Res.string.details_actions_menu_label),
    isTablet: Boolean = false,
    accentColor: Color? = null,
    glowColor: Color? = null,
    onPlayClick: () -> Unit = {},
    onPlayLongClick: (() -> Unit)? = null,
) {
    val playPainter = appIconPainter(AppIconResource.PlayerPlay)
    val buttonHeight = if (isTablet) 56.dp else 52.dp
    val iconButtonSize = buttonHeight
    val playShape = RoundedCornerShape(40.dp)
    val hapticFeedback = LocalHapticFeedback.current
    var actionsExpanded by remember { mutableStateOf(false) }
    val menuProgress by animateFloatAsState(
        targetValue = if (actionsExpanded) 1f else 0f,
        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
        label = "detail_action_menu_progress",
    )
    val hasSecondaryActions = secondaryActions.isNotEmpty()
    val playInteraction = remember { MutableInteractionSource() }
    val playHovered by playInteraction.collectIsHoveredAsState()
    val playPressed by playInteraction.collectIsPressedAsState()
    var playPulseNonce by remember { mutableIntStateOf(0) }
    val playClickFlash = remember { Animatable(0f) }

    LaunchedEffect(playPulseNonce) {
        if (playPulseNonce > 0) {
            playClickFlash.snapTo(1f)
            playClickFlash.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
            )
        }
    }

    val playScale by animateFloatAsState(
        targetValue = when {
            !playEnabled -> 1f
            playPressed -> 0.96f
            playHovered && isDesktop -> 1.018f
            else -> 1f
        },
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "detail_play_scale",
    )
    val playHoverGlow = animateFloatAsState(
        targetValue = when {
            !playEnabled -> 0f
            playPressed -> 0.85f
            playHovered && isDesktop -> 1f
            else -> 0f
        },
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "detail_play_hover_glow",
    )
    val adaptiveBloomColor = glowColor ?: accentColor
    val hasAdaptiveBloom = adaptiveBloomColor != null

    Box(
        modifier = modifier
            .widthIn(max = if (isTablet) 520.dp else 420.dp)
            .fillMaxWidth()
            .height(buttonHeight),
    ) {
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(buttonHeight)
                    .drawWithCache {
                        val bloomCenter = Offset(size.width * 0.5f, size.height * 0.52f)
                        val verticalRadius = (size.height * 1.32f).coerceAtLeast(1f)
                        // Strictly bound horizontal spread inside the pill's own width so
                        // diffused light never bleeds into the gap or adjacent sibling buttons.
                        val maxHorizontalHalf = (size.width * 0.48f).coerceAtLeast(1f)
                        val bloomScaleX = (maxHorizontalHalf / verticalRadius).coerceAtLeast(0.1f)
                        val bloomBrush = adaptiveBloomColor?.let { tint ->
                            val pureTint = tint.copy(alpha = 1f)
                            Brush.radialGradient(
                                colorStops = arrayOf(
                                    0.00f to pureTint,
                                    0.36f to pureTint.copy(alpha = 0.50f),
                                    0.62f to pureTint.copy(alpha = 0.22f),
                                    0.82f to pureTint.copy(alpha = 0.05f),
                                    1.00f to Color.Transparent,
                                ),
                                center = bloomCenter,
                                radius = verticalRadius,
                            )
                        }
                        onDrawBehind {
                            if (playEnabled && hasAdaptiveBloom && bloomBrush != null) {
                                val hoverT = playHoverGlow.value
                                val flashT = playClickFlash.value
                                val peakAlpha = (0.09f + 0.05f * hoverT + 0.03f * flashT)
                                    .coerceIn(0f, 0.16f)
                                if (peakAlpha > 0.005f) {
                                    withTransform({
                                        scale(scaleX = bloomScaleX, scaleY = 1f, pivot = bloomCenter)
                                    }) {
                                        drawCircle(
                                            brush = bloomBrush,
                                            radius = verticalRadius,
                                            center = bloomCenter,
                                            alpha = peakAlpha,
                                        )
                                    }
                                }
                            }
                        }
                    },
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(buttonHeight)
                        .graphicsLayer {
                            scaleX = playScale
                            scaleY = playScale
                        }
                        .nuvioFocusBorder(playShape),
                    shape = playShape,
                    color = if (playEnabled) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = if (playEnabled) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .drawWithCache {
                                val topSheenBrush = Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.00f to Color.White.copy(alpha = 0.20f),
                                        0.24f to Color.Transparent,
                                    ),
                                )
                                val bottomGroundBrush = Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.76f to Color.Transparent,
                                        1.00f to Color.Black.copy(alpha = 0.055f),
                                    ),
                                )
                                onDrawBehind {
                                    if (playEnabled) {
                                        val hoverT = playHoverGlow.value
                                        val flashT = playClickFlash.value
                                        val sheenAlpha = (0.65f + 0.35f * hoverT + 0.25f * flashT)
                                            .coerceIn(0f, 1f)
                                        val groundAlpha = (1f - 0.35f * hoverT).coerceIn(0f, 1f)
                                        drawRect(brush = topSheenBrush, alpha = sheenAlpha)
                                        drawRect(brush = bottomGroundBrush, alpha = groundAlpha)
                                    }
                                }
                            }
                            .hoverable(playInteraction)
                            .combinedClickable(
                                enabled = playEnabled,
                                interactionSource = playInteraction,
                                indication = null,
                                onClick = {
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                    playPulseNonce += 1
                                    onPlayClick()
                                },
                                onLongClick = onPlayLongClick,
                                role = Role.Button,
                            )
                            .secondaryClick(onPlayLongClick)
                            .height(buttonHeight),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painter = playPainter,
                            contentDescription = null,
                            modifier = Modifier.size(if (isTablet) 20.dp else 18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = playLabel,
                            style = if (isTablet) {
                                MaterialTheme.typography.titleMedium
                            } else {
                                MaterialTheme.typography.titleSmall
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (pinnedAction != null) {
                Spacer(modifier = Modifier.width(12.dp))
                DetailIconAction(
                    label = pinnedAction.label,
                    icon = pinnedAction.icon,
                    active = pinnedAction.isActive,
                    progress = 1f,
                    size = iconButtonSize,
                    onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        pinnedAction.onClick()
                    },
                )
            }

            if (hasSecondaryActions) {
                Spacer(modifier = Modifier.width(12.dp))
                secondaryActions.forEachIndexed { index, action ->
                    Box(
                        modifier = Modifier
                            .width(iconButtonSize * menuProgress)
                            .height(iconButtonSize)
                            .graphicsLayer {
                                clip = true
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (actionsExpanded || menuProgress > 0.01f) {
                            DetailIconAction(
                                label = action.label,
                                icon = action.icon,
                                active = action.isActive,
                                progress = menuProgress,
                                size = iconButtonSize,
                                onClick = {
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                    action.onClick()
                                },
                                onLongClick = action.onLongClick?.let { longClick ->
                                    {
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                        longClick()
                                    }
                                },
                            )
                        }
                    }

                    if (index != secondaryActions.lastIndex) {
                        Spacer(modifier = Modifier.width(12.dp * menuProgress))
                    }
                }
                Spacer(modifier = Modifier.width(12.dp * menuProgress))
            }

            if (hasSecondaryActions) {
                val moreInteraction = remember { MutableInteractionSource() }
                val moreHovered by moreInteraction.collectIsHoveredAsState()
                val morePressed by moreInteraction.collectIsPressedAsState()
                val moreScale by animateFloatAsState(
                    targetValue = when {
                        morePressed -> 0.93f
                        moreHovered && isDesktop -> 1.04f
                        else -> 1f
                    },
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                    label = "detail_more_scale",
                )
                ActionTooltip(actionsMenuLabel) {
                    Surface(
                        modifier = Modifier
                            .size(iconButtonSize)
                            .graphicsLayer {
                                scaleX = moreScale
                                scaleY = moreScale
                            },
                        shape = CircleShape,
                        color = if (actionsExpanded) {
                            MaterialTheme.colorScheme.onBackground
                        } else {
                            backdropControlColor(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.82f))
                        },
                        contentColor = if (actionsExpanded) {
                            MaterialTheme.colorScheme.background
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    ) {
                        Box(
                            modifier = Modifier
                                .size(iconButtonSize)
                                .nuvioFocusBorder(CircleShape)
                                .hoverable(moreInteraction)
                                .clickable(
                                    interactionSource = moreInteraction,
                                    indication = null,
                                    role = Role.Button,
                                ) {
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    actionsExpanded = !actionsExpanded
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreHoriz,
                                contentDescription = actionsMenuLabel,
                                modifier = Modifier
                                    .size(24.dp)
                                    .graphicsLayer {
                                        rotationZ = 90f * menuProgress
                                    },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DetailActions(
    playLabel: String,
    playEnabled: Boolean,
    isSaved: Boolean,
    isWatched: Boolean,
    isTablet: Boolean,
    shuffleEnabled: Boolean,
    onPlayClick: () -> Unit,
    onPlayLongClick: (() -> Unit)?,
    onShuffleClick: (() -> Unit)?,
    onWatchedClick: () -> Unit,
    onSaveClick: () -> Unit,
    onSaveLongClick: (() -> Unit)?,
    accentColor: Color? = null,
    glowColor: Color? = null,
) {
    val shuffleAction = onShuffleClick?.let { onClick ->
        DetailSecondaryAction(
            label = stringResource(if (shuffleEnabled) Res.string.shuffle_stop else Res.string.random_episode_title),
            icon = Icons.Default.Shuffle,
            isActive = shuffleEnabled,
            onClick = onClick,
        )
    }
    DetailActionButtons(
        playLabel = if (playEnabled) playLabel else stringResource(Res.string.playback_unavailable),
        playEnabled = playEnabled,
        pinnedAction = shuffleAction?.takeIf { shuffleEnabled },
        secondaryActions = buildList {
            if (!shuffleEnabled) shuffleAction?.let(::add)
            add(
                DetailSecondaryAction(
                    label = stringResource(if (isWatched) Res.string.hero_mark_unwatched else Res.string.hero_mark_watched),
                    icon = if (isWatched) Icons.Default.CheckCircle else Icons.Default.CheckCircleOutline,
                    isActive = isWatched,
                    onClick = onWatchedClick,
                ),
            )
            add(
                DetailSecondaryAction(
                    label = stringResource(if (isSaved) Res.string.hero_remove_from_library else Res.string.hero_add_to_library),
                    icon = if (isSaved) Icons.Default.Check else Icons.Default.Add,
                    isActive = isSaved,
                    onClick = onSaveClick,
                    onLongClick = onSaveLongClick,
                ),
            )
        },
        isTablet = isTablet,
        accentColor = accentColor,
        glowColor = glowColor,
        onPlayClick = onPlayClick,
        onPlayLongClick = onPlayLongClick,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DetailIconAction(
    label: String,
    icon: ImageVector,
    active: Boolean,
    progress: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp,
    onLongClick: (() -> Unit)? = null,
) {
    val iconInteraction = remember { MutableInteractionSource() }
    val iconHovered by iconInteraction.collectIsHoveredAsState()
    val iconPressed by iconInteraction.collectIsPressedAsState()
    val iconPressScale by animateFloatAsState(
        targetValue = when {
            iconPressed -> 0.93f
            iconHovered && isDesktop -> 1.04f
            else -> 1f
        },
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "detail_icon_press_scale",
    )
    ActionTooltip(label) {
        Surface(
            modifier = modifier.graphicsLayer {
                alpha = progress
                val baseScale = 0.86f + (0.14f * progress)
                scaleX = baseScale * iconPressScale
                scaleY = baseScale * iconPressScale
            },
            shape = CircleShape,
            color = if (active) {
                MaterialTheme.colorScheme.onBackground
            } else {
                backdropControlColor(MaterialTheme.colorScheme.surfaceVariant)
            },
            contentColor = if (active) {
                MaterialTheme.colorScheme.background
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            tonalElevation = 6.dp,
        ) {
            Box(
                modifier = Modifier
                    .size(size)
                    .nuvioFocusBorder(CircleShape)
                    .hoverable(iconInteraction)
                    .combinedClickable(
                        interactionSource = iconInteraction,
                        indication = null,
                        onClick = onClick,
                        onLongClick = onLongClick,
                        role = Role.Button,
                    )
                    .secondaryClick(onLongClick),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    modifier = Modifier.size(21.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActionTooltip(label: String, content: @Composable () -> Unit) {
    if (!isDesktop) {
        content()
        return
    }
    val interaction = remember { MutableInteractionSource() }
    val pointerOver by interaction.collectIsHoveredAsState()
    val hovered = pointerOver && !rememberIsControllerNavigationActive()
    val state = rememberTooltipState(isPersistent = true)
    LaunchedEffect(hovered) {
        if (hovered) {
            delay(400)
            state.show()
        } else {
            state.dismiss()
        }
    }
    TooltipBox(
        modifier = Modifier.hoverable(interaction),
        enableUserInput = false,
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = state,
        focusable = false,
        content = content,
    )
}
