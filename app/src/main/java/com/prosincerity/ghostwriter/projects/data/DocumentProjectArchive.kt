package com.prosincerity.ghostwriter.projects.data

import com.prosincerity.ghostwriter.core.io.StagedFileWriter
import com.prosincerity.ghostwriter.settings.Settings

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import android.os.ParcelFileDescriptor
import java.io.IOException
import java.util.UUID
import org.json.JSONObject

/** AOSP SAF storage: immutable saves preserve the previous good copy on failed writes. */
internal class DocumentProjectArchive(context: Context, private val treeUri: Uri) {
    private val resolver = context.applicationContext.contentResolver
    private data class Entry(val uri: Uri, val name: String, val directory: Boolean)
    private data class Saved(val entry: Entry, val snapshot: PersistentProjectSnapshot)
    private val selected = DocumentsContract.buildDocumentUriUsingTree(
        treeUri, DocumentsContract.getTreeDocumentId(treeUri),
    )
    private val root: Uri by lazy {
        val name = resolver.query(selected, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?: throw IOException("The selected folder is unavailable")
        if (name.equals("Ghostwriter", ignoreCase = true)) selected else directory(selected, "Ghostwriter")
    }

    private fun children(parent: Uri): List<Entry> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, DocumentsContract.getDocumentId(parent))
        return resolver.query(uri, arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        ), null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(Entry(
                    DocumentsContract.buildDocumentUriUsingTree(treeUri, cursor.getString(0)),
                    cursor.getString(1), cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                ))
            }
        } ?: throw IOException("Couldn't read the lyric folder")
    }

    /** Check the provider without exposing lyrics or changing local recovery state. */
    fun verifyWritable() {
        val token = UUID.randomUUID().toString()
        val probe = DocumentsContract.createDocument(resolver, root, "application/json", "check-$token.json")
            ?: throw IOException("Couldn't create a test save")
        try {
            writeAndSync(probe, token.toByteArray())
            val verified = resolver.openInputStream(probe)?.bufferedReader()?.use { it.readText() }
            if (verified != token) throw IOException("Couldn't verify the test save")
        } finally {
            if (!DocumentsContract.deleteDocument(resolver, probe)) throw IOException("Couldn't clean up the test save")
        }
    }

    private fun writeAndSync(uri: Uri, bytes: ByteArray) {
        val descriptor = resolver.openFileDescriptor(uri, "w") ?: throw IOException("Couldn't open the lyric save")
        ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { output ->
            output.write(bytes)
            output.flush()
            output.fd.sync()
        }
    }

    private fun directory(
        parent: Uri,
        name: String,
        existing: Entry? = children(parent).firstOrNull { it.name == name },
    ): Uri {
        existing?.let {
            if (!it.directory) throw IOException("$name is a file, not a folder")
            return it.uri
        }
        return DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name)
            ?: throw IOException("Couldn't create the lyric folder")
    }

    private fun snapshots(directory: Uri, projectId: String): List<Saved> = children(directory)
        .filter { !it.directory && it.name.startsWith("snapshot-") && it.name.endsWith(".json") }
        .mapNotNull { entry ->
            // Invalid contents can fall back to an older save. A provider read failure
            // leaves the latest revision unknown, so stop this project before any upload.
            val contents = resolver.openInputStream(entry.uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: throw IOException("Couldn't read the lyric save")
            PersistentProjectSnapshot.decode(contents, projectId)?.let { Saved(entry, it) }
        }.sortedByDescending { it.snapshot.savedAt }

    private val archiveKey: String get() = "${root.authority}/${DocumentsContract.getDocumentId(root)}"
    private data class Checkpoint(val fingerprint: String, val savedAt: Long)

    private fun workingMetadata(project: File): String {
        val file = ProjectStorage.metadataFile(project)
        val json = ProjectStorage.readMetadataJson(project)
        val title = if (ProjectStorage.isProjectId(project.name)) "Untitled" else project.name
        val metadata = json?.let { ProjectMetadata.fromJsonObject(it, title) } ?: ProjectMetadata(title)
        val fileTime = file.lastModified()
        val stable = metadata.copy(
            createdAt = if (json?.has("createdAt") == true) metadata.createdAt else fileTime,
            updatedAt = if (json?.has("updatedAt") == true) metadata.updatedAt else fileTime,
        )
        return stable.toJsonObject().toString()
    }

    private fun workingCopy(project: File): PersistentProjectSnapshot = PersistentProjectSnapshot(
        project.name, 1L, workingMetadata(project), ProjectStorage.loadLatest(project),
    )

    private fun checkpoint(project: File): Checkpoint? = runCatching {
        val json = JSONObject(File(project, ".lyric-archive.json").readText())
        if (json.getString("archive") != archiveKey) return null
        Checkpoint(json.getString("fingerprint"), json.getLong("savedAt"))
    }.getOrNull()

    private fun rememberSave(project: File, snapshot: PersistentProjectSnapshot) = synchronized(ProjectStorage) {
        // A second editor may have written a newer draft while provider I/O ran.
        val fingerprint = snapshot.contentFingerprint
        if (workingCopy(project).contentFingerprint != fingerprint) return@synchronized
        if (checkpoint(project) == Checkpoint(fingerprint, snapshot.savedAt)) return@synchronized
        StagedFileWriter.writeText(File(project, ".lyric-archive.json"), JSONObject().apply {
            put("archive", archiveKey)
            put("fingerprint", fingerprint)
            put("savedAt", snapshot.savedAt)
        }.toString())
    }

    /** Reconciliation visits each UUID once. Keep the directory index local to this pass. */
    private inline fun reconcileProject(id: String, failures: MutableSet<String>?, action: () -> Unit) {
        if (failures?.contains(id) == true) return
        try {
            action()
        } catch (failure: Exception) {
            if (failures == null || failure is java.util.concurrent.CancellationException || failure is SecurityException) {
                throw failure
            }
            failures.add(id)
        }
    }

    fun saveAll(projects: List<File>, keepCount: Int, unavailable: MutableSet<String>): BackupResult {
        if (projects.isEmpty()) return BackupResult()
        require(keepCount in Settings.COUNT_OPTIONS)
        val entries = children(root).asReversed().associateBy { it.name }
        val failed = linkedSetOf<String>()
        for (project in projects) {
            require(ProjectStorage.isProjectId(project.name))
            // Never upload an incomplete restore. Only a failed local read makes a draft unavailable.
            reconcileProject(project.name, unavailable) {
                val current = synchronized(ProjectStorage) { workingCopy(project) }
                reconcileProject(project.name, failed) {
                    val target = directory(root, project.name, entries[project.name])
                    save(project, keepCount, current, target)
                }
            }
        }
        return BackupResult(failed)
    }

    fun save(project: File, keepCount: Int) {
        val current = synchronized(ProjectStorage) { workingCopy(project) }
        require(ProjectStorage.isProjectId(project.name))
        require(keepCount in Settings.COUNT_OPTIONS)
        save(project, keepCount, current, directory(root, project.name))
    }

    private fun save(
        project: File,
        keepCount: Int,
        current: PersistentProjectSnapshot,
        directory: Uri,
    ) {
        val previous = snapshots(directory, project.name)
        val latest = previous.firstOrNull()?.snapshot
        if (latest?.metadata == current.metadata && latest.lyrics == current.lyrics) {
            rememberSave(project, latest)
            prune(previous, keepCount)
            return
        }
        val snapshot = current.copy(savedAt = maxOf(System.currentTimeMillis(), (latest?.savedAt ?: 0L) + 1L))
        val uri = DocumentsContract.createDocument(resolver, directory, "application/json", "snapshot-${UUID.randomUUID()}.json")
            ?: throw IOException("Couldn't create the lyric save")
        try {
            writeAndSync(uri, snapshot.encode().toByteArray(Charsets.UTF_8))
            val verified = resolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                PersistentProjectSnapshot.decode(it.readText(), project.name)
            }
            if (verified != snapshot) throw IOException("Couldn't verify the lyric save")
        } catch (failure: Exception) {
            val _ = runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            throw failure
        }
        // Verify the new snapshot before pruning. It counts toward the retention limit.
        rememberSave(project, snapshot)
        prune(previous, keepCount - 1)
    }

    private fun prune(saved: List<Saved>, keep: Int) {
        for (snapshot in saved.drop(keep)) {
            val _ = runCatching { DocumentsContract.deleteDocument(resolver, snapshot.entry.uri) }
        }
    }

    /** Restore missing/older working copies, preserving newer local drafts and beat files. */
    fun restore(
        localRoot: File,
        failures: MutableSet<String>? = null,
        beforeRestore: () -> Unit = {},
    ): Int {
        val entries = children(root)
        beforeRestore()
        var restored = 0
        for (entry in entries.filter { it.directory && ProjectStorage.isProjectId(it.name) }) {
            reconcileProject(entry.name, failures) {
                if (restoreProject(localRoot, entry)) restored++
            }
        }
        return restored
    }

    private fun restoreProject(localRoot: File, entry: Entry): Boolean {
        val saved = snapshots(entry.uri, entry.name)
        val latest = saved.firstOrNull()?.snapshot
        val project = File(localRoot, entry.name)
        return synchronized(ProjectStorage) {
            ProjectStorage.recoverBeatImport(project)
            // An actual empty draft still has a lyric file. Missing files
            // must recover rather than become a new blank shared save.
            val missingLyrics = project.isDirectory &&
                project.listFiles()?.none(ProjectLyricsStorage::isSnapshotFile) == true
            val journal = ProjectRestoreJournal(project, archiveKey)
            val resuming = journal.exists
            if (resuming && !journal.matches()) {
                // Local lyric edits supersede recovery. Metadata edits alone
                // must not leave missing lyrics unrecovered.
                journal.clear()
                if (!missingLyrics) return@synchronized false
            }
            // A crash while creating the journal may leave only its staging file.
            val emptyRestore = project.listFiles()?.all {
                it.isFile && it.name.startsWith("save-") && it.extension == "tmp"
            } == true
            val checkpoint = checkpoint(project)
            if (project.isDirectory && !resuming && !emptyRestore && !missingLyrics) {
                // Timestamps alone cannot distinguish restored app data from
                // a new edit. Only overwrite a working copy that still matches
                // its last verified shared save and is behind the archive.
                if (checkpoint == null || checkpoint.fingerprint != workingCopy(project).contentFingerprint ||
                    checkpoint.savedAt >= (latest?.savedAt ?: 0L)) return@synchronized false
            }
            if (latest == null) {
                if (resuming || children(entry.uri).any { it.name.startsWith("snapshot-") && it.name.endsWith(".json") }) {
                    throw IOException("This folder contains a project with no readable lyric saves")
                }
                return@synchronized false
            }
            check(project.isDirectory || project.mkdirs()) { "Couldn't restore project" }
            val localMetadata = if (missingLyrics || resuming) {
                // A retained checkpoint identifies the pre-edit metadata
                // without trusting wall-clock times. If its save has already
                // been pruned, conservatively retain readable local metadata.
                val validMetadata = runCatching { JSONObject(ProjectStorage.metadataFile(project).readText()) }
                    .getOrNull()
                validMetadata?.let { workingMetadata(project) }
            } else null
            val baseline = saved.firstOrNull {
                it.snapshot.savedAt == checkpoint?.savedAt && it.snapshot.contentFingerprint == checkpoint.fingerprint
            }?.snapshot
            val restoredMetadata = localMetadata?.takeIf { it != baseline?.metadata } ?: latest.metadata
            val restoredSnapshots = saved.take(10)
            val olderThanRestored = restoredSnapshots.last().snapshot.savedAt - 1L
            val replacements = restoredSnapshots.mapIndexed { index, record ->
                "autosave${index + 1}.txt" to (record.snapshot.lyrics to record.snapshot.savedAt)
            }.toMap() + mapOf(
                ProjectLyricsStorage.MANUAL_FILE_NAME to (latest.lyrics to latest.savedAt),
                "project.json" to (restoredMetadata to null),
            )
            // Persist both sides of every file replacement before changing any lyrics.
            journal.prepare(replacements, olderThanRestored)
            for ((index, record) in restoredSnapshots.withIndex()) {
                val file = File(project, "autosave${index + 1}.txt")
                restoreLyrics(file, record.snapshot.lyrics, record.snapshot.savedAt)
            }
            val manual = File(project, ProjectLyricsStorage.MANUAL_FILE_NAME)
            restoreLyrics(manual, latest.lyrics, latest.savedAt)
            StagedFileWriter.writeText(ProjectStorage.metadataFile(project), restoredMetadata)
            // Backup restore can reset file ages. Rank extra backups and legacy lyrics behind
            // the verified set only after the restored lyrics are safely written.
            val restoredNames = restoredSnapshots.indices.map { "autosave${it + 1}.txt" }.toSet() + manual.name
            project.listFiles { file ->
                file.isFile && file.extension.equals("txt", ignoreCase = true) && file.name !in restoredNames
            }?.forEach { file ->
                if (file.lastModified() > olderThanRestored && !file.setLastModified(olderThanRestored)) {
                    throw IOException("Couldn't restore the age of ${file.name}")
                }
            }
            rememberSave(project, latest)
            journal.clear()
            true
        }
    }

    private fun restoreLyrics(file: File, lyrics: String, savedAt: Long) {
        StagedFileWriter.replace(file, "save-", "Couldn't restore ${file.name}") { staged ->
            staged.writeText(lyrics)
            if (!staged.setLastModified(savedAt) || staged.lastModified() != savedAt) {
                throw IOException("Couldn't restore the age of ${file.name}")
            }
        }
    }

    fun delete(projectId: String) {
        require(ProjectStorage.isProjectId(projectId))
        val project = children(root).firstOrNull { it.directory && it.name == projectId } ?: return
        if (!DocumentsContract.deleteDocument(resolver, project.uri)) throw IOException("Couldn't delete the saved lyrics")
    }
}
