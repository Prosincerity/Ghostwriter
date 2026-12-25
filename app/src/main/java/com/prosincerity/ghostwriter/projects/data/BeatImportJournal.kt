package com.prosincerity.ghostwriter.projects.data

import com.prosincerity.ghostwriter.core.io.StagedFileWriter
import java.io.File
import java.io.IOException
import org.json.JSONObject

/**
 * The atomic project.json replacement commits the import. The old beat stays playable
 * until then. Both publication and cleanup can be repeated after process death.
 */
internal class BeatImportJournal(private val project: File) {
    private val record = File(project, ".beat-import.json")
    val audio = File(project, ".beat-import.tmp")
    val exists: Boolean get() = record.isFile

    fun prepare(metadata: String) = StagedFileWriter.writeText(record, metadata)

    fun publish(metadataFile: File): File? {
        val expected = record.readText()
        if (!metadataFile.exists() || metadataFile.readText() != expected) {
            discard()
            return null
        }
        val name = try {
            JSONObject(expected).getString("beatFile")
        } catch (failure: org.json.JSONException) {
            throw IOException("Couldn't read the pending beat assignment", failure)
        }
        if (ProjectStorage.SUPPORTED_AUDIO_EXTENSIONS.none { name == "beat.$it" }) {
            throw IOException("Invalid pending beat filename")
        }
        val destination = File(project, name)
        if (destination.isDirectory) throw IOException("Beat destination is a directory")
        if (audio.exists() && (!audio.isFile || audio.length() == 0L || !audio.renameTo(destination))) {
            throw IOException("Couldn't publish the selected beat")
        }
        if (!destination.isFile || destination.length() == 0L) throw IOException("Missing imported beat")
        return destination
    }

    fun discard() {
        clear()
        audio.delete()
    }

    fun clear() {
        if (record.exists() && !record.delete()) throw IOException("Couldn't finish beat import")
    }
}
