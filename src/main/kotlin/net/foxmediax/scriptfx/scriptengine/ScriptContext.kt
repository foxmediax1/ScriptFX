
package net.foxmediax.scriptfx.scriptengine

import net.foxmediax.scriptfx.core.states.StatesManager
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import java.util.UUID

/**
 * Контекст выполнения скрипта.
 *
 * Содержит информацию о сервере, игроке и исходной сущности.
 * Предоставляет доступ к глобальным состояниям, состояниям игроков
 * и локальным переменным скрипта.
 */
class ScriptContext(
    val server: MinecraftServer,
    val player: ServerPlayer? = null,
    var projectName: String? = null,
    val vars: MutableMap<String, String> = mutableMapOf(),
    val entity: Entity? = player
) {

    val sourceEntity: Entity?
        get() = entity

    // ==================== ГЛОБАЛЬНЫЕ СОСТОЯНИЯ ====================

    fun setState(key: String, value: Any) {
        StatesManager.global().set(key, value)
    }

    fun getState(key: String): Any? =
        StatesManager.global().get(key)

    fun getStateNumber(
        key: String,
        default: Double = 0.0
    ): Double =
        StatesManager.global().getNumber(key, default)

    fun getStateBoolean(
        key: String,
        default: Boolean = false
    ): Boolean =
        StatesManager.global().getBoolean(key, default)

    fun getStateString(
        key: String,
        default: String = ""
    ): String =
        StatesManager.global().getString(key, default)

    fun addState(key: String, amount: Double) {
        StatesManager.global().add(key, amount)
    }

    fun hasState(key: String): Boolean =
        StatesManager.global().has(key)

    fun removeState(key: String) {
        StatesManager.global().remove(key)
    }

    // ==================== СОСТОЯНИЯ ИГРОКА ====================

    fun setPlayerState(key: String, value: Any) {
        val currentPlayer = player ?: return
        StatesManager.player(currentPlayer).set(key, value)
    }

    fun setPlayerState(
        uuid: UUID,
        key: String,
        value: Any
    ) {
        StatesManager.player(uuid).set(key, value)
    }

    fun getPlayerState(key: String): Any? {
        val currentPlayer = player ?: return null
        return StatesManager.player(currentPlayer).get(key)
    }

    fun getPlayerState(
        uuid: UUID,
        key: String
    ): Any? =
        StatesManager.player(uuid).get(key)

    fun getPlayerStateNumber(
        key: String,
        default: Double = 0.0
    ): Double {
        val currentPlayer = player ?: return default
        return StatesManager.player(currentPlayer).getNumber(key, default)
    }

    fun getPlayerStateBoolean(
        key: String,
        default: Boolean = false
    ): Boolean {
        val currentPlayer = player ?: return default
        return StatesManager.player(currentPlayer).getBoolean(key, default)
    }

    fun getPlayerStateString(
        key: String,
        default: String = ""
    ): String {
        val currentPlayer = player ?: return default
        return StatesManager.player(currentPlayer).getString(key, default)
    }

    fun addPlayerState(key: String, amount: Double) {
        val currentPlayer = player ?: return
        StatesManager.player(currentPlayer).add(key, amount)
    }

    fun hasPlayerState(key: String): Boolean {
        val currentPlayer = player ?: return false
        return StatesManager.player(currentPlayer).has(key)
    }

    fun removePlayerState(key: String) {
        val currentPlayer = player ?: return
        StatesManager.player(currentPlayer).remove(key)
    }

    fun hasPlayer(): Boolean =
        player != null

    // ==================== ЛОКАЛЬНЫЕ ПЕРЕМЕННЫЕ ====================

    fun setVar(key: String, value: Any) {
        vars[key] = value.toString()
    }

    fun getVar(key: String): Any? =
        vars[key]

    fun getVarNumber(
        key: String,
        default: Double = 0.0
    ): Double =
        vars[key]?.toDoubleOrNull() ?: default

    fun getVarString(
        key: String,
        default: String = ""
    ): String =
        vars[key] ?: default

    fun hasVar(key: String): Boolean =
        vars.containsKey(key)

    fun removeVar(key: String) {
        vars.remove(key)
    }

    // ==================== СООБЩЕНИЯ ====================

    fun send(message: String) {
        player?.sendSystemMessage(Component.literal(message))
    }

    fun sendAll(message: String) {
        server.playerList.broadcastSystemMessage(
            Component.literal(message),
            false
        )
    }

    // ==================== КОНТЕКСТ ПРОЕКТА ====================

    /**
     * Создаёт отдельный контекст для другого скрипта.
     *
     * projectName изолируется, чтобы параллельные скрипты
     * не перезаписывали проект друг друга.
     *
     * vars остаётся общей картой переменных связанных скриптов.
     */
    fun forkForProject(targetProject: String?): ScriptContext {
        return ScriptContext(
            server = server,
            player = player,
            projectName = targetProject,
            vars = vars,
            entity = entity
        )
    }
}
