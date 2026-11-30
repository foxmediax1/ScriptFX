
package net.foxmediax.scriptfx.client.ui.pages

import net.foxmediax.scriptfx.client.ui.StudioPage
import net.foxmediax.scriptfx.client.ui.UiButton
import net.foxmediax.scriptfx.client.ui.UiLabel
import net.foxmediax.scriptfx.client.ui.UiPanel
import net.foxmediax.scriptfx.client.ui.UiTextField
import net.foxmediax.scriptfx.client.ui.UiTheme
import net.foxmediax.scriptfx.config.ScriptFXConfig
import net.foxmediax.scriptfx.security.StudioSecurity
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import java.io.File
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter

class SettingsPage : StudioPage {
    override val title = "Настройки"

    private val root = UiPanel(0)
    private val status = UiLabel("", UiTheme.TEXT_MUTED)
    private val msg = UiLabel("", UiTheme.TEXT_MUTED)
    private val pwd1 = UiTextField(hint = "Новый пароль")
    private val pwd2 = UiTextField(hint = "Повтор пароля")

    private val studioPathField = UiTextField(
        hint = "Абсолютный путь к ScriptFX Studio.exe или .jar"
    )

    private val studioPathStatus = UiLabel(
        "",
        UiTheme.TEXT_MUTED
    )

    private val btnBrowseStudio = UiButton("Обзор…") {
        browseStudioExecutable()
    }

    private val btnSaveStudioPath = UiButton("Сохранить путь") {
        saveStudioExecutablePath()
    }

    private val btnAutoDetectStudio = UiButton("Автоопределение") {
        resetStudioExecutablePath()
    }

    init {
        btnSaveStudioPath.style = UiButton.Style.PRIMARY
        btnAutoDetectStudio.style = UiButton.Style.GHOST
    }

    override fun onShow() {
        StudioSecurity.load()
        refreshStatus()
        msg.text = ""

        studioPathField.value =
            ScriptFXConfig.studioExecutablePath.orEmpty()

        refreshStudioPathStatus()
    }

    override fun layout(
        x: Int,
        y: Int,
        w: Int,
        h: Int
    ) {
        root.clearChildren()
        root.setBounds(x, y, w, h)

        val pad = UiTheme.PAD
        var cy = y + pad

        root.add(UiLabel("Настройки ScriptFX Studio", UiTheme.TEXT).also {
            it.setBounds(x + pad, cy, w - pad * 2, 18)
        })
        cy += 28

        root.add(UiLabel("Безопасность и шифрование", UiTheme.ACCENT).also {
            it.setBounds(x + pad, cy, w - pad * 2, 16)
        })
        cy += 22

        status.setBounds(x + pad, cy, w - pad * 2, 14)
        root.add(status)
        cy += 24

        root.add(
            UiLabel(
                "Пароль спрашивается при открытии студии. В файле хранится hash.",
                UiTheme.TEXT_MUTED
            ).also {
                it.setBounds(x + pad, cy, w - pad * 2, 14)
            }
        )
        cy += 28

        pwd1.setBounds(x + pad, cy, 280, 26)
        root.add(pwd1)
        cy += 32

        pwd2.setBounds(x + pad, cy, 280, 26)
        root.add(pwd2)
        cy += 36

        val btnSet = UiButton("Установить / сменить пароль") {
            val first = pwd1.value
            val second = pwd2.value

            when {
                first.length < 4 -> {
                    msg.text = "Минимум 4 символа"
                    msg.color = UiTheme.WARNING
                }

                first != second -> {
                    msg.text = "Пароли не совпадают"
                    msg.color = UiTheme.WARNING
                }

                else -> {
                    StudioSecurity.setPassword(first)
                    pwd1.value = ""
                    pwd2.value = ""

                    msg.text = "Пароль сохранён"
                    msg.color = UiTheme.SUCCESS

                    refreshStatus()
                }
            }
        }

        btnSet.style = UiButton.Style.PRIMARY
        btnSet.setBounds(x + pad, cy, 220, 28)
        root.add(btnSet)

        val btnClear = UiButton("Снять пароль") {
            StudioSecurity.clearPassword()

            msg.text = "Пароль отключён"
            msg.color = UiTheme.SUCCESS

            refreshStatus()
        }

        btnClear.style = UiButton.Style.DANGER
        btnClear.setBounds(x + pad + 230, cy, 140, 28)
        root.add(btnClear)

        cy += 40

        msg.setBounds(x + pad, cy, w - pad * 2, 14)
        root.add(msg)

        cy += 32

        root.add(UiLabel("Режим студии", UiTheme.ACCENT).also {
            it.setBounds(x + pad, cy, w - pad * 2, 16)
        })

        cy += 22

        root.add(
            UiLabel(
                "Spectator при входе в студию (если включено в клиенте).",
                UiTheme.TEXT_MUTED
            ).also {
                it.setBounds(x + pad, cy, w - pad * 2, 14)
            }
        )

        cy += 28

        root.add(
            UiLabel(
                "Интеграция с отдельной ScriptFX Studio",
                UiTheme.ACCENT
            ).also {
                it.setBounds(x + pad, cy, w - pad * 2, 16)
            }
        )

        cy += 22

        val fieldWidth = (w - pad * 2 - 80).coerceAtLeast(100)

        studioPathField.setBounds(
            x + pad,
            cy,
            fieldWidth,
            26
        )
        root.add(studioPathField)

        btnBrowseStudio.setBounds(
            x + pad + fieldWidth + 8,
            cy,
            68,
            26
        )
        root.add(btnBrowseStudio)

        cy += 32

        btnSaveStudioPath.setBounds(
            x + pad,
            cy,
            130,
            28
        )
        root.add(btnSaveStudioPath)

        btnAutoDetectStudio.setBounds(
            x + pad + 138,
            cy,
            150,
            28
        )
        root.add(btnAutoDetectStudio)

        cy += 36

        studioPathStatus.setBounds(
            x + pad,
            cy,
            w - pad * 2,
            14
        )
        root.add(studioPathStatus)
    }

    private fun refreshStatus() {
        status.text = if (StudioSecurity.isEnabled()) {
            "Статус: пароль ВКЛЮЧЁН"
        } else {
            "Статус: пароль выключен"
        }

        status.color = if (StudioSecurity.isEnabled()) {
            UiTheme.SUCCESS
        } else {
            UiTheme.TEXT_MUTED
        }
    }

    private fun refreshStudioPathStatus() {
        val configuredPath = ScriptFXConfig.studioExecutablePath

        if (configuredPath.isNullOrBlank()) {
            studioPathStatus.text =
                "Путь не задан. Будет использоваться автоопределение."

            studioPathStatus.color = UiTheme.TEXT_MUTED
        } else {
            studioPathStatus.text =
                "Сохранённый путь: $configuredPath"

            studioPathStatus.color = UiTheme.SUCCESS
        }
    }

    private fun saveStudioExecutablePath() {
        val enteredPath = studioPathField.value.trim()

        if (enteredPath.isEmpty()) {
            ScriptFXConfig.studioExecutablePath = null
            ScriptFXConfig.save()

            refreshStudioPathStatus()

            studioPathStatus.text =
                "Путь очищен. Будет использоваться автоопределение."

            studioPathStatus.color = UiTheme.SUCCESS
            return
        }

        val file = File(enteredPath)

        if (!file.isAbsolute) {
            studioPathStatus.text =
                "Необходимо указать абсолютный путь."

            studioPathStatus.color = UiTheme.WARNING
            return
        }

        ScriptFXConfig.studioExecutablePath =
            file.absoluteFile.normalize().path

        ScriptFXConfig.save()
        refreshStudioPathStatus()
    }

    private fun resetStudioExecutablePath() {
        ScriptFXConfig.studioExecutablePath = null
        ScriptFXConfig.save()

        studioPathField.value = ""

        studioPathStatus.text =
            "Путь очищен. Будет использоваться автоопределение."

        studioPathStatus.color = UiTheme.SUCCESS
    }

    private fun browseStudioExecutable() {
        SwingUtilities.invokeLater {
            var selectedPath: String? = null
            var failureMessage: String? = null

            try {
                val chooser = JFileChooser().apply {
                    dialogTitle = "Выберите ScriptFX Studio"
                    dialogType = JFileChooser.OPEN_DIALOG
                    fileSelectionMode = JFileChooser.FILES_ONLY
                    isAcceptAllFileFilterUsed = true

                    addChoosableFileFilter(
                        FileNameExtensionFilter(
                            "ScriptFX Studio (*.exe, *.jar)",
                            "exe",
                            "jar"
                        )
                    )
                }

                if (
                    chooser.showOpenDialog(null) ==
                    JFileChooser.APPROVE_OPTION
                ) {
                    selectedPath = chooser.selectedFile
                        ?.absoluteFile
                        ?.normalize()
                        ?.path
                }
            } catch (error: Exception) {
                failureMessage = error.message
                    ?: "Не удалось открыть диалог выбора файла."
            }

            Minecraft.getInstance().execute {
                when {
                    selectedPath != null -> {
                        studioPathField.value = selectedPath!!
                        studioPathStatus.text =
                            "Путь выбран. Нажми «Сохранить путь»."

                        studioPathStatus.color = UiTheme.SUCCESS
                    }

                    failureMessage != null -> {
                        studioPathStatus.text = failureMessage!!
                        studioPathStatus.color = UiTheme.DANGER
                    }
                }
            }
        }
    }

    override fun render(
        g: GuiGraphicsExtractor,
        mouseX: Int,
        mouseY: Int,
        pt: Float
    ) {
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
