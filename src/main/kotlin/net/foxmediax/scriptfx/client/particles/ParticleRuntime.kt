package net.foxmediax.scriptfx.client.particles

import net.foxmediax.scriptfx.network.ParticlePayload
import net.foxmediax.scriptfx.npc.ScriptNpcEntity
import net.foxmediax.scriptfx.particles.Flipbook
import net.foxmediax.scriptfx.particles.ParticleEffect
import net.foxmediax.scriptfx.particles.ParticleRegistry
import net.foxmediax.scriptfx.particles.molang.SimpleMolang
import net.minecraft.client.Minecraft
import kotlin.math.sqrt
import kotlin.random.Random

data class LiveParticle(
    var x: Float,
    var y: Float,
    var z: Float,
    var vx: Float,
    var vy: Float,
    var vz: Float,
    var age: Float,
    val maxAge: Float,
    var sizeX: Float,
    var sizeY: Float,
    var r: Float,
    var g: Float,
    var b: Float,
    var a: Float,
    var uvU0: Float,
    var uvV0: Float,
    var uvU1: Float,
    var uvV1: Float,
    val ax: Float = 0f,
    val ay: Float = 0f,
    val az: Float = 0f,
    val flipbook: Flipbook? = null,
    val baseUvX: Float = 0f,
    val baseUvY: Float = 0f,
    val texW: Float = 128f,
    val texH: Float = 128f,
    val baseR: Float = 1f,
    val baseG: Float = 1f,
    val baseB: Float = 1f,
    val baseA: Float = 1f,
    val rand1: Float = 0f,
    val rand2: Float = 0f,
    val rand3: Float = 0f,
    val rand4: Float = 0f
)

object ParticleRuntime {

    /** Визуал через ванильный ParticleEngine (стабильно на 26.1). */
    private fun emitVanilla() {
        val level = Minecraft.getInstance().level ?: return
        forEachParticle { _, p ->
            if (Random.Default.nextFloat() > 0.45f) return@forEachParticle
            if (p.a < 0.05f) return@forEachParticle

            val x = p.x.toDouble()
            val y = p.y.toDouble()
            val z = p.z.toDouble()
            val scale = (p.sizeX * 2f).coerceIn(0.25f, 1.5f)

            val dustOk = runCatching {
                val ri = (p.r.coerceIn(0f, 1f) * 255).toInt()
                val gi = (p.g.coerceIn(0f, 1f) * 255).toInt()
                val bi = (p.b.coerceIn(0f, 1f) * 255).toInt()
                val color = (ri shl 16) or (gi shl 8) or bi
                val opts = net.minecraft.core.particles.DustParticleOptions(color, scale)
                level.addParticle(opts, x, y, z, 0.0, 0.0, 0.0)
                true
            }.getOrDefault(false)

            if (!dustOk) {
                val type = when {
                    p.r > 0.8f && p.g > 0.6f -> net.minecraft.core.particles.ParticleTypes.FLAME
                    p.a < 0.5f -> net.minecraft.core.particles.ParticleTypes.CLOUD
                    else -> net.minecraft.core.particles.ParticleTypes.END_ROD
                }
                level.addParticle(type, x, y, z, 0.0, 0.02, 0.0)
            }
        }
    }

    private val emitters = ArrayList<ActiveEmitter>()


    class ActiveEmitter(
        val effect: ParticleEffect,
        var originX: Double,
        var originY: Double,
        var originZ: Double,
        var followNpcId: String? = null,
        val offsetX: Double = 0.0,
        val offsetY: Double = 0.0,
        val offsetZ: Double = 0.0,
        var ageSec: Float = 0f,
        var spawnAcc: Float = 0f,
        var lastBurstTime: Float = 0f,
        val particles: ArrayList<LiveParticle> = ArrayList(),
        val rng: Random = Random.Default,
        val projectName: String = ""
    ) {
        val finished: Boolean
            get() {
                val npcId = followNpcId

                if (npcId != null) {
                    return particles.isEmpty() &&
                            ageSec > 0.5f &&
                            findNpc(npcId, projectName) == null
                }

                val emitterDone = when (effect.lifetimeMode) {
                    ParticleEffect.LifetimeMode.ONCE ->
                        ageSec >= effect.activeTime

                    ParticleEffect.LifetimeMode.LOOPING ->
                        false
                }

                return emitterDone && particles.isEmpty()
            }
    }

    private fun findNpc(
        npcId: String,
        projectName: String? = null
    ): ScriptNpcEntity? {
        val level = Minecraft.getInstance().level ?: return null

        return resolveParticleNpc(
            candidates = level.entitiesForRendering()
                .filterIsInstance<ScriptNpcEntity>(),
            npcId = npcId,
            projectName = projectName,
            npcIdOf = { it.npcId },
            projectNameOf = { it.projectName }
        )
    }


    fun clear() {
        emitters.clear()
    }

    fun forEachParticle(block: (ActiveEmitter, LiveParticle) -> Unit) {
        for (em in emitters) {
            for (p in em.particles) block(em, p)
        }
    }

    fun tick(dtSec: Float) {
        if (dtSec <= 0f) return
        val it = emitters.iterator()
        while (it.hasNext()) {
            val em = it.next()
            em.ageSec += dtSec

            em.followNpcId?.let { id ->
                val npc = findNpc(id, em.projectName)

                if (npc != null) {
                    em.originX = npc.x + em.offsetX
                    em.originY = npc.y + em.offsetY
                    em.originZ = npc.z + em.offsetZ
                }
            }

            val stillActive = when {
                em.followNpcId != null -> true
                else -> when (em.effect.lifetimeMode) {
                    ParticleEffect.LifetimeMode.ONCE -> em.ageSec < em.effect.activeTime
                    ParticleEffect.LifetimeMode.LOOPING -> true
                }
            }

            when (em.effect.rateMode) {
                ParticleEffect.RateMode.STEADY -> {
                    if (stillActive) {
                        em.spawnAcc += em.effect.spawnRate * dtSec
                        while (em.spawnAcc >= 1f && em.particles.size < em.effect.maxParticles) {
                            em.spawnAcc -= 1f
                            spawnOne(em)
                            emitVanilla()
                        }
                    }
                }
                ParticleEffect.RateMode.INSTANT -> {
                    val timeSinceLastBurst = em.ageSec - em.lastBurstTime
                    val shouldBurst = when (em.effect.lifetimeMode) {
                        ParticleEffect.LifetimeMode.ONCE ->
                            em.lastBurstTime == 0f && em.ageSec < em.effect.activeTime
                        ParticleEffect.LifetimeMode.LOOPING ->
                            timeSinceLastBurst >= em.effect.activeTime
                    }
                    if (shouldBurst && stillActive) {
                        val count = em.effect.spawnRate.toInt().coerceIn(1, em.effect.maxParticles)
                        repeat(count) { spawnOne(em) }
                        em.lastBurstTime = em.ageSec
                    }
                }
            }

            val pit = em.particles.iterator()
            while (pit.hasNext()) {
                val p = pit.next()
                p.age += dtSec

                p.flipbook?.let { fb ->
                    val t = if (fb.stretchToLifetime && p.maxAge > 0f) {
                        (p.age / p.maxAge).coerceIn(0f, 0.999f)
                    } else {
                        p.age
                    }
                    val frame = if (fb.stretchToLifetime) {
                        (t * fb.maxFrame).toInt().coerceIn(0, (fb.maxFrame - 1).coerceAtLeast(0))
                    } else {
                        (p.age * fb.maxFrame).toInt().coerceIn(0, (fb.maxFrame - 1).coerceAtLeast(0))
                    }
                    val u = p.baseUvX + fb.stepU * frame
                    val v = p.baseUvY + fb.stepV * frame
                    p.uvU0 = (u / p.texW).coerceIn(0f, 1f)
                    p.uvV0 = (v / p.texH).coerceIn(0f, 1f)
                    p.uvU1 = ((u + fb.sizeU) / p.texW).coerceIn(0f, 1f)
                    p.uvV1 = ((v + fb.sizeV) / p.texH).coerceIn(0f, 1f)
                }

                if (p.age >= p.maxAge) {
                    pit.remove()
                    continue
                }

                val life = if (p.maxAge > 1e-6f) (p.age / p.maxAge).coerceIn(0f, 1f) else 1f
                p.a = p.baseA * (1f - life)
                p.r = p.baseR
                p.g = p.baseG
                p.b = p.baseB

                if (em.effect.sizeExprX != null || em.effect.sizeExprY != null) {
                    val c = SimpleMolang.Ctx(
                        random1 = p.rand1,
                        random2 = p.rand2,
                        random3 = p.rand3,
                        random4 = p.rand4,
                        particleAge = p.age,
                        particleLifetime = p.maxAge,
                        emitterAge = em.ageSec,
                        emitterLifetime = em.effect.activeTime
                    )
                    if (em.effect.sizeExprX != null) {
                        p.sizeX = SimpleMolang.eval(em.effect.sizeExprX, p.sizeX, c)
                            .coerceIn(0.02f, 2f)
                    }
                    if (em.effect.sizeExprY != null) {
                        p.sizeY = SimpleMolang.eval(em.effect.sizeExprY, p.sizeY, c)
                            .coerceIn(0.02f, 2f)
                    }
                }

                p.vx += (em.effect.accelX + p.ax) * dtSec
                p.vy += (em.effect.accelY + p.ay) * dtSec
                p.vz += (em.effect.accelZ + p.az) * dtSec
                p.x += p.vx * dtSec
                p.y += p.vy * dtSec
                p.z += p.vz * dtSec
            }

            if (em.finished) it.remove()
        }
    }

    private fun spawnOne(em: ActiveEmitter) {
        try {
            if (em.particles.size >= em.effect.maxParticles) return
            val e = em.effect
            val r1 = em.rng.nextFloat()
            val r2 = em.rng.nextFloat()
            val r3 = em.rng.nextFloat()
            val r4 = em.rng.nextFloat()

            val ctx = SimpleMolang.Ctx(
                random1 = r1,
                random2 = r2,
                random3 = r3,
                random4 = r4,
                particleAge = 0f,
                particleLifetime = e.particleLifetime
            )

            val lifetime = SimpleMolang.eval(e.lifetimeExpr, e.particleLifetime, ctx)
                .coerceAtLeast(0.05f)
            val speed = SimpleMolang.eval(e.speedExpr, e.initialSpeed, ctx)
            val ax = SimpleMolang.eval(e.accelExprX, e.accelX, ctx)
            val ay = SimpleMolang.eval(e.accelExprY, e.accelY, ctx)
            val az = SimpleMolang.eval(e.accelExprZ, e.accelZ, ctx)
            val sx = SimpleMolang.eval(e.sizeExprX, e.sizeX, ctx).coerceIn(0.02f, 2f)
            val sy = SimpleMolang.eval(e.sizeExprY, e.sizeY, ctx).coerceIn(0.02f, 2f)

            val (ox, oy, oz) = e.sampleSpawnOffset(em.rng)
            val (dx, dy, dz) = directionFor(e, ox, oy, oz, em.rng)
            val len = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-4f)

            val u0 = (e.uvX / e.texW).coerceIn(0f, 1f)
            val v0 = (e.uvY / e.texH).coerceIn(0f, 1f)
            val u1 = ((e.uvX + e.uvW) / e.texW).coerceIn(0f, 1f)
            val v1 = ((e.uvY + e.uvH) / e.texH).coerceIn(0f, 1f)

            em.particles.add(
                LiveParticle(
                    x = (em.originX + ox).toFloat(),
                    y = (em.originY + oy).toFloat(),
                    z = (em.originZ + oz).toFloat(),
                    vx = dx / len * speed,
                    vy = dy / len * speed,
                    vz = dz / len * speed,
                    age = 0f,
                    maxAge = lifetime,
                    sizeX = sx,
                    sizeY = sy,
                    r = e.colorR,
                    g = e.colorG,
                    b = e.colorB,
                    a = e.colorA,
                    uvU0 = u0,
                    uvV0 = v0,
                    uvU1 = u1,
                    uvV1 = v1,
                    ax = ax,
                    ay = ay,
                    az = az,
                    flipbook = e.flipbook,
                    baseUvX = e.uvX,
                    baseUvY = e.uvY,
                    texW = e.texW,
                    texH = e.texH,
                    baseR = e.colorR,
                    baseG = e.colorG,
                    baseB = e.colorB,
                    baseA = e.colorA,
                    rand1 = r1,
                    rand2 = r2,
                    rand3 = r3,
                    rand4 = r4
                )
            )
        } catch (t: Throwable) {
            t.printStackTrace()
            net.foxmediax.scriptfx.scriptengine.ScriptFXLog.warn(
                "spawnOne failed: ${t.message}"
            )
        }
    }

    private fun directionFor(
        e: ParticleEffect,
        ox: Float,
        oy: Float,
        oz: Float,
        rng: Random
    ): Triple<Float, Float, Float> {
        return when (e.shape) {
            is ParticleEffect.EmitterShape.Sphere,
            is ParticleEffect.EmitterShape.Disc -> {
                val len = sqrt(ox * ox + oy * oy + oz * oz)
                if (len > 1e-4f) Triple(ox / len, oy / len, oz / len)
                else randomDir(rng)
            }
            else -> randomDir(rng)
        }
    }

    private fun randomDir(rng: Random): Triple<Float, Float, Float> {
        val dx = rng.nextFloat() * 2f - 1f
        val dy = (rng.nextFloat() * 2f - 1f) * 0.5f + 0.5f
        val dz = rng.nextFloat() * 2f - 1f
        return Triple(dx, dy, dz)
    }


    fun handlePayload(payload: ParticlePayload) {
        when (payload.action) {

            ParticlePayload.AAA -> {
                val scale = payload.targetNpcId.toFloatOrNull() ?: 1f

                AaaParticleBridge.play(
                    payload.effectId,
                    payload.x,
                    payload.y,
                    payload.z,
                    scale
                )
            }

            ParticlePayload.PLAY -> {
                ParticleRegistry.reload()

                val entry = ParticleRegistry.getEntry(
                    payload.projectName,
                    payload.effectId
                )

                if (entry == null) {
                    net.foxmediax.scriptfx.scriptengine.ScriptFXLog.warn(
                        "particle_play: эффект не найден или неоднозначен: " +
                                "${payload.projectName}/${payload.effectId}"
                    )
                    return
                }

                val effect = entry.effect
                val project = entry.project

                emitters.removeAll { emitter ->
                    emitter.projectName == project &&
                            emitter.effect.identifier == effect.identifier &&
                            emitter.followNpcId == null &&
                            kotlin.math.abs(emitter.originX - payload.x) < 0.1 &&
                            kotlin.math.abs(emitter.originY - payload.y) < 0.1 &&
                            kotlin.math.abs(emitter.originZ - payload.z) < 0.1
                }

                val emitter = ActiveEmitter(
                    effect = effect,
                    originX = payload.x,
                    originY = payload.y,
                    originZ = payload.z,
                    projectName = project
                )

                when (effect.rateMode) {
                    ParticleEffect.RateMode.INSTANT -> {
                        val count = effect.spawnRate
                            .toInt()
                            .coerceIn(1, effect.maxParticles)

                        repeat(count) {
                            spawnOne(emitter)
                        }

                        emitter.lastBurstTime = 0f
                    }

                    ParticleEffect.RateMode.STEADY -> {
                        val burst = effect.spawnRate
                            .toInt()
                            .coerceIn(1, 8)

                        repeat(burst) {
                            spawnOne(emitter)
                        }
                    }
                }

                emitters.add(emitter)

                net.foxmediax.scriptfx.scriptengine.ScriptFXLog.info(
                    "particle_play: ${project}/${effect.identifier} " +
                            "particles=${emitter.particles.size}"
                )
            }

            ParticlePayload.ATTACH -> {
                ParticleRegistry.reload()

                val entry = ParticleRegistry.getEntry(
                    payload.projectName,
                    payload.effectId
                ) ?: return

                val effect = entry.effect
                val project = entry.project
                val npcId = payload.targetNpcId

                emitters.removeAll { emitter ->
                    emitter.projectName == project &&
                            emitter.followNpcId == npcId &&
                            emitter.effect.identifier == effect.identifier
                }

                val npc = findNpc(npcId, project)

                val emitter = ActiveEmitter(
                    effect = effect,
                    originX = (npc?.x ?: 0.0) + payload.x,
                    originY = (npc?.y ?: 0.0) + payload.y,
                    originZ = (npc?.z ?: 0.0) + payload.z,
                    followNpcId = npcId,
                    offsetX = payload.x,
                    offsetY = payload.y,
                    offsetZ = payload.z,
                    projectName = project
                )

                if (effect.rateMode == ParticleEffect.RateMode.INSTANT) {
                    val count = effect.spawnRate
                        .toInt()
                        .coerceIn(1, effect.maxParticles)

                    repeat(count) {
                        spawnOne(emitter)
                    }

                    emitter.lastBurstTime = 0f
                }

                emitters.add(emitter)
            }

            ParticlePayload.DETACH -> {
                val npcId = payload.targetNpcId
                val project = payload.projectName
                    .takeIf { it.isNotBlank() }

                emitters.removeAll { emitter ->
                    matchesParticleProject(
                        emitterProjectName = emitter.projectName,
                        projectName = project
                    ) &&
                            emitter.followNpcId == npcId &&
                            (
                                    payload.effectId.isBlank() ||
                                            emitter.effect.identifier == payload.effectId ||
                                            emitter.effect.identifier.substringAfter(':') ==
                                            payload.effectId
                                    )
                }
            }

            ParticlePayload.STOP -> {
                val project = payload.projectName
                    .takeIf { it.isNotBlank() }

                emitters.removeAll { emitter ->
                    matchesParticleProject(
                        emitterProjectName = emitter.projectName,
                        projectName = project
                    ) &&
                            (
                                    emitter.effect.identifier == payload.effectId ||
                                            emitter.effect.identifier.substringAfter(':') ==
                                            payload.effectId
                                    )
                }
            }

            ParticlePayload.STOP_ALL -> {
                val project = payload.projectName
                    .takeIf { it.isNotBlank() }

                if (project == null) {
                    emitters.clear()
                } else {
                    emitters.removeAll { emitter ->
                        emitter.projectName == project
                    }
                }
            }
        }
    }

}