package net.foxmediax.scriptfx.scriptengine

object TriggerParser {

    val TRIGGER_NAMES = setOf(
        "checkpoint",
        "worldstartscript",
        "trigger_globalplay"
    )

    fun parseAll(
        scriptName: String,
        commands: List<ScriptCommand>,
        projectName: String? = null
    ): List<Trigger> {
        val result = mutableListOf<Trigger>()

        commands.forEachIndexed { index, head ->
            if (head.name !in TRIGGER_NAMES) {
                return@forEachIndexed
            }

            val body = commands
                .drop(index + 1)
                .takeWhile { it.name !in TRIGGER_NAMES }

            val trigger = when (head.name) {
                "checkpoint" ->
                    parseCheckpoint(
                        head,
                        body,
                        scriptName,
                        projectName
                    )

                "worldstartscript" ->
                    Trigger.WorldStart(
                        scriptName = scriptName,
                        body = body,
                        projectName = projectName
                    )

                "trigger_globalplay" ->
                    parseGlobalPlay(
                        head,
                        body,
                        scriptName,
                        projectName
                    )

                else -> null
            }

            if (trigger != null) {
                result.add(trigger)
            }
        }

        return result
    }

    fun registerAll(
        scriptName: String,
        commands: List<ScriptCommand>,
        projectName: String? = null
    ): Int {
        val triggers = parseAll(
            scriptName = scriptName,
            commands = commands,
            projectName = projectName
        )

        triggers.forEach {
            TriggerManager.register(it)
        }

        return triggers.size
    }

    private fun parseCheckpoint(
        head: ScriptCommand,
        body: List<ScriptCommand>,
        name: String,
        projectName: String?
    ): Trigger.Checkpoint? {
        val x = head.args.getOrNull(0)?.toDoubleOrNull()
        val y = head.args.getOrNull(1)?.toDoubleOrNull()
        val z = head.args.getOrNull(2)?.toDoubleOrNull()
        val dimension = head.args.getOrNull(3) ?: "overworld"
        val radius = head.args.getOrNull(4)?.toDoubleOrNull()

        if (
            x == null ||
            y == null ||
            z == null ||
            radius == null
        ) {
            ScriptFXLog.warn(
                "checkpoint: некорректные аргументы в скрипте '$name' " +
                        "(строка ${head.lineNumber})"
            )
            return null
        }

        return Trigger.Checkpoint(
            x = x,
            y = y,
            z = z,
            dimension = dimension,
            radius = radius,
            scriptName = name,
            body = body,
            projectName = projectName
        )
    }

    private fun parseGlobalPlay(
        head: ScriptCommand,
        body: List<ScriptCommand>,
        name: String,
        projectName: String?
    ): Trigger.GlobalPlay? {
        val kind = head.args
            .getOrNull(0)
            ?.lowercase()

        val event = when (kind) {
            "player_death" -> GlobalPlayEvent.PLAYER_DEATH
            "player_respawn" -> GlobalPlayEvent.PLAYER_RESPAWN
            "player_tp" -> GlobalPlayEvent.PLAYER_TP
            "player_eat" -> GlobalPlayEvent.PLAYER_EAT
            "player_click" -> GlobalPlayEvent.PLAYER_CLICK
            "ender_dragon_fight" -> GlobalPlayEvent.ENDER_DRAGON_FIGHT
            "wither_boss_fight" -> GlobalPlayEvent.WITHER_BOSS_FIGHT

            else -> {
                ScriptFXLog.warn(
                    "trigger_globalplay: неизвестный тип '$kind' " +
                            "в скрипте '$name' (строка ${head.lineNumber})"
                )
                return null
            }
        }

        val itemId = head.args.getOrNull(1)

        if (
            event == GlobalPlayEvent.PLAYER_CLICK &&
            itemId == null
        ) {
            ScriptFXLog.warn(
                "trigger_globalplay player_click: не указан id предмета " +
                        "в скрипте '$name' (строка ${head.lineNumber})"
            )
            return null
        }

        return Trigger.GlobalPlay(
            event = event,
            itemId = itemId,
            scriptName = name,
            body = body,
            projectName = projectName
        )
    }
}