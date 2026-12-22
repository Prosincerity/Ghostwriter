package com.prosincerity.ghostwriter.player.playback

import com.prosincerity.ghostwriter.player.audio.PcmBeat
import com.prosincerity.ghostwriter.player.audio.PcmBeatDecoder
import com.prosincerity.ghostwriter.player.audio.PcmSources
import com.prosincerity.ghostwriter.player.audio.SmoothLoopPlayback

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.prosincerity.ghostwriter.waveform.domain.WaveformMarker
import com.prosincerity.ghostwriter.waveform.domain.MarkerLoopRange
import com.prosincerity.ghostwriter.waveform.domain.MarkerLoopFrames
import com.prosincerity.ghostwriter.player.domain.PlaybackVolume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** [BeatPlaybackService] owns the player. Editor and media controls share one loop mode. */
class BeatPlayer(
    private val context: Context? = null,
    private val beforePlay: () -> Boolean = { true },
    private val onStateChanged: () -> Unit = {},
    private val onPauseRequested: () -> Unit = {},
) {

    private var player: MediaPlayer? = null
    private var preparation: CompletableDeferred<Boolean>? = null
    private var prepared = false
    private var preparedDurationMs = 0
    private var loadedFile: File? = null
    private var markers: List<WaveformMarker> = emptyList()
    // Retained for the loaded beat, including while MediaPlayer is audible.
    private var cachedPlayback: SmoothLoopPlayback? = null
    private var smoothPlayback: SmoothLoopPlayback? = null
    private var pendingPlayback: SmoothLoopPlayback? = null
    private var handoffPlan: PlaybackHandoff? = null
    private var handoffVersion = -1L
    private var handoffHandler: Handler? = null
    private var handoffTask: Runnable? = null
    private var handoffFadeStartMs: Long? = null
    private var loopPcm: PcmBeat? = null
    private var sourceDurationUs = 0L
    private var loopPreparation: AtomicBoolean? = null
    private var loopWakeLock: PowerManager.WakeLock? = null

    internal val isHandingOff: Boolean get() = pendingPlayback != null

    internal var decodeLoopAudio: (File, File, () -> Boolean) -> PcmBeat = PcmBeatDecoder::decode

    var isPreparingLoop: Boolean by mutableStateOf(false)
        private set
    var sampleRate: Int by mutableIntStateOf(0)
        private set

    /** Reuse the current beat on reattachment. Superseded preparations cannot attach. */
    suspend fun ensureLoaded(beatFile: File): Boolean = withContext(Dispatchers.Main.immediate) {
        if (prepared && loadedFile == beatFile) return@withContext true
        release()
        // Keep the candidate private until preparation succeeds and this request is still current.
        val ready = CompletableDeferred<Boolean>()
        preparation = ready
        var candidate: MediaPlayer? = null
        try {
            val timing = withContext(Dispatchers.IO) inspect@{
                if (!beatFile.isFile) return@inspect null
                val timing = PcmBeatDecoder.audioTiming(beatFile)
                beatFile.inputStream().use { input ->
                    withContext(Dispatchers.Main.immediate) {
                        if (preparation === ready) {
                            val mp = MediaPlayer().also { candidate = it }
                            configure(mp)
                            mp.setOnPreparedListener { ready.complete(true) }
                            mp.setOnErrorListener { _, _, _ -> ready.complete(false); true }
                            mp.setDataSource(input.fd)
                            mp.prepareAsync()
                        }
                    }
                }
                timing
            }
            val mp = candidate ?: return@withContext false
            if (!ready.await() || preparation !== ready) return@withContext false
            mp.setOnPreparedListener(null)
            attach(mp, beatFile, timing)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.e(TAG, "BeatPlayer: failed to load ${beatFile.name}", failure)
            false
        } finally {
            if (preparation === ready) preparation = null
            if (candidate !== player) candidate?.release()
        }
    }

    /** True if a beat file is loaded and [MediaPlayer] is prepared. */
    val isReady: Boolean get() = prepared

    val isPlaying: Boolean get() = smoothPlayback?.isPlaying ?: (player?.isPlaying == true)

    /** Whole-beat looping is the default across the editor and media controls. */
    private var selectedLoopMode: BeatLoopMode by mutableStateOf(BeatLoopMode.WHOLE_BEAT)
    val loopMode: BeatLoopMode get() = selectedLoopMode

    val isLooping: Boolean get() = loopMode != BeatLoopMode.OFF

    /** Playback volume, from silent (0f) to full volume (1f). */
    val volume: Float get() = volumeState.level
    private var volumeState = PlaybackVolume()

    /** Position in milliseconds, or zero before preparation. */
    val currentPositionMs: Int
        get() = if (!prepared) 0 else
            smoothPlayback?.currentPositionMs ?: (player?.currentPosition ?: 0)

    /** Duration in milliseconds, zero before preparation or negative if unknown. */
    val durationMs: Int
        get() = when {
            !prepared -> 0
            preparedDurationMs > 0 -> preparedDurationMs
            else -> player?.duration ?: 0
        }

    /**
     * Synchronously replace the current beat without starting playback. A failed load returns
     * false and leaves the player unprepared.
     */
    fun load(beatFile: File): Boolean {
        release()
        if (!beatFile.isFile) return false
        return runCatching {
            val mp = MediaPlayer().also { player = it }
            configure(mp)
            mp.setDataSource(beatFile.absolutePath)
            mp.prepare()
            attach(mp, beatFile, PcmBeatDecoder.audioTiming(beatFile))
            true
        }.onFailure { e ->
            Log.e(TAG, "BeatPlayer: failed to load ${beatFile.name}", e)
            release()
        }.getOrDefault(false)
    }

    private fun configure(mp: MediaPlayer) {
        mp.setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        context?.let { mp.setWakeMode(it, PowerManager.PARTIAL_WAKE_LOCK) }
    }

    private fun attach(mp: MediaPlayer, beatFile: File, timing: Pair<Int, Long>?) {
        mp.setOnCompletionListener {
            if (player !== mp) return@setOnCompletionListener
            if (pendingPlayback != null) completeHandoff(playing = false)
            onStateChanged()
        }
        mp.setOnSeekCompleteListener { if (player === mp) onStateChanged() }
        mp.setOnErrorListener { _, _, _ ->
            if (player === mp) release()
            true
        }
        mp.isLooping = isLooping
        mp.setVolume(volume, volume)
        // Local beats have a fixed duration. Avoid a native call on every
        // position poll, but keep querying if the decoder has no duration yet.
        preparedDurationMs = mp.duration
        player = mp
        prepared = true
        loadedFile = beatFile
        sampleRate = timing?.first ?: 0
        sourceDurationUs = timing?.second ?: 0
        onStateChanged()
    }

    /** Start prepared audio only if the `beforePlay` callback grants the request. */
    fun play() {
        if (!prepared || isPlaying || !beforePlay()) return
        // An explicit play retries preparation after a transient decoder/storage failure.
        if (cachedPlayback == null && !isPreparingLoop && hasMarkerLoop()) setMarkers(markers)
        when {
            smoothPlayback != null -> smoothPlayback?.play()
            else -> player?.start()
        }
        updateLoopWakeLock()
        onStateChanged()
    }

    /** Notify the owner even when paused so a user pause can cancel resumption on focus gain. */
    fun pause() {
        onPauseRequested()
        if (pendingPlayback != null) completeHandoff(playing = false)
        smoothPlayback?.pause()
        player?.takeIf { it.isPlaying }?.pause()
        updateLoopWakeLock()
        onStateChanged()
    }

    fun togglePlayPause() {
        if (isPlaying) pause() else play()
    }

    /**
     * Ignore seeks before preparation. Otherwise clamp [positionMs] to `0..durationMs`.
     * @throws IllegalArgumentException if the prepared player reports a negative duration.
     */
    fun seekTo(positionMs: Int) {
        if (!prepared) return
        val clamped = positionMs.coerceIn(0, durationMs)
        when {
            pendingPlayback != null -> completeHandoff(isPlaying, clamped, continuation = false)
            smoothPlayback != null -> smoothPlayback?.seekTo(clamped)
            else -> player?.seekTo(clamped)
        }
        onStateChanged()
    }

    /** Cycle Off -> Whole beat -> Markers -> Off from any playback control. */
    fun toggleLoop(): BeatLoopMode {
        setLoopMode(loopMode.next())
        return loopMode
    }

    fun setLoopMode(mode: BeatLoopMode) {
        if (mode == loopMode) return
        selectedLoopMode = mode
        if (mode == BeatLoopMode.MARKERS) {
            player?.isLooping = true
            val startMs = if (sampleRate > 0) {
                MarkerLoopFrames.fromDurationUs(markers, sampleRate,
                    sourceDurationUs.takeIf { it > 0 } ?: durationMs.toLong() * 1000)
                    ?.let { it.start * 1000 / sampleRate } ?: 0
            } else MarkerLoopRange.fromMarkers(markers, durationMs.toLong())?.startMs ?: 0
            seekTo(startMs.toInt())
            // MediaPlayer seeks asynchronously; cached PCM must use the requested
            // start rather than reading the previous MediaPlayer position back.
            if (cachedPlayback != null) activateCachedPlayback(startMs.toInt())
            else setMarkers(markers)
        } else {
            useNormalPlayback()
            player?.isLooping = mode == BeatLoopMode.WHOLE_BEAT
        }
        onStateChanged()
    }

    /** Return to MediaPlayer, retaining decoded PCM and its paused output for reuse. */
    private fun useNormalPlayback() {
        val position = currentPositionMs
        val playing = isPlaying
        val hadSmoothPlayback = smoothPlayback != null
        cancelHandoffCallbacks()
        pendingPlayback?.pause()
        pendingPlayback = null
        handoffPlan = null
        smoothPlayback?.pause()
        smoothPlayback = null
        if (cachedPlayback != null) {
            prepareCachedMarkers()
            isPreparingLoop = false
        }
        player?.setVolume(volume, volume)
        if (hadSmoothPlayback) {
            player?.seekTo(position.coerceIn(0, durationMs))
            if (playing) player?.start()
        }
        updateLoopWakeLock()
    }

    /** Clamp volume to `0f..1f`. Ignore NaN and preserve the last audible level for unmuting. */
    fun setVolume(volume: Float) {
        if (volume.isNaN()) return
        volumeState = volumeState.withLevel(volume)
        applyVolume()
        smoothPlayback?.setVolume(this.volume)
    }

    private fun hasMarkerLoop(): Boolean = hasValidMarkerLoop(markers)

    /** Editor validation and preparation must use the same audio boundaries. */
    internal fun hasValidMarkerLoop(value: List<WaveformMarker>): Boolean {
        loopPcm?.let { return MarkerLoopFrames.fromMarkers(value, it.sampleRate, it.frames) != null }
        return if (sampleRate > 0) MarkerLoopFrames.fromDurationUs(value, sampleRate,
            sourceDurationUs.takeIf { it > 0 } ?: durationMs.toLong() * 1000) != null
        else MarkerLoopRange.fromMarkers(value, durationMs.toLong()) != null
    }

    private fun markerFrames(): MarkerLoopFrames? = loopPcm?.let {
        MarkerLoopFrames.fromMarkers(markers, it.sampleRate, it.frames)
    }

    /** Keep marker pages and the next loop start ready without making PCM audible. */
    private fun prepareCachedMarkers() {
        val next = cachedPlayback ?: return
        val range = markerFrames()
        next.configure(range, looping = true)
        next.seekTo(((range?.start ?: 0) * 1000 / sampleRate).toInt())
    }

    private fun activateCachedPlayback(positionMs: Int = currentPositionMs) {
        val next = cachedPlayback ?: return
        next.configure(markerFrames(), isLooping)
        next.seekTo(positionMs, continueFromCurrentPosition = true)
        if (isPlaying) {
            next.setVolume(0f)
            pendingPlayback = next
            planHandoff(next)
        } else {
            next.setVolume(volume)
            smoothPlayback = next
            isPreparingLoop = false
        }
    }

    /** Valid markers can start PCM preparation before marker mode is selected. */
    fun setMarkers(value: List<WaveformMarker>) {
        if (!prepared) return
        markers = value.toList()
        smoothPlayback?.let { it.configure(markerFrames(), isLooping); return }
        pendingPlayback?.let {
            it.configure(markerFrames(), isLooping)
            if (handoffFadeStartMs == null) planHandoff(it)
            return
        }
        cachedPlayback?.let {
            if (loopMode == BeatLoopMode.MARKERS) activateCachedPlayback()
            else prepareCachedMarkers()
            return
        }
        if (!hasMarkerLoop() || isPreparingLoop) return
        val source = loadedFile ?: return
        val directory = context?.cacheDir ?: source.parentFile ?: return
        val cancelled = AtomicBoolean(false)
        loopPreparation = cancelled
        isPreparingLoop = true
        updateLoopWakeLock()
        onStateChanged()
        val main = Handler(Looper.getMainLooper()).also { handoffHandler = it }
        Thread({
            val decoded = runCatching {
                val pcm = decodeLoopAudio(source, directory, cancelled::get)
                try { Pair(pcm, PcmSources.prepare(pcm, cancelled::get)) }
                catch (problem: Exception) { pcm.file.delete(); throw problem }
            }
            main.post {
                if (cancelled.get() || loopPreparation !== cancelled) {
                    decoded.getOrNull()?.second?.close()
                    return@post
                }
                decoded.onSuccess { (pcm, audio) ->
                    loopPcm = pcm
                    sampleRate = pcm.sampleRate
                    lateinit var next: SmoothLoopPlayback
                    next = SmoothLoopPlayback(
                        pcm, audio, currentPositionMs, markerFrames(), true, 0f,
                        continueFromCurrentPosition = true,
                        onPrimed = { version -> scheduleHandoff(next, version) },
                        onOutputStarted = { beginHandoffBlend(next) },
                        onStateChanged = {
                            if (!cancelled.get() && loopPreparation === cancelled) { updateLoopWakeLock(); onStateChanged() }
                        },
                        onFailure = { failure ->
                            if (!cancelled.get() && loopPreparation === cancelled) {
                                Log.e(TAG, "Smooth loop playback failed", failure)
                                if (smoothPlayback !== next) {
                                    cancelHandoffCallbacks()
                                    next.close()
                                    cachedPlayback = null
                                    pendingPlayback = null
                                    loopPcm = null
                                    loopPreparation = null
                                    isPreparingLoop = false
                                    applyVolume()
                                    onStateChanged()
                                } else release()
                                context?.let { Toast.makeText(it, "Couldn't play loop audio", Toast.LENGTH_LONG).show() }
                            }
                        },
                    )
                    cachedPlayback = next
                    if (loopMode == BeatLoopMode.MARKERS) {
                        activateCachedPlayback()
                    } else {
                        prepareCachedMarkers()
                        isPreparingLoop = false
                    }
                }.onFailure { failure ->
                    loopPreparation = null
                    isPreparingLoop = false
                    Log.e(TAG, "Couldn't prepare loop audio", failure)
                    context?.let { Toast.makeText(it, "Couldn't prepare smooth loop audio", Toast.LENGTH_LONG).show() }
                }
                updateLoopWakeLock()
                onStateChanged()
            }
        }, "Beat loop decoder").apply { isDaemon = true; start() }
    }

    private fun cancelHandoffCallbacks() {
        handoffTask?.let { handoffHandler?.removeCallbacks(it) }
        handoffTask = null
        handoffFadeStartMs = null
    }

    private fun planHandoff(next: SmoothLoopPlayback) {
        if (pendingPlayback !== next) return
        cancelHandoffCallbacks()
        if (player?.isPlaying != true) { completeHandoff(playing = false); return }
        val plan = PlaybackHandoff.plan(currentPositionMs, durationMs, isLooping, SystemClock.uptimeMillis())
        handoffPlan = plan
        handoffVersion = next.prepareContinuation(plan.positionMs)
    }

    private fun scheduleHandoff(next: SmoothLoopPlayback, version: Long) {
        if (pendingPlayback !== next || version != handoffVersion) return
        val plan = handoffPlan ?: return
        val task = Runnable {
            if (pendingPlayback !== next || version != handoffVersion) return@Runnable
            if (player?.isPlaying != true) { completeHandoff(playing = false); onStateChanged(); return@Runnable }
            if (!plan.isAligned(currentPositionMs, durationMs, isLooping, SystemClock.uptimeMillis()) ||
                !next.startPrepared(version)) {
                planHandoff(next) // A slow prefetch or delayed callback must not replay stale audio.
            }
        }
        handoffTask = task
        handoffHandler?.postAtTime(task, plan.startAtMs)
    }

    private fun beginHandoffBlend(next: SmoothLoopPlayback) {
        if (pendingPlayback !== next || handoffFadeStartMs != null || !next.isPlaying) return
        if (player?.isPlaying != true) { completeHandoff(playing = false); onStateChanged(); return }
        handoffFadeStartMs = SystemClock.uptimeMillis()
        val task = object : Runnable {
            override fun run() {
                if (pendingPlayback !== next) return
                if (!next.isPlaying) {
                    // Restore the audible player immediately while the output's
                    // completion/failure callback resolves the pending handoff.
                    cancelHandoffCallbacks()
                    applyVolume()
                    return
                }
                applyVolume()
                if (handoffProgress() >= 1f) {
                    completeHandoff(playing = true)
                    updateLoopWakeLock()
                    onStateChanged()
                } else handoffHandler?.postDelayed(this, 5)
            }
        }
        handoffTask = task
        task.run()
    }

    private fun handoffProgress(): Float = handoffFadeStartMs?.let {
        ((SystemClock.uptimeMillis() - it) / 30f).coerceIn(0f, 1f)
    } ?: 0f

    private fun applyVolume() {
        val progress = if (pendingPlayback != null) handoffProgress() else 0f
        val oldVolume = volume * (1f - progress)
        player?.setVolume(oldVolume, oldVolume)
        pendingPlayback?.setVolume(volume * progress)
    }

    /** Pause/seek cancels the blend; normal completion preserves the primed output. */
    private fun completeHandoff(playing: Boolean, positionMs: Int? = null, continuation: Boolean = true) {
        val next = pendingPlayback ?: return
        val position = positionMs ?: currentPositionMs
        cancelHandoffCallbacks()
        if (!playing || positionMs != null) {
            next.pause()
            next.seekTo(position, continueFromCurrentPosition = continuation)
        }
        player?.takeIf { it.isPlaying }?.pause()
        player?.setVolume(volume, volume)
        next.setVolume(volume)
        smoothPlayback = next
        pendingPlayback = null
        handoffPlan = null
        isPreparingLoop = false
        if (playing && positionMs != null) next.play()
        updateLoopWakeLock()
    }

    private fun updateLoopWakeLock() {
        if (isPlaying && smoothPlayback != null) {
            if (loopWakeLock == null) loopWakeLock = context?.getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Ghostwriter:marker-loop")
                ?.apply { setReferenceCounted(false) }
            @Suppress("WakelockTimeout") // Released on pause, completion, errors and service destruction.
            if (loopWakeLock?.isHeld == false) loopWakeLock?.acquire()
        } else if (loopWakeLock?.isHeld == true) loopWakeLock?.release()
    }

    /** Mutes or restores the last audible level, even if the controls are recreated. */
    fun toggleMute() {
        setVolume(volumeState.toggleMute().level)
    }

    /**
     * Release both playback paths and cancel preparation. Unbinding alone keeps started audio
     * playing.
     */
    fun release() {
        // release() already stops playback; querying/stopping first can throw
        // in an error state and prevent native resources from being released.
        val pending = preparation
        preparation = null
        pending?.complete(false)
        val previousPlayer = player
        loopPreparation?.set(true)
        loopPreparation = null
        isPreparingLoop = false
        markers = emptyList()
        cancelHandoffCallbacks()
        pendingPlayback = null
        handoffPlan = null
        smoothPlayback = null
        cachedPlayback?.close()
        cachedPlayback = null
        loopPcm = null
        sourceDurationUs = 0
        sampleRate = 0
        if (loopWakeLock?.isHeld == true) loopWakeLock?.release()
        player = null
        prepared = false
        preparedDurationMs = 0
        loadedFile = null
        val _ = runCatching { previousPlayer?.release() }
        onStateChanged()
    }

    private companion object {
        private const val TAG = "BeatPlayer"
    }
}
