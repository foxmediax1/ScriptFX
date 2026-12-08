
package net.foxmediax.scriptfx.client.vfx

internal data class VfxStopPlan(
    val projectName: String,
    val effectId: String,
    val found: Boolean,
    val instanceIds: List<Long>,
    val hasLegacyInstances: Boolean,
    val otherProjectsActive: Boolean
) {
    val legacyStopAllowed: Boolean
        get() = found &&
                hasLegacyInstances &&
                !otherProjectsActive

    val legacyStopBlocked: Boolean
        get() = found &&
                hasLegacyInstances &&
                otherProjectsActive
}

/**
 * Учёт экземпляров VFXWeaver по проектам.
 *
 * Один и тот же effectId может одновременно использоваться
 * несколькими проектами. Уникальные instanceId позволяют
 * останавливать экземпляры независимо друг от друга.
 *
 * Если API старой версии не возвращает instanceId,
 * используется безопасный fallback с проверкой остальных проектов.
 */
internal class VfxInstanceScope {

    private data class Entry(
        val projectName: String,
        val effectId: String,
        val instanceId: Long?,
        val expiresAtMillis: Long
    )

    private val entries = mutableListOf<Entry>()

    @Synchronized
    fun track(
        projectName: String?,
        effectId: String,
        instanceId: Long?,
        expiresAtMillis: Long
    ) {
        pruneExpired(System.currentTimeMillis())

        val projectKey = normalizeProject(projectName)
        val normalizedEffectId = effectId.trim()

        if (normalizedEffectId.isEmpty()) {
            return
        }

        entries.add(
            Entry(
                projectName = projectKey,
                effectId = normalizedEffectId,
                instanceId = instanceId?.takeIf { it > 0L },
                expiresAtMillis = expiresAtMillis
            )
        )
    }

    /**
     * Строит план остановки эффекта конкретного проекта.
     *
     * Записи не удаляются до подтверждения успешной остановки.
     * Это позволяет повторить попытку, если старая версия API
     * временно не может безопасно остановить эффект.
     */
    @Synchronized
    fun planStop(
        projectName: String?,
        effectId: String,
        nowMillis: Long
    ): VfxStopPlan {
        pruneExpired(nowMillis)

        val projectKey = normalizeProject(projectName)
        val normalizedEffectId = effectId.trim()

        if (normalizedEffectId.isEmpty()) {
            return emptyPlan(projectKey, normalizedEffectId)
        }

        val matching = entries.filter {
            it.projectName == projectKey &&
                    it.effectId == normalizedEffectId
        }

        if (matching.isEmpty()) {
            return emptyPlan(projectKey, normalizedEffectId)
        }

        val otherProjectsActive = entries.any {
            it.effectId == normalizedEffectId &&
                    it.projectName != projectKey
        }

        return VfxStopPlan(
            projectName = projectKey,
            effectId = normalizedEffectId,
            found = true,
            instanceIds = matching
                .mapNotNull { it.instanceId }
                .distinct(),
            hasLegacyInstances = matching.any {
                it.instanceId == null
            },
            otherProjectsActive = otherProjectsActive
        )
    }

    /**
     * Подтверждает остановку конкретных экземпляров.
     *
     * legacyStopSucceeded удаляет все записи проекта
     * с этим effectId, поскольку старый API останавливает
     * сразу все экземпляры по Identifier.
     */
    @Synchronized
    fun completeStop(
        plan: VfxStopPlan,
        stoppedInstanceIds: Set<Long>,
        legacyStopSucceeded: Boolean
    ) {
        if (!plan.found) {
            return
        }

        entries.removeAll { entry ->
            entry.projectName == plan.projectName &&
                    entry.effectId == plan.effectId &&
                    (
                            legacyStopSucceeded ||
                                    entry.instanceId in stoppedInstanceIds
                            )
        }
    }

    @Synchronized
    fun pruneExpired(nowMillis: Long) {
        entries.removeAll {
            it.expiresAtMillis <= nowMillis
        }
    }

    /**
     * Забирает все известные instanceId и очищает учёт.
     *
     * Используется при отключении клиента от сервера.
     */
    @Synchronized
    fun drainInstanceIds(): List<Long> {
        val ids = entries
            .mapNotNull { it.instanceId }
            .distinct()

        entries.clear()

        return ids
    }

    @Synchronized
    fun trackedCount(): Int = entries.size

    private fun emptyPlan(
        projectName: String,
        effectId: String
    ) = VfxStopPlan(
        projectName = projectName,
        effectId = effectId,
        found = false,
        instanceIds = emptyList(),
        hasLegacyInstances = false,
        otherProjectsActive = false
    )

    private fun normalizeProject(projectName: String?): String =
        projectName
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            .orEmpty()
}
