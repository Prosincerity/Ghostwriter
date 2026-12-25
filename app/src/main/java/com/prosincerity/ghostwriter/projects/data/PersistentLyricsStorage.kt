package com.prosincerity.ghostwriter.projects.data

import com.prosincerity.ghostwriter.settings.Settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import java.io.File
import java.io.IOException

internal data class BackupResult(val failed: Set<String> = emptySet())

internal data class Reconciliation(
    val unavailable: Set<String>,
    val backups: BackupResult = BackupResult(),
)

/** Coordinates the shared lyric archive and local working copies under one save monitor. */
internal object PersistentLyricsStorage {
    @Synchronized
    fun connect(context: Context, uri: Uri): Reconciliation {
        context.contentResolver.takePersistableUriPermission(uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val archive = DocumentProjectArchive(context, uri)
        val previous = Settings.getPersistentLyricsFolder(context)
        return reconcile(context, archive) {
            // Commit the destination before importing even one draft. A restart must never
            // send an import from this folder to the previously selected archive.
            archive.verifyWritable()
            if (!Settings.setPersistentLyricsFolder(context, uri.toString())) {
                // SharedPreferences can update memory even when the disk commit fails.
                Settings.setPersistentLyricsFolder(context, previous)
                throw IOException("Couldn't remember the lyric folder")
            }
        }
    }

    /** Resolve the active folder under the same lock as connect, including across activity recreation. */
    @Synchronized
    fun reconcileSelected(context: Context): Reconciliation? {
        val folder = Settings.getPersistentLyricsFolder(context) ?: return null
        return reconcile(context, folder.toUri())
    }

    @Synchronized
    fun reconcile(context: Context, uri: Uri): Reconciliation =
        reconcile(context, DocumentProjectArchive(context, uri))

    private fun reconcile(
        context: Context,
        archive: DocumentProjectArchive,
        beforeRestore: () -> Unit = {},
    ): Reconciliation {
        // Legacy projects migrate before merging so every archive path has a stable ID.
        val root = ProjectStorage.rootDir(context)
        val failures = ProjectStorage.migrateLegacyProjects(root).toMutableSet()
        archive.restore(root, failures, beforeRestore)
        val projects = ProjectStorage.currentProjectIds(root).map { File(root, it) }
        val backups = archive.saveAll(projects, Settings.getAutosaveCount(context), failures)
        return Reconciliation(failures, backups)
    }

    @Synchronized
    fun save(context: Context, project: File, keepCount: Int): Boolean = runCatching {
        val uri = Settings.getPersistentLyricsFolder(context)?.let(Uri::parse)
            ?: throw IOException("Choose a lyric folder first")
        DocumentProjectArchive(context, uri).save(project, keepCount)
    }.isSuccess

    @Synchronized
    fun delete(context: Context, projectId: String): Boolean = runCatching {
        val uri = Settings.getPersistentLyricsFolder(context)?.let(Uri::parse)
            ?: throw IOException("Choose a lyric folder first")
        DocumentProjectArchive(context, uri).delete(projectId)
    }.isSuccess
}
