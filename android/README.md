# Concertina Android

Native Kotlin/Compose UI, Canvas terminal rendering and Android input/lifecycle
integration for the unofficial Concertina client. Open this directory in Android
Studio. Gradle builds the Rust workspace in `../core/` automatically.

See [root README](../README.md) and [BUILDING.md](../BUILDING.md) for complete
toolchain requirements, reproducible commands and licensing.

From the repository root, use `task dev`, `task test` and `task lint`. Build a
signed ARM64 APK at `android/dist/concertina-release-<sha>.apk` with `task release:local`.
Verify it with `task verify`. The Android package is `io.github.r1x1.concertina`.

## Usage

- Add your first HTTPS or SSH server from the welcome screen. Open **Workspace → ⋮ → Servers** to add or edit saved connections. Concertina
  can keep several servers connected at once. [Connection setup](../docs/connections.md)
- Tap the four-window button or drag right with two fingers on the terminal to open the Workspace sidebar. Expand servers, sessions, and tabs to browse panes. Search by server, session, tab, pane, program, or directory. Tap a pane to open its terminal or use the header arrow to return to the pane you left. Android Back clears Workspace search first. Android Back from a terminal opens Workspace.
- Swipe horizontally in the terminal to switch between panes and adjacent tabs. A longer pull at the outermost edge switches to the neighboring session on the same server. The indicator shows your session, tab, and pane position.
- Tap **+** in the terminal header or choose **New pane** from a pane’s menu. New panes open to the right by default. Choose **Below** in **Settings → Display → New pane direction** to change their placement.
- Use a tab or pane’s menu to rename, reorder or close it. Floating panes can be minimized or docked from their menus. Supported servers offer Undo after closing a pane or tab.
- Opening a live pane requests control and the phone’s grid size. The terminal menu offers Take control and Release control.
- Tap a highlighted absolute path or file link to preview an image, PDF, or UTF-8 text file. Pinch or double-tap to zoom. Back closes the preview. The app removes the temporary file before displaying the content. Long-press the link and choose **Save as…** to keep a copy.
- For a Windows server running WSL, set **WSL distribution for file links** in the server editor if your distribution differs from the default, Debian. Paths under `/mnt/c/` use the corresponding Windows drive.
- The terminal streams snapshot plus incremental VT, with real Ghostty
  scrollback, copy selection, OSC 8/printed links, Nerd Fonts and mouse-aware
  full-screen scrolling. Shared PTY dimensions affect other attached clients.
- Typing uses Rex’s ordered key-event stream with up to eight requests in flight.
  Delayed acknowledgments no longer stop terminal output or rendering. Adjacent
  queued plain text can be combined without delaying the first keystroke.
- The keyboard dock offers modifiers, a hold-and-slide arrow joystick, a dedicated Enter key,
  hold/repeat, Ctrl shortcuts and an expandable panel with F1–F12. Hold **Shift**, **Alt** or **Ctrl** with one finger
  and move the joystick with another to send modified arrow keys. In **Settings → Keyboard → Keyboard toolbar**,
  add rows of keys, functions, Ctrl shortcuts or macros. New rows start at the top. Drag the grip beside a row to move it.
- Open **Settings → Keyboard → Fn menu** or long-press the keyboard button and choose **Fn menu**.
  Add a section or tap an existing one, then use **Choose buttons** to search for keys, actions, Ctrl shortcuts and macros.
  Drag a grip to reorder buttons or whole sections, or tap it for move actions. Changes save automatically.
  Create and edit macros in **Settings → Keyboard → Macros**. Tap **Fn** to scroll through your sections. Hold **Fn** and slide to a visible button to use it on release.
- In **Settings → Display → Appearance**, choose **Light**, **Dark**, or **System**. Tap a palette to preview it immediately. The light and dark choices are saved separately, and **System** follows the device’s light or dark mode. **Device colors** is the light default. **Device dim** is the dark default and uses softer backgrounds. **Device black** uses the original near-black backgrounds and keeps any previously saved dark **Device colors** selection. These palettes use Android’s dynamic colors on Android 12 and later and standard Material colors on earlier versions. The terminal uses Graphite’s dark ANSI colors and Folio’s light ANSI colors.
- Reconnect notices expose input-paused state and Retry now. Network changes
  trigger a retry. Check the pane before resending input whose delivery is uncertain.

See [protocol details](PROTOCOL.md) and [device testing](TESTING.md).

## File and image uploads

In a pane, use **⋮ → Attach file** to choose one or more files or **⋮ → Attach image** to choose one or
more photos. You can also paste an image from the clipboard or a supported keyboard. Uploads use
the connected Rex server and require Rex API revision 11 or newer. Concertina uploads selected items
one at a time, and Rex inserts each path into the pane where you started the upload. [Upload validation](../BUILDING.md#native-upload-checks)
