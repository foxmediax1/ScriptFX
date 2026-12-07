
package net.foxmediax.scriptfx.quest

import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertSame

class QuestRegistryResolutionTest {

    private fun quest(
        project: String,
        id: String
    ): Pair<String, QuestDefinition> =
        project to QuestDefinition(
            id = id,
            title = "$project quest"
        )

    @Test
    fun `project lookup resolves quest from requested project`() {
        val market = quest("market", "intro")
        val arena = quest("arena", "intro")

        val result = resolveQuestDefinition(
            definitions = listOf(market, arena),
            projectName = "market",
            id = "intro"
        )

        assertSame(market.second, result?.second)
    }

    @Test
    fun `legacy lookup resolves unique quest id`() {
        val onlyQuest = quest("market", "intro")

        val result = resolveQuestDefinition(
            definitions = listOf(onlyQuest),
            projectName = null,
            id = "intro"
        )

        assertSame(onlyQuest.second, result?.second)
    }

    @Test
    fun `legacy lookup rejects ambiguous quest id`() {
        val market = quest("market", "intro")
        val arena = quest("arena", "intro")

        val result = resolveQuestDefinition(
            definitions = listOf(market, arena),
            projectName = null,
            id = "intro"
        )

        assertNull(result)
    }

    @Test
    fun `qualified id resolves quest from named project`() {
        val market = quest("market", "intro")
        val arena = quest("arena", "intro")

        val result = resolveQuestDefinition(
            definitions = listOf(market, arena),
            projectName = null,
            id = "arena/intro"
        )

        assertSame(arena.second, result?.second)
    }

    @Test
    fun `qualified id cannot override conflicting project context`() {
        val market = quest("market", "intro")
        val arena = quest("arena", "intro")

        val result = resolveQuestDefinition(
            definitions = listOf(market, arena),
            projectName = "market",
            id = "arena/intro"
        )

        assertNull(result)
    }

    @Test
    fun `unknown project does not resolve another project quest`() {
        val market = quest("market", "intro")

        val result = resolveQuestDefinition(
            definitions = listOf(market),
            projectName = "arena",
            id = "intro"
        )

        assertNull(result)
    }

    @Test
    fun `empty quest id does not resolve`() {
        val market = quest("market", "intro")

        val result = resolveQuestDefinition(
            definitions = listOf(market),
            projectName = "market",
            id = " "
        )

        assertNull(result)
    }
}
