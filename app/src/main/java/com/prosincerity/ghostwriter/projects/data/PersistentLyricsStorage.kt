package com.prosincerity.ghostwriter.projects.data

import com.prosincerity.ghostwriter.settings.Settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.File
import java.io.IOException

/** Coordinates the shared lyric archive and local working copies under one save monitor. */
internal object PersistentLyricsStorage {
    @Synchronized
    fun connect(context: Context, uri: Uri): Set<String> {
        context.contentResolver.takePersistableUriPermission(uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val failures = reconcile(context, uri)
        if (!Settings.setPersistentLyricsFolder(context, uri.toString())) {
            throw IOException("Couldn't remember the lyric folder")
        }
        return failures
    }

    @Synchronized
    fun reconcile(context: Context, uri: Uri): Set<String> {
        // Legacy projects migrate before merging so every archive path has a stable ID.
        val root = ProjectStorage.rootDir(context)
        ProjectStorage.migrateLegacyProjects(root)
        val archive = DocumentProjectArchive(context, uri)
        val failures = linkedSetOf<String>()
        archive.restore(root, failures)
        val projects = ProjectStorage.listProjects(context).map { File(root, it) }
        archive.saveAll(projects, Settings.getAutosaveCount(context), failures)
        return failures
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
