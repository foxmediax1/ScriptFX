
package net.foxmediax.scriptfx.network

import io.netty.buffer.ByteBuf
import net.foxmediax.scriptfx.ScriptFX
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload

/**
 * Сервер → клиент (медиа).
 *
 * projectName определяет проект, из которого нужно загрузить ресурс
 * и область действия операций остановки.
 *
 * action:
 *   sound_play | sound_stop | sound_stop_all
 *   video_play | video_stop | video_stop_all
 *
 * id — короткий идентификатор ресурса.
 * volume / pitch / loop — для звука.
 * x,y,w,h — область видео в долях экрана 0..1.
 * preview — true = превью в UI.
 */
data class MediaPayload(
    val action: String,
    val id: String,
    val volume: Float,
    val pitch: Float,
    val loop: Boolean,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val preview: Boolean,
    val projectName: String = ""
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<out CustomPacketPayload> =
        TYPE

    companion object {
        const val SOUND_PLAY = "sound_play"
        const val SOUND_STOP = "sound_stop"
        const val SOUND_STOP_ALL = "sound_stop_all"

        const val VIDEO_PLAY = "video_play"
        const val VIDEO_STOP = "video_stop"
        const val VIDEO_STOP_ALL = "video_stop_all"

        val TYPE: CustomPacketPayload.Type<MediaPayload> =
            CustomPacketPayload.Type(ScriptFX.id("media"))

        val CODEC: StreamCodec<ByteBuf, MediaPayload> =
            StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8,
                MediaPayload::action,

                ByteBufCodecs.STRING_UTF8,
                MediaPayload::id,

                ByteBufCodecs.FLOAT,
                MediaPayload::volume,

                ByteBufCodecs.FLOAT,
                MediaPayload::pitch,

                ByteBufCodecs.BOOL,
                MediaPayload::loop,

                ByteBufCodecs.FLOAT,
                MediaPayload::x,

                ByteBufCodecs.FLOAT,
                MediaPayload::y,

                ByteBufCodecs.FLOAT,
                MediaPayload::w,

                ByteBufCodecs.FLOAT,
                MediaPayload::h,

                ByteBufCodecs.BOOL,
                MediaPayload::preview,

                ByteBufCodecs.STRING_UTF8,
                MediaPayload::projectName,

                ::MediaPayload
            )

        fun soundPlay(
            id: String,
            volume: Float = 1f,
            pitch: Float = 1f,
            loop: Boolean = false,
            projectName: String = ""
        ) = MediaPayload(
            action = SOUND_PLAY,
            id = id,
            volume = volume,
            pitch = pitch,
            loop = loop,
            x = 0f,
            y = 0f,
            w = 0f,
            h = 0f,
            preview = false,
            projectName = projectName
        )

        fun soundStop(
            id: String,
            projectName: String = ""
        ) = MediaPayload(
            action = SOUND_STOP,
            id = id,
            volume = 1f,
            pitch = 1f,
            loop = false,
            x = 0f,
            y = 0f,
            w = 0f,
            h = 0f,
            preview = false,
            projectName = projectName
        )

        fun soundStopAll(
            projectName: String = ""
        ) = MediaPayload(
            action = SOUND_STOP_ALL,
            id = "",
            volume = 1f,
            pitch = 1f,
            loop = false,
            x = 0f,
            y = 0f,
            w = 0f,
            h = 0f,
            preview = false,
            projectName = projectName
        )

        fun videoPlay(
            id: String,
            x: Float = 0f,
            y: Float = 0f,
            w: Float = 0f,
            h: Float = 0f,
            preview: Boolean = false,
            projectName: String = ""
        ) = MediaPayload(
            action = VIDEO_PLAY,
            id = id,
            volume = 1f,
            pitch = 1f,
            loop = false,
            x = x,
            y = y,
            w = w,
            h = h,
            preview = preview,
            projectName = projectName
        )

        fun videoStop(
            id: String,
            projectName: String = ""
        ) = MediaPayload(
            action = VIDEO_STOP,
            id = id,
            volume = 1f,
            pitch = 1f,
            loop = false,
            x = 0f,
            y = 0f,
            w = 0f,
            h = 0f,
            preview = false,
            projectName = projectName
        )

        fun videoStopAll(
            projectName: String = ""
        ) = MediaPayload(
            action = VIDEO_STOP_ALL,
            id = "",
            volume = 1f,
            pitch = 1f,
            loop = false,
            x = 0f,
            y = 0f,
            w = 0f,
            h = 0f,
            preview = false,
            projectName = projectName
        )
    }
}
