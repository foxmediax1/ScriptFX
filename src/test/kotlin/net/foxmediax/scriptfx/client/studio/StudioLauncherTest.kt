
package net.foxmediax.scriptfx.client.studio

import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class StudioLauncherTest {

    private val temporaryRoots = mutableListOf<File>()

    @AfterTest
    fun cleanup() {
        temporaryRoots.forEach {
            it.deleteRecursively()
        }
        temporaryRoots.clear()
    }

    private fun createMinecraftRoot(): File {
        val root = Files
            .createTempDirectory("scriptfx-launch-test-")
            .toFile()

        temporaryRoots += root
        return root
    }

    private fun createStudioExecutable(root: File): File {
        val executable = File(
            root,
            "config/scriptfx/studio/ScriptFX Studio.exe"
        )

        executable.parentFile.mkdirs()
        executable.writeBytes(byteArrayOf(0x01, 0x02, 0x03))

        return executable
    }

    private fun createResolver() = StudioExecutableResolver(
        systemPropertyProvider = { null },
        environmentVariableProvider = { null },
        localAppDataProvider = { null },
        programFilesProvider = { emptyList() }
    )

    private fun createRequest(
        root: File,
        projectId: String = "test-project"
    ) = StudioLaunchRequest(
        minecraftRoot = root,
        projectId = projectId,
        projectName = "Тестовый проект",
        requestedWorkspace = "SCENARIOS",
        modVersion = "2.0",
        gameVersion = "26.1.2"
    )

    @Test
    fun `resolves studio from minecraft configuration directory`() {
        val root = createMinecraftRoot()
        val expected = createStudioExecutable(root)

        val resolver = createResolver()

        val actual = resolver.resolve(root)

        assertEquals(
            expected.canonicalFile,
            actual
        )
    }

    @Test
    fun `configured executable path has priority`() {
        val root = createMinecraftRoot()

        val defaultExecutable = createStudioExecutable(root)

        val customExecutable = File(
            root,
            "external/Custom Studio.exe"
        ).apply {
            parentFile.mkdirs()
            writeBytes(byteArrayOf(0x01))
        }

        val resolver = StudioExecutableResolver(
            systemPropertyProvider = { null },
            environmentVariableProvider = { null },
            localAppDataProvider = { null },
            programFilesProvider = { emptyList() }
        )

        val settings = File(
            root,
            StudioExecutableResolver.CONFIG_FILE
        )

        settings.parentFile.mkdirs()
        settings.writeText(
            "executable=${customExecutable.absolutePath.replace("\\", "\\\\")}",
            StandardCharsets.UTF_8
        )

        assertTrue(defaultExecutable.isFile)

        assertEquals(
            customExecutable.canonicalFile,
            resolver.resolve(root)
        )
    }

    @Test
    fun `throws when studio executable does not exist`() {
        val root = createMinecraftRoot()

        val error = assertFailsWith<IOException> {
            createResolver().resolve(root)
        }

        assertContains(
            error.message.orEmpty(),
            "Не удалось найти ScriptFX Studio"
        )

        assertContains(
            error.message.orEmpty(),
            "studio-launcher.properties"
        )
    }

    @Test
    fun `writes studio compatible launch context`() {
        val root = createMinecraftRoot()

        val writer = StudioLaunchContextWriter(
            clock = { 123456L },
            requestIdFactory = { "test-request-123" }
        )

        val request = createRequest(
            root
        ).copy(
            projectName = "Имя \"проекта\" \\ версия 2"
        )

        val contextFile = writer.write(request)

        assertTrue(contextFile.isFile)

        val content = Files.readString(
            contextFile.toPath(),
            StandardCharsets.UTF_8
        )

        assertContains(
            content,
            "\"protocol\": \"scriptfx-studio-launch\""
        )

        assertContains(
            content,
            "\"protocolVersion\": 1"
        )

        assertContains(
            content,
            "\"requestId\": \"test-request-123\""
        )

        assertContains(
            content,
            "\"projectId\": \"test-project\""
        )

        assertContains(
            content,
            "\"projectName\": \"Имя \\\"проекта\\\" \\\\ версия 2\""
        )

        assertContains(
            content,
            "\"requestedWorkspace\": \"SCENARIOS\""
        )

        assertContains(
            content,
            "\"createdAtEpochMillis\": 123456"
        )
    }

    @Test
    fun `rejects invalid project identifier`() {
        val root = createMinecraftRoot()

        val writer = StudioLaunchContextWriter(
            clock = { 123456L },
            requestIdFactory = { "test-request" }
        )

        assertFailsWith<IOException> {
            writer.write(
                createRequest(
                    root,
                    projectId = "../outside"
                )
            )
        }
    }

    @Test
    fun `launcher starts executable with generated context`() {
        val root = createMinecraftRoot()
        val executable = createStudioExecutable(root)

        var startedExecutable: File? = null
        var startedContext: File? = null

        val launcher = StudioLauncher(
            executableResolver = createResolver(),

            contextWriter = StudioLaunchContextWriter(
                clock = { 123456L },
                requestIdFactory = { "launcher-test" }
            ),

            processStarter = StudioProcessStarter { exe, context ->
                startedExecutable = exe
                startedContext = context
            }
        )

        val result = launcher.launch(
            createRequest(root)
        )

        assertEquals(
            executable.canonicalFile,
            startedExecutable
        )

        assertNotNull(startedContext)
        assertTrue(startedContext!!.isFile)

        assertEquals(
            startedExecutable,
            result.executable
        )

        assertEquals(
            startedContext,
            result.contextFile
        )
    }

    @Test
    fun `removes context when process start fails`() {
        val root = createMinecraftRoot()
        createStudioExecutable(root)

        var contextFile: File? = null

        val launcher = StudioLauncher(
            executableResolver = createResolver(),

            contextWriter = StudioLaunchContextWriter(
                clock = { 123456L },
                requestIdFactory = { "failed-launch" }
            ),

            processStarter = StudioProcessStarter { _, context ->
                contextFile = context
                throw IllegalStateException("Process start failed")
            }
        )

        assertFailsWith<IOException> {
            launcher.launch(createRequest(root))
        }

        assertNotNull(contextFile)
        assertFalse(contextFile!!.exists())
    }
}
