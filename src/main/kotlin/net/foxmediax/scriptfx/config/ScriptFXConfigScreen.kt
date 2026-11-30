
package net.foxmediax.scriptfx.config

import net.foxmediax.scriptfx.client.ScriptFXLauncherScreen
import net.minecraft.client.gui.screens.Screen

object ScriptFXConfigScreen {

    /**
     * Точка входа в минимальную runtime-панель ScriptFX.
     * Полные настройки редактора находятся во внешней Studio.
     */
    fun build(parent: Screen): Screen = ScriptFXLauncherScreen()
}
