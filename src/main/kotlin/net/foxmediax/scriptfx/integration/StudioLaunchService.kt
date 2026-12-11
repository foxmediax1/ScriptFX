
package net.foxmediax.scriptfx.integration

import com.google.gson.GsonBuilder
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.foxmediax.scriptfx.ScriptFX
import net.foxmediax.scriptfx.client.studio.BundledStudioInstaller
import net.foxmediax.scriptfx.client.studio.StudioExecutableResolver
import net.foxmediax.scriptfx.client.studio.StudioLaunchContextWriter
import net.foxmediax.scriptfx.client.studio.StudioLaunchProtocol
import net.foxmediax.scriptfx.client.studio.StudioLaunchRequest
import net.foxmediax.scriptfx.client.studio.StudioLauncher
import net.foxmediax.scriptfx.client.studio.StudioProcessStarter
import net.foxmediax.scriptfx.config.ScriptFXConfig
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

object StudioLaunchService {

    private const val PROTOCOL_ID = "scriptfx-studio-launch"
    private const val PROTOCOL_VERSION = 1

    private const val CONTEXT_ARGUMENT =
        StudioLaunchProtocol.ARGUMENT

    private const val REQUESTED_WORKSPACE = "SCENARIOS"

    private val launching = AtomicBoolean(false)

    private val gson = GsonBuilder()
        .disableHtmlEscaping()
        .setPrettyPrinting()
        .create()

    private val bundledStudioInstaller by lazy {
        BundledStudioInstaller()
    }

    private data class LaunchContext(
        val minecraftRoot: String,
        val protocol: String,
        val protocolVersion: Int,
        val requestId: String,
        val source: String,
        val projectId: String,
        val projectName: String,
        val requestedWorkspace: String,
        val modVersion: String?,
        val studioVersion: String?,
        val gameVersion: String?,
        val createdAtEpochMillis: Long
    )

    /**
     * Запускает Studio с выбранным игровым проектом.
     *
     * Windows:
     * 1. Устанавливает встроенную Studio при необходимости.
     * 2. Проверяет целостность установленной версии.
     * 3. Создаёт контекст запуска.
     * 4. Запускает отдельный процесс Studio.
     *
     * Другие платформы сохраняют прежний внешний механизм запуска.
     */
    fun launch(
        projectDirectory: File,
        onComplete: (Result<Unit>) -> Unit
    ) {
        launchAsync(
            action = {
                launchInternal(projectDirectory)
            },
            onComplete = onComplete
        )
    }

    /**
     * Запускает Studio без выбранного игрового проекта.
     *
     * На Windows также используется встроенная версия Studio.
     * В этом режиме контекст проекта не передаётся.
     */
    fun launchStandalone(
        onComplete: (Result<Unit>) -> Unit
    ) {
        launchAsync(
            action = {
                launchStandaloneInternal()
            },
            onComplete = onComplete
        )
    }

    /**
     * Не позволяет одновременно запустить несколько экземпляров
     * процесса установки или запуска Studio из Runtime.
     */
    private fun launchAsync(
        action: () -> Unit,
        onComplete: (Result<Unit>) -> Unit
    ) {
        if (!launching.compareAndSet(false, true)) {
            Minecraft.getInstance().execute {
                onComplete(
                    Result.failure(
                        IllegalStateException(
                            "ScriptFX Studio уже запускается."
                        )
                    )
                )
            }
            return
        }

        val worker = Thread(
            {
                val result = runCatching(action)

                Minecraft.getInstance().execute {
                    launching.set(false)
                    onComplete(result)
                }
            },
            "ScriptFX-Studio-Launcher"
        )

        worker.isDaemon = true

        try {
            worker.start()
        } catch (error: Throwable) {
            launching.set(false)

            Minecraft.getInstance().execute {
                onComplete(Result.failure(error))
            }
        }
    }

    /**
     * Запускает Studio с выбранным проектом Minecraft.
     */
    private fun launchInternal(
        projectDirectory: File
    ) {
        val loader = FabricLoader.getInstance()

        val gameRoot = loader.gameDir
            .toFile()
            .canonicalFile

        /*
         * Сначала проверяем выбранный игровой проект.
         */
        val projectsPath = loader.configDir
            .resolve("scriptfx")
            .resolve("projects")

        if (Files.isSymbolicLink(projectsPath)) {
            throw IOException(
                "Папка игровых проектов не может быть символической ссылкой."
            )
        }

        if (
            !Files.isDirectory(
                projectsPath,
                LinkOption.NOFOLLOW_LINKS
            )
        ) {
            throw IOException(
                "Папка игровых проектов не найдена:\n$projectsPath"
            )
        }

        val canonicalProjectsRoot =
            projectsPath.toFile().canonicalFile

        val selectedPath = projectDirectory
            .toPath()
            .toAbsolutePath()
            .normalize()

        if (Files.isSymbolicLink(selectedPath)) {
            throw IOException(
                "Игровой проект не может быть символической ссылкой."
            )
        }

        if (
            !Files.isDirectory(
                selectedPath,
                LinkOption.NOFOLLOW_LINKS
            )
        ) {
            throw IOException(
                "Выбранная папка проекта недоступна:\n$selectedPath"
            )
        }

        val canonicalProject =
            selectedPath.toFile().canonicalFile

        if (
            canonicalProject.parentFile !=
            canonicalProjectsRoot
        ) {
            throw IOException(
                "Выбранный проект находится за пределами папки projects."
            )
        }

        val projectId = canonicalProject.name

        validateProjectId(projectId)

        val modVersion = loader
            .getModContainer(ScriptFX.MOD_ID)
            .map {
                it.metadata.version.friendlyString
            }
            .orElse(null)

        /*
         * WINDOWS: используем Studio, встроенную в JAR мода.
         *
         * Внешний путь из scriptfx.json и переменные окружения
         * для Windows больше не нужны.
         */
        if (isWindows()) {
            val executable = installBundledStudio(gameRoot)

            launchWithStudioLauncher(
                executable = executable,
                gameRoot = gameRoot,
                projectId = projectId,
                modVersion = modVersion
            )

            return
        }

        /*
         * Другие платформы:
         * сохраняем прежний внешний механизм запуска.
         */
        val executable = resolveExecutable(gameRoot)

        val context = LaunchContext(
            minecraftRoot = gameRoot.absolutePath,
            protocol = PROTOCOL_ID,
            protocolVersion = PROTOCOL_VERSION,
            requestId = UUID.randomUUID().toString(),
            source = "minecraft",
            projectId = projectId,
            projectName = projectId,
            requestedWorkspace = REQUESTED_WORKSPACE,
            modVersion = modVersion,
            studioVersion = null,
            gameVersion = null,
            createdAtEpochMillis = System.currentTimeMillis()
        )

        val scriptfxDirectory =
            loader.configDir.resolve("scriptfx")

        ensureSafeDirectory(scriptfxDirectory)

        val contextDirectory =
            scriptfxDirectory.resolve("launch-contexts")

        ensureSafeDirectory(contextDirectory)

        val contextFile = contextDirectory.resolve(
            "context-${context.requestId}.json"
        )

        Files.writeString(
            contextFile,
            gson.toJson(context),
            StandardCharsets.UTF_8,
            StandardOpenOption.CREATE_NEW,
            StandardOpenOption.WRITE
        )

        try {
            startProcess(
                executable = executable,
                gameRoot = gameRoot,
                arguments = listOf(
                    CONTEXT_ARGUMENT,
                    contextFile.toAbsolutePath().toString()
                )
            )
        } catch (error: Throwable) {
            runCatching {
                Files.deleteIfExists(contextFile)
            }

            if (error is IOException) {
                throw error
            }

            throw IOException(
                "Не удалось запустить ScriptFX Studio.",
                error
            )
        }
    }

    /**
     * Устанавливает встроенную Studio и возвращает её EXE.
     *
     * Если установленная версия совпадает с версией внутри JAR,
     * установщик просто возвращает существующий EXE.
     *
     * При обновлении мода с новой Studio установщик заменяет
     * предыдущую версию после проверки архива.
     */
    private fun installBundledStudio(
        gameRoot: File
    ): File {
        if (!isWindows()) {
            throw IOException(
                "Встроенная ScriptFX Studio пока предназначена для Windows."
            )
        }

        return bundledStudioInstaller.install(gameRoot)
    }

    /**
     * Запускает установленную встроенную Studio
     * через протестированный StudioLauncher.
     *
     * Резолвер получает точный путь к EXE, который вернул
     * BundledStudioInstaller.
     *
     * Контекст передаётся через --scriptfx-context.
     */
    private fun launchWithStudioLauncher(
        executable: File,
        gameRoot: File,
        projectId: String,
        modVersion: String?
    ) {
        val launcher = StudioLauncher(
            executableResolver = StudioExecutableResolver(
                systemPropertyProvider = { property ->
                    if (
                        property ==
                        "scriptfx.studio.executable"
                    ) {
                        executable.absolutePath
                    } else {
                        null
                    }
                }
            ),

            contextWriter = StudioLaunchContextWriter(),

            processStarter = StudioProcessStarter {
                    resolvedExecutable,
                    contextFile ->

                startProcess(
                    executable = resolvedExecutable,
                    gameRoot = gameRoot,
                    arguments = listOf(
                        StudioLaunchProtocol.ARGUMENT,
                        contextFile.absolutePath
                    )
                )
            }
        )

        launcher.launch(
            StudioLaunchRequest(
                minecraftRoot = gameRoot,
                projectId = projectId,
                projectName = projectId,
                requestedWorkspace = REQUESTED_WORKSPACE,
                modVersion = modVersion
            )
        )
    }

    /**
     * Запускает Studio без передачи проекта.
     */
    private fun launchStandaloneInternal() {
        val loader = FabricLoader.getInstance()

        val gameRoot = loader.gameDir
            .toFile()
            .canonicalFile

        val executable = if (isWindows()) {
            installBundledStudio(gameRoot)
        } else {
            resolveExecutable(gameRoot)
        }

        startProcess(
            executable = executable,
            gameRoot = gameRoot,
            arguments = emptyList()
        )
    }

    /**
     * Общий запуск процесса.
     *
     * Журнал:
     * config/scriptfx/logs/studio-launch.log
     */
    private fun startProcess(
        executable: File,
        gameRoot: File,
        arguments: List<String>
    ) {
        val loader = FabricLoader.getInstance()

        val scriptfxDirectory =
            loader.configDir.resolve("scriptfx")

        ensureSafeDirectory(scriptfxDirectory)

        val logsDirectory =
            scriptfxDirectory.resolve("logs")

        ensureSafeDirectory(logsDirectory)

        val logFile =
            logsDirectory.resolve("studio-launch.log")

        if (Files.isSymbolicLink(logFile)) {
            throw IOException(
                "Файл журнала запуска не может быть символической ссылкой."
            )
        }

        val command = buildCommand(
            executable = executable,
            arguments = arguments
        )

        val processBuilder =
            ProcessBuilder(*command.toTypedArray()).apply {
                directory(gameRoot)
                redirectErrorStream(true)
                redirectOutput(
                    ProcessBuilder.Redirect.appendTo(logFile.toFile())
                )
            }

        processBuilder.start()
    }

    /**
     * Внешний поиск приложения.
     *
     * Используется для платформ, для которых пока нет
     * отдельной встроенной сборки Studio.
     */
    private fun resolveExecutable(
        gameRoot: File
    ): File {
        val configuredPath = ScriptFXConfig.studioExecutablePath
            ?.trim()
            ?.takeIf {
                it.isNotEmpty()
            }

        if (configuredPath != null) {
            return validateExecutable(File(configuredPath))
        }

        val environmentPath =
            System.getenv("SCRIPTFX_STUDIO_EXECUTABLE")
                ?.trim()
                ?.takeIf {
                    it.isNotEmpty()
                }

        if (environmentPath != null) {
            return validateExecutable(File(environmentPath))
        }

        val executable = candidateExecutables(gameRoot)
            .firstOrNull { candidate ->
                runCatching {
                    validateExecutable(candidate)
                }.isSuccess
            }

        return executable?.let(::validateExecutable)
            ?: throw IOException(
                "Не удалось найти внешнюю ScriptFX Studio.\n" +
                        "Укажи абсолютный путь в config/scriptfx.json " +
                        "в поле studioExecutablePath или задай переменную " +
                        "среды SCRIPTFX_STUDIO_EXECUTABLE."
            )
    }

    private fun candidateExecutables(
        gameRoot: File
    ): List<File> {
        val os = System.getProperty("os.name", "")
            .lowercase()

        val home = System.getProperty("user.home")
            ?.let(::File)

        val windows = os.contains("win")
        val mac = os.contains("mac") || os.contains("darwin")

        val localAppData =
            System.getenv("LOCALAPPDATA")?.let(::File)

        val programFiles =
            System.getenv("ProgramFiles")?.let(::File)

        val programFilesX86 =
            System.getenv("ProgramFiles(x86)")?.let(::File)

        return buildList {
            if (windows) {
                add(
                    File(
                        gameRoot,
                        "ScriptFX Studio/ScriptFX Studio.exe"
                    )
                )

                add(
                    File(
                        gameRoot,
                        "tools/ScriptFX Studio/ScriptFX Studio.exe"
                    )
                )

                localAppData?.let {
                    add(
                        File(
                            it,
                            "Programs/ScriptFX Studio/ScriptFX Studio.exe"
                        )
                    )

                    add(
                        File(
                            it,
                            "ScriptFX Studio/ScriptFX Studio.exe"
                        )
                    )
                }

                programFiles?.let {
                    add(
                        File(
                            it,
                            "ScriptFX Studio/ScriptFX Studio.exe"
                        )
                    )
                }

                programFilesX86?.let {
                    add(
                        File(
                            it,
                            "ScriptFX Studio/ScriptFX Studio.exe"
                        )
                    )
                }
            } else if (mac) {
                add(
                    File(
                        "/Applications/ScriptFX Studio.app/Contents/MacOS/ScriptFX Studio"
                    )
                )

                home?.let {
                    add(
                        File(
                            it,
                            "Applications/ScriptFX Studio.app/Contents/MacOS/ScriptFX Studio"
                        )
                    )
                }
            } else {
                add(File("/usr/bin/scriptfx-studio"))
                add(File("/usr/local/bin/scriptfx-studio"))

                home?.let {
                    add(
                        File(
                            it,
                            ".local/bin/scriptfx-studio"
                        )
                    )

                    add(
                        File(
                            it,
                            "Applications/ScriptFX Studio.AppImage"
                        )
                    )
                }
            }
        }
    }

    private fun validateExecutable(
        candidate: File
    ): File {
        if (!candidate.isAbsolute) {
            throw IOException(
                "Путь к ScriptFX Studio должен быть абсолютным:\n" +
                        candidate.path
            )
        }

        val path = candidate.toPath().normalize()

        if (Files.isSymbolicLink(path)) {
            throw IOException(
                "Исполняемый файл Studio не может быть символической ссылкой."
            )
        }

        if (
            !Files.isRegularFile(
                path,
                LinkOption.NOFOLLOW_LINKS
            )
        ) {
            throw IOException(
                "Исполняемый файл ScriptFX Studio не найден:\n" +
                        candidate.absolutePath
            )
        }

        if (!Files.isReadable(path)) {
            throw IOException(
                "Нет доступа на чтение исполняемого файла Studio:\n" +
                        candidate.absolutePath
            )
        }

        val extension = candidate.extension.lowercase()
        val windows = isWindows()

        if (extension == "jar") {
            return candidate.canonicalFile
        }

        if (windows && extension != "exe") {
            throw IOException(
                "В Windows поддерживаются исполняемые файлы .exe и приложения .jar."
            )
        }

        if (!windows && !Files.isExecutable(path)) {
            throw IOException(
                "Файл Studio не имеет права на выполнение:\n" +
                        candidate.absolutePath
            )
        }

        return candidate.canonicalFile
    }

    private fun buildCommand(
        executable: File,
        arguments: List<String>
    ): List<String> {
        val prefix = if (
            executable.extension.equals(
                "jar",
                ignoreCase = true
            )
        ) {
            listOf(
                resolveJavaExecutable().absolutePath,
                "-jar",
                executable.absolutePath
            )
        } else {
            listOf(executable.absolutePath)
        }

        return prefix + arguments
    }

    private fun resolveJavaExecutable(): File {
        val javaBin = File(
            System.getProperty("java.home"),
            "bin"
        )

        val windows = isWindows()

        val names = if (windows) {
            listOf("javaw.exe", "java.exe")
        } else {
            listOf("java")
        }

        return names
            .map {
                File(javaBin, it)
            }
            .firstOrNull {
                it.isFile &&
                        it.canRead() &&
                        (windows || it.canExecute())
            }
            ?: throw IOException(
                "Не удалось найти Java для запуска ScriptFX Studio из JAR."
            )
    }

    private fun ensureSafeDirectory(
        path: Path
    ) {
        if (
            Files.exists(
                path,
                LinkOption.NOFOLLOW_LINKS
            ) &&
            Files.isSymbolicLink(path)
        ) {
            throw IOException(
                "Папка не может быть символической ссылкой:\n$path"
            )
        }

        Files.createDirectories(path)

        if (
            Files.isSymbolicLink(path) ||
            !Files.isDirectory(
                path,
                LinkOption.NOFOLLOW_LINKS
            )
        ) {
            throw IOException(
                "Не удалось безопасно подготовить папку:\n$path"
            )
        }
    }

    private fun validateProjectId(
        projectId: String
    ) {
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
    }

    private fun isWindows(): Boolean =
        System.getProperty("os.name", "")
            .contains("win", ignoreCase = true)
}
