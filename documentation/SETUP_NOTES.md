# Build setup

Use this guide to configure the Android toolchain and build a debug APK.

## Requirements

| Component | Configuration | Repository reference |
| --- | --- | --- |
| Gradle | Wrapper `9.9.4` | [Wrapper properties](../gradle/wrapper/gradle-wrapper.properties) |
| Gradle daemon | JDK 25 | [JVM criteria](../gradle/gradle-daemon-jvm.properties) |
| Android Gradle Plugin and Kotlin | `9.5.3` and `2.5.0` | [Version catalog](../gradle/libs.versions.toml) |
| Android SDK | Compile API 37.1, target API 37, minimum API 24 | [App configuration](../app/build.gradle.kts) |
| Native tools | NDK `30.0.16248370` and CMake `4.1.2` | [App configuration](../app/build.gradle.kts) |
| Device ABIs | `armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64` | [App configuration](../app/build.gradle.kts) |

Use the checked-in wrapper. The app targets Java 11 bytecode.

## Configure the checkout

For a new checkout, clone the development branch with its [native submodule](../.gitmodules).

```sh
git clone --branch dev --recurse-submodules https://github.com/Prosincerity/Ghostwriter.git
cd Ghostwriter
```

For an existing Git checkout, run these commands from the repository root.

```sh
git switch dev
git submodule update --init third_party/espeak-ng
```

A release source ZIP includes the native source. Extract it and skip the Git steps.

1. Open the project in Android Studio.
2. Install the SDK platform, SDK Build Tools, NDK and CMake through SDK Manager.
3. Check that `sdk.dir` in `local.properties` points to the local Android SDK.
4. Sync Gradle with network access to cache dependencies.

The checkout includes [pronunciation data](ESPEAK_NATIVE.md) for ordinary builds.

## Build and run

Run commands from the repository root. Omit `--offline` if dependencies are missing.

```sh
./gradlew --quiet --console=plain --offline :app:assembleDebug
```

Find the APK at `app/build/outputs/apk/debug/app-debug.apk`.
To launch from Android Studio, select the `app` module and a compatible device.

See [Testing](TESTING.md) for verification and [Releasing](RELEASING.md) for distribution.
