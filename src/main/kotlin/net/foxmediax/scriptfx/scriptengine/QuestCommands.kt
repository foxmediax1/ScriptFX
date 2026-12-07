
package net.foxmediax.scriptfx.scriptengine

import net.foxmediax.scriptfx.quest.QuestManager
import net.minecraft.server.level.ServerPlayer

/** Команды квестов для скриптов. */
object QuestCommands {

    fun install(register: (String, CommandHandler) -> Unit) {

        // quest_start "questId"
        register("quest_start") { ctx, args ->
            withQuest(ctx, args) { player, id, project ->
                QuestManager.start(player, id, project)
            }
        }

        // quest_progress "questId" "objectiveId" [amount]
        register("quest_progress") { ctx, args ->
            val objective = clean(args.getOrNull(1))
            val amount = args.getOrNull(2)?.toIntOrNull() ?: 1

            withQuest(ctx, args) { player, id, project ->
                if (objective.isEmpty()) {
                    ScriptFXLog.warn(
                        "quest_progress: не указана цель"
                    )
                    false
                } else {
                    QuestManager.progress(
                        player,
                        id,
                        objective,
                        amount,
                        project
                    )
                }
            }
        }

        // quest_complete "questId"
        register("quest_complete") { ctx, args ->
            withQuest(ctx, args) { player, id, project ->
                QuestManager.complete(player, id, project)
            }
        }

        // quest_fail "questId"
        register("quest_fail") { ctx, args ->
            withQuest(ctx, args) { player, id, project ->
                QuestManager.fail(player, id, project)
            }
        }

        // quest_status "questId"
        register("quest_status") { ctx, args ->
            val player = playerOf(ctx)
            val id = clean(args.getOrNull(0))

            if (player != null && id.isNotEmpty()) {
                ctx.vars["quest_status"] =
                    QuestManager.statusOf(
                        player,
                        id,
                        ctx.projectName
                    )
            }

            CommandResult.Continue
        }

        // quest_can "questId" "objectiveId"
        register("quest_can") { ctx, args ->
            val id = clean(args.getOrNull(0))
            val objective = clean(args.getOrNull(1))
            val player = playerOf(ctx)

            val allowed =
                player != null &&
                        id.isNotEmpty() &&
                        objective.isNotEmpty() &&
                        QuestManager.canProgress(
                            player,
                            id,
                            objective,
                            ctx.projectName
                        )

            ctx.vars["quest_can"] = allowed.toString()

            ScriptMessenger.send(
                ctx,
                "quest_can[$id/$objective] = $allowed"
            )

            CommandResult.Continue
        }
    }

    private fun withQuest(
        ctx: ScriptContext,
        args: List<String>,
        action: (
            ServerPlayer,
            String,
            String?
        ) -> Boolean
    ): CommandResult {
        val player = playerOf(ctx)
        val id = clean(args.getOrNull(0))

        if (player == null || id.isEmpty()) {
            ScriptFXLog.warn(
                "quest_*: нужен игрок и ID квеста"
            )
            return CommandResult.Continue
        }

        action(
            player,
            id,
            ctx.projectName
        )

        return CommandResult.Continue
    }

    private fun playerOf(
        ctx: ScriptContext
    ): ServerPlayer? =
        ctx.player ?: ctx.server.playerList.players.firstOrNull()

    private fun clean(value: String?): String =
        value.orEmpty()
            .removeSurrounding("\"")
            .trim()
}
