
package net.foxmediax.scriptfx.client.vfx

import net.fabricmc.api.EnvType
import net.fabricmc.api.Environment
import net.fabricmc.loader.api.FabricLoader
import net.foxmediax.scriptfx.scriptengine.ScriptFXLog
import net.minecraft.resources.Identifier
import java.lang.reflect.InvocationTargetException

@Environment(EnvType.CLIENT)
object VfxBridge {

    private data class PlayResult(
        val started: Boolean,
        val instanceId: Long? = null
    )

    private val instanceScope = VfxInstanceScope()

    val available: Boolean
        get() = FabricLoader.getInstance().isModLoaded("vfxweaver")

    /**
     * Запускает эффект в проектной области.
     *
     * При наличии playEffectId запоминает уникальный ID экземпляра.
     * В старых версиях использует playEffect без instanceId.
     */
    fun play(
        effectId: String,
        ticks: Int = 20,
        params: Map<String, Float> = emptyMap(),
        projectName: String = ""
    ) {
        if (!available) {
            ScriptFXLog.warn(
                "VFXWeaver не загружен — пропуск '$effectId'"
            )
            return
        }

        try {
            val id = toId(effectId)
            val api = Class.forName("dev.vfxweaver.api.VFXAPI")
            val boxed = HashMap(params)

            val result = invokePlay(
                api = api,
                id = id,
                ticks = ticks,
                params = boxed
            )

            if (!result.started) {
                ScriptFXLog.warn(
                    "VFX play('$effectId'): не удалось запустить эффект"
                )
                return
            }

            val safeTicks = ticks.coerceAtLeast(1)
            val expiresAt = System.currentTimeMillis() +
                    safeTicks * 50L +
                    2000L

            instanceScope.track(
                projectName = projectName,
                effectId = id.toString(),
                instanceId = result.instanceId,
                expiresAtMillis = expiresAt
            )

            if (result.instanceId != null) {
                ScriptFXLog.info(
                    "VFX '$effectId' запущен для проекта " +
                            "'${projectName.ifBlank { "shared" }}', " +
                            "instance=${result.instanceId}"
                )
            }
        } catch (t: Throwable) {
            ScriptFXLog.warn(
                "VFX play('$effectId') failed: ${t.message}"
            )
            t.printStackTrace()
        }
    }

    /**
     * Останавливает только экземпляры нужного проекта.
     *
     * Сначала используется stopEffect(instanceId).
     * Старый stopEffect(Identifier) вызывается лишь тогда,
     * когда по учёту ScriptFX этот эффект не принадлежит
     * одновременно другому проекту.
     */
    fun stop(
        effectId: String,
        projectName: String = ""
    ) {
        if (!available) {
            return
        }

        try {
            val id = toId(effectId)
            val api = Class.forName("dev.vfxweaver.api.VFXAPI")

            val plan = instanceScope.planStop(
                projectName = projectName,
                effectId = id.toString(),
                nowMillis = System.currentTimeMillis()
            )

            if (!plan.found) {
                return
            }

            val stoppedIds = mutableSetOf<Long>()
            var failedInstanceStop = false

            for (instanceId in plan.instanceIds) {
                if (stopInstance(api, instanceId)) {
                    stoppedIds.add(instanceId)
                } else {
                    failedInstanceStop = true

                    ScriptFXLog.warn(
                        "VFX: не удалось остановить instance=$instanceId"
                    )
                }
            }

            val needsLegacyStop =
                plan.hasLegacyInstances || failedInstanceStop

            var legacyStopSucceeded = false

            if (needsLegacyStop) {
                if (!plan.otherProjectsActive) {
                    legacyStopSucceeded = stopByEffectId(api, id)

                    if (!legacyStopSucceeded) {
                        ScriptFXLog.warn(
                            "VFX: старая остановка '$effectId' не удалась"
                        )
                    }
                } else {
                    ScriptFXLog.warn(
                        "VFX: остановка '$effectId' для проекта " +
                                "'${projectName.ifBlank { "shared" }}' " +
                                "ограничена: такой эффект активен в другом проекте, " +
                                "а API не предоставляет адресный instanceId"
                    )
                }
            }

            instanceScope.completeStop(
                plan = plan,
                stoppedInstanceIds = stoppedIds,
                legacyStopSucceeded = legacyStopSucceeded
            )
        } catch (t: Throwable) {
            ScriptFXLog.warn(
                "VFX stop('$effectId') failed: ${t.message}"
            )
        }
    }

    private fun invokePlay(
        api: Class<*>,
        id: Identifier,
        ticks: Int,
        params: Map<String, Float>
    ): PlayResult {
        val methods = api.methods

        // Современный API: уникальный instanceId.
        val instanceMethods = methods
            .filter { it.name == "playEffectId" }
            .sortedByDescending { it.parameterCount }

        for (method in instanceMethods) {
            try {
                val result = when {
                    method.parameterCount == 4 &&
                            Map::class.java.isAssignableFrom(
                                method.parameterTypes[2]
                            ) -> {
                        method.invoke(
                            null,
                            id,
                            ticks,
                            params,
                            null
                        )
                    }

                    method.parameterCount == 3 &&
                            Map::class.java.isAssignableFrom(
                                method.parameterTypes[2]
                            ) -> {
                        method.invoke(
                            null,
                            id,
                            ticks,
                            params
                        )
                    }

                    else -> continue
                }

                val instanceId = (result as? Number)?.toLong()

                if (instanceId != null && instanceId > 0L) {
                    return PlayResult(
                        started = true,
                        instanceId = instanceId
                    )
                }
            } catch (e: InvocationTargetException) {
                ScriptFXLog.warn(
                    "VFX playEffectId failed: " +
                            "${e.cause?.message ?: e.message}"
                )
            } catch (e: IllegalArgumentException) {
                // Проверяем следующий overload.
            } catch (e: ReflectiveOperationException) {
                ScriptFXLog.warn(
                    "VFX playEffectId reflection failed: ${e.message}"
                )
            }
        }

        // Старый API: эффект запускается, но адресного ID нет.
        val legacyMethods = methods
            .filter { it.name == "playEffect" }
            .sortedByDescending { it.parameterCount }

        for (method in legacyMethods) {
            try {
                val types = method.parameterTypes

                val result = when {
                    method.parameterCount == 4 &&
                            Map::class.java.isAssignableFrom(types[2]) -> {
                        method.invoke(
                            null,
                            id,
                            ticks,
                            params,
                            null
                        )
                    }

                    method.parameterCount == 3 &&
                            Map::class.java.isAssignableFrom(types[2]) -> {
                        method.invoke(
                            null,
                            id,
                            ticks,
                            params
                        )
                    }

                    method.parameterCount == 2 -> {
                        method.invoke(
                            null,
                            id,
                            ticks
                        )
                    }

                    method.parameterCount == 5 &&
                            types[2] == Float::class.javaPrimitiveType &&
                            Map::class.java.isAssignableFrom(types[3]) -> {
                        method.invoke(
                            null,
                            id,
                            ticks,
                            1f,
                            params,
                            null
                        )
                    }

                    method.parameterCount == 5 &&
                            Map::class.java.isAssignableFrom(types[2]) -> {
                        method.invoke(
                            null,
                            id,
                            ticks,
                            params,
                            null,
                            null
                        )
                    }

                    else -> continue
                }

                if (result is Boolean && !result) {
                    continue
                }

                return PlayResult(
                    started = true,
                    instanceId = null
                )
            } catch (e: InvocationTargetException) {
                ScriptFXLog.warn(
                    "VFX play invoke error: " +
                            "${e.cause?.message ?: e.message}"
                )
            } catch (e: IllegalArgumentException) {
                // Проверяем следующий overload.
            } catch (e: ReflectiveOperationException) {
                ScriptFXLog.warn(
                    "VFX play reflection failed: ${e.message}"
                )
            }
        }

        return PlayResult(started = false)
    }

    /**
     * Адресная остановка одного экземпляра.
     */
    private fun stopInstance(
        api: Class<*>,
        instanceId: Long
    ): Boolean {
        val method = api.methods.firstOrNull {
            it.name == "stopEffect" &&
                    it.parameterCount == 1 &&
                    (
                            it.parameterTypes[0] == Long::class.javaPrimitiveType ||
                                    it.parameterTypes[0] == Long::class.javaObjectType
                            )
        } ?: return false

        val result = method.invoke(null, instanceId)

        return result !is Boolean || result
    }

    /**
     * Совместимость со старым API.
     *
     * Этот метод останавливает все экземпляры указанного эффекта,
     * поэтому вызывается только после проверки проектной области.
     */
    private fun stopByEffectId(
        api: Class<*>,
        id: Identifier
    ): Boolean {
        val candidates = api.methods.filter {
            it.name in setOf("stopEffect", "sendStop", "stop") &&
                    it.parameterCount in 1..2 &&
                    it.parameterTypes[0].isAssignableFrom(id.javaClass)
        }

        for (method in candidates) {
            try {
                val result = if (method.parameterCount == 1) {
                    method.invoke(null, id)
                } else {
                    method.invoke(null, id, null)
                }

                if (result is Boolean) {
                    if (result) {
                        return true
                    }
                } else {
                    return true
                }
            } catch (e: InvocationTargetException) {
                ScriptFXLog.warn(
                    "VFX legacy stop failed: " +
                            "${e.cause?.message ?: e.message}"
                )
            } catch (e: ReflectiveOperationException) {
                ScriptFXLog.warn(
                    "VFX legacy stop reflection failed: ${e.message}"
                )
            }
        }

        return false
    }

    fun shake(
        amplitude: Float = 0.25f,
        ticks: Int = 20,
        projectName: String = ""
    ) {
        play(
            effectId = "camera_shake",
            ticks = ticks,
            params = mapOf(
                "amplitude_x" to amplitude,
                "amplitude_y" to amplitude
            ),
            projectName = projectName
        )
    }

    fun roll(
        ticks: Int = 40,
        projectName: String = ""
    ) {
        play(
            "camera_roll",
            ticks,
            projectName = projectName
        )
    }

    fun letterbox(
        ticks: Int = 60,
        projectName: String = ""
    ) {
        play(
            "letterbox",
            ticks,
            projectName = projectName
        )
    }

    fun flash(
        ticks: Int = 12,
        projectName: String = ""
    ) {
        play(
            "screen_flash",
            ticks,
            projectName = projectName
        )
    }

    /**
     * Обрабатывает сетевой пакет с проектной областью.
     */
    fun handlePayload(
        action: String,
        effectId: String,
        ticks: Int,
        p0: Float,
        p1: Float,
        projectName: String = ""
    ) {
        when (action) {
            VfxAction.STOP -> {
                stop(effectId, projectName)
            }

            VfxAction.SHAKE -> {
                shake(
                    amplitude = if (p0 > 0f) p0 else 0.25f,
                    ticks = ticks,
                    projectName = projectName
                )
            }

            VfxAction.ROLL -> {
                roll(ticks, projectName)
            }

            VfxAction.LETTERBOX -> {
                letterbox(ticks, projectName)
            }

            VfxAction.FLASH -> {
                flash(ticks, projectName)
            }

            else -> {
                val params = mutableMapOf<String, Float>()

                if (p0 != 0f) {
                    params["amplitude_x"] = p0
                }

                if (p1 != 0f) {
                    params["amplitude_y"] = p1
                }

                play(
                    effectId = effectId.ifBlank {
                        "camera_shake"
                    },
                    ticks = ticks,
                    params = params,
                    projectName = projectName
                )
            }
        }
    }

    /**
     * Очищает учёт по истёкшим эффектам.
     * Вызывается каждый клиентский тик.
     */
    fun tick() {
        instanceScope.pruneExpired(
            System.currentTimeMillis()
        )
    }

    /**
     * При отключении клиента останавливает известные экземпляры,
     * которые ещё можно адресовать по instanceId.
     *
     * Старые экземпляры без ID не останавливаются глобально,
     * поскольку это могло бы задеть эффекты других модов.
     */
    fun clear() {
        val instanceIds = instanceScope.drainInstanceIds()

        if (!available || instanceIds.isEmpty()) {
            return
        }

        try {
            val api = Class.forName("dev.vfxweaver.api.VFXAPI")

            for (instanceId in instanceIds) {
                try {
                    stopInstance(api, instanceId)
                } catch (t: Throwable) {
                    ScriptFXLog.warn(
                        "VFX disconnect cleanup failed for " +
                                "instance=$instanceId: ${t.message}"
                    )
                }
            }
        } catch (t: Throwable) {
            ScriptFXLog.warn(
                "VFX disconnect cleanup failed: ${t.message}"
            )
        }
    }

    private fun toId(raw: String): Identifier {
        val clean = raw.trim().removeSurrounding("\"")

        return if (clean.contains(':')) {
            Identifier.parse(clean)
        } else {
            Identifier.fromNamespaceAndPath(
                "vfxweaver",
                clean
            )
        }
    }

    private object VfxAction {
        const val STOP = "stop"
        const val SHAKE = "shake"
        const val ROLL = "roll"
        const val LETTERBOX = "letterbox"
        const val FLASH = "flash"
    }
}
