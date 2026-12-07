package net.foxmediax.scriptfx.client

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class NpcAssetSourceRevisionTest {

    private val temporaryDirectories = mutableListOf<File>()

    private fun tempDir(): File {
        val directory = Files.createTempDirectory(
            "scriptfx-npc-assets-"
        ).toFile()

        temporaryDirectories += directory
        return directory
    }

    @AfterTest
    fun cleanup() {
        temporaryDirectories.forEach {
            it.deleteRecursively()
        }

        temporaryDirectories.clear()
    }

    @Test
    fun `unchanged source files produce equal revisions`() {
        val directory = tempDir()

        val model = File(directory, "model.geo.json").apply {
            writeText("""{"bones":[]}""")
        }

        val animation = File(directory, "model.animation.json").apply {
            writeText("""{"animations":{}}""")
        }

        val texture = File(directory, "model.png").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }

        val first = NpcAssetSourceRevision.capture(
            modelFile = model,
            animationFile = animation,
            textureFile = texture
        )

        val second = NpcAssetSourceRevision.capture(
            modelFile = model,
            animationFile = animation,
            textureFile = texture
        )

        assertEquals(first, second)
    }

    @Test
    fun `model modification changes source revision`() {
        val directory = tempDir()

        val model = File(directory, "model.geo.json").apply {
            writeText("first")
        }

        val before = NpcAssetSourceRevision.capture(
            modelFile = model,
            animationFile = null,
            textureFile = null
        )

        val previousTime = model.lastModified()

        /*
         * Содержимое имеет прежнюю длину.
         * Изменяем время явно, чтобы тест не зависел
         * от точности системных часов файловой системы.
         */
        model.writeText("other")

        Files.setLastModifiedTime(
            model.toPath(),
            FileTime.fromMillis(previousTime + 5_000L)
        )

        val after = NpcAssetSourceRevision.capture(
            modelFile = model,
            animationFile = null,
            textureFile = null
        )

        assertNotEquals(before, after)
        assertNotEquals(before.model, after.model)
    }

    @Test
    fun `animation modification changes only animation revision`() {
        val directory = tempDir()

        val model = File(directory, "model.geo.json").apply {
            writeText("model")
        }

        val animation = File(
            directory,
            "model.animation.json"
        ).apply {
            writeText("first")
        }

        val before = NpcAssetSourceRevision.capture(
            modelFile = model,
            animationFile = animation,
            textureFile = null
        )

        val previousTime = animation.lastModified()

        animation.writeText("other")

        Files.setLastModifiedTime(
            animation.toPath(),
            FileTime.fromMillis(previousTime + 5_000L)
        )

        val after = NpcAssetSourceRevision.capture(
            modelFile = model,
            animationFile = animation,
            textureFile = null
        )

        assertEquals(before.model, after.model)
        assertNotEquals(before.animation, after.animation)
        assertEquals(before.texture, after.texture)
    }

    @Test
    fun `texture modification changes only texture revision`() {
        val directory = tempDir()

        val model = File(directory, "model.geo.json").apply {
            writeText("model")
        }

        val texture = File(directory, "model.png").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }

        val before = NpcAssetSourceRevision.capture(
            modelFile = model,
            animationFile = null,
            textureFile = texture
        )

        val previousTime = texture.lastModified()

        texture.writeBytes(byteArrayOf(4, 3, 2, 1))

        Files.setLastModifiedTime(
            texture.toPath(),
            FileTime.fromMillis(previousTime + 5_000L)
        )

        val after = NpcAssetSourceRevision.capture(
            modelFile = model,
            animationFile = null,
            textureFile = texture
        )

        assertEquals(before.model, after.model)
        assertEquals(before.animation, after.animation)
        assertNotEquals(before.texture, after.texture)
    }

    @Test
    fun `new animation invalidates revision`() {
        val directory = tempDir()

        val model = File(directory, "model.geo.json").apply {
            writeText("model")
        }

        val before = NpcAssetSourceRevision.capture(
            modelFile = model,
            animationFile = null,
            textureFile = null
        )

        val animation = File(
            directory,
            "model.animation.json"
        ).apply {
            writeText("animation")
        }

        val after = NpcAssetSourceRevision.capture(
            modelFile = model,
            animationFile = animation,
            textureFile = null
        )

        assertNotEquals(before.animation, after.animation)
        assertTrue(after.animation.exists)
    }

    @Test
    fun `removed animation invalidates revision`() {
        val directory = tempDir()

        val model = File(directory, "model.geo.json").apply {
            writeText("model")
        }

        val animation = File(
            directory,
            "model.animation.json"
        ).apply {
            writeText("animation")
        }

        val before = NpcAssetSourceRevision.capture(
            modelFile = model,
            animationFile = animation,
            textureFile = null
        )

        animation.delete()

        val after = NpcAssetSourceRevision.capture(
            modelFile = model,
            animationFile = null,
            textureFile = null
        )

        assertNotEquals(before.animation, after.animation)
        assertTrue(!after.animation.exists)
    }

    @Test
    fun `different model paths produce different revisions`() {
        val directory = tempDir()

        val firstModel = File(
            directory,
            "first.geo.json"
        ).apply {
            writeText("same")
        }

        val secondModel = File(
            directory,
            "second.geo.json"
        ).apply {
            writeText("same")
        }

        val first = NpcAssetSourceRevision.capture(
            modelFile = firstModel,
            animationFile = null,
            textureFile = null
        )

        val second = NpcAssetSourceRevision.capture(
            modelFile = secondModel,
            animationFile = null,
            textureFile = null
        )

        assertNotEquals(first.model, second.model)
    }
}