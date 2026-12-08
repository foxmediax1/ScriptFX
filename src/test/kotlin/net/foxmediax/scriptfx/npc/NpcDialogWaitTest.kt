
package net.foxmediax.scriptfx.npc

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class NpcDialogWaitTest {

    private val playerId = UUID.randomUUID()

    @AfterEach
    fun cleanup() {
        NpcDialogWait.clearPlayer(playerId)
    }

    @Test
    fun `new project session cancels previous unfinished dialog`() {
        val firstNpc = UUID.randomUUID()
        val secondNpc = UUID.randomUUID()

        val first = NpcDialogWait.begin(
            playerId,
            "forest",
            firstNpc
        )

        val second = NpcDialogWait.begin(
            playerId,
            "desert",
            secondNpc
        )

        assertEquals(
            firstNpc,
            second.replacedNpcUuid
        )

        assertTrue(
            NpcDialogWait.isDone(first.id)
        )

        assertEquals(
            0,
            NpcDialogWait.chosen(first.id)
        )

        assertFalse(
            NpcDialogWait.isCurrent(
                playerId,
                first.id
            )
        )

        assertTrue(
            NpcDialogWait.isCurrent(
                playerId,
                second.id
            )
        )

        assertFalse(
            NpcDialogWait.isDone(second.id)
        )
    }

    @Test
    fun `stale answer cannot complete current dialog`() {
        val first = NpcDialogWait.begin(
            playerId,
            "forest"
        )

        val second = NpcDialogWait.begin(
            playerId,
            "desert"
        )

        NpcDialogWait.notifyChoice(
            playerId,
            first.id,
            2
        )

        assertFalse(
            NpcDialogWait.isDone(second.id)
        )

        NpcDialogWait.notifyChoice(
            playerId,
            second.id,
            3
        )

        assertTrue(
            NpcDialogWait.isDone(second.id)
        )

        assertEquals(
            3,
            NpcDialogWait.chosen(second.id)
        )
    }

    @Test
    fun `resolved choice remains readable after new dialog opens`() {
        val first = NpcDialogWait.begin(
            playerId,
            "forest"
        )

        NpcDialogWait.notifyChoice(
            playerId,
            first.id,
            2
        )

        val second = NpcDialogWait.begin(
            playerId,
            "desert"
        )

        assertTrue(
            NpcDialogWait.isDone(first.id)
        )

        assertEquals(
            2,
            NpcDialogWait.chosen(first.id)
        )

        assertFalse(
            NpcDialogWait.isDone(second.id)
        )
    }

    @Test
    fun `clearing old session does not remove current session`() {
        val first = NpcDialogWait.begin(
            playerId,
            "forest"
        )

        val second = NpcDialogWait.begin(
            playerId,
            "desert"
        )

        assertFalse(
            NpcDialogWait.clear(first.id)
        )

        assertTrue(
            NpcDialogWait.isCurrent(
                playerId,
                second.id
            )
        )

        assertTrue(
            NpcDialogWait.clear(second.id)
        )

        assertTrue(
            NpcDialogWait.isDone(second.id)
        )
    }

    @Test
    fun `zero button resolves dialog as cancelled`() {
        val session = NpcDialogWait.begin(
            playerId,
            "forest"
        )

        NpcDialogWait.notifyChoice(
            playerId,
            session.id,
            0
        )

        assertTrue(
            NpcDialogWait.isDone(session.id)
        )

        assertEquals(
            0,
            NpcDialogWait.chosen(session.id)
        )
    }

    @Test
    fun `disconnect clears player dialog sessions`() {
        val session = NpcDialogWait.begin(
            playerId,
            "forest",
            UUID.randomUUID()
        )

        NpcDialogWait.clearPlayer(playerId)

        assertTrue(
            NpcDialogWait.isDone(session.id)
        )

        assertEquals(
            0,
            NpcDialogWait.chosen(session.id)
        )

        assertFalse(
            NpcDialogWait.isCurrent(
                playerId,
                session.id
            )
        )
    }

    @Test
    fun `different players have independent dialog sessions`() {
        val otherPlayer = UUID.randomUUID()

        val first = NpcDialogWait.begin(
            playerId,
            "forest"
        )

        val second = NpcDialogWait.begin(
            otherPlayer,
            "forest"
        )

        NpcDialogWait.notifyChoice(
            playerId,
            first.id,
            1
        )

        assertTrue(
            NpcDialogWait.isDone(first.id)
        )

        assertFalse(
            NpcDialogWait.isDone(second.id)
        )

        NpcDialogWait.clearPlayer(otherPlayer)
    }


    @Test
    fun `removing npc cancels only its unfinished dialogs`() {
        val removedNpc = UUID.randomUUID()
        val otherNpc = UUID.randomUUID()
        val otherPlayer = UUID.randomUUID()

        val removedSession = NpcDialogWait.begin(
            playerId,
            "forest",
            removedNpc
        )

        val otherSession = NpcDialogWait.begin(
            otherPlayer,
            "desert",
            otherNpc
        )

        val cancellations = NpcDialogWait.cancelForNpc(removedNpc)

        assertEquals(
            listOf(
                NpcDialogCancellation(
                    playerId = playerId,
                    sessionId = removedSession.id
                )
            ),
            cancellations
        )

        assertTrue(NpcDialogWait.isDone(removedSession.id))
        assertEquals(0, NpcDialogWait.chosen(removedSession.id))

        // Сессия остаётся активной до обработки ScriptRunner.
        assertTrue(
            NpcDialogWait.isCurrent(
                playerId,
                removedSession.id
            )
        )

        // Диалог с другим NPC не затронут.
        assertFalse(NpcDialogWait.isDone(otherSession.id))
        assertTrue(
            NpcDialogWait.isCurrent(
                otherPlayer,
                otherSession.id
            )
        )

        NpcDialogWait.clearPlayer(otherPlayer)
    }

    @Test
    fun `removing npc does not overwrite an already selected answer`() {
        val npcUuid = UUID.randomUUID()

        val session = NpcDialogWait.begin(
            playerId,
            "forest",
            npcUuid
        )

        NpcDialogWait.notifyChoice(
            playerId,
            session.id,
            3
        )

        val cancellations = NpcDialogWait.cancelForNpc(npcUuid)

        assertTrue(cancellations.isEmpty())
        assertTrue(NpcDialogWait.isDone(session.id))
        assertEquals(3, NpcDialogWait.chosen(session.id))
    }

}
