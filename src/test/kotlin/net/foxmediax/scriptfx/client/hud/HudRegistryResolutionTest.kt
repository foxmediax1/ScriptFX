
package net.foxmediax.scriptfx.hud

import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertSame

class HudRegistryResolutionTest {

    @Test
    fun `project lookup resolves hud from requested project`() {
        val marketHud = HudDefinition(
            id = "dialog",
            title = "Market",
            project = "market"
        )

        val arenaHud = HudDefinition(
            id = "dialog",
            title = "Arena",
            project = "arena"
        )

        val result = resolveHudDefinition(
            definitions = listOf(marketHud, arenaHud),
            projectName = "market",
            id = "dialog"
        )

        assertSame(marketHud, result)
    }

    @Test
    fun `legacy lookup resolves unique hud id`() {
        val hud = HudDefinition(
            id = "dialog",
            project = "market"
        )

        val result = resolveHudDefinition(
            definitions = listOf(hud),
            projectName = null,
            id = "dialog"
        )

        assertSame(hud, result)
    }

    @Test
    fun `legacy lookup rejects ambiguous hud id`() {
        val marketHud = HudDefinition(
            id = "dialog",
            project = "market"
        )

        val arenaHud = HudDefinition(
            id = "dialog",
            project = "arena"
        )

        val result = resolveHudDefinition(
            definitions = listOf(marketHud, arenaHud),
            projectName = null,
            id = "dialog"
        )

        assertNull(result)
    }

    @Test
    fun `unknown project does not resolve another project hud`() {
        val hud = HudDefinition(
            id = "dialog",
            project = "market"
        )

        val result = resolveHudDefinition(
            definitions = listOf(hud),
            projectName = "arena",
            id = "dialog"
        )

        assertNull(result)
    }
}
