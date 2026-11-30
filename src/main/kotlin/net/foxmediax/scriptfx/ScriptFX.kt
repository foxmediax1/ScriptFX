
package net.foxmediax.scriptfx

import net.fabricmc.api.EnvType
import net.fabricmc.api.ModInitializer
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry
import net.fabricmc.loader.api.FabricLoader
import net.foxmediax.scriptfx.config.ScriptFXConfig
import net.foxmediax.scriptfx.network.CameraPayload
import net.foxmediax.scriptfx.network.CutsceneInterruptPayload
import net.foxmediax.scriptfx.network.CutscenePayload
import net.foxmediax.scriptfx.network.HudPayload
import net.foxmediax.scriptfx.network.MediaEndPayload
import net.foxmediax.scriptfx.network.MediaPayload
import net.foxmediax.scriptfx.network.NpcDialogChoicePayload
import net.foxmediax.scriptfx.network.NpcDialogOpenPayload
import net.foxmediax.scriptfx.network.NpcInteractKeyPayload
import net.foxmediax.scriptfx.network.NpcInteractListenPayload
import net.foxmediax.scriptfx.network.ParticlePayload
import net.foxmediax.scriptfx.network.ProjectSyncAckPayload
import net.foxmediax.scriptfx.network.ProjectSyncBeginPayload
import net.foxmediax.scriptfx.network.ProjectSyncChunkPayload
import net.foxmediax.scriptfx.network.ProjectSyncCommitPayload
import net.foxmediax.scriptfx.network.QuestSyncPayload
import net.foxmediax.scriptfx.network.QuestToastPayload
import net.foxmediax.scriptfx.network.ScriptMessagePayload
import net.foxmediax.scriptfx.network.VfxPayload
import net.foxmediax.scriptfx.npc.NpcEntities
import net.foxmediax.scriptfx.server.ProjectSyncServer
import org.slf4j.LoggerFactory

object ScriptFX : ModInitializer {

	const val MOD_ID: String = "scriptfx"

	private val LOGGER = LoggerFactory.getLogger(MOD_ID)

	override fun onInitialize() {
		ScriptFXConfig.load()

		// -------------------------------------------------
		// SERVER -> CLIENT
		// -------------------------------------------------

		PayloadTypeRegistry.clientboundPlay().register(
			ScriptMessagePayload.TYPE,
			ScriptMessagePayload.CODEC
		)

		PayloadTypeRegistry.clientboundPlay().register(
			CameraPayload.TYPE,
			CameraPayload.CODEC
		)

		PayloadTypeRegistry.clientboundPlay().register(
			CutscenePayload.TYPE,
			CutscenePayload.CODEC
		)

		PayloadTypeRegistry.clientboundPlay().register(
			NpcInteractListenPayload.TYPE,
			NpcInteractListenPayload.CODEC
		)

		PayloadTypeRegistry.clientboundPlay().register(
			NpcDialogOpenPayload.TYPE,
			NpcDialogOpenPayload.CODEC
		)

		PayloadTypeRegistry.clientboundPlay().register(
			QuestSyncPayload.TYPE,
			QuestSyncPayload.CODEC
		)

		PayloadTypeRegistry.clientboundPlay().register(
			QuestToastPayload.TYPE,
			QuestToastPayload.CODEC
		)

		PayloadTypeRegistry.clientboundPlay().register(
			ParticlePayload.TYPE,
			ParticlePayload.CODEC
		)

		PayloadTypeRegistry.clientboundPlay().register(
			MediaPayload.TYPE,
			MediaPayload.CODEC
		)

		PayloadTypeRegistry.clientboundPlay().register(
			HudPayload.TYPE,
			HudPayload.CODEC
		)

		PayloadTypeRegistry.clientboundPlay().register(
			VfxPayload.TYPE,
			VfxPayload.CODEC
		)

		// Подтверждение удалённой синхронизации.
		PayloadTypeRegistry.clientboundPlay().register(
			ProjectSyncAckPayload.TYPE,
			ProjectSyncAckPayload.CODEC
		)

		// -------------------------------------------------
		// CLIENT -> SERVER
		// -------------------------------------------------

		PayloadTypeRegistry.serverboundPlay().register(
			CutsceneInterruptPayload.TYPE,
			CutsceneInterruptPayload.CODEC
		)

		PayloadTypeRegistry.serverboundPlay().register(
			NpcInteractKeyPayload.TYPE,
			NpcInteractKeyPayload.CODEC
		)

		PayloadTypeRegistry.serverboundPlay().register(
			NpcDialogChoicePayload.TYPE,
			NpcDialogChoicePayload.CODEC
		)

		PayloadTypeRegistry.serverboundPlay().register(
			MediaEndPayload.TYPE,
			MediaEndPayload.CODEC
		)

		PayloadTypeRegistry.serverboundPlay().register(
			ProjectSyncBeginPayload.TYPE,
			ProjectSyncBeginPayload.CODEC
		)

		PayloadTypeRegistry.serverboundPlay().register(
			ProjectSyncChunkPayload.TYPE,
			ProjectSyncChunkPayload.CODEC
		)

		PayloadTypeRegistry.serverboundPlay().register(
			ProjectSyncCommitPayload.TYPE,
			ProjectSyncCommitPayload.CODEC
		)

		// Обработчик загрузки устанавливается только
		// на dedicated-сервере.
		if (
			FabricLoader.getInstance().environmentType ==
			EnvType.SERVER
		) {
			ProjectSyncServer.install()
		}

		// Регистрация GeckoLib NPC-сущности.
		NpcEntities.register()

		LOGGER.info("ScriptFX mod initialized!")
	}

	fun id(path: String) =
		net.minecraft.resources.Identifier.fromNamespaceAndPath(
			MOD_ID,
			path
		)
}
