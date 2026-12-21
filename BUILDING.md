# Building Concertina

Run these commands from the repository root on x86-64 Linux or macOS. The APK runs on ARM64 devices with Android 9 (API 28) or later. For a command-line client without the Android SDK, see the [Rust probe](core/probe/README.md).

## Set up the toolchain

Install Git, curl, a C compiler, rustup with Rust 1.93 or newer, and mise. Activate mise in your shell. [mise.toml](mise.toml) pins the Android command-line tools, Go, Java, Task and uv.

```sh
mise trust
mise install
rustup target add aarch64-linux-android
mise exec -- sdkmanager 'platforms;android-37' 'build-tools;36.0.0' 'ndk;30.0.16248370' 'platform-tools'
```

Accept the SDK licenses when prompted. Gradle runs the [native build](core/scripts/build_native.py) automatically. It verifies the [pinned Ghostty and Zig archives](core/native/ghostty-source.json) and builds the Rust and Go libraries.

## Build and test

| Command | Result |
| --- | --- |
| `task dev` | Debug APK in `android/app/build/outputs/apk/debug/`. Its package ends in `.debug`, so it can coexist with the release app. |
| `task preview` | [Render Compose previews](android/TESTING.md#compose-previews) to PNGs without a device. Use `task preview:list` to see groups. |
| `task test` | Release script tests, Go race tests, Rust workspace tests, JNI smoke test and Android JVM tests. No device required. |
| `task lint` | Android release lint. |
| `task build` | Unsigned APK in `android/app/build/outputs/apk/release/`. |
| `task build:stable` | Unsigned APK in `android/app/build/outputs/apk/stable/`. |

Run individual suites with `task test:release`, `task test:go`, `task test:native` or `task test:android`. See [Android testing](android/TESTING.md) for device and live-server checks.

After `task test:native` builds the host Ghostty library, you can run Clippy against the same build directory.

```sh
CARGO_TARGET_DIR="$PWD/core/.build/rust" \
  cargo clippy --locked --manifest-path core/Cargo.toml \
    --workspace --all-targets --all-features -- -D warnings
```

## Sign a local release

For a new signing identity, run `task signing:init` once. To update an existing installation, restore its signing key and check `versionCode` in [app/build.gradle.kts](android/app/build.gradle.kts). Back up the entire signing directory privately. It contains the key, password and public certificate under `$XDG_DATA_HOME/concertina/signing` (default `~/.local/share/concertina/signing`).

| Channel | Build, sign and verify locally | Recheck | Signed file in `android/dist/` |
| --- | --- | --- | --- |
| Development | `task release:local` | `task verify` | `concertina-release-<sha>.apk` |
| Stable | `task release:local:stable` | `task verify:stable` | `concertina-stable-<sha>.apk` |

Both channels use the app name **Concertina** and the package `io.github.r1x1.concertina`. The version name combines the UTC build date with `-development` or `-stable`. **About** shows this version and the Git revision. Set `SOURCE_DATE_EPOCH` in seconds to override the date.

Each local build writes a signed APK and its `.apk.sha256` file. The filename uses `git rev-parse --short=10 HEAD`. The verify tasks check the APK for **the current commit** against the local certificate and checksum file. The [APK verifier](android/scripts/verify_apk.py) also checks the shared app name and package, channel suffix, manifest, release flags, baseline profile, native libraries and 16 KiB alignment.

To check a distributed APK, run the following with its path. Compare the signer’s SHA-256 digest with the Concertina release fingerprint below. A new local key has a different fingerprint.

```sh
"$ANDROID_HOME/build-tools/36.0.0/apksigner" verify --print-certs path/to/concertina.apk
```

```text
35a5e300d46da8245c4d27aabd60df15a2981d19dedf9674ff341f25c065d013
```

## Publish a rolling release

**Publishing pushes commits and replaces public release assets.** Commit the intended changes, check the Git push destination and authenticate `gh` with write access to `r1x1/concertina`.

| Command | GitHub release |
| --- | --- |
| `task release:dev` or `task release` | `development` prerelease |
| `task release:stable` | `stable` regular release |

Each task builds, signs and verifies its APK locally, then runs `git push`. After the push succeeds, it creates the selected release if needed or uploads the replacement APK to that release. It removes older APKs for that channel only after the upload succeeds. The checksum stays local. Run both tasks from the same commit to publish matching builds.

## Native upload checks

Run the [upload protocol tests](docs/REX_UPLOADS.md) with local WebSocket peers, without Android or Ghostty.

```sh
cargo test --locked --manifest-path core/Cargo.toml --no-default-features --test uploads
```
