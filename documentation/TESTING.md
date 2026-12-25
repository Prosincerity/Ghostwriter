# Testing

Use this guide to select checks for a change and verify coverage before a merge.

## Verification scope

| Change | Required checks |
| --- | --- |
| Documentation only | Review the diff, commands, identifiers and links. Skip Gradle and devices. |
| App code | Compile the affected variant and run focused JVM tests for testable logic. |
| Android behavior | Run a relevant device method or class for UI, media, storage or permission changes. |
| Package moves | Run the Python tooling tests to check [package boundaries](README.md#source-layout). |
| Merge | Pass the [coverage and merge gate](#coverage-and-merge-gate). |

A test task that compiles the changed code covers compilation. Broaden focused
checks when changes span features. Reuse passing results only while the code
and inputs stay unchanged. The maintainer runs the full suites manually at
session end. Keep full suites and coverage tasks out of routine checks.

## Test design

- Cover observable behavior, boundaries and failure paths. For fixes, reproduce
  the failure with a regression test where possible. Assert call order only when required.
- Prefer JVM tests for independent logic. Use device tests for Android behavior.
  Control time, storage and external inputs. Keep secrets, user data and production endpoints out of fixtures.
- Use idling or `waitUntil` for UI synchronization. Investigate flaky tests.
  Avoid sleeps and retries that hide failures.
- Never weaken, skip or remove a test to get a pass. Document a reason and link
  an issue for disabled tests. Retain reports and record flaky or slow cases by name and duration.

## Checks without a device

Run from the repository root after [build setup](SETUP_NOTES.md).
Select a JVM class with the test filter.

```sh
./gradlew --quiet --console=plain --offline :app:testDebugUnitTest \
  --tests com.prosincerity.ghostwriter.projects.data.ProjectIdentityTest
```

Choose Android test compilation, lint or tooling checks as needed.

```sh
./gradlew --quiet --console=plain --offline :app:assembleDebugAndroidTest
./gradlew --quiet --console=plain --offline :app:lintDebug
python3 -m unittest discover -s scripts -p 'test_*.py'
```

Find JVM reports in `app/build/reports/tests/` and lint reports in
`app/build/reports/`. List JVM tests that took more than three seconds.

```sh
python3 scripts/report_slow_tests.py app/build/test-results
```

## Device access

In Distrobox, use the SDK path below for ADB. Run **every** ADB invocation,
including connected Gradle tasks and scripts that use ADB, with elevated
permission (`sandbox_permissions="require_escalated"`). Sandboxed ADB can crash.
Outside Distrobox, use the SDK from `local.properties`.

Select a connected emulator or device. Pair and connect wireless devices first.

```bash
~/Android/Sdk/platform-tools/adb devices -l
read -r -p 'Device serial: ' ANDROID_SERIAL
export ANDROID_SERIAL
```

Run a focused class with `AndroidJUnitRunner`. Append `#` and a method name to
the class to select one test.

```sh
./gradlew --quiet --console=plain --offline :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.prosincerity.ghostwriter.projects.ui.HomeScreenTest
```

Confirm the selected tests in `app/build/outputs/androidTest-results/connected/`.
Find HTML reports in `app/build/reports/androidTests/connected/`.
Without a device, compile the Android tests and report device verification as
pending. Compilation alone cannot satisfy the merge gate.

### Targeted dictionary probe

Install the debug app and [download the dictionaries](DICTIONARIES.md#use-dictionaries)
first. The opt-in probe uses a separate test package. Running it directly
through ADB preserves the app and installed indexes.

```sh
./gradlew --quiet --console=plain --offline -Pghostwriter.dictionaryProbe=true :app:assembleDebugAndroidTest
~/Android/Sdk/platform-tools/adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
~/Android/Sdk/platform-tools/adb shell am instrument -w \
  -e class com.prosincerity.ghostwriter.dictionary.data.TargetedWordsDictionaryProbeTest \
  -e language de -e cases 'verlief:rief+verschlief,verkauf:kauf' \
  com.prosincerity.ghostwriter.dictionaryprobe/androidx.test.runner.AndroidJUnitRunner
~/Android/Sdk/platform-tools/adb logcat -d -s TargetedDictionaryProbe:I DictionaryBench:I '*:S'
```

| Argument | Meaning |
| --- | --- |
| `language` | Installed language code |
| `mode` | Search mode, default `RHYME` |
| `cases` | Comma-separated `query:expected:excluded` entries. Join words in each optional result list with `+`. |
| `words` | Inspect pronunciations for `+`-separated words instead of searching. |
| `all` | Set to `true` for both complete `DOUBLE_RHYME` sections. Separate constructed components with a space. |
| `benchmark` | Set to `true` and supply `mode:query:page` cases, such as `RHYME:klang:0`. Pages start at zero. |

A bare query reports the first page. The probe searches until it finds all
expected matches or exhausts the results. Exclusions require every page.
Compare `DictionaryBench` times, allocations, counts and hashes on the same
device, build type and installed data.

## Coverage and merge gate

Select a [device](#device-access) and check that `origin/main` is up to date.
Run both full suites and the module gates. Check the merge diff only if
Gradle succeeds.

```sh
./gradlew --quiet --console=plain --offline :app:verifyDebugCoverage &&
python3 scripts/coverage_policy.py \
  --report app=app/build/reports/jacoco/combined/coverage.xml \
  --aggregated-report app/build/reports/testAllSuitesWithDependencies/coverage-report/data/report-data.js \
  --base-ref origin/main
```

Both commands must succeed. Changed executable Kotlin and Java production lines
require 80% coverage. Module gates use weighted counters and skip branch checks
for modules without branches.

| Module | Instructions | Branches |
| --- | --- | --- |
| Default, including `app` | 80% | 70% |
| `domain`, `data`, `parsing`, `logic` and additional `--logic-module` selections | 90% | 85% |

| [Gradle task](../gradle/coverage.gradle.kts) | Report under `app/build/reports/` |
| --- | --- |
| `jacocoDebugUnitReport` | `jacoco/unit/html/index.html` |
| `jacocoDebugAndroidReport` | `jacoco/android/html/index.html` |
| `jacocoDebugCombinedReport` | `jacoco/combined/html/index.html` |
| `testAllSuitesWithDependencies` | `testAllSuitesWithDependencies/coverage-report/index.html` |

Each filtered report writes `coverage.xml` beside `html/`. The dashboard shows
unfiltered data. Verification applies the [coverage policy](../gradle/coverage-policy.json).
Justify threshold changes and new exclusions. Never exclude handwritten logic.
Complete the [release device checks](RELEASING.md#device-checks) before distribution.
