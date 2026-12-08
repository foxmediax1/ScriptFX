
package net.foxmediax.scriptfx.npc

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NpcPersistentIndexStoreTest {

    private fun record(
        project: String,
        id: String = "merchant",
        uuid: UUID = UUID.randomUUID(),
        dimension: String = "minecraft:overworld",
        chunkX: Int? = 2,
        chunkZ: Int? = 3
    ) = NpcPersistentRecord(
        projectName = project,
        npcId = id,
        entityUuid = uuid.toString(),
        dimension = dimension,
        chunkX = chunkX,
        chunkZ = chunkZ
    )

    @Test
    fun `same npc id is allowed in different projects`() {
        val store = NpcPersistentIndexStore()

        val market = record("market")
        val forest = record("forest")

        assertEquals(
            NpcPersistentRegistration.ADDED,
            store.register(market)
        )

        assertEquals(
            NpcPersistentRegistration.ADDED,
            store.register(forest)
        )

        assertEquals(
            market,
            store.find("market", "merchant")
        )

        assertEquals(
            forest,
            store.find("forest", "merchant")
        )

        assertEquals(2, store.snapshot().size)
    }

    @Test
    fun `different uuid cannot claim same project npc id`() {
        val store = NpcPersistentIndexStore()

        val original = record("market")
        val duplicate = record("market")

        assertEquals(
            NpcPersistentRegistration.ADDED,
            store.register(original)
        )

        assertEquals(
            NpcPersistentRegistration.CONFLICT,
            store.register(duplicate)
        )

        assertEquals(
            original,
            store.find("market", "merchant")
        )

        assertEquals(1, store.snapshot().size)
    }

    @Test
    fun `same entity updates its dimension`() {
        val store = NpcPersistentIndexStore()
        val uuid = UUID.randomUUID()

        val overworld = record(
            project = "market",
            uuid = uuid,
            dimension = "minecraft:overworld"
        )

        val nether = record(
            project = "market",
            uuid = uuid,
            dimension = "minecraft:the_nether"
        )

        assertEquals(
            NpcPersistentRegistration.ADDED,
            store.register(overworld)
        )

        assertEquals(
            NpcPersistentRegistration.UPDATED,
            store.register(nether)
        )

        assertEquals(
            nether,
            store.find("market", "merchant")
        )
    }

    @Test
    fun `same entity updates its chunk coordinates`() {
        val store = NpcPersistentIndexStore()
        val uuid = UUID.randomUUID()

        val original = record(
            project = "market",
            uuid = uuid,
            chunkX = 2,
            chunkZ = 3
        )

        val moved = record(
            project = "market",
            uuid = uuid,
            chunkX = 18,
            chunkZ = -7
        )

        assertEquals(
            NpcPersistentRegistration.ADDED,
            store.register(original)
        )

        assertEquals(
            NpcPersistentRegistration.UPDATED,
            store.register(moved)
        )

        assertEquals(
            moved,
            store.find("market", "merchant")
        )
    }

    @Test
    fun `find all returns same npc id from every project`() {
        val store = NpcPersistentIndexStore()

        val market = record("market")
        val forest = record("forest")
        val guard = record(
            project = "forest",
            id = "guard"
        )

        store.register(market)
        store.register(forest)
        store.register(guard)

        val matches = store.findAll("merchant")

        assertEquals(2, matches.size)
        assertTrue(matches.contains(market))
        assertTrue(matches.contains(forest))
    }

    @Test
    fun `remove requires matching entity uuid`() {
        val store = NpcPersistentIndexStore()
        val original = record("market")

        store.register(original)

        assertNull(
            store.removeMatching(
                projectName = "market",
                npcId = "merchant",
                entityUuid = UUID.randomUUID().toString()
            )
        )

        assertEquals(
            original,
            store.find("market", "merchant")
        )

        assertEquals(
            original,
            store.removeMatching(
                projectName = "market",
                npcId = "merchant",
                entityUuid = original.entityUuid
            )
        )

        assertNull(
            store.find("market", "merchant")
        )
    }

    @Test
    fun `remove all deletes id from every project only`() {
        val store = NpcPersistentIndexStore()

        val marketMerchant = record("market")
        val forestMerchant = record("forest")
        val forestGuard = record(
            project = "forest",
            id = "guard"
        )

        store.register(marketMerchant)
        store.register(forestMerchant)
        store.register(forestGuard)

        val removed = store.removeAll("merchant")

        assertEquals(2, removed.size)
        assertTrue(removed.contains(marketMerchant))
        assertTrue(removed.contains(forestMerchant))

        assertNull(store.find("market", "merchant"))
        assertNull(store.find("forest", "merchant"))

        assertEquals(
            forestGuard,
            store.find("forest", "guard")
        )
    }

    @Test
    fun `replace all restores saved records and ignores invalid uuid`() {
        val store = NpcPersistentIndexStore()

        val market = record("market")
        val forest = record("forest")

        store.replaceAll(
            listOf(
                market,
                forest,
                NpcPersistentRecord(
                    projectName = "broken",
                    npcId = "merchant",
                    entityUuid = "not-a-uuid",
                    dimension = "minecraft:overworld"
                ),
                NpcPersistentRecord(
                    projectName = "empty",
                    npcId = "",
                    entityUuid = UUID.randomUUID().toString(),
                    dimension = "minecraft:overworld"
                )
            )
        )

        assertEquals(
            market,
            store.find("market", "merchant")
        )

        assertEquals(
            forest,
            store.find("forest", "merchant")
        )

        assertNull(store.find("broken", "merchant"))
        assertNull(store.find("empty", ""))

        assertEquals(2, store.snapshot().size)
    }

    @Test
    fun `same uuid registration is idempotent`() {
        val store = NpcPersistentIndexStore()
        val original = record("market")

        assertEquals(
            NpcPersistentRegistration.ADDED,
            store.register(original)
        )

        assertEquals(
            NpcPersistentRegistration.UNCHANGED,
            store.register(original)
        )

        assertSame(
            original,
            store.find("market", "merchant")
        )

        assertFalse(store.snapshot().isEmpty())
    }

    @Test
    fun `legacy record receives coordinates after entity load`() {
        val store = NpcPersistentIndexStore()
        val uuid = UUID.randomUUID()

        val legacy = record(
            project = "",
            uuid = uuid,
            chunkX = null,
            chunkZ = null
        )

        val migrated = record(
            project = "",
            uuid = uuid,
            chunkX = -12,
            chunkZ = 21
        )

        assertEquals(
            NpcPersistentRegistration.ADDED,
            store.register(legacy)
        )

        assertEquals(
            NpcPersistentRegistration.UPDATED,
            store.register(migrated)
        )

        assertEquals(
            migrated,
            store.find("", "merchant")
        )
    }
}
