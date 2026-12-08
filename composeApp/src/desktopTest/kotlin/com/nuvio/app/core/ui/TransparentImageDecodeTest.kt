package com.nuvio.app.core.ui

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import coil3.PlatformContext
import coil3.decode.ImageSource
import coil3.request.Options
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size
import coil3.toBitmap
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.runBlocking
import okio.Buffer
import okio.FileSystem
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect

class TransparentImageDecodeTest {

    private fun makeTransparentLogoPng(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap()
        bitmap.allocPixelsFlags(ImageInfo.makeN32Premul(width, height), zeroPixels = true)
        Canvas(bitmap).use { canvas ->
            canvas.clear(Color.TRANSPARENT)
            Paint().use { paint ->
                paint.color = Color.WHITE
                canvas.drawRect(
                    Rect.makeXYWH(width * 0.25f, height * 0.25f, width * 0.5f, height * 0.5f),
                    paint,
                )
            }
        }
        val image = SkiaImage.makeFromBitmap(bitmap)
        try {
            return checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes
        } finally {
            image.close()
            bitmap.close()
        }
    }

    private fun poisonNativeHeap(width: Int, height: Int, argb: Int) {
        // Allocate and immediately free native SkBitmap buffers of the exact same size
        // so the C allocator freelist holds non-zero opaque pixels for subsequent allocPixels calls.
        repeat(8) {
            val poison = Bitmap()
            poison.allocN32Pixels(width, height)
            poison.erase(argb)
            poison.close()
        }
    }

    @Test
    fun highQualityDecoderPreservesTransparencyAfterHeapReuse() = runBlocking {
        val w = 320
        val h = 120
        val pngBytes = makeTransparentLogoPng(w, h)
        poisonNativeHeap(w, h, 0xFF801020.toInt())

        val source = ImageSource(
            source = Buffer().write(pngBytes),
            fileSystem = FileSystem.SYSTEM,
        )
        val options = Options(
            context = PlatformContext.INSTANCE,
            size = Size(w, h),
            scale = Scale.FIT,
            precision = Precision.INEXACT,
        )
        val result = HighQualitySkiaImageDecoder(source, options).decode()
        assertNotNull(result)
        val decoded = result.image.toBitmap()
        val corner = decoded.getColor(0, 0)
        val center = decoded.getColor(w / 2, h / 2)
        assertEquals(0, Color.getA(corner), "Transparent corner leaked alpha/color=0x${corner.toUInt().toString(16)}")
        assertEquals(0, corner, "Transparent corner must be fully transparent 0x00000000, got 0x${corner.toUInt().toString(16)}")
        assertEquals(255, Color.getA(center), "Opaque center must stay opaque")
    }

    @Test
    fun highQualityDecoderDownscalePreservesTransparencyAfterHeapReuse() = runBlocking {
        val srcW = 640
        val srcH = 240
        val dstW = 320
        val dstH = 120
        val pngBytes = makeTransparentLogoPng(srcW, srcH)
        poisonNativeHeap(dstW, dstH, 0xFF40E020.toInt())

        val source = ImageSource(
            source = Buffer().write(pngBytes),
            fileSystem = FileSystem.SYSTEM,
        )
        val options = Options(
            context = PlatformContext.INSTANCE,
            size = Size(dstW, dstH),
            scale = Scale.FIT,
            precision = Precision.INEXACT,
        )
        val result = HighQualitySkiaImageDecoder(source, options).decode()
        assertNotNull(result)
        val decoded = result.image.toBitmap()
        val corner = decoded.getColor(0, 0)
        assertEquals(0, Color.getA(corner), "Downscaled transparent corner leaked color=0x${corner.toUInt().toString(16)}")
    }

    @Test
    fun composeToComposeImageBitmapLeaksUnzeroedHeapOnWordmark() {
        val wordmarkFile = File("src/commonMain/composeResources/drawable/app_logo_wordmark_original.png")
        val pngBytes = wordmarkFile.readBytes()
        val skiaImage = SkiaImage.makeFromEncoded(pngBytes)
        val w = skiaImage.width
        val h = skiaImage.height
        try {
            poisonNativeHeap(w, h, 0xFF601018.toInt())
            val composeBitmap = skiaImage.toComposeImageBitmap()
            val skiaBitmap = composeBitmap.asSkiaBitmap()
            val corner = skiaBitmap.getColor(0, 0)
            println("DEBUG composeToComposeImageBitmap corner=0x${corner.toUInt().toString(16)}")
            assertEquals(0, Color.getA(corner), "toComposeImageBitmap corner leaked color=0x${corner.toUInt().toString(16)}")
        } finally {
            skiaImage.close()
        }
    }

    @Test
    fun safeDrawableDecoderPreservesTransparencyOnGraphiteWordmarkAfterHeapPoison() {
        val wordmarkFile = File("src/commonMain/composeResources/drawable/app_logo_wordmark_graphite.png")
        val pngBytes = wordmarkFile.readBytes()
        poisonNativeHeap(1085, 344, 0xFF3C4257.toInt())
        val composeBitmap = decodeSafeDrawableImageBitmap(pngBytes)
        val skiaBitmap = composeBitmap.asSkiaBitmap()
        val corner = skiaBitmap.getColor(0, 0)
        assertEquals(0, Color.getA(corner), "decodeSafeDrawableImageBitmap leaked color=0x${corner.toUInt().toString(16)}")
        assertEquals(0, corner, "Transparent corner must be 0x00000000")
    }
}
