
package net.foxmediax.scriptfx.client.particles

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ParticleRuntimeScopeTest {

    private data class TestNpc(
        val id: String,
        val project: String
    )

    @Test
    fun `npc lookup resolves same id in requested project`() {
        val marketNpc = TestNpc("merchant", "market")
        val arenaNpc = TestNpc("merchant", "arena")

        val result = resolveParticleNpc(
            candidates = listOf(marketNpc, arenaNpc),
            npcId = "merchant",
            projectName = "arena",
            npcIdOf = { it.id },
            projectNameOf = { it.project }
        )

        assertSame(arenaNpc, result)
    }

    @Test
    fun `npc lookup rejects ambiguous id without project`() {
        val marketNpc = TestNpc("merchant", "market")
        val arenaNpc = TestNpc("merchant", "arena")

        val result = resolveParticleNpc(
            candidates = listOf(marketNpc, arenaNpc),
            npcId = "merchant",
            projectName = null,
            npcIdOf = { it.id },
            projectNameOf = { it.project }
        )

        assertNull(result)
    }

    @Test
    fun `npc lookup supports unique legacy id`() {
        val npc = TestNpc("merchant", "market")

        val result = resolveParticleNpc(
            candidates = listOf(npc),
            npcId = "merchant",
            projectName = null,
            npcIdOf = { it.id },
            projectNameOf = { it.project }
        )

        assertSame(npc, result)
    }

    @Test
    fun `npc lookup does not fall back to another project`() {
        val npc = TestNpc("merchant", "market")

        val result = resolveParticleNpc(
            candidates = listOf(npc),
            npcId = "merchant",
            projectName = "arena",
            npcIdOf = { it.id },
            projectNameOf = { it.project }
        )

        assertNull(result)
    }

    @Test
    fun `project scope matches only requested project`() {
        assertTrue(
            matchesParticleProject("market", "market")
        )

        assertFalse(
            matchesParticleProject("market", "arena")
        )
    }

    @Test
    fun `empty project scope matches all projects`() {
        assertTrue(
            matchesParticleProject("market", null)
        )

        assertTrue(
            matchesParticleProject("arena", "")
        )
    }
}
