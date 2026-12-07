
package net.foxmediax.scriptfx.quest

/**
 * Переносит старые ключи questId в формат projectName/questId.
 *
 * Состояние переносится только при однозначном определении проекта.
 * При неоднозначности или конфликте существующих записей
 * старая запись сохраняется без изменений.
 */
internal fun migrateLegacyQuestStates(
    states: MutableMap<String, PlayerQuest>,
    resolveProject: (String) -> String?
): Int {
    val legacyEntries = states.entries
        .filter {
            parseQuestStateStorageKey(it.key) == null
        }
        .map { it.key to it.value }

    var migrated = 0

    for ((legacyId, questState) in legacyEntries) {
        val project = resolveProject(legacyId)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: continue

        val scopedKey = questStateStorageKey(
            project,
            legacyId
        )

        // Не перезаписываем уже существующее проектное состояние.
        if (states.containsKey(scopedKey)) {
            continue
        }

        states[scopedKey] = questState
        states.remove(legacyId)
        migrated++
    }

    return migrated
}
