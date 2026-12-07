
package net.foxmediax.scriptfx.network

import io.netty.buffer.ByteBuf
import net.foxmediax.scriptfx.ScriptFX
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload

/**
 * Сервер → клиент.
 *
 * projectName определяет проект ресурса и область действия
 * операций над активными эмиттерами.
 */
data class ParticlePayload(
    val action: String,
    val effectId: String,
    val targetNpcId: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val projectName: String = ""
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<out CustomPacketPayload> =
        TYPE

    companion object {
        const val PLAY = "play"
        const val STOP = "stop"
        const val STOP_ALL = "stop_all"
        const val ATTACH = "attach"
        const val DETACH = "detach"

        /**
         * AAA Particles (Effekseer):
         * effectId = namespace:effect
         * targetNpcId = scale как строка
         */
        const val AAA = "aaa"

        val TYPE: CustomPacketPayload.Type<ParticlePayload> =
            CustomPacketPayload.Type(ScriptFX.id("particle"))

        val CODEC: StreamCodec<ByteBuf, ParticlePayload> =
            StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8,
                ParticlePayload::action,

                ByteBufCodecs.STRING_UTF8,
                ParticlePayload::effectId,

                ByteBufCodecs.STRING_UTF8,
                ParticlePayload::targetNpcId,

                ByteBufCodecs.DOUBLE,
                ParticlePayload::x,

                ByteBufCodecs.DOUBLE,
                ParticlePayload::y,

                ByteBufCodecs.DOUBLE,
                ParticlePayload::z,

                ByteBufCodecs.STRING_UTF8,
                ParticlePayload::projectName,

                ::ParticlePayload
            )
    }
}
