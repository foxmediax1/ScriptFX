package net.foxmediax.scriptfx.media

import net.fabricmc.loader.api.FabricLoader
import net.foxmediax.scriptfx.scriptengine.ScriptFXLog
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class SoundEntry(
    val id: String,
    val file: File,
    val project: String
)

data class VideoMeta(
    val id: String,
    val project: String,
    val dir: File,
    val fps: Float,
    val loop: Boolean,
    val soundId: String?,
    val durationSec: Float?,
    val frames: List<File>,
    val sourceMp4: File? = null
)

private data class MediaRegistryKey(
    val projectName: String,
    val id: String
)

object MediaRegistry {

    private val sounds =
        linkedMapOf<MediaRegistryKey, SoundEntry>()

    /**
     * Кэш аудио, извлечённого из MP4.
     * reload() не очищает этот кэш.
     */
    private val cacheSounds =
        ConcurrentHashMap<MediaRegistryKey, SoundEntry>()

    private val videos =
        linkedMapOf<MediaRegistryKey, VideoMeta>()

    fun projectsRoot(): File =
        FabricLoader.getInstance()
            .configDir
            .resolve("scriptfx/projects")
            .toFile()

    fun reload() {
        sounds.clear()
        videos.clear()

        val root = projectsRoot()

        if (!root.isDirectory) {
            ScriptFXLog.info("MediaRegistry: projects directory not found")
            return
        }

        val projects = root.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedBy { it.name }
            .orEmpty()

        for (projectDir in projects) {
            val project = projectDir.name

            loadSounds(projectDir, project)
            loadVideos(projectDir, project)
        }

        ScriptFXLog.info(
            "Media: ${sounds.size} project sounds, " +
                    "${cacheSounds.size} cache sounds, " +
                    "${videos.size} videos"
        )
    }

    private fun loadSounds(
        projectDir: File,
        project: String
    ) {
        val audioDirectory = File(projectDir, "audio")

        val files = audioDirectory.listFiles()
            ?.filter {
                it.isFile &&
                        it.extension.equals("ogg", ignoreCase = true)
            }
            ?.sortedBy { it.name }
            .orEmpty()

        for (file in files) {
            val id = file.nameWithoutExtension
            val key = MediaRegistryKey(project, id)

            val entry = SoundEntry(
                id = id,
                file = file,
                project = project
            )

            if (sounds.containsKey(key)) {
                ScriptFXLog.warn(
                    "MediaRegistry: duplicate sound '$project/$id': ${file.path}"
                )
                continue
            }

            sounds[key] = entry
        }
    }

    private fun loadVideos(
        projectDir: File,
        project: String
    ) {
        val videoDirectory = File(projectDir, "video")

        val files = videoDirectory.listFiles()
            ?.filter {
                it.isFile &&
                        it.extension.equals("mp4", ignoreCase = true)
            }
            ?.sortedBy { it.name }
            .orEmpty()

        for (file in files) {
            val id = file.nameWithoutExtension
            val key = MediaRegistryKey(project, id)

            val meta = VideoMeta(
                id = id,
                project = project,
                dir = file,
                fps = 24f,
                loop = false,
                soundId = null,
                durationSec = null,
                frames = emptyList(),
                sourceMp4 = file
            )

            if (videos.containsKey(key)) {
                ScriptFXLog.warn(
                    "MediaRegistry: duplicate video '$project/$id': ${file.path}"
                )
                continue
            }

            videos[key] = meta

            ScriptFXLog.info(
                "Video (mp4): $project/$id"
            )
        }
    }

    /**
     * Звук конкретного проекта.
     *
     * Поддерживает как короткий ID, так и project/id.
     */
    fun sound(
        projectName: String,
        id: String
    ): SoundEntry? =
        soundEntry(projectName, id)

    /**
     * Совместимый поиск без контекста проекта.
     * При неоднозначном ID возвращает null.
     */
    fun sound(id: String): SoundEntry? =
        soundEntry(null, id)

    fun soundEntry(
        projectName: String?,
        id: String
    ): SoundEntry? {
        val entries = sounds.values + cacheSounds.values

        return resolveMediaResource(
            entries = entries,
            projectName = projectName,
            id = id,
            idOf = { it.id },
            projectOf = { it.project }
        )
    }

    /**
     * Видео конкретного проекта.
     */
    fun video(
        projectName: String,
        id: String
    ): VideoMeta? =
        videoMeta(projectName, id)

    /**
     * Совместимый поиск без проекта.
     * При неоднозначном ID возвращает null.
     */
    fun video(id: String): VideoMeta? =
        videoMeta(null, id)

    fun videoMeta(
        projectName: String?,
        id: String
    ): VideoMeta? =
        resolveMediaResource(
            entries = videos.values,
            projectName = projectName,
            id = id,
            idOf = { it.id },
            projectOf = { it.project }
        )

    fun listSounds(): List<SoundEntry> =
        (sounds.values + cacheSounds.values)
            .distinctBy { it.file.absolutePath }
            .sortedWith(
                compareBy<SoundEntry> { it.project }
                    .thenBy { it.id }
            )

    fun listVideos(): List<VideoMeta> =
        videos.values
            .sortedWith(
                compareBy<VideoMeta> { it.project }
                    .thenBy { it.id }
            )

    /**
     * Удаляет кэш извлечённого аудио только указанного проекта.
     *
     * При следующем декодировании MP4 аудио будет зарегистрировано заново.
     */
    fun clearCacheSounds(projectName: String): Int {
        val project = projectName.trim()
        if (project.isEmpty()) return 0

        val keys = cacheSounds.keys.filter {
            it.projectName == project
        }

        keys.forEach { key ->
            cacheSounds.remove(key)
        }

        if (keys.isNotEmpty()) {
            ScriptFXLog.info(
                "MediaRegistry: cleared ${keys.size} cached sound(s) " +
                        "for project '$project'"
            )
        }

        return keys.size
    }

    fun registerCacheSound(
        id: String,
        file: File,
        project: String
    ) {
        if (!file.isFile || file.length() <= 0L) {
            ScriptFXLog.warn(
                "MediaRegistry: cache sound invalid: ${file.path}"
            )
            return
        }

        val key = MediaRegistryKey(project, id)

        cacheSounds[key] = SoundEntry(
            id = id,
            file = file,
            project = project
        )

        ScriptFXLog.info(
            "MediaRegistry: cache sound '$project/$id' → " +
                    "${file.absolutePath} (${file.length()} bytes)"
        )
    }
}

/**
 * Универсальное разрешение медиа по проекту и ID.
 *
 * Поддерживает:
 * - короткий ID с указанным проектом;
 * - короткий ID без проекта, если он уникален;
 * - полный ID в формате project/id.
 *
 * Явно указанный в ID проект не может конфликтовать
 * с переданным projectName.
 */
internal fun <T> resolveMediaResource(
    entries: Collection<T>,
    projectName: String?,
    id: String,
    idOf: (T) -> String,
    projectOf: (T) -> String
): T? {
    val normalizedId = id
        .removeSurrounding("\"")
        .trim()

    if (normalizedId.isEmpty()) {
        return null
    }

    val requestedProject = projectName
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    val separatorIndex = normalizedId.indexOf('/')

    val qualifiedProject: String?
    val resourceId: String

    if (separatorIndex > 0 && separatorIndex < normalizedId.lastIndex) {
        qualifiedProject = normalizedId.substring(0, separatorIndex)
        resourceId = normalizedId.substring(separatorIndex + 1)

        if (
            requestedProject != null &&
            requestedProject != qualifiedProject
        ) {
            return null
        }
    } else {
        qualifiedProject = requestedProject
        resourceId = normalizedId
    }

    if (resourceId.isBlank()) {
        return null
    }

    val matches = entries.filter { entry ->
        idOf(entry) == resourceId &&
                (
                        qualifiedProject == null ||
                                projectOf(entry) == qualifiedProject
                        )
    }

    return matches.singleOrNull()
}
