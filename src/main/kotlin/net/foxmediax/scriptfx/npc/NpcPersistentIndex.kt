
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

internal data class NpcPersistentKey(
    val projectName: String,
    val npcId: String
)

internal data class NpcPersistentRecord(
    val projectName: String,
    val npcId: String,
    val entityUuid: String,
    val dimension: String,
    val chunkX: Int? = null,
    val chunkZ: Int? = null
)

internal enum class NpcPersistentRegistration {
    ADDED,
    UNCHANGED,
    UPDATED,
    CONFLICT
}

/**
 * Хранилище записей NPC, независимое от Minecraft.
 *
 * Один ID может существовать в разных проектах,
 * но внутри одного проекта допускается только один UUID.
 */
internal class NpcPersistentIndexStore {

    private val records =
        linkedMapOf<NpcPersistentKey, NpcPersistentRecord>()

    @Synchronized
    fun find(
        projectName: String,
        npcId: String
    ): NpcPersistentRecord? =
        records[NpcPersistentKey(projectName, npcId)]

    @Synchronized
    fun findAll(
        npcId: String? = null
    ): List<NpcPersistentRecord> =
        records.values
            .filter { npcId == null || it.npcId == npcId }
            .sortedWith(
                compareBy<NpcPersistentRecord> { it.projectName }
                    .thenBy { it.npcId }
            )

    @Synchronized
    fun register(
        record: NpcPersistentRecord
    ): NpcPersistentRegistration {
        val key = NpcPersistentKey(
            record.projectName,
            record.npcId
        )

        val existing = records[key]

        if (existing == null) {
            records[key] = record
            return NpcPersistentRegistration.ADDED
        }

        if (existing.entityUuid != record.entityUuid) {
            return NpcPersistentRegistration.CONFLICT
        }

        if (
            existing.dimension != record.dimension ||
            existing.chunkX != record.chunkX ||
            existing.chunkZ != record.chunkZ
        ) {
            records[key] = record
            return NpcPersistentRegistration.UPDATED
        }

        return NpcPersistentRegistration.UNCHANGED
    }

    @Synchronized
    fun removeMatching(
        projectName: String,
        npcId: String,
        entityUuid: String
    ): NpcPersistentRecord? {
        val key = NpcPersistentKey(projectName, npcId)
        val current = records[key] ?: return null

        if (current.entityUuid != entityUuid) {
            return null
        }

        records.remove(key)
        return current
    }

    @Synchronized
    fun removeAll(
        npcId: String
    ): List<NpcPersistentRecord> {
        val matches = records.filterKeys {
            it.npcId == npcId
        }

        matches.keys.forEach(records::remove)

        return matches.values.toList()
    }

    /**
     * Загружает записи из постоянного файла.
     *
     * Некорректные UUID и пустые ID пропускаются.
     * Дубли одного ключа не перезаписывают первую запись.
     */
    @Synchronized
    fun replaceAll(
        values: Iterable<NpcPersistentRecord>
    ) {
        records.clear()

        values.forEach { raw ->
            val record = NpcPersistentRecord(
                projectName = raw.projectName.orEmpty().trim(),
                npcId = raw.npcId.orEmpty().trim(),
                entityUuid = raw.entityUuid.orEmpty().trim(),
                dimension = raw.dimension.orEmpty().trim(),
                chunkX = raw.chunkX,
                chunkZ = raw.chunkZ
            )

            if (
                record.npcId.isEmpty() ||
                runCatching {
                    UUID.fromString(record.entityUuid)
                }.isFailure
            ) {
                return@forEach
            }

            records.putIfAbsent(
                NpcPersistentKey(
                    record.projectName,
                    record.npcId
                ),
                record
            )
        }
    }

    @Synchronized
    fun snapshot(): List<NpcPersistentRecord> =
        records.values
            .sortedWith(
                compareBy<NpcPersistentRecord> { it.projectName }
                    .thenBy { it.npcId }
            )

    @Synchronized
    fun clear() {
        records.clear()
    }
}

/**
 * Постоянный индекс NPC конкретного сохранения Minecraft.
 *
 * Файл:
 * <world>/data/scriptfx_npc_index.json
 *
 * Индекс не очищается при выгрузке чанка.
 * Запись удаляется только при адресном удалении NPC.
 *
 * При ошибке чтения индекс становится недоступным.
 * Создание и удаление NPC через индекс блокируются.
 */
internal object NpcPersistentIndex {

    private val gson: Gson =
        GsonBuilder()
            .setPrettyPrinting()
            .create()

    private val recordsType =
        object : TypeToken<List<NpcPersistentRecord>>() {}.type

    private val store = NpcPersistentIndexStore()

    private var owner: MinecraftServer? = null
    private var indexFile: Path? = null

    /**
     * true означает, что индекс нельзя безопасно использовать.
     *
     * В таком состоянии файл не перезаписывается,
     * а изменяющие операции блокируются.
     */
    private var loadFailed = false

    /**
     * Загружает индекс для конкретного сервера.
     *
     * Повреждённый или нечитаемый JSON не трактуется
     * как пустой список.
     */
    @Synchronized
    private fun ensureLoaded(
        server: MinecraftServer
    ) {
        if (owner === server) {
            return
        }

        // Если переключаемся между серверами без штатного unload,
        // сначала пытаемся сохранить данные предыдущего мира.
        if (owner != null) {
            if (loadFailed || !persistLocked()) {
                loadFailed = true

                ScriptFXLog.error(
                    "Не удалось безопасно переключить постоянный индекс NPC. " +
                            "Новый сервер не получит доступ к индексу."
                )

                return
            }
        }

        store.clear()

        owner = server
        indexFile = null
        loadFailed = false

        val file = runCatching {
            server.getWorldPath(LevelResource.ROOT)
                .resolve("data")
                .resolve("scriptfx_npc_index.json")
        }.getOrElse { error ->
            loadFailed = true

            ScriptFXLog.error(
                "Не удалось определить путь индекса NPC. " +
                        "Операции с индексом заблокированы.",
                error
            )

            return
        }

        indexFile = file

        // Отсутствие файла является нормальным состоянием
        // для нового мира или мира без ScriptFX NPC.
        if (!Files.exists(file)) {
            return
        }

        // Если путь занят каталогом или другим неподходящим объектом,
        // индекс считать пустым нельзя.
        if (!Files.isRegularFile(file)) {
            loadFailed = true

            ScriptFXLog.error(
                "Путь индекса NPC не является обычным файлом: $file. " +
                        "Операции с индексом заблокированы."
            )

            return
        }

        try {
            Files.newBufferedReader(
                file,
                StandardCharsets.UTF_8
            ).use { reader ->
                val loaded: List<NpcPersistentRecord> =
                    gson.fromJson(reader, recordsType)
                        ?: throw IllegalStateException(
                            "JSON индекса NPC содержит null вместо массива"
                        )

                store.replaceAll(loaded)
            }
        } catch (error: Exception) {
            store.clear()
            loadFailed = true

            ScriptFXLog.error(
                "Не удалось загрузить постоянный индекс NPC: $file. " +
                        "Файл не будет перезаписан, операции заблокированы.",
                error
            )
        }
    }

    /**
     * Проверяет, что постоянный индекс доступен для операций.
     */
    @Synchronized
    fun isAvailable(
        server: MinecraftServer
    ): Boolean {
        ensureLoaded(server)

        return !loadFailed && indexFile != null
    }

    private fun recordOf(
        entity: ScriptNpcEntity
    ): NpcPersistentRecord {
        val level = entity.level() as ServerLevel
        val position = entity.blockPosition()

        return NpcPersistentRecord(
            projectName = entity.projectName.trim(),
            npcId = entity.npcId.trim(),
            entityUuid = entity.uuid.toString(),
            dimension = level.dimension().identifier().toString(),
            chunkX = position.x shr 4,
            chunkZ = position.z shr 4
        )
    }

    /**
     * Возвращает запись даже в том случае, если чанк NPC выгружен.
     */
    @Synchronized
    fun find(
        server: MinecraftServer,
        projectName: String,
        npcId: String
    ): NpcPersistentRecord? {
        ensureLoaded(server)

        if (loadFailed) {
            return null
        }

        return store.find(
            projectName.trim(),
            npcId.trim()
        )
    }

    /**
     * Возвращает записи всех NPC либо только сущностей
     * с указанным ID, включая выгруженные чанки.
     */
    @Synchronized
    fun findAll(
        server: MinecraftServer,
        npcId: String? = null
    ): List<NpcPersistentRecord> {
        ensureLoaded(server)

        if (loadFailed) {
            return emptyList()
        }

        return store.findAll(
            npcId?.trim()?.takeIf { it.isNotEmpty() }
        )
    }

    /**
     * Регистрирует NPC, который уже загружен из мира.
     *
     * Если запись отсутствовала, она восстанавливается.
     * Если UUID отличается от уже сохранённого, возвращается false.
     *
     * При ошибке записи файла прежний индекс восстанавливается.
     */
    @Synchronized
    fun registerLoadedEntity(
        entity: ScriptNpcEntity
    ): Boolean {
        val level = entity.level() as? ServerLevel
            ?: return false

        val id = entity.npcId.trim()
        if (id.isEmpty()) {
            return false
        }

        ensureLoaded(level.server)

        if (loadFailed || indexFile == null) {
            return false
        }

        val record = recordOf(entity)
        val previous = store.snapshot()

        when (store.register(record)) {
            NpcPersistentRegistration.CONFLICT -> {
                ScriptFXLog.warn(
                    "Конфликт постоянного индекса NPC: " +
                            "project=${record.projectName.ifBlank { "legacy" }}, " +
                            "id=${record.npcId}, " +
                            "сохранённый UUID отличается от ${record.entityUuid}"
                )

                return false
            }

            NpcPersistentRegistration.ADDED,
            NpcPersistentRegistration.UPDATED -> {
                if (!persistLocked()) {
                    store.replaceAll(previous)
                    return false
                }
            }

            NpcPersistentRegistration.UNCHANGED -> Unit
        }

        return true
    }

    /**
     * Резервирует ID перед добавлением новой сущности в мир.
     *
     * При конфликте или невозможности сохранить новую запись
     * создание NPC запрещается.
     */
    @Synchronized
    fun claim(
        server: MinecraftServer,
        entity: ScriptNpcEntity
    ): Boolean {
        ensureLoaded(server)

        if (loadFailed || indexFile == null) {
            return false
        }

        val record = recordOf(entity)

        if (record.npcId.isEmpty()) {
            return false
        }

        val previous = store.snapshot()

        when (store.register(record)) {
            NpcPersistentRegistration.CONFLICT -> {
                ScriptFXLog.warn(
                    "ID NPC '${record.npcId}' уже занят в проекте " +
                            "'${record.projectName}'. " +
                            "Новый UUID=${record.entityUuid}"
                )

                return false
            }

            NpcPersistentRegistration.UNCHANGED -> {
                return true
            }

            NpcPersistentRegistration.ADDED,
            NpcPersistentRegistration.UPDATED -> {
                if (persistLocked()) {
                    return true
                }

                store.replaceAll(previous)
                return false
            }
        }
    }

    /**
     * Удаляет запись только при совпадении UUID.
     *
     * При ошибке сохранения прежняя запись восстанавливается,
     * чтобы не разрешить повторный spawn с занятым ID.
     */
    @Synchronized
    fun removeIfMatches(
        server: MinecraftServer,
        projectName: String,
        npcId: String,
        entityUuid: UUID
    ): Boolean {
        ensureLoaded(server)

        if (loadFailed || indexFile == null) {
            return false
        }

        val before = store.snapshot()

        val removed = store.removeMatching(
            projectName.trim(),
            npcId.trim(),
            entityUuid.toString()
        ) ?: return false

        if (!persistLocked()) {
            store.replaceAll(before)
            return false
        }

        return removed.entityUuid == entityUuid.toString()
    }

    /**
     * Административное удаление всех записей NPC с указанным ID
     * из всех проектов, включая сущности в выгруженных чанках.
     */
    @Synchronized
    fun removeAll(
        server: MinecraftServer,
        npcId: String
    ): Int {
        ensureLoaded(server)

        if (loadFailed || indexFile == null) {
            return 0
        }

        val before = store.snapshot()
        val removed = store.removeAll(npcId.trim())

        if (removed.isEmpty()) {
            return 0
        }

        if (!persistLocked()) {
            store.replaceAll(before)
            return 0
        }

        return removed.size
    }

    /**
     * Очищает все записи текущего мира.
     */
    @Synchronized
    fun clear(
        server: MinecraftServer
    ) {
        ensureLoaded(server)

        if (loadFailed || indexFile == null) {
            return
        }

        val before = store.snapshot()
        store.clear()

        if (!persistLocked()) {
            store.replaceAll(before)
        }
    }

    /**
     * Сохраняет индекс и отвязывает его от сервера.
     *
     * Если файл был повреждён при загрузке, он не перезаписывается.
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
        indexFile = null
        owner = null
        loadFailed = false
    }

    /**
     * Атомарно записывает индекс через временный файл.
     */
    private fun persistLocked(): Boolean {
        if (loadFailed) {
            return false
        }

        val destination = indexFile ?: return false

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
                gson.toJson(store.snapshot(), writer)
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
                "Не удалось сохранить постоянный индекс NPC: $destination",
                error
            )

            runCatching {
                Files.deleteIfExists(temporary)
            }

            false
        }
    }
}
