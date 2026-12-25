# Architecture and guides

Use this index to find feature owners and understand project recovery, playback and text rendering.

## Guides

| Task | Guide |
| --- | --- |
| Check scope | [Features](FEATURES.md) |
| Configure the toolchain | [Build setup](SETUP_NOTES.md) |
| Change the app | [Contributor instructions](../AGENTS.md) |
| Verify a change | [Testing](TESTING.md) |
| Package an update | [Releasing](RELEASING.md) |
| Maintain search and downloads | [Dictionaries](DICTIONARIES.md) |
| Update JNI or bundled data | [Native pronunciation engine](ESPEAK_NATIVE.md) |

## Source layout

The `app` module groups Kotlin code by feature under
[`com.prosincerity.ghostwriter`](../app/src/main/java/com/prosincerity/ghostwriter/).
Mirror production packages in `app/src/test` and `app/src/androidTest`.

| Path | Responsibility |
| --- | --- |
| `MainActivity.kt` | [Navigation](adr/0001-navigation-and-settings.md), feature composition and folder selection |
| `projects/` | Home, project information, local files and shared recovery |
| `editor/` | Notepad, edit sessions, save queue and beat import |
| `dictionary/` | Installation, pronunciation lookup, matching and search UI |
| `waveform/` | Peak extraction, cache, timeline, markers and loop geometry |
| `player/` | [Playback service](adr/0002-playback-ownership.md), audio and controls |
| `settings/` | Preferences and settings UI |
| `typography/` | Font discovery, text settings and Compose styles |
| `about/` | Attribution and notices |
| `core/` | Shared file operations, UI components and theme |

Keep feature dependencies acyclic. `waveform` owns `WaveformMarker` and `MarkerLoopRole`.
It can use `core` but must not import `player`, `projects` or `editor`.
`player` can use `waveform` and `core` but must not import `projects` or `editor`.
[Package tests](../scripts/test_package_layout.py) check these boundaries.

## Project storage

[`ProjectStorage`](../app/src/main/java/com/prosincerity/ghostwriter/projects/data/ProjectStorage.kt)
uses `ghostwriter/<UUID>/` under the app's external files directory.
Renaming changes the display title.

Migration gives title-based folders UUID names and preserves snapshot
timestamps. A failed migration leaves the original folder available for retry.

| Project file | Contents |
| --- | --- |
| `lyrics.txt` | Manual save |
| `autosave1.txt` through `autosave10.txt` | Rotating saves, including slots beyond the selected retention count |
| `project.json` | Title, musical details, notes, beat reference, markers and timestamps |
| `beat.<extension>` | Imported MP3, WAV, OGG, FLAC, M4A or AAC audio |
| `.lyric-archive.json` | Archive identity, fingerprint and time of the verified save |
| `.lyric-restore.json` | Original and intended file states for interrupted recovery |

### Editor writes

`ProjectLyricsStorage` reads the newest accessible snapshot, including legacy lyric files.
An empty snapshot counts as a draft. If every candidate fails to read, the editor
reports the failure without saving a blank draft.

`EditorSaveQueue` orders writes per project and survives screen disposal.
Reopening uses pending lyrics and waits for queued metadata or beat changes.
Renames follow queued edits. Deletion disables the project and waits for pending
writes before removing the shared and local copies.

`EditorLyricsSession` rejects writes after its final exit save.
`StagedFileWriter` syncs a temporary file before replacing its destination.
Metadata writes reject malformed existing JSON, including trailing data.

`BeatImportJournal` pairs `.beat-import.tmp` with the intended metadata in
`.beat-import.json`. Replacing `project.json` commits the import.
Recovery publishes the staged audio if the record matches, or discards the
unfinished import. A failed shared save leaves the local assignment intact.

### Shared lyric folder

Connect a folder on Home to enable project actions. `PersistentLyricsStorage`
uses Android's Storage Access Framework. Select `Ghostwriter` directly or choose
a parent folder. The app creates or reuses its `Ghostwriter` subfolder.

Connection verifies a temporary write and read, then saves the folder URI
before importing projects. `DocumentProjectArchive` writes checksummed JSON
snapshots of lyrics and metadata. It reads each new snapshot back before pruning.

| Condition | Recovery |
| --- | --- |
| Missing lyrics | Restore readable snapshots and retain local metadata edits. |
| Newer shared save | Replace a complete local copy only if it still matches its checkpoint. |
| Interrupted restore | `ProjectRestoreJournal` checks file states before resuming. |
| Invalid snapshot contents | Fall back to an older verified snapshot when available. |
| Unreadable project or malformed metadata | Warn about the affected project and continue with other projects. |
| Snapshot read error | Skip backup for that project to avoid uploading stale lyrics. |
| Lost folder permission | Reconnect the folder in Settings. |
| Failed backup of a readable draft | Keep the local copy and show a warning on Home. |

**Before uninstalling**, resolve backup warnings and keep original audio
separately. After reinstalling, grant access to the same folder to recover
project IDs, lyrics and metadata. Reassign beats from the original files.

### Android backup

[`ProjectBackupAgent`](../app/src/main/java/com/prosincerity/ghostwriter/projects/data/ProjectBackupAgent.kt)
uses [`projectBackupFiles`](../app/src/main/java/com/prosincerity/ghostwriter/projects/data/ProjectBackupFiles.kt)
to select settings, lyric text, project metadata, archive checkpoints and lyric
restore journals. Device settings and quota determine backup availability.

Backup excludes beats, staging files, downloaded dictionaries, engine data and
waveform caches. Android backup does not replace shared-folder recovery.

## Playback and waveforms

[Playback ownership](adr/0002-playback-ownership.md) defines the service lifecycle.
`BeatPlayer` inspects audio on the IO dispatcher and uses `MediaPlayer.prepareAsync`.
Only the active request can attach a prepared player.

| Mode | Behavior |
| --- | --- |
| Off | Play to the end once. |
| Whole beat | Repeat the file with `MediaPlayer`. This is the default. |
| Markers | Seek to the loop start and preserve the play or pause state. |

`MarkerLoop.kt` defaults missing boundaries to the start or end of the audio.
The editor rejects empty or reversed ranges. Markers can store frame indices,
sample rates and loop roles.

`MediaExtractor` and `MediaCodec` decode marker audio off the UI thread.
`PcmSource.kt` keeps up to 8 MiB in memory and uses `PcmRingBuffer` for larger data.
`SmoothLoopPlayback` feeds `AudioTrack` through `PcmLoopRenderer`.
Crossfading overlaps up to 3 ms of each repeat to reduce clicks.

`WaveformExtractor` decodes peaks. On API 35 or higher, eligible MP3 streams
can use batch decoding with `c2.android.mp3.decoder`. Failed batches fall back
to single-packet decoding. `WaveformCache` validates peaks under
`waveforms/<UUID>/waveform.dat` in the Android cache directory.

The editor warns before processing audio with a known duration of at least
five minutes. A new import can start playing while the warning is open.
Waveform preparation has no percentage indicator.

## Typography

`SystemFontCatalog` discovers device fonts from API 29. Earlier devices and
failed discovery use the system default. Missing saved font files fall back to
monospace. Justified text uses zero letter spacing without changing the saved value.
