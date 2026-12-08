
package net.foxmediax.scriptfx.npc

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.foxmediax.scriptfx.network.NpcDialogCancelPayload
import net.foxmediax.scriptfx.scriptengine.ScriptFXLog
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.EntitySpawnReason
import java.util.UUID

data class NpcDespawnReport(
    val removedEntities: Int,
    val cleanedIndexRecords: Int,
    val unresolvedRecords: Int
) {
    val hasChanges: Boolean
        get() = removedEntities > 0 || cleanedIndexRecords > 0
}

object NpcManager {

    /**
     * Очищает runtime-запись после смерти NPC.
     *
     * Поиск выполняется по UUID, а не только по ID:
     * смерть старой сущности не удалит состояние новой.
     */
    fun onEntityDeath(
        entity: ScriptNpcEntity
    ): Boolean {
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
    fun restoreRuntimeState(
        entity: ScriptNpcEntity
    ): Boolean {
        if (entity.level().isClientSide) {
            return false
        }

        val id = entity.npcId.trim()
        if (id.isEmpty()) {
            return false
        }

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

        // Не создаём NPC, если постоянный индекс недоступен.
        if (!NpcPersistentIndex.isAvailable(level.server)) {
            ScriptFXLog.error(
                "npc_spawn: постоянный индекс NPC недоступен. " +
                        "Создание NPC '$id' заблокировано."
            )
            return false
        }

        // Проверяем NPC в загруженных чанках.
        // Старые NPC без projectName тоже считаются занявшими ID.
        val existingEntity = level.server.allLevels
            .asSequence()
            .flatMap { currentLevel ->
                currentLevel.getAllEntities().asSequence()
            }
            .filterIsInstance<ScriptNpcEntity>()
            .firstOrNull { candidate ->
                candidate.npcId == id &&
                        (
                                candidate.projectName == actualProject ||
                                        candidate.projectName.isBlank()
                                )
            }

        if (existingEntity != null) {
            restoreRuntimeState(existingEntity)

            ScriptFXLog.warn(
                "npc_spawn: NPC '$id' уже существует в загруженном мире " +
                        "project=${existingEntity.projectName.ifBlank { "legacy" }}"
            )
            return false
        }

        // Проверяем сначала проектную запись, затем старую глобальную.
        val persistentRecord = NpcPersistentIndex.find(
            level.server,
            actualProject,
            id
        ) ?: if (actualProject.isNotBlank()) {
            NpcPersistentIndex.find(
                level.server,
                "",
                id
            )
        } else {
            null
        }

        if (persistentRecord != null) {
            ScriptFXLog.warn(
                "npc_spawn: NPC '$id' уже зарегистрирован в сохранении мира " +
                        "project='${persistentRecord.projectName.ifBlank { "legacy" }}', " +
                        "uuid=${persistentRecord.entityUuid}, " +
                        "dimension=${persistentRecord.dimension}, " +
                        "chunk=${persistentRecord.chunkX},${persistentRecord.chunkZ}. " +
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
    fun cancelDialogForEntity(
        entity: ScriptNpcEntity
    ) {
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

        if (!NpcPersistentIndex.isAvailable(level.server)) {
            ScriptFXLog.error(
                "npc_despawn: постоянный индекс NPC недоступен. " +
                        "Удаление '$id' заблокировано."
            )
            return false
        }

        // Для совместимости со старыми NPC проверяем также пустой projectName.
        val state = if (scopedProject != null) {
            NpcRuntime.get(scopedProject, id)
                ?: NpcRuntime.get("", id)
        } else {
            NpcRuntime.get(id)
        }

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
            ?: state?.projectName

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

        val persistentRecord = entity?.let { target ->
            NpcPersistentIndex.findAll(
                level.server,
                id
            ).firstOrNull {
                it.entityUuid == target.uuid.toString()
            }
        }

        val runtimeEntry = entity?.let { target ->
            NpcRuntime.all().entries.firstOrNull {
                it.value.entityUuid == target.uuid
            }
        }

        val actualProject = when {
            entity != null && entity.projectName.isNotBlank() ->
                entity.projectName.trim()

            runtimeEntry != null ->
                runtimeEntry.key.projectName

            persistentRecord != null ->
                persistentRecord.projectName

            state != null ->
                state.projectName

            else ->
                scopedProject.orEmpty()
        }

        val persistentProject = persistentRecord?.projectName
            ?: actualProject

        val persistentUuid = entity?.uuid ?: state?.entityUuid

        entity?.let(::cancelDialogForEntity)
        entity?.discard()

        if (persistentUuid != null) {
            val removed = NpcPersistentIndex.removeIfMatches(
                level.server,
                persistentProject,
                id,
                persistentUuid
            )

            if (!removed && persistentRecord != null) {
                ScriptFXLog.warn(
                    "npc_despawn: не удалось обновить постоянный индекс " +
                            "для NPC '$id' UUID=$persistentUuid"
                )
            }
        }

        NpcRuntime.remove(
            actualProject,
            id
        )

        ScriptFXLog.info(
            "NPC '$id' удалён project=${actualProject.ifBlank { "legacy" }}"
        )

        return true
    }

    /**
     * Удаляет все NPC, включая сущности в выгруженных чанках.
     */
    fun despawnAllDetailed(
        server: MinecraftServer
    ): NpcDespawnReport =
        despawnIndexed(server, null)

    /**
     * Совместимость со старым API.
     */
    fun despawnAll(
        server: MinecraftServer
    ): Int =
        despawnAllDetailed(server).removedEntities

    /**
     * Административное удаление NPC с указанным ID
     * во всех проектах и измерениях.
     */
    fun despawnById(
        server: MinecraftServer,
        npcId: String
    ): NpcDespawnReport =
        despawnIndexed(
            server,
            npcId.trim().takeIf { it.isNotEmpty() }
        )

    /**
     * Удаляет NPC из загруженных сущностей и обрабатывает
     * оставшиеся записи постоянного индекса.
     *
     * Выгруженные чанки загружаются по координатам из индекса.
     */
    private fun despawnIndexed(
        server: MinecraftServer,
        npcId: String?
    ): NpcDespawnReport {
        if (!NpcPersistentIndex.isAvailable(server)) {
            ScriptFXLog.error(
                "Административное удаление NPC отменено: " +
                        "постоянный индекс недоступен."
            )

            return NpcDespawnReport(
                removedEntities = 0,
                cleanedIndexRecords = 0,
                unresolvedRecords = 1
            )
        }

        var removedEntities = 0
        var cleanedIndexRecords = 0
        var unresolvedRecords = 0

        val processedUuids = mutableSetOf<String>()

        // Сначала обрабатываем уже загруженные сущности.
        val loadedEntities = server.allLevels
            .asSequence()
            .flatMap { currentLevel ->
                currentLevel.getAllEntities().asSequence()
            }
            .filterIsInstance<ScriptNpcEntity>()
            .filter { entity ->
                npcId == null || entity.npcId == npcId
            }
            .distinctBy { it.uuid }
            .toList()

        loadedEntities.forEach { entity ->
            val entityUuid = entity.uuid.toString()
            processedUuids += entityUuid

            val matchingRecord = NpcPersistentIndex.findAll(
                server,
                entity.npcId
            ).firstOrNull {
                it.entityUuid == entityUuid
            }

            cancelDialogForEntity(entity)

            entity.discard()

            NpcRuntime.removeIfEntityMatches(
                entity.npcId,
                entity.uuid
            )

            removedEntities++

            if (matchingRecord != null) {
                val persisted = NpcPersistentIndex.removeIfMatches(
                    server,
                    matchingRecord.projectName,
                    matchingRecord.npcId,
                    entity.uuid
                )

                if (!persisted) {
                    unresolvedRecords++
                }
            }
        }

        // Обрабатываем записи, оставшиеся в постоянном индексе.
        val remainingRecords = NpcPersistentIndex.findAll(
            server,
            npcId
        ).filterNot {
            it.entityUuid in processedUuids
        }

        remainingRecords.forEach { record ->
            val uuid = runCatching {
                UUID.fromString(record.entityUuid)
            }.getOrNull()

            if (uuid == null) {
                unresolvedRecords++
                return@forEach
            }

            // Сначала ищем UUID среди уже загруженных сущностей
            // во всех измерениях.
            var entity: ScriptNpcEntity? = server.allLevels
                .asSequence()
                .mapNotNull { currentLevel ->
                    currentLevel.getEntity(uuid) as? ScriptNpcEntity
                }
                .firstOrNull()

            // Если сущность не загружена, пытаемся загрузить
            // последний известный чанк из постоянного индекса.
            if (entity == null) {
                val chunkX = record.chunkX
                val chunkZ = record.chunkZ

                if (chunkX == null || chunkZ == null) {
                    unresolvedRecords++
                    return@forEach
                }

                val targetLevel = server.allLevels.firstOrNull { currentLevel ->
                    currentLevel.dimension().identifier().toString() ==
                            record.dimension
                }

                if (targetLevel == null) {
                    unresolvedRecords++
                    return@forEach
                }

                val chunkLoaded = runCatching {
                    targetLevel.getChunk(chunkX, chunkZ)
                }.isSuccess

                if (!chunkLoaded) {
                    unresolvedRecords++
                    return@forEach
                }

                entity = targetLevel.getEntity(uuid) as? ScriptNpcEntity
            }

            if (entity == null) {
                // Не освобождаем ID, если сущность не удалось
                // однозначно проверить после загрузки чанка.
                unresolvedRecords++
                return@forEach
            }

            if (
                entity.npcId != record.npcId ||
                entity.projectName.trim() != record.projectName
            ) {
                unresolvedRecords++
                return@forEach
            }

            processedUuids += uuid.toString()

            cancelDialogForEntity(entity)
            entity.discard()

            NpcRuntime.removeIfEntityMatches(
                record.npcId,
                uuid
            )

            removedEntities++

            val persisted = NpcPersistentIndex.removeIfMatches(
                server,
                record.projectName,
                record.npcId,
                uuid
            )

            if (!persisted) {
                unresolvedRecords++
            }
        }

        // Административная команда очищает оставшиеся runtime-записи.
        if (npcId == null) {
            NpcRuntime.clear()
        } else {
            NpcRuntime.removeAll(npcId)
        }

        if (unresolvedRecords > 0) {
            ScriptFXLog.warn(
                "Удаление NPC завершено не полностью: " +
                        "удалено сущностей=$removedEntities, " +
                        "очищено устаревших записей=$cleanedIndexRecords, " +
                        "не обработано записей=$unresolvedRecords"
            )
        } else {
            ScriptFXLog.info(
                "Административное удаление NPC завершено: " +
                        "удалено сущностей=$removedEntities, " +
                        "очищено устаревших записей=$cleanedIndexRecords"
            )
        }

        return NpcDespawnReport(
            removedEntities = removedEntities,
            cleanedIndexRecords = cleanedIndexRecords,
            unresolvedRecords = unresolvedRecords
        )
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
                ?: NpcRuntime.get("", id)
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
            ?: state.projectName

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
                                    expectedProject.isEmpty() ||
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
