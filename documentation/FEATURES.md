# Features

This checklist marks features as **Implemented** (checked) or **Planned** (unchecked).

See [project constraints](../AGENTS.md#project-constraints) for non-goals.

## Projects and lyrics

- [x] Create, reopen, rename and delete projects.
- [x] Edit lyrics in a full-screen notepad.
- [x] Save manually, at an interval, on activity stop and on editor exit.
- [x] Configure the autosave interval and number of rotating backups.
- [x] Save lyrics and project information in a [shared folder](README.md#shared-lyric-folder).
- [x] Record tempo, musical key, time signature and notes.
- [x] Preview and apply font, size, line height, letter spacing and alignment across projects.
- [x] Use a dark interface in both Android appearance modes.
- [ ] Show per-line syllable counts in a left gutter independent of bar numbers.
- [ ] Number pairs of lines in a right gutter with an optional muted `|` or `/` separator.
- [ ] Toggle automatic hyphenation and choose a separator.
- [ ] Color matching syllables consistently within a bar.
- [ ] Test counters, hyphenation and rhyme analysis on the JVM and gutter alignment on Android.

## Beats and playback

- [x] Import audio into a project and reassign the beat.
- [x] Play, pause, restart, mute and adjust volume.
- [x] Collapse and reopen the player without losing playback or waveform zoom.
- [x] Control background playback from the notification and lock screen.
- [x] Seek, pan and zoom on the waveform.
- [x] Add, move, rename and delete markers. Assign loop boundaries.
- [x] Switch between [loop modes](README.md#playback-and-waveforms).
- [x] Warn before processing long files. Cancel or retry waveform preparation.
- [x] Provide haptic feedback for transport, marker and deletion actions.
- [ ] Browse and reuse beats from an instrumentals library.
- [ ] Browse project instrumentals in Android Auto.

## Dictionaries

- [x] Download, update and remove pronunciation sources independently.
- [x] Search installed data offline using the [dictionary modes](DICTIONARIES.md#search-modes).
- [ ] Look up word definitions.

## Import, export, and sync

- [ ] Import and export plain text through Android's Storage Access Framework.
  Evaluate `.docx` and `.pdf` separately.
- [ ] Offer optional sync through a user-provided backend or account. Keep local writing and playback available.

## About

- [x] Show project information, source links, licenses and dictionary notices.
