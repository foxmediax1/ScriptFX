
package net.foxmediax.scriptfx.npc

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Результат открытия новой сессии диалога.
 *
 * replacedNpcUuid — NPC из предыдущей сессии этого игрока,
 * если предыдущий диалог был заменён новым.
 */
data class NpcDialogSession(
    val id: Long,
    val replacedNpcUuid: UUID?
)

/**
 * Информация о диалоге, отменённом из-за удаления NPC.
 */
data class NpcDialogCancellation(
    val playerId: UUID,
    val sessionId: Long
)

/**
 * Ожидания ответов NPC-диалогов.
 *
 * Каждый диалог получает уникальный sessionId.
 * Ответ клиента принимается только для актуальной сессии
 * конкретного игрока.
 */
object NpcDialogWait {

    private data class Wait(
        val playerId: UUID,
        val projectName: String,
        val npcUuid: UUID?,
        @Volatile var button: Int = 0,
        @Volatile var resolved: Boolean = false
    )

    private val sequence = AtomicLong()

    private val sessions = ConcurrentHashMap<Long, Wait>()
    private val activeByPlayer = ConcurrentHashMap<UUID, Long>()

    /**
     * Создаёт новую сессию.
     *
     * Незавершённая предыдущая сессия того же игрока
     * отменяется. Уже полученный ответ сохраняется,
     * чтобы старый ScriptRunner успел его обработать.
     */
    @Synchronized
    fun begin(
        playerId: UUID,
        projectName: String? = null,
        npcUuid: UUID? = null
    ): NpcDialogSession {
        val sessionId = sequence.incrementAndGet().coerceAtLeast(1L)

        val previousId = activeByPlayer[playerId]
        val previousWait = previousId?.let {
            sessions[it]
        }

        if (previousWait != null && !previousWait.resolved) {
            sessions.remove(previousId)
        }

        val normalizedProject = projectName
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            .orEmpty()

        sessions[sessionId] = Wait(
            playerId = playerId,
            projectName = normalizedProject,
            npcUuid = npcUuid
        )

        activeByPlayer[playerId] = sessionId

        return NpcDialogSession(
            id = sessionId,
            replacedNpcUuid = previousWait?.npcUuid
        )
    }

    /**
     * Проверяет завершение конкретной сессии.
     *
     * Отсутствующая сессия считается отменённой:
     * это позволяет старому ScriptRunner продолжить работу.
     */
    fun isDone(sessionId: Long): Boolean =
        sessions[sessionId]?.resolved ?: true

    /**
     * Возвращает выбранную кнопку.
     *
     * 0 означает отменённый диалог или отсутствие ответа.
     */
    fun chosen(sessionId: Long): Int =
        sessions[sessionId]
            ?.takeIf { it.resolved }
            ?.button
            ?: 0

    /**
     * Проверяет, что сессия всё ещё является активной
     * сессией диалога этого игрока.
     */
    fun isCurrent(
        playerId: UUID,
        sessionId: Long
    ): Boolean =
        activeByPlayer[playerId] == sessionId &&
                sessions[sessionId]?.playerId == playerId

    /**
     * Отменяет незавершённые диалоги указанного NPC.
     *
     * Сессии не удаляются сразу: ScriptRunner должен получить
     * результат 0 и самостоятельно выполнить finish().
     *
     * Уже завершённые диалоги не изменяются, чтобы не
     * перезаписать ответ, который игрок успел отправить.
     */
    @Synchronized
    fun cancelForNpc(npcUuid: UUID): List<NpcDialogCancellation> {
        val cancellations = mutableListOf<NpcDialogCancellation>()

        sessions.forEach { (sessionId, wait) ->
            if (wait.npcUuid == npcUuid && !wait.resolved) {
                wait.button = 0
                wait.resolved = true

                cancellations += NpcDialogCancellation(
                    playerId = wait.playerId,
                    sessionId = sessionId
                )
            }
        }

        return cancellations
    }

    /**
     * Удаляет сессию.
     *
     * Не сбрасывает более новую сессию того же игрока.
     *
     * Возвращает true, если удалённая сессия была активной.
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
     * Удаляет все сессии игрока.
     * Вызывается при отключении игрока.
     */
    @Synchronized
    fun clearPlayer(playerId: UUID) {
        activeByPlayer.remove(playerId)

        sessions.entries.removeIf {
            it.value.playerId == playerId
        }
    }

    /**
     * Принимает ответ только от игрока и сессии,
     * которые сейчас активны.
     *
     * button = 0 означает отмену диалога.
     */
    @Synchronized
    fun notifyChoice(
        playerId: UUID,
        sessionId: Long,
        button: Int
    ) {
        if (button !in 0..5) {
            return
        }

        if (activeByPlayer[playerId] != sessionId) {
            return
        }

        val wait = sessions[sessionId] ?: return

        if (wait.playerId != playerId || wait.resolved) {
            return
        }

        wait.button = button
        wait.resolved = true
    }
}
