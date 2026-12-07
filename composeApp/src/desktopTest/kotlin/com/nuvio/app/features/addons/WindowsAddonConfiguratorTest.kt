package com.nuvio.app.features.addons

import com.nuvio.app.features.player.desktop.DesktopHostOs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WindowsAddonConfiguratorTest {
    @Test
    fun webview2HostLoadsAndSupportsEmbeddedModeOnWindows() {
        if (DesktopHostOs.current != DesktopHostOs.WINDOWS) return
        assertTrue(
            WindowsAddonConfigurator.isSupported(),
            "Expected nuvio_addon_webview.dll + WebView2Loader.dll to load and detect Edge WebView2 runtime on Windows.",
        )
        assertTrue(
            isEmbeddedAddonConfiguratorSupported(),
            "Expected embedded in-app addon customizer to be supported on Windows.",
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
