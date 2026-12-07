
package net.foxmediax.scriptfx.particles

import java.io.File
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertSame

class ParticleRegistryResolutionTest {

    private fun entry(
        project: String,
        identifier: String
    ) = ParticleRegistry.Entry(
        effect = ParticleEffect(identifier = identifier),
        file = File("$project/particles/test.particle.json"),
        project = project
    )

    @Test
    fun `project lookup resolves effect from requested project`() {
        val market = entry("market", "scriptfx:burst")
        val arena = entry("arena", "scriptfx:burst")

        val result = resolveParticleEntry(
            entries = listOf(market, arena),
            projectName = "market",
            id = "scriptfx:burst"
        )

        assertSame(market, result)
    }

    @Test
    fun `short identifier resolves inside requested project`() {
        val market = entry("market", "scriptfx:burst")
        val arena = entry("arena", "scriptfx:burst")

        val result = resolveParticleEntry(
            entries = listOf(market, arena),
            projectName = "arena",
            id = "burst"
        )

        assertSame(arena, result)
    }

    @Test
    fun `legacy lookup resolves unique effect`() {
        val onlyEffect = entry("market", "scriptfx:burst")

        val result = resolveParticleEntry(
            entries = listOf(onlyEffect),
            projectName = null,
            id = "burst"
        )

        assertSame(onlyEffect, result)
    }

    @Test
    fun `legacy lookup rejects same identifier in different projects`() {
        val market = entry("market", "scriptfx:burst")
        val arena = entry("arena", "scriptfx:burst")

        val result = resolveParticleEntry(
            entries = listOf(market, arena),
            projectName = null,
            id = "scriptfx:burst"
        )

        assertNull(result)
    }

    @Test
    fun `unknown project does not resolve another project effect`() {
        val market = entry("market", "scriptfx:burst")

        val result = resolveParticleEntry(
            entries = listOf(market),
            projectName = "arena",
            id = "burst"
        )

        assertNull(result)
    }

    @Test
    fun `short identifier rejects namespace collision in same project`() {
        val first = entry("market", "scriptfx:burst")
        val second = entry("market", "custom:burst")

        val result = resolveParticleEntry(
            entries = listOf(first, second),
            projectName = "market",
            id = "burst"
        )

        assertNull(result)
    }
}
