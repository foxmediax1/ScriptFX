
package net.foxmediax.scriptfx.client.hud

import net.foxmediax.scriptfx.hud.HudDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class HudRuntimeRefreshTest {

    @Test
    fun `active hud receives updated definition`() {
        val previous = HudDefinition(
            id = "dialog",
            title = "Old dialog",
            project = "market"
        )

        val updated = HudDefinition(
            id = "dialog",
            title = "Updated dialog",
            project = "market"
        )

        val key = HudRuntimeKey("market", "dialog")

        val active = linkedMapOf(
            key to HudRuntime.Active(
                def = previous,
                alpha = 0.65f
            )
        )

        refreshActiveHudDefinitions(active) { project, id ->
            if (project == "market" && id == "dialog") {
                updated
            } else {
                null
            }
        }

        assertSame(updated, active[key]?.def)
        assertEquals(0.65f, active[key]?.alpha)
    }

    @Test
    fun `removed hud disappears from active state`() {
        val deleted = HudDefinition(
            id = "deleted",
            title = "Deleted HUD",
            project = "market"
        )

        val key = HudRuntimeKey("market", "deleted")

        val active = linkedMapOf(
            key to HudRuntime.Active(deleted)
        )

        refreshActiveHudDefinitions(active) { _, _ ->
            null
        }

        assertNull(active[key])
        assertEquals(0, active.size)
    }

    @Test
    fun `same hud id in different projects remains independent`() {
        val marketHud = HudDefinition(
            id = "dialog",
            title = "Market dialog",
            project = "market"
        )

        val arenaHud = HudDefinition(
            id = "dialog",
            title = "Arena dialog",
            project = "arena"
        )

        val updatedMarketHud = HudDefinition(
            id = "dialog",
            title = "Updated market dialog",
            project = "market"
        )

        val marketKey = HudRuntimeKey("market", "dialog")
        val arenaKey = HudRuntimeKey("arena", "dialog")

        val active = linkedMapOf(
            marketKey to HudRuntime.Active(marketHud),
            arenaKey to HudRuntime.Active(arenaHud)
        )

        refreshActiveHudDefinitions(active) { project, id ->
            when {
                project == "market" && id == "dialog" ->
                    updatedMarketHud

                project == "arena" && id == "dialog" ->
                    arenaHud

                else -> null
            }
        }

        assertSame(updatedMarketHud, active[marketKey]?.def)
        assertSame(arenaHud, active[arenaKey]?.def)
        assertEquals(2, active.size)
    }

    @Test
    fun `removing one project hud does not remove another project hud`() {
        val marketHud = HudDefinition(
            id = "dialog",
            project = "market"
        )

        val arenaHud = HudDefinition(
            id = "dialog",
            project = "arena"
        )

        val marketKey = HudRuntimeKey("market", "dialog")
        val arenaKey = HudRuntimeKey("arena", "dialog")

        val active = linkedMapOf(
            marketKey to HudRuntime.Active(marketHud),
            arenaKey to HudRuntime.Active(arenaHud)
        )

        refreshActiveHudDefinitions(active) { project, id ->
            if (project == "arena" && id == "dialog") {
                arenaHud
            } else {
                null
            }
        }

        assertNull(active[marketKey])
        assertSame(arenaHud, active[arenaKey]?.def)
        assertEquals(1, active.size)
    }
}
