# Concertina Android

Native Kotlin/Compose UI, Canvas terminal rendering and Android input/lifecycle
integration for the unofficial Concertina client. Open this directory in Android
Studio. Gradle builds the Rust workspace in `../core/` automatically.

See [root README](../README.md) and [BUILDING.md](../BUILDING.md) for complete
toolchain requirements, reproducible commands and licensing.

From the repository root, use `task dev`, `task test` and `task lint`. Build a
signed ARM64 APK at `android/dist/concertina-release-<sha>.apk` with `task release:local`.
Verify it with `task verify`. The Android package is `io.github.r1x1.concertina`.

With a local gallery in the Git-ignored `docs/ui-review/` directory, run `task review:ui` to view the [portrait UI review](http://localhost:8090/) with Graphite screenshots.
New proposals in `docs/ui-review/proposals.json` use the UTC publication time. Copy their screenshots into `docs/ui-review/proposals/` so later gallery captures preserve the images people reviewed. The history uses the implementation commit’s committer timestamp, and gallery entries use the capture time. The dashboard displays all three in the viewer’s time zone. Decisions and notes are saved in SQLite under `$XDG_STATE_HOME/concertina` (normally `~/.local/state/concertina`).

## Usage

- Add your first HTTPS or SSH server from the welcome screen. Open **Workspace → ⋮ → Servers** to add or edit saved connections. Concertina
  can keep several servers connected at once. [Connection setup](../docs/connections.md)
- Tap the four-window button to browse sessions across connected servers. Scroll down through tabs and swipe across a tab’s row to see its panes. Search in place by session, tab, pane, program or directory.
- Tap a thumbnail to open its terminal. Swipe horizontally between panes, then adjacent tabs. A longer pull at the outermost edge switches to the neighboring session on the same server. The indicator shows your session, tab, and pane position. Choose **Preferences → Display → Workspace view** for the full Overview, a text Sidebar, or Focus with larger previews. Drag right with two fingers to pull the text sidebar over the terminal. Tap the four-window button to open your chosen Workspace view. Its header arrow returns directly to the pane you left. Android Back clears Workspace search first. Android Back from a terminal opens Workspace.
- Tap **+** in the terminal header or choose **New pane** from a pane’s menu. New panes open to the right by default. Choose **Below** in **Preferences → Display → New pane direction** to change their placement.
- Use a tab or pane’s menu to rename, reorder or close it. Pane menus also offer the available float, minimize and dock actions. Supported servers offer Undo after closing a pane or tab.
- Opening a live pane requests control and the phone’s grid size. The terminal menu offers Take control and Release control. Browsing thumbnails uses read-only snapshots.
- The terminal streams snapshot plus incremental VT, with real Ghostty
  scrollback, copy selection, OSC 8/printed links, Nerd Fonts and mouse-aware
  full-screen scrolling. Shared PTY dimensions affect other attached clients.
- Typing uses Rex’s ordered key-event stream with up to eight requests in flight.
  Delayed acknowledgments no longer stop terminal output or rendering. Adjacent
  queued plain text can be combined without delaying the first keystroke.
- The one-row keyboard dock offers modifiers, a hold-and-slide arrow joystick, a dedicated Enter key,
  hold/repeat, Ctrl shortcuts and an expandable panel with F1–F12.
- In **Preferences → Display → Appearance**, choose **Light**, **Dark**, or **System**. Appearance shows the palettes for the active brightness. Tap a palette to preview it immediately. The light and dark selections are saved separately, and **System** follows the device. Both selections default to **Device colors**, which uses Android’s dynamic colors on Android 12 and later and standard Material colors on earlier versions. The terminal uses Graphite’s dark ANSI colors and Folio’s light ANSI colors.
- Reconnect notices expose input-paused state and Retry now. Network changes
  trigger a retry. Check the pane before resending input whose delivery is uncertain.

See [protocol details](PROTOCOL.md) and [device testing](TESTING.md). Bundled third-party notices are in `app/src/main/assets/licenses/`. [Project license](../LICENSE) · [Third-party notices](../THIRD_PARTY_NOTICES.md)

## File and image uploads

In a pane, use **⋮ → Attach file** to upload a file or **⋮ → Attach image** to pick a photo. You
can also paste an image from the clipboard or a supported keyboard. Uploads use
the connected Rex server and require Rex API revision 11 or newer. Rex inserts
the uploaded path into the pane where you started the upload. [Upload validation](../BUILDING.md#native-upload-checks)
