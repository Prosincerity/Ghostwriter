# Ghostwriter contributor instructions

## Project constraints

- Keep the Android app offline by default. Use Kotlin, Jetpack Compose and
  Material 3. Do not add AI features or depend on Google Play Services.
- Prefer Android/AOSP APIs and minimize external dependencies. Get explicit
  maintainer approval before replacing simple implementations with larger
  libraries or frameworks. Keep hand-rolled navigation, `SharedPreferences`
  and `org.json` unless explicitly directed otherwise.
- No ads, analytics, telemetry, social features or monetization that compromises
  software freedom. Accounts are limited to [optional sync](documentation/FEATURES.md#import-export-and-sync).

## Working on changes

Work on `dev`. Modify or merge into `main` only on explicit request.

Use the [feature list](documentation/FEATURES.md) to distinguish current
behavior from plans. Organize code by [feature](documentation/README.md#source-layout).
Reserve the root package for navigation and `core/` for shared code. Mirror
production packages in `src/test` and `src/androidTest`.

Keep feature dependencies acyclic. If a package move exposes a cycle, stop
that move and report it. Use `git mv` and update affected package declarations,
imports, manifests, JNI symbols, keep rules, coverage policy and docs together.

Preserve [existing projects and recovery](documentation/README.md#project-storage),
[SDK and ABI support](documentation/SETUP_NOTES.md#requirements) and
[release update compatibility](documentation/RELEASING.md). For dictionary
changes, check the relevant [archive format](documentation/DICTIONARIES.md#release-manifest-and-installation)
or [native engine contract](documentation/ESPEAK_NATIVE.md).

Use the local Graphify skill for `/graphify` requests. Otherwise the graph
is optional for tracing relationships across files. Verify findings against
current sources. For a local code refresh, use `graphify update .` (AST only).

## Verification and commits

- Match checks to the change using [Testing](documentation/TESTING.md#verification-scope).
  For documentation only, review the diff, commands, identifiers and links.
  Skip Gradle and device tests.
- For code, compile and pass the focused checks before committing. Keep
  `./gradlew` quiet and plain unless diagnosing an issue or asked otherwise.
  Wait for Gradle to finish before reviewing results.
- Fix failures caused by the change and rerun affected checks. Report what
  passed, any remaining failures and any required verification blocked or pending.
- Make small, atomic commits. Separate features, fixes, refactors and formatting.
  Use an imperative subject of at most 50 characters with `feat:`, `fix:`,
  `refactor:`, `docs:`, `test:` or `chore:`. Explain non-obvious reasons in the body.
- Leave unrelated changes unstaged and report them. Keep secrets and generated
  output out of commits. Never force-push or amend pushed commits.
