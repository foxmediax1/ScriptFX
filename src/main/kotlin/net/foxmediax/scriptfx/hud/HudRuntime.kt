
package net.foxmediax.scriptfx.client.hud

import net.fabricmc.api.EnvType
import net.fabricmc.api.Environment
import net.foxmediax.scriptfx.hud.HudDefinition
import net.foxmediax.scriptfx.hud.HudRegistry
import net.foxmediax.scriptfx.network.HudPayload
import java.util.concurrent.ConcurrentHashMap

internal data class HudRuntimeKey(
    val projectName: String,
    val hudId: String
)

@Environment(EnvType.CLIENT)
object HudRuntime {

    data class Active(
        var def: HudDefinition,
        var alpha: Float = 0f,
        var closing: Boolean = false,
        var animStartMs: Long = System.currentTimeMillis()
    )

    private val active =
        linkedMapOf<HudRuntimeKey, Active>()

    private val textOverrides =
        ConcurrentHashMap<
                HudRuntimeKey,
                ConcurrentHashMap<String, String>
                >()

    fun handlePayload(payload: HudPayload) {
        val project = payload.projectName
            .takeIf { it.isNotBlank() }

        when (payload.action) {
            HudPayload.ON -> show(payload.hudId, project)

            HudPayload.OFF -> hide(payload.hudId, project)

            HudPayload.OFF_ALL -> hideAll()

            HudPayload.SET -> setText(
                hudId = payload.hudId,
                elementId = payload.elementId,
                text = payload.text,
                projectName = project
            )
        }
    }

    fun show(
        id: String,
        projectName: String? = null
    ) {
        val project = projectName
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        var definition = resolveDefinition(id, project)

        if (definition == null) {
            HudRegistry.reload()
            definition = resolveDefinition(id, project)
        }

        val resolved = definition ?: return

        val key = HudRuntimeKey(
            projectName = resolved.project,
            hudId = resolved.id
        )

        active[key] = Active(
            def = resolved,
            alpha = 0f,
            closing = false,
            animStartMs = System.currentTimeMillis()
        )
    }

    private fun resolveDefinition(
        id: String,
        projectName: String?
    ): HudDefinition? {
        return if (projectName != null) {
            HudRegistry.get(projectName, id)
        } else {
            HudRegistry.get(id)
        }
    }

    fun hide(
        id: String,
        projectName: String? = null
    ) {
        val key = resolveKey(id, projectName) ?: return
        markClosing(key)
    }

    private fun markClosing(key: HudRuntimeKey) {
        val element = active[key] ?: return

        element.closing = true
        element.animStartMs = System.currentTimeMillis()
    }

    fun hideAll() {
        active.keys.toList().forEach { key ->
            markClosing(key)
        }
    }

    fun setText(
        hudId: String,
        elementId: String,
        text: String,
        projectName: String? = null
    ) {
        if (hudId.isBlank() || elementId.isBlank()) {
            return
        }

        val key = resolveKey(hudId, projectName) ?: return

        textOverrides.getOrPut(key) {
            ConcurrentHashMap()
        }[elementId] = text
    }

    fun textFor(
        projectName: String,
        hudId: String,
        elementId: String,
        fallback: String
    ): String {
        val key = HudRuntimeKey(
            projectName = projectName,
            hudId = hudId
        )

        return textOverrides[key]?.get(elementId) ?: fallback
    }

    /**
     * Совместимый вариант поиска текста без проекта.
     * При неоднозначном ID возвращает fallback.
     */
    fun textFor(
        hudId: String,
        elementId: String,
        fallback: String
    ): String {
        val key = resolveKey(hudId, null) ?: return fallback
        return textOverrides[key]?.get(elementId) ?: fallback
    }

    private fun resolveKey(
        hudId: String,
        projectName: String?
    ): HudRuntimeKey? {
        val project = projectName
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        if (project != null) {
            return HudRuntimeKey(project, hudId)
        }

        val activeMatches = active.keys.filter {
            it.hudId == hudId
        }

        if (activeMatches.size == 1) {
            return activeMatches.first()
        }

        if (activeMatches.size > 1) {
            return null
        }

        val definition = HudRegistry.get(hudId) ?: return null

        return HudRuntimeKey(
            projectName = definition.project,
            hudId = definition.id
        )
    }

    /**
     * Перечитывает определения HUD и обновляет уже активные элементы.
     * Удалённые HUD исключаются из активного состояния.
     */
    fun reloadDefinitions() {
        HudRegistry.reload()

        refreshActiveHudDefinitions(
            active = active,
            resolve = { projectName, hudId ->
                HudRegistry.get(projectName, hudId)
            }
        )
    }

    fun clear() {
        active.clear()
        textOverrides.clear()
    }

    fun tick() {
        val now = System.currentTimeMillis()
        val remove = mutableListOf<HudRuntimeKey>()

        for ((key, element) in active) {
            val animation = if (element.closing) {
                element.def.hideAnim
            } else {
                element.def.showAnim
            }

            val duration = animation.durationMs.coerceAtLeast(1)

            val progress = (
                    (now - element.animStartMs).toFloat() / duration
                    ).coerceIn(0f, 1f)

            element.alpha = animation.from +
                    (animation.to - animation.from) *
                    ease(progress, animation.type)

            if (element.closing && progress >= 1f) {
                remove += key
            }

            if (!element.closing && progress >= 1f) {
                element.alpha = animation.to
            }
        }

        remove.forEach { key ->
            active.remove(key)
        }
    }

    private fun ease(
        progress: Float,
        type: String
    ): Float =
        when (type) {
            "slide", "scale" ->
                progress * progress * (3f - 2f * progress)

            else -> progress
        }

    fun visible(): Collection<Active> =
        active.values
}

/**
 * Обновляет определения уже активных HUD.
 *
 * Разрешение выполняется по паре projectName + hudId.
 */
internal fun refreshActiveHudDefinitions(
    active: MutableMap<HudRuntimeKey, HudRuntime.Active>,
    resolve: (
        projectName: String,
        hudId: String
    ) -> HudDefinition?
) {
    val iterator = active.entries.iterator()

    while (iterator.hasNext()) {
        val entry = iterator.next()
        val key = entry.key

        val updatedDefinition = resolve(
            key.projectName,
            key.hudId
        )

        if (updatedDefinition == null) {
            iterator.remove()
        } else {
            entry.value.def = updatedDefinition
        }
    }
}
