package com.nuvio.app

import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopSingleInstanceTest {
    @Test
    fun enforcesSingleInstanceAndForwardsQueuedAndLiveActivations() {
        val lockDir = Files.createTempDirectory("nuvio-single-instance-test-")
        try {
            val primary = DesktopSingleInstance.tryAcquireOrNotifyExisting(lockDir)
            assertNotNull(primary)

            // Secondary launch before an activation handler is registered should queue args and notify foreground PID.
            val foregroundPid1 = AtomicLong(-1L)
            val secondary1 = DesktopSingleInstance.tryAcquireOrNotifyExisting(
                lockDir = lockDir,
                args = arrayOf("nuvio://addon/install?url=https://example.com/manifest.json"),
                onAllowForeground = { pid -> foregroundPid1.set(pid) },
            )
            assertNull(secondary1)
            assertTrue(foregroundPid1.get() > 0L)

            val received = mutableListOf<List<String>>()
            val secondDeliveryLatch = CountDownLatch(1)
            primary.registerActivationHandler { args ->
                synchronized(received) {
                    received += args
                }
                if (received.size >= 2) {
                    secondDeliveryLatch.countDown()
                }
            }

            // Queued delivery is replayed synchronously on registerActivationHandler.
            assertEquals(
                listOf(listOf("nuvio://addon/install?url=https://example.com/manifest.json")),
                synchronized(received) { received.toList() },
            )

            // Secondary launch after registration should arrive live via socket IPC.
            val foregroundPid2 = AtomicLong(-1L)
            val secondary2 = DesktopSingleInstance.tryAcquireOrNotifyExisting(
                lockDir = lockDir,
                args = arrayOf("stremio://play/tt123456"),
                onAllowForeground = { pid -> foregroundPid2.set(pid) },
            )
            assertNull(secondary2)
            assertTrue(foregroundPid2.get() > 0L)
            assertTrue(secondDeliveryLatch.await(3, TimeUnit.SECONDS))
            assertEquals(
                listOf(
                    listOf("nuvio://addon/install?url=https://example.com/manifest.json"),
                    listOf("stremio://play/tt123456"),
                ),
                synchronized(received) { received.toList() },
            )

            // After closing primary, re-acquisition succeeds cleanly.
            primary.close()
            val reacquired = DesktopSingleInstance.tryAcquireOrNotifyExisting(lockDir)
            assertNotNull(reacquired)
            reacquired.close()
        } finally {
            lockDir.toFile().deleteRecursively()
        }
    }
}
