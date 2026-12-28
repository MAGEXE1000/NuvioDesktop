package com.nuvio.app.core.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp

internal const val SkeletonShimmerDurationMillis = 1900
internal const val SkeletonShimmerDiagonalSlope = 0.42f
private const val SkeletonSweepActiveFraction = 0.82f

internal fun skeletonShimmerSweepProgress(rawCycleProgress: Float): Float {
    val clamped = rawCycleProgress.coerceIn(0f, 1f)
    if (clamped >= SkeletonSweepActiveFraction) return 1f
    val normalized = clamped / SkeletonSweepActiveFraction
    return FastOutSlowInEasing.transform(normalized)
}

@Stable
private class SkeletonRootMetrics {
    var rootWidth: Float = 0f
    var rootHeight: Float = 0f
    var offsetX: Float = 0f
    var offsetY: Float = 0f
}

@Stable
private class SkeletonAnimation {
    val progress = Animatable(0f)
    var consumers by mutableIntStateOf(0)
}

private val LocalSkeletonAnimation = staticCompositionLocalOf<SkeletonAnimation?> { null }

@Composable
internal fun SkeletonAnimationProvider(content: @Composable () -> Unit) {
    val animation = remember { SkeletonAnimation() }
    val isActive by remember { derivedStateOf { animation.consumers > 0 } }
    if (isActive) {
        LaunchedEffect(animation) {
            animation.progress.snapTo(0f)
            animation.progress.animateTo(
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(SkeletonShimmerDurationMillis, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                ),
            )
        }
    }
    CompositionLocalProvider(LocalSkeletonAnimation provides animation, content = content)
}

@Composable
internal fun rememberSkeletonProgress(): State<Float> {
    val animation = LocalSkeletonAnimation.current
    if (animation != null) {
        SkeletonAnimationConsumer(animation)
        return animation.progress.asState()
    }
    val fallbackTransition = rememberInfiniteTransition(label = "skeleton_shimmer_fallback")
    return fallbackTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(SkeletonShimmerDurationMillis, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "skeleton_shimmer_fallback_progress",
    )
}

@Composable
private fun SkeletonAnimationConsumer(animation: SkeletonAnimation?) {
    val active = LocalScreenActive.current
    DisposableEffect(animation, active) {
        if (animation != null && active) animation.consumers++
        onDispose {
            if (animation != null && active) animation.consumers--
        }
    }
}

@Composable
internal fun Modifier.skeleton(
    shape: Shape = RoundedCornerShape(6.dp),
): Modifier {
    val progress = rememberSkeletonProgress()
    val base = MaterialTheme.nuvio.colors.skeleton
    val highlight = MaterialTheme.nuvio.colors.shimmer
    val rootMetrics = remember { SkeletonRootMetrics() }

    return clip(shape)
        .onGloballyPositioned { coordinates ->
            val rootSize = coordinates.findRootCoordinates().size
            val pos = coordinates.positionInRoot()
            rootMetrics.rootWidth = rootSize.width.toFloat()
            rootMetrics.rootHeight = rootSize.height.toFloat()
            rootMetrics.offsetX = pos.x
            rootMetrics.offsetY = pos.y
        }
        .drawWithCache {
            val softShoulder = lerp(base, highlight, 0.24f)
            val brightShoulder = lerp(base, highlight, 0.74f)
            val specularCore = lerp(highlight, Color.White, 0.14f)
            val stops = arrayOf(
                0.00f to base,
                0.24f to softShoulder,
                0.43f to brightShoulder,
                0.50f to specularCore,
                0.57f to brightShoulder,
                0.76f to softShoulder,
                1.00f to base,
            )
            onDrawBehind {
                val viewportW = rootMetrics.rootWidth.takeIf { it > 0f } ?: size.width
                val viewportH = rootMetrics.rootHeight.takeIf { it > 0f } ?: size.height
                val bandWidth = (viewportW * 0.52f).coerceAtLeast(180f)
                val diagonalSpan = viewportW + viewportH * SkeletonShimmerDiagonalSlope
                val sweep = skeletonShimmerSweepProgress(progress.value)
                val waveHead = (diagonalSpan + bandWidth) * sweep - bandWidth
                val localDiagonalOrigin = waveHead - rootMetrics.offsetX - rootMetrics.offsetY * SkeletonShimmerDiagonalSlope
                val bandEndY = bandWidth * SkeletonShimmerDiagonalSlope
                drawRect(
                    Brush.linearGradient(
                        colorStops = stops,
                        start = Offset(localDiagonalOrigin, 0f),
                        end = Offset(localDiagonalOrigin + bandWidth, bandEndY),
                    ),
                )
            }
        }
}

@Composable
internal fun Modifier.shimmer(active: Boolean = true): Modifier {
    if (!active) return this
    val progress = rememberSkeletonProgress()

    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val bandWidth = size.width * 0.8f
            val dim = Color.Black.copy(alpha = 0.35f)
            val stops = arrayOf(
                0f to dim,
                0.5f to Color.Black,
                1f to dim,
            )
            onDrawWithContent {
                drawContent()
                val start = (size.width + bandWidth) * progress.value - bandWidth
                drawRect(
                    brush = Brush.linearGradient(
                        colorStops = stops,
                        start = Offset(start, 0f),
                        end = Offset(start + bandWidth, 0f),
                    ),
                    blendMode = BlendMode.DstIn,
                )
            }
        }
}
