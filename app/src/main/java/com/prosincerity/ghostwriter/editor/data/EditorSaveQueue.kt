package com.prosincerity.ghostwriter.editor.data

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.joinAll

/** Accepted saves survive screen disposal and run in order for each project. */
internal class EditorSaveQueue(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private class Pending(val lyrics: String?, val result: Job, val metadata: Job?)
    private val pending = mutableMapOf<File, Pending>()

    @Synchronized
    fun pendingLyrics(project: File): String? = pending[project]?.lyrics

    /** Reopening can use pending lyrics immediately, but metadata and audio must agree on disk. */
    suspend fun awaitMetadata(project: File) {
        synchronized(this) { pending[project]?.metadata }?.join()
    }

    fun enqueue(
        project: File,
        lyrics: String,
        changesMetadata: Boolean = false,
        save: suspend () -> Boolean,
    ): Deferred<Boolean> =
        submit(project, lyrics, changesMetadata) {
            try {
                save()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }

    /** Beat operations and Home renames share the editor's per-project write order. */
    @Synchronized
    fun <T> submit(
        project: File,
        lyrics: String?,
        changesMetadata: Boolean = true,
        save: suspend () -> T,
    ): Deferred<T> {
        val previous = pending[project]
        val predecessor = previous?.result
        val result = scope.async(start = CoroutineStart.LAZY) {
            predecessor?.join()
            save()
        }
        pending[project] = Pending(
            lyrics ?: previous?.lyrics, result, if (changesMetadata) result else previous?.metadata,
        )
        result.invokeOnCompletion {
            synchronized(this) {
                if (pending[project]?.result === result) pending.remove(project)
            }
        }
        result.start()
        return result
    }

    suspend fun awaitPending(project: File) {
        while (true) {
            val result = synchronized(this) { pending[project]?.result } ?: return
            result.join()
        }
    }

    suspend fun awaitIdle() {
        while (true) {
            val results = synchronized(this) { pending.values.map { it.result } }
            if (results.isEmpty()) return
            results.joinAll()
        }
    }

    companion object {
        val process = EditorSaveQueue()
    }
}
