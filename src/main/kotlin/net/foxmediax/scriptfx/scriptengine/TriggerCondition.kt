package net.foxmediax.scriptfx.scriptengine

/**
 * Условие проверки триггера.
 *
 * key      — имя переменной или параметра;
 * operator — оператор сравнения;
 * value    — значение для сравнения.
 */
data class TriggerCondition(
    val key: String,
    val operator: String,
    val value: String
)