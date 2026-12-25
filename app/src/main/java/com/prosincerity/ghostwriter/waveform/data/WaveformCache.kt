package com.prosincerity.ghostwriter.waveform.data

import com.prosincerity.ghostwriter.core.io.StagedFileWriter

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer

/** Versioned binary peaks; a missing or obsolete cache is decoded again. */
internal object WaveformCache {
    const val MAX_SAMPLES = 100_000
    private const val MAGIC = 0x47574631 // GWF1
    private const val HEADER_BYTES = 8L
    private const val FILE_NAME = "waveform.dat"
    private const val PEAKS_PER_BLOCK = 4096

    fun file(cacheDirectory: File): File = File(cacheDirectory, FILE_NAME)

    fun load(cacheDirectory: File, targetSampleCount: Int): IntArray? {
        if (targetSampleCount !in 1..MAX_SAMPLES) return null
        val cacheFile = file(cacheDirectory)
        // Check before allocating: rejects truncated, trailing, legacy text,
        // and oversized payloads without loading them into memory.
        if (!cacheFile.isFile || cacheFile.length() != HEADER_BYTES + targetSampleCount * 2L) return null
        return runCatching {
            DataInputStream(cacheFile.inputStream()).use { input ->
                if (input.readInt() != MAGIC || input.readInt() != targetSampleCount) return null
                val samples = IntArray(targetSampleCount)
                val block = ByteBuffer.allocate(PEAKS_PER_BLOCK * Short.SIZE_BYTES)
                for (start in samples.indices step PEAKS_PER_BLOCK) {
                    val count = minOf(PEAKS_PER_BLOCK, samples.size - start)
                    input.readFully(block.array(), 0, count * Short.SIZE_BYTES)
                    block.rewind()
                    for (i in start until start + count) {
                        val peak = block.short.toInt() and 0xffff
                        if (peak > 32_768) return null
                        samples[i] = peak
                    }
                }
                if (input.read() == -1) samples else null
            }
        }.getOrNull()
    }

    fun save(cacheDirectory: File, targetSampleCount: Int, amplitudes: IntArray): Boolean {
        if (
            targetSampleCount !in 1..MAX_SAMPLES ||
            amplitudes.size != targetSampleCount ||
            amplitudes.any { it !in 0..32_768 }
        ) return false
        return runCatching {
            check(cacheDirectory.isDirectory || cacheDirectory.mkdirs())
            StagedFileWriter.replace(file(cacheDirectory), "waveform-", "Couldn't replace waveform cache") { staged ->
                DataOutputStream(staged.outputStream()).use { output ->
                    output.writeInt(MAGIC)
                    output.writeInt(targetSampleCount)
                    val block = ByteBuffer.allocate(PEAKS_PER_BLOCK * Short.SIZE_BYTES)
                    for (start in amplitudes.indices step PEAKS_PER_BLOCK) {
                        val end = minOf(start + PEAKS_PER_BLOCK, amplitudes.size)
                        block.rewind()
                        for (i in start until end) block.putShort(amplitudes[i].toShort())
                        output.write(block.array(), 0, block.position())
                    }
                }
            }
        }.isSuccess
    }

    fun invalidate(cacheDirectory: File): Boolean {
        val cacheFile = file(cacheDirectory)
        return !cacheFile.exists() || cacheFile.delete()
    }
}
