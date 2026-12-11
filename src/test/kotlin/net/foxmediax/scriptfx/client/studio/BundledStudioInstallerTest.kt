
package net.foxmediax.scriptfx.client.studio

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BundledStudioInstallerTest {

    private data class TestBundle(
        val archive: ByteArray,
        val manifest: ByteArray
    )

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
            .createTempDirectory("scriptfx-studio-installer-test-")
            .toFile()

        temporaryRoots += root

        return root
    }

    private fun createBundle(
        executableContent: String = "test-studio-executable",
        additionalEntries: List<Pair<String, String>> = emptyList()
    ): TestBundle {
        val archiveOutput = ByteArrayOutputStream()

        ZipOutputStream(archiveOutput).use { zip ->
            writeEntry(
                zip,
                "ScriptFX Studio/",
                ByteArray(0)
            )

            writeEntry(
                zip,
                "ScriptFX Studio/ScriptFX Studio.exe",
                executableContent.toByteArray(StandardCharsets.UTF_8)
            )

            writeEntry(
                zip,
                "ScriptFX Studio/app/ScriptFX Studio.cfg",
                "test-config".toByteArray(StandardCharsets.UTF_8)
            )

            writeEntry(
                zip,
                "ScriptFX Studio/runtime/bin/java.exe",
                "test-runtime".toByteArray(StandardCharsets.UTF_8)
            )

            additionalEntries.forEach { (name, content) ->
                writeEntry(
                    zip,
                    name,
                    content.toByteArray(StandardCharsets.UTF_8)
                )
            }
        }

        val archive = archiveOutput.toByteArray()

        val sha256 = MessageDigest
            .getInstance("SHA-256")
            .digest(archive)
            .joinToString("") {
                "%02x".format(it.toInt() and 0xff)
            }

        val manifest = """
            formatVersion=1
            archive=studio.zip
            archiveSha256=$sha256
            executable=ScriptFX Studio/ScriptFX Studio.exe
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)

        return TestBundle(
            archive = archive,
            manifest = manifest
        )
    }

    private fun writeEntry(
        zip: ZipOutputStream,
        name: String,
        content: ByteArray
    ) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(content)
        zip.closeEntry()
    }

    private fun createInstaller(
        bundle: TestBundle,
        operatingSystem: String = "Windows 11",
        onArchiveOpened: () -> Unit = {}
    ): BundledStudioInstaller {
        return BundledStudioInstaller(
            resourceProvider = { resource ->
                when (resource) {
                    BundledStudioInstaller.MANIFEST_RESOURCE ->
                        ByteArrayInputStream(bundle.manifest)

                    BundledStudioInstaller.ARCHIVE_RESOURCE -> {
                        onArchiveOpened()
                        ByteArrayInputStream(bundle.archive)
                    }

                    else -> null
                }
            },
            operatingSystemProvider = {
                operatingSystem
            }
        )
    }

    @Test
    fun `install extracts complete studio distribution`() {
        val root = createMinecraftRoot()
        val bundle = createBundle()

        val installer = createInstaller(bundle)

        val executable = installer.install(root)

        assertTrue(executable.isFile)

        assertEquals(
            "test-studio-executable",
            executable.readText(StandardCharsets.UTF_8)
        )

        val applicationDirectory = File(
            root,
            "config/scriptfx/studio/ScriptFX Studio"
        )

        assertTrue(
            File(
                applicationDirectory,
                "app/ScriptFX Studio.cfg"
            ).isFile
        )

        assertTrue(
            File(
                applicationDirectory,
                "runtime/bin/java.exe"
            ).isFile
        )

        assertTrue(
            File(
                applicationDirectory.parentFile,
                ".scriptfx-studio-install.properties"
            ).isFile
        )
    }

    @Test
    fun `matching installation is reused without extracting archive again`() {
        val root = createMinecraftRoot()
        val bundle = createBundle()

        var archiveOpenCount = 0

        val installer = createInstaller(
            bundle = bundle,
            onArchiveOpened = {
                archiveOpenCount++
            }
        )

        val first = installer.install(root)
        val second = installer.install(root)

        assertEquals(
            first.canonicalFile,
            second.canonicalFile
        )

        assertEquals(
            1,
            archiveOpenCount
        )
    }

    @Test
    fun `new bundled version replaces previous installation`() {
        val root = createMinecraftRoot()

        val firstBundle = createBundle(
            executableContent = "studio-version-one"
        )

        val secondBundle = createBundle(
            executableContent = "studio-version-two"
        )

        val firstExecutable = createInstaller(firstBundle)
            .install(root)

        assertEquals(
            "studio-version-one",
            firstExecutable.readText(StandardCharsets.UTF_8)
        )

        val secondExecutable = createInstaller(secondBundle)
            .install(root)

        assertEquals(
            firstExecutable.canonicalFile,
            secondExecutable.canonicalFile
        )

        assertEquals(
            "studio-version-two",
            secondExecutable.readText(StandardCharsets.UTF_8)
        )
    }

    @Test
    fun `checksum mismatch is rejected`() {
        val root = createMinecraftRoot()
        val validBundle = createBundle()

        val invalidManifest = String(
            validBundle.manifest,
            StandardCharsets.UTF_8
        ).replace(
            Regex("archiveSha256=[a-f0-9]{64}"),
            "archiveSha256=${"0".repeat(64)}"
        ).toByteArray(StandardCharsets.UTF_8)

        val invalidBundle = validBundle.copy(
            manifest = invalidManifest
        )

        val installer = createInstaller(invalidBundle)

        val error = assertFailsWith<IOException> {
            installer.install(root)
        }

        assertTrue(
            error.message.orEmpty().contains("SHA-256")
        )

        assertFalse(
            File(root, "config/scriptfx/studio/ScriptFX Studio/ScriptFX Studio.exe")
                .exists()
        )
    }

    @Test
    fun `zip path traversal is rejected`() {
        val root = createMinecraftRoot()

        val bundle = createBundle(
            additionalEntries = listOf(
                "../escaped.txt" to "unsafe"
            )
        )

        val installer = createInstaller(bundle)

        val error = assertFailsWith<IOException> {
            installer.install(root)
        }

        assertTrue(
            error.message.orEmpty().contains("путь", ignoreCase = true)
        )

        assertFalse(
            File(root, "config/scriptfx/escaped.txt").exists()
        )

        assertFalse(
            File(root, "escaped.txt").exists()
        )
    }

    @Test
    fun `missing executable prevents installation`() {
        val root = createMinecraftRoot()

        val archiveOutput = ByteArrayOutputStream()

        ZipOutputStream(archiveOutput).use { zip ->
            writeEntry(
                zip,
                "ScriptFX Studio/app/config.txt",
                "missing executable".toByteArray(StandardCharsets.UTF_8)
            )
        }

        val archive = archiveOutput.toByteArray()

        val sha256 = MessageDigest
            .getInstance("SHA-256")
            .digest(archive)
            .joinToString("") {
                "%02x".format(it.toInt() and 0xff)
            }

        val manifest = """
            formatVersion=1
            archive=studio.zip
            archiveSha256=$sha256
            executable=ScriptFX Studio/ScriptFX Studio.exe
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)

        val bundle = TestBundle(
            archive = archive,
            manifest = manifest
        )

        val installer = createInstaller(bundle)

        assertFailsWith<IOException> {
            installer.install(root)
        }

        assertFalse(
            File(root, "config/scriptfx/studio").listFiles()
                ?.any { it.name == "studio" } == true
        )
    }

    @Test
    fun `installation rejects unsupported operating system`() {
        val root = createMinecraftRoot()
        val bundle = createBundle()

        val installer = createInstaller(
            bundle = bundle,
            operatingSystem = "Linux"
        )

        val error = assertFailsWith<IOException> {
            installer.install(root)
        }

        assertTrue(
            error.message.orEmpty().contains("только Windows")
        )
    }
}
