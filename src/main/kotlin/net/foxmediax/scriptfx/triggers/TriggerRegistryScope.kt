package net.foxmediax.scriptfx.triggers

internal data class TriggerRegistryReference(
    val projectName: String,
    val triggerId: String
)

internal fun normalizeTriggerProjectName(
    projectName: String?
): String? {
    val value = projectName
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: return null

    if (value == "." || value == "..") return null

    if (
        value.any {
            it == '/' ||
                    it == '\\' ||
                    it == '\u0000' ||
                    it in "<>:\"|?*"
        }
    ) {
        return null
    }

    return value
}

internal fun normalizeTriggerId(id: String?): String? {
    val value = id
        ?.trim()
        ?.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
        ?.takeIf { it.isNotEmpty() }
        ?: return null

    return value
}

/**
 * Поддерживает:
 * - короткий ID с указанным проектом;
 * - project/id;
 * - короткий ID без проекта — для последующего уникального поиска.
 */
internal fun parseTriggerRegistryReference(
    projectName: String?,
    id: String
): TriggerRegistryReference? {
    val normalizedId = id.trim()
    if (normalizedId.isEmpty()) return null

    val currentProject = normalizeTriggerProjectName(projectName)
    val separatorIndex = normalizedId.indexOf('/')

    if (separatorIndex >= 0) {
        if (
            separatorIndex == 0 ||
            separatorIndex == normalizedId.lastIndex
        ) {
            return null
        }

        val requestedProject = normalizeTriggerProjectName(
            normalizedId.substring(0, separatorIndex)
        ) ?: return null

        val triggerId = normalizedId.substring(separatorIndex + 1)
            .trim()
            .takeIf { it.isNotEmpty() }
            ?: return null

        if (
            currentProject != null &&
            currentProject != requestedProject
        ) {
            return null
        }

        return TriggerRegistryReference(
            projectName = requestedProject,
            triggerId = triggerId
        )
    }

    if (currentProject != null) {
        return TriggerRegistryReference(
            projectName = currentProject,
            triggerId = normalizedId
        )
    }

    return null
}

/**
 * Разрешает определение триггера.
 *
 * При известном проекте ищет только в нём.
 * Без проекта допускает только единственное совпадение ID.
 */
internal fun resolveTriggerDefinition(
    definitions: Collection<TriggerDefinition>,
    projectName: String?,
    id: String
): TriggerDefinition? {
    val reference = parseTriggerRegistryReference(
        projectName = projectName,
        id = id
    )

    if (reference != null) {
        return definitions.singleOrNull {
            it.project == reference.projectName &&
                    it.id == reference.triggerId
        }
    }

    if (id.contains('/')) {
        return null
    }

    val normalizedId = id.trim()
    if (normalizedId.isEmpty()) return null

    return definitions.singleOrNull {
        it.id == normalizedId
    }
}