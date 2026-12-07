
package net.foxmediax.scriptfx.quest

/**
 * Проектная идентичность сохранённого состояния квеста.
 */
internal data class QuestStateKey(
    val projectName: String,
    val questId: String
)

/**
 * Формат ключа в сохранении игрока:
 *
 * projectName/questId
 */
internal fun questStateStorageKey(
    projectName: String,
    questId: String
): String {
    require(projectName.isNotBlank()) {
        "projectName cannot be blank"
    }

    require(questId.isNotBlank()) {
        "questId cannot be blank"
    }

    return "$projectName/$questId"
}

internal fun parseQuestStateStorageKey(
    storageKey: String
): QuestStateKey? {
    val value = storageKey.trim()
    val separator = value.indexOf('/')

    if (separator <= 0 || separator >= value.lastIndex) {
        return null
    }

    val project = value.substring(0, separator)
    val questId = value.substring(separator + 1)

    if (project.isBlank() || questId.isBlank()) {
        return null
    }

    return QuestStateKey(
        projectName = project,
        questId = questId
    )
}
