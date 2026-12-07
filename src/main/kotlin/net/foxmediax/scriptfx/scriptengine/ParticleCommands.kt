
package net.foxmediax.scriptfx.scriptengine

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.foxmediax.scriptfx.network.ParticlePayload
import net.foxmediax.scriptfx.npc.NpcRuntime
import net.foxmediax.scriptfx.particles.ParticleRegistry
import net.minecraft.server.level.ServerPlayer

object ParticleCommands {

    fun install(register: (String, CommandHandler) -> Unit) {

        register("particle_play") { ctx, args ->
            val id = readId(args.getOrNull(0))

            if (id.isEmpty()) {
                ScriptFXLog.warn(
                    "particle_play: нужен id эффекта"
                )
                return@register CommandResult.Continue
            }

            val entry = resolveEffect(ctx, id, "particle_play")
                ?: return@register CommandResult.Continue

            val player = ctx.player

            val x = args.getOrNull(1)
                ?.let { parseCoord(it, player?.x) }
                ?: (player?.x ?: 0.0)

            val y = args.getOrNull(2)
                ?.let { parseCoord(it, player?.y) }
                ?: ((player?.y ?: 0.0) + 1.0)

            val z = args.getOrNull(3)
                ?.let { parseCoord(it, player?.z) }
                ?: (player?.z ?: 0.0)

            broadcast(
                ctx,
                ParticlePayload(
                    action = ParticlePayload.PLAY,
                    effectId = entry.effect.identifier,
                    targetNpcId = "",
                    x = x,
                    y = y,
                    z = z,
                    projectName = entry.project
                )
            )

            CommandResult.Continue
        }

        register("particle_stop") { ctx, args ->
            val id = readId(args.getOrNull(0))

            if (id.isEmpty()) {
                ScriptFXLog.warn(
                    "particle_stop: нужен id эффекта"
                )
                return@register CommandResult.Continue
            }

            ParticleRegistry.reload()

            val contextProject = currentProject(ctx)

            val entry = if (contextProject != null) {
                ParticleRegistry.getEntry(contextProject, id)
            } else {
                ParticleRegistry.getEntry(id)
            }

            if (contextProject == null && entry == null) {
                ScriptFXLog.warn(
                    "particle_stop: '$id' не найден " +
                            "или ID неоднозначен между проектами"
                )
                return@register CommandResult.Continue
            }

            val project = contextProject ?: entry?.project.orEmpty()
            val resolvedId = entry?.effect?.identifier ?: id

            broadcast(
                ctx,
                ParticlePayload(
                    action = ParticlePayload.STOP,
                    effectId = resolvedId,
                    targetNpcId = "",
                    x = 0.0,
                    y = 0.0,
                    z = 0.0,
                    projectName = project
                )
            )

            CommandResult.Continue
        }

        register("particle_stop_all") { ctx, _ ->
            broadcast(
                ctx,
                ParticlePayload(
                    action = ParticlePayload.STOP_ALL,
                    effectId = "",
                    targetNpcId = "",
                    x = 0.0,
                    y = 0.0,
                    z = 0.0,
                    projectName = currentProject(ctx).orEmpty()
                )
            )

            CommandResult.Continue
        }

        register("particle_attach") { ctx, args ->
            val effectId = readId(args.getOrNull(0))
            val npcId = readId(args.getOrNull(1))

            if (effectId.isEmpty() || npcId.isEmpty()) {
                ScriptFXLog.warn(
                    "particle_attach: нужны effectId npcId [ox oy oz]"
                )
                return@register CommandResult.Continue
            }

            val entry = resolveEffect(
                ctx,
                effectId,
                "particle_attach"
            ) ?: return@register CommandResult.Continue

            val offsetX = args.getOrNull(2)?.toDoubleOrNull() ?: 0.0
            val offsetY = args.getOrNull(3)?.toDoubleOrNull() ?: 1.0
            val offsetZ = args.getOrNull(4)?.toDoubleOrNull() ?: 0.0

            broadcast(
                ctx,
                ParticlePayload(
                    action = ParticlePayload.ATTACH,
                    effectId = entry.effect.identifier,
                    targetNpcId = npcId,
                    x = offsetX,
                    y = offsetY,
                    z = offsetZ,
                    projectName = entry.project
                )
            )

            CommandResult.Continue
        }

        register("particle_detach") { ctx, args ->
            val npcId = readId(args.getOrNull(0))

            if (npcId.isEmpty()) {
                ScriptFXLog.warn(
                    "particle_detach: нужен npcId [effectId]"
                )
                return@register CommandResult.Continue
            }

            val requestedEffectId = readId(args.getOrNull(1))
            val contextProject = currentProject(ctx)

            val entry = if (requestedEffectId.isNotEmpty()) {
                ParticleRegistry.reload()

                if (contextProject != null) {
                    ParticleRegistry.getEntry(
                        contextProject,
                        requestedEffectId
                    )
                } else {
                    ParticleRegistry.getEntry(requestedEffectId)
                }
            } else {
                null
            }

            if (
                requestedEffectId.isNotEmpty() &&
                entry == null
            ) {
                ScriptFXLog.warn(
                    "particle_detach: эффект '$requestedEffectId' " +
                            "не найден или его ID неоднозначен"
                )
                return@register CommandResult.Continue
            }

            val runtimeNpc = NpcRuntime.get(npcId)

            if (
                contextProject == null &&
                requestedEffectId.isEmpty() &&
                runtimeNpc == null &&
                NpcRuntime.isSpawned(npcId)
            ) {
                ScriptFXLog.warn(
                    "particle_detach: NPC '$npcId' существует " +
                            "в нескольких проектах; укажи проектный контекст"
                )
                return@register CommandResult.Continue
            }

            val project = contextProject
                ?: entry?.project
                ?: runtimeNpc?.projectName
                ?: ""

            broadcast(
                ctx,
                ParticlePayload(
                    action = ParticlePayload.DETACH,
                    effectId = entry?.effect?.identifier
                        ?: requestedEffectId,
                    targetNpcId = npcId,
                    x = 0.0,
                    y = 0.0,
                    z = 0.0,
                    projectName = project
                )
            )

            CommandResult.Continue
        }

        register("aaa_particle") { ctx, args ->
            val id = readId(args.getOrNull(0))

            if (id.isEmpty()) {
                ScriptFXLog.warn(
                    "aaa_particle: нужен id, например " +
                            "aaa_particles:lightning или scriptfx:boom"
                )
                return@register CommandResult.Continue
            }

            val player = ctx.player

            val x = args.getOrNull(1)
                ?.let { parseCoord(it, player?.x) }
                ?: (player?.x ?: 0.0)

            val y = args.getOrNull(2)
                ?.let { parseCoord(it, player?.y) }
                ?: ((player?.y ?: 0.0) + 1.0)

            val z = args.getOrNull(3)
                ?.let { parseCoord(it, player?.z) }
                ?: (player?.z ?: 0.0)

            val scale = args.getOrNull(4)?.toFloatOrNull() ?: 1f

            broadcast(
                ctx,
                ParticlePayload(
                    action = ParticlePayload.AAA,
                    effectId = id,
                    targetNpcId = scale.toString(),
                    x = x,
                    y = y,
                    z = z
                )
            )

            CommandResult.Continue
        }
    }

    private fun resolveEffect(
        ctx: ScriptContext,
        id: String,
        commandName: String
    ): ParticleRegistry.Entry? {
        ParticleRegistry.reload()

        val project = currentProject(ctx)

        val entry = if (project != null) {
            ParticleRegistry.getEntry(project, id)
        } else {
            ParticleRegistry.getEntry(id)
        }

        if (entry == null) {
            val scope = project
                ?: "в любом проекте с уникальным ID"

            ScriptFXLog.warn(
                "$commandName: эффект '$id' не найден " +
                        "или ID неоднозначен (контекст: '$scope')"
            )
        }

        return entry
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
        payload: ParticlePayload
    ) {
        val players: Collection<ServerPlayer> =
            ctx.player?.let { listOf(it) }
                ?: ctx.server.playerList.players

        for (player in players) {
            if (ServerPlayNetworking.canSend(player, ParticlePayload.TYPE)) {
                ServerPlayNetworking.send(player, payload)
            }
        }
    }

    private fun parseCoord(
        raw: String?,
        base: Double?
    ): Double? {
        if (raw == null) return null

        val value = raw.trim()

        if (value == "~") return base

        if (value.startsWith("~") && base != null) {
            val offset = value.substring(1).toDoubleOrNull() ?: 0.0
            return base + offset
        }

        return value.toDoubleOrNull()
    }
}
