package net.foxmediax.scriptfx.npc

import java.io.File

object NpcCustoms {

    const val PREFIX = "customs:"

    fun isCustoms(path: String): Boolean =
        path.startsWith(PREFIX, ignoreCase = true)

    fun sanitizePath(path: String): String =
        path.lowercase()
            .replace('\\', '/')
            .replace(Regex("[^a-z0-9/._-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')

    /**
     * Приводит ссылку на ресурс NPC к имени файла.
     *
     * Поддерживаемые варианты:
     *
     * customs:merchant
     * customs/models/merchant.geo.json
     * customs:animations/merchant.animation.json
     * customs:textures/merchant.png
     */
    fun strip(path: String): String {
        var s = path.trim()

        if (s.startsWith(PREFIX, ignoreCase = true)) {
            s = s.substring(PREFIX.length)
        }

        s = s
            .removePrefix("customs/")
            .removePrefix("models/")
            .removePrefix("animations/")
            .removePrefix("textures/")
            .removeSuffix(".geo.json")
            .removeSuffix(".animation.json")
            .removeSuffix(".json")
            .removeSuffix(".png")
            .removeSuffix(".geo")
            .removeSuffix(".animation")
            .trim()

        if ('/' in s) {
            s = s.substringAfterLast('/')
        }

        return s
    }

    /**
     * Ищет модель в папке ресурсов конкретного NPC.
     */
    fun modelFile(
        project: String,
        npcId: String,
        path: String
    ): File? {
        return modelFile(
            directory = NpcRegistry.customsModels(project, npcId),
            path = path
        )
    }

    /**
     * Разрешение модели относительно готовой папки.
     *
     * Internal позволяет проверять именно тот алгоритм,
     * который использует runtime, без обращения к Minecraft.
     */
    internal fun modelFile(
        directory: File,
        path: String
    ): File? {
        val name = strip(path)

        if (name.isBlank()) {
            return null
        }

        return listOf(
            File(directory, "$name.geo.json"),
            File(directory, "$name.json"),
            File(directory, "${name.lowercase()}.geo.json"),
            File(directory, "${name.lowercase()}.json")
        ).firstOrNull {
            it.isFile
        } ?: directory.listFiles()?.firstOrNull {
            it.isFile &&
                    it.name.startsWith(name, ignoreCase = true) &&
                    (
                            it.name.endsWith(".geo.json", true) ||
                                    it.name.endsWith(".json", true)
                            )
        }
    }

    /**
     * Ищет анимацию в папке ресурсов конкретного NPC.
     */
    fun animFile(
        project: String,
        npcId: String,
        path: String
    ): File? {
        return animFile(
            directory = NpcRegistry.customsAnimations(project, npcId),
            path = path
        )
    }

    internal fun animFile(
        directory: File,
        path: String
    ): File? {
        val name = strip(path)

        if (name.isBlank()) {
            return null
        }

        return listOf(
            File(directory, "$name.animation.json"),
            File(directory, "$name.json"),
            File(directory, "${name.lowercase()}.animation.json")
        ).firstOrNull {
            it.isFile
        } ?: directory.listFiles()?.firstOrNull {
            it.isFile &&
                    it.name.startsWith(name, ignoreCase = true) &&
                    it.name.endsWith(".json", true)
        }
    }

    /**
     * Ищет текстуру в папке ресурсов конкретного NPC.
     */
    fun textureFile(
        project: String,
        npcId: String,
        path: String
    ): File? {
        return textureFile(
            directory = NpcRegistry.customsTextures(project, npcId),
            path = path
        )
    }

    internal fun textureFile(
        directory: File,
        path: String
    ): File? {
        val name = strip(path)

        if (name.isBlank()) {
            return null
        }

        return listOf(
            File(directory, "$name.png"),
            File(directory, "${name.lowercase()}.png"),
            File(directory, name)
        ).firstOrNull {
            it.isFile
        } ?: directory.listFiles()?.firstOrNull {
            it.isFile &&
                    it.name.startsWith(name, ignoreCase = true) &&
                    it.extension.equals("png", true)
        }
    }
}