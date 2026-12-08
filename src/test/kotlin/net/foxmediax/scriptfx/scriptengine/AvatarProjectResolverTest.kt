package net.foxmediax.scriptfx.scriptengine

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AvatarProjectResolverTest {

    private fun candidate(
        project: String,
        fileName: String = "avatar.png"
    ) = AvatarProjectCandidate(
        projectName = project,
        file = File("$project/avatars/$fileName")
    )

    @Test
    fun `same filename resolves inside requested project`() {
        val forest = candidate("forest")
        val market = candidate("market")

        val resolved = resolveAvatarProjectCandidate(
            candidates = listOf(forest, market),
            projectName = "market"
        )

        assertEquals(market, resolved)
    }

    @Test
    fun `ambiguous filename is rejected without project`() {
        val resolved = resolveAvatarProjectCandidate(
            candidates = listOf(
                candidate("forest"),
                candidate("market")
            ),
            projectName = null
        )

        assertNull(resolved)
    }

    @Test
    fun `unique filename resolves without project`() {
        val only = candidate("forest")

        val resolved = resolveAvatarProjectCandidate(
            candidates = listOf(only),
            projectName = null
        )

        assertEquals(only, resolved)
    }

    @Test
    fun `missing project does not fall back to another project`() {
        val resolved = resolveAvatarProjectCandidate(
            candidates = listOf(
                candidate("forest"),
                candidate("market")
            ),
            projectName = "village"
        )

        assertNull(resolved)
    }

    @Test
    fun `blank project uses unique fallback`() {
        val only = candidate("forest")

        val resolved = resolveAvatarProjectCandidate(
            candidates = listOf(only),
            projectName = " "
        )

        assertEquals(only, resolved)
    }

    @Test
    fun `project path traversal is rejected`() {
        val candidates = listOf(candidate("forest"))

        assertNull(
            resolveAvatarProjectCandidate(
                candidates,
                "../forest"
            )
        )

        assertNull(
            resolveAvatarProjectCandidate(
                candidates,
                "forest/avatars"
            )
        )
    }

    @Test
    fun `different filenames remain independent`() {
        val first = candidate(
            project = "forest",
            fileName = "guard.png"
        )

        val second = candidate(
            project = "forest",
            fileName = "merchant.png"
        )

        assertEquals(
            first,
            resolveAvatarProjectCandidate(
                listOf(first, second),
                "forest"
            )
        )
    }
}