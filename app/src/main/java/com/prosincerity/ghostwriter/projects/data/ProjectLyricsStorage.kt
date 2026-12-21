package com.prosincerity.ghostwriter.projects.data

import com.prosincerity.ghostwriter.core.io.StagedFileWriter
import com.prosincerity.ghostwriter.settings.Settings

import java.io.File
import java.io.IOException

/** Manual lyric snapshots and the rolling autosave backup ring. */
internal object ProjectLyricsStorage {
    const val MANUAL_FILE_NAME = "lyrics.txt"
    private val autosaveFileName = Regex("autosave([1-9]|10)\\.txt", RegexOption.IGNORE_CASE)

    fun isSnapshotFile(file: File): Boolean {
        val name = file.name
        // Check the name before querying the filesystem. Only autosave slots allow mixed case.
        return (name.endsWith(".txt") || autosaveFileName.matches(name)) && file.isFile
    }

    private data class Candidate(val file: File, val slot: Int, val canonical: Boolean) {
        val time = file.lastModified()
    }

    /** Read in recovery order so a healthy newest snapshot costs just one file read. */
    fun loadLatest(projectDir: File, read: (File) -> String = { it.readText() }): String {
        val files = projectDir.listFiles() ?: throw IOException("Couldn't read the project's lyric files")
        val candidates = files.mapNotNull { file ->
            val name = file.name
            val slot = autosaveFileName.matchEntire(name)?.groupValues?.get(1)?.toInt()
            when {
                slot != null -> Candidate(file, slot, name == "autosave$slot.txt")
                file.extension == "txt" -> Candidate(file, 0, name == MANUAL_FILE_NAME)
                else -> null
            }
        }.sortedWith(
            // Manual wins ties, then earlier autosave slots. Prefer canonical
            // names over legacy titles or case variants within the same slot.
            compareByDescending<Candidate> { it.time }.thenBy { it.slot }.thenByDescending { it.canonical },
        )
        var readFailure: IOException? = null
        for (candidate in candidates) {
            try {
                return read(candidate.file)
            } catch (failure: IOException) {
                readFailure = failure
            }
        }
        return readFailure?.let { throw it } ?: ""
    }

    private data class Snapshot(val text: String, val time: Long)

    private fun File.snapshot(): Snapshot? =
        if (isFile) runCatching { Snapshot(readText(), lastModified()) }.getOrNull() else null

    fun saveManual(
        projectDir: File,
        fileName: String,
        content: String,
        keepCount: Int,
        now: () -> Long = System::currentTimeMillis,
    ): Boolean =
        runCatching {
            writeSnapshot(File(projectDir, fileName), content, now)
            rotateAndSave(projectDir, content, keepCount, now)
        }.getOrDefault(false)

    /** An unchanged autosave does not consume another backup slot. */
    fun rotateAndSave(
        projectDir: File,
        content: String,
        keepCount: Int,
        now: () -> Long = System::currentTimeMillis,
    ): Boolean =
        runCatching {
            require(keepCount in Settings.COUNT_OPTIONS)
            val files = List(10) { File(projectDir, "autosave${it + 1}.txt") }
            val newest = files.first()
            fun saveNewest(): Snapshot {
                writeSnapshot(newest, content, now)
                return Snapshot(content, newest.lastModified())
            }
            var first = newest.snapshot()
            if (first?.text == content) {
                // Recovery may prefer a newer manual save or out-of-order backup.
                val latest = loadLatest(projectDir) { if (it == newest) content else it.readText() }
                if (latest != content) first = saveNewest()
                // Only pruning needs to inspect the rest of the history on an unchanged tick.
                if ((keepCount until files.size).none { files[it].isFile }) return@runCatching
            }
            // The storage monitor serializes rotations. Track successful replacements
            // in slot order instead of reopening every backup after each copy.
            val slots = MutableList(files.size) { if (it == 0) first else files[it].snapshot() }
            fun distinctHistory() = slots.filterNotNull().sortedByDescending { it.time }.distinct()
            if (slots.first()?.text != content) {
                // Recovery can select any slot. Capture the newest readable
                // history before writing over files that may contain it. Duplicate
                // copies of one snapshot must not displace another prior draft.
                val history = distinctHistory().take(keepCount - 1)
                val pendingHistory = history.toMutableList()
                // A failed current save must not overwrite any existing history.
                slots[0] = saveNewest()
                for (index in 1 until keepCount) {
                    val dst = files[index]
                    // A failed copy may leave a draft only in memory after its
                    // source was replaced. Retry it before copying older history.
                    val snapshot = pendingHistory.firstOrNull { it !in slots }
                        ?: pendingHistory.firstOrNull() ?: break
                    val (previousText, sourceTime) = snapshot
                    val displaced = slots[index]
                    // Keep the only copy of a newer pending draft. This slot is
                    // now safe from later writes, so that draft is no longer pending.
                    if (displaced != null && history.indexOf(displaced) in 0 until history.indexOf(snapshot) &&
                        displaced in pendingHistory && slots.count { it == displaced } == 1) {
                        pendingHistory.remove(displaced)
                        continue
                    }
                    // An unreadable/blocked older slot must not stop the current
                    // lyrics from reaching disk. Stage copies to preserve the
                    // destination if a backup copy fails partway through.
                    runCatching {
                        StagedFileWriter.replace(dst, "save-", "Couldn't rotate ${dst.name}") { staged ->
                            staged.writeText(previousText)
                            // Recovery compares snapshots by age when autosave1 is lost.
                            staged.setLastModified(sourceTime)
                        }
                    }.onSuccess {
                        slots[index] = Snapshot(previousText, dst.lastModified())
                        pendingHistory.remove(snapshot)
                    }
                }
            }
            // Never prune the only surviving copy after a failed rotation.
            val retainedHistory = distinctHistory().take(keepCount)
            val retainedSlots = slots.take(keepCount)
            for (index in keepCount until files.size) {
                val snapshot = slots[index]
                if (snapshot != null && snapshot in retainedHistory && snapshot !in retainedSlots) continue
                if (files[index].isFile) files[index].delete()
            }
        }.isSuccess

    private fun writeSnapshot(target: File, content: String, now: () -> Long) {
        // Recovery ranks snapshots by age. Keep new edits ahead of every
        // existing snapshot even after a clock rollback or a same-tick save.
        val projectDir = requireNotNull(target.parentFile) { "Lyric snapshots must have a project directory" }
        val previousTime = projectDir.listFiles().orEmpty().asSequence()
            .filter(::isSnapshotFile)
            .maxOfOrNull { it.lastModified() } ?: 0L
        val savedAt = maxOf(now(), Math.addExact(previousTime, 1L))
        StagedFileWriter.replace(target, "save-", "Couldn't replace ${target.name}") { staged ->
            staged.writeText(content)
            if (!staged.setLastModified(savedAt) || staged.lastModified() <= previousTime) {
                throw IOException("Couldn't preserve the lyric save's order")
            }
        }
    }
}
