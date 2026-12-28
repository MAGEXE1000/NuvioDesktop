package com.nuvio.app.core.storage

import co.touchlab.kermit.Logger
import com.nuvio.app.features.player.desktop.DesktopHostOs
import com.sun.jna.Platform
import java.util.concurrent.atomic.AtomicBoolean

internal object DesktopJnaBootstrap {
    private val log = Logger.withTag("DesktopJnaBootstrap")
    private val configured = AtomicBoolean(false)
    private val lock = Any()

    fun configure() {
        if (DesktopHostOs.current != DesktopHostOs.WINDOWS) return
        if (configured.get()) return
        synchronized(lock) {
            if (configured.get()) return
            if (!System.getProperty("jna.boot.library.path").isNullOrBlank()) {
                configured.set(true)
                return
            }
            runCatching {
                val libraryName = System.mapLibraryName("jnidispatch")
                val resource = Platform::class.java.classLoader
                    .getResource("com/sun/jna/${Platform.RESOURCE_PREFIX}/$libraryName")
                    ?: return
                val directory = DesktopCache.installVersionedResources(
                    "jna/${Platform.RESOURCE_PREFIX}",
                    mapOf(libraryName to resource),
                )
                System.setProperty("jna.boot.library.path", directory.toAbsolutePath().toString())
            }.onFailure { error -> log.w(error) { "could not install the JNA dispatch library" } }
            configured.set(true)
        }
    }
}
