
package net.foxmediax.scriptfx.npc

import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.foxmediax.scriptfx.scriptengine.ScriptFXLog
import java.util.UUID

/**
 * Восстановление незавершённых операций NPC.
 *
 * SPAWN_PENDING:
 * - сущность найдена в сохранении — создание подтверждается
 *   после полной записи чанков;
 * - сущность отсутствует — резервирование отменяется.
 *
 * REMOVE_PENDING:
 * - сущность найдена — удаляется повторно;
 * - сущность отсутствует — удаление подтверждается.
 */
internal object NpcOperationRecovery {

    /**
     * Сущности, которые были обнаружены в старом сохранении
     * при обработке REMOVE_PENDING и удалены во время загрузки.
     *
     * Эти записи нельзя завершать до следующего полного сохранения.
     */
    private val removalDiscardedDuringLoad =
        mutableSetOf<String>()

    private data class EntityLookup(
        val level: ServerLevel?,
        val entity: ScriptNpcEntity?,
        val chunkAvailable: Boolean
    )

    private fun storesAvailable(
        server: MinecraftServer
    ): Boolean =
        NpcPersistentIndex.isAvailable(server) &&
                NpcOperationJournal.isAvailable(server)

    /**
     * Проверяет UUID и ID.
     *
     * Пустой projectName у старой сущности допускается:
     * в таком случае источником проектной привязки является
     * запись операции.
     */
    private fun matches(
        entity: ScriptNpcEntity,
        record: NpcOperationRecord
    ): Boolean =
        entity.uuid.toString() == record.entityUuid &&
                entity.npcId.trim() == record.npcId &&
                (
                        entity.projectName.isBlank() ||
                                entity.projectName.trim() == record.projectName
                        )

    private fun findLoadedEntity(
        server: MinecraftServer,
        uuid: UUID
    ): ScriptNpcEntity? =
        server.allLevels
            .asSequence()
            .mapNotNull { level ->
                level.getEntity(uuid) as? ScriptNpcEntity
            }
            .firstOrNull()

    /**
     * Ищет сущность сначала среди загруженных измерений,
     * затем загружает последний известный чанк из журнала.
     */
    private fun locateEntity(
        server: MinecraftServer,
        record: NpcOperationRecord,
        uuid: UUID
    ): EntityLookup {
        val loaded = findLoadedEntity(server, uuid)

        if (loaded != null) {
            return EntityLookup(
                level = loaded.level() as? ServerLevel,
                entity = loaded,
                chunkAvailable = true
            )
        }

        val targetLevel = server.allLevels.firstOrNull {
            it.dimension().identifier().toString() ==
                    record.dimension
        } ?: return EntityLookup(
            level = null,
            entity = null,
            chunkAvailable = false
        )

        val chunkAvailable = runCatching {
            targetLevel.getChunk(
                record.chunkX,
                record.chunkZ
            )
        }.isSuccess

        if (!chunkAvailable) {
            return EntityLookup(
                level = targetLevel,
                entity = null,
                chunkAvailable = false
            )
        }

        return EntityLookup(
            level = targetLevel,
            entity = targetLevel.getEntity(uuid)
                    as? ScriptNpcEntity,
            chunkAvailable = true
        )
    }

    /**
     * Обрабатывает появление ScriptNpcEntity в ServerLevel.
     *
     * Для REMOVE_PENDING не восстанавливает runtime:
     * удаляемая сущность не должна снова стать управляемым NPC.
     */
    fun onEntityLoad(
        entity: ScriptNpcEntity
    ) {
        val level = entity.level() as? ServerLevel
            ?: return

        val server = level.server

        // Fail closed: без журнала нельзя определить,
        // не ожидает ли эта сущность удаления.
        if (!NpcOperationJournal.isAvailable(server)) {
            ScriptFXLog.error(
                "NPC recovery: журнал операций недоступен. " +
                        "Runtime-восстановление NPC ${entity.uuid} пропущено."
            )
            return
        }

        val operation = NpcOperationJournal.findByUuid(
            server,
            entity.uuid
        )

        if (operation == null) {
            NpcManager.restoreRuntimeState(entity)
            return
        }

        if (!matches(entity, operation)) {
            ScriptFXLog.warn(
                "NPC recovery: UUID=${entity.uuid} не совпадает " +
                        "с записью операции '${operation.npcId}'. " +
                        "Сущность не изменена."
            )
            return
        }

        when (operation.operation) {
            NpcOperationType.SPAWN_PENDING -> {
                if (NpcManager.restoreRuntimeState(entity)) {
                    NpcOperationJournal.updateLocation(
                        server,
                        entity
                    )
                } else {
                    ScriptFXLog.warn(
                        "Не удалось восстановить NPC '${entity.npcId}' " +
                                "из незавершённой операции создания."
                    )
                }
            }

            NpcOperationType.REMOVE_PENDING -> {
                discardPendingRemoval(
                    entity,
                    operation
                )
            }
        }
    }

    /**
     * Обрабатывает выгрузку NPC из ServerLevel.
     *
     * Незавершённое удаление не должно менять координаты
     * и повторно регистрировать удаляемую сущность.
     */
    fun onEntityUnload(
        entity: ScriptNpcEntity
    ) {
        if (!entity.isAlive || entity.isRemoved) {
            return
        }

        val level = entity.level() as? ServerLevel
            ?: return

        val server = level.server

        if (NpcOperationJournal.isAvailable(server)) {
            val operation = NpcOperationJournal.findByUuid(
                server,
                entity.uuid
            )

            if (
                operation?.operation ==
                NpcOperationType.REMOVE_PENDING
            ) {
                return
            }

            if (
                operation?.operation ==
                NpcOperationType.SPAWN_PENDING
            ) {
                NpcOperationJournal.updateLocation(
                    server,
                    entity
                )
            }
        }

        if (NpcPersistentIndex.isAvailable(server)) {
            NpcPersistentIndex.registerLoadedEntity(entity)
        }
    }

    /**
     * Каждый серверный тик обновляет координаты только тех NPC,
     * создание которых ещё не подтверждено.
     *
     * Запись на диск выполняется только при смене измерения
     * или чанка, а не каждый тик.
     */
    fun tick(
        server: MinecraftServer
    ) {
        if (!storesAvailable(server)) {
            return
        }

        val operations = NpcOperationJournal.findAll(
            server,
            NpcOperationType.SPAWN_PENDING
        )

        operations.forEach { operation ->
            val uuid = runCatching {
                UUID.fromString(operation.entityUuid)
            }.getOrNull() ?: return@forEach

            val entity = findLoadedEntity(server, uuid)
                ?: return@forEach

            if (!matches(entity, operation)) {
                return@forEach
            }

            val level = entity.level() as? ServerLevel
                ?: return@forEach

            val position = entity.blockPosition()

            val dimension =
                level.dimension().identifier().toString()

            val chunkX = position.x shr 4
            val chunkZ = position.z shr 4

            if (
                dimension != operation.dimension ||
                chunkX != operation.chunkX ||
                chunkZ != operation.chunkZ
            ) {
                NpcOperationJournal.updateLocation(
                    server,
                    entity
                )

                NpcPersistentIndex.registerLoadedEntity(entity)
            }
        }
    }

    /**
     * Удаляет сущность, для которой в журнале уже есть
     * подтверждённое намерение REMOVE_PENDING.
     */
    private fun discardPendingRemoval(
        entity: ScriptNpcEntity,
        operation: NpcOperationRecord
    ) {
        if (!matches(entity, operation)) {
            return
        }

        removalDiscardedDuringLoad += operation.entityUuid

        NpcManager.cancelDialogForEntity(entity)

        NpcRuntime.removeIfEntityMatches(
            operation.npcId,
            entity.uuid
        )

        entity.discard()
    }

    /**
     * Освобождает индексную запись только в том случае,
     * если она принадлежит UUID текущей операции.
     *
     * Отсутствующая запись и запись другого UUID не удаляются:
     * другая сущность может уже владеть этим ID.
     */
    private fun releaseIndexRecord(
        server: MinecraftServer,
        operation: NpcOperationRecord
    ): Boolean {
        if (!NpcPersistentIndex.isAvailable(server)) {
            return false
        }

        val current = NpcPersistentIndex.find(
            server,
            operation.projectName,
            operation.npcId
        ) ?: return true

        if (current.entityUuid != operation.entityUuid) {
            return true
        }

        val uuid = runCatching {
            UUID.fromString(operation.entityUuid)
        }.getOrNull() ?: return false

        return NpcPersistentIndex.removeIfMatches(
            server,
            operation.projectName,
            operation.npcId,
            uuid
        )
    }

    /**
     * Завершает операцию только после освобождения
     * принадлежащей ей записи постоянного индекса.
     */
    private fun finishOperation(
        server: MinecraftServer,
        operation: NpcOperationRecord
    ): Boolean {
        if (!releaseIndexRecord(server, operation)) {
            ScriptFXLog.warn(
                "NPC recovery: не удалось освободить индекс " +
                        "для '${operation.npcId}', UUID=${operation.entityUuid}"
            )
            return false
        }

        val uuid = runCatching {
            UUID.fromString(operation.entityUuid)
        }.getOrNull() ?: return false

        return NpcOperationJournal.complete(
            server,
            uuid,
            operation.operation
        )
    }

    /**
     * Восстанавливает все незавершённые операции после загрузки мира.
     *
     * Не завершает операции, для которых сущность была удалена
     * во время текущего восстановления: сначала требуется
     * полное сохранение чанков.
     */
    fun recoverPendingOperations(
        server: MinecraftServer
    ) {
        if (!storesAvailable(server)) {
            ScriptFXLog.error(
                "NPC recovery заблокирован: индекс или журнал недоступен."
            )
            return
        }

        val operations = NpcOperationJournal.findAll(server)

        if (operations.isEmpty()) {
            ScriptFXLog.info(
                "NPC recovery: незавершённых операций нет."
            )
            return
        }

        var recovered = 0
        var unresolved = 0

        operations.forEach { operation ->
            val uuid = runCatching {
                UUID.fromString(operation.entityUuid)
            }.getOrNull()

            if (uuid == null) {
                unresolved++
                return@forEach
            }

            val lookup = locateEntity(
                server,
                operation,
                uuid
            )

            if (!lookup.chunkAvailable) {
                unresolved++
                return@forEach
            }

            val entity = lookup.entity

            when (operation.operation) {
                NpcOperationType.SPAWN_PENDING -> {
                    if (entity == null) {
                        if (finishOperation(server, operation)) {
                            recovered++
                            ScriptFXLog.info(
                                "NPC recovery: отменено незавершённое " +
                                        "создание '${operation.npcId}'."
                            )
                        } else {
                            unresolved++
                        }

                        return@forEach
                    }

                    if (!matches(entity, operation)) {
                        unresolved++
                        return@forEach
                    }

                    if (!NpcManager.restoreRuntimeState(entity)) {
                        unresolved++
                        return@forEach
                    }

                    NpcOperationJournal.updateLocation(
                        server,
                        entity
                    )

                    recovered++
                }

                NpcOperationType.REMOVE_PENDING -> {
                    if (entity != null) {
                        if (!matches(entity, operation)) {
                            unresolved++
                            return@forEach
                        }

                        discardPendingRemoval(
                            entity,
                            operation
                        )

                        recovered++
                        return@forEach
                    }

                    // Если ENTITY_LOAD уже удалил старую сущность,
                    // она ещё не прошла через полное сохранение.
                    if (
                        operation.entityUuid in
                        removalDiscardedDuringLoad
                    ) {
                        recovered++
                        return@forEach
                    }

                    // В сохранении сущности уже нет:
                    // операция удаления фактически завершилась.
                    if (finishOperation(server, operation)) {
                        recovered++
                    } else {
                        unresolved++
                    }
                }
            }
        }

        ScriptFXLog.info(
            "NPC recovery завершён: " +
                    "обработано=$recovered, " +
                    "не разрешено=$unresolved"
        )
    }

    /**
     * Вызывается после сохранения сервера.
     *
     * Для flush=true Minecraft записывает все чанки.
     * Только после такого прохода разрешаем завершение
     * операций, меняющих состав сущностей.
     */
    fun onAfterSave(
        server: MinecraftServer,
        flush: Boolean
    ) {
        if (!flush) {
            return
        }

        if (!storesAvailable(server)) {
            ScriptFXLog.error(
                "NPC recovery после сохранения пропущен: " +
                        "индекс или журнал недоступен."
            )
            return
        }

        val operations = NpcOperationJournal.findAll(server)

        operations.forEach { operation ->
            val uuid = runCatching {
                UUID.fromString(operation.entityUuid)
            }.getOrNull() ?: return@forEach

            when (operation.operation) {
                NpcOperationType.SPAWN_PENDING -> {
                    finalizeSpawnAfterSave(
                        server,
                        operation,
                        uuid
                    )
                }

                NpcOperationType.REMOVE_PENDING -> {
                    finalizeRemovalAfterSave(
                        server,
                        operation,
                        uuid
                    )
                }
            }
        }
    }

    private fun finalizeSpawnAfterSave(
        server: MinecraftServer,
        operation: NpcOperationRecord,
        uuid: UUID
    ) {
        val lookup = locateEntity(
            server,
            operation,
            uuid
        )

        if (!lookup.chunkAvailable) {
            return
        }

        val entity = lookup.entity

        if (entity == null) {
            // Создание не попало в сохранение.
            if (finishOperation(server, operation)) {
                ScriptFXLog.warn(
                    "NPC recovery: незавершённое создание " +
                            "'${operation.npcId}' отменено после сохранения."
                )
            }

            return
        }

        if (!matches(entity, operation)) {
            ScriptFXLog.warn(
                "NPC recovery: найден UUID операции создания, " +
                        "но данные сущности не совпадают. " +
                        "Операция оставлена."
            )
            return
        }

        if (!NpcPersistentIndex.registerLoadedEntity(entity)) {
            return
        }

        NpcOperationJournal.complete(
            server,
            uuid,
            NpcOperationType.SPAWN_PENDING
        )
    }

    private fun finalizeRemovalAfterSave(
        server: MinecraftServer,
        operation: NpcOperationRecord,
        uuid: UUID
    ) {
        // Отметка, полученная до этого AFTER_SAVE,
        // теперь может быть подтверждена завершившейся записью чанков.
        removalDiscardedDuringLoad.remove(
            operation.entityUuid
        )

        val lookup = locateEntity(
            server,
            operation,
            uuid
        )

        if (!lookup.chunkAvailable) {
            return
        }

        val entity = lookup.entity

        if (entity != null) {
            if (!matches(entity, operation)) {
                return
            }

            // Сущность всё ещё присутствует в сохранении.
            // Удаляем повторно и ждём следующего полного сохранения.
            discardPendingRemoval(
                entity,
                operation
            )

            return
        }

        // Если при загрузке чанка во время этого прохода
        // обнаружилась старая сущность, она была удалена уже
        // после текущего сохранения. Нужен следующий flush.
        if (
            operation.entityUuid in
            removalDiscardedDuringLoad
        ) {
            return
        }

        if (finishOperation(server, operation)) {
            ScriptFXLog.info(
                "NPC recovery: удаление '${operation.npcId}' подтверждено."
            )
        }
    }
}
