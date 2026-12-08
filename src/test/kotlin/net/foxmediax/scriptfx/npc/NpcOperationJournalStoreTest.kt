
package net.foxmediax.scriptfx.npc

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NpcOperationJournalStoreTest {

    private fun record(
        project: String = "market",
        id: String = "merchant",
        uuid: UUID = UUID.randomUUID(),
        dimension: String = "minecraft:overworld",
        chunkX: Int = 2,
        chunkZ: Int = 3,
        operation: NpcOperationType = NpcOperationType.SPAWN_PENDING,
        startedAt: Long = 1000L
    ) = NpcOperationRecord(
        projectName = project,
        npcId = id,
        entityUuid = uuid.toString(),
        dimension = dimension,
        chunkX = chunkX,
        chunkZ = chunkZ,
        operation = operation,
        startedAtMillis = startedAt
    )

    @Test
    fun `spawn operation can be registered and found`() {
        val store = NpcOperationJournalStore()
        val operation = record()

        assertTrue(store.put(operation))

        assertEquals(
            operation,
            store.findByUuid(operation.entityUuid)
        )

        assertEquals(
            operation,
            store.find(
                "market",
                "merchant",
                NpcOperationType.SPAWN_PENDING
            )
        )
    }

    @Test
    fun `same npc id is allowed in different projects`() {
        val store = NpcOperationJournalStore()

        val market = record(
            project = "market"
        )

        val forest = record(
            project = "forest"
        )

        assertTrue(store.put(market))
        assertTrue(store.put(forest))

        assertEquals(2, store.snapshot().size)

        assertEquals(
            market,
            store.find("market", "merchant")
        )

        assertEquals(
            forest,
            store.find("forest", "merchant")
        )
    }

    @Test
    fun `different uuid cannot reserve same project npc id`() {
        val store = NpcOperationJournalStore()

        val original = record()
        val duplicate = record()

        assertTrue(store.put(original))
        assertFalse(store.put(duplicate))

        assertEquals(
            original,
            store.find("market", "merchant")
        )

        assertEquals(1, store.snapshot().size)
    }

    @Test
    fun `spawn operation can transition to removal`() {
        val store = NpcOperationJournalStore()
        val spawned = record()

        val removal = spawned.copy(
            operation = NpcOperationType.REMOVE_PENDING,
            startedAtMillis = 2000L
        )

        assertTrue(store.put(spawned))
        assertTrue(store.put(removal))

        assertEquals(
            removal,
            store.findByUuid(spawned.entityUuid)
        )

        assertEquals(
            0,
            store.findAll(NpcOperationType.SPAWN_PENDING).size
        )

        assertEquals(
            1,
            store.findAll(NpcOperationType.REMOVE_PENDING).size
        )
    }

    @Test
    fun `location update preserves operation and start time`() {
        val store = NpcOperationJournalStore()
        val original = record()

        assertTrue(store.put(original))

        assertTrue(
            store.updateLocation(
                entityUuid = original.entityUuid,
                dimension = "minecraft:the_nether",
                chunkX = -12,
                chunkZ = 27
            )
        )

        val updated = store.findByUuid(
            original.entityUuid
        )

        assertEquals(
            "minecraft:the_nether",
            updated?.dimension
        )

        assertEquals(-12, updated?.chunkX)
        assertEquals(27, updated?.chunkZ)

        assertEquals(
            original.operation,
            updated?.operation
        )

        assertEquals(
            original.startedAtMillis,
            updated?.startedAtMillis
        )
    }

    @Test
    fun `location update returns false for unknown uuid`() {
        val store = NpcOperationJournalStore()

        assertFalse(
            store.updateLocation(
                entityUuid = UUID.randomUUID().toString(),
                dimension = "minecraft:overworld",
                chunkX = 0,
                chunkZ = 0
            )
        )
    }

    @Test
    fun `complete requires matching operation type`() {
        val store = NpcOperationJournalStore()
        val operation = record()

        assertTrue(store.put(operation))

        assertNull(
            store.remove(
                operation.entityUuid,
                NpcOperationType.REMOVE_PENDING
            )
        )

        assertEquals(
            operation,
            store.findByUuid(operation.entityUuid)
        )

        assertEquals(
            operation,
            store.remove(
                operation.entityUuid,
                NpcOperationType.SPAWN_PENDING
            )
        )

        assertNull(
            store.findByUuid(operation.entityUuid)
        )
    }

    @Test
    fun `replace all restores valid operations and ignores invalid records`() {
        val store = NpcOperationJournalStore()

        val validSpawn = record(
            project = "market"
        )

        val validRemoval = record(
            project = "forest",
            operation = NpcOperationType.REMOVE_PENDING,
            startedAt = 5000L
        )

        val invalidUuid = validSpawn.copy(
            projectName = "broken",
            entityUuid = "invalid-uuid"
        )

        val emptyId = validSpawn.copy(
            projectName = "empty",
            npcId = ""
        )

        val emptyDimension = validSpawn.copy(
            projectName = "dimension",
            dimension = ""
        )

        val invalidTime = validSpawn.copy(
            projectName = "time",
            startedAtMillis = -1L
        )

        store.replaceAll(
            listOf(
                validSpawn,
                validRemoval,
                invalidUuid,
                emptyId,
                emptyDimension,
                invalidTime
            )
        )

        assertEquals(2, store.snapshot().size)

        assertEquals(
            validSpawn,
            store.find("market", "merchant")
        )

        assertEquals(
            validRemoval,
            store.find("forest", "merchant")
        )

        assertNull(
            store.find("broken", "merchant")
        )
    }

    @Test
    fun `snapshot preserves all operation fields`() {
        val store = NpcOperationJournalStore()

        val original = record(
            project = "forest",
            id = "guard",
            dimension = "minecraft:the_end",
            chunkX = -18,
            chunkZ = 45,
            operation = NpcOperationType.REMOVE_PENDING,
            startedAt = 987654L
        )

        assertTrue(store.put(original))

        val restored = NpcOperationJournalStore()
        restored.replaceAll(store.snapshot())

        assertEquals(
            original,
            restored.findByUuid(original.entityUuid)
        )
    }

    @Test
    fun `clear removes every operation`() {
        val store = NpcOperationJournalStore()

        assertTrue(
            store.put(
                record(project = "market")
            )
        )

        assertTrue(
            store.put(
                record(project = "forest")
            )
        )

        store.clear()

        assertTrue(store.snapshot().isEmpty())
    }
}
