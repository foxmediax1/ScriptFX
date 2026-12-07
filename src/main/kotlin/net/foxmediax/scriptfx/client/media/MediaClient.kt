
package net.foxmediax.scriptfx.client.media

import net.foxmediax.scriptfx.media.MediaPlaybackKey
import net.foxmediax.scriptfx.media.MediaRegistry
import net.foxmediax.scriptfx.media.resolveMediaPlaybackKey
import net.foxmediax.scriptfx.network.MediaPayload
import net.foxmediax.scriptfx.scriptengine.ScriptFXLog
import net.minecraft.client.Minecraft
import net.minecraft.client.OptionInstance
import net.minecraft.sounds.SoundSource
import java.io.File

object MediaClient {

    /**
     * Ключ активного звука — проект + ID.
     *
     * Поэтому market/click и arena/click
     * могут воспроизводиться независимо.
     */
    private val sounds =
        linkedMapOf<MediaPlaybackKey, FileSoundInstance>()

    @Volatile
    private var soundsPaused = false

    private var savedVolumes: Map<SoundSource, Double>? = null
    private var videoMuteActive = false

    fun handle(payload: MediaPayload) {
        when (payload.action) {
            MediaPayload.SOUND_PLAY ->
                playSound(payload)

            MediaPayload.SOUND_STOP ->
                stopSound(payload.id, payload.projectName)

            MediaPayload.SOUND_STOP_ALL ->
                stopAllSounds(payload.projectName)

            MediaPayload.VIDEO_PLAY -> {
                if (!payload.preview) {
                    beginVideoMute()
                }

                VideoPlayer.play(payload)
            }

            MediaPayload.VIDEO_STOP -> {
                VideoPlayer.stop(
                    id = payload.id,
                    projectName = payload.projectName
                )

                if (!VideoPlayer.hasActive()) {
                    endVideoMute()
                }
            }

            MediaPayload.VIDEO_STOP_ALL -> {
                VideoPlayer.stopAll(payload.projectName)

                if (!VideoPlayer.hasActive()) {
                    endVideoMute()
                }
            }
        }
    }

    private fun playSound(payload: MediaPayload) {
        val project = payload.projectName
            .trim()
            .takeIf { it.isNotEmpty() }

        val entry = if (project != null) {
            MediaRegistry.sound(project, payload.id)
        } else {
            MediaRegistry.sound(payload.id)
        }

        if (entry == null) {
            ScriptFXLog.warn(
                "MediaClient: sound '${payload.projectName}/${payload.id}' " +
                        "not found or ambiguous"
            )
            return
        }

        playFile(
            key = entry.id,
            file = entry.file,
            volume = payload.volume,
            pitch = payload.pitch,
            loop = payload.loop,
            projectName = entry.project
        )
    }

    /**
     * @param startOffsetMs позиция старта в миллисекундах
     * @param projectName проект, которому принадлежит звук
     */
    fun playFile(
        key: String,
        file: File,
        volume: Float = 1f,
        pitch: Float = 1f,
        loop: Boolean = false,
        videoSlider: Boolean = false,
        startOffsetMs: Long = 0L,
        projectName: String = ""
    ) {
        val cleanKey = key.trim()
        val cleanProject = projectName.trim()

        if (cleanKey.isEmpty()) {
            return
        }

        if (!file.isFile || file.length() <= 0L) {
            ScriptFXLog.warn(
                "MediaClient: playFile missing/empty ${file.path}"
            )
            return
        }

        val soundKey = MediaPlaybackKey(
            projectName = cleanProject,
            mediaId = cleanKey
        )

        sounds.remove(soundKey)?.let(::stopInstance)

        val instance = FileSoundInstance(
            file = file,
            volume = volume,
            pitch = pitch,
            shouldLoop = loop,
            useVideoSlider = videoSlider,
            startOffsetMs = startOffsetMs.coerceAtLeast(0L)
        )

        sounds[soundKey] = instance

        if (soundsPaused) {
            runCatching {
                instance.setPaused(true)
            }
        }

        val minecraft = Minecraft.getInstance()

        val play = Runnable {
            try {
                minecraft.soundManager.play(instance)

                ScriptFXLog.info(
                    "MediaClient: playFile " +
                            "key=${soundKey.projectName}/${soundKey.mediaId} " +
                            "videoSlider=$videoSlider " +
                            "offsetMs=$startOffsetMs " +
                            "size=${file.length()}"
                )
            } catch (error: Throwable) {
                ScriptFXLog.warn(
                    "MediaClient: play failed: ${error.message}"
                )
            }
        }

        if (try {
                minecraft.isSameThread
            } catch (_: Throwable) {
                true
            }
        ) {
            play.run()
        } else {
            minecraft.execute(play)
        }
    }

    fun applyVideoVolumeToPlaying() {
        sounds.values.distinct().forEach {
            runCatching {
                it.refreshFromConfig()
            }
        }
    }

    fun pauseSounds() {
        soundsPaused = true

        sounds.values.distinct().forEach {
            runCatching {
                it.setPaused(true)
            }
        }
    }

    fun resumeSounds() {
        soundsPaused = false

        sounds.values.distinct().forEach {
            runCatching {
                it.setPaused(false)
            }
        }
    }

    /**
     * Останавливает звук в указанном проекте.
     *
     * Если проект не задан, разрешение возможно только
     * при однозначном совпадении активного звука.
     */
    fun stopSound(
        id: String,
        projectName: String = ""
    ) {
        val soundKey = resolveSoundKey(id, projectName) ?: return
        val instance = sounds.remove(soundKey) ?: return

        stopInstance(instance)
    }

    private fun resolveSoundKey(
        id: String,
        projectName: String
    ): MediaPlaybackKey? {
        val normalizedId = id
            .removeSurrounding("\"")
            .trim()

        if (normalizedId.isEmpty()) {
            return null
        }

        val project = projectName
            .trim()
            .takeIf { it.isNotEmpty() }

        if (project != null) {
            return MediaPlaybackKey(
                projectName = project,
                mediaId = normalizedId
            ).takeIf { it in sounds }
        }

        // Совместимость с локальными звуками без проекта.
        val unscopedKey = MediaPlaybackKey(
            projectName = "",
            mediaId = normalizedId
        )

        if (unscopedKey in sounds) {
            return unscopedKey
        }

        return resolveMediaPlaybackKey(
            keys = sounds.keys,
            projectName = null,
            id = normalizedId
        )
    }

    private fun stopInstance(instance: FileSoundInstance) {
        try {
            Minecraft.getInstance()
                .soundManager
                .stop(instance)
        } catch (_: Throwable) {
        }
    }

    /**
     * Пустой projectName означает глобальную остановку.
     */
    private fun stopAllSounds(projectName: String = "") {
        val project = projectName
            .trim()
            .takeIf { it.isNotEmpty() }

        val targets = sounds.entries
            .filter { (key, _) ->
                project == null || key.projectName == project
            }
            .map { it.key to it.value }

        if (targets.isEmpty()) {
            return
        }

        targets.forEach { (key, instance) ->
            sounds.remove(key)
            stopInstance(instance)
        }
    }

    fun beginVideoMute() {
        if (videoMuteActive) return

        val options = Minecraft.getInstance().options
        val volumes = HashMap<SoundSource, Double>()

        for (source in SoundSource.entries) {
            if (source == SoundSource.MASTER) continue

            val option = soundOption(options, source) ?: continue

            volumes[source] = option.get()
            option.set(0.0)
        }

        savedVolumes = volumes
        videoMuteActive = true

        ScriptFXLog.info("MediaClient: video mute ON")
    }

    fun endVideoMute() {
        if (!videoMuteActive) return

        val options = Minecraft.getInstance().options

        savedVolumes?.forEach { (source, value) ->
            soundOption(options, source)?.set(value)
        }

        savedVolumes = null
        videoMuteActive = false

        ScriptFXLog.info("MediaClient: video mute OFF")
    }

    @Suppress("UNCHECKED_CAST")
    private fun soundOption(
        options: Any,
        source: SoundSource
    ): OptionInstance<Double>? {
        return try {
            val method = options.javaClass.methods.firstOrNull {
                it.name == "getSoundSourceOption" &&
                        it.parameterCount == 1 &&
                        it.parameterTypes[0].isAssignableFrom(
                            SoundSource::class.java
                        )
            }

            if (method != null) {
                method.isAccessible = true

                return method.invoke(
                    options,
                    source
                ) as? OptionInstance<Double>
            }

            null
        } catch (_: Throwable) {
            null
        }
    }

    fun setVolume(
        key: String,
        volume: Float,
        projectName: String = ""
    ) {
        val soundKey = resolveSoundKey(key, projectName)

        val instance = soundKey?.let(sounds::get) ?: run {
            ScriptFXLog.warn(
                "MediaClient.setVolume: sound '$key' not found or ambiguous"
            )
            return
        }

        val safeVolume = volume.coerceIn(0f, 1f)

        try {
            instance.setExternalVolume(safeVolume)

            ScriptFXLog.info(
                "MediaClient: setVolume " +
                        "key=${soundKey.projectName}/${soundKey.mediaId} " +
                        "vol=$safeVolume"
            )
        } catch (error: Throwable) {
            ScriptFXLog.warn(
                "MediaClient: setVolume failed: ${error.message}"
            )
        }
    }

    fun pauseSound(
        key: String,
        projectName: String = ""
    ) {
        val soundKey = resolveSoundKey(key, projectName)

        val instance = soundKey?.let(sounds::get) ?: run {
            ScriptFXLog.warn(
                "MediaClient.pauseSound: sound '$key' not found or ambiguous"
            )
            return
        }

        try {
            instance.setPaused(true)

            ScriptFXLog.info(
                "MediaClient: pauseSound " +
                        "${soundKey.projectName}/${soundKey.mediaId}"
            )
        } catch (error: Throwable) {
            ScriptFXLog.warn(
                "MediaClient.pauseSound failed: ${error.message}"
            )
        }
    }

    fun resumeSound(
        key: String,
        volume: Float = 1f,
        projectName: String = ""
    ) {
        val soundKey = resolveSoundKey(key, projectName)

        val instance = soundKey?.let(sounds::get) ?: run {
            ScriptFXLog.warn(
                "MediaClient.resumeSound: sound '$key' not found or ambiguous"
            )
            return
        }

        try {
            instance.setPaused(false)
            instance.setExternalVolume(
                volume.coerceIn(0f, 1f)
            )

            ScriptFXLog.info(
                "MediaClient: resumeSound " +
                        "${soundKey.projectName}/${soundKey.mediaId} " +
                        "vol=$volume"
            )
        } catch (error: Throwable) {
            ScriptFXLog.warn(
                "MediaClient.resumeSound failed: ${error.message}"
            )
        }
    }

    fun isSoundPaused(
        key: String,
        projectName: String = ""
    ): Boolean {
        val soundKey = resolveSoundKey(key, projectName)
            ?: return false

        val instance = sounds[soundKey] ?: return false

        return try {
            instance.isPaused()
        } catch (_: Throwable) {
            false
        }
    }

    fun clear() {
        stopAllSounds()
        soundsPaused = false

        VideoPlayer.stopAll()
        endVideoMute()
    }
}
