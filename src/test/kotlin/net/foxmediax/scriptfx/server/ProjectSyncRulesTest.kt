
package net.foxmediax.scriptfx.server

import net.foxmediax.scriptfx.network.ProjectSyncRules
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProjectSyncRulesTest {

    @Test
    fun `valid project id is accepted`() {
        assertTrue(ProjectSyncRules.isValidProjectId("quest_demo"))
        assertTrue(ProjectSyncRules.isValidProjectId("chapter-01"))
        assertTrue(ProjectSyncRules.isValidProjectId("project.v2"))
    }

    @Test
    fun `invalid project ids are rejected`() {
        assertFalse(ProjectSyncRules.isValidProjectId(""))
        assertFalse(ProjectSyncRules.isValidProjectId("../outside"))
        assertFalse(ProjectSyncRules.isValidProjectId("folder/name"))
        assertFalse(ProjectSyncRules.isValidProjectId("folder\\name"))
        assertFalse(ProjectSyncRules.isValidProjectId(".hidden"))
        assertFalse(ProjectSyncRules.isValidProjectId("project:name"))
    }

    @Test
    fun `runtime script path is accepted`() {
        assertEquals(
            "scripts/chapter/intro.sfxs",
            ProjectSyncRules.normalizeRelativePath(
                "scripts/chapter/intro.sfxs"
            )
        )
    }

    @Test
    fun `npc asset paths are accepted`() {
        assertEquals(
            "npc/merchant/merchant.fxnpc",
            ProjectSyncRules.normalizeRelativePath(
                "npc/merchant/merchant.fxnpc"
            )
        )

        assertEquals(
            "npc/merchant/customs/models/merchant.geo.json",
            ProjectSyncRules.normalizeRelativePath(
                "npc/merchant/customs/models/merchant.geo.json"
            )
        )

        assertEquals(
            "npc/merchant/customs/textures/merchant.png",
            ProjectSyncRules.normalizeRelativePath(
                "npc/merchant/customs/textures/merchant.png"
            )
        )
    }

    @Test
    fun `other runtime resource paths are accepted`() {
        assertNotNullPath(
            "quests/main.fxquest"
        )

        assertNotNullPath(
            "triggers/intro.json"
        )

        assertNotNullPath(
            "graphs/intro.fxgraph"
        )

        assertNotNullPath(
            "particles/magic.particle.json"
        )

        assertNotNullPath(
            "hud/dialog.json"
        )

        assertNotNullPath(
            "audio/theme.ogg"
        )

        assertNotNullPath(
            "video/intro.mp4"
        )
    }

    @Test
    fun `path traversal is rejected`() {
        assertNull(
            ProjectSyncRules.normalizeRelativePath(
                "../outside.sfxs"
            )
        )

        assertNull(
            ProjectSyncRules.normalizeRelativePath(
                "scripts/../../outside.sfxs"
            )
        )

        assertNull(
            ProjectSyncRules.normalizeRelativePath(
                "scripts\\intro.sfxs"
            )
        )

        assertNull(
            ProjectSyncRules.normalizeRelativePath(
                "/scripts/intro.sfxs"
            )
        )
    }

    @Test
    fun `unsupported file types are rejected`() {
        assertNull(
            ProjectSyncRules.normalizeRelativePath(
                "scripts/intro.txt"
            )
        )

        assertNull(
            ProjectSyncRules.normalizeRelativePath(
                "audio/theme.exe"
            )
        )

        assertNull(
            ProjectSyncRules.normalizeRelativePath(
                "unknown/file.json"
            )
        )
    }

    @Test
    fun `hidden paths are rejected`() {
        assertNull(
            ProjectSyncRules.normalizeRelativePath(
                "scripts/.hidden.sfxs"
            )
        )

        assertNull(
            ProjectSyncRules.normalizeRelativePath(
                "scripts/.git/config.json"
            )
        )
    }

    @Test
    fun `chunk count is calculated correctly`() {
        assertEquals(
            0,
            ProjectSyncRules.expectedChunkCount(0)
        )

        assertEquals(
            1,
            ProjectSyncRules.expectedChunkCount(1)
        )

        assertEquals(
            1,
            ProjectSyncRules.expectedChunkCount(
                ProjectSyncRules.CHUNK_SIZE.toLong()
            )
        )

        assertEquals(
            2,
            ProjectSyncRules.expectedChunkCount(
                ProjectSyncRules.CHUNK_SIZE.toLong() + 1L
            )
        )
    }

    @Test
    fun `last chunk size is calculated correctly`() {
        assertEquals(
            ProjectSyncRules.CHUNK_SIZE,
            ProjectSyncRules.expectedChunkSize(
                ProjectSyncRules.CHUNK_SIZE.toLong() + 1L,
                0
            )
        )

        assertEquals(
            1,
            ProjectSyncRules.expectedChunkSize(
                ProjectSyncRules.CHUNK_SIZE.toLong() + 1L,
                1
            )
        )

        assertEquals(
            0,
            ProjectSyncRules.expectedChunkSize(100L, 1)
        )
    }

    @Test
    fun `sha256 must contain 64 hexadecimal characters`() {
        assertTrue(
            ProjectSyncRules.isValidSha256(
                "a".repeat(64)
            )
        )

        assertFalse(
            ProjectSyncRules.isValidSha256("abcd")
        )

        assertFalse(
            ProjectSyncRules.isValidSha256("z".repeat(64))
        )
    }

    private fun assertNotNullPath(path: String) {
        assertEquals(
            path,
            ProjectSyncRules.normalizeRelativePath(path)
        )
    }
}
