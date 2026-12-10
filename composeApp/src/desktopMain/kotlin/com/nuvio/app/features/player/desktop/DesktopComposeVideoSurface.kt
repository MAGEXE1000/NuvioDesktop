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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.jetbrains.skia.BackendRenderTarget
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorInfo
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ContentChangeMode
import org.jetbrains.skia.DirectContext
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import org.jetbrains.skia.SurfaceColorFormat
import org.jetbrains.skia.SurfaceOrigin
import kotlin.math.roundToInt

private const val MinComposeVideoSide = 16
private const val MaxComposeVideoSide = 4096
private const val BoundedSkiaResourceCacheBytes = 192L * 1024L * 1024L
private const val MaxRecycledVideoSlots = 2
private const val ZeroCopySlotCount = 3
private const val DxgiFormatR8G8B8A8Unorm = 28
private const val DeferredD3d12ReleaseDelayMs = 250L

private val ZeroCopyDeferredReleaseExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
    Thread(runnable, "nuvio-d3d12-deferred-release").apply {
        isDaemon = true
    }
}

internal object DesktopComposeVideoSurfaceDiagnostics {
    @Volatile
    var onFrameDrawn: ((seq: Long, zeroCopy: Boolean) -> Unit)? = null
}

internal data class DesktopFramePacingSnapshot(
    val presentedFps: Double = 0.0,
    val p95IntervalMs: Double = 0.0,
    val zeroCopyActive: Boolean = false,
    val sampleCount: Int = 0,
)

internal object DesktopFramePacingTracker {
    private const val WindowSize = 64
    private val intervalsNs = LongArray(WindowSize)
    private var writeIdx = 0
    private var filledCount = 0
    private var lastSeq = -1L
    private var lastDrawNanos = 0L
    private var lastZeroCopy = false

    @Synchronized
    fun reset() {
        writeIdx = 0
        filledCount = 0
        lastSeq = -1L
        lastDrawNanos = 0L
        lastZeroCopy = false
    }

    @Synchronized
    fun recordFrame(seq: Long, zeroCopy: Boolean, nowNanos: Long = System.nanoTime()) {
        if (seq <= 0L || seq == lastSeq) return
        val prevNanos = lastDrawNanos
        lastSeq = seq
        lastDrawNanos = nowNanos
        lastZeroCopy = zeroCopy
        if (prevNanos > 0L) {
            val deltaNs = nowNanos - prevNanos
            // Ignore long pauses/seeks (> 2s) or sub-0.5ms synthetic bursts so pacing stats reflect active playback.
            if (deltaNs in 500_000L..2_000_000_000L) {
                intervalsNs[writeIdx] = deltaNs
                writeIdx = (writeIdx + 1) % WindowSize
                if (filledCount < WindowSize) {
                    filledCount++
                }
            }
        }
    }

    @Synchronized
    fun snapshot(): DesktopFramePacingSnapshot {
        val count = filledCount
        if (count == 0) {
            return DesktopFramePacingSnapshot(zeroCopyActive = lastZeroCopy, sampleCount = 0)
        }
        val sorted = LongArray(count)
        var sumNs = 0L
        for (i in 0 until count) {
            val v = intervalsNs[i]
            sorted[i] = v
            sumNs += v
        }
        sorted.sort()
        val avgNs = sumNs.toDouble() / count.toDouble()
        val fps = if (avgNs > 0.0) 1_000_000_000.0 / avgNs else 0.0
        val p95Idx = ((count - 1) * 95) / 100
        val p95Ms = sorted[p95Idx].toDouble() / 1_000_000.0
        return DesktopFramePacingSnapshot(
            presentedFps = fps,
            p95IntervalMs = p95Ms,
            zeroCopyActive = lastZeroCopy,
            sampleCount = count,
        )
    }
}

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

private data class PublishedZeroCopyFrame(
    val seq: Long,
    val ntHandle: Long,
    val width: Int,
    val height: Int,
    val slotIdx: Int,
    val generation: Long,
)

private class ActiveDrawSlotHolder {
    var slot: ComposeVideoFrameSlot? = null
    var seq: Long = 0L
}

private class ZeroCopySlotEntry(
    val ntHandle: Long,
    val width: Int,
    val height: Int,
    val generation: Long,
    val d3d12ResourcePtr: Long,
    val renderTarget: BackendRenderTarget,
    val surface: Surface,
    var lastObservedSeq: Long = -1L,
    var cachedSnapshot: Image? = null,
) {
    fun closeSkiaObjects() {
        runCatching {
            cachedSnapshot?.let { img ->
                cachedSnapshot = null
                if (!img.isClosed) img.close()
            }
        }
        runCatching {
            if (!surface.isClosed) surface.close()
        }
        runCatching {
            if (!renderTarget.isClosed) renderTarget.close()
        }
    }

    fun closeDeferred() {
        if (SwingUtilities.isEventDispatchThread()) {
            closeSkiaObjects()
        } else {
            SwingUtilities.invokeLater { closeSkiaObjects() }
        }
        if (d3d12ResourcePtr != 0L) {
            ZeroCopyDeferredReleaseExecutor.schedule(
                { runCatching { NativePlayerBridge.releaseNativeComObject(d3d12ResourcePtr) } },
                DeferredD3d12ReleaseDelayMs,
                TimeUnit.MILLISECONDS,
            )
        }
    }
}

private class ZeroCopyD3d12SurfaceCache {
    private val slots = arrayOfNulls<ZeroCopySlotEntry>(ZeroCopySlotCount)
    private var lastContext: DirectContext? = null

    fun acquireImage(
        directContext: DirectContext,
        d3d12DevicePtr: Long,
        frame: PublishedZeroCopyFrame,
    ): Image? {
        if (d3d12DevicePtr == 0L || frame.ntHandle == 0L) return null
        val idx = frame.slotIdx
        if (idx !in 0 until ZeroCopySlotCount) return null

        val sameContext = lastContext == directContext
        if (!sameContext) {
            closeAll()
            lastContext = directContext
        }

        val existing = slots[idx]
        if (existing != null &&
            !existing.surface.isClosed &&
            existing.generation == frame.generation &&
            existing.width == frame.width &&
            existing.height == frame.height &&
            existing.ntHandle == frame.ntHandle
        ) {
            val cached = existing.cachedSnapshot
            if (existing.lastObservedSeq == frame.seq && cached != null && !cached.isClosed) {
                return cached
            }
            existing.cachedSnapshot = null
            if (cached != null && !cached.isClosed) {
                runCatching { cached.close() }
            }
            if (existing.lastObservedSeq != frame.seq) {
                runCatching { existing.surface.notifyContentWillChange(ContentChangeMode.DISCARD) }
                existing.lastObservedSeq = frame.seq
            }
            val fresh = runCatching { existing.surface.makeImageSnapshot() }.getOrNull()
            existing.cachedSnapshot = fresh
            return fresh
        }

        if (existing != null) {
            slots[idx] = null
            existing.closeDeferred()
        }
        for (otherIdx in slots.indices) {
            if (otherIdx == idx) continue
            val other = slots[otherIdx]
            if (other != null && other.generation != frame.generation) {
                slots[otherIdx] = null
                other.closeDeferred()
            }
        }

        val resPtr = runCatching {
            NativePlayerBridge.openSharedD3d12Resource(d3d12DevicePtr, frame.ntHandle)
        }.getOrDefault(0L)
        if (resPtr == 0L) {
            return null
        }

        val rt = runCatching {
            BackendRenderTarget.makeDirect3D(
                width = frame.width,
                height = frame.height,
                texturePtr = resPtr,
                format = DxgiFormatR8G8B8A8Unorm,
                sampleCnt = 1,
                levelCnt = 1,
            )
        }.getOrNull()
        if (rt == null) {
            runCatching { NativePlayerBridge.releaseNativeComObject(resPtr) }
            return null
        }

        val surface = runCatching {
            Surface.makeFromBackendRenderTarget(
                context = directContext,
                rt = rt,
                origin = SurfaceOrigin.TOP_LEFT,
                colorFormat = SurfaceColorFormat.RGBA_8888,
                colorSpace = ColorSpace.sRGB,
                surfaceProps = null,
            )
        }.getOrNull()
        if (surface == null) {
            runCatching { rt.close() }
            runCatching { NativePlayerBridge.releaseNativeComObject(resPtr) }
            return null
        }

        val initialSnapshot = runCatching { surface.makeImageSnapshot() }.getOrNull()
        slots[idx] = ZeroCopySlotEntry(
            ntHandle = frame.ntHandle,
            width = frame.width,
            height = frame.height,
            generation = frame.generation,
            d3d12ResourcePtr = resPtr,
            renderTarget = rt,
            surface = surface,
            lastObservedSeq = frame.seq,
            cachedSnapshot = initialSnapshot,
        )
        return initialSnapshot
    }

    fun closeAll() {
        val toClose = synchronized(this) {
            var any = false
            for (i in slots.indices) {
                if (slots[i] != null) {
                    any = true
                    break
                }
            }
            if (!any) {
                emptyList()
            } else {
                buildList {
                    for (i in slots.indices) {
                        slots[i]?.let { add(it) }
                        slots[i] = null
                    }
                }
            }
        }
        for (entry in toClose) {
            entry.closeDeferred()
        }
    }

    fun dispose() {
        closeAll()
        lastContext = null
    }
}

private class GpuVideoSurfaceHolder {
    var surface: Surface? = null
    var width: Int = 0
    var height: Int = 0
    var lastUploadedSeq: Long = 0L
    var boundedContext: DirectContext? = null
    var savedResourceCacheLimit: Long? = null

    fun ensureBoundedCache(directContext: DirectContext) {
        if (boundedContext == directContext) return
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

    fun ensureSurface(directContext: DirectContext, imageInfo: ImageInfo, w: Int, h: Int): Surface? {
        val sameContext = boundedContext == directContext
        ensureBoundedCache(directContext)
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

internal fun computeCenteredVideoRect(
    frameW: Int,
    frameH: Int,
    canvasW: Float,
    canvasH: Float,
): Rect {
    if (frameW <= 0 || frameH <= 0 || canvasW <= 0f || canvasH <= 0f) {
        return Rect.makeWH(canvasW.coerceAtLeast(1f), canvasH.coerceAtLeast(1f))
    }
    val scale = minOf(canvasW / frameW.toFloat(), canvasH / frameH.toFloat())
    val dstW = (frameW.toFloat() * scale).coerceAtLeast(1f)
    val dstH = (frameH.toFloat() * scale).coerceAtLeast(1f)
    val left = (canvasW - dstW) * 0.5f
    val top = (canvasH - dstH) * 0.5f
    return Rect.makeXYWH(left, top, dstW, dstH)
}

/**
 * Draws libmpv video frames directly inside Compose's own Skia surface via zero-copy D3D11/D3D12
 * shared GPU textures (with automatic lock-free triple-buffered PBO fallback) so Discord, OBS,
 * Zoom, and Windows Graphics Capture capture both 4K60 video and UI cleanly with near-zero CPU overhead.
 */
@Composable
internal fun DesktopComposeVideoSurface(
    controller: NativePlayerController,
    sourceKey: String,
    modifier: Modifier = Modifier,
    onFirstFrameDrawn: (() -> Unit)? = null,
) {
    val frameTick = remember(controller) { mutableIntStateOf(0) }
    val latestPublished = remember(controller) { AtomicReference<PublishedVideoFrame?>(null) }
    val latestZeroCopyFrame = remember(controller) { AtomicReference<PublishedZeroCopyFrame?>(null) }
    val activeZeroCopyRef = remember(controller) { AtomicReference<PublishedZeroCopyFrame?>(null) }
    val recycleQueue = remember(controller) { ConcurrentLinkedQueue<ComposeVideoFrameSlot>() }
    val activeHolder = remember(controller) { ActiveDrawSlotHolder() }
    val redrawPending = remember(controller) { AtomicBoolean(false) }
    val gpuHolder = remember(controller) { GpuVideoSurfaceHolder() }
    val zeroCopyCache = remember(controller) { ZeroCopyD3d12SurfaceCache() }
    val d3d12HandlesRef = remember(controller) { AtomicReference<SkikoD3d12Handles?>(null) }
    val zeroCopyInitAttempted = remember(controller) { AtomicBoolean(false) }
    val firstFrameReported = remember(controller, sourceKey) { AtomicBoolean(false) }
    val latestOnFirstFrameDrawn = rememberUpdatedState(onFirstFrameDrawn)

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
        DesktopFramePacingTracker.reset()
        latestZeroCopyFrame.set(null)
        activeZeroCopyRef.set(null)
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
            zeroCopyCache.dispose()
            d3d12HandlesRef.set(null)
            gpuHolder.dispose()
        }
    }

    LaunchedEffect(controller, sourceKey) {
        clearSlots()
        d3d12HandlesRef.set(null)
        zeroCopyInitAttempted.set(false)
        var workSlot: ComposeVideoFrameSlot? = null
        var lastSeq = 0L
        val meta = LongArray(3)
        val zcMeta = LongArray(5)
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

                    val zcSeq = controller.getZeroCopyFrameMeta(lastSeq, zcMeta)
                    if (zcSeq > 0L) {
                        val publishedZc = PublishedZeroCopyFrame(
                            seq = zcSeq,
                            ntHandle = zcMeta[0],
                            width = zcMeta[1].toInt(),
                            height = zcMeta[2].toInt(),
                            slotIdx = zcMeta[3].toInt(),
                            generation = zcMeta[4],
                        )
                        latestZeroCopyFrame.set(publishedZc)
                        latestPublished.getAndSet(null)?.let { recycleOrClose(it.slot) }
                        lastSeq = zcSeq
                        if (redrawPending.compareAndSet(false, true)) {
                            SwingUtilities.invokeLater {
                                redrawPending.set(false)
                                frameTick.intValue++
                            }
                        }
                        continue
                    } else if (zcSeq == 0L) {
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
            zeroCopyCache.dispose()
            if (SwingUtilities.isEventDispatchThread()) {
                gpuHolder.closeSurfaceOnly()
            } else {
                SwingUtilities.invokeLater { gpuHolder.closeSurfaceOnly() }
            }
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
                withContext(Dispatchers.IO) {
                    controller.setCaptureTargetSize(widthPx, heightPx)
                }
                sentInitialTarget = true
            }
        }

        Canvas(modifier = Modifier.fillMaxSize()) {
            frameTick.intValue

            val incomingZc = latestZeroCopyFrame.getAndSet(null)
            if (incomingZc != null) {
                activeZeroCopyRef.set(incomingZc)
            }
            val incoming = latestPublished.getAndSet(null)
            if (incoming != null) {
                val previousActive = activeHolder.slot
                activeHolder.slot = incoming.slot
                activeHolder.seq = incoming.seq
                if (previousActive != null && previousActive !== incoming.slot) {
                    recycleOrClose(previousActive)
                }
            }

            var drewOnGpuSurface = false
            drawIntoCanvas { composeCanvas ->
                val nativeCanvas = composeCanvas.nativeCanvas

                var handles = d3d12HandlesRef.get()
                if (handles != null && handles.directContext.isClosed) {
                    d3d12HandlesRef.set(null)
                    handles = null
                }
                if (handles == null) {
                    val resolved = DesktopSkikoD3d12Bridge.resolveHandles()
                    if (resolved != null) {
                        d3d12HandlesRef.set(resolved)
                        handles = resolved
                        if (zeroCopyInitAttempted.compareAndSet(false, true)) {
                            val adapterPtr = resolved.adapterPtr
                            ZeroCopyDeferredReleaseExecutor.execute {
                                if (!controller.isReleasing) {
                                    controller.enableZeroCopyCapture(adapterPtr)
                                }
                            }
                        }
                    }
                }

                val zcFrame = activeZeroCopyRef.get()
                if (zcFrame != null && handles != null && !handles.directContext.isClosed) {
                    gpuHolder.ensureBoundedCache(handles.directContext)
                    val zcImage = zeroCopyCache.acquireImage(
                        directContext = handles.directContext,
                        d3d12DevicePtr = handles.d3d12DevicePtr,
                        frame = zcFrame,
                    )
                    if (zcImage != null && !zcImage.isClosed) {
                        val ok = runCatching {
                            val dstRect = computeCenteredVideoRect(
                                frameW = zcFrame.width,
                                frameH = zcFrame.height,
                                canvasW = size.width,
                                canvasH = size.height,
                            )
                            nativeCanvas.drawImageRect(
                                zcImage,
                                Rect.makeWH(zcFrame.width.toFloat(), zcFrame.height.toFloat()),
                                dstRect,
                                SamplingMode.LINEAR,
                                null,
                                false,
                            )
                            true
                        }.getOrDefault(false)
                        if (ok) {
                            drewOnGpuSurface = true
                        } else {
                            activeZeroCopyRef.set(null)
                            zeroCopyCache.closeAll()
                            controller.disableZeroCopyCapture()
                        }
                    } else {
                        activeZeroCopyRef.set(null)
                        zeroCopyCache.closeAll()
                        controller.disableZeroCopyCapture()
                    }
                }

                if (!drewOnGpuSurface) {
                    val recordingContext = runCatching { nativeCanvas.recordingContext }.getOrNull()
                    if (recordingContext != null && !recordingContext.isClosed) {
                        gpuHolder.ensureBoundedCache(recordingContext)
                        val slot = activeHolder.slot
                        val slotSeq = activeHolder.seq
                        if (slot != null && !slot.bitmap.isClosed) {
                            val gpuSurface = gpuHolder.ensureSurface(
                                directContext = recordingContext,
                                imageInfo = slot.bitmap.imageInfo,
                                w = slot.width,
                                h = slot.height,
                            )
                            if (gpuSurface != null) {
                                if (gpuHolder.lastUploadedSeq != slotSeq) {
                                    gpuSurface.writePixels(slot.bitmap, 0, 0)
                                    gpuHolder.lastUploadedSeq = slotSeq
                                }
                                val dstRect = computeCenteredVideoRect(
                                    frameW = slot.width,
                                    frameH = slot.height,
                                    canvasW = size.width,
                                    canvasH = size.height,
                                )
                                val sx = dstRect.width / slot.width.toFloat()
                                val sy = dstRect.height / slot.height.toFloat()
                                nativeCanvas.save()
                                nativeCanvas.translate(dstRect.left, dstRect.top)
                                nativeCanvas.scale(sx, sy)
                                gpuSurface.draw(nativeCanvas, 0, 0, SamplingMode.LINEAR, null)
                                nativeCanvas.restore()
                                drewOnGpuSurface = true
                            }
                        }
                    }
                }
            }

            if (!drewOnGpuSurface) {
                val slot = activeHolder.slot ?: return@Canvas
                if (slot.bitmap.isClosed) return@Canvas
                val dstRect = computeCenteredVideoRect(
                    frameW = slot.width,
                    frameH = slot.height,
                    canvasW = size.width,
                    canvasH = size.height,
                )
                val dstX = dstRect.left.roundToInt()
                val dstY = dstRect.top.roundToInt()
                val dstW = dstRect.width.roundToInt().coerceAtLeast(1)
                val dstH = dstRect.height.roundToInt().coerceAtLeast(1)
                drawImage(
                    image = slot.image,
                    dstOffset = IntOffset(dstX, dstY),
                    dstSize = IntSize(dstW, dstH),
                    filterQuality = FilterQuality.Low,
                )
            }
            if (firstFrameReported.compareAndSet(false, true)) {
                latestOnFirstFrameDrawn.value?.invoke()
            }
            val zcSeq = activeZeroCopyRef.get()?.seq ?: 0L
            if (zcSeq > 0L) {
                DesktopFramePacingTracker.recordFrame(seq = zcSeq, zeroCopy = true)
                DesktopComposeVideoSurfaceDiagnostics.onFrameDrawn?.invoke(zcSeq, true)
            } else if (activeHolder.seq > 0L) {
                DesktopFramePacingTracker.recordFrame(seq = activeHolder.seq, zeroCopy = false)
                DesktopComposeVideoSurfaceDiagnostics.onFrameDrawn?.invoke(activeHolder.seq, false)
            }
        }
    }
}
