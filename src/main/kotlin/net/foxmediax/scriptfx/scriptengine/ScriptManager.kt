
package net.foxmediax.scriptfx.scriptengine

import net.fabricmc.loader.api.FabricLoader
import net.foxmediax.scriptfx.config.ScriptFXConfig
import net.foxmediax.scriptfx.hud.HudRegistry
import net.foxmediax.scriptfx.media.MediaRegistry
import net.foxmediax.scriptfx.nodes.NodeGraphRegistry
import net.foxmediax.scriptfx.npc.NpcRegistry
import net.foxmediax.scriptfx.particles.ParticleRegistry
import net.foxmediax.scriptfx.quest.QuestRegistry
import net.foxmediax.scriptfx.triggers.TriggerRegistry
import java.io.File

object ScriptManager {

    private val loadedScripts = mutableMapOf<String, List<ScriptCommand>>()
    private val scheduler = ScriptScheduler(maxScripts = { ScriptFXConfig.maxScripts })

    /**
     * Перечитывает игровые данные из config/scriptfx/projects.
     *
     * Уже выполняющиеся сценарии не останавливаются:
     * новые запуски используют обновлённые команды.
     */
    fun reload() {
        loadedScripts.clear()
        TriggerManager.clear()
        AvatarLoader.clearCache()

        // Определения и связанные игровые данные.
        NpcRegistry.reload()
        QuestRegistry.reload()
        TriggerRegistry.reload()
        NodeGraphRegistry.reload()

        // Дополнительные runtime-реестры.
        ParticleRegistry.reload()
        HudRegistry.reload()
        MediaRegistry.reload()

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
            ?.forEach { projectDir ->
                val scriptsDirectory = File(projectDir, "scripts")

                if (!scriptsDirectory.isDirectory) {
                    return@forEach
                }

                scriptsDirectory.walkTopDown()
                    .filter {
                        it.isFile &&
                                it.extension.equals("sfxs", ignoreCase = true)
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
                                "Скрипт с именем '$name' уже загружен " +
                                        "из другого проекта — старый будет перезаписан"
                            )
                        }

                        loadedScripts[name] = commands
                        triggerCount += TriggerParser.registerAll(
                            name,
                            commands
                        )
                    }
            }

        ScriptFXLog.info(
            "ScriptFX: загружено скриптов — ${loadedScripts.size}, " +
                    "триггеров — $triggerCount, " +
                    "графов — ${NodeGraphRegistry.totalCount()}"
        )
    }

    fun loadedScript(name: String): List<ScriptCommand>? =
        loadedScripts[name]

    /** Возвращает false, если скрипт не найден или достигнут лимит. */
    fun startScript(
        name: String,
        context: ScriptContext
    ): Boolean {
        val commands = loadedScripts[name] ?: run {
            ScriptFXLog.warn("startscript: '$name' не найден")
            return false
        }

        return scheduler.add(name) {
            newRunner(commands, name, context)
        }
    }

    /**
     * Запуск уже готового списка команд (графы, ad-hoc).
     * Имя должно быть уникальным в рамках лимита scheduler.
     */
    fun runAdHoc(
        commands: List<ScriptCommand>,
        context: ScriptContext,
        name: String = "ad-hoc"
    ): Boolean =
        scheduler.add(name) {
            newRunner(commands, name, context)
        }

    /** Скомпилировать и запустить node-граф. */
    fun startGraph(
        graphId: String,
        context: ScriptContext
    ): Boolean {
        val graph = NodeGraphRegistry.findById(graphId) ?: run {
            ScriptFXLog.warn("startGraph: граф '$graphId' не найден")
            return false
        }

        val commands = net.foxmediax.scriptfx.nodes.NodeCompiler.compile(graph)

        if (commands.isEmpty()) {
            ScriptFXLog.warn(
                "startGraph: граф '$graphId' пуст после компиляции"
            )
            return false
        }

        val runName = "graph:$graphId"

        val ok = runAdHoc(
            commands,
            context.copy(
                newScriptName = runName,
                newTriggerType = "graph"
            ),
            runName
        )

        if (ok) {
            ScriptFXLog.info(
                "Граф '$graphId' запущен (${commands.size} команд)"
            )
        }

        return ok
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
        executor = { CommandRegistry.execute(it, context) },
        lookup = { loadedScript(it) }
    )
}
