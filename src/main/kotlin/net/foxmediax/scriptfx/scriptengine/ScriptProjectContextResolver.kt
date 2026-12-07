package net.foxmediax.scriptfx.scriptengine

internal object ScriptProjectContextResolver {

    /**
     * Приоритет:
     *
     * 1. Проект, переданный явно.
     * 2. Проект, которому принадлежит запускаемый скрипт.
     * 3. Проект родительского контекста.
     */
    fun resolve(
        explicitProject: String? = null,
        scriptProject: String? = null,
        inheritedProject: String? = null
    ): String? {
        return sequenceOf(
            explicitProject,
            scriptProject,
            inheritedProject
        ).firstOrNull {
            !it.isNullOrBlank()
        }
    }
}