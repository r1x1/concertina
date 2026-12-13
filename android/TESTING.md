# Testing Concertina on Android

From the repository root, run `task test:android` for JVM unit tests and `task lint` for release lint. Build requirements, host Rust/JNI tests, and signed APK verification are in the [build guide](../BUILDING.md).

## Device tests

Use a dedicated ARM64 emulator or device running Android 9 or later. Connected instrumentation installs the debug and test packages and can clear their data.

On WSL, run the build and JVM checks locally and use a dedicated ARM64 target outside WSL for device tests. Run one instrumentation job at a time on the target.

```sh
ANDROID_SERIAL=emulator-5554 mise exec -- ./android/scripts/gradle.sh :app:connectedDebugAndroidTest
```

To run a single class, add `-Pandroid.testInstrumentationRunnerArguments.class=io.github.r1x1.concertina.FramePresentationTest` to the command.

## File previews

Run `SettingsScreensTest`, `FilePreviewDeviceTest`, `FileViewerTest`, `FileDownloadDialogsTest` and `TerminalSmoothScrollTest` on the dedicated target.
They cover temporary file cleanup, decoder lifetimes, gesture handling, source positions, search, data views and link routing.
Use Android 15 or newer for PDF text search. Repeat on an older target for the page navigation fallback.

For a manual check, print absolute paths in a test pane and open them on the phone.

1. Fling a zoomed picture, brake with a tap, then return to fit and swipe to dismiss. Tap an inline Codex image and verify that scrolling or a hardware mouse click doesn’t open it.
2. Check the first video frame, captions, scrubbing, rotation and audio playback. Background the app and check that playback stops.
3. Open a self-contained HTML file. Check that embedded JavaScript runs by default, **File details → Reload page** restarts the page, and switching to source and back restores the scroll position. Disable **Settings → File handling → Run JavaScript**, restart the app and check that scripts stay off.
4. Follow a source range, copy it, and search across blocks in a log with over 100,000 lines. Check the last entry and the line numbers.
5. Cancel a download, close an open preview and retry an unavailable path. No save picker should open until you explicitly choose to save.
6. In **File handling**, choose a light image background, disable animated images, and enable automatic playback and muted video. Check an inline image, SVG, GIF, video and audio file. Background and resume the app during playback. It should remain paused.
7. Choose PDF thumbnails, a different table header mode and ZIP sorting. Check a multi-page PDF, a spreadsheet and a ZIP with mixed file types. Reset file settings and reopen the files to verify the original defaults.

## Live server fixtures

The multi-server test connects to two Rex servers, resizes their terminals and types test markers. Create a disposable shell session on each server before running it. Pass URLs reachable from the device and the corresponding full session IDs, then remove the sessions after testing.

```sh
ANDROID_SERIAL=emulator-5554 mise exec -- ./android/scripts/gradle.sh :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=io.github.r1x1.concertina.MultiServerTest \
  "-Pandroid.testInstrumentationRunnerArguments.server_a=$SERVER_A" \
  "-Pandroid.testInstrumentationRunnerArguments.session_a=$SESSION_A" \
  "-Pandroid.testInstrumentationRunnerArguments.server_b=$SERVER_B" \
  "-Pandroid.testInstrumentationRunnerArguments.session_b=$SESSION_B"
```
