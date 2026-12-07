
package net.foxmediax.scriptfx.client.media

/**
 * Удаляет записи видеокэша конкретного проекта.
 *
 * Формат ключа: projectName/videoId.
 * Соседние проекты с похожими именами не затрагиваются.
 */
internal fun <T> evictProjectVideoFrameCache(
    cache: MutableMap<String, T>,
    projectName: String
): Int {
    val project = projectName.trim()
    if (project.isEmpty()) return 0

    val prefix = "$project/"

    val keysToRemove = cache.keys.filter {
        it.startsWith(prefix)
    }

    keysToRemove.forEach { key ->
        cache.remove(key)
    }

    return keysToRemove.size
}
