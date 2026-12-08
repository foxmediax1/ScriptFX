package net.foxmediax.scriptfx.npc

import net.foxmediax.scriptfx.scriptengine.ScriptFXLog
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.EntitySpawnReason
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.foxmediax.scriptfx.network.NpcDialogCancelPayload

object NpcManager {

    /**
     * Очищает runtime-запись после смерти NPC.
     *
     * Поиск выполняется по UUID, а не только по ID:
     * смерть старой сущности не удалит состояние новой.
     */
    fun onEntityDeath(entity: ScriptNpcEntity): Boolean {
        cancelDialogForEntity(entity)

        val id = entity.npcId.trim()

        if (id.isEmpty()) {
            return false
        }

        (entity.level() as? ServerLevel)?.let { serverLevel ->
            NpcPersistentIndex.removeIfMatches(
                serverLevel.server,
                entity.projectName.trim(),
                id,
                entity.uuid
            )
        }

        val removed = NpcRuntime.removeIfEntityMatches(
            id = id,
            entityUuid = entity.uuid
        )

        if (removed) {
            ScriptFXLog.info(
                "NPC '$id' погиб, runtime-состояние удалено " +
                        "project=${entity.projectName.ifBlank { "legacy" }}"
            )
        }

        return removed
    }

    /**
     * Восстанавливает runtime-состояние сохранённого NPC
     * при загрузке его сущности в серверный мир.
     *
     * Повторная загрузка того же NPC безопасна:
     * существующая запись не перезаписывается.
     */
    fun restoreRuntimeState(entity: ScriptNpcEntity): Boolean {
        if (entity.level().isClientSide) {
            return false
        }

        val id = entity.npcId.trim()
        if (id.isEmpty()) {
            return false
        }

        // Сначала проверяем постоянный индекс.
        // Чужой UUID не должен перезаписать уже зарегистрированного NPC.
        if (!NpcPersistentIndex.registerLoadedEntity(entity)) {
            return false
        }

        val projectName = entity.projectName.trim()

        val definition = projectName
            .takeIf { it.isNotEmpty() }
            ?.let { NpcRegistry.get(it, id) }

        val maxHealth = entity.getAttribute(
            net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH
        )?.baseValue
            ?.toFloat()
            ?.takeIf { it.isFinite() && it > 0f }
            ?: definition?.maxHealth
            ?: 20f

        val displayName = entity.customName
            ?.string
            ?.takeIf { it.isNotBlank() }
            ?: definition?.displayName
            ?: id

        val state = NpcRuntimeState(
            definitionId = id,
            entityUuid = entity.uuid,
            mode = entity.currentMode(),
            anim = entity.currentAnim(),
            invulnerable = entity.npcInvulnerabilityEnabled(),
            lookAtPlayer = entity.npcLookAtPlayerEnabled(),
            gravity = !entity.isNoGravity,
            collide = !entity.noPhysics,
            nametag = entity.isCustomNameVisible,
            silent = entity.isSilent,
            visible = !entity.isInvisible,
            displayName = displayName,
            maxHealth = maxHealth,
            projectName = projectName
        )

        val existing = NpcRuntime.putIfAbsent(
            projectName,
            id,
            state
        )

        if (existing == null) {
            ScriptFXLog.info(
                "NPC '$id' восстановлен в runtime " +
                        "project=${projectName.ifBlank { "legacy" }} " +
                        "uuid=${entity.uuid}"
            )
            return true
        }

        if (existing.entityUuid == entity.uuid) {
            return true
        }

        ScriptFXLog.warn(
            "NPC '$id' project=${projectName.ifBlank { "legacy" }}: " +
                    "обнаружена повторная сущность. " +
                    "Текущий runtime UUID=${existing.entityUuid}, " +
                    "загруженный UUID=${entity.uuid}. " +
                    "Существующая запись сохранена."
        )

        return false
    }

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
        val resolvedProject = projectName
            ?.takeIf { it.isNotBlank() }

        val found = if (resolvedProject != null) {
            NpcRegistry.get(resolvedProject, id)?.let {
                resolvedProject to it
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

        // Дополнительная проверка уже загруженных сущностей.
        // Она помогает восстановить runtime, если запись ещё отсутствует.
        val existingEntity = level.server.allLevels
            .asSequence()
            .flatMap { currentLevel ->
                currentLevel.getAllEntities().asSequence()
            }
            .filterIsInstance<ScriptNpcEntity>()
            .firstOrNull { candidate ->
                candidate.npcId == id &&
                        candidate.projectName == actualProject
            }

        if (existingEntity != null) {
            restoreRuntimeState(existingEntity)
        }

        val persistentRecord = NpcPersistentIndex.find(
            level.server,
            actualProject,
            id
        )

        if (persistentRecord != null) {
            ScriptFXLog.warn(
                "npc_spawn: NPC '$id' уже зарегистрирован в сохранении мира " +
                        "project='$actualProject', " +
                        "uuid=${persistentRecord.entityUuid}, " +
                        "dimension=${persistentRecord.dimension}. " +
                        "Возможно, его чанк сейчас выгружен."
            )
            return false
        }

        if (NpcRuntime.isSpawned(actualProject, id)) {
            ScriptFXLog.warn(
                "npc_spawn: NPC '$id' уже запущен в проекте '$actualProject'"
            )
            return false
        }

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

        // Сначала резервируем ID на диске, затем добавляем сущность.
        // Так два сценария не смогут создать один ID в одном проекте.
        if (!NpcPersistentIndex.claim(level.server, entity)) {
            ScriptFXLog.warn(
                "npc_spawn: не удалось зарезервировать ID '$id' " +
                        "в постоянном индексе проекта '$actualProject'"
            )
            return false
        }

        if (!level.addFreshEntity(entity)) {
            NpcPersistentIndex.removeIfMatches(
                level.server,
                actualProject,
                id,
                entity.uuid
            )
            return false
        }

        NpcRuntime.put(
            actualProject,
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
                maxHealth = definition.maxHealth,
                projectName = actualProject
            )
        )

        ScriptFXLog.info(
            "NPC '$id' заспавнен at $x $y $z " +
                    "project=$actualProject mode=${mode.id} " +
                    "model=${definition.model}"
        )

        return true
    }

    /**
     * Завершает активные диалоги, связанные с конкретной сущностью NPC,
     * и отправляет клиентам адресную команду закрытия окна.
     */
    fun cancelDialogForEntity(entity: ScriptNpcEntity) {
        val cancellations = NpcDialogWait.cancelForNpc(entity.uuid)

        if (cancellations.isEmpty()) {
            return
        }

        val serverLevel = entity.level() as? ServerLevel ?: return
        val server = serverLevel.server

        cancellations.forEach { cancellation ->
            val player = server.playerList.getPlayer(
                cancellation.playerId
            ) ?: return@forEach

            if (
                ServerPlayNetworking.canSend(
                    player,
                    NpcDialogCancelPayload.TYPE
                )
            ) {
                ServerPlayNetworking.send(
                    player,
                    NpcDialogCancelPayload(cancellation.sessionId)
                )
            }
        }
    }

    fun despawn(
        level: ServerLevel,
        id: String,
        projectName: String? = null
    ): Boolean {
        val scopedProject = projectName
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        val state = if (scopedProject != null) {
            NpcRuntime.get(scopedProject, id)
        } else {
            NpcRuntime.get(id)
        }

        // NPC может находиться в любом измерении сервера.
        val serverLevels = level.server.allLevels

        val entityFromState = state?.let { runtimeState ->
            serverLevels
                .asSequence()
                .mapNotNull { currentLevel ->
                    currentLevel.getEntity(runtimeState.entityUuid)
                            as? ScriptNpcEntity
                }
                .firstOrNull()
        }

        val expectedProject = scopedProject
            ?: state?.projectName?.takeIf { it.isNotEmpty() }

        val candidates = serverLevels
            .asSequence()
            .flatMap { currentLevel ->
                currentLevel.getAllEntities().asSequence()
            }
            .filterIsInstance<ScriptNpcEntity>()
            .filter { entity ->
                entity.npcId == id &&
                        (
                                expectedProject == null ||
                                        entity.projectName == expectedProject ||
                                        entity.projectName.isBlank()
                                )
            }
            .toList()

        val entity = entityFromState ?: candidates.singleOrNull()

        if (entity == null && state != null) {
            ScriptFXLog.warn(
                "npc_despawn: NPC '$id' зарегистрирован, но его сущность " +
                        "сейчас не загружена. Runtime и постоянная запись сохранены."
            )
            return false
        }

        if (entity == null && state == null) {
            val message = if (scopedProject != null) {
                "npc_despawn: '$id' не найден в проекте '$scopedProject'"
            } else {
                "npc_despawn: '$id' не найден или ID неоднозначен"
            }

            ScriptFXLog.warn(message)
            return false
        }

        val actualProject = entity?.projectName
            ?.takeIf { it.isNotBlank() }
            ?: scopedProject
            ?: state?.projectName?.takeIf { it.isNotBlank() }

        val persistentProject = entity?.projectName
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: scopedProject
            ?: state?.projectName.orEmpty()

        val persistentUuid = entity?.uuid ?: state?.entityUuid

        if (persistentUuid != null) {
            NpcPersistentIndex.removeIfMatches(
                level.server,
                persistentProject,
                id,
                persistentUuid
            )
        }

        if (actualProject != null) {
            NpcRuntime.remove(actualProject, id)
        } else {
            NpcRuntime.remove(id)
        }

        entity?.let(::cancelDialogForEntity)
        entity?.discard()

        ScriptFXLog.info(
            "NPC '$id' удалён project=${actualProject ?: "unknown"}"
        )

        return true
    }

    fun despawnAll(
        server: net.minecraft.server.MinecraftServer
    ): Int {
        val entities = server.allLevels
            .flatMap { level ->
                level.getAllEntities()
                    .filterIsInstance<ScriptNpcEntity>()
            }
            .distinctBy { it.uuid }

        entities.forEach { entity ->
            cancelDialogForEntity(entity)

            NpcPersistentIndex.removeIfMatches(
                server,
                entity.projectName.trim(),
                entity.npcId.trim(),
                entity.uuid
            )

            entity.discard()
        }

        val removedCount = entities.size

        NpcRuntime.clear()

        ScriptFXLog.info(
            "Удалено NPC: $removedCount"
        )

        return removedCount
    }

    fun repack(
        level: ServerLevel,
        id: String,
        args: List<String>,
        projectName: String? = null
    ): Boolean {
        val scopedProject = projectName
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        val state = if (scopedProject != null) {
            NpcRuntime.get(scopedProject, id)
        } else {
            NpcRuntime.get(id)
        } ?: run {
            ScriptFXLog.warn(
                "npc_repack: '$id' не найден или ID неоднозначен"
            )
            return false
        }

        val serverLevels = level.server.allLevels

        // Сначала ищем точную сущность по UUID во всех измерениях.
        val entityFromState = serverLevels
            .asSequence()
            .mapNotNull { currentLevel ->
                currentLevel.getEntity(state.entityUuid)
                        as? ScriptNpcEntity
            }
            .firstOrNull()
            ?.takeIf { entity ->
                entity.npcId == id &&
                        (
                                scopedProject == null ||
                                        entity.projectName == scopedProject ||
                                        entity.projectName.isBlank()
                                )
            }

        val expectedProject = scopedProject
            ?: state.projectName.takeIf { it.isNotEmpty() }

        // Запасной поиск по ID и проекту также охватывает все измерения.
        val entity = entityFromState
            ?: serverLevels
                .asSequence()
                .flatMap { currentLevel ->
                    currentLevel.getAllEntities().asSequence()
                }
                .filterIsInstance<ScriptNpcEntity>()
                .filter { candidate ->
                    candidate.npcId == id &&
                            (
                                    expectedProject == null ||
                                            candidate.projectName == expectedProject ||
                                            candidate.projectName.isBlank()
                                    )
                }
                .singleOrNull()
            ?: run {
                ScriptFXLog.warn(
                    "npc_repack: сущность '$id' не найдена ни в одном измерении"
                )
                return false
            }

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