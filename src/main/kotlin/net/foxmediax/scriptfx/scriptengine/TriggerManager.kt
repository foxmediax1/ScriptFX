
package net.foxmediax.scriptfx.scriptengine

import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.EntityType
import net.minecraft.world.level.Level
import java.util.EnumMap
import java.util.UUID

object TriggerManager {

    private const val FIGHT_CHECK_INTERVAL = 20

    private val checkpoints = mutableListOf<Trigger.Checkpoint>()
    private val worldStarts = mutableListOf<Trigger.WorldStart>()

    private val globalPlay =
        EnumMap<GlobalPlayEvent, MutableList<Trigger.GlobalPlay>>(
            GlobalPlayEvent::class.java
        )

    private val activationTracker = TriggerActivationTracker()

    /**
     * Триггеры, зарегистрированные из JSON TriggerRegistry.
     *
     * Хранятся отдельно, чтобы обновление JSON-реестра
     * не удаляло триггеры, пришедшие из .sfxs.
     */
    private val registryTriggers = mutableListOf<Trigger>()

    private val wasDragonPresent =
        HashMap<ServerLevel, Boolean>()

    private val wasWitherPresent =
        HashMap<ServerLevel, Boolean>()

    private val lastFoodLevel =
        HashMap<UUID, Int>()

    private var tickCounter = 0L

    fun clear() {
        checkpoints.clear()
        worldStarts.clear()
        globalPlay.clear()

        registryTriggers.clear()
        activationTracker.clear()

        wasDragonPresent.clear()
        wasWitherPresent.clear()
        lastFoodLevel.clear()

        tickCounter = 0L
    }

    fun register(trigger: Trigger) {
        addTriggerInternal(trigger)
    }

    /**
     * Заменяет только набор триггеров JSON-реестра.
     *
     * Триггеры, зарегистрированные через TriggerParser.registerAll(),
     * остаются нетронутыми.
     */
    fun replaceRegistryTriggers(triggers: Collection<Trigger>) {
        registryTriggers.toList().forEach { oldTrigger ->
            removeTriggerInternal(oldTrigger)
            activationTracker.removeTrigger(oldTrigger)
        }

        registryTriggers.clear()

        for (trigger in triggers) {
            addTriggerInternal(trigger)
            registryTriggers.add(trigger)
        }
    }

    private fun addTriggerInternal(trigger: Trigger) {
        when (trigger) {
            is Trigger.Checkpoint -> {
                checkpoints.add(trigger)
            }

            is Trigger.WorldStart -> {
                worldStarts.add(trigger)
            }

            is Trigger.GlobalPlay -> {
                globalPlay
                    .getOrPut(trigger.event) { mutableListOf() }
                    .add(trigger)
            }
        }
    }

    private fun removeTriggerInternal(trigger: Trigger) {
        when (trigger) {
            is Trigger.Checkpoint -> {
                checkpoints.removeAll { it === trigger }
            }

            is Trigger.WorldStart -> {
                worldStarts.removeAll { it === trigger }
            }

            is Trigger.GlobalPlay -> {
                val eventTriggers = globalPlay[trigger.event]
                    ?: return

                eventTriggers.removeAll { it === trigger }

                if (eventTriggers.isEmpty()) {
                    globalPlay.remove(trigger.event)
                }
            }
        }
    }

    private fun triggersFor(
        event: GlobalPlayEvent
    ): List<Trigger.GlobalPlay> =
        globalPlay[event] ?: emptyList()

    fun onServerTick(server: MinecraftServer) {
        tickCounter++

        if (checkpoints.isNotEmpty()) {
            checkCheckpoints(server)
        }

        if (globalPlay.isNotEmpty()) {
            checkGlobalEntityFights(server)
            checkPlayerEat(server)
        }
    }

    // ==================== ПОДКЛЮЧЕНИЕ ИГРОКА ====================

    fun onPlayerJoin(
        server: MinecraftServer,
        player: ServerPlayer
    ) {
        lastFoodLevel.remove(player.uuid)

        worldStarts.forEach { trigger ->
            fire(trigger, server, player)
        }
    }

    fun onPlayerLeave(uuid: UUID) {
        lastFoodLevel.remove(uuid)
        activationTracker.removePlayer(uuid)
    }

    // ==================== СОБЫТИЯ ИГРОКА ====================

    fun onPlayerDeath(
        server: MinecraftServer,
        player: ServerPlayer
    ) {
        triggersFor(GlobalPlayEvent.PLAYER_DEATH)
            .forEach { trigger ->
                fire(trigger, server, player)
            }
    }

    fun onPlayerRespawn(
        server: MinecraftServer,
        player: ServerPlayer
    ) {
        lastFoodLevel.remove(player.uuid)

        triggersFor(GlobalPlayEvent.PLAYER_RESPAWN)
            .forEach { trigger ->
                fire(trigger, server, player)
            }
    }

    fun onPlayerTeleport(
        server: MinecraftServer,
        player: ServerPlayer
    ) {
        if (CutsceneManager.isInCutscene(player)) {
            return
        }

        triggersFor(GlobalPlayEvent.PLAYER_TP)
            .forEach { trigger ->
                fire(trigger, server, player)
            }
    }

    fun onPlayerClick(
        server: MinecraftServer,
        player: ServerPlayer,
        itemId: String
    ) {
        triggersFor(GlobalPlayEvent.PLAYER_CLICK)
            .filter { trigger ->
                matchesItemId(trigger.itemId, itemId)
            }
            .forEach { trigger ->
                fire(trigger, server, player)
            }
    }

    private fun matchesItemId(
        expected: String?,
        actual: String
    ): Boolean {
        if (expected == null) {
            return false
        }

        val normalized = if (":" in expected) {
            expected
        } else {
            "minecraft:$expected"
        }

        return normalized.equals(
            actual,
            ignoreCase = true
        )
    }

    // ==================== КОНТРОЛЬНЫЕ ТОЧКИ ====================

    private fun checkCheckpoints(server: MinecraftServer) {
        val players = server.playerList.players

        if (players.isEmpty()) {
            return
        }

        for (checkpoint in checkpoints) {
            val level = CommandRegistry.resolveLevel(
                server,
                checkpoint.dimension
            ) ?: continue

            val radiusSq = checkpoint.radius * checkpoint.radius

            for (player in players) {
                if (CutsceneManager.isInCutscene(player)) {
                    continue
                }

                val inside =
                    player.level() == level &&
                            player.position().distanceToSqr(
                                checkpoint.x,
                                checkpoint.y,
                                checkpoint.z
                            ) <= radiusSq

                val transition =
                    activationTracker.updateCheckpointState(
                        playerId = player.uuid,
                        checkpoint = checkpoint,
                        isInside = inside
                    )

                if (
                    activationTracker.shouldFireOnCheckpointTransition(
                        checkpoint,
                        transition
                    )
                ) {
                    fire(checkpoint, server, player)
                }
            }
        }
    }

    // ==================== СОБЫТИЯ МИРА ====================

    private fun checkGlobalEntityFights(
        server: MinecraftServer
    ) {
        val dragonTriggers = triggersFor(
            GlobalPlayEvent.ENDER_DRAGON_FIGHT
        )

        val witherTriggers = triggersFor(
            GlobalPlayEvent.WITHER_BOSS_FIGHT
        )

        if (
            dragonTriggers.isEmpty() &&
            witherTriggers.isEmpty()
        ) {
            return
        }

        if (tickCounter % FIGHT_CHECK_INTERVAL != 0L) {
            return
        }

        for (level in server.allLevels) {
            val playersInLevel = server.playerList.players.filter {
                it.level() == level
            }

            if (playersInLevel.isEmpty()) {
                continue
            }

            if (
                dragonTriggers.isNotEmpty() &&
                level.dimension() == Level.END
            ) {
                val present = level
                    .getEntities(EntityType.ENDER_DRAGON) {
                        it.isAlive
                    }
                    .isNotEmpty()

                if (present && wasDragonPresent[level] != true) {
                    dragonTriggers.forEach { trigger ->
                        playersInLevel.forEach { player ->
                            fire(trigger, server, player)
                        }
                    }
                }

                wasDragonPresent[level] = present
            }

            if (witherTriggers.isNotEmpty()) {
                val present = level
                    .getEntities(EntityType.WITHER) {
                        it.isAlive
                    }
                    .isNotEmpty()

                if (present && wasWitherPresent[level] != true) {
                    witherTriggers.forEach { trigger ->
                        playersInLevel.forEach { player ->
                            fire(trigger, server, player)
                        }
                    }
                }

                wasWitherPresent[level] = present
            }
        }
    }

    private fun checkPlayerEat(server: MinecraftServer) {
        val eatTriggers = triggersFor(
            GlobalPlayEvent.PLAYER_EAT
        )

        if (eatTriggers.isEmpty()) {
            return
        }

        for (player in server.playerList.players) {
            val current = player.foodData.foodLevel
            val previous = lastFoodLevel[player.uuid]

            if (previous != null && current > previous) {
                eatTriggers.forEach { trigger ->
                    fire(trigger, server, player)
                }
            }

            lastFoodLevel[player.uuid] = current
        }
    }

    // ==================== ЗАПУСК СКРИПТОВ ====================

    private fun fire(
        trigger: Trigger,
        server: MinecraftServer,
        player: ServerPlayer
    ) {
        if (!activationTracker.canFire(trigger)) {
            return
        }

        val started = ScriptManager.runAdHoc(
            commands = trigger.body,
            context = ScriptContext(
                server = server,
                player = player,
                projectName = trigger.projectName
            ),
            name = trigger.scriptName,
            projectName = trigger.projectName
        )

        // Отмечаем once только после успешного принятия запуска.
        if (started) {
            activationTracker.markStarted(trigger)
        }
    }
}
