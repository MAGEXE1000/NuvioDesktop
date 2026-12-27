package com.nuvio.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.nuvio.app.core.ui.themePalette
import com.nuvio.app.features.profiles.NuvioProfile
import com.nuvio.app.features.profiles.ProfileBackgroundBackdrop
import com.nuvio.app.features.settings.AppBrandWordmark
import com.nuvio.app.features.settings.AppIconOption
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.app_brand_name
import org.jetbrains.compose.resources.stringResource

internal val launchWordmarkIcon = if (isIos) AppIconOption.ORIGINAL else null

private val LaunchEaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val LaunchGlideEase = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
private val LaunchNativeDarkBg = Color(0xFF0D0D0D)

@Composable
internal fun LaunchScreen(
    profile: NuvioProfile?,
    backdropVisible: Boolean,
    showProfiles: Boolean,
    playIntro: Boolean = false,
    onIntroFinished: () -> Unit = {},
    onLoadingShown: () -> Unit,
    modifier: Modifier = Modifier,
    backdropColor: Color? = null,
    profiles: @Composable () -> Unit,
) {
    val contentTransition = updateTransition(showProfiles, label = "launch_screen")
    val currentOnLoadingShown by rememberUpdatedState(onLoadingShown)
    LaunchedEffect(contentTransition.currentState, contentTransition.isRunning) {
        if (!contentTransition.currentState && !contentTransition.isRunning) {
            withFrameNanos { }
            currentOnLoadingShown()
        }
    }
    Box(
        modifier = modifier.background(LaunchNativeDarkBg),
    ) {
        AnimatedVisibility(
            visible = backdropVisible && showProfiles,
            enter = fadeIn(tween(220, easing = LaunchEaseOut)),
            exit = fadeOut(tween(180, easing = LaunchEaseOut)),
            modifier = Modifier.fillMaxSize(),
        ) {
            ProfileBackgroundBackdrop(
                profile = profile,
                colorOverride = backdropColor,
                modifier = Modifier.fillMaxSize(),
            )
        }
        contentTransition.AnimatedContent(
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                (fadeIn(tween(200, easing = LaunchEaseOut)) +
                    scaleIn(tween(200, easing = LaunchEaseOut), initialScale = 0.97f))
                    .togetherWith(fadeOut(tween(130)))
            },
        ) { profilesVisible ->
            if (profilesVisible) {
                profiles()
            } else {
                LoadingContent(playIntro = playIntro, onIntroFinished = onIntroFinished)
            }
        }
    }
}

@Composable
private fun LoadingContent(
    playIntro: Boolean,
    onIntroFinished: () -> Unit,
) {
    val initialLaunch = remember { playIntro }
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        entered = true
    }

    val enterAlpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(durationMillis = 220, easing = LaunchEaseOut),
        label = "launch_enter_alpha",
    )
    val enterScale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.94f,
        animationSpec = spring(
            dampingRatio = 0.86f,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "launch_enter_scale",
    )
    val enterTranslation by animateDpAsState(
        targetValue = if (entered) 0.dp else 8.dp,
        animationSpec = tween(durationMillis = 240, easing = LaunchEaseOut),
        label = "launch_enter_offset",
    )
    val barAlpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(durationMillis = 160, delayMillis = 60, easing = LaunchEaseOut),
        label = "launch_bar_alpha",
    )

    val glideTransition = rememberInfiniteTransition(label = "launch_glide")
    val phase by glideTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 950, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "launch_glide_phase",
    )

    val accentColor = MaterialTheme.themePalette.secondary

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.graphicsLayer {
                alpha = if (initialLaunch) 1f else enterAlpha
                scaleX = if (initialLaunch) 1f else enterScale
                scaleY = if (initialLaunch) 1f else enterScale
                translationY = if (initialLaunch) 0f else enterTranslation.toPx()
            },
        ) {
            if (initialLaunch) {
                LaunchAnimation(onFinished = onIntroFinished)
            } else {
                AppBrandWordmark(
                    icon = launchWordmarkIcon,
                    contentDescription = stringResource(Res.string.app_brand_name),
                    modifier = Modifier.height(44.dp),
                )
            }
            Spacer(modifier = Modifier.height(22.dp))
            AnimatedVisibility(
                visible = !playIntro,
                enter = fadeIn(tween(durationMillis = 220, easing = LaunchEaseOut)),
            ) {
                Canvas(
                    modifier = Modifier
                        .width(120.dp)
                        .height(2.5.dp)
                        .graphicsLayer { alpha = barAlpha },
                ) {
                    val radius = CornerRadius(size.height / 2f, size.height / 2f)
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.12f),
                        cornerRadius = radius,
                    )
                    val head = LaunchGlideEase.transform((phase / 0.68f).coerceIn(0f, 1f))
                    val tail = LaunchGlideEase.transform(((phase - 0.24f) / 0.76f).coerceIn(0f, 1f))
                    val leftFrac = lerp(-0.12f, 1.0f, tail).coerceIn(0f, 1f)
                    val rightFrac = lerp(0.0f, 1.12f, head).coerceIn(0f, 1f)
                    val segWidth = ((rightFrac - leftFrac) * size.width).coerceAtLeast(0f)
                    if (segWidth > 0.5f) {
                        val startX = leftFrac * size.width
                        drawRoundRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(
                                    accentColor.copy(alpha = 0.85f),
                                    Color.White.copy(alpha = 0.96f),
                                ),
                                startX = startX,
                                endX = startX + segWidth,
                            ),
                            topLeft = Offset(startX, 0f),
                            size = Size(width = segWidth, height = size.height),
                            cornerRadius = radius,
                        )
                    }
                }
            }
        }
    }
}
