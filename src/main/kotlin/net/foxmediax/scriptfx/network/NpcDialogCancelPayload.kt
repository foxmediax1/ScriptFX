
package net.foxmediax.scriptfx.network

import io.netty.buffer.ByteBuf
import net.foxmediax.scriptfx.ScriptFX
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload

/**
 * Сервер -> клиент: отменить определённую сессию диалога.
 *
 * Клиент обязан игнорировать пакет, если уже открыт
 * другой диалог с иным sessionId.
 */
data class NpcDialogCancelPayload(
    val sessionId: Long
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<out CustomPacketPayload> =
        TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<NpcDialogCancelPayload> =
            CustomPacketPayload.Type(
                ScriptFX.id("npc_dialog_cancel")
            )

        val CODEC: StreamCodec<ByteBuf, NpcDialogCancelPayload> =
            StreamCodec.composite(
                ByteBufCodecs.VAR_LONG,
                NpcDialogCancelPayload::sessionId,
                ::NpcDialogCancelPayload
            )
    }
}
