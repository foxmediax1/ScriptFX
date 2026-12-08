
package net.foxmediax.scriptfx.npc

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.storage.LevelResource
import net.foxmediax.scriptfx.scriptengine.ScriptFXLog
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.UUID

/**
 * Тип незавершённой операции NPC.
 */
internal enum class NpcOperationType {
    SPAWN_PENDING,
    REMOVE_PENDING
}

/**
 * Запись одной транзакции.
 *
 * entityUuid позволяет адресно восстановить операцию,
 * даже если в одном мире существуют NPC с одинаковым ID
 * в разных проектах.
 */
internal data class NpcOperationRecord(
    val projectName: String,
    val npcId: String,
    val entityUuid: String,
    val dimension: String,
    val chunkX: Int,
    val chunkZ: Int,
    val operation: NpcOperationType,
    val startedAtMillis: Long
)

/**
 * Независимое от Minecraft хранилище операций.
 *
 * Ключом выступает UUID сущности.
 */
internal class NpcOperationJournalStore {

    private val records =
        linkedMapOf<String, NpcOperationRecord>()

    @Synchronized
    fun findByUuid(
        entityUuid: String
    ): NpcOperationRecord? =
        records[entityUuid]

    @Synchronized
    fun find(
        projectName: String,
        npcId: String,
        operation: NpcOperationType? = null
    ): NpcOperationRecord? =
        records.values.firstOrNull { record ->
            record.projectName == projectName &&
                    record.npcId == npcId &&
                    (
                            operation == null ||
                                    record.operation == operation
                            )
        }

    @Synchronized
    fun findAll(
        operation: NpcOperationType? = null
    ): List<NpcOperationRecord> =
        records.values
            .filter {
                operation == null || it.operation == operation
            }
            .sortedWith(
                compareBy<NpcOperationRecord> { it.projectName }
                    .thenBy { it.npcId }
                    .thenBy { it.startedAtMillis }
            )

    /**
     * Добавляет операцию или переводит существующую
     * операцию той же сущности в новое состояние.
     *
     * Разные UUID не могут одновременно владеть
     * одной парой проект + NPC ID.
     */
    @Synchronized
    fun put(
        record: NpcOperationRecord
    ): Boolean {
        val existing = records.values.firstOrNull {
            it.projectName == record.projectName &&
                    it.npcId == record.npcId &&
                    it.entityUuid != record.entityUuid
        }

        if (existing != null) {
            return false
        }

        records[record.entityUuid] = record
        return true
    }

    /**
     * Обновляет координаты операции, не меняя её тип
     * и время начала.
     */
    @Synchronized
    fun updateLocation(
        entityUuid: String,
        dimension: String,
        chunkX: Int,
        chunkZ: Int
    ): Boolean {
        val existing = records[entityUuid]
            ?: return false

        val normalizedDimension = dimension.trim()

        if (
            normalizedDimension.isEmpty() ||
            chunkX == Int.MIN_VALUE ||
            chunkZ == Int.MIN_VALUE
        ) {
            return false
        }

        if (
            existing.dimension == normalizedDimension &&
            existing.chunkX == chunkX &&
            existing.chunkZ == chunkZ
        ) {
            return true
        }

        records[entityUuid] = existing.copy(
            dimension = normalizedDimension,
            chunkX = chunkX,
            chunkZ = chunkZ
        )

        return true
    }

    /**
     * Удаляет операцию только при совпадении UUID
     * и ожидаемого типа.
     */
    @Synchronized
    fun remove(
        entityUuid: String,
        expectedOperation: NpcOperationType? = null
    ): NpcOperationRecord? {
        val existing = records[entityUuid]
            ?: return null

        if (
            expectedOperation != null &&
            existing.operation != expectedOperation
        ) {
            return null
        }

        records.remove(entityUuid)
        return existing
    }

    @Synchronized
    fun snapshot(): List<NpcOperationRecord> =
        findAll()

    @Synchronized
    fun replaceAll(
        values: Iterable<NpcOperationRecord>
    ) {
        records.clear()

        values.forEach { raw ->
            val entityUuid = raw.entityUuid.trim()
            val npcId = raw.npcId.trim()
            val projectName = raw.projectName.trim()
            val dimension = raw.dimension.trim()

            if (
                npcId.isEmpty() ||
                dimension.isEmpty() ||
                raw.chunkX == Int.MIN_VALUE ||
                raw.chunkZ == Int.MIN_VALUE ||
                raw.startedAtMillis < 0L ||
                runCatching {
                    UUID.fromString(entityUuid)
                }.isFailure
            ) {
                return@forEach
            }

            val record = raw.copy(
                projectName = projectName,
                npcId = npcId,
                entityUuid = entityUuid,
                dimension = dimension
            )

            // Конфликтующие записи не заменяют уже
            // зарегистрированную операцию.
            put(record)
        }
    }

    @Synchronized
    fun clear() {
        records.clear()
    }
}

/**
 * Постоянный журнал незавершённых операций NPC.
 *
 * Файл:
 * <world>/data/scriptfx_npc_operations.json
 *
 * Журнал имеет собственный жизненный цикл и не очищается
 * при остановке сервера, пока операции не завершены.
 */
internal object NpcOperationJournal {

    private val gson: Gson =
        GsonBuilder()
            .setPrettyPrinting()
            .create()

    private val recordsType =
        object : TypeToken<List<NpcOperationRecord>>() {}.type

    private val store =
        NpcOperationJournalStore()

    private var owner: MinecraftServer? = null
    private var journalFile: Path? = null
    private var loadFailed = false

    /**
     * Время начала текущей серверной сессии.
     */
    private var sessionStartedAtMillis = 0L

    @Synchronized
    private fun ensureLoaded(
        server: MinecraftServer
    ) {
        if (owner === server) {
            return
        }

        if (owner != null) {
            if (loadFailed || !persistLocked()) {
                loadFailed = true

                ScriptFXLog.error(
                    "Не удалось переключить журнал операций NPC. " +
                            "Новый сервер не получит доступ к журналу."
                )

                return
            }
        }

        store.clear()

        owner = server
        journalFile = null
        loadFailed = false
        sessionStartedAtMillis = 0L

        val file = runCatching {
            server.getWorldPath(LevelResource.ROOT)
                .resolve("data")
                .resolve("scriptfx_npc_operations.json")
        }.getOrElse { error ->
            loadFailed = true

            ScriptFXLog.error(
                "Не удалось определить путь журнала операций NPC.",
                error
            )

            return
        }

        journalFile = file

        if (!Files.exists(file)) {
            return
        }

        if (!Files.isRegularFile(file)) {
            loadFailed = true

            ScriptFXLog.error(
                "Журнал операций NPC не является обычным файлом: $file"
            )

            return
        }

        try {
            Files.newBufferedReader(
                file,
                StandardCharsets.UTF_8
            ).use { reader ->
                val loaded: List<NpcOperationRecord> =
                    gson.fromJson(reader, recordsType)
                        ?: throw IllegalStateException(
                            "Журнал операций NPC содержит null"
                        )

                store.replaceAll(loaded)
            }
        } catch (error: Exception) {
            store.clear()
            loadFailed = true

            ScriptFXLog.error(
                "Не удалось прочитать журнал операций NPC: $file. " +
                        "Операции заблокированы.",
                error
            )
        }
    }

    /**
     * Вызывается при запуске сервера.
     */
    @Synchronized
    fun beginServerSession(
        server: MinecraftServer
    ): Boolean {
        ensureLoaded(server)

        if (loadFailed || journalFile == null) {
            return false
        }

        sessionStartedAtMillis = System.currentTimeMillis()

        ScriptFXLog.info(
            "Журнал операций NPC подключён к текущему миру. " +
                    "Незавершённых операций: ${store.snapshot().size}"
        )

        return true
    }

    @Synchronized
    fun isAvailable(
        server: MinecraftServer
    ): Boolean {
        ensureLoaded(server)

        return !loadFailed && journalFile != null
    }

    /**
     * Время запуска текущей серверной сессии.
     */
    @Synchronized
    fun sessionStartedAt(
        server: MinecraftServer
    ): Long {
        ensureLoaded(server)

        return sessionStartedAtMillis
    }

    private fun recordOf(
        entity: ScriptNpcEntity,
        operation: NpcOperationType,
        projectNameOverride: String? = null
    ): NpcOperationRecord {
        val level = entity.level() as ServerLevel
        val position = entity.blockPosition()

        return NpcOperationRecord(
            projectName = (
                    projectNameOverride
                        ?: entity.projectName
                    ).trim(),
            npcId = entity.npcId.trim(),
            entityUuid = entity.uuid.toString(),
            dimension = level.dimension().identifier().toString(),
            chunkX = position.x shr 4,
            chunkZ = position.z shr 4,
            operation = operation,
            startedAtMillis = System.currentTimeMillis()
        )
    }

    /**
     * Регистрирует начало создания NPC.
     *
     * Запись должна быть сохранена до addFreshEntity().
     */
    @Synchronized
    fun beginSpawn(
        server: MinecraftServer,
        entity: ScriptNpcEntity
    ): Boolean {
        ensureLoaded(server)

        if (loadFailed || journalFile == null) {
            return false
        }

        val record = recordOf(
            entity,
            NpcOperationType.SPAWN_PENDING
        )

        if (record.npcId.isEmpty()) {
            return false
        }

        val previous = store.snapshot()

        if (!store.put(record)) {
            ScriptFXLog.warn(
                "Журнал NPC: ID '${record.npcId}' уже занят другой операцией " +
                        "в проекте '${record.projectName}'."
            )

            return false
        }

        if (!persistLocked()) {
            store.replaceAll(previous)
            return false
        }

        return true
    }

    /**
     * Регистрирует начало удаления NPC.
     *
     * Запись должна быть сохранена до entity.discard().
     *
     * projectNameOverride позволяет корректно удалить старую
     * сущность, у которой projectName ещё пустой, но индекс уже
     * содержит проектную привязку.
     */
    @Synchronized
    fun beginRemoval(
        server: MinecraftServer,
        entity: ScriptNpcEntity,
        projectNameOverride: String? = null
    ): Boolean {
        ensureLoaded(server)

        if (loadFailed || journalFile == null) {
            return false
        }

        val record = recordOf(
            entity,
            NpcOperationType.REMOVE_PENDING,
            projectNameOverride
        )

        if (record.npcId.isEmpty()) {
            return false
        }

        val previous = store.snapshot()

        if (!store.put(record)) {
            ScriptFXLog.warn(
                "Журнал NPC: невозможно зарегистрировать удаление " +
                        "'${record.npcId}' UUID=${record.entityUuid}."
            )

            return false
        }

        if (!persistLocked()) {
            store.replaceAll(previous)
            return false
        }

        return true
    }

    /**
     * Ищет операцию по проекту и ID NPC.
     */
    @Synchronized
    fun find(
        server: MinecraftServer,
        projectName: String,
        npcId: String,
        operation: NpcOperationType? = null
    ): NpcOperationRecord? {
        ensureLoaded(server)

        if (loadFailed) {
            return null
        }

        return store.find(
            projectName.trim(),
            npcId.trim(),
            operation
        )
    }

    /**
     * Ищет операцию по UUID.
     */
    @Synchronized
    fun findByUuid(
        server: MinecraftServer,
        entityUuid: UUID
    ): NpcOperationRecord? {
        ensureLoaded(server)

        if (loadFailed) {
            return null
        }

        return store.findByUuid(
            entityUuid.toString()
        )
    }

    /**
     * Возвращает все операции заданного типа.
     */
    @Synchronized
    fun findAll(
        server: MinecraftServer,
        operation: NpcOperationType? = null
    ): List<NpcOperationRecord> {
        ensureLoaded(server)

        if (loadFailed) {
            return emptyList()
        }

        return store.findAll(operation)
    }

    /**
     * Проверяет, ожидает ли сущность удаления.
     */
    @Synchronized
    fun isRemovalPending(
        server: MinecraftServer,
        entityUuid: UUID
    ): Boolean {
        ensureLoaded(server)

        if (loadFailed) {
            return false
        }

        return store.findByUuid(entityUuid.toString())
            ?.operation == NpcOperationType.REMOVE_PENDING
    }

    /**
     * Обновляет измерение и координаты чанка для операции.
     *
     * Тип операции и время её начала сохраняются.
     * JSON не перезаписывается, если координаты не изменились.
     */
    @Synchronized
    fun updateLocation(
        server: MinecraftServer,
        entity: ScriptNpcEntity
    ): Boolean {
        ensureLoaded(server)

        if (loadFailed || journalFile == null) {
            return false
        }

        val level = entity.level() as? ServerLevel
            ?: return false

        val position = entity.blockPosition()
        val dimension = level.dimension().identifier().toString()
        val chunkX = position.x shr 4
        val chunkZ = position.z shr 4

        val existing = store.findByUuid(
            entity.uuid.toString()
        ) ?: return false

        if (
            existing.dimension == dimension &&
            existing.chunkX == chunkX &&
            existing.chunkZ == chunkZ
        ) {
            return true
        }

        val previous = store.snapshot()

        if (
            !store.updateLocation(
                entityUuid = entity.uuid.toString(),
                dimension = dimension,
                chunkX = chunkX,
                chunkZ = chunkZ
            )
        ) {
            return false
        }

        if (!persistLocked()) {
            store.replaceAll(previous)
            return false
        }

        return true
    }

    /**
     * Завершает операцию только при совпадении UUID
     * и её ожидаемого типа.
     */
    @Synchronized
    fun complete(
        server: MinecraftServer,
        entityUuid: UUID,
        expectedOperation: NpcOperationType
    ): Boolean {
        ensureLoaded(server)

        if (loadFailed || journalFile == null) {
            return false
        }

        val previous = store.snapshot()

        val removed = store.remove(
            entityUuid.toString(),
            expectedOperation
        ) ?: return false

        if (!persistLocked()) {
            store.replaceAll(previous)
            return false
        }

        ScriptFXLog.info(
            "Операция NPC завершена: " +
                    "${removed.operation}, " +
                    "${removed.npcId}, " +
                    "project=${removed.projectName.ifBlank { "legacy" }}, " +
                    "uuid=${removed.entityUuid}"
        )

        return true
    }

    /**
     * Сохраняет журнал и отвязывает его от сервера.
     *
     * Незавершённые операции остаются на диске.
     */
    @Synchronized
    fun unload(
        server: MinecraftServer
    ) {
        if (owner !== server) {
            return
        }

        if (!loadFailed) {
            persistLocked()
        }

        store.clear()

        owner = null
        journalFile = null
        loadFailed = false
        sessionStartedAtMillis = 0L
    }

    /**
     * Атомарная запись журнала через временный файл.
     */
    private fun persistLocked(): Boolean {
        if (loadFailed) {
            return false
        }

        val destination = journalFile
            ?: return false

        val temporary = destination.resolveSibling(
            destination.fileName.toString() + ".tmp"
        )

        return try {
            Files.createDirectories(destination.parent)

            Files.newBufferedWriter(
                temporary,
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE
            ).use { writer ->
                gson.toJson(
                    store.snapshot(),
                    writer
                )
            }

            try {
                Files.move(
                    temporary,
                    destination,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    temporary,
                    destination,
                    StandardCopyOption.REPLACE_EXISTING
                )
            }

            true
        } catch (error: Exception) {
            ScriptFXLog.error(
                "Не удалось сохранить журнал операций NPC: $destination",
                error
            )

            runCatching {
                Files.deleteIfExists(temporary)
            }

            false
        }
    }
}
