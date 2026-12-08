package net.foxmediax.scriptfx.triggers

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.fabricmc.loader.api.FabricLoader
import net.foxmediax.scriptfx.scriptengine.GlobalPlayEvent
import net.foxmediax.scriptfx.scriptengine.ScriptCommand
import net.foxmediax.scriptfx.scriptengine.ScriptFXLog
import net.foxmediax.scriptfx.scriptengine.Trigger
import net.foxmediax.scriptfx.scriptengine.TriggerManager
import java.io.File

enum class TriggerKind {
    ZONE,
    INTERACT,
    TIMER,
    WORLD_START
}

data class TriggerDefinition(
    var id: String,
    var title: String,
    var kind: TriggerKind = TriggerKind.ZONE,
    var project: String = "default",
    var x: Double = 0.0,
    var y: Double = 64.0,
    var z: Double = 0.0,
    var dimension: String = "overworld",
    var radius: Double = 10.0,
    var actionScript: String = "",
    var once: Boolean = true,
    var active: Boolean = true,
    var itemId: String? = null,
    var onExit: Boolean = false
)

object TriggerRegistry {

    private val gson: Gson =
        GsonBuilder()
            .setPrettyPrinting()
            .create()

    /**
     * Проект -> ID триггера -> определение.
     *
     * Одинаковые ID в разных проектах не конфликтуют.
     */
    private val byProject =
        linkedMapOf<String, MutableMap<String, TriggerDefinition>>()

    fun projectsRoot(): File =
        FabricLoader.getInstance()
            .configDir
            .resolve("scriptfx/projects")
            .toFile()

    fun listProjects(): List<String> =
        projectsRoot()
            .listFiles()
            ?.filter { it.isDirectory }
            ?.map { it.name }
            ?.sorted()
            .orEmpty()

    /**
     * Загружает JSON-триггеры всех проектов.
     */
    fun reload() {
        byProject.clear()

        val root = projectsRoot()

        if (root.isDirectory) {
            root.listFiles()
                ?.filter { it.isDirectory }
                ?.sortedBy { it.name }
                ?.forEach { projectDir ->

                    val projectName =
                        normalizeTriggerProjectName(projectDir.name)
                            ?: return@forEach

                    val dir = File(projectDir, "triggers")

                    if (!dir.isDirectory) {
                        return@forEach
                    }

                    val projectTriggers =
                        byProject.getOrPut(projectName) {
                            linkedMapOf()
                        }

                    dir.listFiles()
                        ?.filter {
                            it.isFile &&
                                    it.extension.equals(
                                        "json",
                                        ignoreCase = true
                                    )
                        }
                        ?.sortedBy { it.name }
                        ?.forEach fileLoop@{ file ->

                            runCatching {
                                val definition = parse(file.readText())
                                    ?: return@runCatching

                                val cleanId = normalizeTriggerId(
                                    definition.id
                                ) ?: return@runCatching

                                definition.id = cleanId
                                definition.project = projectName

                                projectTriggers[cleanId] = definition
                            }.onFailure { error ->
                                ScriptFXLog.warn(
                                    "Trigger parse failed: ${file.path}: ${error.message}"
                                )
                            }
                        }
                }
        }

        rebindManager()
    }

    /**
     * Возвращает все определения.
     */
    fun list(): List<TriggerDefinition> =
        allDefinitions()
            .sortedWith(
                compareBy<TriggerDefinition> { it.project }
                    .thenBy { it.id }
            )

    /**
     * Возвращает определения одного проекта.
     */
    fun list(project: String): List<TriggerDefinition> {
        val normalizedProject =
            normalizeTriggerProjectName(project)
                ?: return emptyList()

        return byProject[normalizedProject]
            ?.values
            ?.sortedBy { it.id }
            .orEmpty()
    }

    /**
     * Совместимый поиск без контекста.
     *
     * Если ID встречается в нескольких проектах,
     * результатом будет null.
     *
     * Поддерживается также project/id.
     */
    fun get(id: String): TriggerDefinition? =
        findById(
            projectName = null,
            id = id
        )

    /**
     * Поиск с контекстом проекта.
     *
     * Поддерживает короткий ID и project/id.
     */
    fun get(
        projectName: String?,
        id: String
    ): TriggerDefinition? =
        findById(
            projectName = projectName,
            id = id
        )

    fun findById(
        projectName: String?,
        id: String
    ): TriggerDefinition? =
        resolveTriggerDefinition(
            definitions = allDefinitions(),
            projectName = projectName,
            id = id
        )

    /**
     * Сохраняет триггер в его проекте.
     */
    fun save(def: TriggerDefinition): Boolean {
        val cleanProject =
            normalizeTriggerProjectName(def.project)
                ?: return false

        val cleanId =
            normalizeTriggerId(def.id)
                ?: return false

        def.project = cleanProject
        def.id = cleanId

        return runCatching {
            val dir = File(
                File(projectsRoot(), cleanProject),
                "triggers"
            )

            if (!dir.exists() && !dir.mkdirs()) {
                return@runCatching false
            }

            val file = File(dir, "$cleanId.json")

            file.writeText(
                toJson(def)
            )

            byProject
                .getOrPut(cleanProject) { linkedMapOf() }[cleanId] = def

            rebindManager()

            true
        }.onFailure { error ->
            ScriptFXLog.error(
                "Не удалось сохранить триггер '$cleanProject/$cleanId'",
                error
            )
        }.getOrDefault(false)
    }

    /**
     * Совместимое удаление по ID.
     *
     * Не удаляет ничего, если ID неоднозначен.
     */
    fun delete(id: String): Boolean {
        val def = findById(
            projectName = null,
            id = id
        ) ?: return false

        return deleteDefinition(def)
    }

    /**
     * Удаление в конкретном проекте.
     *
     * Поддерживает короткий ID и project/id.
     */
    fun delete(
        projectName: String,
        id: String
    ): Boolean {
        val def = findById(
            projectName = projectName,
            id = id
        ) ?: return false

        return deleteDefinition(def)
    }

    private fun deleteDefinition(
        def: TriggerDefinition
    ): Boolean {
        val projectName =
            normalizeTriggerProjectName(def.project)
                ?: return false

        val triggerId =
            normalizeTriggerId(def.id)
                ?: return false

        val file = File(
            File(
                File(projectsRoot(), projectName),
                "triggers"
            ),
            "$triggerId.json"
        )

        if (file.exists() && !file.delete()) {
            return false
        }

        val projectTriggers =
            byProject[projectName]
                ?: return false

        projectTriggers.remove(triggerId)

        if (projectTriggers.isEmpty()) {
            byProject.remove(projectName)
        }

        rebindManager()

        return true
    }

    /**
     * Обновляет только триггеры, пришедшие из JSON-реестра.
     *
     * Триггеры, зарегистрированные из .sfxs через TriggerParser,
     * остаются в TriggerManager.
     */
    fun rebindManager() {
        val runtimeTriggers = allDefinitions()
            .asSequence()
            .filter { it.active }
            .mapNotNull { toRuntime(it) }
            .toList()

        TriggerManager.replaceRegistryTriggers(
            runtimeTriggers
        )

        ScriptFXLog.info(
            "TriggerRegistry: bound ${runtimeTriggers.size} active triggers"
        )
    }

    fun toRuntime(def: TriggerDefinition): Trigger? {
        val body = buildBody(def.actionScript)
        val name = def.id

        return when (def.kind) {
            TriggerKind.ZONE -> Trigger.Checkpoint(
                x = def.x,
                y = def.y,
                z = def.z,
                dimension = def.dimension,
                radius = def.radius,
                scriptName = name,
                body = body,
                projectName = def.project,
                onExit = def.onExit,
                once = def.once
            )

            TriggerKind.WORLD_START -> Trigger.WorldStart(
                scriptName = name,
                body = body,
                projectName = def.project,
                once = def.once
            )

            TriggerKind.INTERACT -> Trigger.GlobalPlay(
                event = GlobalPlayEvent.PLAYER_CLICK,
                itemId = def.itemId ?: "minecraft:stick",
                scriptName = name,
                body = body,
                projectName = def.project,
                once = def.once
            )

            TriggerKind.TIMER -> null
        }
    }

    private fun allDefinitions(): List<TriggerDefinition> =
        byProject.values.flatMap { it.values }

    private fun buildBody(
        action: String
    ): List<ScriptCommand> {
        val value = action.trim()

        if (value.isEmpty()) {
            return emptyList()
        }

        val parts = value.split(
            Regex("\\s+"),
            limit = 2
        )

        val command = parts[0]
            .removePrefix("/")
            .lowercase()

        val rest = parts
            .getOrNull(1)
            ?.trim()
            .orEmpty()

        return if (rest.isNotEmpty()) {
            val args = tokenizeArgs(rest)

            listOf(
                ScriptCommand(
                    command,
                    args,
                    0
                )
            )
        } else {
            listOf(
                ScriptCommand(
                    "startscript",
                    listOf(value),
                    0
                )
            )
        }
    }

    private fun tokenizeArgs(
        value: String
    ): List<String> {
        val result = mutableListOf<String>()
        val buffer = StringBuilder()
        var inQuotes = false

        for (char in value) {
            when {
                char == '"' -> {
                    inQuotes = !inQuotes
                }

                char.isWhitespace() && !inQuotes -> {
                    if (buffer.isNotEmpty()) {
                        result += buffer.toString()
                        buffer.clear()
                    }
                }

                else -> {
                    buffer.append(char)
                }
            }
        }

        if (buffer.isNotEmpty()) {
            result += buffer.toString()
        }

        return result
    }

    private fun toJson(
        def: TriggerDefinition
    ): String {
        val json = JsonObject()

        json.addProperty("id", def.id)
        json.addProperty("title", def.title)
        json.addProperty("kind", def.kind.name)
        json.addProperty("x", def.x)
        json.addProperty("y", def.y)
        json.addProperty("z", def.z)
        json.addProperty("dimension", def.dimension)
        json.addProperty("radius", def.radius)
        json.addProperty("actionScript", def.actionScript)
        json.addProperty("once", def.once)
        json.addProperty("active", def.active)
        json.addProperty("onExit", def.onExit)

        def.itemId?.let {
            json.addProperty("itemId", it)
        }

        return gson.toJson(json)
    }

    private fun parse(
        text: String
    ): TriggerDefinition? {
        val json = JsonParser
            .parseString(text)
            .asJsonObject

        val id = json.get("id")
            ?.asString
            ?: return null

        val kind = runCatching {
            TriggerKind.valueOf(
                json.get("kind")?.asString ?: "ZONE"
            )
        }.getOrDefault(TriggerKind.ZONE)

        return TriggerDefinition(
            id = id,
            title = json.get("title")?.asString ?: id,
            kind = kind,
            x = json.get("x")?.asDouble ?: 0.0,
            y = json.get("y")?.asDouble ?: 64.0,
            z = json.get("z")?.asDouble ?: 0.0,
            dimension = json.get("dimension")?.asString ?: "overworld",
            radius = json.get("radius")?.asDouble ?: 10.0,
            actionScript = json.get("actionScript")?.asString ?: "",
            once = json.get("once")?.asBoolean ?: true,
            active = json.get("active")?.asBoolean ?: true,
            itemId = json.get("itemId")?.asString,
            onExit = json.get("onExit")?.asBoolean ?: false
        )
    }
}