# Testing Concertina on Android

From the repository root, run `task test:android` for JVM unit tests and `task lint` for release lint. Build requirements, host Rust/JNI tests, and signed APK verification are in the [build guide](../BUILDING.md).

## Device tests

Use a dedicated ARM64 emulator or device running Android 9 or later. Connected instrumentation installs the debug and test packages and can clear their data.

On WSL, run the build and JVM checks locally and use a dedicated ARM64 target outside WSL for device tests. Run one instrumentation job at a time on the target.

```sh
ANDROID_SERIAL=emulator-5554 mise exec -- ./android/scripts/gradle.sh :app:connectedDebugAndroidTest
```

To run a single class, add `-Pandroid.testInstrumentationRunnerArguments.class=io.github.r1x1.concertina.FramePresentationTest` to the command.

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
