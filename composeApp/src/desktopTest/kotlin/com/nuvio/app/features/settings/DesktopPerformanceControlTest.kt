package com.nuvio.app.features.settings

import com.nuvio.app.features.p2p.P2pTorrentProfile
import com.nuvio.app.features.player.PlayerSettingsUiState
import com.nuvio.app.features.player.desktop.DesktopToneMappingMode
import com.nuvio.app.features.player.desktop.DesktopVideoPictureState
import com.nuvio.app.features.player.desktop.NativePlayerController
import com.nuvio.app.features.player.desktop.NativePlayerHost
import com.nuvio.app.features.player.desktop.applyVideoPictureToHandle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopPerformanceControlTest {
    @Test
    fun formatsDiskCacheSizesAcrossUnits() {
        assertEquals("0 B", formatDesktopCacheSize(0L))
        assertEquals("512.0 KB", formatDesktopCacheSize(512L * 1024L))
        assertEquals("256.0 MB", formatDesktopCacheSize(256L * 1024L * 1024L))
        assertEquals("1.5 GB", formatDesktopCacheSize((1.5 * 1024.0 * 1024.0 * 1024.0).toLong()))
    }

    @Test
    fun appliesClampedVideoPicturePropertiesToMpvHandle() {
        val applied = mutableMapOf<String, String>()
        applyVideoPictureToHandle(
            handle = 0L,
            state = DesktopVideoPictureState(),
            setter = { _, key, value -> applied[key] = value },
        )
        assertEquals(0, applied.size)

        applyVideoPictureToHandle(
            handle = 99L,
            state = DesktopVideoPictureState(),
            setter = { _, key, value -> applied[key] = value },
        )
        assertEquals("bt.2390", applied["tone-mapping"])
        assertEquals("0", applied["brightness"])
        assertEquals("0", applied["contrast"])
        assertEquals("0", applied["saturation"])
        assertEquals("0", applied["gamma"])
        assertEquals("0.00", applied["sharpen"])
        assertEquals("yes", applied["nuvio-smooth-motion"])

        applied.clear()
        applyVideoPictureToHandle(
            handle = 99L,
            state = DesktopVideoPictureState(
                toneMapping = DesktopToneMappingMode.Spline,
                brightness = 100,
                contrast = -80,
                saturation = 12,
                gamma = -5,
                sharpen = 3.0f,
                smoothMotion = false,
            ),
            setter = { _, key, value -> applied[key] = value },
        )
        assertEquals("spline", applied["tone-mapping"])
        assertEquals("50", applied["brightness"])
        assertEquals("-50", applied["contrast"])
        assertEquals("12", applied["saturation"])
        assertEquals("-5", applied["gamma"])
        assertEquals("1.50", applied["sharpen"])
        assertEquals("no", applied["nuvio-smooth-motion"])
    }

    @Test
    fun desktopP2pSpeedPresetsEnforceSafeFloorsAndFallbackProfiles() {
        val safe = desktopP2pTuningForPreset(DesktopP2pSpeedProfile.Safe)
        val balanced = desktopP2pTuningForPreset(DesktopP2pSpeedProfile.Balanced)
        val fast = desktopP2pTuningForPreset(DesktopP2pSpeedProfile.Fast)
        val turbo = desktopP2pTuningForPreset(DesktopP2pSpeedProfile.Turbo)

        assertEquals(P2pTorrentProfile.SOFT, safe.fallbackTorrentProfile)
        assertEquals(P2pTorrentProfile.BALANCED, balanced.fallbackTorrentProfile)
        assertEquals(P2pTorrentProfile.FAST, fast.fallbackTorrentProfile)
        assertEquals(P2pTorrentProfile.FAST, turbo.fallbackTorrentProfile)

        assertTrue(safe.maxConnections >= 80 && safe.enableUtp && safe.readaheadMaxMib >= 256)
        assertTrue(balanced.maxConnections > safe.maxConnections)
        assertTrue(fast.maxConnections > balanced.maxConnections)
        assertTrue(turbo.maxConnections > fast.maxConnections)
        assertEquals("450 peers · 768 MiB readahead · High queue · uTP On", fast.summaryLabel)
        assertEquals("550 peers · 1 GiB readahead · Max queue · uTP On", turbo.summaryLabel)
        assertEquals(DesktopP2pRequestQueueMode.Standard, safe.requestQueueMode)
        assertEquals(DesktopP2pRequestQueueMode.Standard, balanced.requestQueueMode)
        assertEquals(DesktopP2pRequestQueueMode.High, fast.requestQueueMode)
        assertEquals(DesktopP2pRequestQueueMode.Max, turbo.requestQueueMode)
        assertEquals(192, safe.requestQueueMode.maxOutRequestQueue)
        assertEquals(1, safe.requestQueueMode.requestQueueTimeSeconds)
        assertEquals(256, fast.requestQueueMode.maxOutRequestQueue)
        assertEquals(1, fast.requestQueueMode.requestQueueTimeSeconds)
        assertEquals(384, turbo.requestQueueMode.maxOutRequestQueue)
        assertEquals(2, turbo.requestQueueMode.requestQueueTimeSeconds)

        val customClamped = DesktopP2pTuningState(
            speedProfile = DesktopP2pSpeedProfile.Custom,
            basePreset = DesktopP2pSpeedProfile.Custom,
            maxConnections = 10,
            readaheadMaxMib = 32,
            enableUtp = false,
        ).clamped()
        assertEquals(DesktopP2pSpeedProfile.Fast, customClamped.basePreset)
        assertEquals(80, customClamped.maxConnections)
        assertEquals(128, customClamped.readaheadMaxMib)
        assertEquals(P2pTorrentProfile.SOFT, customClamped.fallbackTorrentProfile)
        assertTrue(customClamped.summaryLabel.endsWith("TCP Only"))
    }

    @Test
    fun migratesLegacyAndV1BalancedProfilesToFastWithoutOverridingExplicitChoices() {
        val noFields: (String) -> String? = { null }

        // 1) Pre-tuning install with legacy default BALANCED upgrades to Fast (450 peers) and persists.
        val legacyBalanced = resolveStoredDesktopP2pTuning(
            rawProfileName = null,
            storedSchemaVersion = 1,
            legacyTorrentProfile = P2pTorrentProfile.BALANCED,
            readCustomField = noFields,
        )
        assertEquals(DesktopP2pSpeedProfile.Fast, legacyBalanced.tuning.speedProfile)
        assertEquals(450, legacyBalanced.tuning.maxConnections)
        assertTrue(legacyBalanced.shouldPersistTuning)
        assertTrue(legacyBalanced.shouldSyncFallbackProfile)

        // 2) Pre-tuning install with explicit legacy SOFT preserves Safe (80 peers).
        val legacySoft = resolveStoredDesktopP2pTuning(
            rawProfileName = null,
            storedSchemaVersion = 1,
            legacyTorrentProfile = P2pTorrentProfile.SOFT,
            readCustomField = noFields,
        )
        assertEquals(DesktopP2pSpeedProfile.Safe, legacySoft.tuning.speedProfile)
        assertEquals(80, legacySoft.tuning.maxConnections)
        assertTrue(legacySoft.shouldPersistTuning)

        // 3) Schema v1 install stuck on auto-migrated Balanced upgrades smoothly to Fast (450 peers).
        val v1Balanced = resolveStoredDesktopP2pTuning(
            rawProfileName = DesktopP2pSpeedProfile.Balanced.name,
            storedSchemaVersion = 1,
            legacyTorrentProfile = P2pTorrentProfile.BALANCED,
            readCustomField = noFields,
        )
        assertEquals(DesktopP2pSpeedProfile.Fast, v1Balanced.tuning.speedProfile)
        assertEquals(450, v1Balanced.tuning.maxConnections)
        assertTrue(v1Balanced.shouldPersistTuning)
        assertTrue(v1Balanced.shouldSyncFallbackProfile)

        // 4) Schema v2 install where user explicitly chose Balanced stays Balanced on v2 -> v3 upgrade.
        val v2Balanced = resolveStoredDesktopP2pTuning(
            rawProfileName = DesktopP2pSpeedProfile.Balanced.name,
            storedSchemaVersion = 2,
            legacyTorrentProfile = P2pTorrentProfile.BALANCED,
            readCustomField = noFields,
        )
        assertEquals(DesktopP2pSpeedProfile.Balanced, v2Balanced.tuning.speedProfile)
        assertEquals(250, v2Balanced.tuning.maxConnections)
        assertTrue(!v2Balanced.shouldPersistTuning && v2Balanced.shouldStampSchemaOnly)

        // 4b) Schema v3 install where user chose Balanced needs no migration or stamp.
        val v3Balanced = resolveStoredDesktopP2pTuning(
            rawProfileName = DesktopP2pSpeedProfile.Balanced.name,
            storedSchemaVersion = CurrentDesktopP2pTuningSchemaVersion,
            legacyTorrentProfile = P2pTorrentProfile.BALANCED,
            readCustomField = noFields,
        )
        assertEquals(DesktopP2pSpeedProfile.Balanced, v3Balanced.tuning.speedProfile)
        assertEquals(250, v3Balanced.tuning.maxConnections)
        assertTrue(!v3Balanced.shouldPersistTuning && !v3Balanced.shouldStampSchemaOnly)

        // 4c) Schema v2 Fast install persists the seek-friendly High (256, 1s) queue mode cleanly on v3 upgrade.
        val v2Fast = resolveStoredDesktopP2pTuning(
            rawProfileName = DesktopP2pSpeedProfile.Fast.name,
            storedSchemaVersion = 2,
            legacyTorrentProfile = P2pTorrentProfile.FAST,
            readCustomField = noFields,
        )
        assertEquals(DesktopP2pSpeedProfile.Fast, v2Fast.tuning.speedProfile)
        assertEquals(DesktopP2pRequestQueueMode.High, v2Fast.tuning.requestQueueMode)
        assertEquals(256, v2Fast.tuning.requestQueueMode.maxOutRequestQueue)
        assertEquals(1, v2Fast.tuning.requestQueueMode.requestQueueTimeSeconds)
        assertTrue(v2Fast.shouldPersistTuning && !v2Fast.shouldStampSchemaOnly)

        // 5) Schema v1 Safe, Turbo, and Custom profiles are NEVER overridden.
        val v1Safe = resolveStoredDesktopP2pTuning(
            rawProfileName = DesktopP2pSpeedProfile.Safe.name,
            storedSchemaVersion = 1,
            legacyTorrentProfile = P2pTorrentProfile.SOFT,
            readCustomField = noFields,
        )
        assertEquals(DesktopP2pSpeedProfile.Safe, v1Safe.tuning.speedProfile)
        assertTrue(!v1Safe.shouldPersistTuning && v1Safe.shouldStampSchemaOnly)

        val v1Turbo = resolveStoredDesktopP2pTuning(
            rawProfileName = DesktopP2pSpeedProfile.Turbo.name,
            storedSchemaVersion = 1,
            legacyTorrentProfile = P2pTorrentProfile.FAST,
            readCustomField = noFields,
        )
        assertEquals(DesktopP2pSpeedProfile.Turbo, v1Turbo.tuning.speedProfile)
        assertEquals(550, v1Turbo.tuning.maxConnections)

        val customFields = mapOf(
            "p2p_base_preset" to DesktopP2pSpeedProfile.Fast.name,
            "p2p_max_connections" to "320",
            "p2p_enable_utp" to "false",
        )
        val v1Custom = resolveStoredDesktopP2pTuning(
            rawProfileName = DesktopP2pSpeedProfile.Custom.name,
            storedSchemaVersion = 1,
            legacyTorrentProfile = P2pTorrentProfile.FAST,
            readCustomField = customFields::get,
        )
        assertEquals(DesktopP2pSpeedProfile.Custom, v1Custom.tuning.speedProfile)
        assertEquals(320, v1Custom.tuning.maxConnections)
        assertTrue(!v1Custom.tuning.enableUtp)
        assertTrue(!v1Custom.shouldPersistTuning && v1Custom.shouldStampSchemaOnly)

        // 6) Schema v4 upgrades Fast preset critical/playback windows (48/128 MiB) & migrates legacy Unlimited upload cap -> 1 MiB/s.
        val v3Fast = resolveStoredDesktopP2pTuning(
            rawProfileName = DesktopP2pSpeedProfile.Fast.name,
            storedSchemaVersion = 3,
            legacyTorrentProfile = P2pTorrentProfile.FAST,
            readCustomField = noFields,
        )
        assertEquals(48, v3Fast.tuning.criticalWindowMib)
        assertEquals(128, v3Fast.tuning.playbackWindowMib)
        assertTrue(v3Fast.shouldPersistTuning)

        val migratedUnlimitedUpload = resolveStoredDesktopUploadCap(DesktopP2pUploadCap.Unlimited.name, storedSchemaVersion = 3)
        assertEquals(DesktopP2pUploadCap.Kib256, migratedUnlimitedUpload.uploadCap)
        assertTrue(migratedUnlimitedUpload.shouldPersist)

        val migratedV4Mib1Upload = resolveStoredDesktopUploadCap(DesktopP2pUploadCap.Mib1.name, storedSchemaVersion = 4)
        assertEquals(DesktopP2pUploadCap.Kib256, migratedV4Mib1Upload.uploadCap)
        assertTrue(migratedV4Mib1Upload.shouldPersist)

        val keptExplicitCap = resolveStoredDesktopUploadCap(DesktopP2pUploadCap.Kib512.name, storedSchemaVersion = 4)
        assertEquals(DesktopP2pUploadCap.Kib512, keptExplicitCap.uploadCap)
        assertTrue(!keptExplicitCap.shouldPersist)

        val keptV5FiberCap = resolveStoredDesktopUploadCap(DesktopP2pUploadCap.Unlimited.name, storedSchemaVersion = 5)
        assertEquals(DesktopP2pUploadCap.Unlimited, keptV5FiberCap.uploadCap)
        assertTrue(!keptV5FiberCap.shouldPersist)
    }

    @Test
    fun streamingFriendlyModeDefaultsToEnabled() {
        assertTrue(PlayerSettingsUiState().streamingFriendlyMode)
    }

    @Test
    fun nativeControllerReattachPositionFallsBackWhenIdle() {
        val controller = NativePlayerController(NativePlayerHost())
        assertEquals(
            42_500L,
            controller.currentPositionMsForReattach("https://example.com/video.mp4", 42_500L),
        )
    }

    @Test
    fun nativeControllerCopyCaptureFrameReturnsZeroWhenIdle() {
        val controller = NativePlayerController(NativePlayerHost())
        val meta = LongArray(3)
        controller.setCaptureTargetSize(1280, 720)
        assertEquals(0L, controller.copyCaptureFrame(0L, 0L, 0, 0, meta))
    }
}
