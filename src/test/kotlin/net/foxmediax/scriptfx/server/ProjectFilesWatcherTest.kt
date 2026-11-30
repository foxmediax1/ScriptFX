
package net.foxmediax.scriptfx.server

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds

class ProjectFilesWatcherTest {

    @Test
    fun `scenario file creation triggers reload`() {
        assertTrue(
            ProjectFilesWatcher.shouldReloadFor(
                Path.of("projects", "demo", "scripts", "intro.sfxs"),
                StandardWatchEventKinds.ENTRY_CREATE
            )
        )
    }

    @Test
    fun `scenario file modification triggers reload`() {
        assertTrue(
            ProjectFilesWatcher.shouldReloadFor(
                Path.of("projects", "demo", "scripts", "intro.sfxs"),
                StandardWatchEventKinds.ENTRY_MODIFY
            )
        )
    }

    @Test
    fun `scenario file deletion triggers reload`() {
        assertTrue(
            ProjectFilesWatcher.shouldReloadFor(
                Path.of("projects", "demo", "scripts", "intro.sfxs"),
                StandardWatchEventKinds.ENTRY_DELETE
            )
        )
    }

    @Test
    fun `runtime definition json modification triggers reload`() {
        assertTrue(
            ProjectFilesWatcher.shouldReloadFor(
                Path.of("projects", "demo", "npcs", "merchant.json"),
                StandardWatchEventKinds.ENTRY_MODIFY
            )
        )
    }

    @Test
    fun `directory deletion triggers reload`() {
        assertTrue(
            ProjectFilesWatcher.shouldReloadFor(
                Path.of("projects", "demo", "scripts"),
                StandardWatchEventKinds.ENTRY_DELETE
            )
        )
    }

    @Test
    fun `unrelated image modification does not trigger reload`() {
        assertFalse(
            ProjectFilesWatcher.shouldReloadFor(
                Path.of("projects", "demo", "assets", "portrait.png"),
                StandardWatchEventKinds.ENTRY_MODIFY
            )
        )
    }

    @Test
    fun `unrelated text modification does not trigger reload`() {
        assertFalse(
            ProjectFilesWatcher.shouldReloadFor(
                Path.of("projects", "demo", "README.txt"),
                StandardWatchEventKinds.ENTRY_MODIFY
            )
        )
    }
}
