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

## graphify

This project has a knowledge graph at graphify-out/ with god nodes, community structure, and cross-file relationships.

When the user types `/graphify`, use the installed graphify skill or instructions before doing anything else.

Rules:
- When graphify-out/graph.json exists, use the graph before your first grep, search or source-file read for a codebase question, and put this rule in every subagent prompt that explores code. For a precise structural lookup, run a terse `file:line` command — `graphify def NAME`, `graphify callers NAME` / `graphify callees NAME` (add `--depth 3` for callers of callers), `graphify chain FROM TO`, `graphify importers FILE`, `graphify tests NAME`, or `graphify outline FILE`; `callers` already cross-checks with rg, so do not grep again to confirm. Use `graphify query "<question>"` for a broad question about how a feature spans files. Read raw files only for the lines these commands point to. Use `graphify path "<A>" "<B>"` for relationships and `graphify explain "<concept>"` for focused concepts. When the answer is under a Markdown heading, `graphify section "<heading>"` prints that section's text, so the .md need not be opened. These return a scoped subgraph, usually much smaller than GRAPH_REPORT.md or raw grep output.
- Dirty graphify-out/ files are expected after hooks or incremental updates; dirty graph files are not a reason to skip graphify. Only skip graphify if the task is about stale or incorrect graph output, or the user explicitly says not to use it.
- If graphify-out/wiki/index.md exists, use it for broad navigation instead of raw source browsing.
- Read graphify-out/GRAPH_REPORT.md only for broad architecture review or when query/path/explain do not surface enough context.
- After modifying code, run `graphify update .` to keep the graph current (AST-only, no API cost).
- A committed graphify-out/graph.json is rewritten whole on every build, so a large diff to it in a pull request is expected. Do not flag it as churn or suggest skipping the graph rebuild or its hooks.
