
package net.foxmediax.scriptfx.quest

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.foxmediax.scriptfx.network.QuestSyncPayload
import net.foxmediax.scriptfx.network.QuestToastPayload
import net.foxmediax.scriptfx.scriptengine.ScriptFXLog
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.storage.LevelResource
import java.nio.file.Path
import java.util.UUID
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.math.max

/** Состояние одного квеста игрока. */
class PlayerQuest(
    var status: String = "active",
    var progress: MutableMap<String, Int> = mutableMapOf()
)

/** Серверная логика квестов. */
object QuestManager {

    private val gson =
        GsonBuilder().setPrettyPrinting().create()

    private val mapType =
        object : TypeToken<MutableMap<String, PlayerQuest>>() {}.type

    /**
     * UUID игрока -> состояния по ключу projectName/questId.
     */
    private val states =
        HashMap<UUID, MutableMap<String, PlayerQuest>>()

    // ---------------------------------------------------------------- хранение

    private fun file(
        server: MinecraftServer,
        id: UUID
    ): Path =
        server.getWorldPath(LevelResource.ROOT)
            .resolve("scriptfx/quests/$id.json")

    private fun stateOf(
        player: ServerPlayer
    ): MutableMap<String, PlayerQuest> =
        states.getOrPut(player.uuid) {
            load(player)
        }

    private fun load(
        player: ServerPlayer
    ): MutableMap<String, PlayerQuest> {
        val stateFile = file(
            player.level().server,
            player.uuid
        )

        if (!stateFile.exists()) {
            return mutableMapOf()
        }

        val loaded = runCatching {
            gson.fromJson<MutableMap<String, PlayerQuest>>(
                stateFile.readText(),
                mapType
            ) ?: mutableMapOf()
        }.getOrElse {
            ScriptFXLog.warn(
                "Квесты игрока ${player.uuid}: " +
                        "не удалось прочитать файл (${it.message})"
            )
            mutableMapOf()
        }

        // Старые ключи без проекта переносим только при уникальном ID.
        val migrated = migrateLegacyQuestStates(loaded) { legacyId ->
            QuestRegistry.findById(null, legacyId)?.first
        }

        if (migrated > 0) {
            ScriptFXLog.info(
                "Квесты игрока ${player.uuid}: " +
                        "перенесено старых записей — $migrated"
            )

            writeState(player, loaded)
        }

        return loaded
    }

    private fun persist(player: ServerPlayer) {
        writeState(
            player,
            stateOf(player)
        )
    }

    private fun writeState(
        player: ServerPlayer,
        state: Map<String, PlayerQuest>
    ) {
        val stateFile = file(
            player.level().server,
            player.uuid
        )

        runCatching {
            stateFile.parent.createDirectories()
            stateFile.writeText(gson.toJson(state))
        }.onFailure {
            ScriptFXLog.warn(
                "Квесты игрока ${player.uuid}: " +
                        "не удалось сохранить (${it.message})"
            )
        }
    }

    private fun stateKey(
        projectName: String,
        questId: String
    ): String =
        questStateStorageKey(projectName, questId)

    // ---------------------------------------------------------------- события

    fun onJoin(player: ServerPlayer) {
        sync(player)
    }

    fun onLeave(id: UUID) {
        states.remove(id)
    }

    fun resyncAll(server: MinecraftServer) {
        server.playerList.players.forEach { player ->
            sync(player)
        }
    }

    // ---------------------------------------------------------------- действия

    fun start(
        player: ServerPlayer,
        questId: String,
        projectName: String? = null
    ): Boolean {
        val resolved = definition(questId, projectName)
            ?: return false

        val (project, def) = resolved
        val key = stateKey(project, def.id)
        val state = stateOf(player)

        if (state[key]?.status == "active") {
            return false
        }

        state[key] = PlayerQuest("active")

        persist(player)
        sync(player)

        toast(
            player,
            "started",
            def.title,
            def.objectives.firstOrNull()?.text.orEmpty()
        )

        return true
    }

    fun progress(
        player: ServerPlayer,
        questId: String,
        objectiveId: String,
        amount: Int,
        projectName: String? = null
    ): Boolean {
        val resolved = definition(questId, projectName)
            ?: return false

        val (project, def) = resolved
        val quest = stateOf(player)[stateKey(project, def.id)]
            ?.takeIf { it.status == "active" }
            ?: return false

        val objective = def.objectives.firstOrNull {
            it.id == objectiveId
        }

        if (objective == null) {
            ScriptFXLog.warn(
                "quest_progress: у квеста " +
                        "'$project/${def.id}' нет цели '$objectiveId'"
            )
            return false
        }

        if (!canProgress(def, quest, objectiveId)) {
            ScriptFXLog.info(
                "quest_progress: '$objectiveId' закрыта " +
                        "(нужны предыдущие цели по графу)"
            )
            return false
        }

        val target = max(1, objective.target)
        val old = quest.progress[objectiveId] ?: 0
        val updated = (old + amount).coerceIn(0, target)

        if (updated == old) {
            return false
        }

        quest.progress[objectiveId] = updated

        persist(player)
        sync(player)

        val line = if (target > 1) {
            "${objective.text} ($updated/$target)"
        } else {
            objective.text
        }

        toast(
            player,
            "updated",
            def.title,
            if (updated >= target) "✔ $line" else line
        )

        return true
    }

    fun complete(
        player: ServerPlayer,
        questId: String,
        projectName: String? = null
    ): Boolean {
        val resolved = definition(questId, projectName)
            ?: return false

        val (project, def) = resolved
        val quest = stateOf(player)[stateKey(project, def.id)]
            ?.takeIf { it.status == "active" }
            ?: return false

        quest.status = "completed"

        def.objectives.forEach {
            quest.progress[it.id] = max(1, it.target)
        }

        persist(player)
        sync(player)
        toast(player, "completed", def.title, "")

        return true
    }

    fun fail(
        player: ServerPlayer,
        questId: String,
        projectName: String? = null
    ): Boolean {
        val resolved = definition(questId, projectName)
            ?: return false

        val (project, def) = resolved
        val quest = stateOf(player)[stateKey(project, def.id)]
            ?.takeIf { it.status == "active" }
            ?: return false

        quest.status = "failed"

        persist(player)
        sync(player)
        toast(player, "failed", def.title, "")

        return true
    }

    /** none / active / completed / failed */
    fun statusOf(
        player: ServerPlayer,
        questId: String,
        projectName: String? = null
    ): String {
        val resolved = definition(questId, projectName)
            ?: return "none"

        val (project, def) = resolved

        return stateOf(player)[stateKey(project, def.id)]
            ?.status
            ?: "none"
    }

    fun canProgress(
        player: ServerPlayer,
        questId: String,
        objectiveId: String,
        projectName: String? = null
    ): Boolean {
        val resolved = definition(questId, projectName)
            ?: return false

        val (project, def) = resolved

        val quest = stateOf(player)[stateKey(project, def.id)]
            ?: return false

        return canProgress(def, quest, objectiveId)
    }

    private fun canProgress(
        definition: QuestDefinition,
        quest: PlayerQuest,
        objectiveId: String
    ): Boolean {
        if (quest.status != "active") {
            return false
        }

        val objectiveExists = definition.objectives.any {
            it.id == objectiveId
        }

        if (!objectiveExists) {
            return false
        }

        val parents = definition.edges
            .filter { it.to == objectiveId }
            .map { it.from }

        if (parents.isEmpty()) {
            return true
        }

        return parents.all { parentId ->
            val parentObjective =
                definition.objectives.find { it.id == parentId }

            val required = max(
                1,
                parentObjective?.target ?: 1
            )

            (quest.progress[parentId] ?: 0) >= required
        }
    }

    // ---------------------------------------------------------------- разрешение

    private fun definition(
        questId: String,
        projectName: String?
    ): Pair<String, QuestDefinition>? {
        val resolved = QuestRegistry.findById(
            projectName,
            questId
        )

        if (resolved == null) {
            ScriptFXLog.warn(
                "Квест '$questId' не найден или его ID неоднозначен " +
                        "(проект: '${projectName ?: "не указан"}')"
            )
        }

        return resolved
    }

    // ---------------------------------------------------------------- сеть

    fun sync(player: ServerPlayer) {
        val array = JsonArray()

        for ((storageKey, quest) in stateOf(player)) {
            val parsedKey = parseQuestStateStorageKey(storageKey)

            val resolved = if (parsedKey != null) {
                QuestRegistry.get(
                    parsedKey.projectName,
                    parsedKey.questId
                )?.let {
                    parsedKey.projectName to it
                }
            } else {
                // Старое состояние показываем только при уникальном ID.
                QuestRegistry.findById(null, storageKey)
            } ?: continue

            val (project, def) = resolved

            val objectJson = JsonObject().apply {
                addProperty("id", def.id)
                addProperty("projectName", project)
                addProperty(
                    "title",
                    def.title.ifBlank { def.id }
                )
                addProperty("description", def.description)
                addProperty("status", quest.status)

                val objectives = JsonArray()

                for (objective in def.objectives) {
                    objectives.add(
                        JsonObject().apply {
                            addProperty("id", objective.id)
                            addProperty("text", objective.text)
                            addProperty(
                                "target",
                                max(1, objective.target)
                            )
                            addProperty(
                                "progress",
                                quest.progress[objective.id] ?: 0
                            )
                        }
                    )
                }

                add("objectives", objectives)
            }

            array.add(objectJson)
        }

        ServerPlayNetworking.send(
            player,
            QuestSyncPayload(array.toString())
        )
    }

    private fun toast(
        player: ServerPlayer,
        kind: String,
        title: String,
        text: String
    ) {
        ServerPlayNetworking.send(
            player,
            QuestToastPayload(kind, title, text)
        )
    }
}
