package com.prosincerity.ghostwriter.dictionary.data

import com.prosincerity.ghostwriter.dictionary.domain.IpaSearchKeys

/** Keeps search ordering and pagination independent of Android's SQLite implementation. */
internal interface DictionarySearchData {
    val languages: Set<String>
    // A stable key permits reuse. Return null if the current version is unknown.
    fun version(language: String): List<String>? = emptyList()
    suspend fun lookup(word: String, language: String, generateIfMissing: Boolean = false): PronunciationResult?
    suspend fun withSource(language: String, source: DictionarySource, scan: suspend (DictionarySearchRows) -> Unit)
}

internal fun interface DictionarySearchRows {
    suspend fun readWhile(
        sql: String,
        args: Array<String>,
        onRow: suspend (String, String, IpaSearchKeys.Keys) -> Boolean,
    ): Int

    suspend fun read(sql: String, args: Array<String>, onRow: (String, String, IpaSearchKeys.Keys) -> Unit): Int =
        readWhile(sql, args) { word, ipa, keys ->
            onRow(word, ipa, keys)
            true
        }
}

internal class InstalledDictionarySearchData(
    private val installer: DictionaryInstaller,
    private val pronunciations: DictionaryPronunciations,
) : DictionarySearchData {
    override val languages get() = installer.release.languages.keys

    override fun version(language: String): List<String>? = DictionarySource.entries.map { source ->
        // Installs atomically replace a versioned database, including same-tag repairs.
        val file = installer.availableDatabase(language, source)
        if (file == null) "" else {
            val stat = try {
                android.system.Os.stat(file.path)
            } catch (_: android.system.ErrnoException) {
                // A concurrent install or removal may have changed the path.
                return null
            }
            "${file.path}:${stat.st_ino}:${stat.st_size}:${stat.st_mtime}"
        }
    }

    override suspend fun lookup(word: String, language: String, generateIfMissing: Boolean) =
        pronunciations.lookup(word, language, generateIfMissing)

    override suspend fun withSource(
        language: String,
        source: DictionarySource,
        scan: suspend (DictionarySearchRows) -> Unit,
    ) {
        installer.openReadOnly(language, source)?.use { database ->
            database.execSQL("PRAGMA case_sensitive_like = ON")
            scan(DictionarySearchRows { sql, args, onRow ->
                database.readDictionaryRowsWhile(sql, args) { cursor ->
                    onRow(cursor.getString(0), cursor.getString(1), IpaSearchKeys.stored(cursor.getString(2), cursor.getString(3)))
                }
            })
        }
    }
}
