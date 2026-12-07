
package net.foxmediax.scriptfx.hud

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.fabricmc.loader.api.FabricLoader
import net.foxmediax.scriptfx.scriptengine.ScriptFXLog
import java.io.File

enum class HudAnchor {
    TOP_LEFT, TOP_CENTER, TOP_RIGHT,
    CENTER_LEFT, CENTER, CENTER_RIGHT,
    BOTTOM_LEFT, BOTTOM_CENTER, BOTTOM_RIGHT
}

enum class HudElementType { RECT, TEXT, IMAGE }

data class HudElement(
    var id: String,
    var type: HudElementType = HudElementType.TEXT,
    var x: Float = 0f,
    var y: Float = 0f,
    var w: Float = 100f,
    var h: Float = 24f,
    var text: String = "",
    var color: Int = 0xFFFFFFFF.toInt(),
    var fontSize: Float = 12f,
    var imagePath: String = "",
    var visible: Boolean = true
)

data class HudAnim(
    var id: String = "fade",
    var type: String = "fade",
    var durationMs: Int = 250,
    var from: Float = 0f,
    var to: Float = 1f
)

data class HudDefinition(
    var id: String,
    var title: String = id,
    var project: String = "default",
    var width: Float = 220f,
    var height: Float = 120f,
    var anchor: HudAnchor = HudAnchor.TOP_LEFT,
    var offsetX: Float = 12f,
    var offsetY: Float = 12f,
    var background: Int = 0xCC12081F.toInt(),
    var elements: MutableList<HudElement> = mutableListOf(),
    var showAnim: HudAnim = HudAnim("show", "fade", 250, 0f, 1f),
    var hideAnim: HudAnim = HudAnim("hide", "fade", 200, 1f, 0f)
)

private data class HudRegistryKey(
    val projectName: String,
    val hudId: String
)

object HudRegistry {

    private val gson = GsonBuilder()
        .setPrettyPrinting()
        .create()

    private val byProjectAndId =
        linkedMapOf<HudRegistryKey, HudDefinition>()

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

    fun reload() {
        byProjectAndId.clear()

        val root = projectsRoot()

        if (!root.isDirectory) {
            return
        }

        val projects = root.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedBy { it.name }
            .orEmpty()

        for (projectDir in projects) {
            val hudDirectory = File(projectDir, "hud")

            if (!hudDirectory.isDirectory) {
                continue
            }

            val files = hudDirectory.listFiles()
                ?.filter {
                    it.isFile &&
                            it.name.endsWith(".json", ignoreCase = true)
                }
                ?.sortedBy { it.name }
                .orEmpty()

            for (file in files) {
                runCatching {
                    val definition = parse(file.readText())
                        ?: return@runCatching

                    definition.project = projectDir.name

                    val key = HudRegistryKey(
                        projectName = definition.project,
                        hudId = definition.id
                    )

                    byProjectAndId[key] = definition
                }.onFailure {
                    ScriptFXLog.warn(
                        "HUD parse failed: ${file.path}: ${it.message}"
                    )
                }
            }
        }

        ScriptFXLog.info(
            "HudRegistry: loaded ${byProjectAndId.size} hud(s)"
        )
    }

    fun list(): List<HudDefinition> =
        byProjectAndId.values.toList()

    fun list(project: String): List<HudDefinition> =
        byProjectAndId.values.filter {
            it.project == project
        }

    /**
     * Получает HUD конкретного проекта.
     */
    fun get(
        project: String,
        id: String
    ): HudDefinition? =
        byProjectAndId[
            HudRegistryKey(
                projectName = project,
                hudId = id
            )
        ]

    /**
     * Совместимый поиск без указания проекта.
     *
     * Возвращает HUD только в том случае, если такой ID
     * существует ровно в одном проекте.
     *
     * При неоднозначности возвращает null.
     */
    fun get(id: String): HudDefinition? =
        resolveHudDefinition(
            definitions = byProjectAndId.values,
            projectName = null,
            id = id
        )

    fun save(def: HudDefinition): Boolean {
        val clean = def.id
            .trim()
            .replace(Regex("[^a-zA-Z0-9_\\-]"), "_")

        if (clean.isEmpty() || def.project.isBlank()) {
            return false
        }

        def.id = clean

        val directory = File(
            File(projectsRoot(), def.project),
            "hud"
        )

        if (!directory.exists() && !directory.mkdirs()) {
            return false
        }

        val file = File(directory, "$clean.json")

        return runCatching {
            file.writeText(toJson(def))

            byProjectAndId[
                HudRegistryKey(def.project, clean)
            ] = def

            true
        }.getOrElse {
            ScriptFXLog.warn(
                "HUD save failed: ${file.path}: ${it.message}"
            )
            false
        }
    }

    /**
     * Удаляет HUD по проекту и ID.
     */
    fun delete(
        project: String,
        id: String
    ): Boolean {
        val key = HudRegistryKey(project, id)
        val definition = byProjectAndId[key] ?: return false

        val file = File(
            File(
                File(projectsRoot(), project),
                "hud"
            ),
            "$id.json"
        )

        if (file.exists() && !file.delete()) {
            return false
        }

        byProjectAndId.remove(key)
        return true
    }

    /**
     * Совместимое удаление без проекта.
     *
     * Не удаляет ничего, если ID неоднозначен.
     */
    fun delete(id: String): Boolean {
        val definition = get(id) ?: return false
        return delete(definition.project, definition.id)
    }

    fun createStub(
        project: String,
        id: String,
        title: String = id
    ): HudDefinition {
        val definition = HudDefinition(
            id = id,
            title = title,
            project = project,
            elements = mutableListOf(
                HudElement(
                    "bg",
                    HudElementType.RECT,
                    0f,
                    0f,
                    220f,
                    120f,
                    color = 0xCC1A1028.toInt()
                ),
                HudElement(
                    "title",
                    HudElementType.TEXT,
                    12f,
                    14f,
                    196f,
                    22f,
                    text = title,
                    fontSize = 14f,
                    color = 0xFFE0D4FF.toInt()
                ),
                HudElement(
                    "body",
                    HudElementType.TEXT,
                    12f,
                    42f,
                    196f,
                    60f,
                    text = "Описание HUD",
                    fontSize = 12f,
                    color = 0xFFB0A0C8.toInt()
                )
            )
        )

        save(definition)
        return definition
    }

    private fun toJson(def: HudDefinition): String {
        val root = JsonObject()

        root.addProperty("id", def.id)
        root.addProperty("title", def.title)
        root.addProperty("width", def.width)
        root.addProperty("height", def.height)
        root.addProperty("anchor", def.anchor.name)
        root.addProperty("offsetX", def.offsetX)
        root.addProperty("offsetY", def.offsetY)
        root.addProperty("background", def.background)

        val elements = JsonArray()

        def.elements.forEach { element ->
            elements.add(JsonObject().apply {
                addProperty("id", element.id)
                addProperty("type", element.type.name)
                addProperty("x", element.x)
                addProperty("y", element.y)
                addProperty("w", element.w)
                addProperty("h", element.h)
                addProperty("text", element.text)
                addProperty("color", element.color)
                addProperty("fontSize", element.fontSize)
                addProperty("imagePath", element.imagePath)
                addProperty("visible", element.visible)
            })
        }

        root.add("elements", elements)

        fun animationObject(animation: HudAnim) =
            JsonObject().apply {
                addProperty("id", animation.id)
                addProperty("type", animation.type)
                addProperty("durationMs", animation.durationMs)
                addProperty("from", animation.from)
                addProperty("to", animation.to)
            }

        root.add("showAnim", animationObject(def.showAnim))
        root.add("hideAnim", animationObject(def.hideAnim))

        return gson.toJson(root)
    }

    private fun parse(text: String): HudDefinition? {
        val root = JsonParser.parseString(text).asJsonObject

        val id = root.get("id")?.asString ?: return null

        val elements = mutableListOf<HudElement>()

        root.getAsJsonArray("elements")?.forEach { jsonElement ->
            val element = jsonElement.asJsonObject

            elements += HudElement(
                id = element.get("id")?.asString ?: "el",
                type = runCatching {
                    HudElementType.valueOf(
                        element.get("type").asString
                    )
                }.getOrDefault(HudElementType.TEXT),
                x = element.get("x")?.asFloat ?: 0f,
                y = element.get("y")?.asFloat ?: 0f,
                w = element.get("w")?.asFloat ?: 100f,
                h = element.get("h")?.asFloat ?: 24f,
                text = element.get("text")?.asString ?: "",
                color = element.get("color")?.asInt
                    ?: 0xFFFFFFFF.toInt(),
                fontSize = element.get("fontSize")?.asFloat ?: 12f,
                imagePath = element.get("imagePath")?.asString ?: "",
                visible = element.get("visible")?.asBoolean ?: true
            )
        }

        fun parseAnimation(
            key: String,
            fallback: HudAnim
        ): HudAnim {
            val animation = root.getAsJsonObject(key)
                ?: return fallback

            return HudAnim(
                id = animation.get("id")?.asString ?: fallback.id,
                type = animation.get("type")?.asString ?: "fade",
                durationMs = animation.get("durationMs")?.asInt ?: 250,
                from = animation.get("from")?.asFloat ?: fallback.from,
                to = animation.get("to")?.asFloat ?: fallback.to
            )
        }

        return HudDefinition(
            id = id,
            title = root.get("title")?.asString ?: id,
            width = root.get("width")?.asFloat ?: 220f,
            height = root.get("height")?.asFloat ?: 120f,
            anchor = runCatching {
                HudAnchor.valueOf(root.get("anchor").asString)
            }.getOrDefault(HudAnchor.TOP_LEFT),
            offsetX = root.get("offsetX")?.asFloat ?: 12f,
            offsetY = root.get("offsetY")?.asFloat ?: 12f,
            background = root.get("background")?.asInt
                ?: 0xCC12081F.toInt(),
            elements = elements,
            showAnim = parseAnimation(
                "showAnim",
                HudAnim("show", "fade", 250, 0f, 1f)
            ),
            hideAnim = parseAnimation(
                "hideAnim",
                HudAnim("hide", "fade", 200, 1f, 0f)
            )
        )
    }
}

/**
 * Разрешает HUD по проекту.
 *
 * При отсутствии projectName допускает только уникальный ID.
 */
internal fun resolveHudDefinition(
    definitions: Collection<HudDefinition>,
    projectName: String?,
    id: String
): HudDefinition? {
    val project = projectName
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    val matches = definitions.filter { definition ->
        definition.id == id &&
                (project == null || definition.project == project)
    }

    return matches.singleOrNull()
}
