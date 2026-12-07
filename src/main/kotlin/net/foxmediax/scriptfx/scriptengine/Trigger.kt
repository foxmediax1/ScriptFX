
package net.foxmediax.scriptfx.scriptengine

enum class GlobalPlayEvent {
    ENDER_DRAGON_FIGHT,
    WITHER_BOSS_FIGHT,
    PLAYER_DEATH,
    PLAYER_RESPAWN,
    PLAYER_TP,
    PLAYER_EAT,
    PLAYER_CLICK
}

sealed class Trigger {

    abstract val scriptName: String

    abstract val body: List<ScriptCommand>

    abstract val projectName: String?

    abstract val once: Boolean

    class Checkpoint(
        val x: Double,
        val y: Double,
        val z: Double,
        val dimension: String,
        val radius: Double,
        override val scriptName: String,
        override val body: List<ScriptCommand>,
        override val projectName: String? = null,
        val onExit: Boolean = false,
        override val once: Boolean = false
    ) : Trigger()

    data class WorldStart(
        override val scriptName: String,
        override val body: List<ScriptCommand>,
        override val projectName: String? = null,
        override val once: Boolean = false
    ) : Trigger()

    data class GlobalPlay(
        val event: GlobalPlayEvent,
        val itemId: String?,
        override val scriptName: String,
        override val body: List<ScriptCommand>,
        override val projectName: String? = null,
        override val once: Boolean = false
    ) : Trigger()
}
