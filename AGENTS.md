# Ghostwriter contributor instructions

Follow these rules when exploring the repository, changing files and verifying work.

## Project constraints

- Keep the Android app offline by default. Use Kotlin, Jetpack Compose and
  Material 3. Do not add AI features or depend on Google Play Services.
- Prefer Android and AOSP APIs. Minimize dependencies. Get explicit maintainer
  approval before replacing simple implementations with larger libraries or frameworks.
- Keep [hand-rolled navigation and `SharedPreferences`](documentation/adr/0001-navigation-and-settings.md)
  and `org.json` unless explicitly directed otherwise.
- Exclude ads, analytics, telemetry, social features and monetization that compromises
  software freedom. Limit accounts to [optional sync](documentation/FEATURES.md#import-export-and-sync).

## Working on changes

Work on `dev`. Modify or merge into `main` only on explicit request.
Check the [feature checklist](documentation/FEATURES.md) for scope.

Follow the [source layout](documentation/README.md#source-layout) for production
and test code. Reserve the root package for navigation. If a package move
exposes a dependency cycle, stop the move and report it.

Use Git's `mv` subcommand for moves. Update affected declarations, imports,
manifests, JNI symbols, keep rules, coverage policy and documentation together.

Preserve [project recovery](documentation/README.md#project-storage),
[SDK and ABI support](documentation/SETUP_NOTES.md#requirements) and
[update compatibility](documentation/RELEASING.md).

For dictionary changes, check the [archive format](documentation/DICTIONARIES.md#release-manifest-and-installation)
or [native engine contract](documentation/ESPEAK_NATIVE.md#runtime-contract) as applicable.

## Verification and commits

- Follow the [verification scope](documentation/TESTING.md#verification-scope)
  for each change. Compile code and pass focused checks before committing.
- Use quiet, plain Gradle output unless diagnosing an issue or asked otherwise.
  Wait for Gradle to finish before reviewing results.
- Fix failures caused by the change and rerun affected checks. Report passes,
  failures and any blocked or pending verification.
- Make small, atomic commits. Separate features, fixes, refactors and formatting.
  Use an imperative subject of at most 50 characters with `feat:`, `fix:`,
  `refactor:`, `docs:`, `test:` or `chore:`. Explain non-obvious reasons in the body.
- Leave unrelated changes unstaged and report them. Keep secrets and generated
  output out of commits. Never force-push or amend pushed commits.

## graphify

When the user types `/graphify`, use the installed graphify skill or instructions
before doing anything else.

If `graphify-out/graph.json` exists, consult the graph before the first grep,
search or source read for a codebase question. Include this rule in every
subagent prompt that explores code. Skip the graph only for questions about
stale or incorrect graph output or when the user explicitly requests it.

Use `graphify-out/wiki/index.md` for broad navigation when available. Start
cross-file questions with a query. Use paths for relationships, explanations
for concepts and sections for Markdown headings.

```sh
graphify query "How does the editor save lyrics?"
graphify path ProjectStorage BeatImportJournal
graphify explain ProjectStorage
graphify section "Project storage"
```

For structural lookups, use targeted `file:line` results. Read only the indicated
source lines. The `callers` lookup cross-checks with `rg`, so skip a second search.

```sh
graphify def recoverBeatImport
graphify callers recoverBeatImport --depth 3
graphify callees recoverBeatImport
graphify chain loadMetadata recoverBeatImport
graphify tests ProjectStorage
graphify importers app/src/main/java/com/prosincerity/ghostwriter/projects/data/ProjectStorage.kt
graphify outline app/src/main/java/com/prosincerity/ghostwriter/projects/data/ProjectStorage.kt
```

Read `graphify-out/GRAPH_REPORT.md` only for broad architecture reviews or
when a query, path or explanation lacks context. Use the graph even when
hooks or incremental updates leave changes in `graphify-out/`.

After code changes, refresh the graph using the AST-only update.

```sh
graphify update .
```

Rebuilds rewrite the entire `graph.json`. Expect large diffs when the graph
is tracked. Do not flag them as churn or suggest skipping rebuilds or hooks.
