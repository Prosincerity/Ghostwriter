package com.prosincerity.ghostwriter.core.io

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

internal object StagedFileWriter {
    fun writeText(target: File, content: String) {
        replace(target, "save-", "Couldn't replace ${target.name}") { staged ->
            staged.writeText(content)
        }
    }

    fun replace(
        target: File,
        tempFilePrefix: String,
        replacementFailureMessage: String,
        writeStagedFile: (File) -> Unit,
    ) {
        val staged = File.createTempFile(tempFilePrefix, ".tmp", target.parentFile)
        try {
            writeStagedFile(staged)
            // Writers must close their streams before returning so sync covers the entire file.
            FileOutputStream(staged, true).use { it.fd.sync() }
            if (!staged.renameTo(target)) throw IOException(replacementFailureMessage)
        } finally {
            staged.delete()
        }
    }
}
