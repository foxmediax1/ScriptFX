
package net.foxmediax.scriptfx

import com.mojang.blaze3d.platform.InputConstants
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper
import net.minecraft.client.KeyMapping
import net.minecraft.resources.Identifier
import org.lwjgl.glfw.GLFW

object ScriptFXKeybinds {

    private val CATEGORY = KeyMapping.Category.register(
        Identifier.fromNamespaceAndPath(
            ScriptFX.MOD_ID,
            "main"
        )
    )

    /**
     * Открывает минимальную runtime-панель ScriptFX.
     *
     * По умолчанию клавиша "=".
     */
    val openControlPanel: KeyMapping =
        KeyMappingHelper.registerKeyMapping(
            KeyMapping(
                "key.scriptfx.open_control_panel",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_EQUAL,
                CATEGORY
            )
        )
}
