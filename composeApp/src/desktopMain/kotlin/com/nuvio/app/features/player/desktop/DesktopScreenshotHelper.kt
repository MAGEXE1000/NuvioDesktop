package com.nuvio.app.features.player.desktop

import java.awt.image.BufferedImage
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.imageio.ImageIO

private val InvalidFileCharsRegex = Regex("""[<>:"/\\|?*\u0000-\u001F]+""")
private val MultiUnderscoreRegex = Regex("""_+""")
private val ScreenshotTimestampFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")

internal fun defaultScreenshotsDir(): File {
    val userHome = System.getProperty("user.home").orEmpty().ifBlank { "." }
    val picturesDir = File(userHome, "Pictures")
    return File(picturesDir, "Nuvio")
}

internal fun sanitizeScreenshotTitle(rawTitle: String): String {
    val cleaned = InvalidFileCharsRegex.replace(rawTitle.trim(), "_")
        .replace(Regex("""\s+"""), "_")
        .replace(MultiUnderscoreRegex, "_")
        .trim('_', '.', ' ')
        .take(64)
        .trim('_', '.', ' ')
    return cleaned.ifBlank { "Nuvio" }
}

internal fun resolveScreenshotFile(
    title: String,
    nowEpochMs: Long = System.currentTimeMillis(),
    baseDir: File = defaultScreenshotsDir(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): File {
    baseDir.mkdirs()
    val safeTitle = sanitizeScreenshotTitle(title)
    val stamp = ScreenshotTimestampFormatter.format(Instant.ofEpochMilli(nowEpochMs).atZone(zoneId))
    val baseName = "${safeTitle}_$stamp"
    var candidate = File(baseDir, "$baseName.png")
    var suffix = 1
    while (candidate.exists()) {
        candidate = File(baseDir, "${baseName}_$suffix.png")
        suffix++
    }
    return candidate
}

internal fun writeBgraScreenshotPng(packedBgra: ByteArray, outputFile: File): Boolean {
    if (packedBgra.size < 12) return false
    val header = ByteBuffer.wrap(packedBgra, 0, 8).order(ByteOrder.LITTLE_ENDIAN)
    val width = header.getInt(0)
    val height = header.getInt(4)
    if (width <= 0 || height <= 0 || width > 8192 || height > 8192) return false
    val pixelCount = width.toLong() * height.toLong()
    val expectedSize = 8L + pixelCount * 4L
    if (packedBgra.size.toLong() != expectedSize) return false

    outputFile.parentFile?.mkdirs()
    val argb = IntArray(pixelCount.toInt())
    var src = 8
    for (i in argb.indices) {
        val b = packedBgra[src].toInt() and 0xFF
        val g = packedBgra[src + 1].toInt() and 0xFF
        val r = packedBgra[src + 2].toInt() and 0xFF
        argb[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        src += 4
    }
    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
    image.setRGB(0, 0, width, height, argb, 0, width)
    return ImageIO.write(image, "png", outputFile)
}
