
package net.foxmediax.scriptfx.network

import io.netty.buffer.Unpooled
import kotlin.test.Test
import kotlin.test.assertEquals

class MediaPayloadProjectScopeTest {

    @Test
    fun `sound payload preserves project through codec`() {
        val original = MediaPayload.soundPlay(
            id = "intro",
            volume = 0.8f,
            pitch = 1.1f,
            loop = true,
            projectName = "market"
        )

        val buffer = Unpooled.buffer()

        try {
            MediaPayload.CODEC.encode(buffer, original)
            val decoded = MediaPayload.CODEC.decode(buffer)

            assertEquals(original, decoded)
            assertEquals("market", decoded.projectName)
        } finally {
            buffer.release()
        }
    }

    @Test
    fun `video stop payload preserves project through codec`() {
        val original = MediaPayload.videoStop(
            id = "intro",
            projectName = "arena"
        )

        val buffer = Unpooled.buffer()

        try {
            MediaPayload.CODEC.encode(buffer, original)
            val decoded = MediaPayload.CODEC.decode(buffer)

            assertEquals(original, decoded)
            assertEquals("arena", decoded.projectName)
        } finally {
            buffer.release()
        }
    }

    @Test
    fun `video end payload preserves project through codec`() {
        val original = MediaEndPayload(
            videoId = "intro",
            projectName = "market"
        )

        val buffer = Unpooled.buffer()

        try {
            MediaEndPayload.CODEC.encode(buffer, original)
            val decoded = MediaEndPayload.CODEC.decode(buffer)

            assertEquals(original, decoded)
            assertEquals("market", decoded.projectName)
        } finally {
            buffer.release()
        }
    }
}
