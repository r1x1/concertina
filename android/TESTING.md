# Testing Concertina on Android

Run commands from the repository root after [setting up the toolchain](../BUILDING.md). Use `task test:android` for JVM unit tests and `task lint` for release lint.

## Device tests

Use a dedicated ARM64 device or emulator running Android 9 or later. Instrumentation can replace the debug app and clear its data. Run one job at a time. Replace the sample serial with one from `adb devices`.

```sh
export ANDROID_SERIAL=emulator-5554
mise exec -- ./android/scripts/gradle.sh :app:connectedDebugAndroidTest
```

To run one class, pass its fully qualified name. For multiple classes, separate names with commas.

```sh
mise exec -- ./android/scripts/gradle.sh :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=io.github.r1x1.concertina.FramePresentationTest
```

| Area | Test classes |
| --- | --- |
| File previews | `FilePreviewDeviceTest`, `FileViewerTest`, `FileDownloadDialogsTest`, `SettingsScreensTest`, `TerminalSmoothScrollTest` |
| Uploads and image input | `NativeImageUploadTest`, `TerminalImageInputTest`, `ClipboardImagePasteTest` |
| Connection recovery | `ConnectionChromeTest`, `WorkspaceConnectionTest`, `WorkspacePersistenceTest` |

## Manual preview checks

Print absolute file paths in a test pane and tap them on the device.

- Cancel a download and retry an unavailable path. Check that the save picker opens only when you choose **Save as…**.
- Zoom and fling an image, tap to stop, return to fit and swipe to dismiss. Check that scrolling over a Codex image leaves it closed.
- Scrub a video, change captions and rotate it. Play audio and video separately. Each should pause when you leave the app and stay paused on return.
- Open self-contained HTML with an embedded script. Check **File details → Reload page** and scroll restoration after switching to source and back. Disable **Settings → File handling → Run JavaScript** and verify the setting survives a restart.
- Open a line range in a large log, copy it and search across blocks. Verify the last line number.
- Check PDF search on Android 15 or later and page navigation on older devices. Change image, playback, PDF, table and ZIP defaults in **File handling**. Reopen files before and after **Reset file settings**.

## Live server checks

### Two servers on Android

`MultiServerTest` skips unless both server arguments are present. It takes control, resizes terminals and types test commands. Create a disposable shell session on each server and remove both afterward. Set `SERVER_A` and `SERVER_B` to URLs reachable from the device and `SESSION_A` and `SESSION_B` to the matching full session IDs.

```sh
mise exec -- ./android/scripts/gradle.sh :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=io.github.r1x1.concertina.MultiServerTest \
  "-Pandroid.testInstrumentationRunnerArguments.server_a=$SERVER_A" \
  "-Pandroid.testInstrumentationRunnerArguments.session_a=$SESSION_A" \
  "-Pandroid.testInstrumentationRunnerArguments.server_b=$SERVER_B" \
  "-Pandroid.testInstrumentationRunnerArguments.session_b=$SESSION_B"
```

### Activity tracking on the host

Run `task test:native` first. This Rust test creates and removes two sessions on a Rex server you control. It requires `/bin/sh` and `stty` on the server.

```sh
REX_TEST_SERVER=https://your-rex-host \
  CARGO_TARGET_DIR="$PWD/core/.build/rust" \
  cargo test --locked --manifest-path core/Cargo.toml \
    -p concertina-jni live_activity_ -- --ignored
```
