
package net.foxmediax.scriptfx.client.vfx

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VfxInstanceScopeTest {

    @Test
    fun `same effect can be tracked by different projects`() {
        val scope = VfxInstanceScope()

        scope.track(
            "forest",
            "vfxweaver:camera_shake",
            101L,
            5000L
        )

        scope.track(
            "desert",
            "vfxweaver:camera_shake",
            202L,
            5000L
        )

        val forestPlan = scope.planStop(
            "forest",
            "vfxweaver:camera_shake",
            1000L
        )

        assertTrue(forestPlan.found)
        assertEquals(
            listOf(101L),
            forestPlan.instanceIds
        )

        assertTrue(forestPlan.otherProjectsActive)
        assertFalse(forestPlan.legacyStopAllowed)
    }

    @Test
    fun `stopping one project does not remove another project`() {
        val scope = VfxInstanceScope()

        scope.track(
            "forest",
            "vfxweaver:blur",
            11L,
            5000L
        )

        scope.track(
            "desert",
            "vfxweaver:blur",
            22L,
            5000L
        )

        val forestPlan = scope.planStop(
            "forest",
            "vfxweaver:blur",
            1000L
        )

        scope.completeStop(
            plan = forestPlan,
            stoppedInstanceIds = setOf(11L),
            legacyStopSucceeded = false
        )

        assertEquals(1, scope.trackedCount())

        val desertPlan = scope.planStop(
            "desert",
            "vfxweaver:blur",
            1000L
        )

        assertTrue(desertPlan.found)
        assertEquals(
            listOf(22L),
            desertPlan.instanceIds
        )
    }

    @Test
    fun `all instances from selected project are included`() {
        val scope = VfxInstanceScope()

        scope.track("forest", "effect", 1L, 5000L)
        scope.track("forest", "effect", 2L, 5000L)
        scope.track("forest", "effect", 3L, 5000L)

        val plan = scope.planStop(
            "forest",
            "effect",
            1000L
        )

        assertEquals(
            listOf(1L, 2L, 3L),
            plan.instanceIds
        )
    }

    @Test
    fun `legacy stop is allowed for a single project`() {
        val scope = VfxInstanceScope()

        scope.track(
            "forest",
            "effect",
            null,
            5000L
        )

        val plan = scope.planStop(
            "forest",
            "effect",
            1000L
        )

        assertTrue(plan.found)
        assertTrue(plan.hasLegacyInstances)
        assertTrue(plan.legacyStopAllowed)
        assertFalse(plan.legacyStopBlocked)
    }

    @Test
    fun `legacy stop is blocked while another project owns effect`() {
        val scope = VfxInstanceScope()

        scope.track(
            "forest",
            "effect",
            null,
            5000L
        )

        scope.track(
            "desert",
            "effect",
            20L,
            5000L
        )

        val plan = scope.planStop(
            "forest",
            "effect",
            1000L
        )

        assertTrue(plan.found)
        assertTrue(plan.hasLegacyInstances)
        assertTrue(plan.otherProjectsActive)
        assertTrue(plan.legacyStopBlocked)
        assertFalse(plan.legacyStopAllowed)
    }

    @Test
    fun `legacy stop becomes allowed after other project expires`() {
        val scope = VfxInstanceScope()

        scope.track(
            "forest",
            "effect",
            null,
            6000L
        )

        scope.track(
            "desert",
            "effect",
            150L,
            2000L
        )

        val blockedPlan = scope.planStop(
            "forest",
            "effect",
            1000L
        )

        assertTrue(blockedPlan.legacyStopBlocked)

        val allowedPlan = scope.planStop(
            "forest",
            "effect",
            3000L
        )

        assertTrue(allowedPlan.found)
        assertFalse(allowedPlan.otherProjectsActive)
        assertTrue(allowedPlan.legacyStopAllowed)
    }

    @Test
    fun `expired instances are removed`() {
        val scope = VfxInstanceScope()

        scope.track(
            "forest",
            "effect",
            101L,
            1000L
        )

        scope.pruneExpired(1000L)

        assertEquals(0, scope.trackedCount())

        val plan = scope.planStop(
            "forest",
            "effect",
            1000L
        )

        assertFalse(plan.found)
    }

    @Test
    fun `shared scope is separate from named projects`() {
        val scope = VfxInstanceScope()

        scope.track(
            null,
            "effect",
            1L,
            5000L
        )

        scope.track(
            "forest",
            "effect",
            2L,
            5000L
        )

        val sharedPlan = scope.planStop(
            "",
            "effect",
            1000L
        )

        assertEquals(
            listOf(1L),
            sharedPlan.instanceIds
        )

        assertTrue(sharedPlan.otherProjectsActive)
    }

    @Test
    fun `drain returns instance ids and clears tracking`() {
        val scope = VfxInstanceScope()

        scope.track("forest", "first", 10L, 5000L)
        scope.track("desert", "second", 20L, 5000L)
        scope.track("forest", "legacy", null, 5000L)

        assertEquals(
            setOf(10L, 20L),
            scope.drainInstanceIds().toSet()
        )

        assertEquals(0, scope.trackedCount())
    }
}
