
package net.foxmediax.scriptfx.client

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.foxmediax.scriptfx.network.ProjectSyncRules
import net.foxmediax.scriptfx.scriptengine.ScriptFXLog
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Локальный IPC-канал между отдельным процессом Studio
 * и клиентом Minecraft.
 *
 * Studio создаёт запрос в файловой очереди.
 * Minecraft читает его и запускает ProjectSyncClient,
 * который использует существующее соединение с сервером.
 *
 * Сетевые порты и отдельные серверные сокеты не используются.
 */
object ProjectSyncIpcClient {

    private const val REQUEST_FORMAT =
        "scriptfx-studio-sync"

    private const val REQUEST_VERSION = 1

    private const val RESULT_FORMAT =
        "scriptfx-studio-sync-result"

    private const val RESULT_VERSION = 1

    private const val REQUEST_DIRECTORY =
        "requests"

    private const val RESULT_DIRECTORY =
        "results"

    private const val POLL_INTERVAL_TICKS = 10

    private const val MAX_REQUEST_BYTES =
        16 * 1024L

    private const val MAX_REQUEST_AGE_MS =
        24L * 60L * 60L * 1000L

    private const val FUTURE_CLOCK_TOLERANCE_MS =
        60_000L

    private const val DISCONNECT_MESSAGE =
        "Соединение с сервером закрыто во время синхронизации."

    private val gson = GsonBuilder()
        .disableHtmlEscaping()
        .create()

    private val processing = AtomicBoolean(false)

    @Volatile
    private var tickCounter = 0

    private data class SyncRequest(
        val requestId: String,
        val projectId: String,
        val createdAtEpochMillis: Long
    )

    /**
     * Вызывать из END_CLIENT_TICK.
     */
    fun tick(client: Minecraft) {
        tickCounter++

        if (tickCounter < POLL_INTERVAL_TICKS) {
            return
        }

        tickCounter = 0

        if (processing.get()) {
            return
        }

        if (ProjectSyncClient.isBusy()) {
            return
        }

        if (
            client.player == null ||
            client.connection == null
        ) {
            return
        }

        processNextRequest()
    }

    private fun processNextRequest() {
        if (!processing.compareAndSet(false, true)) {
            return
        }

        try {
            val configRoot = FabricLoader.getInstance()
                .configDir
                .toAbsolutePath()
                .normalize()

            val scriptfxRoot = configRoot.resolve("scriptfx")

            if (
                Files.isSymbolicLink(configRoot) ||
                !Files.isDirectory(
                    configRoot,
                    LinkOption.NOFOLLOW_LINKS
                )
            ) {
                processing.set(false)
                return
            }

            if (!isSafeExistingDirectory(configRoot, scriptfxRoot)) {
                processing.set(false)
                return
            }

            val ipcRoot = scriptfxRoot.resolve("studio-ipc")
            val requestRoot = ipcRoot.resolve(REQUEST_DIRECTORY)
            val resultRoot = ipcRoot.resolve(RESULT_DIRECTORY)

            if (
                !isSafeExistingDirectory(
                    scriptfxRoot,
                    requestRoot
                )
            ) {
                processing.set(false)
                return
            }

            if (
                !ensureSafeChildDirectories(
                    scriptfxRoot,
                    resultRoot
                )
            ) {
                processing.set(false)
                return
            }

            val requestFiles = mutableListOf<Path>()

            Files.list(requestRoot).use { stream ->
                stream.forEach { path ->
                    if (
                        path.fileName.toString()
                            .endsWith(".json", ignoreCase = true) &&
                        !Files.isSymbolicLink(path) &&
                        Files.isRegularFile(
                            path,
                            LinkOption.NOFOLLOW_LINKS
                        )
                    ) {
                        requestFiles.add(path)
                    }
                }
            }

            val requestFile = requestFiles
                .sortedBy { it.fileName.toString() }
                .firstOrNull()

            if (requestFile == null) {
                processing.set(false)
                return
            }

            handleRequest(
                scriptfxRoot = scriptfxRoot,
                resultRoot = resultRoot,
                requestFile = requestFile
            )

        } catch (error: Exception) {
            ScriptFXLog.warn(
                "Ошибка IPC-очереди Studio: ${error.message}"
            )

            processing.set(false)
        }
    }

    private fun handleRequest(
        scriptfxRoot: Path,
        resultRoot: Path,
        requestFile: Path
    ) {
        val request = try {
            readRequest(requestFile)
        } catch (error: Exception) {
            ScriptFXLog.warn(
                "Некорректный IPC-запрос Studio: ${error.message}"
            )

            runCatching {
                Files.deleteIfExists(requestFile)
            }

            processing.set(false)
            return
        }

        val requestAge =
            System.currentTimeMillis() -
                    request.createdAtEpochMillis

        if (
            requestAge < -FUTURE_CLOCK_TOLERANCE_MS ||
            requestAge > MAX_REQUEST_AGE_MS
        ) {
            rejectRequest(
                requestFile,
                resultRoot,
                request,
                "Запрос автоматической синхронизации устарел."
            )
            return
        }

        if (!ProjectSyncRules.isValidProjectId(request.projectId)) {
            rejectRequest(
                requestFile,
                resultRoot,
                request,
                "Некорректный идентификатор проекта."
            )
            return
        }

        val projectsRoot = scriptfxRoot.resolve("projects")
        val projectRoot = projectsRoot
            .resolve(request.projectId)
            .normalize()

        if (
            !isSafeExistingDirectory(
                scriptfxRoot,
                projectsRoot
            ) ||
            !isSafeExistingDirectory(
                projectsRoot,
                projectRoot
            )
        ) {
            rejectRequest(
                requestFile,
                resultRoot,
                request,
                "Локальная папка экспортированного проекта недоступна."
            )
            return
        }

        val accepted = try {
            ProjectSyncClient.start(
                projectRoot = projectRoot,
                projectId = request.projectId
            ) { result ->

                val syncResult = result.getOrNull()
                val error = result.exceptionOrNull()

                val success = syncResult != null

                val message = syncResult?.message
                    ?: error?.message
                    ?: "Неизвестная ошибка синхронизации."

                // При потере соединения оставляем запрос в очереди.
                // После повторного подключения Minecraft попробует
                // отправить актуальный локальный проект ещё раз.
                if (
                    !success &&
                    message == DISCONNECT_MESSAGE
                ) {
                    ScriptFXLog.warn(
                        "Синхронизация Studio прервана отключением. " +
                                "Запрос ${request.requestId} оставлен в очереди."
                    )

                    processing.set(false)
                    return@start
                }

                try {
                    writeResult(
                        scriptfxRoot = scriptfxRoot,
                        resultRoot = resultRoot,
                        request = request,
                        success = success,
                        message = message,
                        files = syncResult?.filesTransferred ?: 0,
                        bytes = syncResult?.bytesTransferred ?: 0L
                    )

                    Files.deleteIfExists(requestFile)

                    if (success) {
                        ClientProjectResourceRefresher.reloadAfterSync(
                            request.projectId
                        )

                        ScriptFXLog.info(
                            "Автоматическая синхронизация Studio завершена: " +
                                    "проект '${request.projectId}', " +
                                    "${syncResult?.filesTransferred ?: 0} файлов."
                        )
                    } else {
                        ScriptFXLog.warn(
                            "Автоматическая синхронизация Studio отклонена: " +
                                    message
                        )
                    }

                } catch (writeError: Exception) {
                    ScriptFXLog.warn(
                        "Не удалось сохранить результат IPC: " +
                                writeError.message
                    )
                } finally {
                    processing.set(false)
                }
            }

        } catch (error: Exception) {
            rejectRequest(
                requestFile,
                resultRoot,
                request,
                "Не удалось начать синхронизацию: ${error.message}"
            )

            return
        }

        if (!accepted) {
            // При отказе ProjectSyncClient вызывает callback
            // синхронно. Повторная установка флага безопасна.
            processing.set(false)
        }
    }

    private fun readRequest(
        file: Path
    ): SyncRequest {
        if (
            Files.isSymbolicLink(file) ||
            !Files.isRegularFile(
                file,
                LinkOption.NOFOLLOW_LINKS
            )
        ) {
            throw IOException("Файл запроса недоступен.")
        }

        val size = Files.size(file)

        if (size <= 0L || size > MAX_REQUEST_BYTES) {
            throw IOException("Недопустимый размер IPC-запроса.")
        }

        val json = JsonParser.parseString(
            Files.readString(file)
        )

        if (!json.isJsonObject) {
            throw IOException("Корень IPC-запроса не является объектом.")
        }

        val root = json.asJsonObject

        val format = root.get("format")
            ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
            ?.asString

        if (format != REQUEST_FORMAT) {
            throw IOException("Неизвестный формат IPC-запроса.")
        }

        val version = root.get("version")
            ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
            ?.asInt

        if (version != REQUEST_VERSION) {
            throw IOException("Несовместимая версия IPC-запроса.")
        }

        val requestId = root.get("requestId")
            ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
            ?.asString
            ?: throw IOException("Не указан requestId.")

        val projectId = root.get("projectId")
            ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
            ?.asString
            ?: throw IOException("Не указан projectId.")

        val createdAt = root.get("createdAtEpochMillis")
            ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
            ?.asLong
            ?: throw IOException("Не указано время создания запроса.")

        val uuid = runCatching {
            UUID.fromString(requestId)
        }.getOrNull() ?: throw IOException(
            "Некорректный requestId."
        )

        if (uuid.toString() != requestId.lowercase()) {
            throw IOException("requestId не нормализован.")
        }

        if (file.fileName.toString() != "$requestId.json") {
            throw IOException("Имя файла не совпадает с requestId.")
        }

        return SyncRequest(
            requestId = requestId,
            projectId = projectId,
            createdAtEpochMillis = createdAt
        )
    }

    private fun rejectRequest(
        requestFile: Path,
        resultRoot: Path,
        request: SyncRequest,
        message: String
    ) {
        try {
            writeResult(
                scriptfxRoot = resultRoot.parent.parent,
                resultRoot = resultRoot,
                request = request,
                success = false,
                message = message,
                files = 0,
                bytes = 0L
            )

            Files.deleteIfExists(requestFile)

        } catch (error: Exception) {
            ScriptFXLog.warn(
                "Не удалось обработать отклонённый IPC-запрос: " +
                        error.message
            )
        } finally {
            processing.set(false)
        }
    }

    private fun writeResult(
        scriptfxRoot: Path,
        resultRoot: Path,
        request: SyncRequest,
        success: Boolean,
        message: String,
        files: Int,
        bytes: Long
    ) {
        if (
            !isSafeExistingDirectory(
                scriptfxRoot,
                resultRoot
            )
        ) {
            throw IOException(
                "Папка результатов IPC недоступна."
            )
        }

        val result = JsonObject().apply {
            addProperty("format", RESULT_FORMAT)
            addProperty("version", RESULT_VERSION)
            addProperty("requestId", request.requestId)
            addProperty("projectId", request.projectId)
            addProperty("success", success)
            addProperty("message", message.take(2048))
            addProperty("filesTransferred", files.coerceAtLeast(0))
            addProperty("bytesTransferred", bytes.coerceAtLeast(0L))
            addProperty("completedAtEpochMillis", System.currentTimeMillis())
        }

        val destination = resultRoot.resolve(
            "${request.requestId}.json"
        )

        if (Files.isSymbolicLink(destination)) {
            throw IOException("Файл результата является символической ссылкой.")
        }

        val temporary = resultRoot.resolve(
            ".${request.requestId}-${UUID.randomUUID()}.tmp"
        )

        Files.writeString(
            temporary,
            gson.toJson(result),
            Charsets.UTF_8,
            StandardOpenOption.CREATE_NEW,
            StandardOpenOption.WRITE
        )

        try {
            moveReplacing(
                temporary,
                destination
            )
        } finally {
            Files.deleteIfExists(temporary)
        }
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
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(
                source,
                target,
                StandardCopyOption.REPLACE_EXISTING
            )
        }
    }

    private fun isSafeExistingDirectory(
        base: Path,
        target: Path
    ): Boolean {
        val normalizedBase = base.toAbsolutePath().normalize()
        val normalizedTarget = target.toAbsolutePath().normalize()

        if (
            !normalizedTarget.startsWith(normalizedBase) ||
            Files.isSymbolicLink(normalizedBase) ||
            !Files.isDirectory(
                normalizedBase,
                LinkOption.NOFOLLOW_LINKS
            )
        ) {
            return false
        }

        var current = normalizedBase

        for (segment in normalizedBase.relativize(normalizedTarget)) {
            current = current.resolve(segment)

            if (
                Files.isSymbolicLink(current) ||
                !Files.isDirectory(
                    current,
                    LinkOption.NOFOLLOW_LINKS
                )
            ) {
                return false
            }
        }

        return true
    }

    private fun ensureSafeChildDirectories(
        base: Path,
        target: Path
    ): Boolean {
        val normalizedBase = base.toAbsolutePath().normalize()
        val normalizedTarget = target.toAbsolutePath().normalize()

        if (
            !normalizedTarget.startsWith(normalizedBase) ||
            Files.isSymbolicLink(normalizedBase) ||
            !Files.isDirectory(
                normalizedBase,
                LinkOption.NOFOLLOW_LINKS
            )
        ) {
            return false
        }

        var current = normalizedBase

        for (segment in normalizedBase.relativize(normalizedTarget)) {
            current = current.resolve(segment)

            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                if (
                    Files.isSymbolicLink(current) ||
                    !Files.isDirectory(
                        current,
                        LinkOption.NOFOLLOW_LINKS
                    )
                ) {
                    return false
                }
            } else {
                Files.createDirectory(current)
            }
        }

        return true
    }
}
