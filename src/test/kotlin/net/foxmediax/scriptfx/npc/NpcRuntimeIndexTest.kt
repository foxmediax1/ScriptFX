
package net.foxmediax.scriptfx.npc

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NpcRuntimeIndexTest {

    @Test
    fun `same npc id can exist in different projects`() {
        val index = NpcRuntimeIndex<String>()

        index.put("market", "merchant", "market-entity")
        index.put("forest", "merchant", "forest-entity")

        assertEquals(
            "market-entity",
            index.get("market", "merchant")
        )

        assertEquals(
            "forest-entity",
            index.get("forest", "merchant")
        )

        assertEquals(2, index.size)
    }

    @Test
    fun `unique lookup works when only one project contains id`() {
        val index = NpcRuntimeIndex<String>()

        index.put("market", "merchant", "entity")

        assertEquals(
            "entity",
            index.getUnique("merchant")
        )
    }

    @Test
    fun `unique lookup returns null when id is ambiguous`() {
        val index = NpcRuntimeIndex<String>()

        index.put("market", "merchant", "market-entity")
        index.put("forest", "merchant", "forest-entity")

        assertNull(index.getUnique("merchant"))
    }

    @Test
    fun `project removal does not affect another project`() {
        val index = NpcRuntimeIndex<String>()

        index.put("market", "merchant", "market-entity")
        index.put("forest", "merchant", "forest-entity")

        assertEquals(
            "market-entity",
            index.remove("market", "merchant")
        )

        assertNull(index.get("market", "merchant"))

        assertEquals(
            "forest-entity",
            index.get("forest", "merchant")
        )

        assertEquals(1, index.size)
    }

    @Test
    fun `unique removal refuses ambiguous id`() {
        val index = NpcRuntimeIndex<String>()

        index.put("market", "merchant", "market-entity")
        index.put("forest", "merchant", "forest-entity")

        assertNull(index.removeUnique("merchant"))
        assertEquals(2, index.size)
    }

    @Test
    fun `remove all deletes id from every project`() {
        val index = NpcRuntimeIndex<String>()

        index.put("market", "merchant", "market-entity")
        index.put("forest", "merchant", "forest-entity")
        index.put("forest", "guard", "guard-entity")

        val removed = index.removeAll("merchant")

        assertEquals(
            setOf("market-entity", "forest-entity"),
            removed.toSet()
        )

        assertFalse(index.containsNpcId("merchant"))
        assertTrue(index.containsNpcId("guard"))
        assertEquals(1, index.size)
    }

    @Test
    fun `clear removes all project entries`() {
        val index = NpcRuntimeIndex<String>()

        index.put("market", "merchant", "one")
        index.put("forest", "guard", "two")

        index.clear()

        assertEquals(0, index.size)
        assertTrue(index.snapshot().isEmpty())
    }

    @Test
    fun `snapshot preserves project and npc keys`() {
        val index = NpcRuntimeIndex<String>()

        index.put("market", "merchant", "one")
        index.put("forest", "merchant", "two")

        val snapshot = index.snapshot()

        assertEquals(
            "one",
            snapshot[NpcRuntimeKey("market", "merchant")]
        )

        assertEquals(
            "two",
            snapshot[NpcRuntimeKey("forest", "merchant")]
        )
    }
}
