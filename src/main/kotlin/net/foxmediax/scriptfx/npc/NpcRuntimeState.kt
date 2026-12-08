
package net.foxmediax.scriptfx.npc

import java.util.UUID

data class NpcRuntimeState(
    val definitionId: String,
    val entityUuid: UUID,
    var mode: NpcMode,
    var anim: String,
    var invulnerable: Boolean,
    var lookAtPlayer: Boolean,
    var gravity: Boolean,
    var collide: Boolean,
    var nametag: Boolean,
    var silent: Boolean,
    var visible: Boolean = true,
    var displayName: String,
    var maxHealth: Float,
    val variables: MutableMap<String, String> = mutableMapOf(),
    val projectName: String = ""
)

object NpcRuntime {

    private val index =
        NpcRuntimeIndex<NpcRuntimeState>()

    fun get(
        projectName: String,
        id: String
    ): NpcRuntimeState? =
        index.get(projectName, id)

    /**
     * Совместимость со старыми вызовами.
     * При неоднозначном ID возвращает null.
     */
    fun get(id: String): NpcRuntimeState? =
        index.getUnique(id)

    fun isSpawned(
        projectName: String,
        id: String
    ): Boolean =
        index.contains(projectName, id)

    /**
     * Проверяет, существует ли хотя бы один NPC с таким ID.
     */
    fun isSpawned(id: String): Boolean =
        index.containsNpcId(id)

    fun put(
        projectName: String,
        id: String,
        state: NpcRuntimeState
    ) {
        index.put(projectName, id, state)
    }

    /**
     * Восстанавливает runtime-запись без перезаписи уже
     * зарегистрированной сущности с тем же проектом и ID.
     *
     * Возвращает существующее состояние, если оно уже есть.
     */
    fun putIfAbsent(
        projectName: String,
        id: String,
        state: NpcRuntimeState
    ): NpcRuntimeState? =
        index.putIfAbsent(projectName, id, state)

    /**
     * Совместимость со старым API.
     */
    fun put(
        id: String,
        state: NpcRuntimeState
    ) {
        put(state.projectName, id, state)
    }

    fun remove(
        projectName: String,
        id: String
    ): NpcRuntimeState? =
        index.remove(projectName, id)

    /**
     * Удаление по ID разрешено только при однозначном совпадении.
     */
    fun remove(id: String): NpcRuntimeState? =
        index.removeUnique(id)

    fun removeAll(id: String): List<NpcRuntimeState> =
        index.removeAll(id)

    /**
     * Удаляет runtime-запись только при совпадении UUID сущности.
     *
     * Если старый NPC умирает после появления новой сущности
     * с тем же ID, состояние новой сущности сохраняется.
     */
    internal fun removeIfEntityMatches(
        id: String,
        entityUuid: UUID
    ): Boolean =
        index.removeMatching(id) {
            it.entityUuid == entityUuid
        } != null

    internal fun all(): Map<NpcRuntimeKey, NpcRuntimeState> =
        index.snapshot()

    fun clear() {
        index.clear()
    }

    fun setVar(
        projectName: String,
        id: String,
        key: String,
        value: String
    ) {
        get(projectName, id)?.variables?.set(key, value)
    }

    fun getVar(
        projectName: String,
        id: String,
        key: String
    ): String? =
        get(projectName, id)?.variables?.get(key)

    /**
     * Старый API для проектов, где ID однозначен.
     */
    fun setVar(
        id: String,
        key: String,
        value: String
    ) {
        get(id)?.variables?.set(key, value)
    }

    fun getVar(
        id: String,
        key: String
    ): String? =
        get(id)?.variables?.get(key)
}
