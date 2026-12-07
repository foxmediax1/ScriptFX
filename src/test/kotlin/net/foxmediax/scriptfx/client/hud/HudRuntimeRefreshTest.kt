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
            title = "Old dialog"
        )

        val updated = HudDefinition(
            id = "dialog",
            title = "Updated dialog"
        )

        val active = linkedMapOf(
            "dialog" to HudRuntime.Active(
                def = previous,
                alpha = 0.65f
            )
        )

        refreshActiveHudDefinitions(active) { id ->
            if (id == "dialog") updated else null
        }

        assertSame(
            updated,
            active["dialog"]?.def
        )

        assertEquals(
            0.65f,
            active["dialog"]?.alpha
        )
    }

    @Test
    fun `removed hud disappears from active state`() {
        val deleted = HudDefinition(
            id = "deleted",
            title = "Deleted HUD"
        )

        val active = linkedMapOf(
            "deleted" to HudRuntime.Active(deleted)
        )

        refreshActiveHudDefinitions(active) {
            null
        }

        assertNull(active["deleted"])
        assertEquals(0, active.size)
    }

    @Test
    fun `refresh preserves unrelated active hud definitions`() {
        val first = HudDefinition(
            id = "first",
            title = "First"
        )

        val second = HudDefinition(
            id = "second",
            title = "Second"
        )

        val updatedSecond = HudDefinition(
            id = "second",
            title = "Updated second"
        )

        val active = linkedMapOf(
            "first" to HudRuntime.Active(first),
            "second" to HudRuntime.Active(second)
        )

        refreshActiveHudDefinitions(active) { id ->
            when (id) {
                "first" -> first
                "second" -> updatedSecond
                else -> null
            }
        }

        assertSame(first, active["first"]?.def)
        assertSame(updatedSecond, active["second"]?.def)
        assertEquals(2, active.size)
    }
}