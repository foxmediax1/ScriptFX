package net.foxmediax.scriptfx.scriptengine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TriggerProjectContextTest {

    @Test
    fun `all trigger types preserve source project`() {
        val commands = ScriptParser.parse(
            """
            checkpoint 10 64 10 overworld 5
            print checkpoint
            worldstartscript
            print startup
            trigger_globalplay player_death
            print death
            """.trimIndent()
        )

        val triggers = TriggerParser.parseAll(
            scriptName = "events",
            commands = commands,
            projectName = "market"
        )

        assertEquals(3, triggers.size)

        val checkpoint = assertIs<Trigger.Checkpoint>(
            triggers[0]
        )

        val worldStart = assertIs<Trigger.WorldStart>(
            triggers[1]
        )

        val globalPlay = assertIs<Trigger.GlobalPlay>(
            triggers[2]
        )

        assertEquals("market", checkpoint.projectName)
        assertEquals("market", worldStart.projectName)
        assertEquals("market", globalPlay.projectName)
    }

    @Test
    fun `same script triggers retain different project contexts`() {
        val commands = ScriptParser.parse(
            """
            worldstartscript
            print startup
            """.trimIndent()
        )

        val marketTriggers = TriggerParser.parseAll(
            scriptName = "startup",
            commands = commands,
            projectName = "market"
        )

        val forestTriggers = TriggerParser.parseAll(
            scriptName = "startup",
            commands = commands,
            projectName = "forest"
        )

        assertEquals(
            "market",
            marketTriggers.single().projectName
        )

        assertEquals(
            "forest",
            forestTriggers.single().projectName
        )
    }

    @Test
    fun `trigger without project keeps null context`() {
        val commands = ScriptParser.parse(
            """
            worldstartscript
            print startup
            """.trimIndent()
        )

        val triggers = TriggerParser.parseAll(
            scriptName = "startup",
            commands = commands
        )

        assertEquals(
            null,
            triggers.single().projectName
        )
    }
}