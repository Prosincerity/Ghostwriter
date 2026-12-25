package com.prosincerity.ghostwriter.dictionary.data

import kotlinx.coroutines.ensureActive
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.io.FilterInputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlin.coroutines.coroutineContext

internal const val DICTIONARY_FORMAT_VERSION = 3

internal fun incompatibleDictionaryFormat(version: Int) =
    "Dictionary format $version is incompatible. Download a format $DICTIONARY_FORMAT_VERSION dictionary."

private val sqliteMagic = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
private const val SQLITE_HEADER_BYTES = 100
private const val SQLITE_USER_VERSION_OFFSET = 60

/**
 * Copies an archive into staging on the caller's IO context and closes its streams.
 * Progress counts compressed download bytes; activation and staging cleanup belong to the installer.
 */
internal suspend fun unpackDictionaryArchive(
    source: DictionaryArchiveSource,
    asset: DictionaryAsset,
    staging: File,
    onProgress: suspend (DictionaryDownloadProgress) -> Unit,
) {
    var compressedBytes = 0L
    val digest = MessageDigest.getInstance("SHA-256")
    source.open(asset.url).use { input ->
        val counted = object : FilterInputStream(DigestInputStream(input, digest)) {
            // The outer use owns the download, including when the gzip constructor fails.
            override fun close() = Unit

            override fun read(): Int {
                val value = super.read()
                if (value >= 0) compressedBytes++
                return value
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                val count = super.read(buffer, offset, length)
                if (count > 0) compressedBytes += count
                return count
            }
        }
        GZIPInputStream(counted).use { archive ->
            coroutineContext.ensureActive()
            // Reject incompatible versions before streaming the database into staging.
            val header = ByteArray(SQLITE_HEADER_BYTES)
            DataInputStream(archive).readFully(header)
            if (!header.copyOf(sqliteMagic.size).contentEquals(sqliteMagic)) {
                throw IOException("Dictionary archive does not contain a SQLite database")
            }
            val version = ByteBuffer.wrap(header).getInt(SQLITE_USER_VERSION_OFFSET)
            if (version != DICTIONARY_FORMAT_VERSION) throw IOException(incompatibleDictionaryFormat(version))
            staging.outputStream().buffered().use { output ->
                output.write(header)
                val buffer = ByteArray(64 * 1024)
                var lastReported = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val count = archive.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    if (compressedBytes - lastReported >= 256 * 1024) {
                        onProgress(DictionaryDownloadProgress(
                            compressedBytes.coerceAtMost(asset.sizeBytes), asset.sizeBytes,
                        ))
                        lastReported = compressedBytes
                    }
                }
            }
            // Include any bytes beyond the gzip payload in the published archive hash.
            val trailing = ByteArray(8192)
            while (true) {
                coroutineContext.ensureActive()
                if (counted.read(trailing) < 0) break
            }
        }
    }
    val actual = digest.digest().toHexString()
    check(actual == asset.sha256) { "Dictionary archive SHA-256 does not match the release" }
    check(compressedBytes == asset.sizeBytes) { "Dictionary archive size does not match the release" }
}
