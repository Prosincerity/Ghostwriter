# Releasing Ghostwriter

Use this guide to sign a universal APK, verify update compatibility and package the matching source.

## Prepare the build machine

Follow [Build setup](SETUP_NOTES.md) for a Git checkout on `dev`.
Use Python 3.10 or later. Put the configured JDK's `java` and `keytool` on
`PATH`. The SDK Build Tools must include `aapt`, `zipalign`, `apksigner` and
`lib/apksigner.jar`. Run commands from the repository root.

## Register the signing key

For an existing release channel, **reuse the original key**, configuration and
[release history](#distribution-and-backups). A new key prevents in-place
updates. Keep the alias and certificate fingerprint unchanged when adjusting paths.

For a new signing identity only, run the [setup script](../scripts/setup_signing.py)
in a private terminal.

```sh
python3 scripts/setup_signing.py
```

Choose a unique password of at least 16 characters and save it in a password
manager. Setup hides input and refuses to overwrite either file.

| Default path | Contents |
| --- | --- |
| `~/.ghostwriter/signing/release.p12` | Private PKCS#12 store with a 3072-bit RSA key under `ghostwriter-release` |
| `release.local.json` | Ignored configuration with `keystore`, `keyAlias`, `certificateSha256` and `outputDir` |

Back up both files privately. Keep the key outside the repository. Setup accepts
a custom `--keystore` path. Both scripts accept `--config`. Relative paths in
the configuration resolve from its directory.

The build prompts for the password. Private automation can supply
`GHOSTWRITER_STORE_PASSWORD`. Keep passwords out of command arguments, JSON,
version control and logs.

## Prepare a revision

1. Set `versionName` and increase `versionCode` above the last packaged release in
   [the app configuration](../app/build.gradle.kts). A repeated name still requires a higher code.
2. Run the [focused checks](TESTING.md#verification-scope) and commit the changes.
3. Check that the app and [pinned native source](ESPEAK_NATIVE.md#source-and-build)
   have clean working trees.
4. Complete the [merge checks](TESTING.md#coverage-and-merge-gate) before merging.

## Device checks

[Select a device](TESTING.md#device-access) in the same shell.
Run the optimized JNI checks without packaging or updating release history.

```sh
python3 scripts/build_release.py --verify-native "${ANDROID_SERIAL:?Select a device first}"
```

The script verifies the registered certificate and signs the isolated
`com.prosincerity.ghostwriter.releasecheck` app and test APK. The `releaseCheck`
variant uses release optimization. The script disables Gradle configuration
caching for this step.

The [report checker](../scripts/check_release_native_tests.py) requires English,
German, Turkish and decomposed German pronunciation tests to pass. It rejects
crashes, skipped tests and incomplete runs.

Before distribution, test dictionary download, cancellation, retry and offline
search. Check project creation and recovery, playback and About notices. Check
runtime behavior on a device with 16 KB pages. Record the revision, device and results.

## Build the package

Choose **one** packaging command. With dependencies cached, build offline.

```sh
python3 scripts/build_release.py
```

To include the optimized JNI checks in the packaging run, use the selected device.

```sh
python3 scripts/build_release.py --device "${ANDROID_SERIAL:?Select a device first}"
```

If dependencies need downloading, enable network access.

```sh
python3 scripts/build_release.py --online
```

The [release script](../scripts/build_release.py) runs Python tooling tests,
the full JVM suite, release lint and the optimized build. It checks the source
revisions again after building. It does not publish artifacts.

| [APK check](../scripts/release_apk.py) | Requirement |
| --- | --- |
| Identity | Non-debuggable `com.prosincerity.ghostwriter` APK with the registered signing certificate |
| Updates | Verify the previous APK checksum and identity. Reject a higher minimum SDK or a missing ABI. |
| Payload | [Supported ABIs](SETUP_NOTES.md#requirements), JNI methods and symbols, engine data and notices. No downloaded databases. |
| Alignment | Check 64-bit ELF alignment, align for 16 KB pages and verify the signed APK. |

## Distribution and backups

The script prints the ZIP path under `dist/releases/Ghostwriter-<versionName>-vc<versionCode>/`
by default. Tag the clean revision before public distribution.

- Share the release ZIP and optionally its `.zip.sha256` checksum. The ZIP contains
  the APK, matching app and native source ZIP, `INSTALL.txt`, `RELEASE.json`,
  `LICENSE`, `THIRD_PARTY_LICENSES.md` and `SHA256SUMS`.
- Retain the entire output directory, including `channel.json`, previous APKs and
  each private `mapping.txt` for decoding R8 crash traces. Move the history with `outputDir`.
- Restore missing history from backup. The script checks the previous release
  and refuses to overwrite an existing destination.

For updates, extract the ZIP, open the APK and choose **Update**. If Android
reports a signing conflict, check the installed certificate. Before uninstalling,
follow [project recovery](README.md#shared-lyric-folder) to protect local drafts and audio.
