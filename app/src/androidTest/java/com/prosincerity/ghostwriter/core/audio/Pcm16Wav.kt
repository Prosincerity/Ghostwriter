package com.prosincerity.ghostwriter.core.audio

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal const val WAV_HEADER_SIZE = 44

/** Mono 8 kHz square wave. Extra frames allow durations between whole milliseconds. */
internal fun writePcm16Wav(
    file: File,
    durationMs: Int,
    extraFrames: Int = 0,
    amplitude: Int = 12_000,
): File {
    val sampleRate = 8_000
    val sampleCount = durationMs * (sampleRate / 1_000) + extraFrames
    val dataSize = sampleCount * Short.SIZE_BYTES
    val wav = ByteBuffer.allocate(WAV_HEADER_SIZE + dataSize).order(ByteOrder.LITTLE_ENDIAN)
    wav.put("RIFF".toByteArray()).putInt(36 + dataSize).put("WAVEfmt ".toByteArray())
    wav.putInt(16).putShort(1).putShort(1).putInt(sampleRate).putInt(sampleRate * Short.SIZE_BYTES)
    wav.putShort(Short.SIZE_BYTES.toShort()).putShort(16).put("data".toByteArray()).putInt(dataSize)

    // Repeat one period in bulk to avoid millions of instrumented sample writes.
    val periodSamples = minOf(sampleCount, 40)
    repeat(periodSamples) { index ->
        wav.putShort(if (index < 20) amplitude.toShort() else (-amplitude).toShort())
    }
    val bytes = wav.array()
    var filledBytes = periodSamples * Short.SIZE_BYTES
    while (filledBytes < dataSize) {
        val copySize = minOf(filledBytes, dataSize - filledBytes)
        bytes.copyInto(bytes, WAV_HEADER_SIZE + filledBytes, WAV_HEADER_SIZE, WAV_HEADER_SIZE + copySize)
        filledBytes += copySize
    }
    file.writeBytes(bytes)
    return file
}
