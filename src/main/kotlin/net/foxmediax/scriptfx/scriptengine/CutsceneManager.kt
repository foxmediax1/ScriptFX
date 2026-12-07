package net.foxmediax.scriptfx.scriptengine

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.foxmediax.scriptfx.network.CutscenePayload
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.Mth
import net.minecraft.world.entity.Relative
import net.minecraft.world.level.GameType
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

object CutsceneManager {

    private data class SavedPos(
        val level: ServerLevel,
        val x: Double,
        val y: Double,
        val z: Double,
        val yaw: Float,
        val pitch: Float
    )

    private data class MoveAnim(
        val fromX: Double, val fromY: Double, val fromZ: Double,
        val fromYaw: Float, val fromPitch: Float,
        val toX: Double, val toY: Double, val toZ: Double,
        val toYaw: Float, val toPitch: Float,
        val startTick: Long,
        val durationTicks: Int
    )

    private data class PathPoint(
        val x: Double,
        val y: Double,
        val z: Double,
        val yaw: Float,
        val pitch: Float,
        val durationTicks: Int
    )

    private data class State(
        val mode: String,
        val projectName: String?,
        val locked: Boolean = false,
        val hudHidden: Boolean = false,
        val letterbox: Boolean = false,
        val letterboxHeight: Float = 0.15f,
        val savedPos: SavedPos? = null,
        val savedGameMode: GameType? = null,
        val move: MoveAnim? = null,
        val path: MutableList<PathPoint> = mutableListOf(),
        val pathBuilding: Boolean = false,
        val fov: Float = 70f,
        val cameraPlaced: Boolean = false
    )

    private val active = ConcurrentHashMap<UUID, State>()
    private var tickCounter = 0L

    /**
     * Проверяет только наличие катсцены, независимо от проекта.
     *
     * Используется системными механизмами, которым важно знать,
     * что игрок вообще находится в катсцене.
     */
    fun isInCutscene(player: ServerPlayer): Boolean =
        active.containsKey(player.uuid)

    /**
     * Проверяет, принадлежит ли активная катсцена указанному проекту.
     */
    fun isInCutscene(
        player: ServerPlayer,
        projectName: String?
    ): Boolean {
        val state = active[player.uuid] ?: return false

        return cutsceneProjectMatches(
            activeProject = state.projectName,
            requestedProject = projectName
        )
    }

    fun tick(server: MinecraftServer) {
        tickCounter++

        for ((uuid, state) in active) {
            val move = state.move ?: continue
            val player = server.playerList.getPlayer(uuid) ?: continue

            val elapsed = (tickCounter - move.startTick).toInt()

            if (elapsed >= move.durationTicks) {
                teleportQuiet(
                    player,
                    player.level() as ServerLevel,
                    move.toX,
                    move.toY,
                    move.toZ,
                    move.toYaw,
                    move.toPitch
                )

                active[uuid] = state.copy(move = null)

                if (active[uuid]?.path?.isNotEmpty() == true) {
                    startNextPathPoint(player)
                }

                continue
            }

            val t = elapsed.toFloat() / move.durationTicks
            val s = t * t * (3f - 2f * t)

            val x = lerp(move.fromX, move.toX, s)
            val y = lerp(move.fromY, move.toY, s)
            val z = lerp(move.fromZ, move.toZ, s)
            val yaw = lerpAngle(move.fromYaw, move.toYaw, s)
            val pitch = lerpAngle(move.fromPitch, move.toPitch, s)

            teleportQuiet(
                player,
                player.level() as ServerLevel,
                x,
                y,
                z,
                yaw,
                pitch
            )
        }
    }

    /**
     * Запускает катсцену.
     *
     * Для каждого игрока допускается только одна активная катсцена.
     * Проект-владелец сохраняется до завершения этого сеанса.
     */
    fun start(
        server: MinecraftServer,
        mode: String,
        targets: List<ServerPlayer>,
        projectName: String? = null
    ) {
        val owner = normalizeCutsceneProjectName(projectName)

        for (player in targets) {
            // Не позволяем другому проекту перезаписать активный сеанс.
            if (active.containsKey(player.uuid)) {
                continue
            }

            val level = player.level() as ServerLevel
            val saved = SavedPos(
                level,
                player.x,
                player.y,
                player.z,
                player.yRot,
                player.xRot
            )
            val prevMode = readGameMode(player)

            active[player.uuid] = State(
                mode = mode,
                projectName = owner,
                locked = true,
                savedPos = saved,
                savedGameMode = prevMode
            )

            writeGameMode(player, GameType.SPECTATOR)

            send(
                player,
                CutscenePayload(action = CutscenePayload.START)
            )
            send(
                player,
                CutscenePayload(
                    action = CutscenePayload.LOCK,
                    flag = true
                )
            )
        }
    }

    /**
     * Аварийное прерывание.
     *
     * Не проверяет проект: игрок сам запросил завершение катсцены.
     */
    fun abort(player: ServerPlayer) {
        val state = active.remove(player.uuid) ?: return

        restoreGameMode(player, state.savedGameMode)

        send(
            player,
            CutscenePayload(action = CutscenePayload.END)
        )
        send(
            player,
            CutscenePayload(
                action = CutscenePayload.LOCK,
                flag = false
            )
        )
    }

    /**
     * Служебное завершение без проверки владельца.
     *
     * Используется при прерывании игроком и остановке сервера.
     */
    fun endFor(player: ServerPlayer) {
        val state = active[player.uuid] ?: return

        state.savedPos?.let { pos ->
            teleportQuiet(
                player,
                pos.level,
                pos.x,
                pos.y,
                pos.z,
                pos.yaw,
                pos.pitch
            )
        }

        restoreGameMode(player, state.savedGameMode)
        active.remove(player.uuid)

        send(
            player,
            CutscenePayload(action = CutscenePayload.END)
        )
        send(
            player,
            CutscenePayload(
                action = CutscenePayload.LOCK,
                flag = false
            )
        )
    }

    /**
     * Завершает катсцены только указанного проекта.
     *
     * Возвращает количество завершённых сеансов.
     */
    fun endOwned(
        players: Collection<ServerPlayer>,
        projectName: String?
    ): Int {
        var ended = 0

        for (player in players) {
            val state = active[player.uuid] ?: continue

            if (
                !cutsceneProjectMatches(
                    activeProject = state.projectName,
                    requestedProject = projectName
                )
            ) {
                continue
            }

            endFor(player)
            ended++
        }

        return ended
    }

    /**
     * Глобальное служебное завершение.
     */
    fun end(
        server: MinecraftServer,
        players: Collection<ServerPlayer>
    ) {
        players.forEach { endFor(it) }
    }

    /**
     * Завершение всех катсцен при остановке сервера.
     */
    fun endAll(server: MinecraftServer) {
        active.keys.toList().forEach { uuid ->
            server.playerList.getPlayer(uuid)?.let { endFor(it) }
        }

        active.clear()
    }

    fun setCamera(
        player: ServerPlayer,
        x: Double,
        y: Double,
        z: Double,
        yaw: Float,
        pitch: Float,
        worldKey: String = "",
        projectName: String? = null
    ) {
        if (!isInCutscene(player, projectName)) return

        val level = resolveLevel(
            player.level().server,
            worldKey
        ) ?: player.level() as ServerLevel

        active.computeIfPresent(player.uuid) { _, state ->
            state.copy(move = null)
        }

        teleportQuiet(
            player,
            level,
            x,
            y,
            z,
            yaw,
            pitch
        )

        send(
            player,
            CutscenePayload(
                action = CutscenePayload.SET,
                x = x,
                y = y,
                z = z,
                yaw = yaw,
                pitch = pitch,
                worldKey = worldKey
            )
        )

        active.computeIfPresent(player.uuid) { _, state ->
            state.copy(
                move = null,
                cameraPlaced = true
            )
        }
    }

    fun moveCamera(
        player: ServerPlayer,
        x: Double,
        y: Double,
        z: Double,
        yaw: Float,
        pitch: Float,
        durationTicks: Int,
        projectName: String? = null
    ) {
        if (!isInCutscene(player, projectName)) return

        val duration = durationTicks.coerceAtLeast(1)

        val move = MoveAnim(
            fromX = player.x,
            fromY = player.y,
            fromZ = player.z,
            fromYaw = player.yRot,
            fromPitch = player.xRot,
            toX = x,
            toY = y,
            toZ = z,
            toYaw = yaw,
            toPitch = pitch,
            startTick = tickCounter,
            durationTicks = duration
        )

        active.computeIfPresent(player.uuid) { _, state ->
            state.copy(move = move)
        }

        send(
            player,
            CutscenePayload(
                action = CutscenePayload.MOVE,
                x = x,
                y = y,
                z = z,
                yaw = yaw,
                pitch = pitch,
                durationTicks = duration
            )
        )

        active.computeIfPresent(player.uuid) { _, state ->
            state.copy(
                move = move,
                cameraPlaced = true
            )
        }
    }

    fun setLock(
        player: ServerPlayer,
        locked: Boolean,
        projectName: String? = null
    ) {
        if (!isInCutscene(player, projectName)) return

        active.computeIfPresent(player.uuid) { _, state ->
            state.copy(locked = locked)
        }

        send(
            player,
            CutscenePayload(
                action = CutscenePayload.LOCK,
                flag = locked
            )
        )
    }

    fun setHud(
        player: ServerPlayer,
        hide: Boolean,
        projectName: String? = null
    ) {
        if (!isInCutscene(player, projectName)) return

        active.computeIfPresent(player.uuid) { _, state ->
            state.copy(hudHidden = hide)
        }

        send(
            player,
            CutscenePayload(
                action = CutscenePayload.HUD,
                flag = hide
            )
        )
    }

    fun setLetterbox(
        player: ServerPlayer,
        enabled: Boolean,
        height: Float = 0.15f,
        projectName: String? = null
    ) {
        if (!isInCutscene(player, projectName)) return

        val normalizedHeight = height.coerceIn(0f, 0.4f)

        active.computeIfPresent(player.uuid) { _, state ->
            state.copy(
                letterbox = enabled,
                letterboxHeight = normalizedHeight
            )
        }

        send(
            player,
            CutscenePayload(
                action = CutscenePayload.LETTERBOX,
                flag = enabled,
                value = normalizedHeight
            )
        )
    }

    /**
     * Прерывание по запросу игрока.
     * Не ограничивается проектом-владельцем.
     */
    fun onInterrupt(player: ServerPlayer) {
        endFor(player)

        ScriptFXLog.info(
            "Катсцена прервана игроком ${player.scoreboardName}"
        )
    }

    fun resolveTargets(
        context: ScriptContext,
        mode: String
    ): List<ServerPlayer> =
        when (mode.lowercase()) {
            "all" -> context.server.playerList.players
            else -> context.player?.let { listOf(it) }
                ?: context.server.playerList.players
        }

    // ---- game mode (26.1-safe) ----

    private fun readGameMode(player: ServerPlayer): GameType {
        return try {
            val gm = player.gameMode

            val method = gm.javaClass.methods.firstOrNull { m ->
                m.parameterCount == 0 &&
                        m.returnType == GameType::class.java &&
                        (
                                m.name.contains("GameMode", ignoreCase = true) ||
                                        m.name.contains("getMode", ignoreCase = true)
                                )
            }

            if (method != null) {
                method.isAccessible = true

                (method.invoke(gm) as? GameType)
                    ?: GameType.SURVIVAL
            } else {
                val field = gm.javaClass.declaredFields.firstOrNull {
                    it.type == GameType::class.java
                }

                field?.isAccessible = true

                (field?.get(gm) as? GameType)
                    ?: GameType.SURVIVAL
            }
        } catch (_: Throwable) {
            GameType.SURVIVAL
        }
    }

    private fun writeGameMode(
        player: ServerPlayer,
        mode: GameType
    ) {
        try {
            player.setGameMode(mode)
        } catch (t: Throwable) {
            ScriptFXLog.warn("setGameMode: ${t.message}")
        }
    }

    private fun restoreGameMode(
        player: ServerPlayer,
        mode: GameType?
    ) {
        writeGameMode(
            player,
            mode ?: GameType.SURVIVAL
        )
    }

    // ---- teleport + chunks ----

    private fun teleportQuiet(
        player: ServerPlayer,
        level: ServerLevel,
        x: Double,
        y: Double,
        z: Double,
        yaw: Float,
        pitch: Float
    ) {
        val cx = Mth.floor(x) shr 4
        val cz = Mth.floor(z) shr 4
        val radius = 4

        for (dx in -radius..radius) {
            for (dz in -radius..radius) {
                runCatching {
                    level.getChunk(cx + dx, cz + dz)
                }
            }
        }

        val ok = player.teleportTo(
            level,
            x,
            y,
            z,
            emptySet<Relative>(),
            yaw,
            pitch,
            true
        )

        player.resetFallDistance()
        player.setDeltaMovement(Vec3.ZERO)

        runCatching {
            level.chunkSource.chunkMap.move(player)
        }

        if (!ok) {
            ScriptFXLog.warn(
                "cutscene teleport failed: $x $y $z"
            )
        }
    }

    private fun resolveLevel(
        server: MinecraftServer,
        worldKey: String
    ): ServerLevel? {
        if (worldKey.isBlank()) return null

        return when (worldKey.lowercase()) {
            "overworld" -> server.overworld()
            "nether" -> server.getLevel(Level.NETHER)
            "end" -> server.getLevel(Level.END)
            else -> null
        }
    }

    private fun send(
        player: ServerPlayer,
        payload: CutscenePayload
    ) {
        if (ServerPlayNetworking.canSend(player, CutscenePayload.TYPE)) {
            ServerPlayNetworking.send(player, payload)
        }
    }

    private fun lerp(
        a: Double,
        b: Double,
        t: Float
    ) = a + (b - a) * t

    private fun lerp(
        a: Float,
        b: Float,
        t: Float
    ) = a + (b - a) * t

    private fun lerpAngle(
        from: Float,
        to: Float,
        t: Float
    ): Float {
        var diff = (to - from) % 360f

        if (diff > 180f) diff -= 360f
        if (diff < -180f) diff += 360f

        return from + diff * t
    }

    // ---- camera path ----

    fun pathStart(
        player: ServerPlayer,
        projectName: String? = null
    ) {
        active.computeIfPresent(player.uuid) { _, state ->
            if (
                !cutsceneProjectMatches(
                    state.projectName,
                    projectName
                )
            ) {
                return@computeIfPresent state
            }

            state.copy(
                path = mutableListOf(),
                pathBuilding = true,
                move = null
            )
        }
    }

    fun pathPoint(
        player: ServerPlayer,
        x: Double,
        y: Double,
        z: Double,
        yaw: Float,
        pitch: Float,
        durationTicks: Int,
        projectName: String? = null
    ) {
        active.computeIfPresent(player.uuid) { _, state ->
            if (
                !cutsceneProjectMatches(
                    state.projectName,
                    projectName
                )
            ) {
                return@computeIfPresent state
            }

            if (!state.pathBuilding) {
                return@computeIfPresent state
            }

            state.path.add(
                PathPoint(
                    x = x,
                    y = y,
                    z = z,
                    yaw = yaw,
                    pitch = pitch,
                    durationTicks = durationTicks.coerceAtLeast(1)
                )
            )

            state
        }
    }

    fun pathEnd(
        player: ServerPlayer,
        projectName: String? = null
    ): Int {
        val state = active[player.uuid] ?: return 0

        if (
            !cutsceneProjectMatches(
                state.projectName,
                projectName
            )
        ) {
            return 0
        }

        if (!state.pathBuilding || state.path.isEmpty()) {
            active.computeIfPresent(player.uuid) { _, current ->
                current.copy(pathBuilding = false)
            }

            return 0
        }

        val count = state.path.size

        active[player.uuid] = state.copy(
            pathBuilding = false
        )

        startNextPathPoint(player)

        return count
    }

    private fun startNextPathPoint(player: ServerPlayer) {
        val state = active[player.uuid] ?: return

        if (state.path.isEmpty()) {
            active[player.uuid] = state.copy(move = null)
            return
        }

        val point = state.path.removeAt(0)

        val move = MoveAnim(
            fromX = player.x,
            fromY = player.y,
            fromZ = player.z,
            fromYaw = player.yRot,
            fromPitch = player.xRot,
            toX = point.x,
            toY = point.y,
            toZ = point.z,
            toYaw = point.yaw,
            toPitch = point.pitch,
            startTick = tickCounter,
            durationTicks = point.durationTicks
        )

        active[player.uuid] = state.copy(
            move = move,
            cameraPlaced = true
        )

        send(
            player,
            CutscenePayload(
                action = CutscenePayload.MOVE,
                x = point.x,
                y = point.y,
                z = point.z,
                yaw = point.yaw,
                pitch = point.pitch,
                durationTicks = point.durationTicks
            )
        )
    }

    fun setFov(
        player: ServerPlayer,
        fov: Float,
        durationTicks: Int,
        projectName: String? = null
    ) {
        if (!isInCutscene(player, projectName)) return

        active.computeIfPresent(player.uuid) { _, state ->
            state.copy(fov = fov)
        }

        send(
            player,
            CutscenePayload(
                action = CutscenePayload.FOV,
                value = fov,
                durationTicks = durationTicks.coerceAtLeast(0)
            )
        )
    }

    fun lookAt(
        player: ServerPlayer,
        tx: Double,
        ty: Double,
        tz: Double,
        durationTicks: Int,
        projectName: String? = null
    ) {
        val state = active[player.uuid] ?: return

        if (
            !cutsceneProjectMatches(
                state.projectName,
                projectName
            )
        ) {
            return
        }

        val ox = player.x
        val oy = if (state.cameraPlaced) player.y else player.eyeY
        val oz = player.z

        val dx = tx - ox
        val dy = ty - oy
        val dz = tz - oz
        val horiz = kotlin.math.sqrt(dx * dx + dz * dz)

        val yaw = Math.toDegrees(
            kotlin.math.atan2(-dx, dz)
        ).toFloat()

        val pitch = Math.toDegrees(
            -kotlin.math.atan2(dy, horiz)
        ).toFloat()

        if (durationTicks <= 0) {
            setCamera(
                player,
                ox,
                oy,
                oz,
                yaw,
                pitch,
                projectName = projectName
            )
        } else {
            moveCamera(
                player,
                ox,
                oy,
                oz,
                yaw,
                pitch,
                durationTicks,
                projectName
            )
        }
    }

    private fun resolveActive(
        context: ScriptContext
    ): List<ServerPlayer> {
        val inCutscene = context.server.playerList.players.filter {
            isInCutscene(it, context.projectName)
        }

        val bound = context.player

        return if (bound != null) {
            inCutscene.filter { it == bound }
        } else {
            inCutscene
        }
    }
}