package com.nuvio.app.features.settings

import com.nuvio.app.features.p2p.P2pTorrentProfile
import kotlin.concurrent.Volatile
import kotlinx.coroutines.flow.StateFlow

enum class DesktopP2pSpeedProfile(
    val label: String,
    val description: String,
) {
    Safe(
        label = "Safe",
        description = "Router-friendly, streams 1080p/4K cleanly (80 peers · 256 MiB readahead · uTP).",
    ),
    Balanced(
        label = "Balanced",
        description = "High stability and fast startup — beats Stremio Fast (250 peers · 512 MiB · uTP).",
    ),
    Fast(
        label = "Fast (Recommended)",
        description = "Beats Stremio Ultra Fast for 4K HDR & remuxes (450 peers · 768 MiB · uTP).",
    ),
    Turbo(
        label = "Turbo",
        description = "Maximum fiber saturation for huge 4K remuxes (550 peers · 1 GiB · uTP).",
    ),
    Custom(
        label = "Custom",
        description = "Custom peer limit, engine readahead, request queue, and uTP settings.",
    ),
}

enum class DesktopP2pConnectionLimit(
    val label: String,
    val connections: Int,
) {
    Peers80("80 peers (Safe floor)", 80),
    Peers150("150 peers", 150),
    Peers250("250 peers", 250),
    Peers400("400 peers", 400),
    Peers500("500 peers", 500),
    Peers600("600 peers (Max)", 600),
}

enum class DesktopP2pReadaheadWindow(
    val label: String,
    val mib: Int,
) {
    Mib128("128 MiB (Light floor)", 128),
    Mib256("256 MiB", 256),
    Mib512("512 MiB", 512),
    Mib768("768 MiB (Recommended)", 768),
    Mib1024("1 GiB (Maximum)", 1024),
}

enum class DesktopP2pRequestQueueMode(
    val label: String,
    val shortLabel: String,
    val maxOutRequestQueue: Int,
    val requestQueueTimeSeconds: Int,
    val defaultConnectionSpeed: Int,
    val defaultConnectBoost: Int,
    val defaultRequestTimeoutSeconds: Int,
    val defaultHandshakeTimeoutSeconds: Int,
    val defaultMaxQueuedDiskMib: Int,
    val defaultAioThreads: Int,
    val defaultCriticalWindowMib: Int,
    val defaultCriticalPieceLimit: Int,
    val defaultPlaybackWindowMib: Int,
) {
    Standard(
        label = "Standard (192)",
        shortLabel = "Standard",
        maxOutRequestQueue = 192,
        requestQueueTimeSeconds = 1,
        defaultConnectionSpeed = 50,
        defaultConnectBoost = 50,
        defaultRequestTimeoutSeconds = 6,
        defaultHandshakeTimeoutSeconds = 20,
        defaultMaxQueuedDiskMib = 16,
        defaultAioThreads = 4,
        defaultCriticalWindowMib = 12,
        defaultCriticalPieceLimit = 24,
        defaultPlaybackWindowMib = 48,
    ),
    High(
        label = "High (256)",
        shortLabel = "High",
        maxOutRequestQueue = 256,
        requestQueueTimeSeconds = 1,
        defaultConnectionSpeed = 150,
        defaultConnectBoost = 150,
        defaultRequestTimeoutSeconds = 6,
        defaultHandshakeTimeoutSeconds = 25,
        defaultMaxQueuedDiskMib = 32,
        defaultAioThreads = 8,
        defaultCriticalWindowMib = 24,
        defaultCriticalPieceLimit = 32,
        defaultPlaybackWindowMib = 64,
    ),
    Max(
        label = "Max (384)",
        shortLabel = "Max",
        maxOutRequestQueue = 384,
        requestQueueTimeSeconds = 2,
        defaultConnectionSpeed = 250,
        defaultConnectBoost = 250,
        defaultRequestTimeoutSeconds = 6,
        defaultHandshakeTimeoutSeconds = 25,
        defaultMaxQueuedDiskMib = 48,
        defaultAioThreads = 8,
        defaultCriticalWindowMib = 32,
        defaultCriticalPieceLimit = 48,
        defaultPlaybackWindowMib = 96,
    ),
}

data class DesktopP2pTuningState(
    val speedProfile: DesktopP2pSpeedProfile = DesktopP2pSpeedProfile.Fast,
    val basePreset: DesktopP2pSpeedProfile = DesktopP2pSpeedProfile.Fast,
    val maxConnections: Int = 450,
    val connectionSpeed: Int = 250,
    val torrentConnectBoost: Int = 250,
    val requestQueueMode: DesktopP2pRequestQueueMode = DesktopP2pRequestQueueMode.High,
    val requestTimeoutSeconds: Int = 6,
    val peerConnectTimeoutSeconds: Int = 5,
    val handshakeTimeoutSeconds: Int = 25,
    val enableUtp: Boolean = true,
    val maxQueuedDiskMib: Int = 32,
    val aioThreads: Int = 8,
    val criticalWindowMib: Int = 48,
    val criticalPieceLimit: Int = 48,
    val playbackWindowMib: Int = 128,
    val readaheadMaxMib: Int = 768,
) {
    fun clamped(): DesktopP2pTuningState {
        val safePreset = if (basePreset == DesktopP2pSpeedProfile.Custom) {
            DesktopP2pSpeedProfile.Fast
        } else {
            basePreset
        }
        val safeReadahead = readaheadMaxMib.coerceIn(128, 1024)
        val safePlayback = playbackWindowMib.coerceIn(48, minOf(160, safeReadahead))
        val safeCritical = criticalWindowMib.coerceIn(12, minOf(64, safePlayback))
        return copy(
            basePreset = safePreset,
            maxConnections = maxConnections.coerceIn(80, 600),
            connectionSpeed = connectionSpeed.coerceIn(40, 300),
            torrentConnectBoost = torrentConnectBoost.coerceIn(40, 300),
            requestTimeoutSeconds = requestTimeoutSeconds.coerceIn(6, 15),
            peerConnectTimeoutSeconds = peerConnectTimeoutSeconds.coerceIn(3, 10),
            handshakeTimeoutSeconds = handshakeTimeoutSeconds.coerceIn(15, 30),
            maxQueuedDiskMib = maxQueuedDiskMib.coerceIn(16, 64),
            aioThreads = aioThreads.coerceIn(4, 12),
            criticalWindowMib = safeCritical,
            criticalPieceLimit = criticalPieceLimit.coerceIn(16, 64),
            playbackWindowMib = safePlayback,
            readaheadMaxMib = safeReadahead,
        )
    }

    val fallbackTorrentProfile: P2pTorrentProfile
        get() = when (speedProfile) {
            DesktopP2pSpeedProfile.Safe -> P2pTorrentProfile.SOFT
            DesktopP2pSpeedProfile.Balanced -> P2pTorrentProfile.BALANCED
            DesktopP2pSpeedProfile.Fast,
            DesktopP2pSpeedProfile.Turbo -> P2pTorrentProfile.FAST
            DesktopP2pSpeedProfile.Custom -> when {
                maxConnections <= 100 -> P2pTorrentProfile.SOFT
                maxConnections <= 250 -> P2pTorrentProfile.BALANCED
                else -> P2pTorrentProfile.FAST
            }
        }

    val readaheadShortLabel: String
        get() = if (readaheadMaxMib >= 1024) "1 GiB" else "$readaheadMaxMib MiB"

    val summaryLabel: String
        get() {
            val utp = if (enableUtp) "uTP On" else "TCP Only"
            return "$maxConnections peers · $readaheadShortLabel readahead · ${requestQueueMode.shortLabel} queue · $utp"
        }

    val closestConnectionOption: DesktopP2pConnectionLimit
        get() = DesktopP2pConnectionLimit.entries.minBy { kotlin.math.abs(it.connections - maxConnections) }

    val closestReadaheadOption: DesktopP2pReadaheadWindow
        get() = DesktopP2pReadaheadWindow.entries.minBy { kotlin.math.abs(it.mib - readaheadMaxMib) }
}

internal fun desktopP2pTuningForPreset(preset: DesktopP2pSpeedProfile): DesktopP2pTuningState = when (preset) {
    DesktopP2pSpeedProfile.Safe -> DesktopP2pTuningState(
        speedProfile = DesktopP2pSpeedProfile.Safe,
        basePreset = DesktopP2pSpeedProfile.Safe,
        maxConnections = 80,
        connectionSpeed = 50,
        torrentConnectBoost = 50,
        requestQueueMode = DesktopP2pRequestQueueMode.Standard,
        requestTimeoutSeconds = 6,
        peerConnectTimeoutSeconds = 5,
        handshakeTimeoutSeconds = 20,
        enableUtp = true,
        maxQueuedDiskMib = 16,
        aioThreads = 4,
        criticalWindowMib = 12,
        criticalPieceLimit = 24,
        playbackWindowMib = 48,
        readaheadMaxMib = 256,
    )
    DesktopP2pSpeedProfile.Balanced -> DesktopP2pTuningState(
        speedProfile = DesktopP2pSpeedProfile.Balanced,
        basePreset = DesktopP2pSpeedProfile.Balanced,
        maxConnections = 250,
        connectionSpeed = 150,
        torrentConnectBoost = 150,
        requestQueueMode = DesktopP2pRequestQueueMode.Standard,
        requestTimeoutSeconds = 6,
        peerConnectTimeoutSeconds = 5,
        handshakeTimeoutSeconds = 25,
        enableUtp = true,
        maxQueuedDiskMib = 32,
        aioThreads = 8,
        criticalWindowMib = 24,
        criticalPieceLimit = 32,
        playbackWindowMib = 64,
        readaheadMaxMib = 512,
    )
    DesktopP2pSpeedProfile.Fast,
    DesktopP2pSpeedProfile.Custom -> DesktopP2pTuningState(
        speedProfile = DesktopP2pSpeedProfile.Fast,
        basePreset = DesktopP2pSpeedProfile.Fast,
        maxConnections = 450,
        connectionSpeed = 250,
        torrentConnectBoost = 250,
        requestQueueMode = DesktopP2pRequestQueueMode.High,
        requestTimeoutSeconds = 6,
        peerConnectTimeoutSeconds = 5,
        handshakeTimeoutSeconds = 25,
        enableUtp = true,
        maxQueuedDiskMib = 32,
        aioThreads = 8,
        criticalWindowMib = 48,
        criticalPieceLimit = 48,
        playbackWindowMib = 128,
        readaheadMaxMib = 768,
    )
    DesktopP2pSpeedProfile.Turbo -> DesktopP2pTuningState(
        speedProfile = DesktopP2pSpeedProfile.Turbo,
        basePreset = DesktopP2pSpeedProfile.Turbo,
        maxConnections = 550,
        connectionSpeed = 300,
        torrentConnectBoost = 300,
        requestQueueMode = DesktopP2pRequestQueueMode.Max,
        requestTimeoutSeconds = 8,
        peerConnectTimeoutSeconds = 5,
        handshakeTimeoutSeconds = 25,
        enableUtp = true,
        maxQueuedDiskMib = 48,
        aioThreads = 8,
        criticalWindowMib = 48,
        criticalPieceLimit = 64,
        playbackWindowMib = 128,
        readaheadMaxMib = 1024,
    )
}

enum class DesktopP2pUploadCap(
    val label: String,
    val bytesPerSecond: Long,
) {
    Disabled("Disabled (0 KB/s)", 0L),
    Kib128("128 KiB/s", 128L * 1024L),
    Kib256("256 KiB/s (WiFi Recommended)", 256L * 1024L),
    Kib512("512 KiB/s", 512L * 1024L),
    Mib1("1 MiB/s", 1024L * 1024L),
    Mib5("5 MiB/s", 5L * 1024L * 1024L),
    Unlimited("Unlimited (Fiber)", -1L),
}

enum class DesktopPreloadBufferTarget(
    val label: String,
    val mib: Int,
) {
    Mib512("512 MiB (Light)", 512),
    Mib1536("1.5 GiB (Recommended)", 1536),
    Mib3072("3.0 GiB (Aggressive)", 3072),
}

enum class DesktopCacheMaxAge(
    val label: String,
    val ageMs: Long,
) {
    Hours12("12 Hours", 12L * 60L * 60L * 1000L),
    Hours24("24 Hours (Recommended)", 24L * 60L * 60L * 1000L),
    Days3("3 Days", 3L * 24L * 60L * 60L * 1000L),
    Days7("7 Days", 7L * 24L * 60L * 60L * 1000L),
}

data class DesktopDiskCacheBreakdown(
    val p2pPayloadBytes: Long = 0L,
    val mpvDemuxerBytes: Long = 0L,
    val httpAndImageBytes: Long = 0L,
    val isMeasuring: Boolean = false,
    val isClearing: Boolean = false,
    val hasMeasurement: Boolean = false,
) {
    val totalBytes: Long
        get() = (p2pPayloadBytes + mpvDemuxerBytes + httpAndImageBytes).coerceAtLeast(0L)
}

data class DesktopPerformanceUiState(
    val p2pTuning: DesktopP2pTuningState = desktopP2pTuningForPreset(DesktopP2pSpeedProfile.Fast),
    val uploadCap: DesktopP2pUploadCap = DesktopP2pUploadCap.Kib256,
    val preloadBufferTarget: DesktopPreloadBufferTarget = DesktopPreloadBufferTarget.Mib1536,
    val cacheMaxAge: DesktopCacheMaxAge = DesktopCacheMaxAge.Hours24,
    val diskBreakdown: DesktopDiskCacheBreakdown = DesktopDiskCacheBreakdown(),
)

internal interface DesktopPerformanceController {
    val uiState: StateFlow<DesktopPerformanceUiState>

    fun setP2pSpeedProfile(profile: DesktopP2pSpeedProfile) {}
    fun setP2pMaxConnections(limit: DesktopP2pConnectionLimit) {}
    fun setP2pReadaheadWindow(window: DesktopP2pReadaheadWindow) {}
    fun setP2pRequestQueueMode(mode: DesktopP2pRequestQueueMode) {}
    fun setP2pUtpEnabled(enabled: Boolean) {}
    fun resetP2pTuningToPreset() {}
    fun setUploadCap(cap: DesktopP2pUploadCap)
    fun setPreloadBufferTarget(target: DesktopPreloadBufferTarget)
    fun setCacheMaxAge(age: DesktopCacheMaxAge)
    fun refreshDiskBreakdown()
    fun warmUpP2pEngine() {}
    suspend fun clearAllDesktopCaches(): Result<Long>
}

internal object DesktopPerformanceControlRegistry {
    @Volatile
    var current: DesktopPerformanceController? = null
}

internal fun formatDesktopCacheSize(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    val gib = 1024.0 * 1024.0 * 1024.0
    val mib = 1024.0 * 1024.0
    val kib = 1024.0
    return when {
        safe >= gib -> "${kotlin.math.round(safe / gib * 100.0) / 100.0} GB"
        safe >= mib -> "${kotlin.math.round(safe / mib * 10.0) / 10.0} MB"
        safe >= kib -> "${kotlin.math.round(safe / kib * 10.0) / 10.0} KB"
        else -> "$safe B"
    }
}
