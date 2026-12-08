
package net.foxmediax.scriptfx.scriptengine

import java.util.Collections
import java.util.IdentityHashMap
import java.util.UUID

internal enum class CheckpointTransition {
    NONE,
    ENTERED,
    EXITED
}

/**
 * Отслеживает состояние активации триггеров.
 *
 * Класс не зависит от Minecraft и может проверяться обычными unit-тестами.
 */
internal class TriggerActivationTracker {

    /**
     * Используем identity-сравнение: два разных триггера
     * с одинаковыми полями должны иметь независимое состояние once.
     */
    private val firedOnce: MutableSet<Trigger> =
        Collections.newSetFromMap(
            IdentityHashMap<Trigger, Boolean>()
        )

    /**
     * Зоны, внутри которых находится каждый игрок.
     */
    private val checkpointsByPlayer =
        HashMap<UUID, MutableSet<Trigger.Checkpoint>>()

    fun canFire(trigger: Trigger): Boolean =
        !trigger.once || trigger !in firedOnce

    /**
     * Вызывать только после успешного принятия запуска планировщиком.
     */
    fun markStarted(trigger: Trigger) {
        if (trigger.once) {
            firedOnce.add(trigger)
        }
    }

    /**
     * Обновляет состояние нахождения игрока в зоне.
     */
    fun updateCheckpointState(
        playerId: UUID,
        checkpoint: Trigger.Checkpoint,
        isInside: Boolean
    ): CheckpointTransition {
        val checkpoints = checkpointsByPlayer.getOrPut(playerId) {
            HashSet()
        }

        return if (isInside) {
            if (checkpoints.add(checkpoint)) {
                CheckpointTransition.ENTERED
            } else {
                CheckpointTransition.NONE
            }
        } else {
            if (checkpoints.remove(checkpoint)) {
                CheckpointTransition.EXITED
            } else {
                CheckpointTransition.NONE
            }
        }
    }

    /**
     * Определяет, должно ли событие входа/выхода запускать триггер.
     */
    fun shouldFireOnCheckpointTransition(
        checkpoint: Trigger.Checkpoint,
        transition: CheckpointTransition
    ): Boolean {
        return when (transition) {
            CheckpointTransition.ENTERED -> !checkpoint.onExit
            CheckpointTransition.EXITED -> checkpoint.onExit
            CheckpointTransition.NONE -> false
        }
    }

    fun removePlayer(playerId: UUID) {
        checkpointsByPlayer.remove(playerId)
    }

    /**
     * Удаляет состояние конкретного триггера.
     *
     * Нужно при обновлении JSON-реестра: старый объект триггера
     * больше не должен удерживать once или состояние checkpoint.
     */
    fun removeTrigger(trigger: Trigger) {
        firedOnce.remove(trigger)

        if (trigger is Trigger.Checkpoint) {
            checkpointsByPlayer.values.forEach { checkpoints ->
                checkpoints.remove(trigger)
            }
        }
    }

    fun clear() {
        firedOnce.clear()
        checkpointsByPlayer.clear()
    }
}
