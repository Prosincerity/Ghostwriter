package com.prosincerity.ghostwriter.player.playback

/** Main-thread audio-focus decisions, shared by the service's player and focus callbacks. */
internal class PlaybackFocusState {
    var hasFocus = false
        private set
    var resumeOnFocusGain = false
        private set

    fun onPlaybackRequested() {
        resumeOnFocusGain = false
    }

    fun onRequestResult(granted: Boolean) {
        hasFocus = granted
    }

    fun onTransientLoss(wasPlaying: Boolean) {
        hasFocus = false
        resumeOnFocusGain = resumeOnFocusGain || wasPlaying
    }

    /** Returns whether the interrupted beat should resume. */
    fun onGain(): Boolean {
        // Ignore late gains after pause or release so the next play must request focus again.
        if (!resumeOnFocusGain) return false
        hasFocus = true
        resumeOnFocusGain = false
        return true
    }

    fun onPauseRequested() {
        resumeOnFocusGain = false
    }

    fun onAbandoned() {
        hasFocus = false
    }

    // Dropping foreground status during an interruption can prevent a background
    // service from restarting when focus returns (or let Android stop it first).
    fun shouldKeepForeground(playing: Boolean): Boolean = playing || resumeOnFocusGain
}
