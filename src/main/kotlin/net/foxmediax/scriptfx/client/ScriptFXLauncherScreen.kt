
package net.foxmediax.scriptfx.client

import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import net.minecraft.server.permissions.Permissions
import net.foxmediax.scriptfx.integration.StudioLaunchService
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * Минимальная runtime-панель ScriptFX.
 *
 * Редактирование сценариев, NPC, квестов, HUD и остальных ресурсов
 * выполняется во внешнем ScriptFX Studio.
 *
 * Внутриигровая панель оставляет только:
 * - выбор проекта;
 * - выбор сценария;
 * - запуск и остановку сценариев;
 * - перезагрузку сценариев;
 * - открытие отдельной Studio;
 * - синхронизацию выбранного проекта с сервером.
 */
class ScriptFXLauncherScreen :
    Screen(Component.literal("ScriptFX Runtime")) {

    private val projectsRoot = FabricLoader.getInstance()
        .configDir
        .resolve("scriptfx")
        .resolve("projects")

    private var projects: List<File> = emptyList()
    private var scripts: List<File> = emptyList()

    private var projectIndex = -1
    private var scriptIndex = -1

    private var status = "Выбери проект и сценарий."
    private var statusColor = COLOR_MUTED

    private var launchingStudio = false
    private var syncingProject = false

    private lateinit var projectPreviousButton: Button
    private lateinit var projectNextButton: Button
    private lateinit var scriptPreviousButton: Button
    private lateinit var scriptNextButton: Button

    private lateinit var startButton: Button
    private lateinit var stopButton: Button
    private lateinit var stopAllButton: Button
    private lateinit var reloadButton: Button
    private lateinit var openStudioButton: Button
    private lateinit var syncButton: Button

    private val selectedProject: File?
        get() = projects.getOrNull(projectIndex)

    private val selectedScript: File?
        get() = scripts.getOrNull(scriptIndex)

    private val selectedScriptName: String?
        get() = selectedScript?.nameWithoutExtension

    override fun isPauseScreen(): Boolean = false

    override fun init() {
        super.init()

        refreshLocalData()

        val panelWidth = minOf(520, (width - 24).coerceAtLeast(320))
        val panelHeight = 280

        val panelX = (width - panelWidth) / 2
        val panelY = (height - panelHeight) / 2

        val buttonGap = 6
        val actionButtonWidth =
            (panelWidth - 40 - buttonGap * 3) / 4

        projectPreviousButton = addRenderableWidget(
            Button.builder(Component.literal("◀ Проект")) { _ ->
                cycleProject(-1)
            }
                .bounds(panelX + 18, panelY + 48, 112, 24)
                .build()
        )

        projectNextButton = addRenderableWidget(
            Button.builder(Component.literal("Проект ▶")) { _ ->
                cycleProject(1)
            }
                .bounds(panelX + panelWidth - 130, panelY + 48, 112, 24)
                .build()
        )

        scriptPreviousButton = addRenderableWidget(
            Button.builder(Component.literal("◀ Сценарий")) { _ ->
                cycleScript(-1)
            }
                .bounds(panelX + 18, panelY + 94, 112, 24)
                .build()
        )

        scriptNextButton = addRenderableWidget(
            Button.builder(Component.literal("Сценарий ▶")) { _ ->
                cycleScript(1)
            }
                .bounds(panelX + panelWidth - 130, panelY + 94, 112, 24)
                .build()
        )

        val actionsY = panelY + 142
        val actionsX = panelX + 20

        startButton = addRenderableWidget(
            Button.builder(Component.literal("Запустить")) { _ ->
                startSelectedScript()
            }
                .bounds(actionsX, actionsY, actionButtonWidth, 28)
                .build()
        )

        stopButton = addRenderableWidget(
            Button.builder(Component.literal("Остановить")) { _ ->
                stopSelectedScript()
            }
                .bounds(
                    actionsX + actionButtonWidth + buttonGap,
                    actionsY,
                    actionButtonWidth,
                    28
                )
                .build()
        )

        stopAllButton = addRenderableWidget(
            Button.builder(Component.literal("Стоп все")) { _ ->
                stopAllScripts()
            }
                .bounds(
                    actionsX + (actionButtonWidth + buttonGap) * 2,
                    actionsY,
                    actionButtonWidth,
                    28
                )
                .build()
        )

        reloadButton = addRenderableWidget(
            Button.builder(Component.literal("Перезагрузить")) { _ ->
                reloadScripts()
            }
                .bounds(
                    actionsX + (actionButtonWidth + buttonGap) * 3,
                    actionsY,
                    actionButtonWidth,
                    28
                )
                .build()
        )

        val bottomButtonY = panelY + 184
        val bottomButtonGap = 8
        val bottomButtonWidth = (panelWidth - 40 - bottomButtonGap) / 2

        openStudioButton = addRenderableWidget(
            Button.builder(Component.literal("Открыть Studio")) { _ ->
                openStudio()
            }
                .bounds(
                    panelX + 20,
                    bottomButtonY,
                    bottomButtonWidth,
                    30
                )
                .build()
        )

        syncButton = addRenderableWidget(
            Button.builder(Component.literal("Синхронизировать")) { _ ->
                syncSelectedProject()
            }
                .bounds(
                    panelX + 20 + bottomButtonWidth + bottomButtonGap,
                    bottomButtonY,
                    bottomButtonWidth,
                    30
                )
                .build()
        )

        updateButtons()
    }

    private fun refreshLocalData() {
        val previousProject = selectedProject?.name
        val previousScript = selectedScript?.relativeToOrNull(selectedProject)

        projects = loadProjects()

        projectIndex = if (previousProject == null) {
            if (projects.isEmpty()) -1 else 0
        } else {
            projects.indexOfFirst { it.name == previousProject }
                .takeIf { it >= 0 }
                ?: if (projects.isEmpty()) -1 else 0
        }

        loadScripts(previousScript)
        updateButtons()
    }

    private fun loadProjects(): List<File> {
        if (Files.isSymbolicLink(projectsRoot)) {
            return emptyList()
        }

        if (!Files.isDirectory(projectsRoot, LinkOption.NOFOLLOW_LINKS)) {
            return emptyList()
        }

        val root = runCatching {
            projectsRoot.toFile().canonicalFile
        }.getOrNull() ?: return emptyList()

        return root.listFiles()
            ?.asSequence()
            ?.filter { directory ->
                !Files.isSymbolicLink(directory.toPath()) &&
                        directory.isDirectory
            }
            ?.mapNotNull { directory ->
                runCatching {
                    directory.canonicalFile
                }.getOrNull()
            }
            ?.filter { directory ->
                directory.parentFile == root
            }
            ?.sortedBy { it.name.lowercase() }
            ?.toList()
            ?: emptyList()
    }

    private fun loadScripts(
        preferredRelativePath: String? = null
    ) {
        val project = selectedProject

        if (project == null) {
            scripts = emptyList()
            scriptIndex = -1
            return
        }

        val scriptsRoot = project.toPath().resolve("scripts")

        if (
            Files.isSymbolicLink(scriptsRoot) ||
            !Files.isDirectory(scriptsRoot, LinkOption.NOFOLLOW_LINKS)
        ) {
            scripts = emptyList()
            scriptIndex = -1
            return
        }

        val canonicalRoot = runCatching {
            scriptsRoot.toRealPath()
        }.getOrNull()

        if (canonicalRoot == null) {
            scripts = emptyList()
            scriptIndex = -1
            return
        }

        val found = mutableListOf<File>()

        try {
            Files.walk(scriptsRoot).use { stream ->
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

                    val fileName = path.fileName
                        ?.toString()
                        ?: continue

                    if (!fileName.endsWith(".sfxs", ignoreCase = true)) {
                        continue
                    }

                    val canonicalFile = runCatching {
                        path.toFile().canonicalFile
                    }.getOrNull() ?: continue

                    if (!canonicalFile.toPath().startsWith(canonicalRoot)) {
                        continue
                    }

                    found += canonicalFile
                }
            }
        } catch (_: Exception) {
            status = "Не удалось прочитать папку сценариев."
            statusColor = COLOR_ERROR
        }

        scripts = found.sortedBy {
            it.relativeTo(project).path.lowercase()
        }

        scriptIndex = when {
            scripts.isEmpty() -> -1

            preferredRelativePath != null -> {
                scripts.indexOfFirst {
                    it.relativeTo(project).path == preferredRelativePath
                }.takeIf { it >= 0 } ?: 0
            }

            else -> 0
        }
    }

    private fun cycleProject(delta: Int) {
        if (projects.isEmpty()) return

        val oldScript = selectedScript?.relativeToOrNull(selectedProject)

        projectIndex =
            (projectIndex + delta + projects.size) % projects.size

        loadScripts(oldScript)

        status = "Выбран проект: ${selectedProject?.name}"
        statusColor = COLOR_SUCCESS

        updateButtons()
    }

    private fun cycleScript(delta: Int) {
        if (scripts.isEmpty()) return

        scriptIndex =
            (scriptIndex + delta + scripts.size) % scripts.size

        val script = selectedScript

        status = script?.relativeToOrNull(selectedProject)
            ?.let { "Выбран сценарий: $it" }
            ?: "Сценарий не выбран"

        statusColor = COLOR_SUCCESS

        updateButtons()
    }

    private fun startSelectedScript() {
        val scriptName = selectedScriptName

        if (scriptName == null) {
            setError("Сначала выбери сценарий.")
            return
        }

        if (hasDuplicateScriptName(scriptName)) {
            setError(
                "Имя '$scriptName' встречается в нескольких проектах. " +
                        "Устрани дубликаты перед запуском."
            )
            return
        }

        sendServerCommand(
            command = "scriptfx start_script ${quoteArgument(scriptName)}",
            successMessage = "Команда запуска отправлена: $scriptName"
        )
    }

    private fun stopSelectedScript() {
        val scriptName = selectedScriptName

        if (scriptName == null) {
            setError("Сначала выбери сценарий.")
            return
        }

        sendServerCommand(
            command = "scriptfx stop_script ${quoteArgument(scriptName)}",
            successMessage = "Команда остановки отправлена: $scriptName"
        )
    }

    private fun stopAllScripts() {
        sendServerCommand(
            command = "scriptfx stop_all_scripts",
            successMessage = "Отправлена команда остановки всех сценариев."
        )
    }

    private fun reloadScripts() {
        refreshLocalData()

        sendServerCommand(
            command = "scriptfx reload",
            successMessage = "Сценарии перезагружены на сервере."
        )
    }

    /**
     * Отправляет выбранный локальный проект на подключённый сервер.
     *
     * Фактический результат приходит от ProjectSyncClient
     * после получения серверного ACK.
     */
    private fun syncSelectedProject() {
        if (syncingProject) return

        val project = selectedProject

        if (project == null) {
            setError("Сначала выбери проект для синхронизации.")
            return
        }

        val client = Minecraft.getInstance()
        val player = client.player

        if (player == null || client.connection == null) {
            setError("Нет активного подключения к серверу.")
            return
        }

        if (!player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) {
            setError("Для синхронизации нужны права оператора.")
            return
        }

        syncingProject = true
        status = "Подготовка проекта к синхронизации..."
        statusColor = COLOR_MUTED
        updateButtons()

        val accepted = ProjectSyncClient.start(
            projectRoot = project.toPath(),
            projectId = project.name
        ) { result ->
            syncingProject = false

            result.fold(
                onSuccess = { syncResult ->
                    status = "Синхронизация завершена: " +
                            "${syncResult.filesTransferred} файлов, " +
                            "${formatBytes(syncResult.bytesTransferred)}."
                    statusColor = COLOR_SUCCESS
                },
                onFailure = { error ->
                    status = error.message
                        ?: "Не удалось синхронизировать проект."
                    statusColor = COLOR_ERROR
                }
            )

            updateButtons()
        }

        if (!accepted && syncingProject) {
            syncingProject = false
            updateButtons()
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

    private fun sendServerCommand(
        command: String,
        successMessage: String
    ) {
        val client = Minecraft.getInstance()
        val player = client.player

        if (player == null) {
            setError("Нет подключения к игроку.")
            return
        }

        if (!player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) {
            setError("Недостаточно прав для управления сценариями.")
            return
        }

        try {
            player.connection.sendCommand(command)
            status = successMessage
            statusColor = COLOR_SUCCESS
        } catch (error: Exception) {
            setError(
                error.message ?: "Не удалось отправить команду серверу."
            )
        }
    }

    private fun hasDuplicateScriptName(name: String): Boolean {
        var count = 0

        for (project in projects) {
            val root = project.toPath().resolve("scripts")

            if (
                Files.isSymbolicLink(root) ||
                !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)
            ) {
                continue
            }

            try {
                Files.walk(root).use { stream ->
                    val iterator = stream.iterator()

                    while (iterator.hasNext()) {
                        val path = iterator.next()

                        if (Files.isSymbolicLink(path)) {
                            continue
                        }

                        if (
                            Files.isRegularFile(
                                path,
                                LinkOption.NOFOLLOW_LINKS
                            ) &&
                            path.fileName.toString()
                                .endsWith(".sfxs", ignoreCase = true) &&
                            path.fileName.toString()
                                .removeSuffix(".sfxs")
                                .equals(name, ignoreCase = false)
                        ) {
                            count++
                            if (count > 1) return true
                        }
                    }
                }
            } catch (_: Exception) {
                // Недоступная папка не должна блокировать просмотр остальных проектов.
            }
        }

        return false
    }

    private fun openStudio() {
        if (launchingStudio) return

        launchingStudio = true
        updateButtons()

        val project = selectedProject

        val callback: (Result<Unit>) -> Unit = { result ->
            launchingStudio = false

            result.fold(
                onSuccess = {
                    status = "ScriptFX Studio запущена."
                    statusColor = COLOR_SUCCESS
                },
                onFailure = { error ->
                    status = error.message
                        ?: "Не удалось запустить ScriptFX Studio."
                    statusColor = COLOR_ERROR
                }
            )

            updateButtons()
        }

        if (project != null) {
            StudioLaunchService.launch(project, callback)
        } else {
            StudioLaunchService.launchStandalone(callback)
        }
    }

    private fun updateButtons() {
        if (!::projectPreviousButton.isInitialized) return

        val hasProjects = projects.isNotEmpty()
        val hasScripts = scripts.isNotEmpty()

        val selectedScriptIsUnique =
            selectedScriptName?.let { !hasDuplicateScriptName(it) } == true

        projectPreviousButton.active = projects.size > 1
        projectNextButton.active = projects.size > 1

        scriptPreviousButton.active = scripts.size > 1
        scriptNextButton.active = scripts.size > 1

        startButton.active = hasScripts && selectedScriptIsUnique
        stopButton.active = hasScripts
        stopAllButton.active = true
        reloadButton.active = true

        openStudioButton.active = !launchingStudio
        syncButton.active = hasProjects && !syncingProject

        if (!hasProjects && status.isBlank()) {
            status = "Проектов пока нет. Studio может создать первый проект."
        }
    }

    private fun setError(message: String) {
        status = message
        statusColor = COLOR_ERROR
    }

    private fun quoteArgument(value: String): String =
        "\"" + value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"") + "\""

    private fun File.relativeToOrNull(
        base: File?
    ): String? {
        if (base == null) return null

        return runCatching {
            relativeTo(base).path.replace(File.separatorChar, '/')
        }.getOrNull()
    }

    override fun extractBackground(
        graphics: GuiGraphicsExtractor,
        mouseX: Int,
        mouseY: Int,
        partialTick: Float
    ) {
        graphics.fill(0, 0, width, height, 0xCC08060E.toInt())
    }

    override fun extractRenderState(
        graphics: GuiGraphicsExtractor,
        mouseX: Int,
        mouseY: Int,
        partialTick: Float
    ) {
        val panelWidth = minOf(520, (width - 24).coerceAtLeast(320))
        val panelHeight = 280

        val panelX = (width - panelWidth) / 2
        val panelY = (height - panelHeight) / 2

        graphics.fill(
            panelX,
            panelY,
            panelX + panelWidth,
            panelY + panelHeight,
            COLOR_PANEL
        )

        graphics.fill(
            panelX,
            panelY,
            panelX + panelWidth,
            panelY + 2,
            COLOR_ACCENT
        )

        graphics.fill(
            panelX,
            panelY + panelHeight - 1,
            panelX + panelWidth,
            panelY + panelHeight,
            COLOR_BORDER
        )

        val font = Minecraft.getInstance().font

        graphics.text(
            font,
            Component.literal("ScriptFX Runtime"),
            panelX + 18,
            panelY + 16,
            COLOR_TEXT,
            false
        )

        graphics.text(
            font,
            Component.literal("Проект"),
            panelX + 18,
            panelY + 34,
            COLOR_MUTED,
            false
        )

        val projectText = selectedProject?.name
            ?: "Нет проектов — Studio создаст первый"

        graphics.text(
            font,
            Component.literal(projectText),
            panelX + 144,
            panelY + 55,
            COLOR_TEXT,
            false
        )

        graphics.text(
            font,
            Component.literal("Сценарий"),
            panelX + 18,
            panelY + 80,
            COLOR_MUTED,
            false
        )

        val scriptText = selectedScript?.relativeToOrNull(selectedProject)
            ?: "Сценарии не найдены"

        graphics.text(
            font,
            Component.literal(scriptText),
            panelX + 144,
            panelY + 101,
            COLOR_TEXT,
            false
        )

        graphics.text(
            font,
            Component.literal(status),
            panelX + 18,
            panelY + 260,
            statusColor,
            false
        )

        super.extractRenderState(
            graphics,
            mouseX,
            mouseY,
            partialTick
        )
    }

    private companion object {
        const val COLOR_PANEL = 0xF216101F.toInt()
        const val COLOR_ACCENT = 0xFFB026FF.toInt()
        const val COLOR_BORDER = 0xFF3A2F4F.toInt()
        const val COLOR_TEXT = 0xFFF0EAF8.toInt()
        const val COLOR_MUTED = 0xFFA89BB8.toInt()
        const val COLOR_SUCCESS = 0xFF55FF88.toInt()
        const val COLOR_ERROR = 0xFFFF7777.toInt()
    }
}
