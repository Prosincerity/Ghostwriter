# Testing

This guide defines verification scope, test design, device access, and coverage gates.

## Verification scope

Run checks locally and headlessly, using offline mode once dependencies and
SDK components are cached. Choose checks that exercise the changed behavior.
A test task that compiles the affected code also covers compilation.

| Change | Required checks |
| --- | --- |
| Documentation only | Review the diff, commands, identifiers and links. Skip Gradle and devices. |
| App code | Compile the affected variant and run the relevant JVM tests for testable logic. |
| Android behavior such as media, SAF, Compose UI or permissions | Run a relevant device method or class. See [device access](#device-access) for the fallback. |
| Merge | Pass [both full suites, combined and aggregated module gates, and changed-line coverage](#coverage-and-merge-gate). |

Broaden JVM testing when a change affects multiple features or focused tests
cannot establish the impact. Reuse passing results while the code and relevant
inputs are unchanged. Reserve full device and coverage runs for the merge gate
unless the task calls for them. [Release checks](RELEASING.md#device-checks)
still apply before distribution.

## Test design

- Cover new behavior and relevant boundaries or failure paths. For fixes,
  add a regression test and confirm it detects the original bug where feasible.
  Assert observable outcomes, including call order only when it is contractual.
- Prefer JVM tests for UI-independent logic. Use device tests for Android
  behavior. Isolate time, storage and external inputs. Keep fixtures free of
  secrets, user data and production endpoints.
- Synchronize UI tests with idling or `waitUntil`. Investigate flaky tests
  instead of masking failures with sleeps or retries. Never skip, weaken or remove
  a failing test to get a pass. Disabled tests need a reason and linked issue.
- Retain test and coverage reports. Report flaky tests and identify slow tests
  by name and measured duration when investigating runtime.

## Checks without a device

Run from the repository root. Focused example:

```sh
./gradlew --offline :app:testDebugUnitTest --tests '*ProjectStorageTest*'
```

Full JVM suite and Android test compilation:

```sh
./gradlew --offline :app:testDebugUnitTest
./gradlew --offline :app:assembleDebugAndroidTest
```

Run static analysis when relevant:

```sh
./gradlew --offline :app:lintDebug
```

Tooling checks and slow-test reporting:

```sh
python3 -m unittest discover -s scripts -p 'test_*.py'
python3 scripts/report_slow_tests.py app/build/test-results
```

For package moves, `scripts/test_package_layout.py` checks feature paths,
dependency cycles and the waveform/player ownership boundaries in the
[source layout](README.md#source-layout).

JVM results are in `app/build/test-results/` and `app/build/reports/tests/`.
Lint reports are in `app/build/reports/`.

## Device access

In Distrobox, invoke ADB only through the SDK path below. Every ADB command and
every tool invoking ADB, including connected Gradle tasks, requires elevated
execution permission (`sandbox_permissions="require_escalated"`). Sandboxed
ADB can crash in this environment.

Select an already connected emulator or physical device. Replace
`DEVICE_SERIAL` with its serial from the list.

```sh
~/Android/Sdk/platform-tools/adb devices -l
export ANDROID_SERIAL='DEVICE_SERIAL'
```

Wireless debugging must already be paired and connected. Outside Distrobox,
use ADB from the SDK configured in `local.properties`. If no device is available,
compile the Android tests and report device verification as pending.
Compilation alone cannot satisfy the merge gate.

Focused example; append `#methodName` to the class value to select a method:

```sh
./gradlew --offline :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.prosincerity.ghostwriter.projects.ui.HomeScreenTest
```

Confirm the selected classes in `app/build/outputs/androidTest-results/connected/`.
Android HTML reports are in `app/build/reports/androidTests/connected/`.
The suite uses `AndroidJUnitRunner`, Espresso, and Compose UI testing.

### Targeted dictionary probe

`TargetedWordsDictionaryProbeTest` checks the dictionaries already installed in
the debug app. Build it with `-Pghostwriter.dictionaryProbe=true`. The ordinary
Android test APK omits the probe, and the opt-in APK uses a separate test
package so both can be installed together.

With the debug app and the selected language dictionaries installed, run the
probe directly through ADB. This keeps the app and its dictionary data on the
device after instrumentation.

```sh
./gradlew --offline -Pghostwriter.dictionaryProbe=true :app:assembleDebugAndroidTest
~/Android/Sdk/platform-tools/adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
~/Android/Sdk/platform-tools/adb shell am instrument -w \
  -e class com.prosincerity.ghostwriter.dictionary.data.TargetedWordsDictionaryProbeTest \
  -e language de -e cases 'verlief:rief+verschlief,verkauf:kauf' \
  com.prosincerity.ghostwriter.dictionaryprobe/androidx.test.runner.AndroidJUnitRunner
~/Android/Sdk/platform-tools/adb logcat -d -s TargetedDictionaryProbe:I '*:S'
```

Separate cases with commas and words within a case with `+`. Each case takes
`query:expected:excluded`. Both result lists are optional. A bare query reports
the first page. Expected matches are checked until found or the results end.
Excluded matches are checked across all pages. The default mode is `RHYME`.
Pass `-e mode ASSONANCE` to compare vowel-based matches.
For `-e mode DOUBLE_RHYME`, write constructed pairs with a space, such as
`nase brech:straße sprech+waren frech`. The probe also reports the dictionary
pronunciations and the actual result containing each requested component.
It reports the clean and loose sections individually. To inspect stored
pronunciations without running a search, pass `-e words 'word+word'` instead of
`-e cases`. Use `-e all true` in Double rhyme mode to check both complete
sections in one search while reporting each requested match's page.

For a performance comparison, use the same device, installed data and build
type for both runs. Pass `-e benchmark true -e cases 'RHYME:klang:0,DOUBLE_RHYME:mondlicht:0,DOUBLE_RHYME:mondlicht:1'`.
Each case supplies a mode, query and zero-based page. The probe runs them in
order on one search instance. Read the `DictionaryBench` log tag for elapsed
milliseconds, approximate process-wide managed allocations, match count and a
result hash. Compare hashes to spot changes in ordering or content. Timings
exclude hashing and logging. Use the regular probe to assert specific matches.

### Optimized JNI check

On the selected device, exercise the JNI entry points after R8 optimization:

```sh
python3 scripts/build_release.py --verify-native DEVICE_SERIAL
```

First create the registered release key as described in [Releasing](RELEASING.md).
The command prompts once for its password and verifies its certificate. The
`releaseCheck` build inherits release optimization, uses that same release key,
and installs as `com.prosincerity.ghostwriter.releasecheck`. It stays
separate from the user's installation. Its platform instrumentation runner checks
four known pronunciations without AndroidX test-runtime dependencies. The report
checker requires all four tests, rejecting crashes or zero-test discovery.
Distribution uses the ordinary `release` variant and its original application ID.

## Coverage and merge gate

Debug builds enable JaCoCo for both suites. Module gates use weighted counters,
not averages of file percentages. Branchless modules have no branch gate.

| Scope | Instruction minimum | Branch minimum |
| --- | --- | --- |
| Default, including `app` | 80% | 70% |
| Logic-heavy modules | 90% | 85% |

Modules named `domain`, `data`, `parsing`, or `logic` use the stricter gates.
Pass other logic-heavy module names with `--logic-module` to the checker.
New or changed executable production Kotlin/Java lines require 80% diff coverage.

[Coverage configuration](../gradle/coverage.gradle.kts) defines the tasks below.
[Policy exclusions](../gradle/coverage-policy.json) cover plain data holders,
generated resource/build classes, and previews. Keep exclusions narrow; never
exclude handwritten logic. Justify threshold changes and new exclusions explicitly.

| Task | Report under `app/build/reports/` |
| --- | --- |
| `jacocoDebugUnitReport` | `jacoco/unit/html/index.html` |
| `jacocoDebugAndroidReport` | `jacoco/android/html/index.html` |
| `jacocoDebugCombinedReport` | `jacoco/combined/html/index.html` |
| `testAllSuitesWithDependencies` | `testAllSuitesWithDependencies/coverage-report/index.html` |

Each filtered report writes `coverage.xml` beside `html/`. The dashboard shows
unfiltered data; policy verification applies exclusions. Device-dependent report
tasks follow the device rules above and can run full suites. Do not use them per step.

AGP 9.5 replaces `createAggregatedCoverageReport` with
`testAllSuitesWithDependencies`. In an existing Android Studio **Aggregated
coverage** run configuration, set the task to `:app:verifyDebugCoverage` to run
both suites and check both coverage gates.

On the selected device, run both suites and generate all gate reports:

```sh
./gradlew --offline :app:verifyDebugCoverage
python3 scripts/coverage_policy.py \
  --report app=app/build/reports/jacoco/combined/coverage.xml \
  --aggregated-report app/build/reports/testAllSuitesWithDependencies/coverage-report/data/report-data.js \
  --base-ref origin/main
```

The Gradle gate checks module minimums; the Python invocation also checks the
merge diff. Require both coverage success and a zero Gradle exit code.
Saved reports are evidence only for the code and execution data that produced them.
Fixture suites do not replace the [release runtime checks](RELEASING.md#device-checks).
