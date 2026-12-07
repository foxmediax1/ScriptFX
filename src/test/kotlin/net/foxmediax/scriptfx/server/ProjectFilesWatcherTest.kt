package net.foxmediax.scriptfx.server

import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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
    fun `npc definition modification triggers reload`() {
        assertTrue(
            ProjectFilesWatcher.shouldReloadFor(
                Path.of(
                    "projects",
                    "demo",
                    "npc",
                    "merchant",
                    "merchant.fxnpc"
                ),
                StandardWatchEventKinds.ENTRY_MODIFY
            )
        )
    }

    @Test
    fun `quest definition modification triggers reload`() {
        assertTrue(
            ProjectFilesWatcher.shouldReloadFor(
                Path.of("projects", "demo", "quests", "main.fxquest"),
                StandardWatchEventKinds.ENTRY_MODIFY
            )
        )
    }

    @Test
    fun `node graph modification triggers reload`() {
        assertTrue(
            ProjectFilesWatcher.shouldReloadFor(
                Path.of("projects", "demo", "graphs", "intro.fxgraph"),
                StandardWatchEventKinds.ENTRY_MODIFY
            )
        )
    }

    @Test
    fun `particle and hud json modification triggers reload`() {
        assertTrue(
            ProjectFilesWatcher.shouldReloadFor(
                Path.of(
                    "projects",
                    "demo",
                    "particles",
                    "magic.particle.json"
                ),
                StandardWatchEventKinds.ENTRY_MODIFY
            )
        )

        assertTrue(
            ProjectFilesWatcher.shouldReloadFor(
                Path.of("projects", "demo", "hud", "dialog.json"),
                StandardWatchEventKinds.ENTRY_MODIFY
            )
        )
    }

    @Test
    fun `trigger json creation triggers reload`() {
        assertTrue(
            ProjectFilesWatcher.shouldReloadFor(
                Path.of("projects", "demo", "triggers", "spawn.json"),
                StandardWatchEventKinds.ENTRY_CREATE
            )
        )
    }

    @Test
    fun `audio file modification triggers reload`() {
        assertTrue(
            ProjectFilesWatcher.shouldReloadFor(
                Path.of("projects", "demo", "audio", "theme.ogg"),
                StandardWatchEventKinds.ENTRY_MODIFY
            )
        )
    }

    @Test
    fun `video file modification triggers reload`() {
        assertTrue(
            ProjectFilesWatcher.shouldReloadFor(
                Path.of("projects", "demo", "video", "intro.mp4"),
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
    fun `dotted project directory creation triggers reload`() {
        assertTrue(
            ProjectFilesWatcher.shouldReloadFor(
                path = Path.of("projects", "project.v2"),
                kind = StandardWatchEventKinds.ENTRY_CREATE,
                isDirectory = true
            )
        )
    }

    @Test
    fun `dotted project directory deletion triggers reload`() {
        assertTrue(
            ProjectFilesWatcher.shouldReloadFor(
                path = Path.of("projects", "project.v2"),
                kind = StandardWatchEventKinds.ENTRY_DELETE,
                isDirectory = true
            )
        )
    }

    @Test
    fun `dotted directory is not inferred from filename alone`() {
        assertFalse(
            ProjectFilesWatcher.shouldReloadFor(
                path = Path.of("projects", "project.v2"),
                kind = StandardWatchEventKinds.ENTRY_CREATE,
                isDirectory = false
            )
        )
    }

    @Test
    fun `watch service overflow triggers reload`() {
        assertTrue(
            ProjectFilesWatcher.shouldReloadFor(
                Path.of("projects", "demo"),
                StandardWatchEventKinds.OVERFLOW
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