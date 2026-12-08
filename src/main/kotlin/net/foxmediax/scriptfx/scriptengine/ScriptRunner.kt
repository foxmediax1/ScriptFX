
package net.foxmediax.scriptfx.scriptengine

class ScriptRunner(
    private var commands: List<ScriptCommand>,
    private var scriptName: String,
    private val executor: (ScriptCommand) -> CommandResult,
    private val lookup: (String) -> List<ScriptCommand>?,
    private val onScriptChanged: (String) -> Unit = {}
) {

    private var index = 0
    private var waitUntilTick = 0L
    private var waitUntilPred: (() -> Boolean)? = null
    private var waitUntilOnCancel: (() -> Unit)? = null

    var finished = false
        private set

    val name: String
        get() = scriptName

    private var skipDepth = 0

    init {
        ScriptFXLog.info("Скрипт '$scriptName' запущен")
    }

    /**
     * Освобождает ресурсы текущего ожидания.
     *
     * Callback извлекается до вызова, чтобы исключить
     * повторное выполнение при повторной остановке.
     */
    private fun cancelPendingWait() {
        val callback = waitUntilOnCancel

        waitUntilOnCancel = null
        waitUntilPred = null

        if (callback == null) {
            return
        }

        try {
            callback()
        } catch (error: Exception) {
            ScriptFXLog.error(
                "Ошибка очистки ожидания в '$scriptName'",
                error
            )
        }
    }

    fun stop(
        reason: String = "командой stop_script"
    ) {
        if (finished) {
            return
        }

        finished = true

        cancelPendingWait()

        skipDepth = 0

        ScriptFXLog.info(
            "Скрипт '$scriptName' аварийно остановлен ($reason)"
        )
    }

    fun tick(currentTick: Long) {
        if (finished || currentTick < waitUntilTick) {
            return
        }

        waitUntilPred?.let { predicate ->
            val done = try {
                predicate()
            } catch (error: Exception) {
                ScriptFXLog.error(
                    "WaitUntil в '$scriptName' бросил исключение — " +
                            "считаем условие выполненным",
                    error
                )

                cancelPendingWait()
                true
            }

            if (done) {
                // Штатное завершение: onCancel не вызываем.
                waitUntilPred = null
                waitUntilOnCancel = null
            } else {
                return
            }
        }

        while (index < commands.size) {
            val command = commands[index]
            index++

            if (skipDepth > 0) {
                when {
                    command.name == "if" -> skipDepth++
                    command.name == "}" -> skipDepth--
                }

                continue
            }

            val result = try {
                executor(command)
            } catch (error: Exception) {
                ScriptFXLog.error(
                    "Ошибка в '$scriptName' " +
                            "(строка ${command.lineNumber})",
                    error
                )

                CommandResult.Continue
            }

            if (finished) {
                return
            }

            when (result) {
                CommandResult.Continue -> continue

                is CommandResult.Wait -> {
                    waitUntilTick = currentTick + result.ticks
                    return
                }

                is CommandResult.WaitUntil -> {
                    waitUntilPred = result.predicate
                    waitUntilOnCancel = result.onCancel
                    return
                }

                CommandResult.SkipBlock -> {
                    skipDepth = 1
                    continue
                }

                CommandResult.Stop -> {
                    cancelPendingWait()
                    finished = true

                    ScriptFXLog.info(
                        "Скрипт '$scriptName' завершён (stopscript)"
                    )

                    return
                }

                is CommandResult.ContinueWith -> {
                    val nextCommands = lookup(result.scriptName)

                    if (nextCommands == null) {
                        ScriptFXLog.warn(
                            "continue_startscript: '${result.scriptName}' " +
                                    "не найден — '$scriptName' завершён"
                        )

                        cancelPendingWait()
                        finished = true
                        return
                    }

                    commands = nextCommands
                    scriptName = result.scriptName
                    index = 0
                    skipDepth = 0

                    onScriptChanged(result.scriptName)

                    ScriptFXLog.info(
                        "Скрипт продолжен как '$scriptName'"
                    )

                    return
                }
            }
        }

        finished = true

        ScriptFXLog.info(
            "Скрипт '$scriptName' завершён"
        )
    }
}
