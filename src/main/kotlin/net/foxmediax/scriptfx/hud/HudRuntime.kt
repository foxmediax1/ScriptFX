package net.foxmediax.scriptfx.client.hud

import net.fabricmc.api.EnvType
import net.fabricmc.api.Environment
import net.foxmediax.scriptfx.hud.HudDefinition
import net.foxmediax.scriptfx.hud.HudRegistry
import net.foxmediax.scriptfx.network.HudPayload
import java.util.concurrent.ConcurrentHashMap

@Environment(EnvType.CLIENT)
object HudRuntime {

    data class Active(
        var def: HudDefinition,
        var alpha: Float = 0f,
        var closing: Boolean = false,
        var animStartMs: Long = System.currentTimeMillis()
    )

    private val active = linkedMapOf<String, Active>()

    /**
     * Runtime-текст:
     * hudId -> (elementId -> text).
     *
     * Не записывается в JSON.
     */
    private val textOverrides =
        ConcurrentHashMap<String, ConcurrentHashMap<String, String>>()

    fun handlePayload(payload: HudPayload) {
        when (payload.action) {
            HudPayload.ON -> show(payload.hudId)
            HudPayload.OFF -> hide(payload.hudId)
            HudPayload.OFF_ALL -> hideAll()
            HudPayload.SET -> setText(
                payload.hudId,
                payload.elementId,
                payload.text
            )
        }
    }

    fun show(id: String) {
        var definition = HudRegistry.get(id)

        if (definition == null) {
            HudRegistry.reload()
            definition = HudRegistry.get(id)
        }

        if (definition == null) {
            return
        }

        active[id] = Active(
            def = definition,
            alpha = 0f,
            closing = false,
            animStartMs = System.currentTimeMillis()
        )
    }

    fun hide(id: String) {
        val element = active[id] ?: return

        element.closing = true
        element.animStartMs = System.currentTimeMillis()
    }

    fun hideAll() {
        active.keys.toList().forEach {
            hide(it)
        }
    }

    fun setText(
        hudId: String,
        elementId: String,
        text: String
    ) {
        if (hudId.isBlank() || elementId.isBlank()) {
            return
        }

        textOverrides.getOrPut(hudId) {
            ConcurrentHashMap()
        }[elementId] = text
    }

    fun textFor(
        hudId: String,
        elementId: String,
        fallback: String
    ): String =
        textOverrides[hudId]?.get(elementId) ?: fallback

    /**
     * Перечитывает определения HUD и обновляет уже активные элементы.
     *
     * Если HUD удалён из проекта, он удаляется из активного состояния.
     */
    fun reloadDefinitions() {
        HudRegistry.reload()

        refreshActiveHudDefinitions(
            active = active,
            resolve = HudRegistry::get
        )
    }

    fun clear() {
        active.clear()
        textOverrides.clear()
    }

    fun tick() {
        val now = System.currentTimeMillis()
        val remove = mutableListOf<String>()

        for ((id, element) in active) {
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
                remove += id
            }

            if (!element.closing && progress >= 1f) {
                element.alpha = animation.to
            }
        }

        remove.forEach {
            active.remove(it)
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
 * Вынесено отдельно для независимого тестирования.
 */
internal fun refreshActiveHudDefinitions(
    active: MutableMap<String, HudRuntime.Active>,
    resolve: (String) -> HudDefinition?
) {
    val iterator = active.entries.iterator()

    while (iterator.hasNext()) {
        val entry = iterator.next()
        val updatedDefinition = resolve(entry.key)

        if (updatedDefinition == null) {
            iterator.remove()
        } else {
            entry.value.def = updatedDefinition
        }
    }
}