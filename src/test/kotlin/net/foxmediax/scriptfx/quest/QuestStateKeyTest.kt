
package net.foxmediax.scriptfx.quest

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class QuestStateKeyTest {

    @Test
    fun `storage key preserves project and quest id`() {
        val key = questStateStorageKey(
            projectName = "market",
            questId = "intro"
        )

        assertEquals("market/intro", key)
    }

    @Test
    fun `storage key can be parsed`() {
        val key = parseQuestStateStorageKey("market/intro")

        assertEquals(
            QuestStateKey("market", "intro"),
            key
        )
    }

    @Test
    fun `same quest id remains distinct across projects`() {
        val market = parseQuestStateStorageKey("market/intro")
        val arena = parseQuestStateStorageKey("arena/intro")

        assertEquals("market", market?.projectName)
        assertEquals("arena", arena?.projectName)
        assertEquals("intro", market?.questId)
        assertEquals("intro", arena?.questId)
    }

    @Test
    fun `legacy unscoped id is not treated as scoped key`() {
        assertNull(
            parseQuestStateStorageKey("intro")
        )
    }

    @Test
    fun `invalid storage key is rejected`() {
        assertNull(parseQuestStateStorageKey("/intro"))
        assertNull(parseQuestStateStorageKey("market/"))
        assertNull(parseQuestStateStorageKey(" "))
    }
}
