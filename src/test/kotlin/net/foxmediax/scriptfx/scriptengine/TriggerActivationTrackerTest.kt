
package net.foxmediax.scriptfx.scriptengine

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TriggerActivationTrackerTest {

    private fun worldStart(
        once: Boolean = true
    ) = Trigger.WorldStart(
        scriptName = "startup",
        body = emptyList(),
        projectName = "market",
        once = once
    )

    private fun checkpoint(
        onExit: Boolean = false,
        once: Boolean = false
    ) = Trigger.Checkpoint(
        x = 100.0,
        y = 64.0,
        z = 200.0,
        dimension = "overworld",
        radius = 5.0,
        scriptName = "zone",
        body = emptyList(),
        projectName = "market",
        onExit = onExit,
        once = once
    )

    @Test
    fun `once trigger cannot fire again after successful start`() {
        val tracker = TriggerActivationTracker()
        val trigger = worldStart()

        assertTrue(tracker.canFire(trigger))

        tracker.markStarted(trigger)

        assertFalse(tracker.canFire(trigger))
    }

    @Test
    fun `once false trigger can fire repeatedly`() {
        val tracker = TriggerActivationTracker()
        val trigger = worldStart(once = false)

        assertTrue(tracker.canFire(trigger))

        tracker.markStarted(trigger)

        assertTrue(tracker.canFire(trigger))
    }

    @Test
    fun `equal but distinct triggers have independent once state`() {
        val tracker = TriggerActivationTracker()
        val first = worldStart()
        val second = worldStart()

        // Data-классы структурно равны, но представляют разные регистрации.
        assertEquals(first, second)

        tracker.markStarted(first)

        assertFalse(tracker.canFire(first))
        assertTrue(tracker.canFire(second))
    }

    @Test
    fun `once trigger remains available when start was not accepted`() {
        val tracker = TriggerActivationTracker()
        val trigger = worldStart()

        // markStarted не вызывается, если планировщик отклонил запуск.
        assertTrue(tracker.canFire(trigger))
        assertTrue(tracker.canFire(trigger))
    }

    @Test
    fun `checkpoint detects enter stay exit and stay outside`() {
        val tracker = TriggerActivationTracker()
        val playerId = UUID.randomUUID()
        val zone = checkpoint()

        assertEquals(
            CheckpointTransition.ENTERED,
            tracker.updateCheckpointState(playerId, zone, true)
        )

        assertEquals(
            CheckpointTransition.NONE,
            tracker.updateCheckpointState(playerId, zone, true)
        )

        assertEquals(
            CheckpointTransition.EXITED,
            tracker.updateCheckpointState(playerId, zone, false)
        )

        assertEquals(
            CheckpointTransition.NONE,
            tracker.updateCheckpointState(playerId, zone, false)
        )
    }

    @Test
    fun `normal checkpoint fires only on entry`() {
        val tracker = TriggerActivationTracker()
        val zone = checkpoint(onExit = false)

        assertTrue(
            tracker.shouldFireOnCheckpointTransition(
                zone,
                CheckpointTransition.ENTERED
            )
        )

        assertFalse(
            tracker.shouldFireOnCheckpointTransition(
                zone,
                CheckpointTransition.EXITED
            )
        )

        assertFalse(
            tracker.shouldFireOnCheckpointTransition(
                zone,
                CheckpointTransition.NONE
            )
        )
    }

    @Test
    fun `onExit checkpoint fires only on exit`() {
        val tracker = TriggerActivationTracker()
        val zone = checkpoint(onExit = true)

        assertFalse(
            tracker.shouldFireOnCheckpointTransition(
                zone,
                CheckpointTransition.ENTERED
            )
        )

        assertTrue(
            tracker.shouldFireOnCheckpointTransition(
                zone,
                CheckpointTransition.EXITED
            )
        )

        assertFalse(
            tracker.shouldFireOnCheckpointTransition(
                zone,
                CheckpointTransition.NONE
            )
        )
    }

    @Test
    fun `checkpoint state is independent for different players`() {
        val tracker = TriggerActivationTracker()
        val firstPlayer = UUID.randomUUID()
        val secondPlayer = UUID.randomUUID()
        val zone = checkpoint()

        assertEquals(
            CheckpointTransition.ENTERED,
            tracker.updateCheckpointState(firstPlayer, zone, true)
        )

        assertEquals(
            CheckpointTransition.ENTERED,
            tracker.updateCheckpointState(secondPlayer, zone, true)
        )
    }

    @Test
    fun `removing player clears only their checkpoint state`() {
        val tracker = TriggerActivationTracker()
        val firstPlayer = UUID.randomUUID()
        val secondPlayer = UUID.randomUUID()
        val zone = checkpoint()

        tracker.updateCheckpointState(firstPlayer, zone, true)
        tracker.updateCheckpointState(secondPlayer, zone, true)

        tracker.removePlayer(firstPlayer)

        assertEquals(
            CheckpointTransition.ENTERED,
            tracker.updateCheckpointState(firstPlayer, zone, true)
        )

        assertEquals(
            CheckpointTransition.NONE,
            tracker.updateCheckpointState(secondPlayer, zone, true)
        )
    }

    @Test
    fun `clear resets once and checkpoint states`() {
        val tracker = TriggerActivationTracker()
        val trigger = worldStart()
        val playerId = UUID.randomUUID()
        val zone = checkpoint()

        tracker.markStarted(trigger)
        tracker.updateCheckpointState(playerId, zone, true)

        tracker.clear()

        assertTrue(tracker.canFire(trigger))

        assertEquals(
            CheckpointTransition.ENTERED,
            tracker.updateCheckpointState(playerId, zone, true)
        )
    }

    @Test
    fun `same trigger id in different projects has independent once state`() {
        val tracker = TriggerActivationTracker()

        val market = Trigger.WorldStart(
            scriptName = "startup",
            body = emptyList(),
            projectName = "market",
            once = true
        )

        val forest = Trigger.WorldStart(
            scriptName = "startup",
            body = emptyList(),
            projectName = "forest",
            once = true
        )

        tracker.markStarted(market)

        assertFalse(tracker.canFire(market))
        assertTrue(tracker.canFire(forest))
    }
}
