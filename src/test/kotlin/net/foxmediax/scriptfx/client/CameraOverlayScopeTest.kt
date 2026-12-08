
package net.foxmediax.scriptfx.client

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CameraOverlayScopeTest {

    @Test
    fun `project key is trimmed`() {
        assertEquals(
            "forest",
            cameraOverlayProjectKey(" forest ")
        )
    }

    @Test
    fun `blank project uses shared scope`() {
        assertEquals(
            "",
            cameraOverlayProjectKey(null)
        )

        assertEquals(
            "",
            cameraOverlayProjectKey("   ")
        )
    }

    @Test
    fun `scoped reset removes only selected project`() {
        val states = linkedMapOf(
            "forest" to "forest-state",
            "desert" to "desert-state",
            "city" to "city-state"
        )

        resetCameraOverlayScope(
            states,
            "desert"
        )

        assertEquals(
            mapOf(
                "forest" to "forest-state",
                "city" to "city-state"
            ),
            states
        )
    }

    @Test
    fun `scoped reset trims project name`() {
        val states = linkedMapOf(
            "forest" to "forest-state",
            "desert" to "desert-state"
        )

        resetCameraOverlayScope(
            states,
            " forest "
        )

        assertFalse(states.containsKey("forest"))
        assertTrue(states.containsKey("desert"))
    }

    @Test
    fun `blank reset clears every project`() {
        val states = linkedMapOf(
            "forest" to "forest-state",
            "desert" to "desert-state",
            "" to "shared-state"
        )

        resetCameraOverlayScope(
            states,
            ""
        )

        assertTrue(states.isEmpty())
    }
}
