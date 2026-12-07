
package net.foxmediax.scriptfx.media

import java.io.File
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertSame

class MediaRegistryResolutionTest {

    private fun sound(
        project: String,
        id: String
    ) = SoundEntry(
        id = id,
        file = File("$project/audio/$id.ogg"),
        project = project
    )

    private fun video(
        project: String,
        id: String
    ) = VideoMeta(
        id = id,
        project = project,
        dir = File("$project/video/$id.mp4"),
        fps = 24f,
        loop = false,
        soundId = null,
        durationSec = null,
        frames = emptyList(),
        sourceMp4 = File("$project/video/$id.mp4")
    )

    @Test
    fun `sound lookup resolves same id in requested project`() {
        val market = sound("market", "intro")
        val arena = sound("arena", "intro")

        val result = resolveMediaResource(
            entries = listOf(market, arena),
            projectName = "market",
            id = "intro",
            idOf = { it.id },
            projectOf = { it.project }
        )

        assertSame(market, result)
    }

    @Test
    fun `video lookup resolves same id in requested project`() {
        val market = video("market", "intro")
        val arena = video("arena", "intro")

        val result = resolveMediaResource(
            entries = listOf(market, arena),
            projectName = "arena",
            id = "intro",
            idOf = { it.id },
            projectOf = { it.project }
        )

        assertSame(arena, result)
    }

    @Test
    fun `legacy lookup resolves unique sound id`() {
        val entry = sound("market", "click")

        val result = resolveMediaResource(
            entries = listOf(entry),
            projectName = null,
            id = "click",
            idOf = { it.id },
            projectOf = { it.project }
        )

        assertSame(entry, result)
    }

    @Test
    fun `legacy lookup rejects ambiguous sound id`() {
        val market = sound("market", "click")
        val arena = sound("arena", "click")

        val result = resolveMediaResource(
            entries = listOf(market, arena),
            projectName = null,
            id = "click",
            idOf = { it.id },
            projectOf = { it.project }
        )

        assertNull(result)
    }

    @Test
    fun `legacy lookup rejects ambiguous video id`() {
        val market = video("market", "intro")
        val arena = video("arena", "intro")

        val result = resolveMediaResource(
            entries = listOf(market, arena),
            projectName = null,
            id = "intro",
            idOf = { it.id },
            projectOf = { it.project }
        )

        assertNull(result)
    }

    @Test
    fun `qualified id resolves resource from named project`() {
        val market = sound("market", "click")
        val arena = sound("arena", "click")

        val result = resolveMediaResource(
            entries = listOf(market, arena),
            projectName = null,
            id = "arena/click",
            idOf = { it.id },
            projectOf = { it.project }
        )

        assertSame(arena, result)
    }

    @Test
    fun `qualified id cannot override conflicting project context`() {
        val market = sound("market", "click")
        val arena = sound("arena", "click")

        val result = resolveMediaResource(
            entries = listOf(market, arena),
            projectName = "market",
            id = "arena/click",
            idOf = { it.id },
            projectOf = { it.project }
        )

        assertNull(result)
    }

    @Test
    fun `unknown project does not resolve resource from another project`() {
        val entry = video("market", "intro")

        val result = resolveMediaResource(
            entries = listOf(entry),
            projectName = "arena",
            id = "intro",
            idOf = { it.id },
            projectOf = { it.project }
        )

        assertNull(result)
    }

    @Test
    fun `empty id does not resolve resource`() {
        val entry = sound("market", "click")

        val result = resolveMediaResource(
            entries = listOf(entry),
            projectName = "market",
            id = " ",
            idOf = { it.id },
            projectOf = { it.project }
        )

        assertNull(result)
    }
}
