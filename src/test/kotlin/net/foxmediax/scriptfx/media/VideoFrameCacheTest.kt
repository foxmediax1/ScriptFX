
package net.foxmediax.scriptfx.client.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VideoFrameCacheTest {

    @Test
    fun `invalidates only requested project`() {
        val cache = linkedMapOf(
            "market/intro" to listOf("frame1.png"),
            "market/trailer" to listOf("frame2.png"),
            "arena/intro" to listOf("frame3.png")
        )

        val removed = evictProjectVideoFrameCache(
            cache = cache,
            projectName = "market"
        )

        assertEquals(2, removed)
        assertFalse(cache.containsKey("market/intro"))
        assertFalse(cache.containsKey("market/trailer"))
        assertTrue(cache.containsKey("arena/intro"))
    }

    @Test
    fun `project prefix does not match similarly named project`() {
        val cache = linkedMapOf(
            "market/intro" to 1,
            "marketplace/intro" to 2
        )

        val removed = evictProjectVideoFrameCache(
            cache = cache,
            projectName = "market"
        )

        assertEquals(1, removed)
        assertFalse(cache.containsKey("market/intro"))
        assertTrue(cache.containsKey("marketplace/intro"))
    }

    @Test
    fun `empty project does not clear cache`() {
        val cache = linkedMapOf(
            "market/intro" to 1,
            "arena/intro" to 2
        )

        val removed = evictProjectVideoFrameCache(
            cache = cache,
            projectName = " "
        )

        assertEquals(0, removed)
        assertEquals(2, cache.size)
    }

    @Test
    fun `unknown project leaves cache unchanged`() {
        val cache = linkedMapOf(
            "market/intro" to 1,
            "arena/intro" to 2
        )

        val removed = evictProjectVideoFrameCache(
            cache = cache,
            projectName = "unknown"
        )

        assertEquals(0, removed)
        assertEquals(2, cache.size)
    }
}
