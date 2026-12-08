package com.nuvio.app.features.addons

import com.nuvio.app.features.player.desktop.DesktopHostOs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class WindowsAddonConfiguratorTest {
    @Test
    fun windowsAddonConfiguratorUsesSystemBrowserWithoutWebView2() {
        if (DesktopHostOs.current != DesktopHostOs.WINDOWS) return
        assertFalse(
            WindowsAddonConfigurator.isSupported(),
            "Expected Windows addon configuration to run without loading WebView2.",
        )
        assertFalse(
            isEmbeddedAddonConfiguratorSupported(),
            "Expected embedded WebView configurator to be disabled on Windows.",
        )
    }

    @Test
    fun extractsCleanHostLabelFromUrl() {
        assertEquals(
            "tmdb.elfhosted.com",
            extractHostLabel("https://tmdb.elfhosted.com/%7B%22language%22%3A%22en-US%22%7D/configure"),
        )
        assertEquals(
            "torrentio.strem.fun",
            extractHostLabel("https://torrentio.strem.fun/configure?lang=en"),
        )
    }
}
