
package net.foxmediax.scriptfx.client.studio

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.Properties
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * Устанавливает ScriptFX Studio, встроенную в JAR мода.
 *
 * Ресурсы:
 *
 * /studio/windows-x64/studio.properties
 * /studio/windows-x64/studio.zip
 *
 * Результат:
 *
 * config/scriptfx/studio/
 *   ScriptFX Studio/
 *     ScriptFX Studio.exe
 *     app/
 *     runtime/
 *
 * Установка выполняется через временную директорию.
 * Существующая версия заменяется только после успешной
 * проверки архива и извлечения исполняемого файла.
 */
class BundledStudioInstaller(
    private val resourceProvider: (String) -> InputStream? = {
        BundledStudioInstaller::class.java.getResourceAsStream(it)
    },
    private val operatingSystemProvider: () -> String = {
        System.getProperty("os.name", "")
    }
) {

    private data class Manifest(
        val formatVersion: Int,
        val archiveName: String,
        val archiveSha256: String,
        val executableSegments: List<String>,
        val executablePath: String
    )

    companion object {
        const val MANIFEST_RESOURCE =
            "/studio/windows-x64/studio.properties"

        const val ARCHIVE_RESOURCE =
            "/studio/windows-x64/studio.zip"

        private const val INSTALL_FORMAT_VERSION = 1

        private const val MARKER_FILE =
            ".scriptfx-studio-install.properties"

        private const val MAX_MANIFEST_BYTES = 16 * 1024L

        private const val MAX_ARCHIVE_BYTES =
            1_500_000_000L

        private const val MAX_UNPACKED_BYTES =
            2_000_000_000L

        private const val MAX_SINGLE_FILE_BYTES =
            1_000_000_000L

        private const val MAX_ARCHIVE_ENTRIES = 100_000
    }

    /**
     * Устанавливает встроенную Studio и возвращает путь к EXE.
     *
     * Повторный вызов не распаковывает приложение заново,
     * если SHA-256 и установленная версия совпадают.
     */
    fun install(
        minecraftRoot: File
    ): File {
        ensureWindows()

        val root = minecraftRoot.canonicalFile

        if (!root.isDirectory) {
            throw IOException(
                "Папка Minecraft недоступна:\n${root.absolutePath}"
            )
        }

        val manifest = readManifest()

        val configDirectory = ensureChildDirectory(
            root.toPath(),
            "config"
        )

        val scriptfxDirectory = ensureChildDirectory(
            configDirectory,
            "scriptfx"
        )

        val installDirectory = scriptfxDirectory.resolve("studio")

        if (Files.isSymbolicLink(installDirectory)) {
            throw IOException(
                "Папка встроенной Studio не может быть символической ссылкой."
            )
        }

        if (
            Files.exists(
                installDirectory,
                LinkOption.NOFOLLOW_LINKS
            ) &&
            !Files.isDirectory(
                installDirectory,
                LinkOption.NOFOLLOW_LINKS
            )
        ) {
            throw IOException(
                "Путь установки Studio занят файлом:\n$installDirectory"
            )
        }

        if (isCurrentInstallation(installDirectory, manifest)) {
            return resolveInstalledExecutable(
                installDirectory,
                manifest.executableSegments
            )
        }

        var temporaryArchive: Path? = null
        var stagingDirectory: Path? = null

        try {
            /*
             * Создаём временный ZIP рядом с будущей установкой.
             *
             * Это позволяет использовать атомарную замену
             * директорий в пределах одной файловой системы.
             */
            temporaryArchive = Files.createTempFile(
                scriptfxDirectory,
                ".scriptfx-studio-bundle-",
                ".zip"
            )

            copyAndVerifyArchive(
                target = temporaryArchive,
                expectedSha256 = manifest.archiveSha256
            )

            /*
             * Отдельная staging-папка.
             *
             * Существующая Studio не изменяется во время
             * проверки и распаковки новой версии.
             */
            stagingDirectory = Files.createTempDirectory(
                scriptfxDirectory,
                ".scriptfx-studio-staging-"
            )

            extractArchive(
                archive = temporaryArchive,
                destination = stagingDirectory
            )

            /*
             * Проверяем, что EXE действительно присутствует
             * в распакованном приложении.
             */
            val stagedExecutable = resolveInstalledExecutable(
                stagingDirectory,
                manifest.executableSegments
            )

            if (!stagedExecutable.isFile || stagedExecutable.length() <= 0L) {
                throw IOException(
                    "Исполняемый файл ScriptFX Studio пуст или отсутствует."
                )
            }

            writeInstallationMarker(
                stagingDirectory,
                manifest
            )

            /*
             * Только теперь заменяем установленную версию.
             */
            replaceInstallation(
                stagingDirectory = stagingDirectory,
                installDirectory = installDirectory,
                parentDirectory = scriptfxDirectory
            )

            stagingDirectory = null

            return resolveInstalledExecutable(
                installDirectory,
                manifest.executableSegments
            )
        } catch (error: IOException) {
            throw error
        } catch (error: Exception) {
            throw IOException(
                "Не удалось установить встроенную ScriptFX Studio.",
                error
            )
        } finally {
            temporaryArchive?.let {
                runCatching {
                    Files.deleteIfExists(it)
                }
            }

            stagingDirectory?.let {
                runCatching {
                    deleteRecursively(it)
                }
            }
        }
    }

    private fun ensureWindows() {
        val osName = operatingSystemProvider()

        if (!osName.contains("win", ignoreCase = true)) {
            throw IOException(
                "Встроенная ScriptFX Studio пока поддерживает только Windows. " +
                        "Текущая система: $osName"
            )
        }
    }

    /**
     * Читает и проверяет метаданные встроенного приложения.
     */
    private fun readManifest(): Manifest {
        val bytes = resourceProvider(MANIFEST_RESOURCE)?.use {
            readLimited(
                input = it,
                limit = MAX_MANIFEST_BYTES,
                description = "Манифест ScriptFX Studio"
            )
        } ?: throw IOException(
            "В JAR мода не найден манифест встроенной ScriptFX Studio."
        )

        val properties = Properties()

        try {
            ByteArrayInputStream(bytes).use {
                properties.load(it)
            }
        } catch (error: Exception) {
            throw IOException(
                "Не удалось прочитать манифест встроенной Studio.",
                error
            )
        }

        val formatVersion = properties
            .getProperty("formatVersion")
            ?.toIntOrNull()
            ?: throw IOException(
                "В манифесте Studio отсутствует корректная версия формата."
            )

        if (formatVersion != INSTALL_FORMAT_VERSION) {
            throw IOException(
                "Неподдерживаемая версия формата встроенной Studio: " +
                        "$formatVersion"
            )
        }

        val archiveName = properties
            .getProperty("archive")
            ?.trim()
            ?: throw IOException(
                "В манифесте Studio не указан ZIP-архив."
            )

        if (archiveName != "studio.zip") {
            throw IOException(
                "Недопустимое имя архива встроенной Studio."
            )
        }

        val sha256 = properties
            .getProperty("archiveSha256")
            ?.trim()
            ?.lowercase()
            ?: throw IOException(
                "В манифесте Studio отсутствует SHA-256 архива."
            )

        if (!sha256.matches(Regex("[a-f0-9]{64}"))) {
            throw IOException(
                "Некорректный SHA-256 архива ScriptFX Studio."
            )
        }

        val executablePath = properties
            .getProperty("executable")
            ?.trim()
            ?: throw IOException(
                "В манифесте Studio не указан исполняемый файл."
            )

        val executableSegments = parseRelativePath(
            executablePath,
            "Путь к EXE в манифесте"
        )

        if (
            !executableSegments.last()
                .equals("ScriptFX Studio.exe", ignoreCase = true)
        ) {
            throw IOException(
                "Манифест должен указывать на ScriptFX Studio.exe."
            )
        }

        return Manifest(
            formatVersion = formatVersion,
            archiveName = archiveName,
            archiveSha256 = sha256,
            executableSegments = executableSegments,
            executablePath = executablePath
        )
    }

    /**
     * Копирует встроенный ZIP во временный файл
     * и одновременно проверяет его SHA-256.
     */
    private fun copyAndVerifyArchive(
        target: Path,
        expectedSha256: String
    ) {
        val input = resourceProvider(ARCHIVE_RESOURCE)
            ?: throw IOException(
                "В JAR мода не найден архив встроенной ScriptFX Studio."
            )

        val digest = MessageDigest.getInstance("SHA-256")

        var totalBytes = 0L

        input.use { source ->
            Files.newOutputStream(
                target,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING
            ).use { output ->

                val buffer = ByteArray(64 * 1024)

                while (true) {
                    val read = source.read(buffer)

                    if (read < 0) break

                    if (read == 0) continue

                    if (read.toLong() > MAX_ARCHIVE_BYTES - totalBytes) {
                        throw IOException(
                            "Архив встроенной Studio превышает допустимый размер."
                        )
                    }

                    totalBytes += read

                    digest.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                }
            }
        }

        if (totalBytes <= 0L) {
            throw IOException(
                "Архив встроенной ScriptFX Studio пуст."
            )
        }

        val actualSha256 = digest.digest().toHexString()

        if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
            throw IOException(
                "Проверка SHA-256 встроенной Studio не пройдена.\n" +
                        "Ожидалось: $expectedSha256\n" +
                        "Получено: $actualSha256"
            )
        }
    }

    /**
     * Безопасно распаковывает ZIP.
     *
     * Проверяет каждый путь, количество записей и общий размер
     * распакованных данных.
     */
    private fun extractArchive(
        archive: Path,
        destination: Path
    ) {
        val root = destination.toAbsolutePath().normalize()

        if (
            Files.isSymbolicLink(root) ||
            !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)
        ) {
            throw IOException(
                "Временная папка установки Studio недоступна."
            )
        }

        var entryCount = 0
        var totalUnpackedBytes = 0L

        Files.newInputStream(archive).use { fileInput ->
            ZipInputStream(fileInput).use { zip ->

                while (true) {
                    val entry = zip.nextEntry ?: break

                    entryCount++

                    if (entryCount > MAX_ARCHIVE_ENTRIES) {
                        throw IOException(
                            "Архив Studio содержит слишком много файлов."
                        )
                    }

                    val relativeSegments = parseArchiveEntryPath(
                        entry.name
                    )

                    val target = relativeSegments.fold(root) {
                            current,
                            segment -> current.resolve(segment)
                    }.normalize()

                    if (!target.startsWith(root) || target == root) {
                        throw IOException(
                            "Обнаружен небезопасный путь внутри архива Studio:\n" +
                                    entry.name
                        )
                    }

                    if (entry.isDirectory || entry.name.endsWith("/")) {
                        ensureRelativeDirectories(
                            root,
                            relativeSegments
                        )
                    } else {
                        val parent = target.parent
                            ?: throw IOException(
                                "Некорректный путь файла в архиве Studio."
                            )

                        ensureRelativeDirectories(
                            root,
                            root.relativize(parent).map {
                                it.toString()
                            }
                        )

                        if (
                            Files.exists(
                                target,
                                LinkOption.NOFOLLOW_LINKS
                            )
                        ) {
                            throw IOException(
                                "Архив Studio содержит повторяющийся путь:\n" +
                                        entry.name
                            )
                        }

                        Files.newOutputStream(
                            target,
                            StandardOpenOption.CREATE_NEW,
                            StandardOpenOption.WRITE
                        ).use { output ->

                            val buffer = ByteArray(64 * 1024)
                            var fileBytes = 0L

                            while (true) {
                                val read = zip.read(buffer)

                                if (read < 0) break
                                if (read == 0) continue

                                val amount = read.toLong()

                                if (
                                    amount > MAX_SINGLE_FILE_BYTES - fileBytes
                                ) {
                                    throw IOException(
                                        "Файл в архиве Studio превышает допустимый размер:\n" +
                                                entry.name
                                    )
                                }

                                if (
                                    amount > MAX_UNPACKED_BYTES -
                                    totalUnpackedBytes
                                ) {
                                    throw IOException(
                                        "Общий размер распаковки Studio превышает допустимый лимит."
                                    )
                                }

                                fileBytes += amount
                                totalUnpackedBytes += amount

                                output.write(buffer, 0, read)
                            }
                        }
                    }

                    zip.closeEntry()
                }
            }
        }

        if (entryCount == 0) {
            throw IOException(
                "Архив встроенной ScriptFX Studio не содержит файлов."
            )
        }
    }

    /**
     * Проверяет относительный путь ZIP-записи.
     *
     * Запрещены:
     * - абсолютные пути;
     * - диски Windows;
     * - обратные слеши;
     * - пустые сегменты;
     * - "." и "..";
     * - управляющие символы.
     */
    private fun parseArchiveEntryPath(
        rawPath: String
    ): List<String> {
        val normalized = rawPath
            .removeSuffix("/")

        return parseRelativePath(
            normalized,
            "Путь ZIP-записи"
        )
    }

    private fun parseRelativePath(
        rawPath: String,
        description: String
    ): List<String> {
        if (
            rawPath.isBlank() ||
            rawPath.length > 4096 ||
            rawPath.startsWith("/") ||
            rawPath.contains('\\') ||
            Regex("^[A-Za-z]:").containsMatchIn(rawPath)
        ) {
            throw IOException(
                "$description содержит недопустимый путь."
            )
        }

        val segments = rawPath.split('/')

        if (
            segments.isEmpty() ||
            segments.any { segment ->
                segment.isBlank() ||
                        segment == "." ||
                        segment == ".." ||
                        segment.contains(':') ||
                        segment.any(Char::isISOControl)
            }
        ) {
            throw IOException(
                "$description содержит небезопасный путь:\n$rawPath"
            )
        }

        return segments
    }

    /**
     * Создаёт относительные директории внутри staging-папки.
     *
     * Уже существующие директории допускаются,
     * символические ссылки и файлы вместо директорий — нет.
     */
    private fun ensureRelativeDirectories(
        root: Path,
        segments: List<String>
    ) {
        var current = root

        for (segment in segments) {
            current = current.resolve(segment)

            if (Files.isSymbolicLink(current)) {
                throw IOException(
                    "Обнаружена символическая ссылка при распаковке Studio:\n$current"
                )
            }

            if (
                Files.exists(
                    current,
                    LinkOption.NOFOLLOW_LINKS
                )
            ) {
                if (
                    !Files.isDirectory(
                        current,
                        LinkOption.NOFOLLOW_LINKS
                    )
                ) {
                    throw IOException(
                        "Путь архива занят файлом вместо директории:\n$current"
                    )
                }
            } else {
                Files.createDirectory(current)
            }
        }
    }

    /**
     * Проверяет путь к EXE внутри установленного приложения.
     *
     * Каждый сегмент проверяется отдельно, чтобы не пройти
     * через символическую ссылку.
     */
    private fun resolveInstalledExecutable(
        installRoot: Path,
        segments: List<String>
    ): File {
        val root = installRoot.toAbsolutePath().normalize()

        if (
            Files.isSymbolicLink(root) ||
            !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)
        ) {
            throw IOException(
                "Папка ScriptFX Studio не является безопасной директорией."
            )
        }

        var current = root

        segments.forEachIndexed { index, segment ->
            current = current.resolve(segment).normalize()

            if (!current.startsWith(root)) {
                throw IOException(
                    "Путь EXE выходит за пределы папки Studio."
                )
            }

            if (Files.isSymbolicLink(current)) {
                throw IOException(
                    "Путь встроенной Studio содержит символическую ссылку:\n$current"
                )
            }

            val isLast = index == segments.lastIndex

            if (isLast) {
                if (
                    !Files.isRegularFile(
                        current,
                        LinkOption.NOFOLLOW_LINKS
                    )
                ) {
                    throw IOException(
                        "Исполняемый файл ScriptFX Studio не найден:\n$current"
                    )
                }
            } else {
                if (
                    !Files.isDirectory(
                        current,
                        LinkOption.NOFOLLOW_LINKS
                    )
                ) {
                    throw IOException(
                        "Папка приложения Studio отсутствует:\n$current"
                    )
                }
            }
        }

        return current.toFile().canonicalFile
    }

    /**
     * Проверяет, совпадает ли установленная версия
     * с версией, встроенной в текущий JAR мода.
     */
    private fun isCurrentInstallation(
        installDirectory: Path,
        manifest: Manifest
    ): Boolean {
        if (
            !Files.exists(
                installDirectory,
                LinkOption.NOFOLLOW_LINKS
            )
        ) {
            return false
        }

        if (Files.isSymbolicLink(installDirectory)) {
            throw IOException(
                "Папка установленной Studio не может быть символической ссылкой."
            )
        }

        if (
            !Files.isDirectory(
                installDirectory,
                LinkOption.NOFOLLOW_LINKS
            )
        ) {
            throw IOException(
                "Путь установленной Studio не является директорией."
            )
        }

        val marker = installDirectory.resolve(MARKER_FILE)

        if (
            !Files.exists(
                marker,
                LinkOption.NOFOLLOW_LINKS
            )
        ) {
            return false
        }

        if (
            Files.isSymbolicLink(marker) ||
            !Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)
        ) {
            throw IOException(
                "Маркер установки Studio имеет небезопасный тип."
            )
        }

        if (Files.size(marker) > MAX_MANIFEST_BYTES) {
            throw IOException(
                "Маркер установки Studio слишком большой."
            )
        }

        val properties = Properties()

        Files.newInputStream(marker).use {
            properties.load(it)
        }

        if (
            properties.getProperty("formatVersion") !=
            manifest.formatVersion.toString()
        ) {
            return false
        }

        if (
            !properties.getProperty("archiveSha256", "")
                .equals(manifest.archiveSha256, ignoreCase = true)
        ) {
            return false
        }

        if (
            properties.getProperty("executable") !=
            manifest.executablePath
        ) {
            return false
        }

        return try {
            resolveInstalledExecutable(
                installDirectory,
                manifest.executableSegments
            )
            true
        } catch (_: IOException) {
            false
        }
    }

    private fun writeInstallationMarker(
        stagingDirectory: Path,
        manifest: Manifest
    ) {
        val marker = stagingDirectory.resolve(MARKER_FILE)

        val content = buildString {
            appendLine("formatVersion=${manifest.formatVersion}")
            appendLine("archiveSha256=${manifest.archiveSha256}")
            appendLine("executable=${manifest.executablePath}")
        }

        Files.writeString(
            marker,
            content,
            StandardCharsets.UTF_8,
            StandardOpenOption.CREATE_NEW,
            StandardOpenOption.WRITE
        )
    }

    /**
     * Безопасно заменяет старую директорию новой.
     *
     * При ошибке перемещения новой версии старая версия
     * возвращается на прежнее место.
     */
    private fun replaceInstallation(
        stagingDirectory: Path,
        installDirectory: Path,
        parentDirectory: Path
    ) {
        val backupDirectory = parentDirectory.resolve(
            ".scriptfx-studio-backup-${UUID.randomUUID()}"
        )

        var backupCreated = false

        if (
            Files.exists(
                installDirectory,
                LinkOption.NOFOLLOW_LINKS
            )
        ) {
            if (Files.isSymbolicLink(installDirectory)) {
                throw IOException(
                    "Нельзя заменять символическую ссылку вместо Studio."
                )
            }

            if (
                !Files.isDirectory(
                    installDirectory,
                    LinkOption.NOFOLLOW_LINKS
                )
            ) {
                throw IOException(
                    "Существующая папка Studio имеет неверный тип."
                )
            }

            moveDirectory(
                installDirectory,
                backupDirectory
            )

            backupCreated = true
        }

        try {
            moveDirectory(
                stagingDirectory,
                installDirectory
            )
        } catch (error: Exception) {
            if (
                backupCreated &&
                Files.exists(
                    backupDirectory,
                    LinkOption.NOFOLLOW_LINKS
                ) &&
                !Files.exists(
                    installDirectory,
                    LinkOption.NOFOLLOW_LINKS
                )
            ) {
                runCatching {
                    moveDirectory(
                        backupDirectory,
                        installDirectory
                    )
                }
            }

            throw IOException(
                "Не удалось установить новую версию ScriptFX Studio.",
                error
            )
        }

        if (backupCreated) {
            runCatching {
                deleteRecursively(backupDirectory)
            }
        }
    }

    private fun moveDirectory(
        source: Path,
        target: Path
    ) {
        try {
            Files.move(
                source,
                target,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                source,
                target
            )
        }
    }

    /**
     * Создаёт безопасную дочернюю директорию.
     */
    private fun ensureChildDirectory(
        parent: Path,
        childName: String
    ): Path {
        if (
            childName.isBlank() ||
            childName.contains('/') ||
            childName.contains('\\') ||
            childName == "." ||
            childName == ".."
        ) {
            throw IOException(
                "Недопустимое имя директории."
            )
        }

        if (
            Files.isSymbolicLink(parent) ||
            !Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)
        ) {
            throw IOException(
                "Родительская директория недоступна:\n$parent"
            )
        }

        val target = parent.resolve(childName)

        if (Files.isSymbolicLink(target)) {
            throw IOException(
                "Директория не может быть символической ссылкой:\n$target"
            )
        }

        if (
            Files.exists(
                target,
                LinkOption.NOFOLLOW_LINKS
            )
        ) {
            if (
                !Files.isDirectory(
                    target,
                    LinkOption.NOFOLLOW_LINKS
                )
            ) {
                throw IOException(
                    "Путь занят файлом вместо директории:\n$target"
                )
            }
        } else {
            Files.createDirectory(target)
        }

        return target
    }

    private fun readLimited(
        input: InputStream,
        limit: Long,
        description: String
    ): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        var total = 0L

        while (true) {
            val read = input.read(buffer)

            if (read < 0) break
            if (read == 0) continue

            if (read.toLong() > limit - total) {
                throw IOException(
                    "$description превышает допустимый размер."
                )
            }

            total += read
            output.write(buffer, 0, read)
        }

        return output.toByteArray()
    }

    /**
     * Удаляет дерево файлов без перехода по символическим ссылкам.
     */
    private fun deleteRecursively(
        root: Path
    ) {
        if (
            !Files.exists(
                root,
                LinkOption.NOFOLLOW_LINKS
            )
        ) {
            return
        }

        Files.walkFileTree(
            root,
            object : SimpleFileVisitor<Path>() {

                override fun visitFile(
                    file: Path,
                    attrs: BasicFileAttributes
                ): FileVisitResult {
                    Files.deleteIfExists(file)
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(
                    directory: Path,
                    error: IOException?
                ): FileVisitResult {
                    if (error != null) {
                        throw error
                    }

                    Files.deleteIfExists(directory)
                    return FileVisitResult.CONTINUE
                }
            }
        )
    }

    private fun ByteArray.toHexString(): String =
        joinToString("") {
            "%02x".format(it.toInt() and 0xff)
        }
}
