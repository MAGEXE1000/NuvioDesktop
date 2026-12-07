package com.nuvio.app.core.nativeopt

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowsRustCoreTest {
    @Test
    fun loads_rust_dll_and_executes_qos_trim_and_checksummed_cache() {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        if (!os.contains("win")) return

        assertTrue(WindowsRustCore.isAvailable, "Expected nuvio_rust_core.dll to load on Windows")
        assertEquals(1, WindowsRustCore.version())
        assertTrue(WindowsRustCore.trimWorkingSet())
        assertTrue(WindowsRustCore.setPlaybackQos(true))
        assertTrue(WindowsRustCore.setPlaybackQos(false))
        assertFalse(WindowsRustCore.applyWindowChrome(0L, true, 0x0D0D0D, 0x0D0D0D, 0xF5F7F8))
        assertFalse(WindowsRustCore.ensureTaskbarWindow(0L))
        assertFalse(WindowsRustCore.setToolWindow(0L))
        assertFalse(WindowsRustCore.bringWindowToFront(0L))

        val dir = Files.createTempDirectory("windows-rust-core-test")
        try {
            val file = dir.resolve("cache.nuvc")
            val payload = """{"test":"nuvio-rust","ok":true}""".toByteArray(Charsets.UTF_8)
            assertTrue(WindowsRustCore.writeCacheAtomic(file, payload))
            val readBack = WindowsRustCore.readCacheVerified(file)
            assertContentEquals(payload, readBack)

            // Corrupt 1 byte and verify Rust FNV-1a checksum rejects it.
            val raw = Files.readAllBytes(file)
            raw[raw.lastIndex] = (raw[raw.lastIndex].toInt() xor 0xFF).toByte()
            Files.write(file, raw)
            assertNull(WindowsRustCore.readCacheVerified(file))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
