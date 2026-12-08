
package net.foxmediax.scriptfx.server

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.context.CommandContext
import net.fabricmc.api.ModInitializer
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.fabricmc.loader.api.FabricLoader
import net.foxmediax.scriptfx.core.states.StatesManager
import net.foxmediax.scriptfx.network.CutsceneInterruptPayload
import net.foxmediax.scriptfx.network.MediaEndPayload
import net.foxmediax.scriptfx.network.NpcDialogChoicePayload
import net.foxmediax.scriptfx.network.NpcInteractKeyPayload
import net.foxmediax.scriptfx.npc.NpcDialogWait
import net.foxmediax.scriptfx.npc.NpcInteractWait
import net.foxmediax.scriptfx.npc.NpcManager
import net.foxmediax.scriptfx.npc.NpcOperationJournal
import net.foxmediax.scriptfx.npc.NpcOperationRecovery
import net.foxmediax.scriptfx.npc.NpcPersistentIndex
import net.foxmediax.scriptfx.npc.NpcRuntime
import net.foxmediax.scriptfx.npc.ScriptNpcEntity
import net.foxmediax.scriptfx.quest.QuestManager
import net.foxmediax.scriptfx.scriptengine.CameraCommands
import net.foxmediax.scriptfx.scriptengine.CutsceneManager
import net.foxmediax.scriptfx.scriptengine.MediaCommands
import net.foxmediax.scriptfx.scriptengine.ScriptContext
import net.foxmediax.scriptfx.scriptengine.ScriptFXLog
import net.foxmediax.scriptfx.scriptengine.ScriptManager
import net.foxmediax.scriptfx.scriptengine.TriggerManager
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.permissions.Permissions
import net.minecraft.world.InteractionResult

object ScriptFXServer : ModInitializer {

    private var tickCounter = 0L
    private var cachedServer: MinecraftServer? = null

    private var projectFilesWatcher: ProjectFilesWatcher? = null

    override fun onInitialize() {
        registerCommands()

        ProjectSyncServer.install()

        /**
         * Загрузка ScriptFX NPC.
         *
         * Восстановление проходит через журнал операций:
         * обычные NPC возвращаются в runtime,
         * SPAWN_PENDING восстанавливаются,
         * REMOVE_PENDING удаляются повторно.
         */
        ServerEntityEvents.ENTITY_LOAD.register { entity, _ ->
            if (entity is ScriptNpcEntity) {
                NpcOperationRecovery.onEntityLoad(entity)
            }
        }

        /**
         * Выгрузка ScriptFX NPC.
         *
         * Recovery обновляет координаты незавершённых операций
         * и постоянного индекса перед выгрузкой сущности.
         */
        ServerEntityEvents.ENTITY_UNLOAD.register { entity, _ ->
            if (entity is ScriptNpcEntity) {
                NpcOperationRecovery.onEntityUnload(entity)
            }
        }

        ServerLifecycleEvents.SERVER_STARTED.register { server ->
            cachedServer = server

            if (!NpcOperationJournal.beginServerSession(server)) {
                ScriptFXLog.error(
                    "Журнал операций NPC недоступен. " +
                            "Создание и удаление NPC будут заблокированы."
                )
            }

            StatesManager.init()
            StatesManager.load()

            // Сначала загружаем определения и данные проектов.
            // Runtime-восстановление NPC может использовать их.
            reloadRuntimeProjectData(server)

            // После загрузки проектов восстанавливаем незавершённые
            // операции предыдущей серверной сессии.
            NpcOperationRecovery.recoverPendingOperations(server)

            projectFilesWatcher?.close()
            projectFilesWatcher = null

            val projectsRoot = FabricLoader.getInstance()
                .configDir
                .resolve("scriptfx")
                .resolve("projects")

            projectFilesWatcher = runCatching {
                ProjectFilesWatcher.start(projectsRoot) {
                    // WatchService работает в отдельном daemon-потоке.
                    // Реестры обновляем только в главном потоке сервера.
                    server.execute {
                        if (cachedServer !== server) {
                            return@execute
                        }

                        ScriptFXLog.info(
                            "Обнаружены изменения экспортированных проектов. " +
                                    "Обновляю сценарии и игровые данные."
                        )

                        runCatching {
                            reloadRuntimeProjectData(server)
                        }.onFailure { error ->
                            ScriptFXLog.error(
                                "Не удалось автоматически обновить проекты ScriptFX.",
                                error
                            )
                        }
                    }
                }.also {
                    ScriptFXLog.info(
                        "Автоматическое отслеживание проектов включено: " +
                                projectsRoot.toAbsolutePath()
                    )
                }
            }.onFailure { error ->
                ScriptFXLog.error(
                    "Не удалось включить автоматическое отслеживание проектов. " +
                            "Останется доступна ручная команда /scriptfx reload.",
                    error
                )
            }.getOrNull()
        }

        ServerTickEvents.END_SERVER_TICK.register { server ->
            cachedServer = server
            tickCounter++

            ScriptManager.tickAll(tickCounter)
            TriggerManager.onServerTick(server)
            CutsceneManager.tick(server)

            // Обновляет положение NPC с незавершённым SPAWN_PENDING.
            // Запись на диск происходит только при смене чанка
            // или измерения.
            NpcOperationRecovery.tick(server)
        }

        /**
         * AFTER_SAVE вызывается после сохранения данных сервера.
         *
         * flush=true используется recovery как признак полного
         * сохранения чанков. Только после этого можно завершать
         * операции изменения состава сущностей.
         */
        ServerLifecycleEvents.AFTER_SAVE.register { server, flush, _ ->
            if (cachedServer === server) {
                NpcOperationRecovery.onAfterSave(
                    server,
                    flush
                )
            }
        }

        ServerPlayConnectionEvents.JOIN.register { handler, _, server ->
            TriggerManager.onPlayerJoin(server, handler.player)
            QuestManager.onJoin(handler.player)
        }

        ServerPlayConnectionEvents.DISCONNECT.register { handler, _ ->
            CutsceneManager.endFor(handler.player)
            NpcDialogWait.clearPlayer(handler.player.uuid)

            cachedServer?.allLevels?.forEach { level ->
                level.getAllEntities()
                    .filterIsInstance<ScriptNpcEntity>()
                    .forEach { npc ->
                        if (npc.dialogFocus == handler.player.uuid) {
                            npc.dialogFocus = null
                        }
                    }
            }

            NpcInteractWait.clearPlayer(handler.player.uuid)

            TriggerManager.onPlayerLeave(handler.player.uuid)
            QuestManager.onLeave(handler.player.uuid)
            MediaCommands.onPlayerLeave(handler.player)
            StatesManager.savePlayer(handler.player.uuid)
        }

        ServerLivingEntityEvents.AFTER_DEATH.register { entity, _ ->
            // Runtime NPC очищается независимо от того,
            // находится ли серверный кэш в данный момент.
            if (entity is ScriptNpcEntity) {
                NpcManager.onEntityDeath(entity)
            }

            val server = cachedServer
                ?: return@register

            if (entity is ServerPlayer) {
                CutsceneManager.abort(entity)
                TriggerManager.onPlayerDeath(server, entity)
            }
        }

        ServerPlayerEvents.AFTER_RESPAWN.register { _, newPlayer, _ ->
            val server = cachedServer
                ?: return@register

            TriggerManager.onPlayerRespawn(server, newPlayer)
        }

        UseItemCallback.EVENT.register { player, world, hand ->
            if (!world.isClientSide && player is ServerPlayer) {
                val server = player.level().server
                val stack = player.getItemInHand(hand)
                val itemId = BuiltInRegistries.ITEM.getKey(stack.item).toString()

                TriggerManager.onPlayerClick(
                    server,
                    player,
                    itemId
                )
            }

            InteractionResult.PASS
        }

        ServerPlayNetworking.registerGlobalReceiver(
            CutsceneInterruptPayload.TYPE
        ) { _, context ->
            CutsceneManager.onInterrupt(context.player())
        }

        ServerPlayNetworking.registerGlobalReceiver(
            NpcInteractKeyPayload.TYPE
        ) { payload, context ->
            NpcInteractWait.notifyKey(
                playerId = context.player().uuid,
                sessionId = payload.sessionId,
                key = payload.key
            )
        }

        ServerPlayNetworking.registerGlobalReceiver(
            NpcDialogChoicePayload.TYPE
        ) { payload, context ->
            NpcDialogWait.notifyChoice(
                context.player().uuid,
                payload.sessionId,
                payload.button
            )
        }

        ServerPlayNetworking.registerGlobalReceiver(
            MediaEndPayload.TYPE
        ) { payload, context ->
            MediaCommands.onVideoEnded(
                context.player(),
                payload.videoId,
                payload.projectName
            )
        }

        ServerLifecycleEvents.SERVER_STOPPING.register { server ->
            projectFilesWatcher?.close()
            projectFilesWatcher = null

            // Завершаем ожидающие сценарии и освобождаем их ресурсы.
            ScriptManager.stopAllScripts("остановка сервера")

            CutsceneManager.endAll(server)
            MediaCommands.onServerStopping()

            // Незавершённые операции остаются в JSON-журнале.
            // При следующем запуске мира recovery продолжит работу.
            NpcOperationJournal.unload(server)
            NpcPersistentIndex.unload(server)

            // Статическая runtime-карта не должна переходить
            // из одного мира в другой в том же процессе JVM.
            NpcRuntime.clear()

            StatesManager.save()

            if (cachedServer === server) {
                cachedServer = null
            }
        }
    }

    /**
     * Единая точка перезагрузки всех игровых данных проекта.
     *
     * ScriptManager обновляет сценарии и реестры NPC, квестов,
     * триггеров, графов, частиц, HUD и медиа.
     *
     * QuestManager дополнительно отправляет актуальные определения
     * уже подключённым игрокам.
     */
    private fun reloadRuntimeProjectData(
        server: MinecraftServer
    ) {
        ScriptManager.reload()
        QuestManager.resyncAll(server)
    }

    private fun registerCommands() {
        CommandRegistrationCallback.EVENT.register { dispatcher, _, _ ->
            dispatcher.register(
                Commands.literal("scriptfx")
                    .requires {
                        it.permissions().hasPermission(
                            Permissions.COMMANDS_GAMEMASTER
                        )
                    }
                    .then(
                        Commands.literal("start_script")
                            .then(
                                Commands.argument(
                                    "name",
                                    StringArgumentType.string()
                                )
                                    .executes { ctx ->
                                        startScript(
                                            ctx.source,
                                            StringArgumentType.getString(ctx, "name")
                                        )
                                    }
                            )
                    )
                    .then(
                        Commands.literal("stop_script")
                            .then(
                                Commands.argument(
                                    "name",
                                    StringArgumentType.string()
                                )
                                    .executes { ctx ->
                                        stopScript(
                                            ctx.source,
                                            StringArgumentType.getString(ctx, "name")
                                        )
                                    }
                            )
                    )
                    .then(
                        Commands.literal("stop_all_scripts")
                            .executes { ctx ->
                                stopAllScripts(ctx.source)
                            }
                    )
                    .then(
                        Commands.literal("camera_reset")
                            .executes { ctx ->
                                cameraReset(ctx.source)
                            }
                    )
                    .then(
                        Commands.literal("reload")
                            .executes { ctx ->
                                val server = ctx.source.server

                                ScriptManager.stopAllScripts()
                                CameraCommands.reset(server)
                                CutsceneManager.endAll(server)
                                reloadRuntimeProjectData(server)

                                ctx.source.sendSuccess(
                                    {
                                        Component.literal(
                                            "Скрипты и игровые данные ScriptFX перезагружены"
                                        )
                                    },
                                    true
                                )

                                1
                            }
                    )
                    .then(
                        Commands.literal("stop_kill_npcs")
                            .executes { ctx: CommandContext<CommandSourceStack> ->
                                killAllNpcs(ctx.source)
                            }
                    )
                    .then(
                        Commands.literal("stop_killnpc")
                            .then(
                                Commands.argument(
                                    "id",
                                    StringArgumentType.string()
                                )
                                    .executes { ctx: CommandContext<CommandSourceStack> ->
                                        killOneNpc(ctx)
                                    }
                            )
                    )
            )
        }
    }

    private fun cameraReset(
        source: CommandSourceStack
    ): Int {
        CameraCommands.reset(source.server)

        source.sendSuccess(
            { Component.literal("Эффекты камеры сброшены") },
            true
        )

        return 1
    }

    private fun stopScript(
        source: CommandSourceStack,
        rawName: String
    ): Int {
        val name = rawName.trim().removeSuffix(".sfxs")
        val stopped = ScriptManager.stopScript(name)

        when {
            stopped > 0 -> source.sendSuccess(
                {
                    Component.literal(
                        "Скрипт '$name' аварийно завершён " +
                                "(экземпляров: $stopped)"
                    )
                },
                true
            )

            ScriptManager.loadedScript(name) != null -> source.sendFailure(
                Component.literal(
                    "Скрипт '$name' сейчас не запущен"
                )
            )

            else -> source.sendFailure(
                Component.literal(
                    "Скрипт '$name' не найден"
                )
            )
        }

        return stopped
    }

    private fun startScript(
        source: CommandSourceStack,
        rawName: String
    ): Int {
        val name = rawName.trim().removeSuffix(".sfxs")

        if (ScriptManager.loadedScript(name) == null) {
            source.sendFailure(
                Component.literal("Скрипт '$name' не найден")
            )
            return 0
        }

        val context = ScriptContext(
            source.server,
            source.player
        )

        return if (ScriptManager.startScript(name, context)) {
            source.sendSuccess(
                { Component.literal("Скрипт '$name' запущен") },
                true
            )
            1
        } else {
            source.sendFailure(
                Component.literal(
                    "Скрипт '$name' не запущен: " +
                            "достигнут лимит одновременных скриптов"
                )
            )
            0
        }
    }

    private fun stopAllScripts(
        source: CommandSourceStack
    ): Int {
        CameraCommands.reset(source.server)
        CutsceneManager.endAll(source.server)

        val stopped = ScriptManager.stopAllScripts()

        if (stopped > 0) {
            source.sendSuccess(
                {
                    Component.literal(
                        "Аварийно завершено скриптов: $stopped"
                    )
                },
                true
            )
        } else {
            source.sendFailure(
                Component.literal("Сейчас нет запущенных скриптов")
            )
        }

        return stopped
    }

    private fun killAllNpcs(
        source: CommandSourceStack
    ): Int {
        val report = NpcManager.despawnAllDetailed(
            source.server
        )

        return when {
            report.hasChanges -> {
                val message = buildString {
                    append("Удалено NPC: ${report.removedEntities}")

                    if (report.cleanedIndexRecords > 0) {
                        append(
                            ", очищено устаревших записей: " +
                                    report.cleanedIndexRecords
                        )
                    }

                    if (report.unresolvedRecords > 0) {
                        append(
                            ", не обработано записей: " +
                                    report.unresolvedRecords
                        )
                    }
                }

                source.sendSuccess(
                    { Component.literal(message) },
                    true
                )

                report.removedEntities.coerceAtLeast(1)
            }

            report.unresolvedRecords > 0 -> {
                source.sendFailure(
                    Component.literal(
                        "Не удалось удалить все NPC. " +
                                "Не обработано записей: " +
                                report.unresolvedRecords
                    )
                )
                0
            }

            else -> {
                source.sendFailure(
                    Component.literal("В мире нет ScriptFX NPC")
                )
                0
            }
        }
    }

    private fun killOneNpc(
        ctx: CommandContext<CommandSourceStack>
    ): Int {
        val source = ctx.source

        val id = StringArgumentType.getString(ctx, "id")
            .trim()
            .removeSurrounding("\"")

        if (id.isEmpty()) {
            source.sendFailure(
                Component.literal("Укажи id NPC")
            )
            return 0
        }

        val report = NpcManager.despawnById(
            source.server,
            id
        )

        return when {
            report.hasChanges -> {
                val message = buildString {
                    append(
                        "NPC '$id': удалено сущностей " +
                                report.removedEntities
                    )

                    if (report.cleanedIndexRecords > 0) {
                        append(
                            ", очищено устаревших записей: " +
                                    report.cleanedIndexRecords
                        )
                    }

                    if (report.unresolvedRecords > 0) {
                        append(
                            ", не обработано записей: " +
                                    report.unresolvedRecords
                        )
                    }
                }

                source.sendSuccess(
                    { Component.literal(message) },
                    true
                )

                report.removedEntities.coerceAtLeast(1)
            }

            report.unresolvedRecords > 0 -> {
                source.sendFailure(
                    Component.literal(
                        "Удаление NPC '$id' не завершено. " +
                                "Не обработано записей: " +
                                report.unresolvedRecords
                    )
                )
                0
            }

            else -> {
                source.sendFailure(
                    Component.literal(
                        "NPC '$id' не найден в мире"
                    )
                )
                0
            }
        }
    }
}
