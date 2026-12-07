package net.foxmediax.scriptfx.nodes

internal data class NodeGraphReference(
    val projectName: String,
    val graphId: String
)

/**
 * Разбирает ссылку на граф.
 *
 * Поддерживает:
 * - короткий ID при наличии projectName;
 * - project/id;
 * - короткий ID без проекта — оставляет разрешение на поиск
 *   единственного совпадения в resolveNodeGraph().
 */
internal fun parseNodeGraphReference(
    projectName: String?,
    id: String
): NodeGraphReference? {
    val normalizedId = id.trim()
    if (normalizedId.isEmpty()) return null

    val currentProject = projectName
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    val separatorIndex = normalizedId.indexOf('/')

    if (separatorIndex >= 0) {
        if (
            separatorIndex == 0 ||
            separatorIndex == normalizedId.lastIndex
        ) {
            return null
        }

        val requestedProject = normalizedId.substring(0, separatorIndex)
        val graphId = normalizedId.substring(separatorIndex + 1)

        if (
            currentProject != null &&
            currentProject != requestedProject
        ) {
            return null
        }

        return NodeGraphReference(
            projectName = requestedProject,
            graphId = graphId
        )
    }

    if (currentProject != null) {
        return NodeGraphReference(
            projectName = currentProject,
            graphId = normalizedId
        )
    }

    return null
}

/**
 * Разрешает граф с учётом проекта.
 *
 * Если проект не указан, граф возвращается только при уникальном ID.
 */
internal fun resolveNodeGraph(
    graphs: Collection<NodeGraph>,
    projectName: String?,
    id: String
): NodeGraph? {
    val normalizedId = id.trim()
    if (normalizedId.isEmpty()) return null

    if (normalizedId.contains('/')) {
        val reference = parseNodeGraphReference(
            projectName = projectName,
            id = normalizedId
        ) ?: return null

        return graphs.singleOrNull {
            it.project == reference.projectName &&
                    it.id == reference.graphId
        }
    }

    val currentProject = projectName
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    if (currentProject != null) {
        return graphs.singleOrNull {
            it.project == currentProject &&
                    it.id == normalizedId
        }
    }

    return graphs.singleOrNull {
        it.id == normalizedId
    }
}

/**
 * Внутреннее имя запущенного графа.
 *
 * Один и тот же ID в разных проектах получает разные имена.
 */
internal fun nodeGraphRunnerName(
    projectName: String,
    graphId: String
): String =
    "graph:${projectName.trim()}/${graphId.trim()}"