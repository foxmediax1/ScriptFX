package net.foxmediax.scriptfx.client

import com.geckolib.model.GeoModel
import com.geckolib.renderer.GeoEntityRenderer
import com.geckolib.renderer.base.GeoRenderState
import net.foxmediax.scriptfx.npc.NpcCustoms
import net.foxmediax.scriptfx.npc.NpcRegistry
import net.foxmediax.scriptfx.npc.ScriptNpcEntity
import net.foxmediax.scriptfx.scriptengine.ScriptFXLog
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.resources.Identifier

object CurrentNpcResources {

    const val DEFAULT_MODEL = "scriptfx:female_models"
    const val DEFAULT_ANIMATION = "scriptfx:female_models"

    const val DEFAULT_TEXTURE =
        "scriptfx:textures/npc/temple_female_skin.png"

    @JvmField
    var model: String = DEFAULT_MODEL

    @JvmField
    var texture: String = DEFAULT_TEXTURE

    @JvmField
    var animation: String = DEFAULT_ANIMATION

    fun normalizeModelOrAnim(
        raw: String,
        fallback: String
    ): String {
        if (raw.isBlank()) {
            return fallback
        }

        if (NpcCustoms.isCustoms(raw)) {
            return raw
        }

        val namespace: String
        val body: String

        if (':' in raw) {
            val parts = raw.split(':', limit = 2)
            namespace = parts[0]
            body = parts[1]
        } else {
            namespace = "scriptfx"
            body = raw
        }

        var path = body
            .removePrefix("geckolib/")
            .removePrefix("models/")
            .removePrefix("animations/")
            .removeSuffix(".json")
            .removeSuffix(".geo")
            .removeSuffix(".animation")

        path = path
            .removeSuffix(".animation")
            .removeSuffix(".geo")

        path = NpcCustoms.sanitizePath(path)

        if (path.isBlank()) {
            return fallback
        }

        val safeNamespace = namespace
            .lowercase()
            .replace(Regex("[^a-z0-9_]"), "_")

        return "$safeNamespace:$path"
    }

    fun apply(entity: ScriptNpcEntity) {
        entity.syncPathsFromData()

        /*
         * Новые NPC получают projectName при создании.
         * Старые сохранённые NPC без этого поля используют
         * прежний поиск по npcId.
         */
        val project = entity.projectName
            .takeIf { it.isNotBlank() }
            ?: NpcRegistry.findById(entity.npcId)?.first

        val modelRaw = entity.modelPath
        val animationRaw = entity.animationPath
        val textureRaw = entity.texturePath

        if (
            project != null &&
            NpcCustoms.isCustoms(modelRaw)
        ) {
            val handle = LocalNpcAssets.ensure(
                project = project,
                npcId = entity.npcId,
                modelPath = modelRaw,
                animPath = animationRaw.ifBlank { modelRaw },
                texPath = textureRaw.ifBlank { modelRaw }
            )

            if (handle != null) {
                model = handle.modelId.toString()
                animation = handle.animId.toString()
                texture = handle.textureId.toString()
                return
            }

            ScriptFXLog.warn(
                "customs load failed: npc=${entity.npcId}, " +
                        "project=$project, model=$modelRaw"
            )

            model = DEFAULT_MODEL
            animation = DEFAULT_ANIMATION
            texture = DEFAULT_TEXTURE
            return
        }

        model = normalizeModelOrAnim(
            modelRaw,
            DEFAULT_MODEL
        )

        animation = normalizeModelOrAnim(
            animationRaw,
            DEFAULT_ANIMATION
        )

        texture = when {
            NpcCustoms.isCustoms(textureRaw) && project != null -> {
                LocalNpcAssets.ensure(
                    project = project,
                    npcId = entity.npcId,
                    modelPath = modelRaw.ifBlank { textureRaw },
                    animPath = animationRaw.ifBlank { textureRaw },
                    texPath = textureRaw
                )?.textureId?.toString() ?: DEFAULT_TEXTURE
            }

            NpcCustoms.isCustoms(textureRaw) -> {
                DEFAULT_TEXTURE
            }

            textureRaw.isNotBlank() -> {
                try {
                    Identifier.parse(textureRaw).toString()
                } catch (_: Exception) {
                    DEFAULT_TEXTURE
                }
            }

            else -> DEFAULT_TEXTURE
        }
    }
}

class ScriptNpcModel : GeoModel<ScriptNpcEntity>() {

    override fun getModelResource(
        renderState: GeoRenderState
    ): Identifier {
        return safeId(
            CurrentNpcResources.model,
            CurrentNpcResources.DEFAULT_MODEL
        )
    }

    override fun getTextureResource(
        renderState: GeoRenderState
    ): Identifier {
        return safeId(
            CurrentNpcResources.texture,
            CurrentNpcResources.DEFAULT_TEXTURE
        )
    }

    override fun getAnimationResource(
        animatable: ScriptNpcEntity
    ): Identifier {
        return safeId(
            CurrentNpcResources.animation,
            CurrentNpcResources.DEFAULT_ANIMATION
        )
    }

    private fun safeId(
        raw: String,
        fallback: String
    ): Identifier {
        return try {
            Identifier.parse(raw)
        } catch (_: Exception) {
            Identifier.parse(fallback)
        }
    }
}

class ScriptNpcRenderer(
    ctx: EntityRendererProvider.Context
) : GeoEntityRenderer<ScriptNpcEntity, LivingEntityRenderState>(
    ctx,
    ScriptNpcModel()
) {

    override fun extractRenderState(
        entity: ScriptNpcEntity,
        state: LivingEntityRenderState,
        partialTick: Float
    ) {
        CurrentNpcResources.apply(entity)
        super.extractRenderState(
            entity,
            state,
            partialTick
        )
    }
}