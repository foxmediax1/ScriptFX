package net.foxmediax.scriptfx.server

import net.foxmediax.scriptfx.scriptengine.ScriptFXLog
import java.io.IOException
import java.nio.file.FileSystems
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchEvent
import java.nio.file.WatchKey
import java.nio.file.WatchService
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Отслеживает изменения экспортированных проектов ScriptFX.
 *
 * Поддерживаемые runtime-файлы:
 * - .sfxs — сценарии;
 * - .fxnpc — определения NPC;
 * - .fxquest — определения квестов;
 * - .fxgraph — графы;
 * - .json — HUD, триггеры и частицы;
 * - .ogg — аудио;
 * - .mp4 — видео.
 *
 * Несколько событий экспорта объединяются в один callback.
 * WatchService работает в отдельном daemon-потоке.
 */
class ProjectFilesWatcher private constructor(
    private val watchService: WatchService,
    private val onChange: () -> Unit
) : AutoCloseable {

    private val closed = AtomicBoolean(false)

    private val watchKeys = ConcurrentHashMap<WatchKey, Path>()
    private val watchedDirectories = ConcurrentHashMap.newKeySet<Path>()

    private val thread = Thread(
        { watchLoop() },
        THREAD_NAME
    ).apply {
        isDaemon = true
    }

    private fun registerTree(root: Path) {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            return
        }

        if (Files.isSymbolicLink(root)) {
            throw IOException(
                "Нельзя отслеживать папку через символическую ссылку: $root"
            )
        }

        Files.walkFileTree(
            root,
            object : SimpleFileVisitor<Path>() {

                override fun preVisitDirectory(
                    directory: Path,
                    attributes: BasicFileAttributes
                ): FileVisitResult {
                    if (Files.isSymbolicLink(directory)) {
                        return FileVisitResult.SKIP_SUBTREE
                    }

                    try {
                        registerDirectory(directory)
                    } catch (error: IOException) {
                        ScriptFXLog.warn(
                            "Не удалось отслеживать папку '$directory': " +
                                    (error.message ?: "ошибка ввода-вывода")
                        )
                        return FileVisitResult.SKIP_SUBTREE
                    }

                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(
                    file: Path,
                    error: IOException
                ): FileVisitResult {
                    ScriptFXLog.warn(
                        "Не удалось просмотреть '$file': " +
                                (error.message ?: "ошибка доступа")
                    )
                    return FileVisitResult.CONTINUE
                }
            }
        )
    }

    private fun registerDirectory(directory: Path) {
        val normalized = directory.toAbsolutePath().normalize()

        if (!watchedDirectories.add(normalized)) {
            return
        }

        try {
            val key = normalized.register(
                watchService,
                StandardWatchEventKinds.ENTRY_CREATE,
                StandardWatchEventKinds.ENTRY_MODIFY,
                StandardWatchEventKinds.ENTRY_DELETE
            )

            watchKeys[key] = normalized
        } catch (error: IOException) {
            watchedDirectories.remove(normalized)
            throw error
        } catch (error: RuntimeException) {
            watchedDirectories.remove(normalized)
            throw error
        }
    }

    /**
     * Удаляет наблюдение за каталогом и всеми его вложенными каталогами.
     *
     * Вызывается после получения ENTRY_DELETE для каталога.
     */
    private fun unregisterTree(root: Path) {
        val normalizedRoot = root.toAbsolutePath().normalize()

        for ((key, directory) in watchKeys.entries.toList()) {
            if (
                directory == normalizedRoot ||
                directory.startsWith(normalizedRoot)
            ) {
                key.cancel()
                watchKeys.remove(key)
            }
        }

        val staleDirectories = watchedDirectories.filter {
            it == normalizedRoot ||
                    it.startsWith(normalizedRoot)
        }

        staleDirectories.forEach {
            watchedDirectories.remove(it)
        }
    }

    private fun watchLoop() {
        var lastRelevantChangeAt = 0L

        while (!closed.get()) {
            try {
                val key = watchService.poll(
                    POLL_INTERVAL_MS,
                    TimeUnit.MILLISECONDS
                )

                if (key != null) {
                    val directory = watchKeys[key]

                    if (directory != null) {
                        for (event in key.pollEvents()) {
                            val kind = event.kind()

                            if (kind == StandardWatchEventKinds.OVERFLOW) {
                                lastRelevantChangeAt = System.nanoTime()
                                continue
                            }

                            val relativePath = event.context() as? Path
                                ?: continue

                            val changedPath = directory
                                .resolve(relativePath)
                                .normalize()

                            val normalizedChangedPath =
                                changedPath.toAbsolutePath().normalize()

                            /*
                             * Определяем тип события.
                             *
                             * При создании проверяем файловую систему.
                             * При удалении используем ранее зарегистрированные
                             * каталоги, поскольку удалённый путь уже недоступен.
                             */
                            val isDirectoryEvent = when (kind) {
                                StandardWatchEventKinds.ENTRY_CREATE -> {
                                    !Files.isSymbolicLink(normalizedChangedPath) &&
                                            Files.isDirectory(
                                                normalizedChangedPath,
                                                LinkOption.NOFOLLOW_LINKS
                                            )
                                }

                                StandardWatchEventKinds.ENTRY_DELETE -> {
                                    watchedDirectories.contains(
                                        normalizedChangedPath
                                    )
                                }

                                else -> false
                            }

                            if (
                                kind == StandardWatchEventKinds.ENTRY_CREATE &&
                                isDirectoryEvent
                            ) {
                                try {
                                    registerTree(normalizedChangedPath)
                                } catch (error: Exception) {
                                    ScriptFXLog.warn(
                                        "Не удалось подключить новую папку " +
                                                "'$normalizedChangedPath' к наблюдению: " +
                                                (error.message
                                                    ?: "неизвестная ошибка")
                                    )
                                }
                            }

                            if (
                                shouldReloadFor(
                                    path = normalizedChangedPath,
                                    kind = kind,
                                    isDirectory = isDirectoryEvent
                                )
                            ) {
                                lastRelevantChangeAt = System.nanoTime()
                            }

                            if (
                                kind == StandardWatchEventKinds.ENTRY_DELETE &&
                                isDirectoryEvent
                            ) {
                                unregisterTree(normalizedChangedPath)
                            }
                        }
                    }

                    if (!key.reset()) {
                        val removedDirectory = watchKeys.remove(key)

                        /*
                         * Если каталог всё ещё существует, но ключ наблюдения
                         * недействителен, разрешаем зарегистрировать его снова.
                         *
                         * Если каталог уже удалён, оставляем его путь в
                         * watchedDirectories до обработки ENTRY_DELETE
                         * родительского каталога.
                         */
                        if (
                            removedDirectory != null &&
                            !Files.isSymbolicLink(removedDirectory) &&
                            Files.isDirectory(
                                removedDirectory,
                                LinkOption.NOFOLLOW_LINKS
                            )
                        ) {
                            watchedDirectories.remove(removedDirectory)
                        }
                    }
                }

                if (lastRelevantChangeAt != 0L) {
                    val elapsed = System.nanoTime() - lastRelevantChangeAt

                    val debounceNanos = TimeUnit.MILLISECONDS.toNanos(
                        DEBOUNCE_MS
                    )

                    if (elapsed >= debounceNanos) {
                        lastRelevantChangeAt = 0L

                        try {
                            onChange()
                        } catch (error: Exception) {
                            ScriptFXLog.error(
                                "Ошибка обработки изменений проектов ScriptFX.",
                                error
                            )
                        }
                    }
                }
            } catch (_: InterruptedException) {
                if (closed.get()) {
                    break
                }
            } catch (_: java.nio.file.ClosedWatchServiceException) {
                break
            } catch (error: Exception) {
                if (!closed.get()) {
                    ScriptFXLog.error(
                        "Ошибка наблюдения за файлами проектов ScriptFX.",
                        error
                    )
                }
            }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) {
            return
        }

        runCatching {
            watchService.close()
        }

        thread.interrupt()
        watchKeys.clear()
        watchedDirectories.clear()
    }

    companion object {

        private const val THREAD_NAME =
            "ScriptFX-Project-Files-Watcher"

        private const val POLL_INTERVAL_MS = 100L
        private const val DEBOUNCE_MS = 750L

        private val RUNTIME_FILE_SUFFIXES = setOf(
            ".sfxs",
            ".fxnpc",
            ".fxquest",
            ".fxgraph",
            ".json",
            ".ogg",
            ".mp4"
        )

        fun start(
            root: Path,
            onChange: () -> Unit
        ): ProjectFilesWatcher {
            val absoluteRoot = root.toAbsolutePath().normalize()

            if (
                Files.exists(
                    absoluteRoot,
                    LinkOption.NOFOLLOW_LINKS
                ) &&
                Files.isSymbolicLink(absoluteRoot)
            ) {
                throw IOException(
                    "Корневая папка проектов не может быть символической ссылкой."
                )
            }

            Files.createDirectories(absoluteRoot)

            val canonicalRoot = absoluteRoot.toRealPath()
            val watchService = FileSystems.getDefault().newWatchService()

            val watcher = ProjectFilesWatcher(
                watchService = watchService,
                onChange = onChange
            )

            try {
                watcher.registerTree(canonicalRoot)
                watcher.thread.start()
            } catch (error: Exception) {
                watcher.close()
                throw error
            }

            return watcher
        }

        /**
         * Проверка события вынесена отдельно для unit-тестов.
         *
         * isDirectory позволяет правильно обрабатывать каталоги,
         * в имени которых присутствует точка.
         */
        internal fun shouldReloadFor(
            path: Path,
            kind: WatchEvent.Kind<*>,
            isDirectory: Boolean = false
        ): Boolean {
            if (kind == StandardWatchEventKinds.OVERFLOW) {
                return true
            }

            if (
                isDirectory &&
                (
                        kind == StandardWatchEventKinds.ENTRY_CREATE ||
                                kind == StandardWatchEventKinds.ENTRY_DELETE
                        )
            ) {
                return true
            }

            val fileName = path.fileName
                ?.toString()
                ?.lowercase()
                ?: return false

            if (RUNTIME_FILE_SUFFIXES.any(fileName::endsWith)) {
                return kind == StandardWatchEventKinds.ENTRY_CREATE ||
                        kind == StandardWatchEventKinds.ENTRY_MODIFY ||
                        kind == StandardWatchEventKinds.ENTRY_DELETE
            }

            // Обратная совместимость для каталогов без расширения.
            val hasNoExtension = !fileName.contains('.')

            return hasNoExtension &&
                    (
                            kind == StandardWatchEventKinds.ENTRY_CREATE ||
                                    kind == StandardWatchEventKinds.ENTRY_DELETE
                            )
        }
    }
}