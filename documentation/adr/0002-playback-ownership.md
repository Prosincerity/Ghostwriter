# ADR 0002 — Give the playback service ownership of the beat

## Context

Writers can leave the editor while a beat plays. Notification, lock-screen
and editor controls must operate on the same transport and loop selection.

## Decision

[BeatPlaybackService](../../app/src/main/java/com/prosincerity/ghostwriter/player/playback/BeatPlaybackService.kt)
owns [BeatPlayer](../../app/src/main/java/com/prosincerity/ghostwriter/player/playback/BeatPlayer.kt)
and the Android media session. The editor binds to the service and can
reattach to the prepared beat without restarting it. Whole-beat looping
is the initial mode.

Normal playback can start while marker audio is being prepared. The player
uses framework media APIs for both paths. Decoded PCM permits frame-based
loop boundaries and a short crossfade without decoding on the render thread.

## Consequences

Leaving the editor unbinds its controls. The service remains responsible
for audio focus, notification updates and stopping playback on task removal.
The two audio paths have independent clocks, so switching between them
cannot guarantee a sample-exact transition. See the
[playback lifecycle](../README.md#playback-and-waveforms) for timing and fallback behavior.
