package com.nuvio.app.core.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OfficialServerConfigTest {
    @Test
    fun official_configuration_includes_nuvio_backend_url_and_anon_key() {
        val config = officialConfiguration()
        assertEquals("https://api.nuvio.tv", config.backendUrl)
        assertTrue(config.publishableKey.startsWith("eyJ"), "Expected non-empty JWT anon publishableKey")
    }
}
