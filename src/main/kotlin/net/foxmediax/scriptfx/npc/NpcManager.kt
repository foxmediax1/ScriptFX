package net.foxmediax.scriptfx.npc

import net.foxmediax.scriptfx.scriptengine.ScriptFXLog
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.EntitySpawnReason

object NpcManager {

    fun spawn(
        level: ServerLevel,
        id: String,
        x: Double,
        y: Double,
        z: Double,
        anim: String,
        modeRaw: String,
        yaw: Float = 0f,
        pitch: Float = 0f,
        projectName: String? = null
    ): Boolean {
        if (NpcRuntime.isSpawned(id)) {
            ScriptFXLog.warn(
                "npc_spawn: NPC '$id' уже в мире"
            )
            return false
        }

        val resolvedProject = projectName
            ?.takeIf { it.isNotBlank() }

        val found = if (resolvedProject != null) {
            NpcRegistry.get(
                resolvedProject,
                id
            )?.let { definition ->
                resolvedProject to definition
            }
        } else {
            NpcRegistry.findById(id)
        }

        if (found == null) {
            val message = if (resolvedProject != null) {
                "npc_spawn: определение '$id' не найдено " +
                        "в проекте '$resolvedProject'"
            } else {
                "npc_spawn: определение '$id' не найдено (.fxnpc)"
            }

            ScriptFXLog.warn(message)
            return false
        }

        val (actualProject, definition) = found
        val mode = NpcMode.from(
            modeRaw.ifBlank { definition.defaultMode }
        )

        val entity = NpcEntities.SCRIPT_NPC.create(
            level,
            EntitySpawnReason.COMMAND
        ) ?: return false

        entity.setMode(mode)
        entity.setPos(x, y, z)

        entity.yRot = yaw
        entity.xRot = pitch
        entity.yHeadRot = yaw
        entity.yBodyRot = yaw

        // Передаём проект и ресурсы через SynchedEntityData.
        entity.applyNpcId(id)
        entity.applyProjectName(actualProject)
        entity.applyModelPath(definition.model)
        entity.applyTexturePath(definition.texture)
        entity.applyAnimationPath(definition.animation)

        entity.setAnim(
            anim.ifBlank { definition.defaultAnim }
        )

        entity.setInvulnerableFlag(definition.invulnerable)
        entity.setLookAtPlayer(definition.lookAtPlayer)
        entity.setNoGravity(!definition.gravity)
        entity.isNoAi = true

        if (definition.nametag) {
            entity.customName =
                net.minecraft.network.chat.Component.literal(
                    definition.displayName
                )

            entity.isCustomNameVisible = true
        }

        entity.getAttribute(
            net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH
        )?.baseValue = definition.maxHealth.toDouble()

        entity.health = definition.maxHealth

        if (!level.addFreshEntity(entity)) {
            return false
        }

        NpcRuntime.put(
            id,
            NpcRuntimeState(
                definitionId = id,
                entityUuid = entity.uuid,
                mode = mode,
                anim = entity.currentAnim(),
                invulnerable = definition.invulnerable,
                lookAtPlayer = definition.lookAtPlayer,
                gravity = definition.gravity,
                collide = definition.collide,
                nametag = definition.nametag,
                silent = definition.silent,
                displayName = definition.displayName,
                maxHealth = definition.maxHealth
            )
        )

        ScriptFXLog.info(
            "NPC '$id' заспавнен at $x $y $z " +
                    "project=$actualProject mode=${mode.id} " +
                    "model=${definition.model}"
        )

        return true
    }

    fun despawn(
        level: ServerLevel,
        id: String
    ): Boolean {
        val state = NpcRuntime.remove(id) ?: run {
            ScriptFXLog.warn(
                "npc_despawn: '$id' не найден в мире"
            )
            return false
        }

        val entity = level.getEntity(state.entityUuid)
        entity?.discard()

        level.getAllEntities()
            .filterIsInstance<ScriptNpcEntity>()
            .filter { it.npcId == id }
            .forEach {
                it.discard()
            }

        ScriptFXLog.info(
            "NPC '$id' удалён"
        )

        return true
    }

    fun despawnAll(
        server: net.minecraft.server.MinecraftServer
    ): Int {
        val ids = NpcRuntime.all().keys.toList()
        var removed = 0

        for (id in ids) {
            for (level in server.allLevels) {
                if (level is ServerLevel && despawn(level, id)) {
                    removed++
                    break
                }
            }

            if (NpcRuntime.isSpawned(id)) {
                NpcRuntime.remove(id)
            }
        }

        for (level in server.allLevels) {
            if (level !is ServerLevel) {
                continue
            }

            level.getAllEntities()
                .filterIsInstance<ScriptNpcEntity>()
                .forEach {
                    it.discard()
                    removed++
                }
        }

        return removed
    }

    fun repack(
        level: ServerLevel,
        id: String,
        args: List<String>
    ): Boolean {
        val state = NpcRuntime.get(id) ?: run {
            ScriptFXLog.warn(
                "npc_repack: '$id' не в мире"
            )
            return false
        }

        val entity = level.getEntity(state.entityUuid)
                as? ScriptNpcEntity
            ?: level.getAllEntities()
                .filterIsInstance<ScriptNpcEntity>()
                .find { it.npcId == id }
            ?: return false

        var i = 0

        while (i < args.size) {
            val argument = args[i]

            when {
                argument.equals("Y_damage", true) -> {
                    state.invulnerable = false
                    entity.setInvulnerableFlag(false)
                }

                argument.equals("N_damage", true) -> {
                    state.invulnerable = true
                    entity.setInvulnerableFlag(true)
                }

                argument.equals("Y_look", true) -> {
                    state.lookAtPlayer = true
                    entity.setLookAtPlayer(true)
                }

                argument.equals("N_look", true) -> {
                    state.lookAtPlayer = false
                    entity.setLookAtPlayer(false)
                }

                argument.equals("Y_gravity", true) -> {
                    state.gravity = true
                    entity.setNoGravity(false)
                }

                argument.equals("N_gravity", true) -> {
                    state.gravity = false
                    entity.setNoGravity(true)
                }

                argument.equals("Y_nametag", true) -> {
                    state.nametag = true
                    entity.isCustomNameVisible = true
                }

                argument.equals("N_nametag", true) -> {
                    state.nametag = false
                    entity.isCustomNameVisible = false
                }

                argument.equals("Y_visible", true) -> {
                    state.visible = true
                    entity.isInvisible = false
                }

                argument.equals("N_visible", true) -> {
                    state.visible = false
                    entity.isInvisible = true
                }

                argument.equals("Y_silent", true) -> {
                    state.silent = true
                }

                argument.equals("N_silent", true) -> {
                    state.silent = false
                }

                argument.equals("Y_collide", true) -> {
                    state.collide = true
                    entity.noPhysics = false
                }

                argument.equals("N_collide", true) -> {
                    state.collide = false
                    entity.noPhysics = true
                }

                argument.startsWith("mode", true) -> {
                    val value = if (argument.contains(":")) {
                        argument.substringAfter(":").trim()
                    } else {
                        args.getOrNull(++i) ?: ""
                    }

                    val mode = NpcMode.from(value)

                    state.mode = mode
                    entity.setMode(mode)
                }

                argument.startsWith("anim", true) -> {
                    val value = if (
                        argument.contains("=") ||
                        argument.contains(":")
                    ) {
                        argument.substringAfter("=")
                            .substringAfter(":")
                            .trim()
                            .removeSurrounding("\"")
                    } else {
                        args.getOrNull(++i)
                            ?.removeSurrounding("\"")
                            ?: "idle"
                    }

                    state.anim = value
                    entity.setAnim(value)
                }

                argument.startsWith("hp", true) -> {
                    val value = if (argument.contains(" ")) {
                        argument.substringAfter(" ").toFloatOrNull()
                    } else {
                        args.getOrNull(++i)?.toFloatOrNull()
                    }

                    if (value != null) {
                        state.maxHealth = value

                        entity.getAttribute(
                            net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH
                        )?.baseValue = value.toDouble()

                        entity.health = value
                    }
                }

                argument.startsWith("name", true) -> {
                    val value = if (
                        argument.contains("=") ||
                        argument.contains(":")
                    ) {
                        argument.substringAfter("=")
                            .substringAfter(":")
                            .trim()
                            .removeSurrounding("\"")
                    } else {
                        args.getOrNull(++i)
                            ?.removeSurrounding("\"")
                            ?: state.displayName
                    }

                    state.displayName = value

                    entity.customName =
                        net.minecraft.network.chat.Component.literal(value)
                }

                argument.startsWith("speed", true) -> {
                    val value = args
                        .getOrNull(++i)
                        ?.toDoubleOrNull()

                    if (value != null) {
                        entity.getAttribute(
                            net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED
                        )?.baseValue = value
                    }
                }

                else -> {
                    ScriptFXLog.warn(
                        "npc_repack: неизвестный аргумент '$argument'"
                    )
                }
            }

            i++
        }

        return true
    }
}