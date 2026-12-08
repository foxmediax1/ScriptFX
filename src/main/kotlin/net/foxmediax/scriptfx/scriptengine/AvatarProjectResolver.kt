package net.foxmediax.scriptfx.scriptengine

import java.io.File

internal data class AvatarProjectCandidate(
    val projectName: String,
    val file: File
)

/**
 * Разрешает аватар внутри проекта.
 *
 * Без projectName допускает только единственный файл
 * с таким именем среди всех проектов.
 */
internal fun resolveAvatarProjectCandidate(
    candidates: Collection<AvatarProjectCandidate>,
    projectName: String?
): AvatarProjectCandidate? {
    val requestedProject = projectName
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    if (requestedProject != null) {
        if (
            requestedProject == "." ||
            requestedProject == ".." ||
            requestedProject.contains('/') ||
            requestedProject.contains('\\') ||
            requestedProject.contains(':') ||
            requestedProject.contains('\u0000')
        ) {
            return null
        }

        return candidates.singleOrNull {
            it.projectName == requestedProject
        }
    }

    return candidates.singleOrNull()
}