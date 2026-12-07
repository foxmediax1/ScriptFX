package net.foxmediax.scriptfx.nodes

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NodeGraphScopeTest {

    private fun graph(
        project: String,
        id: String
    ) = NodeGraph(
        id = id,
        project = project,
        title = id
    )

    @Test
    fun `same graph id resolves inside requested project`() {
        val forestGraph = graph("forest", "intro")
        val marketGraph = graph("market", "intro")

        val resolved = resolveNodeGraph(
            graphs = listOf(forestGraph, marketGraph),
            projectName = "market",
            id = "intro"
        )

        assertEquals(marketGraph, resolved)
    }

    @Test
    fun `ambiguous graph id is not resolved without project`() {
        val graphs = listOf(
            graph("forest", "intro"),
            graph("market", "intro")
        )

        val resolved = resolveNodeGraph(
            graphs = graphs,
            projectName = null,
            id = "intro"
        )

        assertNull(resolved)
    }

    @Test
    fun `unique graph id resolves without project`() {
        val onlyGraph = graph("forest", "intro")

        val resolved = resolveNodeGraph(
            graphs = listOf(onlyGraph),
            projectName = null,
            id = "intro"
        )

        assertEquals(onlyGraph, resolved)
    }

    @Test
    fun `qualified graph id resolves requested project`() {
        val forestGraph = graph("forest", "intro")
        val marketGraph = graph("market", "intro")

        val resolved = resolveNodeGraph(
            graphs = listOf(forestGraph, marketGraph),
            projectName = null,
            id = "market/intro"
        )

        assertEquals(marketGraph, resolved)
    }

    @Test
    fun `qualified graph id cannot override current project`() {
        val forestGraph = graph("forest", "intro")
        val marketGraph = graph("market", "intro")

        val resolved = resolveNodeGraph(
            graphs = listOf(forestGraph, marketGraph),
            projectName = "forest",
            id = "market/intro"
        )

        assertNull(resolved)
    }

    @Test
    fun `runner names are isolated by project`() {
        val forestName = nodeGraphRunnerName(
            projectName = "forest",
            graphId = "intro"
        )

        val marketName = nodeGraphRunnerName(
            projectName = "market",
            graphId = "intro"
        )

        assertEquals("graph:forest/intro", forestName)
        assertEquals("graph:market/intro", marketName)
    }

    @Test
    fun `graph reference uses current project for short id`() {
        val reference = parseNodeGraphReference(
            projectName = "forest",
            id = "intro"
        )

        assertEquals(
            NodeGraphReference(
                projectName = "forest",
                graphId = "intro"
            ),
            reference
        )
    }

    @Test
    fun `qualified graph reference rejects conflicting project`() {
        val reference = parseNodeGraphReference(
            projectName = "forest",
            id = "market/intro"
        )

        assertNull(reference)
    }
}