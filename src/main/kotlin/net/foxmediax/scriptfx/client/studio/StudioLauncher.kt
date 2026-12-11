
package net.foxmediax.scriptfx.client.studio

import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Properties
import java.util.UUID

object StudioLaunchProtocol {
    const val ARGUMENT = "--scriptfx-context"
    const val PROTOCOL = "scriptfx-studio-launch"
    const val VERSION = 1

    const val MAX_CONTEXT_BYTES = 64 * 1024

    val ALLOWED_WORKSPACES = setOf(
        "SCENARIOS",
        "NPC",
        "NPC_SCENES",
        "QUESTS",
        "TRIGGERS",
        "CUTSCENES",
        "HUD",
        "PARTICLES",
        "SETTINGS",
        "VERSIONS"
    )
}

data class StudioLaunchRequest(
    val minecraftRoot: File,
    val projectId: String,
    val projectName: String? = null,
    val requestedWorkspace: String = "SCENARIOS",
    val modVersion: String? = null,
    val gameVersion: String? = null,
    val studioVersion: String? = null
)

data class StudioLaunchResult(
    val executable: File,
    val contextFile: File
)

fun interface StudioProcessStarter {
    fun start(
        executable: File,
        contextFile: File
    )
}

/**
 * Ищет установленную ScriptFX Studio.
 *
 * Приоритет:
 * 1. JVM-параметр scriptfx.studio.executable.
 * 2. Переменная SCRIPTFX_STUDIO_EXE.
 * 3. config/scriptfx/studio-launcher.properties.
 * 4. Папка Studio внутри папки Minecraft.
 * 5. Стандартные папки установки Windows.
 */
class StudioExecutableResolver(
    private val systemPropertyProvider: (String) -> String? = {
        System.getProperty(it)
    },
    private val environmentVariableProvider: (String) -> String? = {
        System.getenv(it)
    },
    private val localAppDataProvider: () -> File? = {
        System.getenv("LOCALAPPDATA")?.let(::File)
    },
    private val programFilesProvider: () -> List<File> = {
        listOf(
            "ProgramW6432",
            "ProgramFiles",
            "ProgramFiles(x86)"
        )
            .mapNotNull { name -> System.getenv(name) }
            .distinct()
            .map(::File)
    }
) {

    companion object {
        const val EXECUTABLE_NAME = "ScriptFX Studio.exe"
        const val CONFIG_FILE = "config/scriptfx/studio-launcher.properties"
    }

    fun resolve(minecraftRoot: File): File {
        val root = minecraftRoot.canonicalFile

        if (!root.isDirectory) {
            throw IOException(
                "Папка Minecraft не найдена: ${root.absolutePath}"
            )
        }

        systemPropertyProvider("scriptfx.studio.executable")
            ?.takeIf { it.isNotBlank() }
            ?.let {
                return resolveExplicit(it, root, "JVM-параметр")
            }

        environmentVariableProvider("SCRIPTFX_STUDIO_EXE")
            ?.takeIf { it.isNotBlank() }
            ?.let {
                return resolveExplicit(it, root, "переменная окружения")
            }

        readConfiguredExecutable(root)
            ?.let {
                return resolveExplicit(it, root, CONFIG_FILE)
            }

        val candidates = buildList {
            add(
                File(
                    root,
                    "config/scriptfx/studio/$EXECUTABLE_NAME"
                )
            )

            add(
                File(
                    root,
                    "config/scriptfx/studio/ScriptFX Studio/$EXECUTABLE_NAME"
                )
            )

            add(
                File(
                    root,
                    "config/scriptfx/ScriptFX Studio/$EXECUTABLE_NAME"
                )
            )

            add(
                File(
                    root,
                    "ScriptFX Studio/$EXECUTABLE_NAME"
                )
            )

            localAppDataProvider()?.let { localAppData ->
                add(
                    File(
                        localAppData,
                        "Programs/ScriptFX Studio/$EXECUTABLE_NAME"
                    )
                )

                add(
                    File(
                        localAppData,
                        "ScriptFX Studio/$EXECUTABLE_NAME"
                    )
                )
            }

            programFilesProvider().forEach { programFiles ->
                add(
                    File(
                        programFiles,
                        "ScriptFX Studio/$EXECUTABLE_NAME"
                    )
                )
            }
        }

        candidates
            .distinctBy { it.absolutePath.lowercase() }
            .forEach { candidate ->
                findExecutable(candidate)?.let {
                    return it
                }
            }

        val expected = File(
            root,
            "config/scriptfx/studio/$EXECUTABLE_NAME"
        )

        throw IOException(
            buildString {
                appendLine("Не удалось найти ScriptFX Studio.")
                appendLine()
                appendLine("Установи Studio через MSI или помести")
                appendLine("дистрибутив приложения в папку:")
                appendLine(expected.parentFile.absolutePath)
                appendLine()
                appendLine("Ожидаемый исполняемый файл:")
                appendLine(expected.absolutePath)
                appendLine()
                appendLine("Также можно указать путь вручную в файле:")
                appendLine(File(root, CONFIG_FILE).absolutePath)
                appendLine()
                appendLine("Параметр настройки: executable=полный_путь_к_exe")
            }
        )
    }

    private fun readConfiguredExecutable(
        minecraftRoot: File
    ): String? {
        val file = File(minecraftRoot, CONFIG_FILE)
        val path = file.toPath()

        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            return null
        }

        if (Files.isSymbolicLink(path)) {
            throw IOException(
                "Файл настроек запуска Studio не должен быть символической ссылкой."
            )
        }

        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw IOException(
                "Файл настроек запуска Studio имеет неверный тип."
            )
        }

        if (Files.size(path) > 16 * 1024) {
            throw IOException(
                "Файл настроек запуска Studio слишком большой."
            )
        }

        val properties = Properties()

        Files.newBufferedReader(
            path,
            StandardCharsets.UTF_8
        ).use {
            properties.load(it)
        }

        return properties
            .getProperty("executable")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    private fun resolveExplicit(
        rawPath: String,
        minecraftRoot: File,
        source: String
    ): File {
        val supplied = File(rawPath)

        val candidate = if (supplied.isAbsolute) {
            supplied
        } else {
            File(minecraftRoot, rawPath)
        }

        return findExecutable(candidate)
            ?: throw IOException(
                "В $source указан неверный путь к ScriptFX Studio:\n" +
                        candidate.absolutePath
            )
    }

    private fun findExecutable(
        candidate: File
    ): File? {
        val path = candidate.toPath()

        if (Files.isSymbolicLink(path)) {
            return null
        }

        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            return null
        }

        if (!candidate.name.endsWith(".exe", ignoreCase = true)) {
            return null
        }

        return candidate.canonicalFile
    }
}

/**
 * Создаёт одноразовый JSON-контекст для Studio.
 *
 * Контекст передаётся через:
 * --scriptfx-context <absolute-path>
 */
class StudioLaunchContextWriter(
    private val clock: () -> Long = System::currentTimeMillis,
    private val requestIdFactory: () -> String = {
        UUID.randomUUID().toString()
    }
) {

    fun write(
        request: StudioLaunchRequest
    ): File {
        val minecraftRoot = request.minecraftRoot.canonicalFile

        validateRequest(request, minecraftRoot)

        val contextDirectory = prepareContextDirectory(minecraftRoot)

        val requestId = requestIdFactory()

        if (
            requestId.isBlank() ||
            requestId.length > 128 ||
            !requestId.matches(Regex("[A-Za-z0-9._-]+"))
        ) {
            throw IOException(
                "Некорректный идентификатор запроса запуска Studio."
            )
        }

        val timestamp = clock()

        if (timestamp <= 0L) {
            throw IOException(
                "Некорректное время создания контекста запуска Studio."
            )
        }

        val content = encodeContext(
            request = request,
            minecraftRoot = minecraftRoot,
            requestId = requestId,
            timestamp = timestamp
        )

        val bytes = content.toByteArray(StandardCharsets.UTF_8)

        if (bytes.size > StudioLaunchProtocol.MAX_CONTEXT_BYTES) {
            throw IOException(
                "Контекст запуска Studio превышает допустимый размер."
            )
        }

        val target = File(
            contextDirectory,
            "context-$requestId.json"
        ).toPath()

        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw IOException(
                "Файл контекста с таким идентификатором уже существует."
            )
        }

        val temporary = Files.createTempFile(
            contextDirectory.toPath(),
            ".scriptfx-context-",
            ".tmp"
        )

        try {
            Files.write(
                temporary,
                bytes,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING
            )

            try {
                Files.move(
                    temporary,
                    target,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, target)
            }
        } finally {
            Files.deleteIfExists(temporary)
        }

        return target.toFile()
    }

    private fun validateRequest(
        request: StudioLaunchRequest,
        minecraftRoot: File
    ) {
        if (!minecraftRoot.isAbsolute || !minecraftRoot.isDirectory) {
            throw IOException(
                "Папка Minecraft недоступна: ${minecraftRoot.absolutePath}"
            )
        }

        val projectId = request.projectId

        if (
            projectId.isBlank() ||
            projectId.length > 128 ||
            projectId != projectId.trim() ||
            projectId == "." ||
            projectId == ".." ||
            projectId.any {
                it == '/' ||
                        it == '\\' ||
                        it == ':' ||
                        it.isISOControl()
            }
        ) {
            throw IOException(
                "Некорректный идентификатор проекта: $projectId"
            )
        }

        request.projectName?.let {
            if (
                it.isBlank() ||
                it.length > 128 ||
                it.any(Char::isISOControl)
            ) {
                throw IOException(
                    "Некорректное название проекта."
                )
            }
        }

        if (
            request.requestedWorkspace !in
            StudioLaunchProtocol.ALLOWED_WORKSPACES
        ) {
            throw IOException(
                "Неизвестная рабочая область Studio: " +
                        request.requestedWorkspace
            )
        }

        validateVersion("modVersion", request.modVersion)
        validateVersion("gameVersion", request.gameVersion)
        validateVersion("studioVersion", request.studioVersion)
    }

    private fun validateVersion(
        field: String,
        value: String?
    ) {
        if (value == null) return

        if (
            value.isBlank() ||
            value.length > 64 ||
            value.any(Char::isISOControl)
        ) {
            throw IOException(
                "Некорректное значение $field."
            )
        }
    }

    private fun prepareContextDirectory(
        minecraftRoot: File
    ): File {
        val directories = listOf(
            File(minecraftRoot, "config"),
            File(minecraftRoot, "config/scriptfx"),
            File(minecraftRoot, "config/scriptfx/launch-contexts")
        )

        for (directory in directories) {
            val path = directory.toPath()

            if (Files.isSymbolicLink(path)) {
                throw IOException(
                    "Папка контекста запуска не должна быть символической ссылкой:\n" +
                            directory.absolutePath
                )
            }

            if (
                directory.exists() &&
                !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
            ) {
                throw IOException(
                    "Путь контекста запуска занят не директорией:\n" +
                            directory.absolutePath
                )
            }

            if (
                !directory.exists() &&
                !directory.mkdir() &&
                !directory.isDirectory
            ) {
                throw IOException(
                    "Не удалось создать папку контекста запуска:\n" +
                            directory.absolutePath
                )
            }
        }

        val contextDirectory = directories.last().canonicalFile
        val root = minecraftRoot.canonicalFile

        if (!contextDirectory.toPath().startsWith(root.toPath())) {
            throw IOException(
                "Папка контекста запуска выходит за пределы Minecraft."
            )
        }

        return contextDirectory
    }

    private fun encodeContext(
        request: StudioLaunchRequest,
        minecraftRoot: File,
        requestId: String,
        timestamp: Long
    ): String = buildString {
        appendLine("{")
        appendLine("  \"minecraftRoot\": ${jsonString(minecraftRoot.absolutePath)},")
        appendLine("  \"protocol\": ${jsonString(StudioLaunchProtocol.PROTOCOL)},")
        appendLine("  \"protocolVersion\": ${StudioLaunchProtocol.VERSION},")
        appendLine("  \"requestId\": ${jsonString(requestId)},")
        appendLine("  \"source\": \"minecraft\",")
        appendLine("  \"projectId\": ${jsonNullable(request.projectId)},")
        appendLine("  \"projectName\": ${jsonNullable(request.projectName)},")
        appendLine("  \"requestedWorkspace\": ${jsonString(request.requestedWorkspace)},")
        appendLine("  \"modVersion\": ${jsonNullable(request.modVersion)},")
        appendLine("  \"studioVersion\": ${jsonNullable(request.studioVersion)},")
        appendLine("  \"gameVersion\": ${jsonNullable(request.gameVersion)},")
        appendLine("  \"createdAtEpochMillis\": $timestamp")
        appendLine("}")
    }

    private fun jsonNullable(value: String?): String =
        value?.let(::jsonString) ?: "null"

    private fun jsonString(value: String): String = buildString {
        append('"')

        for (character in value) {
            when (character) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")

                else -> {
                    if (character.code < 0x20) {
                        append("\\u")
                        append(
                            character.code
                                .toString(16)
                                .padStart(4, '0')
                        )
                    } else {
                        append(character)
                    }
                }
            }
        }

        append('"')
    }
}

/**
 * Запускает собранную Windows-версию ScriptFX Studio.
 */
class StudioLauncher(
    private val executableResolver: StudioExecutableResolver =
        StudioExecutableResolver(),

    private val contextWriter: StudioLaunchContextWriter =
        StudioLaunchContextWriter(),

    private val processStarter: StudioProcessStarter =
        StudioProcessStarter { executable, contextFile ->

            ProcessBuilder(
                executable.absolutePath,
                StudioLaunchProtocol.ARGUMENT,
                contextFile.absolutePath
            )
                .directory(executable.parentFile)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start()

            Unit
        }
) {

    fun launch(
        request: StudioLaunchRequest
    ): StudioLaunchResult {
        val executable = executableResolver.resolve(
            request.minecraftRoot
        )

        val contextFile = contextWriter.write(request)

        try {
            processStarter.start(
                executable,
                contextFile
            )
        } catch (error: Exception) {
            runCatching {
                Files.deleteIfExists(contextFile.toPath())
            }

            throw IOException(
                "Не удалось запустить ScriptFX Studio:\n" +
                        executable.absolutePath,
                error
            )
        }

        return StudioLaunchResult(
            executable = executable,
            contextFile = contextFile
        )
    }
}
