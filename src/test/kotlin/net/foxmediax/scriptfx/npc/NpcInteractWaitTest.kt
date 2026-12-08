
package net.foxmediax.scriptfx.npc

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class NpcInteractWaitTest {

    private val playerId = UUID.randomUUID()

    @AfterEach
    fun cleanup() {
        NpcInteractWait.clearPlayer(playerId)
    }

    @Test
    fun `sessions from different projects do not overlap`() {
        val forest = NpcInteractWait.begin(
            playerId,
            "X",
            "forest"
        )

        val desert = NpcInteractWait.begin(
            playerId,
            "X",
            "desert"
        )

        assertTrue(NpcInteractWait.isDone(forest.id))
        assertFalse(NpcInteractWait.isDone(desert.id))

        assertFalse(
            NpcInteractWait.isCurrent(
                playerId,
                forest.id
            )
        )

        assertTrue(
            NpcInteractWait.isCurrent(
                playerId,
                desert.id
            )
        )
    }

    @Test
    fun `stale key packet cannot complete new session`() {
        val first = NpcInteractWait.begin(
            playerId,
            "X",
            "forest"
        )

        val second = NpcInteractWait.begin(
            playerId,
            "X",
            "desert"
        )

        NpcInteractWait.notifyKey(
            playerId,
            first.id,
            "X"
        )

        assertFalse(
            NpcInteractWait.isDone(second.id)
        )

        NpcInteractWait.notifyKey(
            playerId,
            second.id,
            "X"
        )

        assertTrue(
            NpcInteractWait.isDone(second.id)
        )
    }

    @Test
    fun `wrong key does not complete session`() {
        val session = NpcInteractWait.begin(
            playerId,
            "E",
            "forest"
        )

        NpcInteractWait.notifyKey(
            playerId,
            session.id,
            "X"
        )

        assertFalse(
            NpcInteractWait.isDone(session.id)
        )
    }

    @Test
    fun `matching key is case insensitive`() {
        val session = NpcInteractWait.begin(
            playerId,
            "e",
            "forest"
        )

        NpcInteractWait.notifyKey(
            playerId,
            session.id,
            "E"
        )

        assertTrue(
            NpcInteractWait.isDone(session.id)
        )
    }

    @Test
    fun `another player cannot complete session`() {
        val session = NpcInteractWait.begin(
            playerId,
            "X",
            "forest"
        )

        NpcInteractWait.notifyKey(
            UUID.randomUUID(),
            session.id,
            "X"
        )

        assertFalse(
            NpcInteractWait.isDone(session.id)
        )
    }

    @Test
    fun `clearing old session does not remove new session`() {
        val first = NpcInteractWait.begin(
            playerId,
            "X",
            "forest"
        )

        val second = NpcInteractWait.begin(
            playerId,
            "E",
            "desert"
        )

        assertFalse(
            NpcInteractWait.clear(first.id)
        )

        assertTrue(
            NpcInteractWait.isCurrent(
                playerId,
                second.id
            )
        )

        NpcInteractWait.notifyKey(
            playerId,
            second.id,
            "E"
        )

        assertTrue(
            NpcInteractWait.isDone(second.id)
        )

        assertTrue(
            NpcInteractWait.clear(second.id)
        )
    }

    @Test
    fun `resolved session remains readable after new session starts`() {
        val first = NpcInteractWait.begin(
            playerId,
            "X",
            "forest"
        )

        NpcInteractWait.notifyKey(
            playerId,
            first.id,
            "X"
        )

        val second = NpcInteractWait.begin(
            playerId,
            "E",
            "desert"
        )

        assertTrue(
            NpcInteractWait.isDone(first.id)
        )

        assertFalse(
            NpcInteractWait.isDone(second.id)
        )
    }

    @Test
    fun `disconnect clears all player sessions`() {
        val first = NpcInteractWait.begin(
            playerId,
            "X",
            "forest"
        )

        val second = NpcInteractWait.begin(
            playerId,
            "E",
            "desert"
        )

        NpcInteractWait.clearPlayer(playerId)

        assertTrue(
            NpcInteractWait.isDone(first.id)
        )

        assertTrue(
            NpcInteractWait.isDone(second.id)
        )

        assertFalse(
            NpcInteractWait.isCurrent(
                playerId,
                second.id
            )
        )
    }

    @Test
    fun `different players have independent sessions`() {
        val otherPlayer = UUID.randomUUID()

        val first = NpcInteractWait.begin(
            playerId,
            "X",
            "forest"
        )

        val second = NpcInteractWait.begin(
            otherPlayer,
            "X",
            "forest"
        )

        NpcInteractWait.notifyKey(
            playerId,
            first.id,
            "X"
        )

        assertTrue(
            NpcInteractWait.isDone(first.id)
        )

        assertFalse(
            NpcInteractWait.isDone(second.id)
        )

        NpcInteractWait.clearPlayer(otherPlayer)
    }
}
