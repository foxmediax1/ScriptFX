package net.foxmediax.scriptfx.scriptengine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CutsceneScopeTest {

    @Test
    fun `same project can control its cutscene`() {
        assertTrue(
            cutsceneProjectMatches(
                activeProject = "forest",
                requestedProject = "forest"
            )
        )
    }

    @Test
    fun `different project cannot control cutscene`() {
        assertFalse(
            cutsceneProjectMatches(
                activeProject = "forest",
                requestedProject = "market"
            )
        )
    }

    @Test
    fun `projectless context cannot control project cutscene`() {
        assertFalse(
            cutsceneProjectMatches(
                activeProject = "forest",
                requestedProject = null
            )
        )
    }

    @Test
    fun `project context cannot control projectless cutscene`() {
        assertFalse(
            cutsceneProjectMatches(
                activeProject = null,
                requestedProject = "forest"
            )
        )
    }

    @Test
    fun `two projectless contexts match`() {
        assertTrue(
            cutsceneProjectMatches(
                activeProject = null,
                requestedProject = null
            )
        )
    }

    @Test
    fun `project names are trimmed before comparison`() {
        assertTrue(
            cutsceneProjectMatches(
                activeProject = " forest ",
                requestedProject = "forest"
            )
        )
    }

    @Test
    fun `blank project is treated as missing`() {
        assertEquals(
            normalizeCutsceneProjectName("   "),
            normalizeCutsceneProjectName(null)
        )
    }
}