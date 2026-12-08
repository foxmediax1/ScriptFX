
package net.foxmediax.scriptfx.client

import net.foxmediax.scriptfx.network.CameraPayload
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor

/**
 * Экранные эффекты камеры.
 *
 * Состояние каждого проекта хранится независимо:
 * - затемнение;
 * - большой текст;
 * - прикреплённый маленький текст;
 * - самостоятельный маленький текст.
 *
 * Эффекты разных проектов не перезаписывают состояние друг друга.
 */
object CameraOverlay {

    private data class Timed(
        val text: String,
        val start: Long,
        val durationMs: Long
    )

    private class ProjectState {

        var fadeFrom = 0f
        var fadeTo = 0f
        var fadeStart = 0L
        var fadeDurationMs = 0L
        var lastFadeInMs = 1000L

        var big: Timed? = null
        var bigSmall: String? = null
        var bigExpectsSmall = false
        var solo: Timed? = null

        fun fadeAlpha(now: Long): Float {
            if (fadeDurationMs <= 0L) {
                return fadeTo
            }

            val progress = (
                    (now - fadeStart) / fadeDurationMs.toFloat()
                    ).coerceIn(0f, 1f)

            return fadeFrom + (fadeTo - fadeFrom) * progress
        }

        fun startFade(to: Float, durationMs: Long, now: Long) {
            fadeFrom = fadeAlpha(now)
            fadeTo = to
            fadeStart = now
            fadeDurationMs = durationMs
        }

        fun cleanupExpiredTexts(now: Long) {
            big?.let {
                if (now - it.start >= it.durationMs) {
                    big = null
                    bigSmall = null
                    bigExpectsSmall = false
                }
            }

            solo?.let {
                if (now - it.start >= it.durationMs) {
                    solo = null
                }
            }
        }

        fun isIdle(now: Long): Boolean {
            return big == null &&
                    solo == null &&
                    fadeTo == 0f &&
                    fadeAlpha(now) <= 0f
        }
    }

    private data class RenderBlock(
        val bigLines: List<String>,
        val smallLines: List<String>,
        val bigAlpha: Float,
        val smallAlpha: Float,
        val bigStep: Int,
        val smallStep: Int,
        val gap: Int
    ) {
        val height: Int
            get() =
                bigLines.size * bigStep +
                        gap +
                        smallLines.size * smallStep
    }

    private const val BIG_SCALE = 4f
    private const val SMALL_SCALE = 2f

    private const val TEXT_FADE_IN_MS = 300L
    private const val TEXT_FADE_OUT_MS = 500L

    private const val BLOCK_GAP = 8
    private const val MAX_WIDTH_RATIO = 0.8f

    /**
     * Все активные экранные состояния.
     *
     * Ключ — projectName.
     * Пустой ключ используется для скриптов без проекта.
     */
    private val states = linkedMapOf<String, ProjectState>()

    /**
     * Вызывается из сетевого обработчика на клиентской стороне.
     */
    fun receive(payload: CameraPayload) {
        val now = System.currentTimeMillis()
        val projectKey = cameraOverlayProjectKey(payload.projectName)

        if (payload.action == CameraPayload.RESET) {
            resetCameraOverlayScope(
                states,
                payload.projectName
            )
            return
        }

        val state = states.getOrPut(projectKey) {
            ProjectState()
        }

        when (payload.action) {

            CameraPayload.FADE_IN -> {
                val durationMs = payload.ticks * 50L

                if (durationMs > 0) {
                    state.lastFadeInMs = durationMs
                }

                state.startFade(
                    to = 1f,
                    durationMs = durationMs,
                    now = now
                )
            }

            CameraPayload.FADE_OUT -> {
                if (
                    state.fadeTo == 0f &&
                    state.fadeAlpha(now) <= 0f
                ) {
                    return
                }

                val durationMs = if (payload.ticks < 0) {
                    state.lastFadeInMs
                } else {
                    payload.ticks * 50L
                }

                state.startFade(
                    to = 0f,
                    durationMs = durationMs,
                    now = now
                )
            }

            CameraPayload.BIG -> {
                state.big = Timed(
                    text = payload.text,
                    start = now,
                    durationMs = payload.ticks * 50L
                )

                state.bigSmall = null
                state.bigExpectsSmall = payload.flag
            }

            CameraPayload.SMALL -> {
                val big = state.big

                if (
                    big != null &&
                    state.bigExpectsSmall &&
                    now - big.start < big.durationMs
                ) {
                    state.bigSmall = payload.text
                    state.bigExpectsSmall = false
                } else {
                    state.solo = Timed(
                        text = payload.text,
                        start = now,
                        durationMs = payload.ticks * 50L
                    )
                }
            }
        }
    }

    /**
     * Полная очистка при отключении клиента от сервера.
     */
    fun clear() {
        states.clear()
    }

    private fun alphaOf(timed: Timed, now: Long): Float {
        val elapsed = now - timed.start

        val fadeIn = minOf(
            TEXT_FADE_IN_MS,
            timed.durationMs / 3
        ).coerceAtLeast(1)

        val fadeOut = minOf(
            TEXT_FADE_OUT_MS,
            timed.durationMs / 3
        ).coerceAtLeast(1)

        return when {
            elapsed < fadeIn ->
                elapsed / fadeIn.toFloat()

            elapsed > timed.durationMs - fadeOut ->
                (timed.durationMs - elapsed) / fadeOut.toFloat()

            else -> 1f
        }.coerceIn(0f, 1f)
    }

    /**
     * Возвращает максимальную интенсивность затемнения среди проектов.
     *
     * Благодаря этому cameraOUTEffect одного проекта
     * не может снять затемнение другого проекта.
     */
    private fun combinedFadeAlpha(now: Long): Float =
        states.values
            .maxOfOrNull { it.fadeAlpha(now) }
            ?: 0f

    private fun buildRenderBlock(
        state: ProjectState,
        font: Font,
        maxWidth: Float,
        now: Long
    ): RenderBlock? {

        val bigNow = state.big
        val soloNow = state.solo
        val attachedSmall = state.bigSmall

        val smallText: String?
        val smallAlpha: Float

        when {
            bigNow != null && attachedSmall != null -> {
                smallText = attachedSmall
                smallAlpha = alphaOf(bigNow, now)
            }

            soloNow != null -> {
                smallText = soloNow.text
                smallAlpha = alphaOf(soloNow, now)
            }

            else -> {
                smallText = null
                smallAlpha = 0f
            }
        }

        val bigLines = if (bigNow != null) {
            wrap(
                font,
                bigNow.text,
                (maxWidth / BIG_SCALE).toInt()
            )
        } else {
            emptyList()
        }

        val smallLines = if (smallText != null) {
            wrap(
                font,
                smallText,
                (maxWidth / SMALL_SCALE).toInt()
            )
        } else {
            emptyList()
        }

        if (bigLines.isEmpty() && smallLines.isEmpty()) {
            return null
        }

        val bigStep = if (bigLines.isNotEmpty()) {
            ((font.lineHeight + 2) * BIG_SCALE).toInt()
        } else {
            0
        }

        val smallStep = if (smallLines.isNotEmpty()) {
            ((font.lineHeight + 2) * SMALL_SCALE).toInt()
        } else {
            0
        }

        val gap = if (
            bigLines.isNotEmpty() &&
            smallLines.isNotEmpty()
        ) {
            BLOCK_GAP
        } else {
            0
        }

        val bigAlpha = bigNow?.let {
            alphaOf(it, now)
        } ?: 0f

        return RenderBlock(
            bigLines = bigLines,
            smallLines = smallLines,
            bigAlpha = bigAlpha,
            smallAlpha = smallAlpha,
            bigStep = bigStep,
            smallStep = smallStep,
            gap = gap
        )
    }

    fun render(graphics: GuiGraphicsExtractor) {
        val now = System.currentTimeMillis()

        val mc = Minecraft.getInstance()
        val screenW = mc.window.guiScaledWidth
        val screenH = mc.window.guiScaledHeight

        // 1. Общий чёрный экран.
        val fadeAlpha = (
                combinedFadeAlpha(now) * 255
                ).toInt().coerceIn(0, 255)

        if (fadeAlpha > 0) {
            graphics.fill(
                0,
                0,
                screenW,
                screenH,
                fadeAlpha shl 24
            )
        }

        // 2. Удаляем завершившиеся текстовые состояния.
        states.values.forEach {
            it.cleanupExpiredTexts(now)
        }

        // 3. Формируем отдельный текстовый блок для каждого проекта.
        val font = mc.font
        val maxWidth = screenW * MAX_WIDTH_RATIO

        val blocks = states.values.mapNotNull { state ->
            buildRenderBlock(
                state = state,
                font = font,
                maxWidth = maxWidth,
                now = now
            )
        }

        // 4. Удаляем полностью неактивные состояния.
        states.entries.removeIf { entry ->
            entry.value.isIdle(now)
        }

        if (blocks.isEmpty()) {
            return
        }

        // 5. Вычисляем общую высоту всех блоков.
        val totalBlocksHeight = blocks.sumOf {
            it.height
        }

        val totalGaps = BLOCK_GAP * (blocks.size - 1)

        val totalHeight = totalBlocksHeight + totalGaps

        var y = screenH / 2 - totalHeight / 2

        // 6. Рендерим блоки проектов друг под другом.
        for (block in blocks) {

            for (line in block.bigLines) {
                drawScaled(
                    graphics = graphics,
                    font = font,
                    text = line,
                    centerX = screenW / 2,
                    y = y,
                    scale = BIG_SCALE,
                    alpha = block.bigAlpha
                )

                y += block.bigStep
            }

            y += block.gap

            for (line in block.smallLines) {
                drawScaled(
                    graphics = graphics,
                    font = font,
                    text = line,
                    centerX = screenW / 2,
                    y = y,
                    scale = SMALL_SCALE,
                    alpha = block.smallAlpha
                )

                y += block.smallStep
            }

            y += BLOCK_GAP
        }
    }

    private fun drawScaled(
        graphics: GuiGraphicsExtractor,
        font: Font,
        text: String,
        centerX: Int,
        y: Int,
        scale: Float,
        alpha: Float
    ) {
        val a = (alpha * 255)
            .toInt()
            .coerceIn(0, 255)

        if (a < 8) {
            return
        }

        val pose = graphics.pose()

        pose.pushMatrix()
        pose.translate(
            centerX.toFloat(),
            y.toFloat()
        )
        pose.scale(scale, scale)

        graphics.text(
            font,
            text,
            -font.width(text) / 2,
            0,
            (a shl 24) or 0xFFFFFF,
            true
        )

        pose.popMatrix()
    }

    private fun wrap(
        font: Font,
        text: String,
        maxWidth: Int
    ): List<String> {

        val lines = mutableListOf<String>()
        var current = StringBuilder()

        for (word in text.split(" ")) {
            val candidate = if (current.isEmpty()) {
                word
            } else {
                "$current $word"
            }

            if (
                font.width(candidate) > maxWidth &&
                current.isNotEmpty()
            ) {
                lines.add(current.toString())
                current = StringBuilder(word)
            } else {
                current = StringBuilder(candidate)
            }
        }

        if (current.isNotEmpty()) {
            lines.add(current.toString())
        }

        return lines
    }
}
