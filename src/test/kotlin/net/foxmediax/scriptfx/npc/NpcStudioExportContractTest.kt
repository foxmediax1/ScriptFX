package net.foxmediax.scriptfx.npc

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NpcStudioExportContractTest {

    @Test
    fun `resolves model animation and texture exported by studio`() {
        withTemporaryDirectory { root ->

            val modelDirectory = File(
                root,
                "npc/merchant/customs/models"
            )

            val animationDirectory = File(
                root,
                "npc/merchant/customs/animations"
            )

            val textureDirectory = File(
                root,
                "npc/merchant/customs/textures"
            )

            assertTrue(modelDirectory.mkdirs())
            assertTrue(animationDirectory.mkdirs())
            assertTrue(textureDirectory.mkdirs())

            val model = File(
                modelDirectory,
                "merchant.geo.json"
            ).apply {
                writeText(
                    """
                    {
                      "format_version": "1.12.0",
                      "minecraft:geometry": []
                    }
                    """.trimIndent()
                )
            }

            val animation = File(
                animationDirectory,
                "merchant.animation.json"
            ).apply {
                writeText(
                    """
                    {
                      "animations": {}
                    }
                    """.trimIndent()
                )
            }

            val texture = File(
                textureDirectory,
                "merchant.png"
            ).apply {
                writeBytes(byteArrayOf(1, 2, 3, 4))
            }

            val definition = NpcDefinition.createCustom(
                id = "merchant",
                assetName = "merchant"
            )

            assertEquals(
                "customs:merchant",
                definition.model
            )

            assertEquals(
                "customs:merchant",
                definition.animation
            )

            assertEquals(
                "customs:merchant",
                definition.texture
            )

            assertEquals(
                model.canonicalFile,
                NpcCustoms.modelFile(
                    modelDirectory,
                    definition.model
                )?.canonicalFile
            )

            assertEquals(
                animation.canonicalFile,
                NpcCustoms.animFile(
                    animationDirectory,
                    definition.animation
                )?.canonicalFile
            )

            assertEquals(
                texture.canonicalFile,
                NpcCustoms.textureFile(
                    textureDirectory,
                    definition.texture
                )?.canonicalFile
            )
        }
    }

    @Test
    fun `resolves references containing resource folders and extensions`() {
        withTemporaryDirectory { root ->

            val models = File(root, "models")
            val animations = File(root, "animations")
            val textures = File(root, "textures")

            assertTrue(models.mkdirs())
            assertTrue(animations.mkdirs())
            assertTrue(textures.mkdirs())

            val model = File(
                models,
                "merchant.geo.json"
            ).apply {
                writeText("{}")
            }

            val animation = File(
                animations,
                "merchant.animation.json"
            ).apply {
                writeText("{}")
            }

            val texture = File(
                textures,
                "merchant.png"
            ).apply {
                writeBytes(byteArrayOf(1, 2, 3))
            }

            assertEquals(
                model.canonicalFile,
                NpcCustoms.modelFile(
                    models,
                    "customs:models/merchant.geo.json"
                )?.canonicalFile
            )

            assertEquals(
                animation.canonicalFile,
                NpcCustoms.animFile(
                    animations,
                    "customs:animations/merchant.animation.json"
                )?.canonicalFile
            )

            assertEquals(
                texture.canonicalFile,
                NpcCustoms.textureFile(
                    textures,
                    "customs:textures/merchant.png"
                )?.canonicalFile
            )
        }
    }

    @Test
    fun `prefers exact asset names over prefix matches`() {
        withTemporaryDirectory { root ->

            val models = File(root, "models")
            val animations = File(root, "animations")
            val textures = File(root, "textures")

            assertTrue(models.mkdirs())
            assertTrue(animations.mkdirs())
            assertTrue(textures.mkdirs())

            val exactModel = File(
                models,
                "merchant.geo.json"
            ).apply {
                writeText("exact-model")
            }

            File(
                models,
                "merchant_backup.geo.json"
            ).writeText("backup-model")

            val exactAnimation = File(
                animations,
                "merchant.animation.json"
            ).apply {
                writeText("exact-animation")
            }

            File(
                animations,
                "merchant_backup.animation.json"
            ).writeText("backup-animation")

            val exactTexture = File(
                textures,
                "merchant.png"
            ).apply {
                writeBytes(byteArrayOf(1))
            }

            File(
                textures,
                "merchant_backup.png"
            ).writeBytes(byteArrayOf(2))

            assertEquals(
                exactModel.canonicalFile,
                NpcCustoms.modelFile(
                    models,
                    "customs:merchant"
                )?.canonicalFile
            )

            assertEquals(
                exactAnimation.canonicalFile,
                NpcCustoms.animFile(
                    animations,
                    "customs:merchant"
                )?.canonicalFile
            )

            assertEquals(
                exactTexture.canonicalFile,
                NpcCustoms.textureFile(
                    textures,
                    "customs:merchant"
                )?.canonicalFile
            )
        }
    }

    @Test
    fun `supports case insensitive fallback for exported assets`() {
        withTemporaryDirectory { root ->

            val models = File(root, "models")
            val animations = File(root, "animations")
            val textures = File(root, "textures")

            assertTrue(models.mkdirs())
            assertTrue(animations.mkdirs())
            assertTrue(textures.mkdirs())

            val model = File(
                models,
                "merchant.geo.json"
            ).apply {
                writeText("{}")
            }

            val animation = File(
                animations,
                "merchant.animation.json"
            ).apply {
                writeText("{}")
            }

            val texture = File(
                textures,
                "merchant.png"
            ).apply {
                writeBytes(byteArrayOf(1, 2, 3))
            }

            assertEquals(
                model.canonicalFile,
                NpcCustoms.modelFile(
                    models,
                    "customs:Merchant"
                )?.canonicalFile
            )

            assertEquals(
                animation.canonicalFile,
                NpcCustoms.animFile(
                    animations,
                    "customs:Merchant"
                )?.canonicalFile
            )

            assertEquals(
                texture.canonicalFile,
                NpcCustoms.textureFile(
                    textures,
                    "customs:Merchant"
                )?.canonicalFile
            )
        }
    }

    @Test
    fun `returns null when exported resource is missing`() {
        withTemporaryDirectory { root ->

            val models = File(root, "models")
            val animations = File(root, "animations")
            val textures = File(root, "textures")

            assertTrue(models.mkdirs())
            assertTrue(animations.mkdirs())
            assertTrue(textures.mkdirs())

            assertNull(
                NpcCustoms.modelFile(
                    models,
                    "customs:merchant"
                )
            )

            assertNull(
                NpcCustoms.animFile(
                    animations,
                    "customs:merchant"
                )
            )

            assertNull(
                NpcCustoms.textureFile(
                    textures,
                    "customs:merchant"
                )
            )
        }
    }

    @Test
    fun `returns null for blank resource references`() {
        withTemporaryDirectory { root ->

            assertNull(
                NpcCustoms.modelFile(
                    root,
                    ""
                )
            )

            assertNull(
                NpcCustoms.animFile(
                    root,
                    "   "
                )
            )

            assertNull(
                NpcCustoms.textureFile(
                    root,
                    ""
                )
            )
        }
    }

    private fun <T> withTemporaryDirectory(
        block: (File) -> T
    ): T {
        val directory = Files.createTempDirectory(
            "scriptfx-npc-export-contract"
        ).toFile()

        return try {
            block(directory)
        } finally {
            directory.deleteRecursively()
        }
    }
}