# ADR 0001 — Keep navigation and settings lightweight

## Context

Ghostwriter has one activity and a small set of screens. Settings can open
from different places and must return to the originating screen. The app
also stores a small set of preferences shared across projects.

## Decision

[MainActivity](../../app/src/main/java/com/prosincerity/ghostwriter/MainActivity.kt)
holds the current screen in Compose state. Screen values carry the project
ID or return destination where needed.
[Settings](../../app/src/main/java/com/prosincerity/ghostwriter/settings/Settings.kt)
uses Android's `SharedPreferences`. Both choices keep dependencies small.

## Consequences

The [manifest](../../app/src/main/AndroidManifest.xml) handles rotation in
place. Activity recreation and process death reset navigation to Home.
Project recovery therefore works independently of navigation state.

The shared folder URI must be remembered successfully before the connection
is reported as saved. The settings API exposes the result of that write.
