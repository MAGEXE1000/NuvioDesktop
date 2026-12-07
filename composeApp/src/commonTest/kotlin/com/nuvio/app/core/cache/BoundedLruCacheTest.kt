package com.nuvio.app.core.cache

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BoundedLruCacheTest {
    @Test
    fun evicts_least_recently_used_entry_when_capacity_exceeded() {
        val cache = BoundedLruCache<String, Int>(maxEntries = 3)
        cache["a"] = 1
        cache["b"] = 2
        cache["c"] = 3

        // Touch "a" so "b" becomes least recently used.
        assertEquals(1, cache["a"])

        cache["d"] = 4

        assertEquals(3, cache.size())
        assertEquals(1, cache["a"])
        assertNull(cache["b"])
        assertEquals(3, cache["c"])
        assertEquals(4, cache["d"])
    }

    @Test
    fun updates_existing_key_without_exceeding_capacity() {
        val cache = BoundedLruCache<String, String>(maxEntries = 2)
        cache["k1"] = "v1"
        cache["k2"] = "v2"
        cache["k1"] = "v1-updated"
        cache["k3"] = "v3"

        assertEquals(2, cache.size())
        assertEquals("v1-updated", cache["k1"])
        assertNull(cache["k2"])
        assertEquals("v3", cache["k3"])

        cache.clear()
        assertEquals(0, cache.size())
        assertNull(cache["k1"])
    }
}
