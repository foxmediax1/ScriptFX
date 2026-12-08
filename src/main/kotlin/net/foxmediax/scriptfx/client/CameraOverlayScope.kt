
package net.foxmediax.scriptfx.client

/**
 * Нормализует область экранных эффектов камеры.
 *
 * Пустое значение означает общую область совместимости.
 */
internal fun cameraOverlayProjectKey(projectName: String?): String =
    projectName
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        .orEmpty()

/**
 * Удаляет состояние конкретного проекта.
 *
 * Если projectName пустой, очищается вся карта состояний.
 */
internal fun <T> resetCameraOverlayScope(
    states: MutableMap<String, T>,
    projectName: String?
) {
    val key = cameraOverlayProjectKey(projectName)

    if (key.isEmpty()) {
        states.clear()
    } else {
        states.remove(key)
    }
}
