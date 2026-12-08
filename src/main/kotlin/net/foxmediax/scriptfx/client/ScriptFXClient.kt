
package net.foxmediax.scriptfx.client

import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.foxmediax.scriptfx.ScriptFX
import net.foxmediax.scriptfx.ScriptFXKeybinds
import net.foxmediax.scriptfx.client.hud.HudRuntime
import net.foxmediax.scriptfx.client.particles.AaaParticleBridge
import net.foxmediax.scriptfx.client.particles.ParticleRuntime
import net.foxmediax.scriptfx.client.particles.ParticleWorldRenderer
import net.foxmediax.scriptfx.client.vfx.VfxBridge
import net.foxmediax.scriptfx.config.ScriptFXConfig
import net.foxmediax.scriptfx.hud.HudOverlay
import net.foxmediax.scriptfx.hud.HudRegistry
import net.foxmediax.scriptfx.network.CameraPayload
import net.foxmediax.scriptfx.network.HudPayload
import net.foxmediax.scriptfx.network.MediaPayload
import net.foxmediax.scriptfx.network.NpcDialogOpenPayload
import net.foxmediax.scriptfx.network.NpcInteractListenPayload
import net.foxmediax.scriptfx.network.ParticlePayload
import net.foxmediax.scriptfx.network.QuestSyncPayload
import net.foxmediax.scriptfx.network.QuestToastPayload
import net.foxmediax.scriptfx.network.ScriptMessagePayload
import net.foxmediax.scriptfx.network.VfxPayload
import net.foxmediax.scriptfx.npc.NpcEntities
import net.foxmediax.scriptfx.npc.NpcInteractClient
import net.foxmediax.scriptfx.particles.ParticleRegistry
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.server.permissions.Permissions
import net.foxmediax.scriptfx.network.NpcDialogCancelPayload

object ScriptFXClient : ClientModInitializer {

    private val REQUIRED_PERMISSION = Permissions.COMMANDS_GAMEMASTER

    private var triedEnableCustomsPack = false

    override fun onInitializeClient() {
        ScriptFXKeybinds
        ScriptFXConfig.load()

        ProjectSyncClient.install()

        ParticleRegistry.reload()
        ParticleWorldRenderer.init()
        net.foxmediax.scriptfx.media.MediaRegistry.reload()

        LocalNpcAssets.clear()
        LocalNpcAssets.tryEnableResourcePack()

        // AAA effects pack (если файл уже есть в проекте).
        try {
            val pack = Class.forName(
                "net.foxmediax.scriptfx.client.AaaEffectsPack"
            )

            pack.getMethod(
                "initAndEnable",
                Boolean::class.javaPrimitiveType
            ).invoke(pack.kotlin.objectInstance, false)
        } catch (_: Throwable) {
            // Опциональная интеграция.
        }

        ClientPlayNetworking.registerGlobalReceiver(CameraPayload.TYPE) { payload, _ ->
            CameraOverlay.receive(payload)
        }

        ClientPlayNetworking.registerGlobalReceiver(VfxPayload.TYPE) { payload, _ ->
            VfxBridge.handlePayload(
                payload.action,
                payload.effectId,
                payload.ticks,
                payload.p0,
                payload.p1,
                payload.projectName
            )
        }

        HudElementRegistry.addLast(
            ScriptFX.id("camera_effects"),
            HudElement { graphics, _ ->
                CameraOverlay.render(graphics)
            }
        )

        HudElementRegistry.addLast(
            ScriptFX.id("npc_interact_prompt"),
            HudElement { graphics, _ ->
                NpcInteractClient.render(graphics)
            }
        )

        ClientReceiveMessageEvents.CHAT.register { message, signed, _, params, _ ->
            if (signed == null) {
                CenterMessageOverlay.receiveSystem(message.string)
                return@register
            }

            CenterMessageOverlay.receivePlayerChat(
                params.name().string,
                signed.sender(),
                signed.decoratedContent().string
            )
        }

        ClientPlayNetworking.registerGlobalReceiver(ScriptMessagePayload.TYPE) { payload, _ ->
            CenterMessageOverlay.receive(payload)
        }

        HudElementRegistry.addLast(
            ScriptFX.id("center_message"),
            HudElement { graphics, _ ->
                CenterMessageOverlay.render(graphics)
            }
        )

        ClientPlayConnectionEvents.JOIN.register { _, _, _ ->
            if (!triedEnableCustomsPack) {
                triedEnableCustomsPack = true

                Minecraft.getInstance().execute {
                    LocalNpcAssets.tryEnableResourcePack()

                    try {
                        val pack = Class.forName(
                            "net.foxmediax.scriptfx.client.AaaEffectsPack"
                        )

                        pack.getMethod(
                            "tryEnableResourcePack",
                            Boolean::class.javaPrimitiveType
                        ).invoke(pack.kotlin.objectInstance, false)
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        ClientPlayConnectionEvents.JOIN.register { _, _, client ->
            if (!triedEnableCustomsPack) {
                triedEnableCustomsPack = true

                client.execute {
                    LocalNpcAssets.tryEnableResourcePack()
                }
            }

            // Предзагрузка AAA после появления мира.
            client.execute {
                client.execute {
                    AaaParticleBridge.preloadKnownEffects()
                }
            }
        }

        ClientPlayConnectionEvents.DISCONNECT.register { _, _ ->
            CenterMessageOverlay.clear()
            VfxBridge.clear()
            CameraOverlay.clear()
            NpcDialogClient.forceClose()
            NpcInteractClient.clearListenSession()
            CutsceneClient.clear()
            QuestClient.clear()
            ParticleRuntime.clear()
            LocalNpcAssets.clear()

            net.foxmediax.scriptfx.client.media.MediaClient.clear()

            HudRuntime.clear()
            HudOverlay.clearTextures()

            NpcInteractClient.clearListenSession()

            triedEnableCustomsPack = false
            AaaParticleBridge.clearPreloadCache()
        }

        EntityRendererRegistry.register(
            NpcEntities.SCRIPT_NPC,
            ::ScriptNpcRenderer
        )

        ClientTickEvents.END_CLIENT_TICK.register { client ->
            ProjectSyncIpcClient.tick(client)
            ParticleRuntime.tick(1f / 20f)
            NpcInteractClient.tick()
            NpcDialogClient.tick()
            HudRuntime.tick()
            VfxBridge.tick()

            while (ScriptFXKeybinds.openControlPanel.consumeClick()) {
                val player = client.player ?: continue

                if (
                    client.screen == null &&
                    player.permissions().hasPermission(REQUIRED_PERMISSION)
                ) {
                    client.setScreen(ScriptFXLauncherScreen())
                }
            }
        }

        CutsceneClient.init()
        DialogHudSupport.init()

        ClientPlayNetworking.registerGlobalReceiver(
            NpcInteractListenPayload.TYPE
        ) { payload, _ ->
            if (payload.key.isBlank()) {
                NpcInteractClient.clearListenSession(
                    payload.sessionId
                )
            } else {
                NpcInteractClient.setListenKey(
                    keyName = payload.key,
                    sessionId = payload.sessionId
                )
            }
        }

        ClientPlayNetworking.registerGlobalReceiver(
            NpcDialogOpenPayload.TYPE
        ) { payload, _ ->
            NpcDialogClient.open(payload)
        }

        ClientPlayNetworking.registerGlobalReceiver(
            NpcDialogCancelPayload.TYPE
        ) { payload, _ ->
            NpcDialogClient.cancelSession(
                payload.sessionId
            )
        }

        ClientPlayNetworking.registerGlobalReceiver(
            QuestSyncPayload.TYPE
        ) { payload, _ ->
            QuestClient.receiveSync(payload.json)
        }

        ClientPlayNetworking.registerGlobalReceiver(
            QuestToastPayload.TYPE
        ) { payload, _ ->
            QuestClient.receiveToast(payload)
        }

        HudElementRegistry.addLast(
            ScriptFX.id("quest_toast"),
            HudElement { graphics, _ ->
                QuestClient.renderToast(graphics)
            }
        )

        ClientPlayNetworking.registerGlobalReceiver(
            ParticlePayload.TYPE
        ) { payload, _ ->
            ParticleRuntime.handlePayload(payload)
        }

        ClientPlayNetworking.registerGlobalReceiver(
            MediaPayload.TYPE
        ) { payload, _ ->
            net.foxmediax.scriptfx.client.media.MediaClient.handle(payload)
        }

        HudElementRegistry.addLast(
            ScriptFX.id("scriptfx_video"),
            HudElement { graphics, _ ->
                val mc = Minecraft.getInstance()
                val screenWidth = mc.window.guiScaledWidth
                val screenHeight = mc.window.guiScaledHeight

                val videoPlayer =
                    net.foxmediax.scriptfx.client.media.VideoPlayer

                val alpha = videoPlayer.overlayBlackAlpha()

                if (alpha > 0.001f) {
                    val alphaChannel =
                        (alpha * 255f).toInt().coerceIn(0, 255)

                    graphics.fill(
                        0,
                        0,
                        screenWidth,
                        screenHeight,
                        alphaChannel shl 24
                    )
                }

                videoPlayer.render(
                    screenWidth,
                    screenHeight
                ) { texture, x, y, w, h ->
                    graphics.blit(
                        RenderPipelines.GUI_TEXTURED,
                        texture,
                        x,
                        y,
                        0f,
                        0f,
                        w,
                        h,
                        w,
                        h,
                        w,
                        h,
                        0xFFFFFFFF.toInt()
                    )
                }
            }
        )

        HudRegistry.reload()

        ClientPlayNetworking.registerGlobalReceiver(HudPayload.TYPE) { payload, _ ->
            HudRuntime.handlePayload(payload)
        }

        HudElementRegistry.addLast(
            ScriptFX.id("custom_hud"),
            HudElement { graphics, _ ->
                HudOverlay.render(graphics)
            }
        )
    }
}
