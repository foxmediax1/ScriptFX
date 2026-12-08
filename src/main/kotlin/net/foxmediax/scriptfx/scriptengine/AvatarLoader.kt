package net.foxmediax.scriptfx.scriptengine

import net.fabricmc.loader.api.FabricLoader
import java.io.File

/**
 * Ищет PNG-аватарки в:
 *
 * config/scriptfx/projects/<project>/avatars/
 *
 * При известном проекте поиск ограничивается его каталогом.
 * Без проекта файл используется только при уникальном совпадении.
 */
object AvatarLoader {

    const val MAX_BYTES = 64 * 1024

    private val PNG_SIGNATURE =
        byteArrayOf(
            0x89.toByte(),
            0x50,
            0x4E,
            0x47,
            0x0D,
            0x0A,
            0x1A,
            0x0A
        )

    private data class CacheKey(
        val projectName: String?,
        val fileName: String
    )

    private class Cached(
        val file: File?,
        val modified: Long,
        val bytes: ByteArray?
    )

    private val cache = HashMap<CacheKey, Cached>()

    fun clearCache() {
        cache.clear()
    }

    /**
     * Загружает аватар.
     *
     * @param fileName имя PNG-файла без пути;
     * @param projectName проект-владелец ресурса.
     *
     * Если projectName отсутствует, загрузка возможна
     * только при единственном совпадении в проектах.
     */
    fun load(
        fileName: String,
        projectName: String? = null
    ): ByteArray? {
        val name = fileName.trim()

        if (
            name.isEmpty() ||
            name.contains('/') ||
            name.contains('\\') ||
            name.contains(':') ||
            name.contains("..")
        ) {
            ScriptFXLog.warn(
                "Аватар '$fileName': недопустимое имя файла"
            )
            return null
        }

        val normalizedProject = projectName
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        if (
            normalizedProject != null &&
            (
                    normalizedProject == "." ||
                            normalizedProject == ".." ||
                            normalizedProject.contains('/') ||
                            normalizedProject.contains('\\') ||
                            normalizedProject.contains(':') ||
                            normalizedProject.contains('\u0000')
                    )
        ) {
            ScriptFXLog.warn(
                "Аватар '$fileName': недопустимое имя проекта"
            )
            return null
        }

        /*
         * Для поиска без проекта не используем долгоживущий кэш:
         * в каталогах может появиться второй файл с тем же именем.
         * Каждый такой вызов обязан заново проверить уникальность.
         */
        if (normalizedProject == null) {
            return readFromDisk(
                name = name,
                projectName = null
            ).bytes
        }

        val key = CacheKey(
            projectName = normalizedProject,
            fileName = name
        )

        val cached = cache[key]

        if (cached != null) {
            if (cached.bytes == null) {
                return null
            }

            val file = cached.file

            if (
                file != null &&
                file.isFile &&
                file.lastModified() == cached.modified
            ) {
                return cached.bytes
            }
        }

        val fresh = readFromDisk(
            name = name,
            projectName = normalizedProject
        )

        cache[key] = fresh

        return fresh.bytes
    }

    private fun readFromDisk(
        name: String,
        projectName: String?
    ): Cached {
        val projectsDir = FabricLoader.getInstance()
            .configDir
            .resolve("scriptfx/projects")
            .toFile()

        val candidates = projectsDir.listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { projectDir ->
                val file = File(
                    File(projectDir, "avatars"),
                    name
                )

                if (!file.isFile) {
                    null
                } else {
                    AvatarProjectCandidate(
                        projectName = projectDir.name,
                        file = file
                    )
                }
            }
            .orEmpty()

        val candidate = resolveAvatarProjectCandidate(
            candidates = candidates,
            projectName = projectName
        )

        if (candidate == null) {
            if (
                projectName.isNullOrBlank() &&
                candidates.size > 1
            ) {
                ScriptFXLog.warn(
                    "Аватар '$name' неоднозначен: найден в нескольких проектах. " +
                            "Укажи проект скрипта."
                )
            } else {
                ScriptFXLog.warn(
                    "Аватар '$name' не найден для проекта " +
                            "'${projectName ?: "без проекта"}'"
                )
            }

            return Cached(
                file = null,
                modified = 0L,
                bytes = null
            )
        }

        val file = candidate.file

        if (file.length() > MAX_BYTES) {
            ScriptFXLog.warn(
                "Аватар '$name' больше ${MAX_BYTES / 1024} КБ — пропущен"
            )

            return Cached(
                file = file,
                modified = file.lastModified(),
                bytes = null
            )
        }

        val bytes = try {
            file.readBytes()
        } catch (error: Exception) {
            ScriptFXLog.error(
                "Не удалось прочитать аватар '$name' из проекта '${candidate.projectName}'",
                error
            )

            return Cached(
                file = file,
                modified = file.lastModified(),
                bytes = null
            )
        }

        if (
            bytes.size < PNG_SIGNATURE.size ||
            !bytes.copyOf(PNG_SIGNATURE.size)
                .contentEquals(PNG_SIGNATURE)
        ) {
            ScriptFXLog.warn(
                "Аватар '$name' в проекте '${candidate.projectName}' не является PNG"
            )

            return Cached(
                file = file,
                modified = file.lastModified(),
                bytes = null
            )
        }

        return Cached(
            file = file,
            modified = file.lastModified(),
            bytes = bytes
        )
    }
}