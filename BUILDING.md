# Building Concertina

Run the tasks from the repository root on x86-64 Linux or macOS. Install mise, rustup and curl, and activate mise in your shell. The checked-in mise configuration selects the Go, Java, Android SDK command-line tools, Task and uv versions.

```sh
mise trust
mise install
rustup target add aarch64-linux-android
mise exec -- sdkmanager 'platforms;android-37' 'build-tools;36.0.0' 'ndk;30.0.16248370' 'platform-tools'
```

Accept the Android SDK licenses during setup. The native build requires Rust 1.93 or newer. Cargo, Go and Gradle use their checked-in dependency versions. Gradle verifies dependency artifacts against the checksums in its [verification metadata](android/gradle/verification-metadata.xml). The native build checks the Ghostty source and Zig compiler archives before extracting them.

## Local release

```sh
task signing:init    # once per signing identity
task test
task lint
task release:local
task verify
```

`task release:local` builds from source, signs with the local key and verifies the result before writing `android/dist/concertina-release-<sha>.apk`. The filename uses the same abbreviated Git commit SHA shown in About. The sibling `.apk.sha256` file can be checked independently by running `sha256sum -c "concertina-release-$(git rev-parse --short=10 HEAD).apk.sha256"` in that directory. The signed APK targets 64-bit ARM and Android 9 or newer. Use `task dev` for a separately packaged debug build and `task build` for an unsigned release.

Signing material lives in `$XDG_DATA_HOME/concertina/signing`, defaulting to `~/.local/share/concertina/signing`. Back up the entire directory privately. Android updates require the same key and a suitably incremented version code. Store only the public certificate fingerprint and APK checksums with shared artifacts.

The Concertina release certificate has SHA-256 fingerprint `35a5e300d46da8245c4d27aabd60df15a2981d19dedf9674ff341f25c065d013`. Compare it with the certificate digest printed by `apksigner verify --print-certs` when checking a distributed copy. A newly initialized signing identity will have its own fingerprint.

About displays the source revision and UTC build date. Set `SOURCE_DATE_EPOCH` to select a particular build date. The release APK compresses native libraries for download. Android extracts them during installation, which uses additional device storage. Release verification checks the APK signature against the local public certificate, package identity, manifest permissions and exported components, release flags, native library compression and extraction, JNI exports, log-upload build tag and 16 KiB ELF load alignment.

## Publish the development APK

Install the GitHub CLI (`gh`) and authenticate with write access to `r1x1/concertina`. Commit your changes before running `task release`. The task builds, signs and verifies `concertina-release-<sha>.apk`, then runs `git push` using your Git configuration. If the push fails, the task stops before uploading the APK.

The task creates the `development` prerelease if it is missing. GitHub creates the tag from the default branch if the tag is also missing. After uploading the new APK, the task removes older Concertina release APKs from the prerelease, including the legacy `concertina-release.apk`. Rebuilding the same commit replaces its asset.

## Rust probe without Android or Ghostty

```sh
cargo build --locked --manifest-path core/Cargo.toml -p concertina-probe
core/target/debug/concertina-probe --help
core/target/debug/concertina-probe -S https://your-rex-host sessions
```

The optional `ghostty` feature enables `concertina-view`, which can render a live pane or decode a captured snapshot. [Probe and viewer instructions](core/probe/README.md)

## Checks without a phone

```sh
# Host Ghostty, Rust workspace tests, and JNI/JVM smoke test
task test:native

GHOSTTY_PREFIX="$PWD/core/.build/ghostty-host" \
  CARGO_TARGET_DIR="$PWD/core/.build/rust" \
  cargo clippy --locked --manifest-path core/Cargo.toml \
    --workspace --all-targets --all-features -- -D warnings

./android/scripts/gradle.sh :app:testDebugUnitTest :app:lintRelease
task verify
```

The APK verifier interprets its `--apk` path relative to `android/`.
Build caches and native outputs stay under `core/.build/`, Rust's default
`core/target/`, and the Android project's ignored Gradle/build directories.

Run device UI checks on an ARM64 emulator or a dedicated ARM64 test device.

```sh
ANDROID_SERIAL=emulator-5554 ./android/scripts/gradle.sh :app:connectedDebugAndroidTest
```

The test runner can replace the debug app and clear its data. The multi-server test requires disposable sessions on two servers. [Device test instructions](android/TESTING.md)

To exercise the live Rust Activity test, select a server you control. The test creates and removes two sessions.

```sh
REX_TEST_SERVER=https://your-owned-rex-host \
  GHOSTTY_PREFIX="$PWD/core/.build/ghostty-host" \
  CARGO_TARGET_DIR="$PWD/core/.build/rust" \
  cargo test --locked --manifest-path core/Cargo.toml \
    -p concertina-jni live_activity_ -- --ignored
```

## Interface artwork

Android builds its Lucide controls and program glyphs from vector drawables in `android/app/src/main/res/drawable`. The packaged licenses are in `android/app/src/main/assets/licenses`.

## Native upload checks

Native file and image uploads use Rex API revision 11 or newer. Run the Rust loopback protocol tests with the following command.

```sh
cargo test --locked --manifest-path core/Cargo.toml --no-default-features --test uploads
```

With debug and Android test APKs installed on an arm64 emulator, run the following command.

```sh
adb -s emulator-5554 shell am instrument -w -e class \
  io.github.r1x1.concertina.NativeImageUploadTest,io.github.r1x1.concertina.TerminalImageInputTest,io.github.r1x1.concertina.ClipboardImagePasteTest \
  io.github.r1x1.concertina.debug.test/androidx.test.runner.AndroidJUnitRunner
```

These use isolated loopback peers and test image content, progress/confirmation,
cancellation, unsupported servers, and keyboard/clipboard behavior.
