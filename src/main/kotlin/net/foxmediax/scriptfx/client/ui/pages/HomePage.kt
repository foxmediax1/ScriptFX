
package net.foxmediax.scriptfx.client.ui.pages

import net.foxmediax.scriptfx.client.ui.StudioHost
import net.foxmediax.scriptfx.client.ui.StudioPage
import net.foxmediax.scriptfx.client.ui.StudioSession
import net.foxmediax.scriptfx.client.ui.UiButton
import net.foxmediax.scriptfx.client.ui.UiLabel
import net.foxmediax.scriptfx.client.ui.UiPanel
import net.foxmediax.scriptfx.client.ui.UiScrollList
import net.foxmediax.scriptfx.client.ui.UiTextField
import net.foxmediax.scriptfx.client.ui.UiTheme
import net.foxmediax.scriptfx.integration.StudioLaunchService
import net.minecraft.client.gui.GuiGraphicsExtractor
import java.io.File

/**
 * Главный экран: бренд + карточка действий | список проектов.
 */
class HomePage(
    private val host: StudioHost
) : StudioPage {
    override val title = "Главная"

    private val root = UiPanel(0)
    private var projectFiles: List<File> = emptyList()
    private var launchingStudio = false

    private val list = UiScrollList(onSelect = { idx, _ ->
        if (idx in projectFiles.indices) {
            StudioSession.selectProject(projectFiles[idx])
            refreshActions()
        }
    })

    private val status = UiLabel("", UiTheme.TEXT_MUTED)
    private val nameField = UiTextField(hint = "Имя нового проекта…")

    private val btnContinue = UiButton("Продолжить") {
        if (StudioSession.selectedProject == null) {
            status.text = "Сначала выберите проект в списке"
            status.color = UiTheme.WARNING
            return@UiButton
        }

        host.openPage("Сценарии")
    }

    private val btnCreate = UiButton("Создать проект") {
        createProject()
    }

    private val btnDelete = UiButton("🗑") {
        deleteSelected()
    }

    private val btnRefresh = UiButton("Обновить") {
        reloadProjects()
    }

    private val btnLaunchStudio = UiButton("Открыть отдельную Studio") {
        launchStudio()
    }

    init {
        btnContinue.style = UiButton.Style.PRIMARY
        btnCreate.style = UiButton.Style.PRIMARY
        btnDelete.style = UiButton.Style.DANGER
        btnLaunchStudio.style = UiButton.Style.PRIMARY
    }

    override fun onShow() {
        reloadProjects()
    }

    override fun layout(x: Int, y: Int, w: Int, h: Int) {
        root.clearChildren()
        root.setBounds(x, y, w, h)

        val pad = UiTheme.PAD
        val leftW = (w * 0.42f).toInt().coerceIn(260, 420)
        val rightX = x + leftW + pad
        val rightW = w - leftW - pad * 2

        root.add(UiLabel("ScriptFX", UiTheme.ACCENT).also {
            it.setBounds(x + pad * 2, y + 48, leftW - pad * 3, 22)
        })

        root.add(UiLabel("Story Engine · Студия", UiTheme.TEXT_MUTED).also {
            it.setBounds(x + pad * 2, y + 74, leftW - pad * 3, 14)
        })

        val card = UiPanel(UiTheme.BG_CARD)
        card.setBounds(x + pad * 2, y + 110, leftW - pad * 4, 216)
        root.add(card)

        root.add(UiLabel("Проект", UiTheme.ACCENT).also {
            it.setBounds(card.x + 14, card.y + 14, card.w - 28, 14)
        })

        status.setBounds(card.x + 14, card.y + 36, card.w - 28, 14)
        root.add(status)

        btnContinue.setBounds(card.x + 14, card.y + 60, card.w - 28, 30)
        root.add(btnContinue)

        nameField.setBounds(card.x + 14, card.y + 102, card.w - 28, 26)
        root.add(nameField)

        btnCreate.setBounds(
            card.x + 14,
            card.y + 138,
            (card.w - 36) / 2,
            28
        )
        root.add(btnCreate)

        btnRefresh.setBounds(
            card.x + 14 + (card.w - 36) / 2 + 8,
            card.y + 138,
            (card.w - 36) / 2,
            28
        )
        root.add(btnRefresh)

        btnLaunchStudio.setBounds(
            card.x + 14,
            card.y + 174,
            card.w - 28,
            28
        )
        root.add(btnLaunchStudio)

        root.add(UiLabel("config/scriptfx/projects", UiTheme.TEXT_DIM).also {
            it.setBounds(x + pad * 2, y + h - 28, leftW - pad * 3, 12)
        })

        root.add(UiLabel("Ваши проекты", UiTheme.ACCENT).also {
            it.setBounds(rightX, y + 48, rightW - 40, 16)
        })

        btnDelete.setBounds(rightX + rightW - 36, y + 42, 32, 28)
        root.add(btnDelete)

        root.add(UiPanel(UiTheme.BG_CARD).also {
            it.setBounds(rightX, y + 78, rightW, h - 110)
        })

        list.setBounds(
            rightX + 4,
            y + 82,
            rightW - 8,
            h - 118
        )
        root.add(list)

        root.add(UiLabel("Выберите проект, затем «Продолжить»", UiTheme.TEXT_DIM).also {
            it.setBounds(rightX, y + h - 28, rightW, 12)
        })

        reloadProjects()
    }

    private fun reloadProjects() {
        projectFiles = StudioSession.listProjects()
        list.items = projectFiles.map { it.name }

        val selected = StudioSession.selectedProject

        list.selected = if (selected == null) {
            -1
        } else {
            projectFiles.indexOfFirst {
                it.canonicalFile == selected.canonicalFile
            }
        }

        refreshActions()
    }

    private fun refreshActions() {
        val selected = StudioSession.selectedProject
        val hasSelection = selected != null

        btnContinue.enabled = hasSelection && !launchingStudio
        btnDelete.enabled = hasSelection && !launchingStudio
        btnLaunchStudio.enabled = hasSelection && !launchingStudio

        status.text = if (selected != null) {
            "Выбран: ${selected.name}"
        } else {
            "Проект не выбран"
        }

        status.color = if (selected != null) {
            UiTheme.SUCCESS
        } else {
            UiTheme.TEXT_MUTED
        }
    }

    private fun launchStudio() {
        val selected = StudioSession.selectedProject

        if (selected == null) {
            status.text = "Сначала выберите проект"
            status.color = UiTheme.WARNING
            return
        }

        if (launchingStudio) {
            return
        }

        launchingStudio = true

        btnContinue.enabled = false
        btnDelete.enabled = false
        btnLaunchStudio.enabled = false

        status.text = "Подготавливаем запуск ScriptFX Studio…"
        status.color = UiTheme.TEXT_MUTED

        StudioLaunchService.launch(selected) { result ->
            launchingStudio = false

            btnContinue.enabled = StudioSession.selectedProject != null
            btnDelete.enabled = StudioSession.selectedProject != null
            btnLaunchStudio.enabled = StudioSession.selectedProject != null

            result.fold(
                onSuccess = {
                    status.text = "Studio запущена. Minecraft остаётся открытым."
                    status.color = UiTheme.SUCCESS
                },
                onFailure = { error ->
                    status.text = error.message
                        ?: "Не удалось запустить ScriptFX Studio."
                    status.color = UiTheme.DANGER
                }
            )
        }
    }

    private fun createProject() {
        val name = nameField.value.trim()

        if (name.isEmpty()) {
            status.text = "Введите имя проекта"
            status.color = UiTheme.WARNING
            return
        }

        val dir = StudioSession.createProject(name)

        if (dir != null) {
            nameField.value = ""
            reloadProjects()
            status.text = "Создан: ${dir.name}"
            status.color = UiTheme.SUCCESS
        } else {
            status.text = "Не удалось создать проект"
            status.color = UiTheme.DANGER
        }
    }

    private fun deleteSelected() {
        val selected = StudioSession.selectedProject ?: return
        val ok = StudioSession.deleteProject(selected)

        reloadProjects()

        status.text = if (ok) {
            "Удалён: ${selected.name}"
        } else {
            "Ошибка удаления"
        }

        status.color = if (ok) {
            UiTheme.WARNING
        } else {
            UiTheme.DANGER
        }
    }

    override fun render(
        g: GuiGraphicsExtractor,
        mouseX: Int,
        mouseY: Int,
        pt: Float
    ) {
        val mid = root.x + (root.w * 0.42f).toInt()
        g.fill(
            mid,
            root.y + 40,
            mid + 1,
            root.bottom - 24,
            UiTheme.BORDER
        )

        root.render(g, mouseX, mouseY, pt)
    }

    override fun mouseClicked(
        mx: Int,
        my: Int,
        button: Int
    ) = root.mouseClicked(mx, my, button)

    override fun mouseReleased(
        mx: Int,
        my: Int,
        button: Int
    ) = root.mouseReleased(mx, my, button)

    override fun mouseDragged(
        mx: Int,
        my: Int,
        button: Int,
        dx: Double,
        dy: Double
    ) = root.mouseDragged(mx, my, button, dx, dy)

    override fun mouseScrolled(
        mx: Double,
        my: Double,
        sx: Double,
        sy: Double
    ) = root.mouseScrolled(mx, my, sx, sy)

    override fun keyPressed(
        key: Int,
        scan: Int,
        modifiers: Int
    ) = root.keyPressed(key, scan, modifiers)

    override fun charTyped(
        codePoint: Int,
        modifiers: Int
    ) = root.charTyped(codePoint, modifiers)
}
