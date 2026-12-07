package net.foxmediax.scriptfx.scriptengine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ScriptProjectContextResolverTest {

    @Test
    fun `explicit project has highest priority`() {
        assertEquals(
            "market",
            ScriptProjectContextResolver.resolve(
                explicitProject = "market",
                scriptProject = "forest",
                inheritedProject = "castle"
            )
        )
    }

    @Test
    fun `target script project overrides inherited project`() {
        assertEquals(
            "forest",
            ScriptProjectContextResolver.resolve(
                scriptProject = "forest",
                inheritedProject = "market"
            )
        )
    }

    @Test
    fun `inherited project is fallback`() {
        assertEquals(
            "market",
            ScriptProjectContextResolver.resolve(
                inheritedProject = "market"
            )
        )
    }

    @Test
    fun `blank project names are ignored`() {
        assertEquals(
            "forest",
            ScriptProjectContextResolver.resolve(
                explicitProject = " ",
                scriptProject = "forest",
                inheritedProject = "market"
            )
        )
    }

    @Test
    fun `returns null when no project is available`() {
        assertNull(
            ScriptProjectContextResolver.resolve()
        )
    }
}