package net.foxmediax.scriptfx.scriptengine

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ScriptProjectContextTest {

    @Test
    fun `resolves project from script path`() {
        withTemporaryDirectory { root ->
            val script = File(
                root,
                "config/scriptfx/projects/market/scripts/npc/spawn.sfxs"
            )

            script.parentFile.mkdirs()
            script.writeText("npc_spawn merchant 0 64 0")

            assertEquals(
                "market",
                ScriptManager.projectNameForScriptFile(script)
            )
        }
    }

    @Test
    fun `resolves project from nested script directory`() {
        withTemporaryDirectory { root ->
            val script = File(
                root,
                "scriptfx/projects/forest/scripts/events/npc/guard.sfxs"
            )

            script.parentFile.mkdirs()
            script.writeText("print test")

            assertEquals(
                "forest",
                ScriptManager.projectNameForScriptFile(script)
            )
        }
    }

    @Test
    fun `returns null for script outside projects directory`() {
        withTemporaryDirectory { root ->
            val script = File(
                root,
                "standalone/scripts/test.sfxs"
            )

            script.parentFile.mkdirs()
            script.writeText("print test")

            assertNull(
                ScriptManager.projectNameForScriptFile(script)
            )
        }
    }

    @Test
    fun `trigger keeps project of source script`() {
        val commands = ScriptParser.parse(
            """
            worldstartscript
            print "started"
            """.trimIndent()
        )

        val triggers = TriggerParser.parseAll(
            scriptName = "startup",
            commands = commands,
            projectName = "market"
        )

        assertEquals(1, triggers.size)
        assertEquals("market", triggers.single().projectName)
    }

    private fun <T> withTemporaryDirectory(
        block: (File) -> T
    ): T {
        val directory = Files.createTempDirectory(
            "scriptfx-project-context"
        ).toFile()

        return try {
            block(directory)
        } finally {
            directory.deleteRecursively()
        }
    }
}