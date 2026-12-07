
package net.foxmediax.scriptfx.quest

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class QuestStateMigrationTest {

    @Test
    fun `unique legacy quest state is migrated`() {
        val oldState = PlayerQuest(
            status = "completed"
        )

        val states = mutableMapOf(
            "intro" to oldState
        )

        val migrated = migrateLegacyQuestStates(states) { id ->
            if (id == "intro") "market" else null
        }

        assertEquals(1, migrated)
        assertFalse(states.containsKey("intro"))
        assertSame(
            oldState,
            states["market/intro"]
        )
    }

    @Test
    fun `ambiguous legacy quest state is preserved`() {
        val oldState = PlayerQuest()
        val states = mutableMapOf(
            "intro" to oldState
        )

        val migrated = migrateLegacyQuestStates(states) {
            null
        }

        assertEquals(0, migrated)
        assertSame(oldState, states["intro"])
    }

    @Test
    fun `existing scoped state is never overwritten`() {
        val oldState = PlayerQuest(status = "failed")
        val scopedState = PlayerQuest(status = "completed")

        val states = mutableMapOf(
            "intro" to oldState,
            "market/intro" to scopedState
        )

        val migrated = migrateLegacyQuestStates(states) {
            "market"
        }

        assertEquals(0, migrated)
        assertSame(oldState, states["intro"])
        assertSame(scopedState, states["market/intro"])
    }

    @Test
    fun `already scoped state remains unchanged`() {
        val state = PlayerQuest(status = "completed")
        val states = mutableMapOf(
            "market/intro" to state
        )

        val migrated = migrateLegacyQuestStates(states) {
            error("Resolver must not be called for scoped keys")
        }

        assertEquals(0, migrated)
        assertSame(state, states["market/intro"])
    }

    @Test
    fun `multiple unique legacy states are migrated independently`() {
        val first = PlayerQuest()
        val second = PlayerQuest(status = "completed")

        val states = mutableMapOf(
            "intro" to first,
            "chapter_two" to second
        )

        val migrated = migrateLegacyQuestStates(states) { id ->
            when (id) {
                "intro" -> "market"
                "chapter_two" -> "arena"
                else -> null
            }
        }

        assertEquals(2, migrated)
        assertTrue(states.containsKey("market/intro"))
        assertTrue(states.containsKey("arena/chapter_two"))
        assertFalse(states.containsKey("intro"))
        assertFalse(states.containsKey("chapter_two"))
    }
}
