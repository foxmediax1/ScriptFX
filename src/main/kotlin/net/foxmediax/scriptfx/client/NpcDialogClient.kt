
package net.foxmediax.scriptfx.client

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.foxmediax.scriptfx.config.ScriptFXConfig
import net.foxmediax.scriptfx.network.NpcDialogChoicePayload
import net.foxmediax.scriptfx.network.NpcDialogOpenPayload
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.world.entity.Entity

object NpcDialogClient {

    private var model: NpcDialogModel? = null
    private var screen: Screen? = null

    private var focusEntityId = -1
    private var outlined: Entity? = null
    private var closing = false

    /**
     * Активная сессия на клиенте.
     * Ноль означает, что ответ для неё уже отправлен.
     */
    private var activeSessionId = 0L

    private const val APPROACH_TICKS = 20
    private const val RETURN_TICKS = 16
    private const val APPROACH_FOV = 38f
    private const val APPROACH_DISTANCE = 2.15

    val isActive: Boolean
        get() = model != null

    val locksInput: Boolean
        get() {
            if (model == null || closing) {
                return false
            }

            return screen != null || CutsceneClient.dialogCam
        }

    /**
     * Открывает новую сессию диалога.
     *
     * Если предыдущий диалог ещё отображается,
     * он закрывается без возможности отправить
     * ответ в новую сессию.
     */
    fun open(payload: NpcDialogOpenPayload) {
        if (model != null || screen != null) {
            forceClose()
        }

        activeSessionId = payload.sessionId
        focusEntityId = payload.npcEntityId
        closing = false

        val buttons = listOf(
            payload.button1,
            payload.button2,
            payload.button3,
            payload.button4,
            payload.button5
        ).filter { it.isNotBlank() }

        val focus = findFocus()

        val name = focus
            ?.customName
            ?.string
            ?.takeIf { it.isNotBlank() }
            ?: payload.npcId

        val sessionId = payload.sessionId

        val dialogModel = NpcDialogModel(
            name,
            payload.text,
            buttons
        ) {
            choose(sessionId, it)
        }

        model = dialogModel
        applyOutline()

        if (focus != null) {
            CutsceneClient.startDialogApproach(
                npcX = focus.x,
                npcY = focus.eyeY,
                npcZ = focus.z,
                durationTicks = APPROACH_TICKS,
                targetFov = APPROACH_FOV,
                distance = APPROACH_DISTANCE
            ) {
                if (
                    model === dialogModel &&
                    !closing &&
                    activeSessionId == sessionId
                ) {
                    Minecraft.getInstance().execute {
                        show(dialogModel)
                    }
                }
            }
        } else {
            CutsceneClient.startDialogFocus(
                APPROACH_FOV,
                10
            )

            show(dialogModel)
        }
    }

    /**
     * Закрывает диалог с отменой, если кнопка ещё
     * не была отправлена.
     */
    fun close() {
        if (model == null || closing) {
            return
        }

        sendChoiceIfActive(
            sessionId = activeSessionId,
            button = 0
        )

        closing = true

        val currentScreen = screen
        screen = null

        val mc = Minecraft.getInstance()

        if (mc.screen === currentScreen) {
            mc.setScreen(null)
        }

        clearOutline()

        if (
            !CutsceneClient.dialogCam &&
            !CutsceneClient.dialogFovActive
        ) {
            CutsceneClient.clearDialogCamera()

            model = null
            focusEntityId = -1
            closing = false

            return
        }

        if (
            !CutsceneClient.dialogCam &&
            CutsceneClient.dialogFovActive
        ) {
            CutsceneClient.endDialogFocus(
                RETURN_TICKS
            )

            model = null
            focusEntityId = -1
            closing = false

            return
        }

        CutsceneClient.startDialogReturn(
            durationTicks = RETURN_TICKS
        ) {
            model = null
            focusEntityId = -1
            closing = false
        }
    }

    /**
     * Мгновенное закрытие.
     *
     * При замене диалога старая сессия получает
     * отмену. Сервер проигнорирует её, если эта
     * сессия уже была заменена новой.
     */
    fun forceClose() {
        sendChoiceIfActive(
            sessionId = activeSessionId,
            button = 0
        )

        closing = true

        val currentScreen = screen
        screen = null

        val mc = Minecraft.getInstance()

        if (mc.screen === currentScreen) {
            mc.setScreen(null)
        }

        clearOutline()
        CutsceneClient.clearDialogCamera()

        model = null
        focusEntityId = -1
        activeSessionId = 0L
        closing = false
    }

    /**
     * Закрывает диалог, только если он принадлежит указанной сессии.
     *
     * Не отправляет ответ обратно на сервер:
     * сервер уже сам отменил ожидание.
     */
    fun cancelSession(sessionId: Long) {
        if (
            sessionId <= 0L ||
            sessionId != activeSessionId
        ) {
            return
        }

        activeSessionId = 0L
        closing = true

        val currentScreen = screen
        screen = null

        val mc = Minecraft.getInstance()

        if (mc.screen === currentScreen) {
            mc.setScreen(null)
        }

        clearOutline()
        CutsceneClient.clearDialogCamera()

        model = null
        focusEntityId = -1
        closing = false
    }

    fun tick() {
        val currentModel = model ?: return

        if (closing) {
            return
        }

        val mc = Minecraft.getInstance()

        if (
            CutsceneClient.dialogCam &&
            screen == null
        ) {
            applyOutline()
            return
        }

        if (mc.screen == null && screen != null) {
            close()
            return
        }

        if (
            mc.screen == null &&
            screen == null &&
            !CutsceneClient.dialogCam
        ) {
            show(currentModel)
        }

        applyOutline()
    }

    private fun show(model: NpcDialogModel) {
        val newScreen = NpcDialogScreen(model)

        screen = newScreen

        Minecraft.getInstance().setScreen(newScreen)
    }

    private fun findFocus(): Entity? {
        if (focusEntityId < 0) {
            return null
        }

        return Minecraft.getInstance()
            .level
            ?.getEntity(focusEntityId)
    }

    private fun applyOutline() {
        if (!ScriptFXConfig.npcOutline) {
            clearOutline()
            return
        }

        val entity = findFocus()

        if (entity == null) {
            clearOutline()
            return
        }

        if (outlined !== entity) {
            clearOutline()
            outlined = entity
        }

        try {
            entity.setGlowingTag(true)
        } catch (_: Throwable) {
            // Игнорируем ошибки подсветки.
        }
    }

    private fun clearOutline() {
        try {
            outlined?.setGlowingTag(false)
        } catch (_: Throwable) {
            // Игнорируем ошибки подсветки.
        }

        outlined = null
    }

    private fun choose(
        sessionId: Long,
        button: Int
    ) {
        Minecraft.getInstance().execute {
            if (sessionId != activeSessionId) {
                return@execute
            }

            sendChoiceIfActive(
                sessionId = sessionId,
                button = button
            )

            close()
        }
    }

    /**
     * Отправляет ответ только для активной сессии.
     *
     * После отправки локально блокирует повторную
     * отправку ответа для той же сессии.
     */
    private fun sendChoiceIfActive(
        sessionId: Long,
        button: Int
    ) {
        if (
            sessionId <= 0L ||
            sessionId != activeSessionId
        ) {
            return
        }

        activeSessionId = 0L

        if (
            ClientPlayNetworking.canSend(
                NpcDialogChoicePayload.TYPE
            )
        ) {
            ClientPlayNetworking.send(
                NpcDialogChoicePayload(
                    button = button.coerceIn(0, 5),
                    sessionId = sessionId
                )
            )
        }
    }
}
