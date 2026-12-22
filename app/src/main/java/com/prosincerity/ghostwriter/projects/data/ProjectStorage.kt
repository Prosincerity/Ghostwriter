package com.prosincerity.ghostwriter.projects.data

import com.prosincerity.ghostwriter.core.io.StagedFileWriter
import com.prosincerity.ghostwriter.waveform.data.WaveformCache

import android.content.Context
import com.prosincerity.ghostwriter.projects.domain.ProjectTitleRules
import com.prosincerity.ghostwriter.waveform.data.WaveformExtractor
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.UUID
import org.json.JSONObject
import org.json.JSONTokener

/** App-local project working copies, addressed by UUID rather than display title. */
object ProjectStorage {
    internal const val PROJECT_DIRECTORY = "ghostwriter"

    private const val MAX_PROJECT_TITLE_UTF8_BYTES = 251
    // Checked under the storage monitor before committing a decoded waveform.
    private var beatMutationRevision = 0L

    fun rootDir(context: Context): File =
        File(context.getExternalFilesDir(null), PROJECT_DIRECTORY).apply { mkdirs() }

    /**
     * Resolve an existing UUID directory. Legacy title lookups create a project if no matching
     * title exists.
     */
    @Synchronized
    fun projectDir(context: Context, projectId: String): File {
        val root = rootDir(context)
        migrateLegacyProjects(root)
        if (isProjectId(projectId)) return File(root, projectId).also {
            require(it.isDirectory) { "Project no longer exists" }
        }
        val title = normalizeTitle(projectId)
        return root.listFiles()?.firstOrNull {
            it.isDirectory && loadMetadata(it, it.name).title == title
        } ?: createProjectDirectory(root, title)
    }

    @Synchronized
    fun listProjects(context: Context): List<String> {
        val root = rootDir(context)
        migrateLegacyProjects(root)
        val directories = root.listFiles { f -> f.isDirectory && isProjectId(f.name) }.orEmpty()
        // Old releases kept this regenerable cache alongside backed-up project data.
        directories.forEach { WaveformCache.invalidate(it) }
        return directories.map { it.name }.sorted()
    }

    fun createProject(context: Context, title: String): File =
        createProjectDirectory(rootDir(context), title)

    @Synchronized
    internal fun createProjectDirectory(root: File, title: String): File {
        val directory = File(root, UUID.randomUUID().toString())
        check(directory.mkdir()) { "Couldn't create project" }
        if (!saveMetadata(directory, ProjectMetadata(title = normalizeTitle(title)))) {
            directory.delete()
            throw IOException("Couldn't save project information")
        }
        return directory
    }

    internal fun isProjectId(value: String): Boolean =
        runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)

    fun normalizeTitle(title: String): String = ProjectTitleRules.normalize(title)

    /** Convert old title folders once; keep every lyric/beat file and snapshot age. */
    @Synchronized
    internal fun migrateLegacyProjects(root: File) {
        root.listFiles { file -> file.isDirectory && !file.name.startsWith(".") && !isProjectId(file.name) }
            ?.forEach { source ->
                val metadata = loadMetadata(source, source.name)
                val destination = File(root, UUID.randomUUID().toString())
                // Persist the display title before changing its fallback folder name.
                // A failed migration leaves the original directory available for retry.
                runCatching {
                    val json = readMetadataJson(source) ?: metadata.toJsonObject()
                    json.put("title", metadata.title)
                    // Freeze old missing timestamps once; otherwise the tolerant
                    // reader invents new times on every shared save/checkpoint.
                    val metadataTime = metadataFile(source).lastModified().takeIf { it > 0L }
                        ?: source.lastModified()
                    if (!json.has("createdAt")) json.put("createdAt", metadataTime)
                    if (!json.has("updatedAt")) json.put("updatedAt", maxOf(metadataTime,
                        source.listFiles { it.isFile && it.extension == "txt" }
                            ?.maxOfOrNull { it.lastModified() } ?: 0L))
                    StagedFileWriter.writeText(metadataFile(source), json.toString(2))
                    if (!source.renameTo(destination)) throw IOException("Couldn't migrate ${source.name}")
                }.getOrThrow()
            }
    }

    fun deleteProject(context: Context, projectId: String): Boolean {
        val root = rootDir(context)
        val directory = if (isProjectId(projectId)) File(root, projectId) else
            root.listFiles()?.firstOrNull { it.isDirectory && loadMetadata(it, it.name).title == projectId }
                ?: return false
        return deleteProjectDirectory(directory)
    }

    /** Renaming changes metadata only; project identity, lyrics and playback paths stay stable. */
    fun renameProject(context: Context, projectId: String, requestedTitle: String): String? {
        val root = rootDir(context)
        val directory = if (isProjectId(projectId)) File(root, projectId) else
            root.listFiles()?.firstOrNull { it.isDirectory && loadMetadata(it, it.name).title == projectId }
                ?: return null
        return renameProjectDirectory(directory, requestedTitle)?.name
    }

    @Synchronized
    internal fun deleteProjectDirectory(projectDir: File): Boolean {
        if (!projectDir.isDirectory) return false
        return runCatching { projectDir.deleteRecursively() }.getOrDefault(false)
    }

    @Synchronized
    internal fun renameProjectDirectory(projectDir: File, requestedTitle: String): File? {
        if (!projectDir.isDirectory) return null
        val metadata = loadMetadata(projectDir, projectDir.name)
        val title = normalizeTitle(requestedTitle)
        if (metadata.title == title) return projectDir
        return projectDir.takeIf { saveMetadata(it, metadata.copy(title = title)) }
    }

    /**
     * Return the newest readable snapshot, including intentional empty drafts, or an empty string
     * when no snapshots exist.
     * @throws IOException if listing fails or all existing snapshots are unreadable.
     */
    fun loadLatest(projectDir: File): String = ProjectLyricsStorage.loadLatest(projectDir)

    /** A failed autosave can return false after the manual snapshot has been written. */
    @Synchronized
    fun saveManual(projectDir: File, title: String, content: String, keepCount: Int): Boolean =
        ProjectLyricsStorage.saveManual(
            projectDir,
            ProjectLyricsStorage.MANUAL_FILE_NAME,
            content,
            keepCount,
        )

    fun manualSaveFileName(@Suppress("UNUSED_PARAMETER") title: String): String =
        ProjectLyricsStorage.MANUAL_FILE_NAME

    /** Rotates the backup ring only when the lyrics have changed. */
    @Synchronized
    fun rotateAndSave(projectDir: File, content: String, keepCount: Int): Boolean =
        ProjectLyricsStorage.rotateAndSave(projectDir, content, keepCount)

    fun sanitizeTitle(title: String): String {
        val cleaned = title.trim()
            .replace(Regex("""[\\/:*?"<>|\x00-\x1F]"""), "_")
            .trim { it == '.' || it == ' ' }
        val truncated = cleaned.truncateToUtf8Bytes(MAX_PROJECT_TITLE_UTF8_BYTES)
            .trimEnd { it == '.' || it == ' ' }
        return truncated.ifBlank { "untitled" }
    }

    private fun String.truncateToUtf8Bytes(maxBytes: Int): String {
        var byteCount = 0
        var endIndex = 0
        while (endIndex < length) {
            val codePoint = codePointAt(endIndex)
            val codePointBytes = when {
                codePoint <= 0x7F -> 1
                codePoint <= 0x7FF -> 2
                codePoint <= 0xFFFF -> 3
                else -> 4
            }
            if (byteCount + codePointBytes > maxBytes) break
            byteCount += codePointBytes
            endIndex += Character.charCount(codePoint)
        }
        return substring(0, endIndex)
    }

    /** Reuse an existing display title's casing when matching a requested title. */
    fun resolveProjectTitle(title: String, existingProjects: List<String>): String =
        ProjectTitleRules.resolve(title, existingProjects)

    fun metadataFile(projectDir: File): File =
        File(projectDir, "project.json")

    /** Regenerable peaks stay outside project data and Android backups. */
    fun waveformCacheDirectory(context: Context, projectDir: File): File =
        File(context.cacheDir, "waveforms/${projectDir.name}").apply { mkdirs() }

    fun waveformCacheFile(projectDir: File): File =
        WaveformCache.file(projectDir)

    /**
     * Look up [targetSampleCount] peaks in the supplied cache directory. Return null if the file
     * is missing, incompatible or unreadable.
     */
    fun loadCachedWaveform(projectDir: File, targetSampleCount: Int): IntArray? =
        WaveformCache.load(projectDir, targetSampleCount)

    @Synchronized
    internal fun saveCachedWaveform(
        projectDir: File,
        targetSampleCount: Int,
        amplitudes: IntArray,
    ): Boolean = WaveformCache.save(projectDir, targetSampleCount, amplitudes)

    /** Return false if an existing cache file could not be deleted. */
    @Synchronized
    internal fun invalidateWaveformCache(projectDir: File): Boolean =
        WaveformCache.invalidate(projectDir)

    /**
     * Read cached peaks or decode [beatFile] off the main thread. A cache write failure or
     * concurrent beat change does not discard the decoded result.
     */
    fun loadOrExtractWaveform(
        projectDir: File,
        beatFile: File,
        targetSampleCount: Int = WaveformExtractor.DEFAULT_TARGET_SAMPLE_COUNT,
        shouldCancel: () -> Boolean = { false },
        waveformDirectory: File = projectDir,
    ): IntArray = loadOrExtractWaveform(
        projectDir = projectDir,
        beatFile = beatFile,
        targetSampleCount = targetSampleCount,
        shouldCancel = shouldCancel,
        waveformDirectory = waveformDirectory,
        extract = { file, sampleCount ->
            WaveformExtractor.extractAmplitudes(file, sampleCount, shouldCancel)
        },
    )

    internal fun loadOrExtractWaveform(
        projectDir: File,
        beatFile: File,
        targetSampleCount: Int,
        shouldCancel: () -> Boolean = { false },
        waveformDirectory: File = projectDir,
        extract: (File, Int) -> IntArray,
    ): IntArray {
        if (targetSampleCount !in 1..WaveformCache.MAX_SAMPLES || !beatFile.isFile) {
            return IntArray(0)
        }
        val belongsToProject = runCatching {
            beatFile.canonicalFile.parentFile == projectDir.canonicalFile
        }.getOrDefault(false)
        if (!belongsToProject) return IntArray(0)

        val beatRevisionAtStart = synchronized(this) { beatMutationRevision }
        throwIfWaveformCancelled(shouldCancel)
        loadCachedWaveform(waveformDirectory, targetSampleCount)?.let { return it }

        // Decode outside the storage monitor so saves can proceed. Check the revision before
        // caching.
        val amplitudes = extract(beatFile, targetSampleCount)
        throwIfWaveformCancelled(shouldCancel)
        if (amplitudes.size == targetSampleCount) {
            synchronized(this) {
                if (beatMutationRevision == beatRevisionAtStart) {
                    saveCachedWaveform(waveformDirectory, targetSampleCount, amplitudes)
                }
            }
        }
        return amplitudes
    }

    private fun throwIfWaveformCancelled(shouldCancel: () -> Boolean) {
        if (shouldCancel()) throw CancellationException("Waveform extraction cancelled")
    }

    fun loadMetadata(projectDir: File, fallbackTitle: String): ProjectMetadata {
        val title = if (isProjectId(fallbackTitle)) "Untitled" else fallbackTitle
        val contents = runCatching { metadataFile(projectDir).readText() }.getOrNull()
            ?: return ProjectMetadata(title = title)
        return ProjectMetadata.fromJsonString(contents, title)
    }

    /** Missing legacy information is allowed; existing unreadable data must not be replaced. */
    internal fun readMetadataJson(projectDir: File): JSONObject? {
        val file = metadataFile(projectDir)
        if (!file.exists()) return null
        return try {
            // JSONObject stops at the first closing brace. Never discard a trailing draft on save.
            val tokens = JSONTokener(file.readText())
            val metadata = JSONObject(tokens)
            while (tokens.more()) {
                require(tokens.next() in " \t\r\n") { "Unexpected data after project metadata" }
            }
            metadata
        } catch (failure: Exception) {
            throw IOException("Couldn't read the project's information", failure)
        }
    }

    @Synchronized
    fun saveMetadata(
        projectDir: File,
        metadata: ProjectMetadata,
        now: () -> Long = System::currentTimeMillis,
    ): Boolean =
        runCatching {
            val file = metadataFile(projectDir)
            readMetadataJson(projectDir)
            val updated = metadata.copy(
                updatedAt = now(),
                version = maxOf(metadata.version, ProjectMetadata.CURRENT_VERSION),
            )
            StagedFileWriter.writeText(file, updated.toJsonObject().toString(2))
        }.isSuccess

    val SUPPORTED_AUDIO_EXTENSIONS: Set<String> = setOf("mp3", "wav", "ogg", "flac", "m4a", "aac")

    /**
     * Prefer a supported project file named by metadata. Fall back to a supported `beat.*` file.
     */
    fun getProjectBeatFile(projectDir: File, metadata: ProjectMetadata? = null): File? {
        val meta = metadata ?: loadMetadata(projectDir, projectDir.name)
        val fileName = meta.beatFile
        if (!fileName.isNullOrBlank()) {
            val file = File(projectDir, fileName)
            if (file.isSupportedAudioFile() && file.canonicalFile.parentFile == projectDir.canonicalFile) {
                return file
            }
        }
        return projectDir.listFiles { file -> file.isProjectBeatFile() }?.firstOrNull()
    }

    /**
     * Replace the project beat with [sourceFile]. A metadata failure after replacement leaves the
     * new audio on disk.
     */
    @Synchronized
    fun assignBeatToProject(
        projectDir: File,
        sourceFile: File,
        originalName: String = sourceFile.name,
    ): File = assignBeatToProject(projectDir, originalName) { destination ->
        sourceFile.copyTo(destination, overwrite = true)
    }

    /**
     * [copyAction] writes a nonempty staging file and must close its streams before returning. The
     * project keeps [originalName] in metadata and stores audio as `beat.<ext>`.
     */
    @Synchronized
    fun assignBeatToProject(
        projectDir: File,
        originalName: String,
        waveformDirectory: File = projectDir,
        copyAction: (destination: File) -> Unit,
    ): File {
        val ext = originalName.substringAfterLast('.', "").lowercase()
        require(ext in SUPPORTED_AUDIO_EXTENSIONS) { "Unsupported audio file extension" }
        val destFile = File(projectDir, "beat.$ext")

        // A failed stream copy must not truncate or delete the previous beat.
        StagedFileWriter.replace(
            target = destFile,
            tempFilePrefix = "beat-import-",
            replacementFailureMessage = "Couldn't store the selected beat",
        ) { stagedFile ->
            copyAction(stagedFile)
            if (!stagedFile.isFile || stagedFile.length() == 0L) {
                throw IOException("The selected beat is empty")
            }
        }
        beatMutationRevision++

        // Remove the old format only after the new file has been copied.
        projectDir.listFiles { file -> file.isProjectBeatFile() && file != destFile }
            ?.forEach { it.delete() }

        invalidateWaveformCache(projectDir)
        if (waveformDirectory != projectDir) invalidateWaveformCache(waveformDirectory)

        val currentMeta = loadMetadata(projectDir, projectDir.name)
        val updatedMeta = currentMeta.copy(
            beatFile = destFile.name,
            beatOriginalName = originalName,
            // Marker positions belong to the previous beat's timeline.
            markers = emptyList(),
        )
        if (!saveMetadata(projectDir, updatedMeta)) {
            throw IOException("Couldn't save the beat's project information")
        }

        return destFile
    }

    /** Clear local beat metadata and markers, then attempt to delete the audio and cached peaks. */
    @Synchronized
    fun removeBeatFromProject(projectDir: File, waveformDirectory: File = projectDir) {
        removeBeatAndPersist(projectDir, waveformDirectory) { true }
    }

    /**
     * Save the cleared assignment locally and in the shared folder before deleting audio. On
     * shared save failure, attempt to restore the previous metadata.
     */
    internal fun removeBeatAndPersist(
        projectDir: File,
        waveformDirectory: File,
        persistLyrics: (File) -> Boolean,
    ): ProjectMetadata {
        val metadataFile = metadataFile(projectDir)
        val previousMetadata = synchronized(this) {
            val previous = if (metadataFile.exists()) metadataFile.readBytes() else null
            val updated = loadMetadata(projectDir, projectDir.name).copy(
                beatFile = null,
                beatOriginalName = null,
                markers = emptyList(),
            )
            if (!saveMetadata(projectDir, updated)) throw IOException("Couldn't save the beat's project information")
            previous
        }
        try {
            // Release the storage monitor before provider I/O. Autosave takes the
            // persistent-storage monitor first, then reads project files.
            if (!persistLyrics(projectDir)) throw IOException("Couldn't update the lyric folder; beat kept")
        } catch (failure: Exception) {
            try {
                synchronized(this) {
                    if (previousMetadata == null) {
                        if (!metadataFile.delete()) throw IOException("Couldn't restore the beat's project information")
                    } else {
                        StagedFileWriter.replace(metadataFile, "beat-removal-", "Couldn't restore the beat's project information") {
                            it.writeBytes(previousMetadata)
                        }
                    }
                    // A provider can fail after publishing the tentative metadata.
                    // Keep the restored assignment as a local draft on reconnect.
                    val checkpoint = File(projectDir, ".lyric-archive.json")
                    if (checkpoint.isFile && !checkpoint.delete()) throw IOException("Couldn't retain the beat's local assignment")
                }
            } catch (rollbackFailure: Exception) {
                rollbackFailure.addSuppressed(failure)
                throw rollbackFailure
            }
            throw failure
        }
        return synchronized(this) {
            projectDir.listFiles { file -> file.isProjectBeatFile() }?.forEach { it.delete() }
            beatMutationRevision++
            invalidateWaveformCache(projectDir)
            if (waveformDirectory != projectDir) invalidateWaveformCache(waveformDirectory)
            loadMetadata(projectDir, projectDir.name)
        }
    }

    private fun File.isSupportedAudioFile(): Boolean =
        isFile && length() > 0L && extension.lowercase() in SUPPORTED_AUDIO_EXTENSIONS

    private fun File.isProjectBeatFile(): Boolean =
        nameWithoutExtension == "beat" && isSupportedAudioFile()
}
