
package net.foxmediax.scriptfx.media

import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertSame

class MediaPlaybackScopeTest {

    @Test
    fun `project lookup resolves matching playback`() {
        val market = MediaPlaybackKey("market", "intro")
        val arena = MediaPlaybackKey("arena", "intro")

        val result = resolveMediaPlaybackKey(
            keys = listOf(market, arena),
            projectName = "arena",
            id = "intro"
        )

        assertSame(arena, result)
    }

    @Test
    fun `legacy lookup resolves unique playback`() {
        val playback = MediaPlaybackKey("market", "intro")

        val result = resolveMediaPlaybackKey(
            keys = listOf(playback),
            projectName = null,
            id = "intro"
        )

        assertSame(playback, result)
    }

    @Test
    fun `legacy lookup rejects ambiguous playback`() {
        val market = MediaPlaybackKey("market", "intro")
        val arena = MediaPlaybackKey("arena", "intro")

        val result = resolveMediaPlaybackKey(
            keys = listOf(market, arena),
            projectName = null,
            id = "intro"
        )

        assertNull(result)
    }

    @Test
    fun `qualified id resolves exact playback`() {
        val market = MediaPlaybackKey("market", "intro")
        val arena = MediaPlaybackKey("arena", "intro")

        val result = resolveMediaPlaybackKey(
            keys = listOf(market, arena),
            projectName = null,
            id = "arena/intro"
        )

        assertSame(arena, result)
    }

    @Test
    fun `qualified id cannot override conflicting project`() {
        val market = MediaPlaybackKey("market", "intro")
        val arena = MediaPlaybackKey("arena", "intro")

        val result = resolveMediaPlaybackKey(
            keys = listOf(market, arena),
            projectName = "market",
            id = "arena/intro"
        )

        assertNull(result)
    }

    @Test
    fun `unknown playback returns null`() {
        val market = MediaPlaybackKey("market", "intro")

        val result = resolveMediaPlaybackKey(
            keys = listOf(market),
            projectName = "arena",
            id = "intro"
        )

        assertNull(result)
    }
}
