package com.prosincerity.ghostwriter.player.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.prosincerity.ghostwriter.waveform.data.WaveformExtractor
import com.prosincerity.ghostwriter.waveform.domain.PcmEncoding
import com.prosincerity.ghostwriter.waveform.domain.PcmFormat
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.CancellationException

internal data class PcmBeat(val file: File, val sampleRate: Int, val channels: Int, val frames: Long) {
    val bytesPerFrame: Int get() = channels * 2
}

/** Temporary, disk-backed PCM keeps long beats out of the Java heap. Run off the UI thread. */
internal object PcmBeatDecoder {
    fun sampleRate(source: File): Int {
        return audioTiming(source)?.first ?: 0
    }

    /**
     * Return the first audio track's sample rate in Hz and duration in microseconds. Missing
     * duration maps to zero. Return null if the track or rate is unavailable.
     */
    fun audioTiming(source: File): Pair<Int, Long>? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(source.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            val format = extractor.getTrackFormat(track)
            Pair(format.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L)
        } catch (_: Exception) { null } finally { extractor.release() }
    }

    fun decode(source: File, cacheDirectory: File, cancelled: () -> Boolean): PcmBeat {
        val output = File.createTempFile("beat-loop-", ".pcm", cacheDirectory)
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var started = false
        var succeeded = false
        try {
            extractor.setDataSource(source.absolutePath)
            val index = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("No audio track")
            val input = extractor.getTrackFormat(index)
            val durationUs = if (input.containsKey(MediaFormat.KEY_DURATION)) input.getLong(MediaFormat.KEY_DURATION) else 0L
            // For raw audio this key describes the input samples, not an output request.
            if (input.getString(MediaFormat.KEY_MIME) != "audio/raw") {
                input.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            }
            extractor.selectTrack(index)
            val decoder = MediaCodec.createDecoderByType(requireNotNull(input.getString(MediaFormat.KEY_MIME)))
            codec = decoder
            decoder.configure(input, null, null, 0)
            decoder.start()
            started = true
            var format = input
            var sampleRate = 0
            var channels = 0
            var inputEnded = false
            var outputEnded = false
            val conversion = Pcm16Conversion()
            val info = MediaCodec.BufferInfo()
            val progress = WaveformExtractor.DecoderProgressGuard()
            RandomAccessFile(output, "rw").use { pcm ->
                while (!outputEnded) {
                    if (cancelled()) throw CancellationException("Loop preparation cancelled")
                    var madeProgress = false
                    if (!inputEnded) {
                        val inputIndex = decoder.dequeueInputBuffer(10_000)
                        if (inputIndex >= 0) {
                            madeProgress = true
                            val buffer = requireNotNull(decoder.getInputBuffer(inputIndex)).apply { clear() }
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                decoder.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEnded = true
                            } else {
                                decoder.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    when (val outputIndex = decoder.dequeueOutputBuffer(info, 10_000)) {
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { format = decoder.outputFormat; madeProgress = true }
                        MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                        else -> if (outputIndex >= 0) {
                            madeProgress = true
                            try {
                                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                    val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                    val channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                                    require(rate > 0 && channelCount in 1..8)
                                    require(sampleRate == 0 || (rate == sampleRate && channelCount == channels)) {
                                        "Audio format changed during decoding"
                                    }
                                    sampleRate = rate
                                    channels = channelCount
                                    val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING))
                                        format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                                    appendDecodedBuffer(pcm, requireNotNull(decoder.getOutputBuffer(outputIndex)),
                                        info.offset, info.size, info.presentationTimeUs, rate, channels, encoding, conversion)
                                }
                                outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            } finally {
                                decoder.releaseOutputBuffer(outputIndex, false)
                            }
                        }
                    }
                    progress.record(madeProgress)
                }
                require(sampleRate > 0 && channels > 0 && pcm.length() > 0) { "No decoded audio" }
                val trimmedFrames = trimToDuration(pcm, sampleRate, channels, durationUs)
                succeeded = true
                return PcmBeat(output, sampleRate, channels, trimmedFrames)
            }
        } finally {
            if (started) {
                val _ = runCatching { codec?.stop() }
            }
            val _ = runCatching { codec?.release() }
            extractor.release()
            if (!succeeded) output.delete()
        }
    }

    internal fun appendDecodedBuffer(
        pcm: RandomAccessFile,
        decoded: ByteBuffer,
        offset: Int,
        size: Int,
        presentationTimeUs: Long,
        rate: Int,
        channels: Int,
        encoding: Int,
        conversion: Pcm16Conversion,
    ) {
        val pcmEncoding = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> PcmEncoding.PCM_16BIT
            AudioFormat.ENCODING_PCM_FLOAT -> PcmEncoding.PCM_FLOAT
            AudioFormat.ENCODING_PCM_8BIT -> PcmEncoding.PCM_8BIT
            else -> throw IllegalArgumentException("Unsupported decoder PCM format")
        }
        val count = conversion.convertBuffer(
            decoded, offset, size, presentationTimeUs, PcmFormat(channels, rate, pcmEncoding),
        )
        pcm.write(conversion.data, 0, count)
    }

    internal fun trimToDuration(pcm: RandomAccessFile, sampleRate: Int, channels: Int, durationUs: Long): Long {
        val trimmedFrames = Pcm16Conversion.trimmedFrames(pcm.length(), sampleRate, channels, durationUs)
        pcm.setLength(trimmedFrames * channels * 2)
        return trimmedFrames
    }
}
