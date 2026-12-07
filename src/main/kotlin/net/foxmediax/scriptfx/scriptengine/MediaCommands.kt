
package net.foxmediax.scriptfx.scriptengine

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.foxmediax.scriptfx.media.MediaPlaybackKey
import net.foxmediax.scriptfx.media.MediaRegistry
import net.foxmediax.scriptfx.media.Mp4Decoder
import net.foxmediax.scriptfx.media.resolveMediaPlaybackKey
import net.foxmediax.scriptfx.network.MediaPayload
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.GameType
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

object MediaCommands {

    private val savedModes =
        ConcurrentHashMap<UUID, GameType>()

    /**
     * Ожидающие просмотры.
     *
     * Один и тот же videoId в разных проектах хранится отдельно.
     */
    private val pendingVideoEnds =
        ConcurrentHashMap<MediaPlaybackKey, MutableSet<UUID>>()

    fun install(register: (String, CommandHandler) -> Unit) {

        // sound_play <id> [volume] [pitch] [loop|true]
        register("sound_play") { ctx, args ->
            val id = readId(args.getOrNull(0))

            if (id.isEmpty()) {
                ScriptFXLog.warn(
                    "sound_play: нужен id (файл audio/<id>.ogg)"
                )
                return@register CommandResult.Continue
            }

            MediaRegistry.reload()

            val entry = resolveSound(
                ctx = ctx,
                id = id,
                commandName = "sound_play"
            ) ?: return@register CommandResult.Continue

            val volume = args.getOrNull(1)
                ?.toFloatOrNull()
                ?: 1f

            val pitch = args.getOrNull(2)
                ?.toFloatOrNull()
                ?: 1f

            val loopRaw = args.getOrNull(3)?.lowercase()

            val loop = loopRaw == "true" ||
                    loopRaw == "loop" ||
                    loopRaw == "1"

            broadcast(
                ctx,
                MediaPayload.soundPlay(
                    id = entry.id,
                    volume = volume,
                    pitch = pitch,
                    loop = loop,
                    projectName = entry.project
                )
            )

            CommandResult.Continue
        }

        // sound_stop [id|all]
        register("sound_stop") { ctx, args ->
            val id = readId(args.getOrNull(0))
            val project = currentProject(ctx)

            if (
                id.isEmpty() ||
                id.equals("all", ignoreCase = true)
            ) {
                broadcast(
                    ctx,
                    MediaPayload.soundStopAll(
                        projectName = project.orEmpty()
                    )
                )

                return@register CommandResult.Continue
            }

            MediaRegistry.reload()

            val entry = MediaRegistry.soundEntry(project, id)

            if (entry == null && project == null) {
                ScriptFXLog.warn(
                    "sound_stop: '$id' не найден или ID неоднозначен"
                )
                return@register CommandResult.Continue
            }

            broadcast(
                ctx,
                MediaPayload.soundStop(
                    id = entry?.id ?: id,
                    projectName = entry?.project ?: project.orEmpty()
                )
            )

            CommandResult.Continue
        }

        // video_play <id> [x y w h|fullscreen]
        // Скрипт ждёт завершения просмотра всеми целевыми игроками.
        register("video_play") { ctx, args ->
            val id = readId(args.getOrNull(0))

            if (id.isEmpty()) {
                ScriptFXLog.warn(
                    "video_play: нужен id (файл video/<id>.mp4)"
                )
                return@register CommandResult.Continue
            }

            MediaRegistry.reload()

            val meta = resolveVideo(
                ctx = ctx,
                id = id,
                commandName = "video_play"
            ) ?: return@register CommandResult.Continue

            var x = 0f
            var y = 0f
            var w = 0f
            var h = 0f

            val firstArgument = args.getOrNull(1)?.lowercase()

            if (
                firstArgument != null &&
                firstArgument != "fullscreen" &&
                args.size >= 5
            ) {
                x = args[1].toFloatOrNull() ?: 0f
                y = args[2].toFloatOrNull() ?: 0f
                w = args[3].toFloatOrNull() ?: 1f
                h = args[4].toFloatOrNull() ?: 1f
            }

            val playbackKey = MediaPlaybackKey(
                projectName = meta.project,
                mediaId = meta.id
            )

            val future = Mp4Decoder.ensureDecodedAsync(meta)

            if (!future.isDone) {
                ScriptFXLog.info(
                    "video_play '${meta.project}/${meta.id}': " +
                            "декодируется в фоне (ffmpeg)..."
                )
            }

            var sent = false
            var failed = false

            CommandResult.WaitUntil {
                if (!future.isDone) {
                    return@WaitUntil false
                }

                if (!sent) {
                    sent = true

                    val decoded = try {
                        future.get()
                    } catch (error: Throwable) {
                        ScriptFXLog.warn(
                            "video_play '${meta.project}/${meta.id}': " +
                                    "ошибка декодирования: ${error.message}"
                        )
                        null
                    }

                    if (decoded == null) {
                        ScriptFXLog.warn(
                            "video_play '${meta.project}/${meta.id}': " +
                                    "декодирование не удалось"
                        )
                        failed = true
                        return@WaitUntil true
                    }

                    val players = targets(ctx)

                    if (players.isEmpty()) {
                        ScriptFXLog.warn(
                            "video_play '${meta.project}/${meta.id}': " +
                                    "нет целевых игроков"
                        )
                        failed = true
                        return@WaitUntil true
                    }

                    pendingVideoEnds[playbackKey] =
                        players.map { it.uuid }.toMutableSet()

                    broadcast(
                        ctx,
                        MediaPayload.videoPlay(
                            id = meta.id,
                            x = x,
                            y = y,
                            w = w,
                            h = h,
                            preview = false,
                            projectName = meta.project
                        )
                    )

                    players.forEach(::enterSpectator)

                    ScriptFXLog.info(
                        "video_play '${meta.project}/${meta.id}' запущено " +
                                "для ${players.size} игрок(ов)"
                    )
                }

                if (failed) {
                    return@WaitUntil true
                }

                val waiting = pendingVideoEnds[playbackKey]
                val done = waiting == null || waiting.isEmpty()

                if (done) {
                    pendingVideoEnds.remove(playbackKey)

                    ScriptFXLog.info(
                        "video_play '${meta.project}/${meta.id}': " +
                                "просмотр завершён, скрипт продолжает"
                    )
                }

                done
            }
        }

        // video_stop [id|all]
        register("video_stop") { ctx, args ->
            val id = readId(args.getOrNull(0))
            val project = currentProject(ctx)

            if (
                id.isEmpty() ||
                id.equals("all", ignoreCase = true)
            ) {
                broadcast(
                    ctx,
                    MediaPayload.videoStopAll(
                        projectName = project.orEmpty()
                    )
                )

                clearPendingVideoEnds(project)

                targets(ctx).forEach(::leaveSpectator)

                return@register CommandResult.Continue
            }

            MediaRegistry.reload()

            val meta = MediaRegistry.videoMeta(project, id)

            if (meta == null && project == null) {
                ScriptFXLog.warn(
                    "video_stop: '$id' не найден или ID неоднозначен"
                )
                return@register CommandResult.Continue
            }

            val targetProject = meta?.project ?: project.orEmpty()
            val targetId = meta?.id ?: id

            broadcast(
                ctx,
                MediaPayload.videoStop(
                    id = targetId,
                    projectName = targetProject
                )
            )

            if (targetProject.isNotBlank()) {
                pendingVideoEnds.remove(
                    MediaPlaybackKey(targetProject, targetId)
                )
            }

            targets(ctx).forEach(::leaveSpectator)

            CommandResult.Continue
        }
    }

    private fun resolveSound(
        ctx: ScriptContext,
        id: String,
        commandName: String
    ): net.foxmediax.scriptfx.media.SoundEntry? {
        val project = currentProject(ctx)
        val entry = MediaRegistry.soundEntry(project, id)

        if (entry == null) {
            ScriptFXLog.warn(
                "$commandName: звук '$id' не найден " +
                        "или ID неоднозначен (проект: '${project ?: "не указан"}')"
            )
        }

        return entry
    }

    private fun resolveVideo(
        ctx: ScriptContext,
        id: String,
        commandName: String
    ): net.foxmediax.scriptfx.media.VideoMeta? {
        val project = currentProject(ctx)
        val meta = MediaRegistry.videoMeta(project, id)

        if (meta == null) {
            ScriptFXLog.warn(
                "$commandName: видео '$id' не найдено " +
                        "или ID неоднозначен (проект: '${project ?: "не указан"}')"
            )
        }

        return meta
    }

    private fun currentProject(
        ctx: ScriptContext
    ): String? =
        ctx.projectName
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun readId(raw: String?): String =
        raw?.removeSurrounding("\"")?.trim().orEmpty()

    private fun broadcast(
        ctx: ScriptContext,
        payload: MediaPayload
    ) {
        val players: Collection<ServerPlayer> =
            ctx.player?.let { listOf(it) }
                ?: ctx.server.playerList.players

        for (player in players) {
            if (ServerPlayNetworking.canSend(player, MediaPayload.TYPE)) {
                ServerPlayNetworking.send(player, payload)
            }
        }
    }

    /**
     * Обрабатывает завершение видео от одного клиента.
     *
     * Если старый клиент не передал проект, применяется только
     * однозначное разрешение ожидающего просмотра.
     */
    fun onVideoEnded(
        player: ServerPlayer,
        videoId: String,
        projectName: String = ""
    ) {
        val id = readId(videoId)

        val key = resolveMediaPlaybackKey(
            keys = pendingVideoEnds.keys,
            projectName = projectName,
            id = id
        )

        if (key == null) {
            ScriptFXLog.warn(
                "Media: завершение видео '$videoId' проигнорировано: " +
                        "проект не указан или ID неоднозначен"
            )
            return
        }

        val waiting = pendingVideoEnds[key]

        if (waiting != null) {
            if (!waiting.remove(player.uuid)) {
                return
            }

            if (waiting.isNotEmpty()) {
                ScriptFXLog.info(
                    "Media: '${key.projectName}/${key.mediaId}' " +
                            "досмотрел ${player.scoreboardName}, " +
                            "ждём ещё ${waiting.size}"
                )

                leaveSpectator(player)
                return
            }

            pendingVideoEnds.remove(key, waiting)
        }

        if (ServerPlayNetworking.canSend(player, MediaPayload.TYPE)) {
            ServerPlayNetworking.send(
                player,
                MediaPayload.videoStop(
                    id = key.mediaId,
                    projectName = key.projectName
                )
            )
        }

        leaveSpectator(player)

        ScriptFXLog.info(
            "Media: video ended '${key.projectName}/${key.mediaId}' " +
                    "by ${player.scoreboardName}"
        )
    }

    private fun clearPendingVideoEnds(projectName: String?) {
        val project = projectName
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        if (project == null) {
            pendingVideoEnds.clear()
            return
        }

        pendingVideoEnds.keys
            .filter { it.projectName == project }
            .forEach { key ->
                pendingVideoEnds.remove(key)
            }
    }

    fun onServerStopping() {
        pendingVideoEnds.clear()
        savedModes.clear()
    }

    private fun enterSpectator(player: ServerPlayer) {
        if (savedModes.containsKey(player.uuid)) {
            return
        }

        val current = try {
            player.gameMode().let { gameMode ->
                val method = gameMode.javaClass.methods.firstOrNull {
                    it.name == "getGameModeForPlayer" ||
                            it.name == "getGameMode" ||
                            it.name == "gameModeForPlayer"
                }

                when {
                    method != null && method.parameterCount == 0 ->
                        method.invoke(gameMode) as GameType

                    else -> GameType.SURVIVAL
                }
            }
        } catch (_: Throwable) {
            GameType.SURVIVAL
        }

        savedModes[player.uuid] = current
        player.setGameMode(GameType.SPECTATOR)

        ScriptFXLog.info(
            "Media: ${player.scoreboardName} → SPECTATOR (was $current)"
        )
    }

    fun leaveSpectator(player: ServerPlayer) {
        val previous = savedModes.remove(player.uuid) ?: return

        player.setGameMode(previous)

        ScriptFXLog.info(
            "Media: ${player.scoreboardName} → $previous (restore)"
        )
    }

    fun onPlayerLeave(player: ServerPlayer) {
        for ((key, waiting) in pendingVideoEnds.entries) {
            waiting.remove(player.uuid)

            if (waiting.isEmpty()) {
                pendingVideoEnds.remove(key, waiting)

                ScriptFXLog.info(
                    "Media: pending '${key.projectName}/${key.mediaId}' " +
                            "очищен (игрок вышел)"
                )
            }
        }

        leaveSpectator(player)
    }

    private fun targets(ctx: ScriptContext): List<ServerPlayer> {
        val singlePlayer = ctx.player

        return if (singlePlayer != null) {
            listOf(singlePlayer)
        } else {
            ctx.server.playerList.players.toList()
        }
    }
}
