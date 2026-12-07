package net.foxmediax.scriptfx.scriptengine

object CutsceneCommands {

    fun install(register: (String, CommandHandler) -> Unit) {

        // cutscene_start [player|all]
        register("cutscene_start") { context, args ->
            val mode = args.getOrNull(0)?.lowercase() ?: "player"

            if (mode != "player" && mode != "all") {
                ScriptFXLog.warn(
                    "cutscene_start: ожидалось player или all, получено '$mode'"
                )
                return@register CommandResult.Continue
            }

            val targets = CutsceneManager.resolveTargets(context, mode)

            CutsceneManager.start(
                server = context.server,
                mode = mode,
                targets = targets,
                projectName = context.projectName
            )

            ScriptFXLog.info(
                "Катсцена запущена (проект=${context.projectName}, режим=$mode, игроков=${targets.size})"
            )

            CommandResult.Continue
        }

        register("cutscene_end") { context, _ ->
            val targets = context.player?.let {
                listOf(it)
            } ?: context.server.playerList.players

            val ended = CutsceneManager.endOwned(
                players = targets,
                projectName = context.projectName
            )

            ScriptFXLog.info(
                "cutscene_end: проект=${context.projectName}, завершено=$ended"
            )

            CommandResult.Continue
        }

        // camera_set x y z yaw pitch [world]
        register("camera_set") { context, args ->
            val x = args.getOrNull(0)?.toDoubleOrNull()
            val y = args.getOrNull(1)?.toDoubleOrNull()
            val z = args.getOrNull(2)?.toDoubleOrNull()
            val yaw = args.getOrNull(3)?.toFloatOrNull()
            val pitch = args.getOrNull(4)?.toFloatOrNull()

            if (
                x == null ||
                y == null ||
                z == null ||
                yaw == null ||
                pitch == null
            ) {
                ScriptFXLog.warn(
                    "camera_set: нужны x y z yaw pitch"
                )
                return@register CommandResult.Continue
            }

            val world = args.getOrNull(5) ?: ""

            for (player in resolveActive(context)) {
                CutsceneManager.setCamera(
                    player = player,
                    x = x,
                    y = y,
                    z = z,
                    yaw = yaw,
                    pitch = pitch,
                    worldKey = world,
                    projectName = context.projectName
                )
            }

            CommandResult.Continue
        }

        // camera_move x y z yaw pitch duration
        register("camera_move") { context, args ->
            val player = resolveActive(context).firstOrNull()
                ?: return@register CommandResult.Continue

            val x = parseCoord(args.getOrNull(0), player.x)
            val y = parseCoord(args.getOrNull(1), player.y)
            val z = parseCoord(args.getOrNull(2), player.z)
            val yaw = parseCoord(
                args.getOrNull(3),
                player.yRot.toDouble()
            )?.toFloat()
            val pitch = parseCoord(
                args.getOrNull(4),
                player.xRot.toDouble()
            )?.toFloat()

            val durationRaw = args.getOrNull(5) ?: "1.sec"

            if (
                x == null ||
                y == null ||
                z == null ||
                yaw == null ||
                pitch == null
            ) {
                ScriptFXLog.warn(
                    "camera_move: нужны x y z yaw pitch duration (можно ~)"
                )
                return@register CommandResult.Continue
            }

            val ticks = CommandRegistry
                .parseDurationTicks(durationRaw)
                .toInt()
                .coerceAtLeast(1)

            for (target in resolveActive(context)) {
                CutsceneManager.moveCamera(
                    player = target,
                    x = x,
                    y = y,
                    z = z,
                    yaw = yaw,
                    pitch = pitch,
                    durationTicks = ticks,
                    projectName = context.projectName
                )
            }

            CommandResult.Wait(ticks.toLong())
        }

        // player_lock true|false
        register("player_lock") { context, args ->
            val value = args
                .getOrNull(0)
                ?.equals("true", ignoreCase = true) == true

            resolveActive(context).forEach { player ->
                CutsceneManager.setLock(
                    player = player,
                    locked = value,
                    projectName = context.projectName
                )
            }

            CommandResult.Continue
        }

        // hud_hide true|false
        register("hud_hide") { context, args ->
            val value = args
                .getOrNull(0)
                ?.equals("true", ignoreCase = true) == true

            resolveActive(context).forEach { player ->
                CutsceneManager.setHud(
                    player = player,
                    hide = value,
                    projectName = context.projectName
                )
            }

            CommandResult.Continue
        }

        // letterbox true|false [height]
        register("letterbox") { context, args ->
            val enabled = args
                .getOrNull(0)
                ?.equals("true", ignoreCase = true) == true

            val height = args
                .getOrNull(1)
                ?.toFloatOrNull()
                ?: 0.15f

            resolveActive(context).forEach { player ->
                CutsceneManager.setLetterbox(
                    player = player,
                    enabled = enabled,
                    height = height,
                    projectName = context.projectName
                )
            }

            CommandResult.Continue
        }

        register("camera_path_start") { context, _ ->
            resolveActive(context).forEach { player ->
                CutsceneManager.pathStart(
                    player = player,
                    projectName = context.projectName
                )
            }

            CommandResult.Continue
        }

        register("camera_path_point") { context, args ->
            val x = args.getOrNull(0)?.toDoubleOrNull()
            val y = args.getOrNull(1)?.toDoubleOrNull()
            val z = args.getOrNull(2)?.toDoubleOrNull()
            val yaw = args.getOrNull(3)?.toFloatOrNull()
            val pitch = args.getOrNull(4)?.toFloatOrNull()

            val duration = CommandRegistry
                .parseDurationTicks(args.getOrNull(5) ?: "1.sec")
                .toInt()

            if (
                x == null ||
                y == null ||
                z == null ||
                yaw == null ||
                pitch == null
            ) {
                ScriptFXLog.warn(
                    "camera_path_point: нужны x y z yaw pitch duration"
                )
                return@register CommandResult.Continue
            }

            resolveActive(context).forEach { player ->
                CutsceneManager.pathPoint(
                    player = player,
                    x = x,
                    y = y,
                    z = z,
                    yaw = yaw,
                    pitch = pitch,
                    durationTicks = duration,
                    projectName = context.projectName
                )
            }

            CommandResult.Continue
        }

        // camera_path_end [wait]
        register("camera_path_end") { context, args ->
            val total = resolveActive(context)
                .maxOfOrNull { player ->
                    CutsceneManager.pathEnd(
                        player = player,
                        projectName = context.projectName
                    )
                } ?: 0

            if (
                args.getOrNull(0).equals("wait", ignoreCase = true) &&
                total > 0
            ) {
                CommandResult.Wait(total.toLong())
            } else {
                CommandResult.Continue
            }
        }

        register("camera_fov") { context, args ->
            val fov = args.getOrNull(0)?.toFloatOrNull()

            if (fov == null) {
                ScriptFXLog.warn(
                    "camera_fov: нужно число (например 40)"
                )
                return@register CommandResult.Continue
            }

            val duration = if (args.size > 1) {
                CommandRegistry.parseDurationTicks(args[1]).toInt()
            } else {
                0
            }

            resolveActive(context).forEach { player ->
                CutsceneManager.setFov(
                    player = player,
                    fov = fov,
                    durationTicks = duration,
                    projectName = context.projectName
                )
            }

            if (duration > 0) {
                CommandResult.Wait(duration.toLong())
            } else {
                CommandResult.Continue
            }
        }

        register("camera_lookat") { context, args ->
            val x = args.getOrNull(0)?.toDoubleOrNull()
            val y = args.getOrNull(1)?.toDoubleOrNull()
            val z = args.getOrNull(2)?.toDoubleOrNull()

            if (x == null || y == null || z == null) {
                ScriptFXLog.warn(
                    "camera_lookat: нужны x y z [duration]"
                )
                return@register CommandResult.Continue
            }

            val duration = if (args.size > 3) {
                CommandRegistry.parseDurationTicks(args[3]).toInt()
            } else {
                0
            }

            resolveActive(context).forEach { player ->
                CutsceneManager.lookAt(
                    player = player,
                    tx = x,
                    ty = y,
                    tz = z,
                    durationTicks = duration,
                    projectName = context.projectName
                )
            }

            if (duration > 0) {
                CommandResult.Wait(duration.toLong())
            } else {
                CommandResult.Continue
            }
        }

        register("camera_lookat_entity") { context, args ->
            val name = args.getOrNull(0)
                ?: return@register CommandResult.Continue

            val duration = if (args.size > 1) {
                CommandRegistry.parseDurationTicks(args[1]).toInt()
            } else {
                0
            }

            val target = if (name == "@s") {
                context.player
            } else {
                context.server.playerList.getPlayerByName(name)
            }

            if (target == null) {
                ScriptFXLog.warn(
                    "camera_lookat_entity: игрок '$name' не найден"
                )
                return@register CommandResult.Continue
            }

            resolveActive(context).forEach { player ->
                CutsceneManager.lookAt(
                    player = player,
                    tx = target.x,
                    ty = target.eyeY,
                    tz = target.z,
                    durationTicks = duration,
                    projectName = context.projectName
                )
            }

            if (duration > 0) {
                CommandResult.Wait(duration.toLong())
            } else {
                CommandResult.Continue
            }
        }

        // cutscene_play <name>
        // Запускает scripts/cutscenes/<name>.sfxs или cutscene_<name>.sfxs.
        register("cutscene_play") { context, args ->
            val name = args.getOrNull(0)
                ?.removeSurrounding("\"")
                ?.removeSuffix(".sfxs")
                ?.removeSuffix(".cutsfx")
                ?.trim()
                .orEmpty()

            if (name.isEmpty()) {
                ScriptFXLog.warn(
                    "cutscene_play: нужно имя файла"
                )
                return@register CommandResult.Continue
            }

            val candidates = listOf(
                name,
                "cutscene_$name",
                "cutscenes/$name",
                "cutscenes/cutscene_$name"
            )

            var started = false

            for (id in candidates) {
                if (ScriptManager.startScript(id, context)) {
                    started = true

                    ScriptFXLog.info(
                        "cutscene_play: $id"
                    )

                    break
                }
            }

            if (!started) {
                ScriptFXLog.warn(
                    "cutscene_play: скрипт '$name' не найден"
                )
            }

            CommandResult.Continue
        }
    }

    /**
     * Команды камеры видят только катсцены своего проекта.
     */
    private fun resolveActive(
        context: ScriptContext
    ): List<net.minecraft.server.level.ServerPlayer> {
        val inCutscene = context.server.playerList.players
            .filter { player ->
                CutsceneManager.isInCutscene(
                    player = player,
                    projectName = context.projectName
                )
            }

        val bound = context.player

        return if (bound != null) {
            inCutscene.filter { it == bound }
        } else {
            inCutscene
        }
    }

    private fun parseCoord(
        raw: String?,
        base: Double
    ): Double? {
        if (raw == null) return null

        val value = raw.trim().removeSurrounding("\"")

        if (value == "~") {
            return base
        }

        if (value.startsWith("~")) {
            val offset = value.substring(1).toDoubleOrNull()
                ?: return null

            return base + offset
        }

        return value.toDoubleOrNull()
    }
}