package net.foxmediax.scriptfx.client

import net.foxmediax.scriptfx.client.hud.HudRuntime
import net.foxmediax.scriptfx.hud.HudOverlay
import net.foxmediax.scriptfx.media.MediaRegistry
import net.foxmediax.scriptfx.particles.ParticleRegistry
import net.foxmediax.scriptfx.scriptengine.ScriptFXLog

/**
 * Обновляет клиентские ресурсы после успешной синхронизации
 * проекта ScriptFX с игровым сервером.
 *
 * Вызывается из клиентского потока Minecraft.
 */
object ClientProjectResourceRefresher {

    fun reloadAfterSync(projectId: String) {
        // Звуки и видео.
        MediaRegistry.reload()

        // Определения частиц.
        ParticleRegistry.reload()

        // Определения HUD, включая уже отображаемые элементы.
        HudRuntime.reloadDefinitions()

        // Изображения HUD должны загрузиться заново.
        HudOverlay.clearTextures()

        // Следующая отрисовка NPC повторно проверит исходные ресурсы.
        LocalNpcAssets.clear()

        ScriptFXLog.info(
            "Клиентские ресурсы проекта '$projectId' обновлены после синхронизации."
        )
    }
}