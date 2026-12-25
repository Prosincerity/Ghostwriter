# Native pronunciation engine

Use this guide to keep the eSpeak NG source, bundled language data and JNI bridge compatible.

## Source and build

Follow [Build setup](SETUP_NOTES.md#configure-the-checkout) to initialize
[`third_party/espeak-ng`](../third_party/espeak-ng). In a Git checkout,
inspect the recorded source revision from the repository root.

```sh
git ls-tree HEAD third_party/espeak-ng
```

[`CMakeLists.txt`](../app/src/main/cpp/CMakeLists.txt) links the static
eSpeak NG core into `ghostwriter_ipa`. It disables optional audio components
and asynchronous synthesis and bypasses the upstream Sonic download.
The Android target uses checked-in language data.

## Generate language data

Regenerate assets when changing the engine or its data. On Linux, install
Bash, CMake, Ninja and a C/C++ toolchain. Run the generator from the repository root.

```sh
scripts/generate_espeak_data.sh
```

The [generator](../scripts/generate_espeak_data.sh) builds the host CLI under
`build/espeak-host` and compiles dictionaries for the [supported languages](DICTIONARIES.md#use-dictionaries).
It copies phoneme tables, dictionaries and language definitions into
[`espeak-ng-data`](../app/src/main/assets/espeak-ng-1.52/espeak-ng-data/).

Review the asset diff and the script's IPA checks for `ghostwriter`, `Übermut`
and `ışık`. Keep the source pin, generator paths and `EspeakIpa.DATA_FILES`
in sync. Change the runtime `VERSION` when installed data must be replaced.

## Runtime contract

[`EspeakIpa`](../app/src/main/java/com/prosincerity/ghostwriter/dictionary/data/EspeakIpa.kt)
loads the library lazily on `Dispatchers.IO`. A `Mutex` guards initialization.
The installer stages files under `filesDir/espeak-ng/` and checks the versioned
data directory before reuse.

The bridge accepts a single NFC-normalized word of up to 128 UTF-16 code units.
Blank input, whitespace, NUL and unsupported languages yield no IPA.
[Pronunciation lookup](DICTIONARIES.md#pronunciation-lookup) can use stored
variants if generation fails.

The [JNI bridge](../app/src/main/cpp/ipa_jni.c) serializes engine calls with
`engine_mutex` and copies IPA bytes before unlocking. It returns phonemes
without synthesizing audio.

| Kotlin method | JNI descriptor |
| --- | --- |
| `nativeInitialize` | `([B)Z` |
| `nativePhonemize` | `([BIZ)[B` |

Keep the exported `Java_com_prosincerity_ghostwriter_dictionary_data_EspeakIpa_`
prefix, [R8 keep rules](../app/src/main/keepRules/rules.keep) and
[APK checks](../scripts/release_apk.py) aligned with the class and method names.

Run the [optimized device checks](RELEASING.md#device-checks) before distribution.
Preserve the [third-party notices](../THIRD_PARTY_LICENSES.md).
