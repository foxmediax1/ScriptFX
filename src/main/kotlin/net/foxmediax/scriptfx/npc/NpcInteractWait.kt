
package net.foxmediax.scriptfx.npc

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Идентификатор отдельного ожидания нажатия клавиши.
 */
data class NpcInteractSession(
    val id: Long
)

/**
 * Ожидания клавиш NPC.
 *
 * Каждое ожидание получает уникальный sessionId.
 * Одновременные сценарии одного игрока не могут
 * завершить ожидание друг друга.
 */
object NpcInteractWait {

    private data class Wait(
        val playerId: UUID,
        val key: String,
        val projectName: String,
        @Volatile var done: Boolean = false
    )

    private val sequence = AtomicLong()

    private val sessions = ConcurrentHashMap<Long, Wait>()
    private val activeByPlayer = ConcurrentHashMap<UUID, Long>()

    /**
     * Создаёт новое ожидание.
     *
     * Незавершённое старое ожидание того же игрока
     * отменяется. Уже выполненное ожидание сохраняется,
     * чтобы его ScriptRunner успел прочитать результат.
     */
    @Synchronized
    fun begin(
        playerId: UUID,
        key: String,
        projectName: String? = null
    ): NpcInteractSession {
        val previousId = activeByPlayer[playerId]
        val previousWait = previousId?.let {
            sessions[it]
        }

        if (previousWait != null && !previousWait.done) {
            sessions.remove(previousId)
        }

        val sessionId = sequence.incrementAndGet()

        val normalizedProject = projectName
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            .orEmpty()

        sessions[sessionId] = Wait(
            playerId = playerId,
            key = key.trim(),
            projectName = normalizedProject
        )

        activeByPlayer[playerId] = sessionId

        return NpcInteractSession(sessionId)
    }

    /**
     * Отсутствующая сессия считается отменённой.
     * Поэтому старый ScriptRunner не зависает,
     * если его ожидание заменили другим.
     */
    fun isDone(sessionId: Long): Boolean =
        sessions[sessionId]?.done ?: true

    fun isCurrent(
        playerId: UUID,
        sessionId: Long
    ): Boolean =
        activeByPlayer[playerId] == sessionId &&
                sessions[sessionId]?.playerId == playerId

    /**
     * Удаляет только указанную сессию.
     * Старое ожидание не может удалить новое.
     */
    @Synchronized
    fun clear(sessionId: Long): Boolean {
        val wait = sessions.remove(sessionId) ?: return false

        return activeByPlayer.remove(
            wait.playerId,
            sessionId
        )
    }

    /**
     * Очистка всех ожиданий игрока при отключении.
     */
    @Synchronized
    fun clearPlayer(playerId: UUID) {
        activeByPlayer.remove(playerId)

        sessions.entries.removeIf {
            it.value.playerId == playerId
        }
    }

    /**
     * Принимает нажатие только от владельца активной сессии.
     */
    @Synchronized
    fun notifyKey(
        playerId: UUID,
        sessionId: Long,
        key: String
    ) {
        if (activeByPlayer[playerId] != sessionId) {
            return
        }

        val wait = sessions[sessionId] ?: return

        if (wait.playerId != playerId || wait.done) {
            return
        }

        if (wait.key.equals(key.trim(), ignoreCase = true)) {
            wait.done = true
        }
    }
}
