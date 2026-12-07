
package net.foxmediax.scriptfx.quest

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import net.foxmediax.scriptfx.npc.NpcRegistry
import java.io.File

data class QuestObjective(
    var id: String = "",
    var text: String = "",
    var target: Int = 1,
    /** Позиция на графе в Studio. */
    var x: Float = 40f,
    var y: Float = 40f
)

data class QuestDefinition(
    var id: String = "",
    var title: String = "",
    var description: String = "",
    var objectives: MutableList<QuestObjective> = mutableListOf(),
    /** Рёбра графа: from objective id → to objective id. */
    var edges: MutableList<QuestEdge> = mutableListOf()
)

data class QuestEdge(
    var from: String = "",
    var to: String = ""
)

/** Квесты проектов: config/scriptfx/projects/<project>/quests/<id>.fxquest */
object QuestRegistry {

    private val gson: Gson =
        GsonBuilder().setPrettyPrinting().create()

    private val byProject =
        mutableMapOf<String, MutableMap<String, QuestDefinition>>()

    fun questDir(project: String): File =
        File(
            NpcRegistry.projectsRoot(),
            "$project/quests"
        ).also {
            if (!it.exists()) {
                it.mkdirs()
            }
        }

    fun reload() {
        byProject.clear()

        val root = NpcRegistry.projectsRoot()
        if (!root.isDirectory) return

        val projects = root.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedBy { it.name }
            .orEmpty()

        for (projectDir in projects) {
            val folder = File(projectDir, "quests")
            if (!folder.isDirectory) continue

            val map = mutableMapOf<String, QuestDefinition>()

            val files = folder.listFiles()
                ?.filter {
                    it.isFile &&
                            it.extension.equals("fxquest", ignoreCase = true)
                }
                ?.sortedBy { it.name }
                .orEmpty()

            for (file in files) {
                runCatching {
                    val definition = gson.fromJson(
                        file.readText(),
                        QuestDefinition::class.java
                    )

                    if (definition != null && definition.id.isNotBlank()) {
                        map[definition.id] = definition
                    }
                }.onFailure {
                    // Повреждённый файл не должен останавливать загрузку остальных.
                }
            }

            byProject[projectDir.name] = map
        }
    }

    fun list(project: String): List<QuestDefinition> =
        byProject[project]
            ?.values
            ?.sortedBy { it.id }
            .orEmpty()

    fun get(
        project: String,
        id: String
    ): QuestDefinition? =
        byProject[project]?.get(id)

    /**
     * Поиск с проектным контекстом.
     *
     * Поддерживает короткий ID и project/id.
     */
    fun findById(
        projectName: String?,
        id: String
    ): Pair<String, QuestDefinition>? =
        resolveQuestDefinition(
            definitions = allDefinitions(),
            projectName = projectName,
            id = id
        )

    /**
     * Совместимый поиск без контекста.
     *
     * Возвращает результат только при уникальном ID.
     */
    fun findById(
        id: String
    ): Pair<String, QuestDefinition>? =
        findById(null, id)

    fun projectsForId(id: String): List<String> =
        byProject
            .filterValues { it.containsKey(id) }
            .keys
            .sorted()

    fun save(
        project: String,
        definition: QuestDefinition
    ): Boolean {
        if (project.isBlank() || definition.id.isBlank()) {
            return false
        }

        return runCatching {
            val file = File(
                questDir(project),
                "${definition.id}.fxquest"
            )

            file.writeText(gson.toJson(definition))

            byProject
                .getOrPut(project) { mutableMapOf() }[definition.id] =
                definition

            true
        }.getOrDefault(false)
    }

    fun delete(
        project: String,
        id: String
    ): Boolean {
        val file = File(
            questDir(project),
            "$id.fxquest"
        )

        val deleted = !file.exists() || file.delete()

        if (deleted) {
            byProject[project]?.remove(id)
        }

        return deleted
    }

    private fun allDefinitions(): List<Pair<String, QuestDefinition>> =
        byProject.flatMap { (project, definitions) ->
            definitions.values.map { definition ->
                project to definition
            }
        }
}

/**
 * Разрешает определение квеста.
 *
 * При отсутствии projectName допускает только уникальный ID.
 * Формат project/id поддерживается для явного вызова.
 */
internal fun resolveQuestDefinition(
    definitions: Collection<Pair<String, QuestDefinition>>,
    projectName: String?,
    id: String
): Pair<String, QuestDefinition>? {
    val normalizedId = id
        .removeSurrounding("\"")
        .trim()

    if (normalizedId.isEmpty()) return null

    val requestedProject = projectName
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    val separatorIndex = normalizedId.indexOf('/')

    val targetProject: String?
    val targetId: String

    if (separatorIndex > 0 && separatorIndex < normalizedId.lastIndex) {
        targetProject = normalizedId.substring(0, separatorIndex)
        targetId = normalizedId.substring(separatorIndex + 1)

        if (
            requestedProject != null &&
            requestedProject != targetProject
        ) {
            return null
        }
    } else {
        targetProject = requestedProject
        targetId = normalizedId
    }

    if (targetId.isBlank()) return null

    return definitions.filter { (project, definition) ->
        definition.id == targetId &&
                (
                        targetProject == null ||
                                project == targetProject
                        )
    }.singleOrNull()
}
