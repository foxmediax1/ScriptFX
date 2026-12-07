
package net.foxmediax.scriptfx.media

internal data class MediaPlaybackKey(
    val projectName: String,
    val mediaId: String
)

/**
 * Разрешает ключ ожидаемого просмотра.
 *
 * Если projectName не задан, допускается только один ключ
 * с таким mediaId.
 *
 * Также поддерживается формат project/id.
 */
internal fun resolveMediaPlaybackKey(
    keys: Collection<MediaPlaybackKey>,
    projectName: String?,
    id: String
): MediaPlaybackKey? {
    val normalizedId = id
        .removeSurrounding("\"")
        .trim()

    if (normalizedId.isEmpty()) {
        return null
    }

    val requestedProject = projectName
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    val separatorIndex = normalizedId.indexOf('/')

    val targetProject: String?
    val targetId: String

    if (separatorIndex > 0 && separatorIndex < normalizedId.lastIndex) {
        targetProject = normalizedId.substring(0, separatorIndex)
        targetId = normalizedId.substring(separatorIndex + 1)

        if (
            requestedProject != null &&
            requestedProject != targetProject
        ) {
            return null
        }
    } else {
        targetProject = requestedProject
        targetId = normalizedId
    }

    if (targetId.isBlank()) {
        return null
    }

    return keys.filter { key ->
        key.mediaId == targetId &&
                (
                        targetProject == null ||
                                key.projectName == targetProject
                        )
    }.singleOrNull()
}
