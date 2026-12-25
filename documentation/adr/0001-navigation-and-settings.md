# ADR 0001 — Navigation and settings

This decision keeps navigation and preference storage small in a single-activity app.

## Decision

[`MainActivity`](../../app/src/main/java/com/prosincerity/ghostwriter/MainActivity.kt)
holds `Screen` values in Compose state. Each destination carries its project ID
or return screen as needed. Settings can return to either Home or the editor.

[`Settings`](../../app/src/main/java/com/prosincerity/ghostwriter/settings/Settings.kt)
stores shared preferences in `ghostwriter_settings` using `SharedPreferences`.
`setPersistentLyricsFolder` returns the result of `commit` so the caller can
detect a failed write.

## Consequences

The [manifest](../../app/src/main/AndroidManifest.xml) handles rotation in place.
Activity recreation and process death reset navigation to Home.
[Project recovery](../README.md#project-storage) runs independently of screen state.
