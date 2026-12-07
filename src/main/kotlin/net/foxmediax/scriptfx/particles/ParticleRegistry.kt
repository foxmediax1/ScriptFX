
package net.foxmediax.scriptfx.particles

import net.fabricmc.loader.api.FabricLoader
import net.foxmediax.scriptfx.scriptengine.ScriptFXLog
import java.io.File

private data class ParticleRegistryKey(
    val projectName: String,
    val identifier: String
)

object ParticleRegistry {

    data class Entry(
        val effect: ParticleEffect,
        val file: File,
        val project: String
    )

    private val byProjectAndIdentifier =
        linkedMapOf<ParticleRegistryKey, Entry>()

    fun projectsRoot(): File =
        FabricLoader.getInstance()
            .configDir
            .resolve("scriptfx/projects")
            .toFile()

    fun reload() {
        byProjectAndIdentifier.clear()

        val root = projectsRoot()
        if (!root.isDirectory) return

        val projects = root.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedBy { it.name }
            .orEmpty()

        for (projectDir in projects) {
            val particleDirectory = File(projectDir, "particles")
            if (!particleDirectory.isDirectory) continue

            val files = particleDirectory.walkTopDown()
                .filter {
                    it.isFile &&
                            it.name.endsWith(".particle.json", ignoreCase = true)
                }
                .sortedBy { it.absolutePath }
                .toList()

            for (file in files) {
                val text = runCatching { file.readText() }
                    .getOrElse {
                        ScriptFXLog.warn(
                            "Particle read failed: ${file.path}: ${it.message}"
                        )
                        continue
                    }

                val effect = ParticleEffect.parse(text)

                if (effect == null) {
                    ScriptFXLog.warn(
                        "Particle parse failed: ${file.path}"
                    )
                    continue
                }

                val key = ParticleRegistryKey(
                    projectName = projectDir.name,
                    identifier = effect.identifier
                )

                val entry = Entry(
                    effect = effect,
                    file = file,
                    project = projectDir.name
                )

                val previous = byProjectAndIdentifier.putIfAbsent(
                    key,
                    entry
                )

                if (previous != null) {
                    ScriptFXLog.warn(
                        "Duplicate particle identifier " +
                                "'${effect.identifier}' in project " +
                                "'${projectDir.name}': ${file.path}"
                    )
                    continue
                }

                ScriptFXLog.info(
                    "Particle loaded: ${projectDir.name}/${effect.identifier}"
                )
            }
        }

        ScriptFXLog.info(
            "ParticleRegistry: loaded ${byProjectAndIdentifier.size} effect(s)"
        )
    }

    fun get(
        projectName: String,
        id: String
    ): ParticleEffect? =
        getEntry(projectName, id)?.effect

    /**
     * Совместимый поиск без проекта.
     * При нескольких совпадениях возвращает null.
     */
    fun get(id: String): ParticleEffect? =
        getEntry(id)?.effect

    fun getEntry(
        projectName: String,
        id: String
    ): Entry? =
        resolveParticleEntry(
            entries = byProjectAndIdentifier.values,
            projectName = projectName,
            id = id
        )

    /**
     * Поиск разрешён только при уникальном совпадении
     * среди всех загруженных проектов.
     */
    fun getEntry(id: String): Entry? =
        resolveParticleEntry(
            entries = byProjectAndIdentifier.values,
            projectName = null,
            id = id
        )

    fun list(): List<ParticleEffect> =
        byProjectAndIdentifier.values
            .sortedWith(
                compareBy<ParticleRegistry.Entry> { it.project }
                    .thenBy { it.effect.identifier }
            )
            .map { it.effect }

    fun listEntries(): List<Entry> =
        byProjectAndIdentifier.values
            .sortedWith(
                compareBy<Entry> { it.project }
                    .thenBy { it.effect.identifier }
            )

    fun listProjects(): List<String> =
        projectsRoot()
            .listFiles()
            ?.filter { it.isDirectory }
            ?.map { it.name }
            ?.sorted()
            .orEmpty()

    enum class CreateType {
        BURST,
        STEADY
    }

    /**
     * Создаёт минимальный Snowstorm .particle.json.
     *
     * Один и тот же identifier разрешён в разных проектах.
     */
    fun create(
        project: String,
        shortName: String,
        type: CreateType = CreateType.BURST
    ): String? {
        if (project.isBlank()) return null

        val clean = shortName.trim()
            .replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
            .ifBlank { return null }

        val projectDir = File(projectsRoot(), project)
        val directory = File(projectDir, "particles")

        if (!directory.exists() && !directory.mkdirs()) {
            ScriptFXLog.warn(
                "Particle directory creation failed: ${directory.path}"
            )
            return null
        }

        val file = File(directory, "$clean.particle.json")

        if (file.exists()) {
            ScriptFXLog.warn(
                "Particle file already exists: ${file.path}"
            )
            return null
        }

        val identifier = "scriptfx:$clean"

        return runCatching {
            file.writeText(templateJson(identifier, type))
            reload()
            identifier
        }.getOrElse {
            ScriptFXLog.warn(
                "Particle creation failed: ${file.path}: ${it.message}"
            )
            null
        }
    }

    fun delete(
        projectName: String,
        identifier: String
    ): Boolean {
        val entry = getEntry(projectName, identifier) ?: return false

        val deleted = runCatching {
            entry.file.delete()
        }.getOrDefault(false)

        if (deleted) {
            reload()
        }

        return deleted
    }

    /**
     * Совместимое удаление без проекта.
     * При неоднозначном ID ничего не удаляет.
     */
    fun delete(identifier: String): Boolean {
        val entry = getEntry(identifier) ?: return false
        return delete(entry.project, entry.effect.identifier)
    }

    private fun templateJson(
        identifier: String,
        type: CreateType
    ): String {
        val rateBlock = when (type) {
            CreateType.BURST -> """
                "minecraft:emitter_rate_instant": {
                  "particle_count": 40
                },
                "minecraft:emitter_lifetime_once": {
                  "active_time": 1
                }
            """.trimIndent()

            CreateType.STEADY -> """
                "minecraft:emitter_rate_steady": {
                  "spawn_rate": 20,
                  "max_particles": 200
                },
                "minecraft:emitter_lifetime_looping": {
                  "active_time": 3
                }
            """.trimIndent()
        }

        return """
        {
          "format_version": "1.10.0",
          "particle_effect": {
            "description": {
              "identifier": "$identifier",
              "basic_render_parameters": {
                "material": "particles_alpha",
                "texture": "minecraft:textures/particle/particles"
              }
            },
            "components": {
              $rateBlock,
              "minecraft:emitter_shape_point": {
                "offset": [0, 0, 0]
              },
              "minecraft:particle_lifetime_expression": {
                "max_lifetime": 1.2
              },
              "minecraft:particle_initial_speed": 1.5,
              "minecraft:particle_motion_dynamic": {
                "linear_acceleration": [0, 1.5, 0]
              },
              "minecraft:particle_appearance_billboard": {
                "size": [0.25, 0.25],
                "facing_camera_mode": "rotate_xyz",
                "uv": {
                  "texture_width": 128,
                  "texture_height": 128,
                  "uv": [0, 0],
                  "uv_size": [8, 8]
                }
              },
              "minecraft:particle_appearance_tinting": {
                "color": [0.7, 0.3, 1.0, 1.0]
              }
            }
          }
        }
        """.trimIndent()
    }
}

/**
 * Чистая функция разрешения эффекта.
 *
 * Поддерживает полный identifier и короткое имя после ':'.
 * Если совпадений больше одного, не выбирает произвольный эффект.
 */
internal fun resolveParticleEntry(
    entries: Collection<ParticleRegistry.Entry>,
    projectName: String?,
    id: String
): ParticleRegistry.Entry? {
    val normalizedId = id
        .removeSurrounding("\"")
        .trim()

    if (normalizedId.isEmpty()) return null

    val project = projectName
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    val matches = entries.filter { entry ->
        val sameProject =
            project == null || entry.project == project

        val fullIdentifier =
            entry.effect.identifier == normalizedId

        val shortIdentifier =
            entry.effect.identifier.substringAfter(
                ':',
                entry.effect.identifier
            ) == normalizedId

        sameProject && (fullIdentifier || shortIdentifier)
    }

    return matches.singleOrNull()
}
