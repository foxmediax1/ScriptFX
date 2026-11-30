
package net.foxmediax.scriptfx.server

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.fabricmc.loader.api.FabricLoader
import net.foxmediax.scriptfx.network.ProjectSyncAckPayload
import net.foxmediax.scriptfx.network.ProjectSyncBeginPayload
import net.foxmediax.scriptfx.network.ProjectSyncChunkPayload
import net.foxmediax.scriptfx.network.ProjectSyncCommitPayload
import net.foxmediax.scriptfx.network.ProjectSyncFileEntry
import net.foxmediax.scriptfx.network.ProjectSyncRules
import net.foxmediax.scriptfx.scriptengine.ScriptFXLog
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.permissions.Permissions
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.UUID

/**
 * Серверная сторона передачи проектов из ScriptFX Studio
 * через клиентское соединение Minecraft.
 *
 * Все методы обработки сетевых пакетов вызываются в серверном потоке
 * через ServerPlayNetworking.
 */
object ProjectSyncServer {

    private const val OWNERSHIP_FILE =
        ".scriptfx-remote-sync-manifest.json"

    private const val OWNERSHIP_FORMAT =
        "scriptfx-remote-sync"

    private const val OWNERSHIP_VERSION = 1

    private const val MAX_ACTIVE_TRANSFERS = 4
    private const val TRANSFER_TIMEOUT_MS = 10 * 60 * 1000L

    private data class IncomingFile(
        val entry: ProjectSyncFileEntry,
        val stagedPath: Path,
        var nextChunk: Int = 0,
        var receivedBytes: Long = 0L,
        var verified: Boolean = false
    )

    private data class UploadSession(
        val playerId: UUID,
        val transferId: String,
        val projectId: String,
        val stagingRoot: Path,
        val files: LinkedHashMap<String, IncomingFile>,
        val totalBytes: Long,
        var receivedBytes: Long = 0L,
        var lastActivityAt: Long = System.currentTimeMillis()
    )

    private data class AppliedChange(
        val target: Path,
        val backup: Path?
    )

    private data class ApplyPlan(
        val projectRoot: Path,
        val writes: List<IncomingFile>,
        val deletes: List<String>,
        val newOwnership: Map<String, String>,
        val filesAlreadyPresent: Int
    )

    private val sessions = linkedMapOf<UUID, UploadSession>()

    /**
     * Вызывается из ScriptFXServer.onInitialize().
     */
    fun install() {
        ServerPlayNetworking.registerGlobalReceiver(
            ProjectSyncBeginPayload.TYPE
        ) { payload, context ->
            handleBegin(payload, context.player())
        }

        ServerPlayNetworking.registerGlobalReceiver(
            ProjectSyncChunkPayload.TYPE
        ) { payload, context ->
            handleChunk(payload, context.player())
        }

        ServerPlayNetworking.registerGlobalReceiver(
            ProjectSyncCommitPayload.TYPE
        ) { payload, context ->
            handleCommit(payload, context.player())
        }

        ServerTickEvents.END_SERVER_TICK.register { server ->
            expireSessions(server)
        }

        ServerPlayConnectionEvents.DISCONNECT.register { handler, _ ->
            abortPlayerSession(handler.player.uuid)
        }
    }

    private fun handleBegin(
        payload: ProjectSyncBeginPayload,
        player: ServerPlayer
    ) {
        val transferId = payload.transferId

        if (!isAuthorized(player)) {
            sendAck(
                player,
                transferId,
                false,
                "Для синхронизации нужны права оператора."
            )
            return
        }

        if (!isValidTransferId(transferId)) {
            sendAck(
                player,
                transferId,
                false,
                "Некорректный идентификатор передачи."
            )
            return
        }

        if (!ProjectSyncRules.isValidProjectId(payload.projectId)) {
            sendAck(
                player,
                transferId,
                false,
                "Некорректный идентификатор проекта."
            )
            return
        }

        if (
            payload.manifestJson.toByteArray(Charsets.UTF_8).size >
            ProjectSyncRules.MAX_MANIFEST_BYTES
        ) {
            sendAck(
                player,
                transferId,
                false,
                "Манифест проекта превышает допустимый размер."
            )
            return
        }

        abortPlayerSession(player.uuid)

        if (sessions.size >= MAX_ACTIVE_TRANSFERS) {
            sendAck(
                player,
                transferId,
                false,
                "Сервер уже принимает максимальное число проектов."
            )
            return
        }

        val entries = try {
            parseManifest(payload.manifestJson)
        } catch (error: Exception) {
            sendAck(
                player,
                transferId,
                false,
                error.message ?: "Некорректный манифест проекта."
            )
            return
        }

        val totalBytes = try {
            entries.fold(0L) { total, entry ->
                Math.addExact(total, entry.size)
            }
        } catch (_: ArithmeticException) {
            sendAck(
                player,
                transferId,
                false,
                "Суммарный размер проекта превышает допустимый предел."
            )
            return
        }

        if (totalBytes > ProjectSyncRules.MAX_TOTAL_BYTES) {
            sendAck(
                player,
                transferId,
                false,
                "Проект превышает лимит ${formatBytes(ProjectSyncRules.MAX_TOTAL_BYTES)}."
            )
            return
        }

        val stagingRoot = try {
            createStagingRoot(player.uuid, transferId)
        } catch (error: Exception) {
            sendAck(
                player,
                transferId,
                false,
                "Не удалось подготовить временную папку: ${error.message}"
            )
            return
        }

        val incoming = linkedMapOf<String, IncomingFile>()

        try {
            for (entry in entries) {
                val staged = resolveInside(stagingRoot, entry.path)
                createSafeParents(stagingRoot, staged.parent)

                if (Files.exists(staged, LinkOption.NOFOLLOW_LINKS)) {
                    throw IOException(
                        "Повторяющийся временный файл: ${entry.path}"
                    )
                }

                if (entry.size == 0L) {
                    Files.createFile(staged)

                    val actualHash = sha256(staged)

                    if (!actualHash.equals(entry.sha256, ignoreCase = true)) {
                        throw IOException(
                            "Неверная контрольная сумма пустого файла: ${entry.path}"
                        )
                    }
                }

                incoming[entry.path] = IncomingFile(
                    entry = entry,
                    stagedPath = staged,
                    verified = entry.size == 0L
                )
            }
        } catch (error: Exception) {
            deleteTree(stagingRoot)

            sendAck(
                player,
                transferId,
                false,
                "Не удалось подготовить файлы проекта: ${error.message}"
            )
            return
        }

        sessions[player.uuid] = UploadSession(
            playerId = player.uuid,
            transferId = transferId,
            projectId = payload.projectId,
            stagingRoot = stagingRoot,
            files = incoming,
            totalBytes = totalBytes
        )

        ScriptFXLog.info(
            "Начата передача проекта '${payload.projectId}' от ${player.gameProfile.name}: " +
                    "${entries.size} файлов, ${formatBytes(totalBytes)}."
        )
    }

    private fun handleChunk(
        payload: ProjectSyncChunkPayload,
        player: ServerPlayer
    ) {
        val session = sessions[player.uuid] ?: return

        if (!isAuthorized(player)) {
            abortSession(
                player,
                session,
                "Передача отменена: у игрока больше нет прав оператора."
            )
            return
        }

        if (payload.transferId != session.transferId) {
            abortSession(
                player,
                session,
                "Идентификатор передачи не совпадает."
            )
            return
        }

        val file = session.files[payload.path]

        if (file == null) {
            abortSession(
                player,
                session,
                "Получен файл, которого нет в манифесте: ${payload.path}"
            )
            return
        }

        if (file.verified) {
            abortSession(
                player,
                session,
                "Повторная передача завершённого файла: ${payload.path}"
            )
            return
        }

        if (payload.chunkIndex != file.nextChunk) {
            abortSession(
                player,
                session,
                "Нарушен порядок фрагментов файла ${payload.path}."
            )
            return
        }

        val expectedSize = ProjectSyncRules.expectedChunkSize(
            file.entry.size,
            file.nextChunk
        )

        if (
            expectedSize <= 0 ||
            payload.data.size != expectedSize
        ) {
            abortSession(
                player,
                session,
                "Некорректный размер фрагмента файла ${payload.path}."
            )
            return
        }

        try {
            if (
                Files.isSymbolicLink(file.stagedPath) ||
                Files.isSymbolicLink(file.stagedPath.parent)
            ) {
                throw SecurityException(
                    "Временный путь содержит символическую ссылку."
                )
            }

            Files.newOutputStream(
                file.stagedPath,
                StandardOpenOption.CREATE,
                StandardOpenOption.APPEND,
                StandardOpenOption.WRITE
            ).use { output ->
                output.write(payload.data)
            }

            file.nextChunk++
            file.receivedBytes += payload.data.size
            session.receivedBytes += payload.data.size
            session.lastActivityAt = System.currentTimeMillis()

            if (file.receivedBytes == file.entry.size) {
                val actualHash = sha256(file.stagedPath)

                if (!actualHash.equals(file.entry.sha256, ignoreCase = true)) {
                    throw IOException(
                        "SHA-256 не совпадает для файла ${file.entry.path}."
                    )
                }

                file.verified = true
            }
        } catch (error: Exception) {
            abortSession(
                player,
                session,
                "Ошибка при приёме ${payload.path}: ${error.message}"
            )
        }
    }

    private fun handleCommit(
        payload: ProjectSyncCommitPayload,
        player: ServerPlayer
    ) {
        val session = sessions[player.uuid] ?: return

        if (!isAuthorized(player)) {
            abortSession(
                player,
                session,
                "Передача отменена: у игрока нет прав оператора."
            )
            return
        }

        if (payload.transferId != session.transferId) {
            abortSession(
                player,
                session,
                "Идентификатор завершения не совпадает."
            )
            return
        }

        val incomplete = session.files.values.firstOrNull {
            !it.verified ||
                    it.receivedBytes != it.entry.size
        }

        if (incomplete != null) {
            abortSession(
                player,
                session,
                "Не все файлы переданы. Не завершён: ${incomplete.entry.path}"
            )
            return
        }

        if (session.receivedBytes != session.totalBytes) {
            abortSession(
                player,
                session,
                "Суммарный размер переданных данных не совпадает."
            )
            return
        }

        try {
            val result = applyProject(session)

            sessions.remove(player.uuid)
            deleteTree(session.stagingRoot)

            sendAck(
                player,
                session.transferId,
                true,
                buildString {
                    append("Проект '${session.projectId}' синхронизирован. ")
                    append("Записано файлов: ${result.writes}. ")
                    append("Без изменений: ${result.unchanged}. ")
                    append("Удалено устаревших: ${result.deleted}.")
                    if (result.preserved > 0) {
                        append(" Сохранено изменённых вручную файлов: ${result.preserved}.")
                    }
                },
                files = result.writes,
                bytes = session.receivedBytes
            )

            ScriptFXLog.info(
                "Проект '${session.projectId}' синхронизирован с клиентом " +
                        "${player.gameProfile.name}: ${result.writes} файлов, " +
                        "${formatBytes(session.receivedBytes)}."
            )
        } catch (error: Exception) {
            abortSession(
                player,
                session,
                "Синхронизация отклонена: ${error.message}"
            )
        }
    }

    private data class ApplyResult(
        val writes: Int,
        val unchanged: Int,
        val deleted: Int,
        val preserved: Int
    )

    /**
     * Полностью проверяет проект и только потом начинает замену файлов.
     *
     * Существующие файлы защищаются серверным ownership-манифестом.
     * При ошибке изменения откатываются из временных копий.
     */
    private fun applyProject(
        session: UploadSession
    ): ApplyResult {
        val projectsRoot = FabricLoader.getInstance()
            .configDir
            .resolve("scriptfx")
            .resolve("projects")
            .toAbsolutePath()
            .normalize()

        ensureDirectoryPath(projectsRoot)

        val projectRoot = projectsRoot
            .resolve(session.projectId)
            .normalize()

        if (!projectRoot.startsWith(projectsRoot)) {
            throw SecurityException("Путь проекта выходит за пределы projects.")
        }

        if (
            Files.exists(projectRoot, LinkOption.NOFOLLOW_LINKS) &&
            Files.isSymbolicLink(projectRoot)
        ) {
            throw SecurityException(
                "Папка целевого проекта является символической ссылкой."
            )
        }

        Files.createDirectories(projectRoot)

        if (
            Files.isSymbolicLink(projectRoot) ||
            !Files.isDirectory(projectRoot, LinkOption.NOFOLLOW_LINKS)
        ) {
            throw IOException("Целевая папка проекта недоступна.")
        }

        val ownershipPath = projectRoot.resolve(OWNERSHIP_FILE)
        val previousOwnership = readOwnership(ownershipPath)

        val incomingPaths = session.files.keys.toSet()
        val writes = mutableListOf<IncomingFile>()
        val deletes = mutableListOf<String>()
        val newOwnership = linkedMapOf<String, String>()

        var unchanged = 0
        var preserved = 0

        // Сначала проверяем все входящие файлы.
        for ((relativePath, incoming) in session.files) {
            val target = resolveInside(projectRoot, relativePath)

            ensureNoSymlinks(projectRoot, target)

            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                    throw IOException(
                        "Целевой путь не является обычным файлом: $relativePath"
                    )
                }

                val currentHash = sha256(target)
                val oldHash = previousOwnership[relativePath]
                val incomingHash = incoming.entry.sha256.lowercase()

                if (oldHash == null && currentHash != incomingHash) {
                    throw IOException(
                        "Конфликт: файл уже существует на сервере и не управляется " +
                                "ScriptFX Sync: $relativePath"
                    )
                }

                if (
                    oldHash != null &&
                    currentHash != oldHash &&
                    currentHash != incomingHash
                ) {
                    throw IOException(
                        "Конфликт ручного изменения файла на сервере: $relativePath"
                    )
                }

                if (currentHash == incomingHash) {
                    unchanged++
                } else {
                    writes += incoming
                }
            } else {
                writes += incoming
            }

            newOwnership[relativePath] = incoming.entry.sha256.lowercase()
        }

        // Удаляем только файлы, которые по-прежнему совпадают
        // с последней версией, записанной ScriptFX Sync.
        for ((relativePath, oldHash) in previousOwnership) {
            if (relativePath in incomingPaths) {
                continue
            }

            val target = resolveInside(projectRoot, relativePath)

            if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                continue
            }

            if (Files.isSymbolicLink(target)) {
                preserved++
                continue
            }

            if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                preserved++
                continue
            }

            val currentHash = sha256(target)

            if (currentHash == oldHash) {
                deletes += relativePath
            } else {
                // Файл изменён вручную. Сохраняем его и снимаем с управления.
                preserved++
            }
        }

        // Временная область транзакции уже находится вне папки проекта.
        val backupRoot = session.stagingRoot.resolve("backup")
        Files.createDirectories(backupRoot)

        val applied = mutableListOf<AppliedChange>()
        var ownershipBackup: Path? = null
        var ownershipWasCreated = false

        try {
            for (incoming in writes) {
                val target = resolveInside(
                    projectRoot,
                    incoming.entry.path
                )

                createSafeParents(projectRoot, target.parent)
                ensureNoSymlinks(projectRoot, target)

                val backup = if (
                    Files.exists(target, LinkOption.NOFOLLOW_LINKS)
                ) {
                    val path = resolveInside(
                        backupRoot,
                        incoming.entry.path
                    )

                    Files.createDirectories(path.parent)
                    Files.copy(target, path)
                    path
                } else {
                    null
                }

                replaceFile(
                    source = incoming.stagedPath,
                    target = target,
                    transferId = session.transferId
                )

                applied += AppliedChange(
                    target = target,
                    backup = backup
                )
            }

            for (relativePath in deletes) {
                val target = resolveInside(projectRoot, relativePath)

                ensureNoSymlinks(projectRoot, target)

                if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                    continue
                }

                val backup = resolveInside(
                    backupRoot,
                    relativePath
                )

                Files.createDirectories(backup.parent)
                Files.copy(target, backup)

                Files.delete(target)

                applied += AppliedChange(
                    target = target,
                    backup = backup
                )
            }

            if (Files.exists(ownershipPath, LinkOption.NOFOLLOW_LINKS)) {
                if (
                    Files.isSymbolicLink(ownershipPath) ||
                    !Files.isRegularFile(
                        ownershipPath,
                        LinkOption.NOFOLLOW_LINKS
                    )
                ) {
                    throw SecurityException(
                        "Манифест синхронизации является небезопасным объектом."
                    )
                }

                ownershipBackup = backupRoot.resolve(OWNERSHIP_FILE)
                Files.copy(ownershipPath, ownershipBackup)
            } else {
                ownershipWasCreated = true
            }

            writeOwnership(
                ownershipPath,
                session.transferId,
                session.projectId,
                newOwnership
            )
        } catch (error: Exception) {
            val rollbackErrors = mutableListOf<String>()

            for (change in applied.asReversed()) {
                try {
                    if (change.backup != null) {
                        restoreFile(change.backup, change.target)
                    } else {
                        Files.deleteIfExists(change.target)
                    }
                } catch (rollbackError: Exception) {
                    rollbackErrors +=
                        "${change.target}: ${rollbackError.message}"
                }
            }

            try {
                when {
                    ownershipBackup != null -> {
                        restoreFile(ownershipBackup!!, ownershipPath)
                    }

                    ownershipWasCreated -> {
                        Files.deleteIfExists(ownershipPath)
                    }
                }
            } catch (rollbackError: Exception) {
                rollbackErrors +=
                    "ownership manifest: ${rollbackError.message}"
            }

            if (rollbackErrors.isNotEmpty()) {
                throw IOException(
                    "${error.message}. Ошибки отката: " +
                            rollbackErrors.joinToString("; "),
                    error
                )
            }

            throw error
        }

        return ApplyResult(
            writes = writes.size,
            unchanged = unchanged,
            deleted = deletes.size,
            preserved = preserved
        )
    }

    private fun parseManifest(json: String): List<ProjectSyncFileEntry> {
        val root = JsonParser.parseString(json).asJsonObject
        val array = root.getAsJsonArray("files")
            ?: throw IOException("В манифесте отсутствует массив files.")

        if (array.size() > ProjectSyncRules.MAX_FILES) {
            throw IOException(
                "В проекте слишком много файлов: ${array.size()}."
            )
        }

        val entries = mutableListOf<ProjectSyncFileEntry>()
        val seen = mutableSetOf<String>()

        for (element in array) {
            if (!element.isJsonObject) {
                throw IOException("Некорректная запись файла в манифесте.")
            }

            val item = element.asJsonObject

            val rawPath = item.get("path")
                ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString
                ?: throw IOException("У файла не указан путь.")

            val path = ProjectSyncRules.normalizeRelativePath(rawPath)
                ?: throw IOException("Недопустимый путь файла: $rawPath")

            if (path != rawPath) {
                throw IOException("Путь файла не нормализован: $rawPath")
            }

            if (!seen.add(path)) {
                throw IOException("Повторяющийся путь в манифесте: $path")
            }

            val size = item.get("size")
                ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                ?.asLong
                ?: throw IOException("Не указан размер файла: $path")

            if (size < 0L || size > ProjectSyncRules.MAX_FILE_BYTES) {
                throw IOException("Недопустимый размер файла: $path")
            }

            val hash = item.get("sha256")
                ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString
                ?: throw IOException("Не указана контрольная сумма: $path")

            if (!ProjectSyncRules.isValidSha256(hash)) {
                throw IOException("Некорректная SHA-256 контрольная сумма: $path")
            }

            entries += ProjectSyncFileEntry(
                path = path,
                size = size,
                sha256 = hash.lowercase()
            )
        }

        return entries.sortedBy { it.path }
    }

    private fun readOwnership(path: Path): Map<String, String> {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            return emptyMap()
        }

        if (
            Files.isSymbolicLink(path) ||
            !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
        ) {
            throw SecurityException(
                "Манифест удалённой синхронизации недоступен или небезопасен."
            )
        }

        if (Files.size(path) > ProjectSyncRules.MAX_MANIFEST_BYTES) {
            throw IOException("Манифест удалённой синхронизации слишком большой.")
        }

        val root = JsonParser.parseString(
            Files.readString(path)
        ).asJsonObject

        if (root.get("format")?.asString != OWNERSHIP_FORMAT) {
            throw IOException("Неизвестный формат манифеста удалённой синхронизации.")
        }

        if (root.get("version")?.asInt != OWNERSHIP_VERSION) {
            throw IOException("Несовместимая версия манифеста удалённой синхронизации.")
        }

        val files = root.getAsJsonObject("files")
            ?: throw IOException("В манифесте отсутствует files.")

        if (files.size() > ProjectSyncRules.MAX_FILES) {
            throw IOException("Манифест содержит слишком много файлов.")
        }

        val result = linkedMapOf<String, String>()

        for ((rawPath, element) in files.entrySet()) {
            val path = ProjectSyncRules.normalizeRelativePath(rawPath)
                ?: throw IOException(
                    "В манифесте обнаружен небезопасный путь: $rawPath"
                )

            if (
                !element.isJsonPrimitive ||
                !element.asJsonPrimitive.isString ||
                !ProjectSyncRules.isValidSha256(element.asString)
            ) {
                throw IOException(
                    "Некорректная контрольная сумма в манифесте: $path"
                )
            }

            result[path] = element.asString.lowercase()
        }

        return result
    }

    private fun writeOwnership(
        target: Path,
        transferId: String,
        projectId: String,
        files: Map<String, String>
    ) {
        val json = JsonObject().apply {
            addProperty("format", OWNERSHIP_FORMAT)
            addProperty("version", OWNERSHIP_VERSION)
            addProperty("projectId", projectId)
            addProperty("lastTransferId", transferId)
            addProperty("updatedAtEpochMillis", System.currentTimeMillis())

            val fileObject = JsonObject()

            files.toSortedMap().forEach { (path, hash) ->
                fileObject.addProperty(path, hash)
            }

            add("files", fileObject)
        }

        val temporary = target.resolveSibling(
            ".${OWNERSHIP_FILE}-$transferId.tmp"
        )

        if (Files.exists(temporary, LinkOption.NOFOLLOW_LINKS)) {
            Files.delete(temporary)
        }

        Files.writeString(
            temporary,
            json.toString(),
            Charsets.UTF_8,
            StandardOpenOption.CREATE_NEW,
            StandardOpenOption.WRITE
        )

        moveReplacing(temporary, target)
    }

    private fun createStagingRoot(
        playerId: UUID,
        transferId: String
    ): Path {
        val configRoot = FabricLoader.getInstance()
            .configDir
            .toAbsolutePath()
            .normalize()

        val stagingParent = configRoot
            .resolve("scriptfx")
            .resolve("sync-staging")

        ensureDirectoryPath(stagingParent)

        val sessionRoot = stagingParent
            .resolve("$playerId-$transferId")
            .normalize()

        if (!sessionRoot.startsWith(stagingParent)) {
            throw SecurityException("Временная папка выходит за пределы sync-staging.")
        }

        if (Files.exists(sessionRoot, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isSymbolicLink(sessionRoot)) {
                throw SecurityException(
                    "Временная папка передачи является символической ссылкой."
                )
            }

            deleteTree(sessionRoot)
        }

        Files.createDirectory(sessionRoot)
        return sessionRoot
    }

    private fun ensureDirectoryPath(path: Path) {
        val absolute = path.toAbsolutePath().normalize()
        val root = absolute.root
            ?: throw IOException("Путь не имеет корневого элемента: $path")

        var current = root

        for (segment in absolute) {
            current = current.resolve(segment)

            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                if (
                    Files.isSymbolicLink(current) ||
                    !Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)
                ) {
                    throw SecurityException(
                        "Небезопасная директория: $current"
                    )
                }
            } else {
                Files.createDirectory(current)
            }
        }
    }

    private fun createSafeParents(
        base: Path,
        parent: Path
    ) {
        val normalizedBase = base.toAbsolutePath().normalize()
        val normalizedParent = parent.toAbsolutePath().normalize()

        if (!normalizedParent.startsWith(normalizedBase)) {
            throw SecurityException(
                "Папка назначения выходит за пределы временной области."
            )
        }

        var current = normalizedBase

        for (segment in normalizedBase.relativize(normalizedParent)) {
            current = current.resolve(segment)

            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                if (
                    Files.isSymbolicLink(current) ||
                    !Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)
                ) {
                    throw SecurityException(
                        "Небезопасная промежуточная папка: $current"
                    )
                }
            } else {
                Files.createDirectory(current)
            }
        }
    }

    private fun resolveInside(
        base: Path,
        relativePath: String
    ): Path {
        if (ProjectSyncRules.normalizeRelativePath(relativePath) == null) {
            throw SecurityException("Недопустимый относительный путь: $relativePath")
        }

        val normalizedBase = base.toAbsolutePath().normalize()
        val target = normalizedBase
            .resolve(relativePath)
            .normalize()

        if (!target.startsWith(normalizedBase) || target == normalizedBase) {
            throw SecurityException(
                "Путь выходит за пределы корневой папки: $relativePath"
            )
        }

        return target
    }

    private fun ensureNoSymlinks(
        base: Path,
        target: Path
    ) {
        val normalizedBase = base.toAbsolutePath().normalize()
        val normalizedTarget = target.toAbsolutePath().normalize()

        if (!normalizedTarget.startsWith(normalizedBase)) {
            throw SecurityException("Путь выходит за пределы проекта.")
        }

        var current = normalizedBase

        for (segment in normalizedBase.relativize(normalizedTarget)) {
            current = current.resolve(segment)

            if (Files.isSymbolicLink(current)) {
                throw SecurityException(
                    "Путь содержит символическую ссылку: $current"
                )
            }
        }
    }

    private fun replaceFile(
        source: Path,
        target: Path,
        transferId: String
    ) {
        val temporary = target.resolveSibling(
            ".${target.fileName}.scriptfx-$transferId.tmp"
        )

        if (Files.exists(temporary, LinkOption.NOFOLLOW_LINKS)) {
            Files.delete(temporary)
        }

        Files.copy(source, temporary)
        moveReplacing(temporary, target)
    }

    private fun restoreFile(
        backup: Path,
        target: Path
    ) {
        Files.createDirectories(target.parent)

        val temporary = target.resolveSibling(
            ".${target.fileName}.scriptfx-restore-${UUID.randomUUID()}.tmp"
        )

        Files.copy(backup, temporary)
        moveReplacing(temporary, target)
    }

    private fun moveReplacing(
        source: Path,
        target: Path
    ) {
        try {
            Files.move(
                source,
                target,
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                source,
                target,
                StandardCopyOption.REPLACE_EXISTING
            )
        }
    }

    private fun sha256(path: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")

        Files.newInputStream(path).use { input ->
            val buffer = ByteArray(64 * 1024)

            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read == 0) continue

                digest.update(buffer, 0, read)
            }
        }

        return digest.digest().joinToString("") {
            "%02x".format(it)
        }
    }

    private fun isAuthorized(player: ServerPlayer): Boolean =
        player.permissions().hasPermission(
            Permissions.COMMANDS_GAMEMASTER
        )

    private fun isValidTransferId(value: String): Boolean =
        runCatching {
            UUID.fromString(value)
        }.isSuccess

    private fun sendAck(
        player: ServerPlayer,
        transferId: String,
        success: Boolean,
        message: String,
        files: Int = 0,
        bytes: Long = 0L
    ) {
        runCatching {
            ServerPlayNetworking.send(
                player,
                ProjectSyncAckPayload(
                    transferId = transferId.take(64),
                    success = success,
                    message = message.take(2048),
                    filesTransferred = files.coerceAtLeast(0),
                    bytesTransferred = bytes.coerceAtLeast(0L)
                )
            )
        }
    }

    private fun abortSession(
        player: ServerPlayer,
        session: UploadSession,
        reason: String
    ) {
        sessions.remove(player.uuid)
        deleteTree(session.stagingRoot)

        ScriptFXLog.warn(
            "Передача проекта '${session.projectId}' от " +
                    "${player.gameProfile.name} прервана: $reason"
        )

        sendAck(
            player,
            session.transferId,
            false,
            reason
        )
    }

    private fun abortPlayerSession(playerId: UUID) {
        val session = sessions.remove(playerId) ?: return
        deleteTree(session.stagingRoot)
    }

    private fun expireSessions(server: MinecraftServer) {
        val now = System.currentTimeMillis()

        val expired = sessions.values.filter {
            now - it.lastActivityAt > TRANSFER_TIMEOUT_MS
        }

        for (session in expired) {
            sessions.remove(session.playerId)
            deleteTree(session.stagingRoot)

            val player = server.playerList.getPlayer(session.playerId)

            if (player != null) {
                sendAck(
                    player,
                    session.transferId,
                    false,
                    "Время ожидания передачи проекта истекло."
                )
            }

            ScriptFXLog.warn(
                "Истекло время передачи проекта '${session.projectId}'."
            )
        }
    }

    private fun deleteTree(path: Path) {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            return
        }

        if (Files.isSymbolicLink(path)) {
            Files.deleteIfExists(path)
            return
        }

        runCatching {
            Files.walk(path).use { stream ->
                stream.sorted(Comparator.reverseOrder()).forEach {
                    Files.deleteIfExists(it)
                }
            }
        }.onFailure {
            ScriptFXLog.warn(
                "Не удалось полностью удалить временную папку '$path': ${it.message}"
            )
        }
    }

    private fun formatBytes(value: Long): String {
        val mb = value / (1024.0 * 1024.0)

        return if (mb >= 1.0) {
            "%.1f МБ".format(java.util.Locale.ROOT, mb)
        } else {
            "%.1f КБ".format(
                java.util.Locale.ROOT,
                value / 1024.0
            )
        }
    }
}
