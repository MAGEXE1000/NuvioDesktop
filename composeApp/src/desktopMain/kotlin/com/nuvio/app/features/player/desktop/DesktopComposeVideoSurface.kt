package com.nuvio.app.features.player.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorInfo
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.DirectContext
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import kotlin.math.roundToInt

private const val MinComposeVideoSide = 16
private const val MaxComposeVideoSide = 4096
private const val BoundedSkiaResourceCacheBytes = 32L * 1024L * 1024L
private const val MaxRecycledVideoSlots = 2

private class ComposeVideoFrameSlot private constructor(
    val bitmap: Bitmap,
    val addr: Long,
    val width: Int,
    val height: Int,
) {
    val image: ImageBitmap = bitmap.asComposeImageBitmap()

    fun close() {
        runCatching { bitmap.close() }
    }

    companion object {
        fun allocate(width: Int, height: Int): ComposeVideoFrameSlot? {
            val w = width.coerceIn(MinComposeVideoSide, MaxComposeVideoSide)
            val h = height.coerceIn(MinComposeVideoSide, MaxComposeVideoSide)
            val bitmap = Bitmap()
            val info = ImageInfo(
                ColorInfo(ColorType.BGRA_8888, ColorAlphaType.OPAQUE, ColorSpace.sRGB),
                w,
                h,
            )
            if (!bitmap.allocPixels(info)) {
                bitmap.close()
                return null
            }
            bitmap.erase(0xFF000000.toInt())
            val addr = bitmap.peekPixels()?.addr ?: 0L
            if (addr == 0L) {
                bitmap.close()
                return null
            }
            return ComposeVideoFrameSlot(bitmap, addr, w, h)
        }
    }
}

private data class PublishedVideoFrame(
    val slot: ComposeVideoFrameSlot,
    val seq: Long,
)

private class ActiveDrawSlotHolder {
    var slot: ComposeVideoFrameSlot? = null
    var seq: Long = 0L
}

private class GpuVideoSurfaceHolder {
    var surface: Surface? = null
    var width: Int = 0
    var height: Int = 0
    var lastUploadedSeq: Long = 0L
    var boundedContext: DirectContext? = null
    var savedResourceCacheLimit: Long? = null

    fun ensureSurface(directContext: DirectContext, imageInfo: ImageInfo, w: Int, h: Int): Surface? {
        val sameContext = boundedContext == directContext
        if (!sameContext) {
            restoreContextCacheLimit()
            runCatching {
                val original = directContext.resourceCacheLimit
                savedResourceCacheLimit = original
                boundedContext = directContext
                if (original > BoundedSkiaResourceCacheBytes) {
                    directContext.resourceCacheLimit = BoundedSkiaResourceCacheBytes
                }
            }
        }
        val existing = surface
        if (sameContext && existing != null && !existing.isClosed && width == w && height == h) {
            return existing
        }
        closeSurfaceOnly()
        val created = runCatching {
            Surface.makeRenderTarget(directContext, false, imageInfo)
        }.getOrNull()
        surface = created
        if (created != null) {
            width = w
            height = h
            lastUploadedSeq = 0L
        }
        return created
    }

    fun closeSurfaceOnly() {
        val s = surface
        surface = null
        width = 0
        height = 0
        lastUploadedSeq = 0L
        if (s != null) {
            runCatching { s.close() }
        }
    }

    fun restoreContextCacheLimit() {
        val ctx = boundedContext
        val saved = savedResourceCacheLimit
        boundedContext = null
        savedResourceCacheLimit = null
        if (ctx != null && saved != null && !ctx.isClosed) {
            runCatching { ctx.resourceCacheLimit = saved }
        }
    }

    fun dispose() {
        closeSurfaceOnly()
        restoreContextCacheLimit()
    }
}

/**
 * Draws libmpv video frames directly inside Compose's own Skia surface via a lock-free
 * triple-buffered handoff so Discord, OBS, Zoom, and Windows Graphics Capture record both
 * video and UI controls smoothly with zero UI-thread blocking.
 */
@Composable
internal fun DesktopComposeVideoSurface(
    controller: NativePlayerController,
    sourceKey: String,
    modifier: Modifier = Modifier,
) {
    val frameTick = remember(controller) { mutableIntStateOf(0) }
    val latestPublished = remember(controller) { AtomicReference<PublishedVideoFrame?>(null) }
    val recycleQueue = remember(controller) { ConcurrentLinkedQueue<ComposeVideoFrameSlot>() }
    val activeHolder = remember(controller) { ActiveDrawSlotHolder() }
    val redrawPending = remember(controller) { AtomicBoolean(false) }
    val gpuHolder = remember(controller) { GpuVideoSurfaceHolder() }

    fun recycleOrClose(slot: ComposeVideoFrameSlot?) {
        if (slot == null) return
        if (slot.bitmap.isClosed) return
        if (recycleQueue.size < MaxRecycledVideoSlots) {
            recycleQueue.offer(slot)
        } else {
            slot.close()
        }
    }

    fun clearSlots() {
        latestPublished.getAndSet(null)?.slot?.close()
        activeHolder.slot?.close()
        activeHolder.slot = null
        activeHolder.seq = 0L
        while (true) {
            val s = recycleQueue.poll() ?: break
            s.close()
        }
    }

    DisposableEffect(controller) {
        controller.setComposeVideoMode(true)
        onDispose {
            clearSlots()
            gpuHolder.dispose()
        }
    }

    LaunchedEffect(controller, sourceKey) {
        clearSlots()
        var workSlot: ComposeVideoFrameSlot? = null
        var lastSeq = 0L
        val meta = LongArray(3)
        try {
            withContext(Dispatchers.IO) {
                while (isActive && !controller.isReleasing) {
                    val readySeq = controller.waitForCaptureFrame(lastSeq, 50)
                    if (!isActive || controller.isReleasing) break
                    if (readySeq == 0L) {
                        delay(16L)
                        continue
                    }
                    if (readySeq == lastSeq) {
                        continue
                    }

                    var dst = workSlot ?: recycleQueue.poll()
                    workSlot = null
                    if (dst != null && dst.bitmap.isClosed) {
                        dst = null
                    }
                    var copied = controller.copyCaptureFrame(
                        lastSeq = lastSeq,
                        dstAddress = dst?.addr ?: 0L,
                        dstWidth = dst?.width ?: 0,
                        dstHeight = dst?.height ?: 0,
                        outMeta = meta,
                    )
                    if (copied < 0L) {
                        val reqW = meta[0].toInt()
                        val reqH = meta[1].toInt()
                        dst?.close()
                        dst = null
                        while (true) {
                            val stale = recycleQueue.poll() ?: break
                            if (stale.width == reqW && stale.height == reqH && !stale.bitmap.isClosed) {
                                dst = stale
                                break
                            }
                            stale.close()
                        }
                        if (dst == null && reqW >= MinComposeVideoSide && reqH >= MinComposeVideoSide) {
                            dst = ComposeVideoFrameSlot.allocate(reqW, reqH)
                        }
                        if (dst != null) {
                            copied = controller.copyCaptureFrame(
                                lastSeq = lastSeq,
                                dstAddress = dst.addr,
                                dstWidth = dst.width,
                                dstHeight = dst.height,
                                outMeta = meta,
                            )
                        } else {
                            copied = 0L
                        }
                    }

                    if (copied > 0L && dst != null) {
                        dst.bitmap.notifyPixelsChanged()
                        val superseded = latestPublished.getAndSet(PublishedVideoFrame(dst, copied))
                        if (superseded != null) {
                            recycleOrClose(superseded.slot)
                        }
                        lastSeq = copied
                        if (redrawPending.compareAndSet(false, true)) {
                            SwingUtilities.invokeLater {
                                redrawPending.set(false)
                                frameTick.intValue++
                            }
                        }
                    } else if (dst != null && !dst.bitmap.isClosed) {
                        workSlot = dst
                    }
                }
            }
        } finally {
            workSlot?.close()
            clearSlots()
            gpuHolder.closeSurfaceOnly()
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx().roundToInt() }
        val heightPx = with(density) { maxHeight.toPx().roundToInt() }
        var sentInitialTarget by remember(controller) { mutableStateOf(false) }

        LaunchedEffect(controller, widthPx, heightPx) {
            if (widthPx >= MinComposeVideoSide && heightPx >= MinComposeVideoSide) {
                if (sentInitialTarget) {
                    delay(60L)
                }
                controller.setCaptureTargetSize(widthPx, heightPx)
                sentInitialTarget = true
            }
        }

        Canvas(modifier = Modifier.fillMaxSize()) {
            frameTick.intValue
            val incoming = latestPublished.getAndSet(null)
            if (incoming != null) {
                val previousActive = activeHolder.slot
                activeHolder.slot = incoming.slot
                activeHolder.seq = incoming.seq
                if (previousActive != null && previousActive !== incoming.slot) {
                    recycleOrClose(previousActive)
                }
            }
            val slot = activeHolder.slot ?: return@Canvas
            val slotSeq = activeHolder.seq
            if (slot.bitmap.isClosed) return@Canvas

            val dstW = size.width.roundToInt().coerceAtLeast(1)
            val dstH = size.height.roundToInt().coerceAtLeast(1)

            var drewOnGpuSurface = false
            drawIntoCanvas { composeCanvas ->
                val nativeCanvas = composeCanvas.nativeCanvas
                val directContext = runCatching { nativeCanvas.recordingContext }.getOrNull()
                if (directContext != null) {
                    val gpuSurface = gpuHolder.ensureSurface(
                        directContext = directContext,
                        imageInfo = slot.bitmap.imageInfo,
                        w = slot.width,
                        h = slot.height,
                    )
                    if (gpuSurface != null) {
                        if (gpuHolder.lastUploadedSeq != slotSeq) {
                            gpuSurface.writePixels(slot.bitmap, 0, 0)
                            gpuHolder.lastUploadedSeq = slotSeq
                        }
                        val sx = size.width / slot.width.toFloat()
                        val sy = size.height / slot.height.toFloat()
                        nativeCanvas.save()
                        nativeCanvas.scale(sx, sy)
                        gpuSurface.draw(nativeCanvas, 0, 0, SamplingMode.LINEAR, null)
                        nativeCanvas.restore()
                        drewOnGpuSurface = true
                    }
                }
            }

            if (!drewOnGpuSurface) {
                drawImage(
                    image = slot.image,
                    dstSize = IntSize(dstW, dstH),
                    filterQuality = FilterQuality.Low,
                )
            }
        }
    }
}
