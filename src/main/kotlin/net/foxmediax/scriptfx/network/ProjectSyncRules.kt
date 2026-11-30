
package net.foxmediax.scriptfx.network

import java.nio.file.Path

data class ProjectSyncFileEntry(
    val path: String,
    val size: Long,
    val sha256: String
)

data class ProjectSyncManifest(
    val files: List<ProjectSyncFileEntry>
)

object ProjectSyncRules {

    const val CHUNK_SIZE = 24 * 1024
    const val MAX_MANIFEST_BYTES = 1024 * 1024
    const val MAX_FILES = 10_000
    const val MAX_FILE_BYTES = 256L * 1024L * 1024L
    const val MAX_TOTAL_BYTES = 512L * 1024L * 1024L
    const val MAX_PATH_LENGTH = 512

    private val allowedExtensions = mapOf(
        "scripts" to setOf(".sfxs"),
        "npc" to setOf(
            ".fxnpc",
            ".geo.json",
            ".animation.json",
            ".bbmodel",
            ".png",
            ".json",
            ".mcmeta"
        ),
        "quests" to setOf(".fxquest"),
        "triggers" to setOf(".json"),
        "graphs" to setOf(".fxgraph"),
        "particles" to setOf(
            ".particle.json",
            ".json",
            ".png",
            ".efkefc",
            ".mcmeta"
        ),
        "hud" to setOf(".json"),
        "audio" to setOf(".ogg"),
        "video" to setOf(".mp4"),
        "avatars" to setOf(".png", ".jpg", ".jpeg", ".webp")
    )

    fun isValidProjectId(value: String): Boolean {
        return value.isNotBlank() &&
                value.length <= 128 &&
                value == value.trim() &&
                value != "." &&
                value != ".." &&
                value.matches(Regex("[A-Za-z0-9_-][A-Za-z0-9._-]{0,127}"))
    }

    /**
     * Проверяет относительный путь внутри runtime-проекта.
     * Возвращает нормализованный путь или null.
     */
    fun normalizeRelativePath(raw: String): String? {
        if (
            raw.isBlank() ||
            raw.length > MAX_PATH_LENGTH ||
            raw.startsWith("/") ||
            raw.contains('\\') ||
            raw.contains(':') ||
            raw.any(Char::isISOControl)
        ) {
            return null
        }

        val segments = raw.split('/')

        if (
            segments.size < 2 ||
            segments.any {
                it.isBlank() ||
                        it == "." ||
                        it == ".." ||
                        it.startsWith(".")
            }
        ) {
            return null
        }

        val root = segments.first().lowercase()
        val allowed = allowedExtensions[root] ?: return null
        val fileName = segments.last().lowercase()

        if (allowed.none(fileName::endsWith)) {
            return null
        }

        val path = runCatching {
            Path.of(raw).normalize()
        }.getOrNull() ?: return null

        if (
            path.isAbsolute ||
            path.startsWith("..") ||
            path.toString().isBlank()
        ) {
            return null
        }

        return segments.joinToString("/")
    }

    fun expectedChunkCount(size: Long): Int {
        if (size <= 0L) return 0

        return ((size + CHUNK_SIZE - 1) / CHUNK_SIZE)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
    }

    fun expectedChunkSize(
        fileSize: Long,
        chunkIndex: Int
    ): Int {
        if (fileSize <= 0L || chunkIndex < 0) return 0

        val offset = chunkIndex.toLong() * CHUNK_SIZE

        if (offset >= fileSize) return 0

        return minOf(
            CHUNK_SIZE.toLong(),
            fileSize - offset
        ).toInt()
    }

    fun isValidSha256(value: String): Boolean =
        value.matches(Regex("[a-fA-F0-9]{64}"))
}
