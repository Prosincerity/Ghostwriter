package com.prosincerity.ghostwriter.editor.data

import com.prosincerity.ghostwriter.projects.data.ProjectStorage

import java.io.File

/** Serializes lyric writes from one visit to the editor. */
internal class EditorLyricsSession(
    private val projectDir: File,
    private val projectTitle: String,
    private val persistLyrics: (File, Int) -> Boolean = { _, _ -> true },
) {
    private var finished = false
    private var finishResult = false

    @Synchronized
    fun saveManual(lyrics: String, keepCount: Int): Boolean =
        !finished && ProjectStorage.saveManual(projectDir, projectTitle, lyrics, keepCount) &&
            persistLyrics(projectDir, keepCount)

    @Synchronized
    fun autosave(lyrics: String, keepCount: Int): Boolean =
        !finished && ProjectStorage.rotateAndSave(projectDir, lyrics, keepCount) &&
            persistLyrics(projectDir, keepCount)

    @Synchronized
    fun finish(lyrics: String, keepCount: Int): Boolean {
        if (finished) return finishResult
        // A save dispatched before disposal can arrive after the final write. Reject it under the
        // same monitor.
        finished = true
        finishResult = ProjectStorage.rotateAndSave(projectDir, lyrics, keepCount) &&
            persistLyrics(projectDir, keepCount)
        return finishResult
    }
}
