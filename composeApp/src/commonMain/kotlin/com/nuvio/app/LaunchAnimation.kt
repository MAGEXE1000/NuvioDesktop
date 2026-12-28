package com.nuvio.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.settings.AppIconOption
import com.nuvio.app.features.settings.AppIconRepository
import kotlinx.coroutines.flow.first
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.app_brand_name
import org.jetbrains.compose.resources.stringResource

internal val LocalLaunchAnimationLoading = staticCompositionLocalOf<((Boolean) -> Unit)?> { null }

internal val LocalLaunchIcon = staticCompositionLocalOf<AppIconOption?> { null }

private const val SplashDurationMillis = 520
private val SplashEaseOut = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
private val SplashBackOut = CubicBezierEasing(0.34f, 1.38f, 0.64f, 1f)

internal data class SplashIconPalette(
    val leftRibbon: List<Color>,
    val rightRibbon: List<Color>,
    val topRibbon: List<Color>,
    val lowerAccent: List<Color>,
    val upperAccent: List<Color>,
    val playFill: Color = Color.White,
)

internal fun splashPaletteForIcon(icon: AppIconOption): SplashIconPalette = when (icon) {
    AppIconOption.ORIGINAL -> SplashIconPalette(
        leftRibbon = listOf(Color(0xFF1074BE), Color(0xFF3468D3), Color(0xFF655EE3), Color(0xFF7B5AE6)),
        rightRibbon = listOf(Color(0xFF6D5BD8), Color(0xFF934EE3), Color(0xFFB74DF5), Color(0xFFDB64D0)),
        topRibbon = listOf(Color(0xFF26AAD7), Color(0xFF39C6E3), Color(0xFF4CE1F0), Color(0xFF55EFF7)),
        lowerAccent = listOf(Color(0xFF494BB7), Color(0xFF6443B9), Color(0xFF7F3FC4)),
        upperAccent = listOf(Color(0xFF1075BD), Color(0xFF1C9DD0), Color(0xFF27BBDE)),
    )
    AppIconOption.GOLD -> SplashIconPalette(
        leftRibbon = listOf(Color(0xFF9C7422), Color(0xFFC59936), Color(0xFFE0B84C), Color(0xFFF2D06B)),
        rightRibbon = listOf(Color(0xFFB38629), Color(0xFFD6A83F), Color(0xFFEDC661), Color(0xFFFFE08A)),
        topRibbon = listOf(Color(0xFFD4A73E), Color(0xFFEAC25A), Color(0xFFF8DC82), Color(0xFFFFEEAD)),
        lowerAccent = listOf(Color(0xFF7D5A16), Color(0xFF9F7521), Color(0xFFBE902F)),
        upperAccent = listOf(Color(0xFFB5892A), Color(0xFFD6AA44), Color(0xFFEEC864)),
    )
    AppIconOption.ARCTIC_BLUE -> SplashIconPalette(
        leftRibbon = listOf(Color(0xFF17558C), Color(0xFF2B79B8), Color(0xFF4A9ED9), Color(0xFF73BDF0)),
        rightRibbon = listOf(Color(0xFF296DA8), Color(0xFF4995CF), Color(0xFF76BDEC), Color(0xFFA9DCFA)),
        topRibbon = listOf(Color(0xFF4BA6E0), Color(0xFF78C7F5), Color(0xFFA7E0FF), Color(0xFFD4F1FF)),
        lowerAccent = listOf(Color(0xFF103F6B), Color(0xFF1E5D94), Color(0xFF327AB5)),
        upperAccent = listOf(Color(0xFF246FA8), Color(0xFF4598D1), Color(0xFF74C1F0)),
    )
    AppIconOption.EMERALD -> SplashIconPalette(
        leftRibbon = listOf(Color(0xFF0E6E4E), Color(0xFF199169), Color(0xFF27B383), Color(0xFF43CF9D)),
        rightRibbon = listOf(Color(0xFF14825D), Color(0xFF24AB7B), Color(0xFF40CC99), Color(0xFF7BE8BE)),
        topRibbon = listOf(Color(0xFF25B080), Color(0xFF45D19F), Color(0xFF76E7BC), Color(0xFFA8F7D8)),
        lowerAccent = listOf(Color(0xFF09523A), Color(0xFF117050), Color(0xFF1D9169)),
        upperAccent = listOf(Color(0xFF15855F), Color(0xFF2BB584), Color(0xFF54DAA8)),
    )
    AppIconOption.ROSE_GOLD -> SplashIconPalette(
        leftRibbon = listOf(Color(0xFF9B5A64), Color(0xFFBD747E), Color(0xFFD9929B), Color(0xFFECB0B7)),
        rightRibbon = listOf(Color(0xFFAE6872), Color(0xFFCF8790), Color(0xFFE7A7AE), Color(0xFFF7C9CE)),
        topRibbon = listOf(Color(0xFFCC858E), Color(0xFFE3A1A9), Color(0xFFF3C0C6), Color(0xFFFEDCE0)),
        lowerAccent = listOf(Color(0xFF7A424B), Color(0xFF9A5963), Color(0xFFB8727C)),
        upperAccent = listOf(Color(0xFFB36D77), Color(0xFFD38D96), Color(0xFFEBB1B8)),
    )
    AppIconOption.COPPER -> SplashIconPalette(
        leftRibbon = listOf(Color(0xFF8C4623), Color(0xFFB35E32), Color(0xFFD27848), Color(0xFFE89564)),
        rightRibbon = listOf(Color(0xFFA1522A), Color(0xFFC86F40), Color(0xFFE38E5C), Color(0xFFF5B284)),
        topRibbon = listOf(Color(0xFFC46D3F), Color(0xFFDF8958), Color(0xFFF2AA7B), Color(0xFFFCCBA6)),
        lowerAccent = listOf(Color(0xFF6B3216), Color(0xFF8C4724), Color(0xFFAD5D33)),
        upperAccent = listOf(Color(0xFFA8572E), Color(0xFFCD7546), Color(0xFFE89666)),
    )
    AppIconOption.GRAPHITE -> SplashIconPalette(
        leftRibbon = listOf(Color(0xFF3A3E47), Color(0xFF555B68), Color(0xFF727987), Color(0xFF9098A8)),
        rightRibbon = listOf(Color(0xFF4D535F), Color(0xFF6C7382), Color(0xFF8F97A7), Color(0xFFB6BECE)),
        topRibbon = listOf(Color(0xFF6A7180), Color(0xFF8C94A4), Color(0xFFB3BBCB), Color(0xFFD7DEE9)),
        lowerAccent = listOf(Color(0xFF282B32), Color(0xFF3E424C), Color(0xFF555B67)),
        upperAccent = listOf(Color(0xFF525864), Color(0xFF747B8A), Color(0xFF9AA2B2)),
    )
}

private class SplashSymbolPaths {
    val leftRibbon = Path().apply {
        fillType = PathFillType.EvenOdd
        moveTo(-114.19f, 155.32f)
        cubicTo(-125.1f, 144.84f, -132f, 130.15f, -132f, 112.86f)
        cubicTo(-132f, 37.62f, -132f, -37.62f, -132f, -112.86f)
        cubicTo(-132f, -125.73f, -128.02f, -137.3f, -120.98f, -147.02f)
        cubicTo(-69.17f, -144.3f, 20.77f, -129.34f, 45.62f, -49.9f)
        cubicTo(47.03f, -45.48f, 49.1f, -38.03f, 52.38f, -30.88f)
        cubicTo(28.02f, -44.93667f, 3.66f, -58.99333f, -20.7f, -73.05f)
        cubicTo(-36.91f, -82.42f, -56.6f, -70.47f, -56.6f, -51.97f)
        cubicTo(-56.6f, -35.88f, -56.6f, -19.79f, -56.6f, -3.7f)
        cubicTo(-86.35f, 21.13f, -101.23f, 57.65f, -107.68f, 88.93f)
        cubicTo(-113.2f, 115.69f, -114.58f, 139.23f, -114.19f, 155.32f)
        close()
    }
    val rightRibbon = Path().apply {
        fillType = PathFillType.EvenOdd
        moveTo(160.3f, -45.01f)
        cubicTo(190.18f, -19.75f, 188.05f, 30.11f, 151.625f, 51.14f)
        cubicTo(86.47333f, 88.76f, 21.32167f, 126.38f, -43.83f, 164f)
        cubicTo(-67.85f, 177.85f, -96.19f, 172.93f, -114.87f, 154.65f)
        cubicTo(-116.08f, 135.41f, -115.82f, 106.36f, -108.46f, 75.92f)
        cubicTo(-101.46f, 46.59f, -86.29f, 16.91f, -56.6f, -8.32f)
        cubicTo(-56.6f, 11.77667f, -56.6f, 31.87333f, -56.6f, 51.97f)
        cubicTo(-56.6f, 70.66f, -36.7f, 82.03f, -20.58f, 72.73f)
        cubicTo(9.39667f, 55.41667f, 39.37333f, 38.10333f, 69.35f, 20.79f)
        cubicTo(85.37f, 11.53f, 85.37f, -11.53f, 69.35f, -20.79f)
        cubicTo(57.84333f, -27.43333f, 46.33667f, -34.07667f, 34.83f, -40.72f)
        cubicTo(49.61f, -45.31f, 66.41f, -47.79f, 84.27f, -48.49f)
        cubicTo(107.91f, -49.4f, 132.32f, -48.4f, 160.3f, -45.01f)
        close()
    }
    val topRibbon = Path().apply {
        fillType = PathFillType.EvenOdd
        moveTo(-121.67f, -145.99f)
        cubicTo(-105.29f, -170.47f, -72.13f, -180.34f, -43.83f, -164f)
        cubicTo(21.32167f, -126.38f, 86.47333f, -88.76f, 151.625f, -51.14f)
        cubicTo(155.35f, -48.99f, 158.47f, -46.74f, 161.37f, -44.12f)
        cubicTo(144.54f, -45.56f, 128.72f, -46.13f, 114.12f, -46.02f)
        cubicTo(90.95f, -45.96f, 69.11f, -43.96f, 49.5f, -40.13f)
        cubicTo(45.5f, -49.5f, 42.43f, -59.44f, 36.81f, -68.41f)
        cubicTo(19.76f, -99.41f, -9.47f, -117.9f, -39.37f, -128.94f)
        cubicTo(-59.95f, -136.56f, -80.64f, -140.89f, -97.84f, -143.56f)
        cubicTo(-107.09f, -144.92f, -115.26f, -145.63f, -121.67f, -145.99f)
        close()
    }
    val lowerAccent = Path().apply {
        fillType = PathFillType.EvenOdd
        moveTo(-114.87f, 154.65f)
        cubicTo(-116.08f, 135.41f, -115.82f, 106.36f, -108.46f, 75.92f)
        cubicTo(-101.46f, 46.59f, -86.29f, 16.91f, -56.6f, -8.32f)
        cubicTo(-56.6f, 3.32f, -56.6f, 14.96f, -56.6f, 26.6f)
        cubicTo(-86.6f, 76.22f, -79.18f, 138.34f, -71.9f, 171.92f)
        cubicTo(-87.79f, 172.32f, -103.36f, 165.88f, -114.87f, 154.65f)
        close()
    }
    val upperAccent = Path().apply {
        fillType = PathFillType.EvenOdd
        moveTo(-121.67f, -145.99f)
        cubicTo(-115.26f, -145.63f, -107.09f, -144.92f, -97.84f, -143.56f)
        cubicTo(-80.64f, -140.89f, -59.95f, -136.56f, -39.37f, -128.94f)
        cubicTo(-9.47f, -117.9f, 19.76f, -99.41f, 36.81f, -68.41f)
        cubicTo(42.43f, -59.44f, 45.5f, -49.5f, 49.5f, -40.13f)
        cubicTo(14.15f, -120.81f, -100.22f, -115.74f, -132f, -112.86f)
        cubicTo(-132f, -125.13f, -128.14f, -136.88f, -121.67f, -145.99f)
        close()
    }
    val playTriangle = Path().apply {
        fillType = PathFillType.EvenOdd
        moveTo(-22.45f, -20.81f)
        cubicTo(-22.45f, -28.29f, -14.36f, -32.96f, -7.87f, -29.23f)
        cubicTo(4.16667f, -22.29333f, 16.20333f, -15.35667f, 28.24f, -8.42f)
        cubicTo(34.73f, -4.68f, 34.73f, 4.68f, 28.24f, 8.42f)
        cubicTo(16.20333f, 15.35667f, 4.16667f, 22.29333f, -7.87f, 29.23f)
        cubicTo(-14.36f, 32.96f, -22.45f, 28.29f, -22.45f, 20.81f)
        cubicTo(-22.45f, 6.93667f, -22.45f, -6.93667f, -22.45f, -20.81f)
        close()
    }
}

private fun segmentProgress(progress: Float, start: Float, end: Float): Float =
    ((progress - start) / (end - start)).coerceIn(0f, 1f)

@Composable
internal fun LaunchAnimation(onFinished: () -> Unit) {
    val currentOnFinished by rememberUpdatedState(onFinished)
    val explicitIcon = LocalLaunchIcon.current
    val repoIconState by remember {
        AppIconRepository.ensureLoaded()
        AppIconRepository.state
    }.collectAsStateWithLifecycle()
    val icon = explicitIcon ?: repoIconState.selected
    val palette = remember(icon) { splashPaletteForIcon(icon) }
    val paths = remember { SplashSymbolPaths() }
    val progress = remember { Animatable(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    LaunchedEffect(lifecycle) {
        val visibleState = if (isDesktop) Lifecycle.State.STARTED else Lifecycle.State.RESUMED
        lifecycle.currentStateFlow.first { it.isAtLeast(visibleState) }
        withFrameNanos { }
        progress.animateTo(1f, tween(SplashDurationMillis, easing = LinearEasing))
        currentOnFinished()
    }

    val leftBrush = remember(palette) {
        Brush.linearGradient(palette.leftRibbon, start = Offset(-130f, -109f), end = Offset(3f, 3f))
    }
    val rightBrush = remember(palette) {
        Brush.linearGradient(palette.rightRibbon, start = Offset(-11f, -11f), end = Offset(99f, 101f))
    }
    val topBrush = remember(palette) {
        Brush.linearGradient(palette.topRibbon, start = Offset(-21f, 12f), end = Offset(133f, -79f))
    }
    val lowerAccentBrush = remember(palette) {
        Brush.linearGradient(palette.lowerAccent, start = Offset(-47f, -30f), end = Offset(25f, 16f))
    }
    val upperAccentBrush = remember(palette) {
        Brush.linearGradient(palette.upperAccent, start = Offset(-53f, 28f), end = Offset(55f, -29f))
    }
    val description = stringResource(Res.string.app_brand_name)

    Canvas(
        modifier = Modifier
            .size(196.dp)
            .semantics { contentDescription = description },
    ) {
        val p = progress.value
        val overallT = SplashEaseOut.transform(segmentProgress(p, 0f, 0.45f))
        val overallScale = 0.86f + 0.14f * overallT
        val overallRot = -7f * (1f - overallT)
        val unitScale = minOf(size.width, size.height) / 196f

        val topT = SplashEaseOut.transform(segmentProgress(p, 0.00f, 0.44f))
        val leftT = SplashEaseOut.transform(segmentProgress(p, 0.08f, 0.52f))
        val rightT = SplashEaseOut.transform(segmentProgress(p, 0.16f, 0.60f))
        val accentsT = SplashEaseOut.transform(segmentProgress(p, 0.24f, 0.64f))
        val playRaw = segmentProgress(p, 0.34f, 0.72f)
        val playScale = if (playRaw <= 0f) 0f else 0.55f + 0.45f * SplashBackOut.transform(playRaw)
        val playAlpha = SplashEaseOut.transform(segmentProgress(p, 0.32f, 0.56f))
        val shimmerT = segmentProgress(p, 0.58f, 0.96f)

        withTransform({
            translate(left = 91.55599f * unitScale, top = 98f * unitScale)
            scale(scaleX = 0.41459f * unitScale * overallScale, scaleY = 0.41459f * unitScale * overallScale, pivot = Offset.Zero)
            rotate(degrees = overallRot, pivot = Offset.Zero)
        }) {
            drawAnimatedRibbon(paths.leftRibbon, leftBrush, leftT, dx = -22f, dy = 14f)
            drawAnimatedRibbon(paths.rightRibbon, rightBrush, rightT, dx = 22f, dy = 16f)
            drawAnimatedRibbon(paths.topRibbon, topBrush, topT, dx = 10f, dy = -22f)
            if (accentsT > 0.01f) {
                drawPath(paths.lowerAccent, brush = lowerAccentBrush, alpha = accentsT)
                drawPath(paths.upperAccent, brush = upperAccentBrush, alpha = accentsT)
            }
            if (playAlpha > 0.01f && playScale > 0.01f) {
                withTransform({
                    scale(scaleX = playScale, scaleY = playScale, pivot = Offset.Zero)
                }) {
                    drawPath(paths.playTriangle, color = palette.playFill, alpha = playAlpha)
                }
            }
            if (shimmerT in 0.01f..0.99f) {
                val sweepCenter = -180f + 380f * shimmerT
                val shimmerAlpha = kotlin.math.sin(shimmerT * kotlin.math.PI).toFloat() * 0.24f
                val shimmerBrush = Brush.linearGradient(
                    colors = listOf(Color.Transparent, Color.White.copy(alpha = shimmerAlpha), Color.Transparent),
                    start = Offset(sweepCenter - 70f, sweepCenter - 70f),
                    end = Offset(sweepCenter + 70f, sweepCenter + 70f),
                )
                drawPath(paths.topRibbon, brush = shimmerBrush)
                drawPath(paths.rightRibbon, brush = shimmerBrush)
            }
        }
    }
}

private fun DrawScope.drawAnimatedRibbon(
    path: Path,
    brush: Brush,
    t: Float,
    dx: Float,
    dy: Float,
) {
    if (t <= 0.005f) return
    val inv = 1f - t
    withTransform({
        translate(left = dx * inv, top = dy * inv)
        scale(scaleX = 0.92f + 0.08f * t, scaleY = 0.92f + 0.08f * t, pivot = Offset.Zero)
    }) {
        drawPath(path = path, brush = brush, alpha = t)
    }
}
