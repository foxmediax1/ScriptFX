package net.foxmediax.scriptfx.npc

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NpcRuntimeTest {

    @Test
    fun `same npc id has independent runtime states in different projects`() =
        withCleanRuntime {
            val market = createState("market")
            val forest = createState("forest")

            NpcRuntime.put("market", "merchant", market)
            NpcRuntime.put("forest", "merchant", forest)

            assertSame(
                market,
                NpcRuntime.get("market", "merchant")
            )

            assertSame(
                forest,
                NpcRuntime.get("forest", "merchant")
            )

            assertTrue(
                NpcRuntime.isSpawned("market", "merchant")
            )

            assertTrue(
                NpcRuntime.isSpawned("forest", "merchant")
            )

            assertTrue(
                NpcRuntime.isSpawned("merchant")
            )

            assertNull(NpcRuntime.get("merchant"))
        }

    @Test
    fun `npc variables are isolated between projects`() =
        withCleanRuntime {
            NpcRuntime.put(
                "market",
                "merchant",
                createState("market")
            )

            NpcRuntime.put(
                "forest",
                "merchant",
                createState("forest")
            )

            NpcRuntime.setVar(
                "market",
                "merchant",
                "coins",
                "150"
            )

            NpcRuntime.setVar(
                "forest",
                "merchant",
                "coins",
                "25"
            )

            assertEquals(
                "150",
                NpcRuntime.getVar(
                    "market",
                    "merchant",
                    "coins"
                )
            )

            assertEquals(
                "25",
                NpcRuntime.getVar(
                    "forest",
                    "merchant",
                    "coins"
                )
            )
        }

    @Test
    fun `ambiguous legacy lookup does not resolve npc from arbitrary project`() =
        withCleanRuntime {
            val market = createState("market")
            val forest = createState("forest")

            NpcRuntime.put("market", "merchant", market)
            NpcRuntime.put("forest", "merchant", forest)

            assertNull(
                NpcRuntime.get("merchant")
            )

            assertNull(
                NpcRuntime.getVar("merchant", "coins")
            )

            NpcRuntime.setVar(
                "merchant",
                "coins",
                "999"
            )

            assertNull(market.variables["coins"])
            assertNull(forest.variables["coins"])
        }

    @Test
    fun `removing npc from one project preserves other project`() =
        withCleanRuntime {
            val market = createState("market")
            val forest = createState("forest")

            NpcRuntime.put("market", "merchant", market)
            NpcRuntime.put("forest", "merchant", forest)

            val removed = NpcRuntime.remove(
                "market",
                "merchant"
            )

            assertSame(market, removed)

            assertNull(
                NpcRuntime.get("market", "merchant")
            )

            assertSame(
                forest,
                NpcRuntime.get("forest", "merchant")
            )

            assertFalse(
                NpcRuntime.isSpawned("market", "merchant")
            )

            assertTrue(
                NpcRuntime.isSpawned("forest", "merchant")
            )
        }

    @Test
    fun `legacy removal refuses ambiguous npc id`() =
        withCleanRuntime {
            val market = createState("market")
            val forest = createState("forest")

            NpcRuntime.put("market", "merchant", market)
            NpcRuntime.put("forest", "merchant", forest)

            assertNull(
                NpcRuntime.remove("merchant")
            )

            assertSame(
                market,
                NpcRuntime.get("market", "merchant")
            )

            assertSame(
                forest,
                NpcRuntime.get("forest", "merchant")
            )
        }

    @Test
    fun `remove all deletes npc from every project but preserves other ids`() =
        withCleanRuntime {
            val marketMerchant = createState("market")
            val forestMerchant = createState("forest")
            val forestGuard = createState("forest", "Guard")

            NpcRuntime.put(
                "market",
                "merchant",
                marketMerchant
            )

            NpcRuntime.put(
                "forest",
                "merchant",
                forestMerchant
            )

            NpcRuntime.put(
                "forest",
                "guard",
                forestGuard
            )

            val removed = NpcRuntime.removeAll("merchant")

            assertEquals(2, removed.size)
            assertTrue(removed.any { it === marketMerchant })
            assertTrue(removed.any { it === forestMerchant })

            assertNull(
                NpcRuntime.get("market", "merchant")
            )

            assertNull(
                NpcRuntime.get("forest", "merchant")
            )

            assertSame(
                forestGuard,
                NpcRuntime.get("forest", "guard")
            )

            assertFalse(
                NpcRuntime.isSpawned("merchant")
            )

            assertTrue(
                NpcRuntime.isSpawned("guard")
            )
        }

    @Test
    fun `legacy api works when npc id is unique`() =
        withCleanRuntime {
            val state = createState("market")

            NpcRuntime.put(
                "merchant",
                state
            )

            assertSame(
                state,
                NpcRuntime.get("merchant")
            )

            NpcRuntime.setVar(
                "merchant",
                "coins",
                "100"
            )

            assertEquals(
                "100",
                NpcRuntime.getVar(
                    "merchant",
                    "coins"
                )
            )

            assertSame(
                state,
                NpcRuntime.remove("merchant")
            )

            assertNull(
                NpcRuntime.get("merchant")
            )
        }

    private fun createState(
        projectName: String,
        displayName: String = "Merchant"
    ): NpcRuntimeState {
        return NpcRuntimeState(
            definitionId = "merchant",
            entityUuid = UUID.randomUUID(),
            mode = NpcMode.INTERACT,
            anim = "idle",
            invulnerable = false,
            lookAtPlayer = true,
            gravity = true,
            collide = true,
            nametag = true,
            silent = false,
            displayName = displayName,
            maxHealth = 20f,
            projectName = projectName
        )
    }

    private fun <T> withCleanRuntime(
        block: () -> T
    ): T {
        NpcRuntime.clear()

        return try {
            block()
        } finally {
            NpcRuntime.clear()
        }
    }


    @Test
    fun `entity death removes only matching runtime entity`() =
        withCleanRuntime {
            val market = createState("market")
            val forest = createState("forest")

            NpcRuntime.put("market", "merchant", market)
            NpcRuntime.put("forest", "merchant", forest)

            // Устаревший UUID не должен удалять актуальную запись.
            assertFalse(
                NpcRuntime.removeIfEntityMatches(
                    "merchant",
                    UUID.randomUUID()
                )
            )

            assertSame(
                market,
                NpcRuntime.get("market", "merchant")
            )

            // Смерть NPC из forest удаляет только его запись.
            assertTrue(
                NpcRuntime.removeIfEntityMatches(
                    "merchant",
                    forest.entityUuid
                )
            )

            assertNull(
                NpcRuntime.get("forest", "merchant")
            )

            assertSame(
                market,
                NpcRuntime.get("market", "merchant")
            )
        }

    @Test
    fun `put if absent preserves existing runtime entity`() =
        withCleanRuntime {
            val active = createState("market")
            val loadedDuplicate = createState("market")

            NpcRuntime.put(
                "market",
                "merchant",
                active
            )

            val existing = NpcRuntime.putIfAbsent(
                "market",
                "merchant",
                loadedDuplicate
            )

            assertSame(active, existing)
            assertSame(
                active,
                NpcRuntime.get("market", "merchant")
            )

            assertFalse(
                active.entityUuid == loadedDuplicate.entityUuid
            )
        }
}