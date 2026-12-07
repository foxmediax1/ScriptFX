package net.foxmediax.scriptfx.client

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.TimeUnit

internal data class NpcAssetFileRevision(
    val path: String?,
    val exists: Boolean,
    val size: Long,
    val modifiedNanos: Long,
    val fileKey: String?
) {

    companion object {

        private val NOFOLLOW = arrayOf(
            LinkOption.NOFOLLOW_LINKS
        )

        fun capture(
            file: File?
        ): NpcAssetFileRevision {
            if (file == null) {
                return missing(null)
            }

            val normalizedPath = file.absoluteFile
                .toPath()
                .normalize()

            val pathString = normalizedPath.toString()

            val attributes = try {
                Files.readAttributes(
                    normalizedPath,
                    BasicFileAttributes::class.java,
                    *NOFOLLOW
                )
            } catch (_: NoSuchFileException) {
                return missing(pathString)
            }

            if (
                attributes.isSymbolicLink ||
                !attributes.isRegularFile
            ) {
                throw IOException(
                    "NPC-ресурс не является обычным файлом: $pathString"
                )
            }

            return NpcAssetFileRevision(
                path = pathString,
                exists = true,
                size = attributes.size(),
                modifiedNanos = attributes.lastModifiedTime()
                    .to(TimeUnit.NANOSECONDS),
                fileKey = attributes.fileKey()?.toString()
            )
        }

        private fun missing(
            path: String?
        ): NpcAssetFileRevision {
            return NpcAssetFileRevision(
                path = path,
                exists = false,
                size = 0L,
                modifiedNanos = 0L,
                fileKey = null
            )
        }
    }
}

internal data class NpcAssetSourceRevision(
    val model: NpcAssetFileRevision,
    val animation: NpcAssetFileRevision,
    val texture: NpcAssetFileRevision
) {

    companion object {

        fun capture(
            modelFile: File,
            animationFile: File?,
            textureFile: File?
        ): NpcAssetSourceRevision {
            return NpcAssetSourceRevision(
                model = NpcAssetFileRevision.capture(modelFile),
                animation = NpcAssetFileRevision.capture(animationFile),
                texture = NpcAssetFileRevision.capture(textureFile)
            )
        }
    }
}