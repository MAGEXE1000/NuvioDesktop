package com.nuvio.app.features.settings

import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.p2p.P2pSettingsRepository
import com.nuvio.app.features.p2p.P2pStreamingEngine
import com.nuvio.app.features.p2p.P2pStreamingState
import com.nuvio.app.features.p2p.P2pTorrentProfile
import com.nuvio.app.features.p2p.desktopAllocatedDirectoryBytes
import com.nuvio.app.features.p2p.toEngineTuningConfig
import com.nuvio.app.features.p2p.writeDesktopEngineTuningFile
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.player.desktop.NativePlayerBridge
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val DesktopP2pTuningSchemaVersionKey = "p2p_tuning_schema_version"
internal const val CurrentDesktopP2pTuningSchemaVersion = 6

internal data class ResolvedStoredUploadCap(
    val uploadCap: DesktopP2pUploadCap,
    val shouldPersist: Boolean,
)

internal fun resolveStoredDesktopUploadCap(
    rawUploadCapName: String?,
    storedSchemaVersion: Int,
): ResolvedStoredUploadCap {
    val parsed = rawUploadCapName
        ?.let { raw -> DesktopP2pUploadCap.entries.firstOrNull { it.name == raw } }
    if (parsed == null) {
        return ResolvedStoredUploadCap(
            uploadCap = DesktopP2pUploadCap.Kib256,
            shouldPersist = true,
        )
    }
    if (storedSchemaVersion < 5 &&
        (parsed == DesktopP2pUploadCap.Unlimited || parsed == DesktopP2pUploadCap.Mib1)
    ) {
        return ResolvedStoredUploadCap(
            uploadCap = DesktopP2pUploadCap.Kib256,
            shouldPersist = true,
        )
    }
    return ResolvedStoredUploadCap(
        uploadCap = parsed,
        shouldPersist = false,
    )
}

internal data class ResolvedStoredP2pTuning(
    val tuning: DesktopP2pTuningState,
    val shouldPersistTuning: Boolean,
    val shouldStampSchemaOnly: Boolean,
    val shouldSyncFallbackProfile: Boolean,
)

/**
 * Resolves persisted desktop P2P tuning with a one-time v1 -> v2 upgrade for legacy default
 * `Balanced` profiles:
 * - Pre-tuning installs (`rawProfileName == null`) map legacy default `BALANCED` and `FAST` to
 *   `Fast (Recommended)` (450 peers) while preserving an explicit `SOFT -> Safe` choice.
 * - Schema v1 installs stuck on `Balanced` (auto-migrated from legacy upstream default `BALANCED`)
 *   upgrade smoothly to `Fast (Recommended)` once, stamping schema v2.
 * - Any explicit `Safe`, `Turbo`, `Custom`, or post-v2 `Balanced` selection is never overridden.
 */
internal fun resolveStoredDesktopP2pTuning(
    rawProfileName: String?,
    storedSchemaVersion: Int,
    legacyTorrentProfile: P2pTorrentProfile,
    readCustomField: (String) -> String?,
): ResolvedStoredP2pTuning {
    val rawProfile = rawProfileName
        ?.let { raw -> DesktopP2pSpeedProfile.entries.firstOrNull { it.name == raw } }
    if (rawProfile == null) {
        val migratedPreset = when (legacyTorrentProfile) {
            P2pTorrentProfile.SOFT -> DesktopP2pSpeedProfile.Safe
            P2pTorrentProfile.BALANCED -> DesktopP2pSpeedProfile.Fast
            P2pTorrentProfile.FAST -> DesktopP2pSpeedProfile.Fast
        }
        val tuning = desktopP2pTuningForPreset(migratedPreset)
        return ResolvedStoredP2pTuning(
            tuning = tuning,
            shouldPersistTuning = true,
            shouldStampSchemaOnly = false,
            shouldSyncFallbackProfile = tuning.fallbackTorrentProfile != legacyTorrentProfile,
        )
    }
    if (rawProfile == DesktopP2pSpeedProfile.Balanced && storedSchemaVersion < 2) {
        val upgraded = desktopP2pTuningForPreset(DesktopP2pSpeedProfile.Fast)
        return ResolvedStoredP2pTuning(
            tuning = upgraded,
            shouldPersistTuning = true,
            shouldStampSchemaOnly = false,
            shouldSyncFallbackProfile = true,
        )
    }
    val needsSchemaStamp = storedSchemaVersion < CurrentDesktopP2pTuningSchemaVersion
    if (rawProfile == DesktopP2pSpeedProfile.Fast && storedSchemaVersion < CurrentDesktopP2pTuningSchemaVersion) {
        return ResolvedStoredP2pTuning(
            tuning = desktopP2pTuningForPreset(DesktopP2pSpeedProfile.Fast),
            shouldPersistTuning = true,
            shouldStampSchemaOnly = false,
            shouldSyncFallbackProfile = false,
        )
    }
    if (rawProfile != DesktopP2pSpeedProfile.Custom) {
        return ResolvedStoredP2pTuning(
            tuning = desktopP2pTuningForPreset(rawProfile),
            shouldPersistTuning = false,
            shouldStampSchemaOnly = needsSchemaStamp,
            shouldSyncFallbackProfile = false,
        )
    }
    val basePreset = readCustomField("p2p_base_preset")
        ?.let { raw -> DesktopP2pSpeedProfile.entries.firstOrNull { it.name == raw } }
        ?.takeUnless { it == DesktopP2pSpeedProfile.Custom }
        ?: DesktopP2pSpeedProfile.Fast
    val defaults = desktopP2pTuningForPreset(basePreset)
    val queueMode = readCustomField("p2p_request_queue_mode")
        ?.let { raw -> DesktopP2pRequestQueueMode.entries.firstOrNull { it.name == raw } }
        ?: defaults.requestQueueMode
    val customTuning = defaults.copy(
        speedProfile = DesktopP2pSpeedProfile.Custom,
        basePreset = basePreset,
        maxConnections = readCustomField("p2p_max_connections")?.toIntOrNull() ?: defaults.maxConnections,
        connectionSpeed = readCustomField("p2p_connection_speed")?.toIntOrNull() ?: defaults.connectionSpeed,
        torrentConnectBoost = readCustomField("p2p_connect_boost")?.toIntOrNull() ?: defaults.torrentConnectBoost,
        requestQueueMode = queueMode,
        requestTimeoutSeconds = readCustomField("p2p_request_timeout_sec")?.toIntOrNull() ?: defaults.requestTimeoutSeconds,
        handshakeTimeoutSeconds = readCustomField("p2p_handshake_timeout_sec")?.toIntOrNull() ?: defaults.handshakeTimeoutSeconds,
        enableUtp = readCustomField("p2p_enable_utp")?.toBooleanStrictOrNull() ?: defaults.enableUtp,
        maxQueuedDiskMib = readCustomField("p2p_max_queued_disk_mib")?.toIntOrNull() ?: defaults.maxQueuedDiskMib,
        aioThreads = readCustomField("p2p_aio_threads")?.toIntOrNull() ?: defaults.aioThreads,
        criticalWindowMib = readCustomField("p2p_critical_window_mib")?.toIntOrNull() ?: defaults.criticalWindowMib,
        criticalPieceLimit = readCustomField("p2p_critical_piece_limit")?.toIntOrNull() ?: defaults.criticalPieceLimit,
        playbackWindowMib = readCustomField("p2p_playback_window_mib")?.toIntOrNull() ?: defaults.playbackWindowMib,
        readaheadMaxMib = readCustomField("p2p_readahead_max_mib")?.toIntOrNull() ?: defaults.readaheadMaxMib,
    ).clamped()
    return ResolvedStoredP2pTuning(
        tuning = customTuning,
        shouldPersistTuning = false,
        shouldStampSchemaOnly = needsSchemaStamp,
        shouldSyncFallbackProfile = false,
    )
}

internal object DesktopPerformanceControl : DesktopPerformanceController {
    private val store by lazy { DesktopStorage.store("nuvio_desktop_perf") }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _uiState = MutableStateFlow(loadStoredState())
    private val engineTuningApplied = AtomicBoolean(false)
    private val startupSettingsApplied = AtomicBoolean(false)
    private val startupApplyLock = Any()
    override val uiState: StateFlow<DesktopPerformanceUiState> = _uiState.asStateFlow()

    fun applyEngineTuningOnStartup() {
        if (engineTuningApplied.get()) return
        synchronized(startupApplyLock) {
            if (engineTuningApplied.get()) return
            val current = _uiState.value
            runCatching {
                val stateDir = DesktopStorage.rootDir.resolve("nuvio-engine/state").toFile()
                writeDesktopEngineTuningFile(stateDir, current.p2pTuning.toEngineTuningConfig())
            }
            engineTuningApplied.set(true)
        }
    }

    fun applyStartupSettings() {
        applyEngineTuningOnStartup()
        if (startupSettingsApplied.get()) return
        synchronized(startupApplyLock) {
            if (startupSettingsApplied.get()) return
            val current = _uiState.value
            runCatching {
                PlayerSettingsRepository.ensureLoaded()
            }
            runCatching {
                NativePlayerBridge.ensureLoaded()
                NativePlayerBridge.setDemuxerMaxMib(current.preloadBufferTarget.mib)
                NativePlayerBridge.setStreamingFriendlyMode(
                    PlayerSettingsRepository.uiState.value.streamingFriendlyMode,
                )
            }
            startupSettingsApplied.set(true)
        }
    }

    override fun setP2pSpeedProfile(profile: DesktopP2pSpeedProfile) {
        if (profile == DesktopP2pSpeedProfile.Custom) {
            val next = _uiState.value.p2pTuning.copy(speedProfile = DesktopP2pSpeedProfile.Custom).clamped()
            applyP2pTuning(next)
            return
        }
        applyP2pTuning(desktopP2pTuningForPreset(profile))
    }

    override fun setP2pMaxConnections(limit: DesktopP2pConnectionLimit) {
        val current = _uiState.value.p2pTuning
        val scaledSpeed = (limit.connections / 2).coerceIn(40, 300)
        val next = current.copy(
            speedProfile = DesktopP2pSpeedProfile.Custom,
            maxConnections = limit.connections,
            connectionSpeed = scaledSpeed,
            torrentConnectBoost = scaledSpeed,
        ).clamped()
        applyP2pTuning(next)
    }

    override fun setP2pReadaheadWindow(window: DesktopP2pReadaheadWindow) {
        val current = _uiState.value.p2pTuning
        val next = current.copy(
            speedProfile = DesktopP2pSpeedProfile.Custom,
            readaheadMaxMib = window.mib,
        ).clamped()
        applyP2pTuning(next)
    }

    override fun setP2pRequestQueueMode(mode: DesktopP2pRequestQueueMode) {
        val current = _uiState.value.p2pTuning
        val next = current.copy(
            speedProfile = DesktopP2pSpeedProfile.Custom,
            requestQueueMode = mode,
            requestTimeoutSeconds = mode.defaultRequestTimeoutSeconds,
            handshakeTimeoutSeconds = mode.defaultHandshakeTimeoutSeconds,
            maxQueuedDiskMib = mode.defaultMaxQueuedDiskMib,
            aioThreads = mode.defaultAioThreads,
            criticalWindowMib = mode.defaultCriticalWindowMib,
            criticalPieceLimit = mode.defaultCriticalPieceLimit,
            playbackWindowMib = mode.defaultPlaybackWindowMib,
        ).clamped()
        applyP2pTuning(next)
    }

    override fun setP2pUtpEnabled(enabled: Boolean) {
        val current = _uiState.value.p2pTuning
        val next = current.copy(
            speedProfile = DesktopP2pSpeedProfile.Custom,
            enableUtp = enabled,
        ).clamped()
        applyP2pTuning(next)
    }

    override fun resetP2pTuningToPreset() {
        val base = _uiState.value.p2pTuning.basePreset
            .takeUnless { it == DesktopP2pSpeedProfile.Custom }
            ?: DesktopP2pSpeedProfile.Fast
        applyP2pTuning(desktopP2pTuningForPreset(base))
    }

    override fun setUploadCap(cap: DesktopP2pUploadCap) {
        _uiState.update { it.copy(uploadCap = cap) }
        runCatching { store.putString("p2p_upload_cap", cap.name) }
        P2pStreamingEngine.invalidateEngineIfIdle()
    }

    override fun setPreloadBufferTarget(target: DesktopPreloadBufferTarget) {
        _uiState.update { it.copy(preloadBufferTarget = target) }
        runCatching { store.putString("preload_buffer_target", target.name) }
        runCatching {
            NativePlayerBridge.ensureLoaded()
            NativePlayerBridge.setDemuxerMaxMib(target.mib)
        }
    }

    override fun setCacheMaxAge(age: DesktopCacheMaxAge) {
        _uiState.update { it.copy(cacheMaxAge = age) }
        runCatching { store.putString("cache_max_age", age.name) }
    }

    override fun refreshDiskBreakdown() {
        scope.launch {
            _uiState.update { it.copy(diskBreakdown = it.diskBreakdown.copy(isMeasuring = true)) }
            val breakdown = computeBreakdown()
            _uiState.update {
                it.copy(
                    diskBreakdown = breakdown.copy(
                        isMeasuring = false,
                        isClearing = false,
                        hasMeasurement = true,
                    ),
                )
            }
        }
    }

    override fun warmUpP2pEngine() {
        P2pStreamingEngine.warmUpEngineAsync()
    }

    override suspend fun clearAllDesktopCaches(): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val activeP2p = P2pStreamingEngine.state.value
            check(activeP2p !is P2pStreamingState.Connecting && activeP2p !is P2pStreamingState.Streaming) {
                "Stop active P2P playback before clearing caches"
            }
            _uiState.update { it.copy(diskBreakdown = it.diskBreakdown.copy(isClearing = true)) }
            try {
                val before = computeBreakdown()
                var reclaimed = 0L

                runCatching {
                    val p2pClear = P2pStreamingEngine.clearCache()
                    reclaimed += p2pClear.reclaimedBytes
                }

                val cacheRoot = DesktopStorage.cacheDir.toFile()
                for (dirName in listOf("mpv-demuxer", "addon_http", "gif-cache")) {
                    val dir = File(cacheRoot, dirName)
                    if (dir.exists()) {
                        dir.listFiles()?.forEach { child ->
                            val childSize = desktopAllocatedDirectoryBytes(child)
                            if (child.deleteRecursively()) {
                                reclaimed += childSize
                            }
                        }
                    }
                }

                runCatching {
                    val imageLoader = SingletonImageLoader.get(PlatformContext.INSTANCE)
                    imageLoader.diskCache?.clear()
                    imageLoader.memoryCache?.clear()
                }

                val after = computeBreakdown()
                val actualFreed = (before.totalBytes - after.totalBytes).coerceAtLeast(0L)
                _uiState.update {
                    it.copy(
                        diskBreakdown = after.copy(
                            isMeasuring = false,
                            isClearing = false,
                            hasMeasurement = true,
                        ),
                    )
                }
                if (actualFreed > 0L) actualFreed else reclaimed
            } catch (error: Throwable) {
                _uiState.update { it.copy(diskBreakdown = it.diskBreakdown.copy(isClearing = false)) }
                throw error
            }
        }
    }

    private fun applyP2pTuning(tuning: DesktopP2pTuningState) {
        val safe = tuning.clamped()
        _uiState.update { it.copy(p2pTuning = safe) }
        persistP2pTuning(safe)
        runCatching { P2pSettingsRepository.setTorrentProfile(safe.fallbackTorrentProfile) }
        scope.launch {
            runCatching {
                val stateDir = DesktopStorage.rootDir.resolve("nuvio-engine/state").toFile()
                writeDesktopEngineTuningFile(stateDir, safe.toEngineTuningConfig())
            }
        }
        P2pStreamingEngine.invalidateEngineIfIdle()
    }

    private fun persistP2pTuning(tuning: DesktopP2pTuningState) {
        runCatching {
            store.putString(DesktopP2pTuningSchemaVersionKey, CurrentDesktopP2pTuningSchemaVersion.toString())
            store.putString("p2p_speed_profile", tuning.speedProfile.name)
            store.putString("p2p_base_preset", tuning.basePreset.name)
            store.putString("p2p_max_connections", tuning.maxConnections.toString())
            store.putString("p2p_connection_speed", tuning.connectionSpeed.toString())
            store.putString("p2p_connect_boost", tuning.torrentConnectBoost.toString())
            store.putString("p2p_request_queue_mode", tuning.requestQueueMode.name)
            store.putString("p2p_request_timeout_sec", tuning.requestTimeoutSeconds.toString())
            store.putString("p2p_handshake_timeout_sec", tuning.handshakeTimeoutSeconds.toString())
            store.putString("p2p_enable_utp", tuning.enableUtp.toString())
            store.putString("p2p_max_queued_disk_mib", tuning.maxQueuedDiskMib.toString())
            store.putString("p2p_aio_threads", tuning.aioThreads.toString())
            store.putString("p2p_critical_window_mib", tuning.criticalWindowMib.toString())
            store.putString("p2p_critical_piece_limit", tuning.criticalPieceLimit.toString())
            store.putString("p2p_playback_window_mib", tuning.playbackWindowMib.toString())
            store.putString("p2p_readahead_max_mib", tuning.readaheadMaxMib.toString())
        }
    }

    private fun computeBreakdown(): DesktopDiskCacheBreakdown {
        val cacheRoot = DesktopStorage.cacheDir.toFile()
        val p2pBytes = desktopAllocatedDirectoryBytes(File(cacheRoot, "nuvio-engine/payload"))
        val demuxerBytes = desktopAllocatedDirectoryBytes(File(cacheRoot, "mpv-demuxer"))
        val addonHttpBytes = desktopAllocatedDirectoryBytes(File(cacheRoot, "addon_http"))
        val gifBytes = desktopAllocatedDirectoryBytes(File(cacheRoot, "gif-cache"))
        val coilBytes = runCatching {
            SingletonImageLoader.get(PlatformContext.INSTANCE).diskCache?.size ?: 0L
        }.getOrDefault(0L)
        return DesktopDiskCacheBreakdown(
            p2pPayloadBytes = p2pBytes,
            mpvDemuxerBytes = demuxerBytes,
            httpAndImageBytes = addonHttpBytes + gifBytes + coilBytes,
            hasMeasurement = true,
        )
    }

    private fun loadStoredState(): DesktopPerformanceUiState = runCatching {
        val storedSchemaVersionBeforeLoad = store.getString(DesktopP2pTuningSchemaVersionKey)?.toIntOrNull() ?: 1
        val resolvedUpload = resolveStoredDesktopUploadCap(
            rawUploadCapName = store.getString("p2p_upload_cap"),
            storedSchemaVersion = storedSchemaVersionBeforeLoad,
        )
        if (resolvedUpload.shouldPersist) {
            runCatching { store.putString("p2p_upload_cap", resolvedUpload.uploadCap.name) }
        }
        val p2pTuning = loadStoredP2pTuning()
        val bufferTarget = store.getString("preload_buffer_target")
            ?.let { raw -> DesktopPreloadBufferTarget.entries.firstOrNull { it.name == raw } }
            ?: DesktopPreloadBufferTarget.Mib1536
        val maxAge = store.getString("cache_max_age")
            ?.let { raw -> DesktopCacheMaxAge.entries.firstOrNull { it.name == raw } }
            ?: DesktopCacheMaxAge.Hours24
        DesktopPerformanceUiState(
            p2pTuning = p2pTuning,
            uploadCap = resolvedUpload.uploadCap,
            preloadBufferTarget = bufferTarget,
            cacheMaxAge = maxAge,
        )
    }.getOrDefault(DesktopPerformanceUiState())

    private fun loadStoredP2pTuning(): DesktopP2pTuningState {
        val rawProfileName = store.getString("p2p_speed_profile")
        val storedSchemaVersion = store.getString(DesktopP2pTuningSchemaVersionKey)?.toIntOrNull() ?: 1
        val legacyTorrentProfile = if (rawProfileName == null) {
            runCatching {
                P2pSettingsRepository.ensureLoaded()
                P2pSettingsRepository.uiState.value.torrentProfile
            }.getOrDefault(P2pTorrentProfile.FAST)
        } else {
            P2pTorrentProfile.FAST
        }
        val resolved = resolveStoredDesktopP2pTuning(
            rawProfileName = rawProfileName,
            storedSchemaVersion = storedSchemaVersion,
            legacyTorrentProfile = legacyTorrentProfile,
            readCustomField = store::getString,
        )
        if (resolved.shouldPersistTuning) {
            persistP2pTuning(resolved.tuning)
        } else if (resolved.shouldStampSchemaOnly) {
            runCatching {
                store.putString(DesktopP2pTuningSchemaVersionKey, CurrentDesktopP2pTuningSchemaVersion.toString())
            }
        }
        if (resolved.shouldSyncFallbackProfile) {
            runCatching { P2pSettingsRepository.setTorrentProfile(resolved.tuning.fallbackTorrentProfile) }
        }
        return resolved.tuning
    }
}
