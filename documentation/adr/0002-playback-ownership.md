# ADR 0002 — Playback ownership

This decision keeps the editor, notification and lock screen on the same playback session.

## Decision

[`BeatPlaybackService`](../../app/src/main/java/com/prosincerity/ghostwriter/player/playback/BeatPlaybackService.kt)
owns [`BeatPlayer`](../../app/src/main/java/com/prosincerity/ghostwriter/player/playback/BeatPlayer.kt)
and the Android `MediaSession`. The editor binds to the service and can reattach
to a prepared beat without restarting it.

## Consequences

- Leaving the editor unbinds its controls. Playback can continue in the foreground service.
- Audio focus loss or headphone disconnection can pause playback.
- Removing the task from Recents stops the service. Process death does not restart audio.
- Volume, position and loop mode belong to the session.

Normal playback remains available while the player prepares
[marker audio](../README.md#playback-and-waveforms). If preparation fails,
normal playback continues. The two outputs use independent clocks, so a
handoff cannot guarantee sample-exact timing.
