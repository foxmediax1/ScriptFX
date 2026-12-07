
package net.foxmediax.scriptfx.scriptengine

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.foxmediax.scriptfx.hud.HudDefinition
import net.foxmediax.scriptfx.hud.HudRegistry
import net.foxmediax.scriptfx.network.HudPayload
import net.minecraft.server.level.ServerPlayer

object HudCommands {

    fun install(register: (String, CommandHandler) -> Unit) {

        register("hud_on") { ctx, args ->
            val id = args.getOrNull(0)
                ?.removeSurrounding("\"")
                ?.trim()
                .orEmpty()

            if (id.isEmpty()) {
                ScriptFXLog.warn("hud_on: нужен ID_HUD")
                return@register CommandResult.Continue
            }

            HudRegistry.reload()

            val definition = resolveDefinition(ctx, id)

            if (definition == null) {
                ScriptFXLog.warn(
                    "hud_on: HUD '$id' не найден в проекте " +
                            "'${ctx.projectName ?: "не указан"}' " +
                            "или ID неоднозначен"
                )

                return@register CommandResult.Continue
            }

            broadcast(
                ctx,
                HudPayload(
                    action = HudPayload.ON,
                    hudId = id,
                    projectName = definition.project
                )
            )

            CommandResult.Continue
        }

        register("hud_off") { ctx, args ->
            val id = args.getOrNull(0)
                ?.removeSurrounding("\"")
                ?.trim()
                .orEmpty()

            if (id.isEmpty()) {
                ScriptFXLog.warn("hud_off: нужен ID_HUD")
                return@register CommandResult.Continue
            }

            val project = ctx.projectName
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

            val resolvedProject = if (project != null) {
                project
            } else {
                HudRegistry.reload()
                HudRegistry.get(id)?.project.orEmpty()
            }

            broadcast(
                ctx,
                HudPayload(
                    action = HudPayload.OFF,
                    hudId = id,
                    projectName = resolvedProject
                )
            )

            CommandResult.Continue
        }

        register("hud_off_all") { ctx, _ ->
            broadcast(
                ctx,
                HudPayload(
                    action = HudPayload.OFF_ALL,
                    hudId = ""
                )
            )

            CommandResult.Continue
        }

        register("hud_set") { ctx, args ->
            val hudId = args.getOrNull(0)
                ?.removeSurrounding("\"")
                ?.trim()
                .orEmpty()

            val elementId = args.getOrNull(1)
                ?.removeSurrounding("\"")
                ?.trim()
                .orEmpty()

            val text = args.drop(2)
                .joinToString(" ")
                .removeSurrounding("\"")
                .trim()

            if (hudId.isEmpty() || elementId.isEmpty()) {
                ScriptFXLog.warn(
                    "hud_set: нужно hud_set \"hudId\" " +
                            "\"elementId\" \"текст\""
                )

                return@register CommandResult.Continue
            }

            HudRegistry.reload()

            val definition = resolveDefinition(ctx, hudId)

            if (definition == null) {
                ScriptFXLog.warn(
                    "hud_set: HUD '$hudId' не найден " +
                            "или его ID неоднозначен"
                )

                return@register CommandResult.Continue
            }

            broadcast(
                ctx,
                HudPayload(
                    action = HudPayload.SET,
                    hudId = hudId,
                    elementId = elementId,
                    text = text,
                    projectName = definition.project
                )
            )

            CommandResult.Continue
        }
    }

    private fun resolveDefinition(
        ctx: ScriptContext,
        id: String
    ): HudDefinition? {
        val project = ctx.projectName
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        return if (project != null) {
            HudRegistry.get(project, id)
        } else {
            HudRegistry.get(id)
        }
    }

    private fun broadcast(
        ctx: ScriptContext,
        payload: HudPayload
    ) {
        val players: Collection<ServerPlayer> =
            ctx.player?.let { listOf(it) }
                ?: ctx.server.playerList.players

        for (player in players) {
            if (ServerPlayNetworking.canSend(player, HudPayload.TYPE)) {
                ServerPlayNetworking.send(player, payload)
            }
        }
    }
}
