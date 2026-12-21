# Testing Concertina on Android

Run commands from the repository root after [setting up the toolchain](../BUILDING.md). Use `task test:android` for JVM unit tests and `task lint` for release lint.

## Compose previews

```sh
task preview:list             # List groups by filename
task preview -- Settings      # Render one group
task preview                  # Render all groups
```

The task prints absolute PNG paths under `android/app/build/previews/`. Each render replaces the previous set. These local images use the debug app's Compose code and resources in Android Layoutlib. The task skips the native build and requires no device. Check gestures, animation timing, device-specific fonts and system UI on a device.

To add a group, create `<Group>Previews.kt` next to [SettingsPreviews.kt](app/src/screenshotTest/kotlin/io/github/r1x1/concertina/SettingsPreviews.kt). Use a top-level composable with `@PreviewTest` and one or more named `@Preview` annotations. For example, put this in `KeyboardPreviews.kt` with the same package and imports, then run `task preview -- Keyboard`.

```kotlin
@PreviewTest
@Preview(name = "phone", widthDp = 360)
@Preview(name = "large-text", widthDp = 320, fontScale = 1.7f)
@Composable
fun KeyboardOptions() {
    PreviewTheme {
        SettingsToggleRow("Arrow joystick", "Hold and slide for directional input", checked = true) {}
    }
}
```

`PreviewTheme` selects the app's default light or dark palette from the preview's `uiMode`. Supply fixed sample state and empty callbacks so previews can render without services, files or JNI. The group name is case-sensitive. No registration or Taskfile change is needed.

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

Use the same command with `live_inspection_` to exercise output capture while a second Rex client owns the terminal. The test checks grid dimensions, focus, ownership, Unicode and capture limits. To cover a mixed session, also set `REX_TEST_HOST` to a disposable host record on the test server.

For the Android side, `InspectionDeviceTest` covers filtering and selection. Its live case accepts instrumentation arguments `inspection_server`, `inspection_session`, `inspection_block` and `inspection_owner`. Use a disposable desktop-owned 94 × 29 terminal with a root Program Status report, a blocked child named `worker` with message `Review this`, and the text `ACTIVITY_READY` on screen. The test follows a notification, checks the owner and unread state, searches output and takes control at the end.

### Pane types and hosts

Use the host command above with a disposable API 57 server and one test filter at a time.

| Filter | Setup and check |
| --- | --- |
| `live_create_browser_` | Test browser creation directly through JNI and verify detached helpers stay out of the catalog. The Android picker excludes the browser as well. |
| `live_file_browser_` | Put at least two entries in the test home. The test navigates, cancels a rename, copies a path, invokes the pane’s advertised Clear action and reopens it. |
| `live_launch_and_split_` | Set `REX_TEST_HOST` to a host record on a separate test machine. Check host inheritance, the selected renderer’s actions and rejection of an unknown host. |
| `live_hosted_` | Use the same host record. Set `REX_TEST_FILE` to a path like `~/file-test`. Put the single line `remote archive fixture` there on the second machine and different text at the same path on the session server. Both single-file and archive downloads must use the second machine. |

If the second server predates region support, set `REX_TEST_LEGACY_HOST=1` for `live_inspection_`. Concertina must reject an unsupported selection without sharing the entire transcript.

### Client requests on the host

On an isolated server with no other clients, `live_client_open_` exercises consent, timeout and stale origins without launching a browser. Set `REX_TEST_HOST` to cover a hosted source. To also run `live_client_prompt_`, start the disposable server with this test action and set `REX_TEST_PROMPT_ACTION=ask` for the test process. Run the same host command as above with `live_client_ -- --ignored --test-threads=1`.

```lua
rex.action {
  name = "ask", title = "Ask",
  run = function()
    local name, why = rex.ui.input { title = "New branch", value = "feature/ ",
      placeholder = "Branch name", confirm = "Create" }
    if name == nil then return why end
    local picks, err = rex.ui.pick { title = "Select files", multiple = true,
      placeholder = "Filter", confirm = "Stage", items = {
        { id = "a", title = "Alpha", subtitle = "Notes", icon = "document",
          detail = "Added", selected = true }, "b", "c" } }
    if not picks then return err end
    local other = rex.ui.pick { title = "What next?", allow_other = true,
      value = "x", items = { "x", "y" } }
    return { name = name, picks = picks, other = other }
  end
}
```

For the Android round trip, pass `prompt_server` to `PromptDeviceTest` with the same isolated server and action. Allow enough time for the test to run by setting `timeout = 300` on each prompt. Once Concertina appears as a connected app in `client.list`, issue `rex do ask` on that server. Expect `"  dev  "`, the IDs `["a","b"]` and the custom answer `{"text":" custom "}`. The test closes a draft locally and resumes it from Activity.

### Temporary sign-in forwards on Android

`TemporaryForwardDeviceTest` takes `callback_server`, `callback_session`, `callback_port` and optionally `callback_route` (a host record ID). Use a disposable session with a desktop-owned terminal. Run an HTTP listener on the destination machine’s IPv4 loopback at the specified port. Allow empty preconnections. Return the two bytes `ok` with a content length and HTTP keep-alive for `GET /callback`. The phone first checks an occupied port, then reserves it and makes the request. Check that the original owner remains, the tunnel disappears and the saved forwards stay unchanged.

### Program requests on Android

Run `OpenDeviceTest` with `open_server` pointing at a disposable Rex instance. Its browser is a test function. The phone opens no external web pages. Once the app is connected, create a desktop-owned shell (optionally on a second host). Use a separate CLI connection to request `client.url.open` via `client.perform` with the app’s client ID, the shell’s session and block IDs and a 30-second timeout. Wait for each reply.

| Destination | Expected outcome |
| --- | --- |
| `file:///tmp/contextless` without session or block | Unsupported |
| `https://example.test/decline` | Refused |
| `https://example.test/browser-failed` | Internal error |
| `https://example.test/a%2Fb?state=1+2#frag` | Opened once. This step also works via `rex -C CLIENT_ID open URL`. |
| A `file:` URL for a text file containing `REX_OPEN_READY` | The phone previews the file from the originating pane. |
| `http://127.0.0.1:PORT/hello%2Fworld?q=a%2Bb` | The original path and query reach the remote HTTP listener. |
| `https://example.test/login?redirect_uri=http%3A%2F%2F127.0.0.1%3APORT%2Fcallback` and `args.forward` with host `127.0.0.1` and that port | The exact port is active at browser launch. The callback arrives after the workspace pauses. |

Serve the last two requests on the source machine. Return `ok` and close each HTTP connection. Verify the original owner and check for leftover tunnels at the end.
