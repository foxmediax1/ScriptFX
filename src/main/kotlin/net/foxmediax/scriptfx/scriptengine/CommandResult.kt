
package net.foxmediax.scriptfx.scriptengine

/** Что делать ScriptRunner'у после выполнения одной команды. */
sealed class CommandResult {

    object Continue : CommandResult()

    data class Wait(
        val ticks: Long
    ) : CommandResult()

    /**
     * Ожидание условия.
     *
     * onCancel вызывается при принудительной остановке
     * раннера или ошибке в predicate.
     *
     * При штатном завершении predicate отмена не вызывается.
     */
    data class WaitUntil(
        val onCancel: () -> Unit = {},
        val predicate: () -> Boolean
    ) : CommandResult()

    /** Пропустить тело if { ... } до парной `}`. */
    object SkipBlock : CommandResult()

    object Stop : CommandResult()

    data class ContinueWith(
        val scriptName: String
    ) : CommandResult()
}
