
package net.foxmediax.scriptfx.npc

import java.util.concurrent.ConcurrentHashMap

/**
 * Уникальный адрес экземпляра NPC в runtime.
 *
 * Один и тот же npcId разрешён в разных проектах.
 */
internal data class NpcRuntimeKey(
    val projectName: String,
    val npcId: String
)

/**
 * Потокобезопасный индекс экземпляров NPC.
 *
 * Не зависит от Minecraft, поэтому его можно тестировать отдельно.
 */
internal class NpcRuntimeIndex<T : Any> {

    private val values =
        ConcurrentHashMap<NpcRuntimeKey, T>()

    fun get(
        projectName: String,
        npcId: String
    ): T? =
        values[NpcRuntimeKey(projectName, npcId)]

    /**
     * Возвращает значение только при однозначном ID.
     * При наличии NPC с таким ID в нескольких проектах возвращает null.
     */
    fun getUnique(npcId: String): T? {
        val matches = values.entries.filter {
            it.key.npcId == npcId
        }

        return matches.singleOrNull()?.value
    }

    fun contains(
        projectName: String,
        npcId: String
    ): Boolean =
        values.containsKey(
            NpcRuntimeKey(projectName, npcId)
        )

    fun containsNpcId(npcId: String): Boolean =
        values.keys.any { it.npcId == npcId }

    fun put(
        projectName: String,
        npcId: String,
        value: T
    ) {
        values[NpcRuntimeKey(projectName, npcId)] = value
    }

    /**
     * Добавляет запись, только если ключ ещё не занят.
     *
     * Возвращает существующее значение, если запись уже была.
     */
    fun putIfAbsent(
        projectName: String,
        npcId: String,
        value: T
    ): T? = values.putIfAbsent(
        NpcRuntimeKey(projectName, npcId),
        value
    )

    fun remove(
        projectName: String,
        npcId: String
    ): T? =
        values.remove(
            NpcRuntimeKey(projectName, npcId)
        )

    /**
     * Удаляет запись по ID только тогда, когда она единственная.
     */
    fun removeUnique(npcId: String): T? {
        val matches = values.entries.filter {
            it.key.npcId == npcId
        }

        val entry = matches.singleOrNull() ?: return null

        return if (values.remove(entry.key, entry.value)) {
            entry.value
        } else {
            null
        }
    }

    /**
     * Удаляет все экземпляры с указанным ID из разных проектов.
     */
    fun removeAll(npcId: String): List<T> {
        val removed = mutableListOf<T>()

        values.entries
            .filter { it.key.npcId == npcId }
            .forEach { entry ->
                if (values.remove(entry.key, entry.value)) {
                    removed += entry.value
                }
            }

        return removed
    }

    /**
     * Удаляет запись с указанным NPC ID только при совпадении
     * дополнительного условия.
     *
     * Удаление выполняется через remove(key, value):
     * если параллельно запись была заменена новым значением,
     * новая запись останется нетронутой.
     *
     * При нескольких совпадениях ничего не удаляется.
     */
    fun removeMatching(
        npcId: String,
        predicate: (T) -> Boolean
    ): T? {
        val matches = values.entries.filter {
            it.key.npcId == npcId &&
                    predicate(it.value)
        }

        val entry = matches.singleOrNull() ?: return null

        return if (values.remove(entry.key, entry.value)) {
            entry.value
        } else {
            null
        }
    }

    fun snapshot(): Map<NpcRuntimeKey, T> =
        values.toMap()

    fun clear() {
        values.clear()
    }

    val size: Int
        get() = values.size
}
