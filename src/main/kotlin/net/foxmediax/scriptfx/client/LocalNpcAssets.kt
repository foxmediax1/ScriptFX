package net.foxmediax.scriptfx.client

import com.mojang.blaze3d.platform.NativeImage
import net.fabricmc.loader.api.FabricLoader
import net.foxmediax.scriptfx.npc.NpcCustoms
import net.foxmediax.scriptfx.npc.NpcRegistry
import net.foxmediax.scriptfx.scriptengine.ScriptFXLog
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

object LocalNpcAssets {

    data class Handle(
        val modelId: Identifier,
        val animId: Identifier,
        val textureId: Identifier
    )

    private data class CachedHandle(
        val handle: Handle,
        val revision: NpcAssetSourceRevision
    )

    private val handles = ConcurrentHashMap<String, CachedHandle>()

    private val resourcePackDir: Path by lazy {
        FabricLoader.getInstance()
            .gameDir
            .resolve("resourcepacks/scriptfx_customs")
    }

    private val assetsDir: Path by lazy {
        resourcePackDir.resolve("assets/customs")
    }

    private const val PACK_FOLDER_NAME = "scriptfx_customs"

    private const val DEFAULT_TEXTURE =
        "scriptfx:textures/npc/temple_female_skin.png"

    /**
     * Загружает ресурсы кастомного NPC.
     *
     * Повторно использует кэш только тогда, когда:
     * - исходная модель не изменилась;
     * - анимация не изменилась;
     * - текстура не изменилась;
     * - файлы resource pack по-прежнему существуют.
     *
     * При повторном экспорте из Studio обновлённые файлы
     * будут скопированы и resource pack будет перезагружен.
     */
    @Synchronized
    fun ensure(
        project: String,
        npcId: String,
        modelPath: String,
        animPath: String,
        texPath: String
    ): Handle? {
        val name = NpcCustoms.sanitizePath(
            NpcCustoms.strip(modelPath)
        )

        if (name.isBlank()) {
            return null
        }

        val key = buildString {
            append(NpcCustoms.sanitizePath(project))
            append("/")
            append(NpcCustoms.sanitizePath(npcId))
            append("/")
            append(name)
        }

        val modelFile = NpcCustoms.modelFile(
            project,
            npcId,
            modelPath
        )

        if (modelFile == null) {
            ScriptFXLog.warn(
                "LocalNpcAssets: model file not found for $key"
            )
            handles.remove(key)
            return null
        }

        val animationFile = NpcCustoms.animFile(
            project,
            npcId,
            animPath.ifBlank { modelPath }
        )?.takeIf {
            it.isFile
        }

        val textureFile = NpcCustoms.textureFile(
            project,
            npcId,
            texPath.ifBlank { modelPath }
        )?.takeIf {
            it.isFile
        }

        val sourceRevision = try {
            NpcAssetSourceRevision.capture(
                modelFile = modelFile,
                animationFile = animationFile,
                textureFile = textureFile
            )
        } catch (error: Exception) {
            ScriptFXLog.warn(
                "LocalNpcAssets: invalid source file for $key: " +
                        error.message
            )
            handles.remove(key)
            return null
        }

        val modelsDir = assetsDir.resolve("geckolib/models")
        val animationsDir = assetsDir.resolve("geckolib/animations")
        val texturesDir = assetsDir.resolve("textures")

        val destinationGeo = modelsDir.resolve(
            "$name.geo.json"
        )

        val destinationAnimation = animationsDir.resolve(
            "$name.animation.json"
        )

        val destinationTexture = texturesDir.resolve(
            "$name.png"
        )

        val cached = handles[key]

        if (
            cached != null &&
            cached.revision == sourceRevision &&
            destinationFilesMatch(
                modelFile = modelFile,
                animationFile = animationFile,
                textureFile = textureFile,
                destinationGeo = destinationGeo,
                destinationAnimation = destinationAnimation,
                destinationTexture = destinationTexture
            )
        ) {
            return cached.handle
        }

        ScriptFXLog.info(
            "LocalNpcAssets: synchronizing resources for $key"
        )

        return try {
            Files.createDirectories(modelsDir)
            Files.createDirectories(animationsDir)
            Files.createDirectories(texturesDir)

            writePackMcmeta()

            /*
             * Основная геометрия обязательна.
             */
            copyReplacing(
                source = modelFile.toPath(),
                target = destinationGeo
            )

            /*
             * Если анимация исчезла из проекта, удаляем
             * старый файл из resource pack.
             */
            syncOptionalFile(
                source = animationFile,
                destination = destinationAnimation
            )

            /*
             * Аналогично синхронизируем текстуру.
             */
            syncOptionalFile(
                source = textureFile,
                destination = destinationTexture
            )

            /*
             * Убеждаемся, что файлы не изменились
             * прямо во время синхронизации.
             *
             * Если Studio выполняла параллельный экспорт,
             * текущая операция не фиксирует старую ревизию.
             * Следующий вызов ensure повторит синхронизацию.
             */
            val revisionAfterCopy = NpcAssetSourceRevision.capture(
                modelFile = modelFile,
                animationFile = animationFile,
                textureFile = textureFile
            )

            if (revisionAfterCopy != sourceRevision) {
                throw IOException(
                    "NPC-ресурсы изменились во время синхронизации."
                )
            }

            val modelId = Identifier.fromNamespaceAndPath(
                "customs",
                name
            )

            val animId = Identifier.fromNamespaceAndPath(
                "customs",
                name
            )

            val textureId = if (textureFile != null) {
                registerDynamicTexture(
                    key = key,
                    file = textureFile
                ) ?: Identifier.parse(DEFAULT_TEXTURE)
            } else {
                Identifier.parse(DEFAULT_TEXTURE)
            }

            val handle = Handle(
                modelId = modelId,
                animId = animId,
                textureId = textureId
            )

            /*
             * Регистрируем кэш только после успешной
             * синхронизации файлов.
             */
            handles[key] = CachedHandle(
                handle = handle,
                revision = revisionAfterCopy
            )

            /*
             * Геометрия и анимация читаются через resource pack.
             * Перезагрузка необходима после обновления файлов.
             */
            tryEnableResourcePack(
                forceReload = true
            )

            ScriptFXLog.info(
                "LocalNpcAssets: synchronized $key " +
                        "model=$modelId " +
                        "animation=$animId " +
                        "texture=$textureId"
            )

            handle
        } catch (error: Exception) {
            handles.remove(key)

            ScriptFXLog.warn(
                "LocalNpcAssets: synchronization failed for $key: " +
                        error.message
            )

            error.printStackTrace()
            null
        }
    }

    /**
     * Проверяет, что целевые файлы соответствуют
     * наличию исходных ресурсов.
     *
     * Для кэширования дополнительно сравниваются ревизии
     * исходных файлов, поэтому совпадения только по размеру
     * недостаточно для признания кэша актуальным.
     */
    private fun destinationFilesMatch(
        modelFile: File,
        animationFile: File?,
        textureFile: File?,
        destinationGeo: Path,
        destinationAnimation: Path,
        destinationTexture: Path
    ): Boolean {
        return destinationMatches(
            source = modelFile,
            target = destinationGeo
        ) &&
                destinationMatches(
                    source = animationFile,
                    target = destinationAnimation
                ) &&
                destinationMatches(
                    source = textureFile,
                    target = destinationTexture
                )
    }

    private fun destinationMatches(
        source: File?,
        target: Path
    ): Boolean {
        if (source == null) {
            return !Files.exists(
                target,
                LinkOption.NOFOLLOW_LINKS
            )
        }

        if (
            !Files.isRegularFile(
                target,
                LinkOption.NOFOLLOW_LINKS
            )
        ) {
            return false
        }

        return try {
            Files.size(target) == source.length()
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Синхронизирует необязательный файл.
     *
     * null означает, что исходный ресурс удалён
     * или не был подключён.
     */
    private fun syncOptionalFile(
        source: File?,
        destination: Path
    ) {
        if (source == null) {
            Files.deleteIfExists(destination)
            return
        }

        copyReplacing(
            source = source.toPath(),
            target = destination
        )
    }

    /**
     * Безопасная замена файла.
     *
     * Сначала файл полностью записывается во временное
     * расположение, после чего атомарно перемещается.
     */
    private fun copyReplacing(
        source: Path,
        target: Path
    ) {
        val parent = target.parent
            ?: throw IOException(
                "У целевого файла отсутствует родительская папка."
            )

        Files.createDirectories(parent)

        val temporary = parent.resolve(
            ".${target.fileName}.scriptfx-${UUID.randomUUID()}.tmp"
        )

        try {
            Files.copy(
                source,
                temporary,
                StandardCopyOption.REPLACE_EXISTING
            )

            try {
                Files.move(
                    temporary,
                    target,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(
                    temporary,
                    target,
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun writePackMcmeta() {
        Files.createDirectories(resourcePackDir)

        val packMcmeta = resourcePackDir.resolve(
            "pack.mcmeta"
        )

        Files.writeString(
            packMcmeta,
            """
            {
              "pack": {
                "description": "ScriptFX Custom NPC Assets",
                "pack_format": 48
              }
            }
            """.trimIndent()
        )
    }

    /**
     * Включает folder-pack resourcepacks/scriptfx_customs.
     */
    fun tryEnableResourcePack(
        forceReload: Boolean = false
    ) {
        val mc = Minecraft.getInstance() ?: return

        try {
            writePackMcmeta()

            val repo = mc.resourcePackRepository
            repo.reload()

            val pack = repo.availablePacks.firstOrNull { candidate ->
                val id = candidate.id

                id == "file/$PACK_FOLDER_NAME" ||
                        id.endsWith(PACK_FOLDER_NAME) ||
                        id.contains(PACK_FOLDER_NAME)
            }

            if (pack == null) {
                ScriptFXLog.warn(
                    "LocalNpcAssets: pack '$PACK_FOLDER_NAME' not found " +
                            "(dir=${resourcePackDir.toAbsolutePath()})"
                )
                return
            }

            val selected = repo.selectedIds.toMutableList()
            val alreadyEnabled = selected.contains(pack.id)

            if (!alreadyEnabled) {
                selected.add(pack.id)
                repo.setSelected(selected)

                ScriptFXLog.info(
                    "LocalNpcAssets: enabled pack ${pack.id}"
                )

                mc.options.updateResourcePacks(repo)
            } else if (forceReload) {
                ScriptFXLog.info(
                    "LocalNpcAssets: reloading pack ${pack.id}"
                )

                mc.reloadResourcePacks()
            }
        } catch (error: Exception) {
            ScriptFXLog.warn(
                "LocalNpcAssets.tryEnableResourcePack: " +
                        error.message
            )

            error.printStackTrace()
        }
    }

    private fun registerDynamicTexture(
        key: String,
        file: File
    ): Identifier? {
        return try {
            val mc = Minecraft.getInstance() ?: return null

            val safe = key.lowercase()
                .replace(Regex("[^a-z0-9_/.-]"), "_")

            val id = Identifier.fromNamespaceAndPath(
                "scriptfx",
                "dyn_npc/$safe"
            )

            file.inputStream().use { input ->
                val image = NativeImage.read(input)

                mc.textureManager.register(
                    id,
                    DynamicTexture(
                        { safe },
                        image
                    )
                )
            }

            ScriptFXLog.info(
                "LocalNpcAssets: dynamic texture registered: $id"
            )

            id
        } catch (error: Exception) {
            ScriptFXLog.warn(
                "LocalNpcAssets dynamic texture failed: " +
                        error.message
            )

            null
        }
    }

    @Synchronized
    fun clear() {
        handles.clear()
    }
}