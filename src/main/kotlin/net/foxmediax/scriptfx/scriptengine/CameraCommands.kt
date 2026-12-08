
package net.foxmediax.scriptfx.scriptengine

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.foxmediax.scriptfx.network.CameraPayload
import net.minecraft.server.MinecraftServer

/**
 * Команды камеры:
 * cameraINEffect
 * cameraOUTEffect
 * cameraBIGText
 * cameraSMALLText
 */
object CameraCommands {

    private const val DEFAULT_FADE = "1.sec"
    private const val DEFAULT_TEXT = "3.sec"
    private const val SMALL_FLAG = "+smalltext"

    fun install(register: (String, CommandHandler) -> Unit) {

        register("cameraINEffect") { context, args ->
            val ticks = durationTicks(
                args.getOrNull(0) ?: DEFAULT_FADE,
                min = 0
            )

            send(
                context,
                CameraPayload(
                    CameraPayload.FADE_IN,
                    "",
                    ticks,
                    false
                )
            )

            CommandResult.Continue
        }

        register("cameraOUTEffect") { context, _ ->
            send(
                context,
                CameraPayload(
                    CameraPayload.FADE_OUT,
                    "",
                    -1,
                    false
                )
            )

            CommandResult.Continue
        }

        register("cameraBIGText") { context, args ->
            val text = args.getOrNull(0)

            if (text.isNullOrBlank()) {
                ScriptFXLog.warn("cameraBIGText: не указан текст")
                return@register CommandResult.Continue
            }

            val rest = args.drop(1)

            val joinSmall = rest.any {
                it.contains(SMALL_FLAG, ignoreCase = true)
            }

            val timeArg = rest
                .map {
                    it.replace(
                        SMALL_FLAG,
                        "",
                        ignoreCase = true
                    ).trim()
                }
                .firstOrNull { it.isNotEmpty() }
                ?: DEFAULT_TEXT

            send(
                context,
                CameraPayload(
                    CameraPayload.BIG,
                    text,
                    durationTicks(timeArg, min = 1),
                    joinSmall
                )
            )

            CommandResult.Continue
        }

        register("cameraSMALLText") { context, args ->
            val text = args.getOrNull(0)

            if (text.isNullOrBlank()) {
                ScriptFXLog.warn("cameraSMALLText: не указан текст")
                return@register CommandResult.Continue
            }

            val ticks = durationTicks(
                args.getOrNull(1) ?: DEFAULT_TEXT,
                min = 1
            )

            send(
                context,
                CameraPayload(
                    CameraPayload.SMALL,
                    text,
                    ticks,
                    false
                )
            )

            CommandResult.Continue
        }
    }

    /**
     * Сбрасывает экранные эффекты у всех игроков.
     *
     * Пустой projectName в RESET означает очистку всех проектов.
     */
    fun reset(server: MinecraftServer) {
        val payload = CameraPayload(
            action = CameraPayload.RESET,
            text = "",
            ticks = 0,
            flag = false
        )

        for (player in server.playerList.players) {
            if (ServerPlayNetworking.canSend(player, CameraPayload.TYPE)) {
                ServerPlayNetworking.send(player, payload)
            }
        }
    }

    private fun durationTicks(raw: String, min: Int): Int =
        CommandRegistry.parseDurationTicks(raw)
            .toInt()
            .coerceIn(min, 20 * 600)

    /**
     * Проект берётся из контекста выполняющегося скрипта.
     * Все эффекты команды получают одну и ту же проектную область.
     */
    private fun send(
        context: ScriptContext,
        payload: CameraPayload
    ) {
        val scopedPayload = payload.copy(
            projectName = context.projectName?.trim().orEmpty()
        )

        val targets = context.player?.let {
            listOf(it)
        } ?: context.server.playerList.players

        for (player in targets) {
            if (ServerPlayNetworking.canSend(player, CameraPayload.TYPE)) {
                ServerPlayNetworking.send(player, scopedPayload)
            }
        }
    }
}
