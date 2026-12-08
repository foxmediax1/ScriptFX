package net.foxmediax.scriptfx.scriptengine

import net.fabricmc.loader.api.FabricLoader
import net.foxmediax.scriptfx.config.ScriptFXConfig
import net.foxmediax.scriptfx.npc.NpcRegistry
import net.foxmediax.scriptfx.quest.QuestRegistry
import net.foxmediax.scriptfx.nodes.NodeCompiler
import net.foxmediax.scriptfx.nodes.NodeGraphRegistry
import net.foxmediax.scriptfx.nodes.nodeGraphRunnerName
import net.foxmediax.scriptfx.nodes.parseNodeGraphReference
import net.foxmediax.scriptfx.nodes.NodeGraphReference
import java.io.File
import net.foxmediax.scriptfx.triggers.TriggerRegistry

object ScriptManager {

    private val loadedScripts =
        mutableMapOf<String, List<ScriptCommand>>()

    /**
     * Имя скрипта -> проект, в котором он находится.
     */
    private val scriptProjects =
        mutableMapOf<String, String>()

    private val scheduler = ScriptScheduler(
        maxScripts = { ScriptFXConfig.maxScripts }
    )

    fun reload() {
        val stopped = scheduler.stopAll("перезагрузка проектов")

        if (stopped > 0) {
            ScriptFXLog.info(
                "Перед перезагрузкой проектов остановлено скриптов: $stopped"
            )
        }

        loadedScripts.clear()
        scriptProjects.clear()

        TriggerManager.clear()
        TriggerRegistry.reload()

        AvatarLoader.clearCache()
        NpcRegistry.reload()
        QuestRegistry.reload()
        NodeGraphRegistry.reload()

        val projectsDir = FabricLoader.getInstance()
            .configDir
            .resolve("scriptfx/projects")
            .toFile()

        if (!projectsDir.exists()) {
            projectsDir.mkdirs()
            return
        }

        var triggerCount = 0

        projectsDir.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedBy { it.name }
            ?.forEach { projectDir ->

                val projectName = projectDir.name
                val scriptsDir = File(projectDir, "scripts")

                if (!scriptsDir.isDirectory) {
                    return@forEach
                }

                scriptsDir.walkTopDown()
                    .filter {
                        it.isFile &&
                                it.extension.equals(
                                    "sfxs",
                                    ignoreCase = true
                                )
                    }
                    .forEach { file ->

                        val name = file.nameWithoutExtension

                        val commands = try {
                            ScriptParser.parse(file.readText())
                        } catch (error: Exception) {
                            ScriptFXLog.error(
                                "Не удалось загрузить скрипт '${file.name}'",
                                error
                            )
                            return@forEach
                        }

                        if (loadedScripts.containsKey(name)) {
                            ScriptFXLog.warn(
                                "Скрипт с именем '$name' уже загружен из другого проекта. " +
                                        "Будет использована последняя найденная версия."
                            )
                        }

                        loadedScripts[name] = commands
                        scriptProjects[name] = projectName

                        triggerCount += TriggerParser.registerAll(
                            scriptName = name,
                            commands = commands,
                            projectName = projectName
                        )
                    }
            }

        ScriptFXLog.info(
            "ScriptFX: загружено скриптов — ${loadedScripts.size}, " +
                    "из них триггеров — $triggerCount"
        )
    }

    fun loadedScript(name: String): List<ScriptCommand>? =
        loadedScripts[name]

    fun projectForScript(name: String): String? =
        scriptProjects[name]

    /**
     * Определяет проект по пути:
     *
     * config/scriptfx/projects/<project>/scripts/<file>.sfxs
     *
     * Поддерживает вложенные папки внутри scripts.
     */
    fun projectNameForScriptFile(file: File): String? {
        val normalizedFile = runCatching {
            file.canonicalFile
        }.getOrElse {
            file.absoluteFile
        }

        var current = normalizedFile.parentFile

        while (current != null) {
            if (current.name.equals("scripts", ignoreCase = true)) {
                val projectDirectory = current.parentFile
                    ?: return null

                val projectsDirectory = projectDirectory.parentFile
                    ?: return null

                if (
                    projectsDirectory.name.equals(
                        "projects",
                        ignoreCase = true
                    )
                ) {
                    return projectDirectory.name
                }
            }

            current = current.parentFile
        }

        return null
    }

    /**
     * Запускает загруженный скрипт.
     *
     * Если проект не задан вручную, берётся проект,
     * из которого скрипт был загружен при reload().
     */
    fun startScript(
        name: String,
        context: ScriptContext
    ): Boolean {
        val commands = loadedScripts[name] ?: run {
            ScriptFXLog.warn(
                "startscript: '$name' не найден"
            )
            return false
        }

        val resolvedProject = ScriptProjectContextResolver.resolve(
            scriptProject = scriptProjects[name],
            inheritedProject = context.projectName
        )

        val scriptContext = context.forkForProject(
            resolvedProject
        )

        return scheduler.add(name) {
            newRunner(
                commands,
                name,
                scriptContext
            )
        }
    }

    /**
     * Запускает заранее разобранные команды.
     *
     * projectName можно передать явно, например,
     * при запуске скрипта из редактора проекта.
     */
    fun runAdHoc(
        commands: List<ScriptCommand>,
        context: ScriptContext,
        name: String = "ad-hoc",
        projectName: String? = null
    ): Boolean {
        val resolvedProject = ScriptProjectContextResolver.resolve(
            explicitProject = projectName,
            scriptProject = scriptProjects[name],
            inheritedProject = context.projectName
        )

        val scriptContext = context.forkForProject(
            resolvedProject
        )

        return scheduler.add(name) {
            newRunner(
                commands,
                name,
                scriptContext
            )
        }
    }

    /**
     * Запускает сохранённый узловой граф.
     *
     * Один и тот же ID может существовать в разных проектах.
     * Внутреннее имя раннера содержит проект и ID графа.
     */
    fun startGraph(
        id: String,
        context: ScriptContext
    ): Boolean {
        val graphId = id.trim()

        if (graphId.isEmpty()) {
            ScriptFXLog.warn(
                "graph_run: пустой id графа"
            )
            return false
        }

        val graph = NodeGraphRegistry.findById(
            projectName = context.projectName,
            id = graphId
        )

        if (graph == null) {
            ScriptFXLog.warn(
                "graph_run: граф '$graphId' не найден " +
                        "или его ID неоднозначен"
            )
            return false
        }

        val commands = NodeCompiler.compile(graph)

        val runnerName = nodeGraphRunnerName(
            projectName = graph.project,
            graphId = graph.id
        )

        return runAdHoc(
            commands = commands,
            context = context,
            name = runnerName,
            projectName = graph.project
        )
    }

    /**
     * Останавливает только граф из указанного проекта.
     *
     * Если определения графа уже нет в реестре, но проект
     * известен из контекста, всё равно можно остановить его
     * ранее запущенный раннер.
     *
     * Без projectName допускается только уникальный ID.
     */
    fun stopGraph(
        id: String,
        projectName: String?,
        reason: String = "graph_stop"
    ): Int {
        val graphId = id.trim()

        if (graphId.isEmpty()) {
            return 0
        }

        val graph = NodeGraphRegistry.findById(
            projectName = projectName,
            id = graphId
        )

        val reference = graph?.let {
            NodeGraphReference(
                projectName = it.project,
                graphId = it.id
            )
        } ?: parseNodeGraphReference(
            projectName = projectName,
            id = graphId
        )

        if (reference == null) {
            ScriptFXLog.warn(
                "graph_stop: граф '$graphId' не найден " +
                        "или его ID неоднозначен"
            )
            return 0
        }

        val runnerName = nodeGraphRunnerName(
            projectName = reference.projectName,
            graphId = reference.graphId
        )

        return scheduler.stop(
            runnerName,
            reason
        )
    }

    fun stopScript(
        name: String,
        reason: String = "командой stop_script"
    ): Int =
        scheduler.stop(name, reason)

    fun stopAllScripts(
        reason: String = "stop_all_scripts"
    ): Int =
        scheduler.stopAll(reason)

    fun tickAll(currentTick: Long) =
        scheduler.tick(currentTick)

    private fun newRunner(
        commands: List<ScriptCommand>,
        name: String,
        context: ScriptContext
    ) = ScriptRunner(
        commands = commands,
        scriptName = name,
        executor = {
            CommandRegistry.execute(it, context)
        },
        lookup = {
            loadedScript(it)
        },
        onScriptChanged = { nextScript ->
            context.projectName = ScriptProjectContextResolver.resolve(
                scriptProject = scriptProjects[nextScript],
                inheritedProject = context.projectName
            )
        }
    )
}