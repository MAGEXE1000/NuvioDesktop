package com.nuvio.app.core.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.DefaultAlpha
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import coil3.ImageLoader
import coil3.compose.AsyncImagePainter
import coil3.decode.DataSource

internal const val DesktopCardDecodeSizePx = 440
internal const val ImageFadeInDurationMillis = NuvioTokens.Motion.normalMillis

internal fun shouldFadeInImageDataSource(dataSource: DataSource): Boolean =
    dataSource != DataSource.MEMORY_CACHE && dataSource != DataSource.MEMORY

internal enum class NuvioDesktopImageScaling {
    Auto,
    Card,
    Disabled,
}

/** Desktop only: how animated GIF / WebP artwork plays. Other platforms already animate. */
enum class NuvioDesktopAnimation {
    /** Show the first frame. */
    Off,

    /** Show the first frame until the pointer is over the image, then play. */
    OnHover,

    /** Play whenever the image is on screen. */
    Always,
}

@Composable
internal expect fun NuvioAsyncImage(
    model: Any?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    placeholder: Painter? = null,
    error: Painter? = null,
    fallback: Painter? = error,
    onLoading: ((AsyncImagePainter.State.Loading) -> Unit)? = null,
    onSuccess: ((AsyncImagePainter.State.Success) -> Unit)? = null,
    onError: ((AsyncImagePainter.State.Error) -> Unit)? = null,
    alignment: Alignment = Alignment.Center,
    contentScale: ContentScale = ContentScale.Fit,
    alpha: Float = DefaultAlpha,
    colorFilter: ColorFilter? = null,
    filterQuality: FilterQuality? = null,
    clipToBounds: Boolean = true,
    desktopImageScaling: NuvioDesktopImageScaling = NuvioDesktopImageScaling.Auto,
    imageLoader: ImageLoader? = null,
    /** Desktop only: playback mode for animated GIF / WebP. */
    desktopAnimation: NuvioDesktopAnimation = NuvioDesktopAnimation.Off,
)

/**
 * Wraps [NuvioAsyncImage] with a lightweight GPU-only alpha fade-in ([fadeDurationMillis],
 * default 220ms) when images finish loading from disk or network, while revealing memory-cached
 * images immediately with zero flash or recomposition overhead.
 */
@Composable
internal fun NuvioFadeInAsyncImage(
    model: Any?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    fadeKey: Any? = model,
    fadeDurationMillis: Int = ImageFadeInDurationMillis,
    placeholder: Painter? = null,
    error: Painter? = null,
    fallback: Painter? = error,
    onLoading: ((AsyncImagePainter.State.Loading) -> Unit)? = null,
    onSuccess: ((AsyncImagePainter.State.Success) -> Unit)? = null,
    onError: ((AsyncImagePainter.State.Error) -> Unit)? = null,
    alignment: Alignment = Alignment.Center,
    contentScale: ContentScale = ContentScale.Fit,
    alpha: Float = DefaultAlpha,
    colorFilter: ColorFilter? = null,
    filterQuality: FilterQuality? = null,
    clipToBounds: Boolean = true,
    desktopImageScaling: NuvioDesktopImageScaling = NuvioDesktopImageScaling.Auto,
    imageLoader: ImageLoader? = null,
    desktopAnimation: NuvioDesktopAnimation = NuvioDesktopAnimation.Off,
) {
    val startVisible = placeholder != null || model == null || fadeDurationMillis <= 0
    val fadeAlpha = remember(fadeKey, startVisible) {
        Animatable(if (startVisible) 1f else 0f)
    }
    var instantReveal by remember(fadeKey, startVisible) { mutableStateOf(startVisible) }
    var fadeTrigger by remember(fadeKey, startVisible) { mutableIntStateOf(0) }

    LaunchedEffect(fadeKey, fadeTrigger) {
        if (fadeTrigger > 0 && !instantReveal) {
            fadeAlpha.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = fadeDurationMillis,
                    easing = FastOutSlowInEasing,
                ),
            )
        }
    }

    NuvioAsyncImage(
        model = model,
        contentDescription = contentDescription,
        modifier = modifier.graphicsLayer {
            this.alpha = if (instantReveal) 1f else fadeAlpha.value
        },
        placeholder = placeholder,
        error = error,
        fallback = fallback,
        onLoading = onLoading,
        onSuccess = { state ->
            if (!shouldFadeInImageDataSource(state.result.dataSource)) {
                instantReveal = true
            } else if (!instantReveal && fadeTrigger == 0) {
                fadeTrigger = 1
            }
            onSuccess?.invoke(state)
        },
        onError = { state ->
            instantReveal = true
            onError?.invoke(state)
        },
        alignment = alignment,
        contentScale = contentScale,
        alpha = alpha,
        colorFilter = colorFilter,
        filterQuality = filterQuality,
        clipToBounds = clipToBounds,
        desktopImageScaling = desktopImageScaling,
        imageLoader = imageLoader,
        desktopAnimation = desktopAnimation,
    )
}
