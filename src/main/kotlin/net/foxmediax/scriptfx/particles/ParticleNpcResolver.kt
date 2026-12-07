
package net.foxmediax.scriptfx.client.particles

/**
 * Проверяет, принадлежит ли эмиттер указанной области проекта.
 *
 * Пустой projectName означает совместимый режим без ограничения проекта.
 */
internal fun matchesParticleProject(
    emitterProjectName: String,
    projectName: String?
): Boolean {
    val requestedProject = projectName
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: return true

    return emitterProjectName == requestedProject
}

/**
 * Ищет NPC по ID и проекту.
 *
 * Если проект не задан, NPC должен быть единственным среди всех
 * кандидатов с таким ID. Неоднозначный результат не выбирается.
 */
internal fun <T> resolveParticleNpc(
    candidates: Iterable<T>,
    npcId: String,
    projectName: String? = null,
    npcIdOf: (T) -> String,
    projectNameOf: (T) -> String
): T? {
    if (npcId.isBlank()) return null

    val requestedProject = projectName
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    val matches = candidates.filter { candidate ->
        npcIdOf(candidate) == npcId &&
                (
                        requestedProject == null ||
                                projectNameOf(candidate) == requestedProject
                        )
    }

    return matches.singleOrNull()
}
