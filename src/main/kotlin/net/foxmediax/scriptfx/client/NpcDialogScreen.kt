
package net.foxmediax.scriptfx.client

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import org.lwjgl.glfw.GLFW
import kotlin.math.max
import kotlin.math.min

/**
 * Игровой диалог NPC.
 *
 * Не зависит от редакторского UI ScriptFX.
 * Использует только стандартные средства рендеринга Minecraft.
 *
 * Поддерживает:
 * - появление с затемнением;
 * - эффект печатающегося текста;
 * - пропуск анимации текста;
 * - кнопки выбора ответа;
 * - прокрутку большого количества вариантов;
 * - работу без остановки игрового мира.
 */
class NpcDialogScreen(
    private val model: NpcDialogModel
) : Screen(Component.literal(model.npcName)) {

    private data class ChoiceHitbox(
        val index: Int,
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int
    ) {
        fun contains(mouseX: Int, mouseY: Int): Boolean {
            return mouseX >= x &&
                    mouseX < x + width &&
                    mouseY >= y &&
                    mouseY < y + height
        }
    }

    private data class PanelLayout(
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int
    )

    private var buttonScrollOffset = 0
    private var visibleChoices = emptyList<ChoiceHitbox>()

    private companion object {
        const val PANEL_WIDTH_MAX = 520
        const val PANEL_WIDTH_RATIO = 0.55f

        const val PANEL_BOTTOM_MARGIN = 40
        const val PANEL_SIDE_MARGIN = 12

        const val PANEL_PADDING = 16

        const val HEADER_HEIGHT = 16
        const val BODY_TOP = 36
        const val BODY_HEIGHT = 66

        const val BUTTON_TOP = 110
        const val BUTTON_HEIGHT = 26
        const val BUTTON_STEP = 30

        const val PANEL_BASE_HEIGHT = 160

        const val COLOR_PANEL = 0xE016161F.toInt()
        const val COLOR_PANEL_BORDER = 0xFF453B59.toInt()
        const val COLOR_ACCENT = 0xFFC8B4FF.toInt()

        const val COLOR_NAME = 0xFFC8B4FF.toInt()
        const val COLOR_TEXT = 0xFFF2F0F7.toInt()
        const val COLOR_MUTED = 0xFF9992A8.toInt()

        const val COLOR_BUTTON = 0xFF292338.toInt()
        const val COLOR_BUTTON_HOVER = 0xFF46375F.toInt()
        const val COLOR_BUTTON_BORDER = 0xFF69568D.toInt()

        const val COLOR_SCROLL_TRACK = 0xFF17141F.toInt()
        const val COLOR_SCROLL_THUMB = 0xFF8B78AD.toInt()
    }

    override fun isPauseScreen(): Boolean = false

    override fun shouldCloseOnEsc(): Boolean = false

    override fun init() {
        super.init()
        updateLayout()
    }

    override fun resize(width: Int, height: Int) {
        super.resize(width, height)
        updateLayout()
    }

    private fun updateLayout() {
        val layout = panelLayout()
        visibleChoices = calculateChoiceHitboxes(layout)
    }

    private fun panelLayout(): PanelLayout {
        val panelWidth = min(
            PANEL_WIDTH_MAX,
            (width * PANEL_WIDTH_RATIO).toInt()
        ).coerceIn(220, max(220, width - PANEL_SIDE_MARGIN * 2))

        val requiredHeight =
            PANEL_BASE_HEIGHT + model.buttons.size * BUTTON_STEP

        val maximumHeight = max(120, height - PANEL_SIDE_MARGIN * 2)
        val panelHeight = min(requiredHeight, maximumHeight)

        val panelX = (width - panelWidth) / 2

        val panelY = min(
            height - panelHeight - PANEL_BOTTOM_MARGIN,
            height - panelHeight - PANEL_SIDE_MARGIN
        ).coerceAtLeast(PANEL_SIDE_MARGIN)

        return PanelLayout(
            x = panelX,
            y = panelY,
            width = panelWidth,
            height = panelHeight
        )
    }

    private fun visibleChoiceCount(layout: PanelLayout): Int {
        if (model.buttons.isEmpty()) return 0

        val availableHeight =
            layout.height - BUTTON_TOP - PANEL_SIDE_MARGIN - BUTTON_HEIGHT

        val count = 1 + max(0, availableHeight / BUTTON_STEP)

        return min(model.buttons.size, count)
    }

    private fun calculateChoiceHitboxes(
        layout: PanelLayout
    ): List<ChoiceHitbox> {
        val visibleCount = visibleChoiceCount(layout)

        buttonScrollOffset = buttonScrollOffset.coerceIn(
            0,
            max(0, model.buttons.size - visibleCount)
        )

        val result = mutableListOf<ChoiceHitbox>()

        val buttonX = layout.x + PANEL_PADDING
        val buttonWidth = layout.width - PANEL_PADDING * 2

        for (visibleIndex in 0 until visibleCount) {
            val choiceIndex = buttonScrollOffset + visibleIndex

            val buttonY =
                layout.y + BUTTON_TOP + visibleIndex * BUTTON_STEP

            result += ChoiceHitbox(
                index = choiceIndex,
                x = buttonX,
                y = buttonY,
                width = buttonWidth,
                height = BUTTON_HEIGHT
            )
        }

        return result
    }

    override fun extractBackground(
        graphics: GuiGraphicsExtractor,
        mouseX: Int,
        mouseY: Int,
        partialTick: Float
    ) {
        val alpha = (model.fade() * 0x60)
            .toInt()
            .coerceIn(0, 0x60)

        graphics.fill(
            0,
            0,
            width,
            height,
            alpha shl 24
        )
    }

    override fun extractRenderState(
        graphics: GuiGraphicsExtractor,
        mouseX: Int,
        mouseY: Int,
        partialTick: Float
    ) {
        val font = Minecraft.getInstance().font
        val layout = panelLayout()

        drawPanel(graphics, layout)
        drawHeader(graphics, font, layout)
        drawBody(graphics, font, layout)
        drawChoices(graphics, font, layout, mouseX, mouseY)

        visibleChoices = calculateChoiceHitboxes(layout)

        super.extractRenderState(
            graphics,
            mouseX,
            mouseY,
            partialTick
        )
    }

    private fun drawPanel(
        graphics: GuiGraphicsExtractor,
        layout: PanelLayout
    ) {
        val right = layout.x + layout.width
        val bottom = layout.y + layout.height

        graphics.fill(
            layout.x,
            layout.y,
            right,
            bottom,
            COLOR_PANEL
        )

        // Верхний акцент.
        graphics.fill(
            layout.x,
            layout.y,
            right,
            layout.y + 2,
            COLOR_ACCENT
        )

        // Рамка.
        graphics.fill(
            layout.x,
            layout.y,
            right,
            layout.y + 1,
            COLOR_PANEL_BORDER
        )

        graphics.fill(
            layout.x,
            bottom - 1,
            right,
            bottom,
            COLOR_PANEL_BORDER
        )

        graphics.fill(
            layout.x,
            layout.y,
            layout.x + 1,
            bottom,
            COLOR_PANEL_BORDER
        )

        graphics.fill(
            right - 1,
            layout.y,
            right,
            bottom,
            COLOR_PANEL_BORDER
        )
    }

    private fun drawHeader(
        graphics: GuiGraphicsExtractor,
        font: Font,
        layout: PanelLayout
    ) {
        val name = fitText(
            font,
            model.npcName,
            layout.width - PANEL_PADDING * 2
        )

        graphics.text(
            font,
            Component.literal(name),
            layout.x + PANEL_PADDING,
            layout.y + 12,
            COLOR_NAME,
            false
        )
    }

    private fun drawBody(
        graphics: GuiGraphicsExtractor,
        font: Font,
        layout: PanelLayout
    ) {
        val revealed = model.revealedChars()
            .coerceIn(0, model.bodyText.length)

        val visibleText = model.bodyText.take(revealed)

        if (revealed >= model.bodyText.length) {
            model.textDone = true
        }

        if (visibleText.isEmpty()) return

        val textX = layout.x + PANEL_PADDING
        val textY = layout.y + BODY_TOP
        val textWidth = layout.width - PANEL_PADDING * 2

        val lines = font.split(
            Component.literal(visibleText),
            textWidth
        )

        val maxLines = max(
            1,
            BODY_HEIGHT / font.lineHeight
        )

        var currentY = textY

        for (line in lines.take(maxLines)) {
            graphics.text(
                font,
                line,
                textX,
                currentY,
                COLOR_TEXT,
                false
            )

            currentY += font.lineHeight
        }

        if (lines.size > maxLines) {
            graphics.text(
                font,
                Component.literal("…"),
                textX + textWidth - font.width("…"),
                textY + (maxLines - 1) * font.lineHeight,
                COLOR_MUTED,
                false
            )
        }
    }

    private fun drawChoices(
        graphics: GuiGraphicsExtractor,
        font: Font,
        layout: PanelLayout,
        mouseX: Int,
        mouseY: Int
    ) {
        val choices = calculateChoiceHitboxes(layout)

        for (hitbox in choices) {
            val hovered = hitbox.contains(mouseX, mouseY)

            val background = if (hovered && !model.picked) {
                COLOR_BUTTON_HOVER
            } else {
                COLOR_BUTTON
            }

            graphics.fill(
                hitbox.x,
                hitbox.y,
                hitbox.x + hitbox.width,
                hitbox.y + hitbox.height,
                background
            )

            graphics.fill(
                hitbox.x,
                hitbox.y,
                hitbox.x + hitbox.width,
                hitbox.y + 1,
                COLOR_BUTTON_BORDER
            )

            graphics.fill(
                hitbox.x,
                hitbox.y + hitbox.height - 1,
                hitbox.x + hitbox.width,
                hitbox.y + hitbox.height,
                COLOR_BUTTON_BORDER
            )

            val originalLabel = model.buttons.getOrNull(hitbox.index)
                ?: continue

            val label = fitText(
                font,
                originalLabel,
                hitbox.width - PANEL_PADDING
            )

            val textX = hitbox.x +
                    (hitbox.width - font.width(label)) / 2

            val textY = hitbox.y +
                    (hitbox.height - font.lineHeight) / 2

            graphics.text(
                font,
                Component.literal(label),
                textX,
                textY,
                COLOR_TEXT,
                false
            )
        }

        drawChoiceScrollIndicator(
            graphics,
            layout,
            choices.size
        )
    }

    private fun drawChoiceScrollIndicator(
        graphics: GuiGraphicsExtractor,
        layout: PanelLayout,
        visibleCount: Int
    ) {
        if (visibleCount >= model.buttons.size || visibleCount == 0) {
            return
        }

        val trackX = layout.x + layout.width - 5
        val trackY = layout.y + BUTTON_TOP
        val trackHeight = visibleCount * BUTTON_STEP - 4

        if (trackHeight <= 0) return

        graphics.fill(
            trackX,
            trackY,
            trackX + 2,
            trackY + trackHeight,
            COLOR_SCROLL_TRACK
        )

        val thumbHeight = max(
            8,
            trackHeight * visibleCount / model.buttons.size
        )

        val maxScroll = max(
            1,
            model.buttons.size - visibleCount
        )

        val thumbY = trackY +
                (trackHeight - thumbHeight) *
                buttonScrollOffset / maxScroll

        graphics.fill(
            trackX,
            thumbY,
            trackX + 2,
            thumbY + thumbHeight,
            COLOR_SCROLL_THUMB
        )
    }

    private fun fitText(
        font: Font,
        text: String,
        maxWidth: Int
    ): String {
        if (font.width(text) <= maxWidth) {
            return text
        }

        var result = text

        while (
            result.isNotEmpty() &&
            font.width("$result…") > maxWidth
        ) {
            result = result.dropLast(1)
        }

        return "$result…"
    }

    override fun mouseClicked(
        event: MouseButtonEvent,
        doubleClick: Boolean
    ): Boolean {
        if (model.picked) {
            return true
        }

        if (!model.isTextComplete()) {
            model.skipTypewriter()
            return true
        }

        if (event.button() != GLFW.GLFW_MOUSE_BUTTON_1) {
            return super.mouseClicked(event, doubleClick)
        }

        val mouseX = event.x().toInt()
        val mouseY = event.y().toInt()

        val layout = panelLayout()
        val choices = calculateChoiceHitboxes(layout)

        for (hitbox in choices) {
            if (!hitbox.contains(mouseX, mouseY)) {
                continue
            }

            if (hitbox.index !in model.buttons.indices) {
                return true
            }

            model.picked = true
            model.onChoose(hitbox.index)

            return true
        }

        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseScrolled(
        mouseX: Double,
        mouseY: Double,
        scrollX: Double,
        scrollY: Double
    ): Boolean {
        if (model.picked || scrollY == 0.0) {
            return super.mouseScrolled(
                mouseX,
                mouseY,
                scrollX,
                scrollY
            )
        }

        if (!model.isTextComplete()) {
            model.skipTypewriter()
            return true
        }

        val layout = panelLayout()
        val visibleCount = visibleChoiceCount(layout)

        if (model.buttons.size <= visibleCount) {
            return false
        }

        val insideChoices =
            mouseX >= layout.x &&
                    mouseX <= layout.x + layout.width &&
                    mouseY >= layout.y + BUTTON_TOP &&
                    mouseY <= layout.y + layout.height

        if (!insideChoices) {
            return false
        }

        buttonScrollOffset = (
                buttonScrollOffset - scrollY.toInt().coerceIn(-1, 1)
                ).coerceIn(
                0,
                max(0, model.buttons.size - visibleCount)
            )

        updateLayout()
        return true
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        when (event.key()) {
            GLFW.GLFW_KEY_SPACE,
            GLFW.GLFW_KEY_ENTER,
            GLFW.GLFW_KEY_KP_ENTER -> {
                if (!model.isTextComplete()) {
                    model.skipTypewriter()
                    return true
                }
            }

            GLFW.GLFW_KEY_ESCAPE -> {
                // Диалог закрывается через игровую логику.
                return true
            }

            GLFW.GLFW_KEY_UP -> {
                if (!model.isTextComplete()) {
                    model.skipTypewriter()
                    return true
                }

                buttonScrollOffset = max(0, buttonScrollOffset - 1)
                updateLayout()
                return true
            }

            GLFW.GLFW_KEY_DOWN -> {
                if (!model.isTextComplete()) {
                    model.skipTypewriter()
                    return true
                }

                val layout = panelLayout()
                val visibleCount = visibleChoiceCount(layout)

                buttonScrollOffset = min(
                    max(0, model.buttons.size - visibleCount),
                    buttonScrollOffset + 1
                )

                updateLayout()
                return true
            }
        }

        return super.keyPressed(event)
    }
}
