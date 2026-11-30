
package net.foxmediax.scriptfx.network

import io.netty.buffer.ByteBuf
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.foxmediax.scriptfx.ScriptFX

data class ProjectSyncBeginPayload(
    val transferId: String,
    val projectId: String,
    val manifestJson: String
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<out CustomPacketPayload> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<ProjectSyncBeginPayload>(
            ScriptFX.id("project_sync_begin")
        )

        val CODEC: StreamCodec<ByteBuf, ProjectSyncBeginPayload> =
            StreamCodec.composite(
                ByteBufCodecs.stringUtf8(64),
                ProjectSyncBeginPayload::transferId,
                ByteBufCodecs.stringUtf8(128),
                ProjectSyncBeginPayload::projectId,
                ByteBufCodecs.stringUtf8(1_048_576),
                ProjectSyncBeginPayload::manifestJson,
                ::ProjectSyncBeginPayload
            )
    }
}

data class ProjectSyncChunkPayload(
    val transferId: String,
    val path: String,
    val chunkIndex: Int,
    val data: ByteArray
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<out CustomPacketPayload> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<ProjectSyncChunkPayload>(
            ScriptFX.id("project_sync_chunk")
        )

        val CODEC: StreamCodec<ByteBuf, ProjectSyncChunkPayload> =
            StreamCodec.composite(
                ByteBufCodecs.stringUtf8(64),
                ProjectSyncChunkPayload::transferId,
                ByteBufCodecs.stringUtf8(512),
                ProjectSyncChunkPayload::path,
                ByteBufCodecs.VAR_INT,
                ProjectSyncChunkPayload::chunkIndex,
                ByteBufCodecs.byteArray(24 * 1024),
                ProjectSyncChunkPayload::data,
                ::ProjectSyncChunkPayload
            )
    }
}

data class ProjectSyncCommitPayload(
    val transferId: String
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<out CustomPacketPayload> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<ProjectSyncCommitPayload>(
            ScriptFX.id("project_sync_commit")
        )

        val CODEC: StreamCodec<ByteBuf, ProjectSyncCommitPayload> =
            StreamCodec.composite(
                ByteBufCodecs.stringUtf8(64),
                ProjectSyncCommitPayload::transferId,
                ::ProjectSyncCommitPayload
            )
    }
}

data class ProjectSyncAckPayload(
    val transferId: String,
    val success: Boolean,
    val message: String,
    val filesTransferred: Int,
    val bytesTransferred: Long
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<out CustomPacketPayload> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<ProjectSyncAckPayload>(
            ScriptFX.id("project_sync_ack")
        )

        val CODEC: StreamCodec<ByteBuf, ProjectSyncAckPayload> =
            StreamCodec.composite(
                ByteBufCodecs.stringUtf8(64),
                ProjectSyncAckPayload::transferId,
                ByteBufCodecs.BOOL,
                ProjectSyncAckPayload::success,
                ByteBufCodecs.stringUtf8(2048),
                ProjectSyncAckPayload::message,
                ByteBufCodecs.VAR_INT,
                ProjectSyncAckPayload::filesTransferred,
                ByteBufCodecs.LONG,
                ProjectSyncAckPayload::bytesTransferred,
                ::ProjectSyncAckPayload
            )
    }
}
