package net.foxmediax.scriptfx.triggers

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TriggerRegistryScopeTest {

    private fun definition(
        project: String,
        id: String
    ) = TriggerDefinition(
        id = id,
        title = id,
        project = project
    )

    @Test
    fun `same id resolves inside requested project`() {
        val forest = definition("forest", "gate")
        val market = definition("market", "gate")

        val resolved = resolveTriggerDefinition(
            definitions = listOf(forest, market),
            projectName = "market",
            id = "gate"
        )

        assertEquals(market, resolved)
    }

    @Test
    fun `ambiguous id is not resolved without project`() {
        val resolved = resolveTriggerDefinition(
            definitions = listOf(
                definition("forest", "gate"),
                definition("market", "gate")
            ),
            projectName = null,
            id = "gate"
        )

        assertNull(resolved)
    }

    @Test
    fun `unique id resolves without project`() {
        val only = definition("forest", "gate")

        val resolved = resolveTriggerDefinition(
            definitions = listOf(only),
            projectName = null,
            id = "gate"
        )

        assertEquals(only, resolved)
    }

    @Test
    fun `qualified id resolves requested project`() {
        val forest = definition("forest", "gate")
        val market = definition("market", "gate")

        val resolved = resolveTriggerDefinition(
            definitions = listOf(forest, market),
            projectName = null,
            id = "market/gate"
        )

        assertEquals(market, resolved)
    }

    @Test
    fun `qualified id cannot override current project`() {
        val resolved = resolveTriggerDefinition(
            definitions = listOf(
                definition("forest", "gate"),
                definition("market", "gate")
            ),
            projectName = "forest",
            id = "market/gate"
        )

        assertNull(resolved)
    }

    @Test
    fun `project names with dots are supported`() {
        val only = definition("chapter.one", "intro")

        val resolved = resolveTriggerDefinition(
            definitions = listOf(only),
            projectName = "chapter.one",
            id = "intro"
        )

        assertEquals(only, resolved)
    }

    @Test
    fun `empty id is not resolved`() {
        assertNull(
            resolveTriggerDefinition(
                definitions = listOf(
                    definition("forest", "gate")
                ),
                projectName = "forest",
                id = " "
            )
        )
    }

    @Test
    fun `invalid project path is rejected`() {
        assertNull(normalizeTriggerProjectName("../outside"))
        assertNull(normalizeTriggerProjectName("forest/other"))
        assertNull(normalizeTriggerProjectName("forest\\other"))
    }

    @Test
    fun `normal trigger project name is preserved`() {
        assertEquals(
            "chapter.one-test",
            normalizeTriggerProjectName(" chapter.one-test ")
        )
    }

    @Test
    fun `trigger ids are normalized`() {
        assertEquals(
            "gate_main",
            normalizeTriggerId("gate main")
        )
    }
}