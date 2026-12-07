package net.foxmediax.scriptfx.scriptengine

internal fun normalizeCutsceneProjectName(projectName: String?): String? =
    projectName
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

/**
 * Катсценой может управлять только скрипт из проекта-владельца.
 *
 * null разрешён только для катсцен, запущенных без проекта.
 */
internal fun cutsceneProjectMatches(
    activeProject: String?,
    requestedProject: String?
): Boolean =
    normalizeCutsceneProjectName(activeProject) ==
            normalizeCutsceneProjectName(requestedProject)