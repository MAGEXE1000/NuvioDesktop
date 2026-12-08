package com.nuvio.app.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.ic_player_aspect_ratio
import nuvio.composeapp.generated.resources.ic_player_audio_filled
import nuvio.composeapp.generated.resources.ic_player_episodes
import nuvio.composeapp.generated.resources.ic_player_pause
import nuvio.composeapp.generated.resources.ic_player_play
import nuvio.composeapp.generated.resources.ic_player_source
import nuvio.composeapp.generated.resources.ic_player_subtitles
import nuvio.composeapp.generated.resources.library_add_plus
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Color as SkiaColor
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect as SkiaRect
import org.jetbrains.skia.SamplingMode

@Composable
actual fun appIconPainter(icon: AppIconResource): Painter =
    painterResource(
        when (icon) {
            AppIconResource.PlayerPlay -> Res.drawable.ic_player_play
            AppIconResource.PlayerPause -> Res.drawable.ic_player_pause
            AppIconResource.PlayerAspectRatio -> Res.drawable.ic_player_aspect_ratio
            AppIconResource.PlayerSubtitles -> Res.drawable.ic_player_subtitles
            AppIconResource.PlayerAudioFilled -> Res.drawable.ic_player_audio_filled
            AppIconResource.PlayerSource -> Res.drawable.ic_player_source
            AppIconResource.PlayerEpisodes -> Res.drawable.ic_player_episodes
            AppIconResource.LibraryAddPlus -> Res.drawable.library_add_plus
        },
    )

/**
 * Decodes raster PNG/WebP resource bytes into a zero-initialized premultiplied Skia [Bitmap]
 * using [BlendMode.SRC], bypassing Compose Desktop's `Actuals.skikoExcludingWeb.toBitmap()`
 * which allocates uninitialized heap pixels and composites with `SRC_OVER`.
 */
internal actual fun decodeSafeDrawableImageBitmap(bytes: ByteArray): ImageBitmap {
    val skiaImage = SkiaImage.makeFromEncoded(bytes)
    try {
        val w = skiaImage.width.coerceAtLeast(1)
        val h = skiaImage.height.coerceAtLeast(1)
        val colorSpace = skiaImage.imageInfo.colorSpace ?: ColorSpace.sRGB
        val bitmap = Bitmap()
        try {
            bitmap.allocPixelsFlags(
                ImageInfo.makeN32Premul(w, h, colorSpace),
                zeroPixels = true,
            )
            Canvas(bitmap).use { canvas ->
                canvas.clear(SkiaColor.TRANSPARENT)
                Paint().use { paint ->
                    paint.blendMode = BlendMode.SRC
                    canvas.drawImageRect(
                        image = skiaImage,
                        src = SkiaRect.makeWH(w.toFloat(), h.toFloat()),
                        dst = SkiaRect.makeWH(w.toFloat(), h.toFloat()),
                        samplingMode = SamplingMode.DEFAULT,
                        paint = paint,
                        strict = true,
                    )
                }
            }
            bitmap.setImmutable()
            return bitmap.asComposeImageBitmap()
        } catch (t: Throwable) {
            bitmap.close()
            throw t
        }
    } finally {
        skiaImage.close()
    }
}
