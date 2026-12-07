
package net.foxmediax.scriptfx.client

import net.foxmediax.scriptfx.client.hud.HudRuntime
import net.foxmediax.scriptfx.client.media.VideoPlayer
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
        val project = projectId.trim()

        if (project.isEmpty()) {
            ScriptFXLog.warn(
                "Обновление ресурсов пропущено: пустой ID проекта."
            )
            return
        }

        // Заново читаем аудио и видео из папок проектов.
        MediaRegistry.reload()

        // Удаляем извлечённое аудио только обновлённого проекта.
        MediaRegistry.clearCacheSounds(project)

        // Следующий запуск MP4 заново построит список кадров.
        VideoPlayer.invalidateProjectCache(project)

        // Обновляем определения частиц.
        ParticleRegistry.reload()

        // Обновляем определения активных HUD.
        HudRuntime.reloadDefinitions()

        // Изображения HUD должны загрузиться заново.
        HudOverlay.clearTextures()

        // Следующая отрисовка NPC повторно проверит исходные ресурсы.
        LocalNpcAssets.clear()

        ScriptFXLog.info(
            "Клиентские ресурсы проекта '$project' обновлены после синхронизации."
        )
    }
}
