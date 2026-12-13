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
- Tap a highlighted file path or a Codex image to [preview it on your phone](#file-previews). Long-press a file link and choose **Save as…** to keep a copy.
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
- During [connection recovery](../docs/connection-recovery.md), the terminal pauses input and shows the time of its last update. You can still open **Workspace**. **Retry now** is available between attempts. If your last input is unconfirmed, check the pane before sending it again.

See [protocol details](PROTOCOL.md) and [device testing](TESTING.md).

## File previews

A tap on a file link uses the pane’s Rex server. The app stages the file in private temporary storage,
removes the directory entry before display, and closes any remaining file handles when you leave.
If you cancel partway through, the app removes the partial file. Tap **File details** to copy the path.
If the transfer fails, check the path and server shown in the dialog and retry.

Use **Settings → File handling** to choose how files open. Text and code both
start at size 12. The **Aa** controls save your reading size separately from your code and log size.
Word uses the reading size. PowerPoint shows slides two steps larger, up to size 26.
Other changes in a viewer last for that preview.
**Open as source** lets you start HTML, Markdown, SVG, JSON, CSV or TSV in the text viewer. Links
to specific lines always open as source. You can also set text sizes, wrapping, line numbers,
image backgrounds and animation, playback, PDF thumbnails, table headers and ZIP sorting.
These preferences apply to files inside archives too. **Reset file settings** restores the defaults.

- **Images** open at fit. Pinch, double-tap, or hold the second tap and drag to zoom. Fling to pan, tap to stop, and swipe vertically at fit to dismiss. Use the controls to rotate, switch backgrounds, or pause animations. In Codex, tapping a foreground image uses the pixels already in the terminal.
- **Video and audio** start paused by default. Drag the timeline or change playback speed. On video, drag horizontally to scrub, double-tap a side to skip ten seconds, or rotate and fill the screen. Embedded captions and alternate audio tracks appear when available. Codec support depends on the device.
- **Code, logs and text** support search, wrapping, text size, line numbers and jumps. Tap the gutter to select a line, then tap another to extend the range. Copy the text or its link. Paths ending in `:42` or `#L42-L48` open at that location. Long UTF-8 and BOM-marked UTF-16 files load in blocks. An individual line larger than 4 MiB can cause a partial preview.
- **HTML, Markdown and SVG** render offline in Android WebView. Switch to source and back without losing your place. HTML requires embedded assets. Embedded JavaScript runs by default in HTML only. Open trusted files or turn off **Settings → File handling → Run JavaScript**. Use **File details → Reload page** to restart an HTML preview. Truncated documents and Markdown over 750,000 characters open as source.
- **PDFs** support pinch zoom and swipe navigation. Tap the grid for thumbnails or the page counter to jump. Android 15 and newer can find text in PDFs with a text layer.
- **JSON** has expandable fields and searchable keys and values. Tap a value to copy it or its path. **CSV, TSV and Excel** support filtering, sorting, header selection and row details. Excel shows stored results without evaluating formulas.
- **Word and PowerPoint** use a reading view with search, headings or slide navigation, and tappable pictures. Desktop page layouts and animations aren’t reproduced. Macros never run.
- **ZIP** previews one entry at a time, up to 32 MiB per entry and 5,000 listed files. Nested archives aren’t supported. Office files that exceed reading limits can open in this package browser.

## File and image uploads

In a pane, use **⋮ → Attach file** to choose one or more files or **⋮ → Attach image** to choose one or
more photos. You can also paste an image from the clipboard or a supported keyboard. Uploads use
the connected Rex server and require Rex API revision 11 or newer. Concertina uploads selected items
one at a time, and Rex inserts each path into the pane where you started the upload. [Upload validation](../BUILDING.md#native-upload-checks)
