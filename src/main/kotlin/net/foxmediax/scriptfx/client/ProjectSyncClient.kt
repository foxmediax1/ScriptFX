
package net.foxmediax.scriptfx.client

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.foxmediax.scriptfx.network.ProjectSyncAckPayload
import net.foxmediax.scriptfx.network.ProjectSyncBeginPayload
import net.foxmediax.scriptfx.network.ProjectSyncChunkPayload
import net.foxmediax.scriptfx.network.ProjectSyncCommitPayload
import net.foxmediax.scriptfx.network.ProjectSyncRules
import net.minecraft.client.Minecraft
import net.minecraft.server.permissions.Permissions
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Клиентская сторона удалённой синхронизации проектов ScriptFX.
 *
 * Файлы сканируются и читаются в отдельном daemon-потоке.
 * Сетевые пакеты отправляются через клиентский поток Minecraft.
 */
object ProjectSyncClient {

    data class SyncResult(
        val transferId: String,
        val filesTransferred: Int,
        val bytesTransferred: Long,
        val message: String
    )

    private data class LocalFile(
        val path: String,
        val source: Path,
        val size: Long,
        val sha256: String
    )

    private data class PendingTransfer(
        val callback: (Result<SyncResult>) -> Unit
    )

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(
            runnable,
            "ScriptFX-Project-Sync"
        ).apply {
            isDaemon = true
        }
    }

    private val pending = ConcurrentHashMap<String, PendingTransfer>()

    @Volatile
    private var installed = false

    /**
     * Регистрирует обработчик серверного подтверждения.
     *
     * Вызывать один раз из ScriptFXClient.onInitializeClient().
     */
    @Synchronized
    fun install() {
        if (installed) return
        installed = true

        ClientPlayNetworking.registerGlobalReceiver(
            ProjectSyncAckPayload.TYPE
        ) { payload, _ ->
            val transfer = pending.remove(payload.transferId)
                ?: return@registerGlobalReceiver

            val client = Minecraft.getInstance()

            client.execute {
                if (payload.success) {
                    transfer.callback(
                        Result.success(
                            SyncResult(
                                transferId = payload.transferId,
                                filesTransferred = payload.filesTransferred,
                                bytesTransferred = payload.bytesTransferred,
                                message = payload.message
                            )
                        )
                    )
                } else {
                    transfer.callback(
                        Result.failure(
                            IOException(payload.message)
                        )
                    )
                }
            }
        }

        ClientPlayConnectionEvents.DISCONNECT.register { _, _ ->
            val transfers = pending.entries.toList()
            pending.clear()

            val client = Minecraft.getInstance()

            for ((_, transfer) in transfers) {
                client.execute {
                    transfer.callback(
                        Result.failure(
                            IOException(
                                "Соединение с сервером закрыто во время синхронизации."
                            )
                        )
                    )
                }
            }
        }
    }

    /**
     * Начинает передачу локального проекта на подключённый сервер.
     *
     * projectRoot — папка проекта в config/scriptfx/projects.
     * projectId — имя папки проекта.
     *
     * Возвращает false, если отправку нельзя начать прямо сейчас.
     * Результат передачи приходит через callback.
     */
    fun isBusy(): Boolean = pending.isNotEmpty()

    fun start(
        projectRoot: Path,
        projectId: String,
        callback: (Result<SyncResult>) -> Unit
    ): Boolean {
        val client = Minecraft.getInstance()
        val player = client.player

        if (player == null || client.connection == null) {
            callback(
                Result.failure(
                    IllegalStateException("Нет активного подключения к серверу.")
                )
            )
            return false
        }

        if (!player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) {
            callback(
                Result.failure(
                    SecurityException("Для синхронизации нужны права оператора.")
                )
            )
            return false
        }

        if (!ProjectSyncRules.isValidProjectId(projectId)) {
            callback(
                Result.failure(
                    IllegalArgumentException("Некорректный ID проекта: $projectId")
                )
            )
            return false
        }

        if (
            !ClientPlayNetworking.canSend(ProjectSyncBeginPayload.TYPE) ||
            !ClientPlayNetworking.canSend(ProjectSyncChunkPayload.TYPE) ||
            !ClientPlayNetworking.canSend(ProjectSyncCommitPayload.TYPE)
        ) {
            callback(
                Result.failure(
                    IllegalStateException(
                        "Сервер не поддерживает протокол синхронизации ScriptFX."
                    )
                )
            )
            return false
        }

        if (pending.isNotEmpty()) {
            callback(
                Result.failure(
                    IllegalStateException(
                        "Дождись завершения предыдущей синхронизации."
                    )
                )
            )
            return false
        }

        val normalizedRoot = projectRoot.toAbsolutePath().normalize()

        if (
            Files.isSymbolicLink(normalizedRoot) ||
            !Files.isDirectory(normalizedRoot, LinkOption.NOFOLLOW_LINKS)
        ) {
            callback(
                Result.failure(
                    IOException("Папка проекта не существует или небезопасна.")
                )
            )
            return false
        }

        val transferId = UUID.randomUUID().toString()

        pending[transferId] = PendingTransfer(callback)

        executor.execute {
            try {
                transferProject(
                    transferId = transferId,
                    projectId = projectId,
                    projectRoot = normalizedRoot
                )
            } catch (error: Exception) {
                val transfer = pending.remove(transferId)

                if (transfer != null) {
                    Minecraft.getInstance().execute {
                        transfer.callback(Result.failure(error))
                    }
                }
            }
        }

        return true
    }

    private fun transferProject(
        transferId: String,
        projectId: String,
        projectRoot: Path
    ) {
        val files = scanProject(projectRoot)

        if (files.size > ProjectSyncRules.MAX_FILES) {
            throw IOException(
                "Слишком много файлов: ${files.size}. " +
                        "Максимум: ${ProjectSyncRules.MAX_FILES}."
            )
        }

        var totalBytes = 0L

        for (file in files) {
            if (file.size > ProjectSyncRules.MAX_FILE_BYTES) {
                throw IOException(
                    "Файл '${file.path}' превышает допустимый размер."
                )
            }

            totalBytes = try {
                Math.addExact(totalBytes, file.size)
            } catch (_: ArithmeticException) {
                throw IOException("Суммарный размер проекта переполнен.")
            }

            if (totalBytes > ProjectSyncRules.MAX_TOTAL_BYTES) {
                throw IOException(
                    "Проект превышает допустимый размер " +
                            "${formatBytes(ProjectSyncRules.MAX_TOTAL_BYTES)}."
                )
            }
        }

        val manifest = createManifest(files)

        if (
            manifest.toByteArray(Charsets.UTF_8).size >
            ProjectSyncRules.MAX_MANIFEST_BYTES
        ) {
            throw IOException("Манифест проекта слишком большой.")
        }

        sendOnClientThread(
            ProjectSyncBeginPayload(
                transferId = transferId,
                projectId = projectId,
                manifestJson = manifest
            )
        )

        var transferredBytes = 0L

        for (file in files) {
            if (!pending.containsKey(transferId)) {
                return
            }

            Files.newInputStream(file.source).use { input ->
                var chunkIndex = 0

                while (true) {
                    if (!pending.containsKey(transferId)) {
                        return
                    }

                    val buffer = ByteArray(ProjectSyncRules.CHUNK_SIZE)
                    var offset = 0

                    while (offset < buffer.size) {
                        val read = input.read(
                            buffer,
                            offset,
                            buffer.size - offset
                        )

                        if (read < 0) break
                        if (read == 0) continue

                        offset += read
                    }

                    if (offset == 0) {
                        break
                    }

                    if (
                        offset != ProjectSyncRules.expectedChunkSize(
                            file.size,
                            chunkIndex
                        )
                    ) {
                        throw IOException(
                            "Файл '${file.path}' изменился во время передачи."
                        )
                    }

                    val data = if (offset == buffer.size) {
                        buffer
                    } else {
                        buffer.copyOf(offset)
                    }

                    sendOnClientThread(
                        ProjectSyncChunkPayload(
                            transferId = transferId,
                            path = file.path,
                            chunkIndex = chunkIndex,
                            data = data
                        )
                    )

                    transferredBytes += offset
                    chunkIndex++
                }
            }

            if (transferredBytes > totalBytes) {
                throw IOException("Передано больше данных, чем указано в манифесте.")
            }
        }

        if (transferredBytes != totalBytes) {
            throw IOException(
                "Размер переданных данных не совпадает с манифестом."
            )
        }

        if (pending.containsKey(transferId)) {
            sendOnClientThread(
                ProjectSyncCommitPayload(transferId)
            )
        }
    }

    /**
     * Собирает список файлов проекта.
     *
     * Символические ссылки пропускаются.
     * Включаются только пути, разрешённые ProjectSyncRules.
     */
    private fun scanProject(root: Path): List<LocalFile> {
        val canonicalRoot = root.toRealPath()
        val result = mutableListOf<LocalFile>()

        Files.walk(root).use { stream ->
            val iterator = stream.iterator()

            while (iterator.hasNext()) {
                val path = iterator.next()

                if (Files.isSymbolicLink(path)) {
                    continue
                }

                if (
                    !Files.isRegularFile(
                        path,
                        LinkOption.NOFOLLOW_LINKS
                    )
                ) {
                    continue
                }

                val relativePath = canonicalRoot
                    .relativize(path.toRealPath())
                    .toString()
                    .replace('\\', '/')

                val normalized = ProjectSyncRules.normalizeRelativePath(
                    relativePath
                ) ?: continue

                if (normalized != relativePath) {
                    throw IOException(
                        "Путь файла не нормализован: $relativePath"
                    )
                }

                val size = Files.size(path)

                if (size < 0L || size > ProjectSyncRules.MAX_FILE_BYTES) {
                    throw IOException(
                        "Недопустимый размер файла: $relativePath"
                    )
                }

                result += LocalFile(
                    path = normalized,
                    source = path,
                    size = size,
                    sha256 = sha256(path)
                )

                if (result.size > ProjectSyncRules.MAX_FILES) {
                    throw IOException(
                        "Проект содержит слишком много файлов."
                    )
                }
            }
        }

        return result.sortedBy { it.path }
    }

    private fun createManifest(files: List<LocalFile>): String {
        val root = JsonObject()
        val array = JsonArray()

        for (file in files) {
            val entry = JsonObject().apply {
                addProperty("path", file.path)
                addProperty("size", file.size)
                addProperty("sha256", file.sha256)
            }

            array.add(entry)
        }

        root.add("files", array)

        return root.toString()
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

    /**
     * Отправляет пакет через клиентский поток и ожидает,
     * пока операция постановки в сетевую очередь завершится.
     */
    private fun sendOnClientThread(
        payload: net.minecraft.network.protocol.common.custom.CustomPacketPayload
    ) {
        val client = Minecraft.getInstance()
        val future = CompletableFuture<Unit>()

        client.execute {
            try {
                if (client.connection == null) {
                    throw IOException("Соединение с сервером потеряно.")
                }

                when (payload) {
                    is ProjectSyncBeginPayload ->
                        ClientPlayNetworking.send(payload)

                    is ProjectSyncChunkPayload ->
                        ClientPlayNetworking.send(payload)

                    is ProjectSyncCommitPayload ->
                        ClientPlayNetworking.send(payload)

                    else ->
                        throw IllegalArgumentException(
                            "Неподдерживаемый пакет синхронизации."
                        )
                }

                future.complete(Unit)
            } catch (error: Exception) {
                future.completeExceptionally(error)
            }
        }

        try {
            future.get(30, TimeUnit.SECONDS)
        } catch (error: Exception) {
            throw IOException(
                "Не удалось отправить пакет синхронизации.",
                error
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
