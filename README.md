<div align="center">
  <img src="android/app/src/main/res/drawable-nodpi/concertina_mark.png" width="96" height="96" alt="Concertina icon">

  # Concertina

  **An open-source Android terminal client for Superlogical Rex.**

  [Download](#installation) · [Features](#features) · [Getting Started](#getting-started) · [Architecture](#architecture) · [Build from Source](#building-from-source) · [Docs](#documentation)
</div>

---

Concertina brings your Superlogical Rex workspaces to Android phones and tablets. Connect to one or more Rex servers over HTTPS, WSS, SSH, or built-in Tailscale/Headscale to manage persistent terminal sessions, tabs, and split panes, browse and preview remote files, forward ports, and monitor long-running tasks from mobile.

Concertina is an independent, unofficial client for Superlogical Rex. It runs on **ARM64 (`arm64-v8a`)** devices with **Android 9 (API 28)** or later.

## Features

### Terminal & Rendering
- **Ghostty terminal core**: Powered by `libghostty` with smooth incremental scrollback, text selection, clickable URLs and file paths, and inline **Kitty graphics** (tap inline Codex images to inspect them without downloading).
- **Themes & typography**: Bundled JetBrains Mono, Nerd Font glyphs, and Noto Symbols, paired with 9 built-in color palettes plus system/device themes and separate Light and Dark selections.
- **Explicit control handoff**: Opening a live terminal takes input control and resizes the shared pane to your screen; choose **⋮ → Release control** to watch read-only without resizing other attached clients.
- **Offline preview mode**: Tap **Try preview** on the welcome screen to explore the terminal, gestures, and keyboard before adding a server.

### Multi-Server Workspace
- **Unified navigation**: Manage multiple Rex servers in one workspace and search across servers, sessions, tabs, and panes by name, running program, or working directory.
- **Full layout management**: Create, rename, split, reorder, and close sessions, tabs, and panes; move running tabs between sessions on the same server; dock or minimize floating panes.
- **Touch navigation**: Swipe horizontally to switch tabs (and pull further at the ends to switch sessions), two-finger swipe right to open **Workspace**, or jump between panes via the pane overview map.

### Activity and requests
- Open [Workspace → Activity](android/README.md#review-work-without-taking-control) to see updates across servers. Inspect, search or share output without resizing the desktop terminal. Choose **Take control** when you want to type.
- [Answer live prompts](android/README.md#answer-a-rex-prompt) from Rex actions. Review the destination before letting a program [open a link, preview a file or start a browser sign-in](android/README.md#open-a-link-or-file-from-a-program).

### Mobile Keyboard & Input
- **Customizable keyboard bar**: Quick access to `Esc`, `Ctrl`, `Alt`, `Shift`, `Tab`, a slide-to-repeat **arrow joystick**, a **Symbols** picker, custom Ctrl shortcuts, text **macros**, and a customizable **Fn** menu.
- **Program-aware ergonomics**: Context-aware Enter/Send actions for interactive tools, optional terminal voice typing, and large clipboard sharing (up to 1 MiB for explicit copies).

### Networking & Security
- **Direct & tunneled connections**: Connect via HTTPS/WSS, SSH (automatically locating/starting `rex` or attaching to an explicit Unix socket like `ssh://user@host/tmp/rex.sock`), or keyless **Tailscale SSH**.
- **Built-in Tailscale & Headscale**: Join your tailnet directly inside Concertina without a separate VPN app, or route over your phone's existing network/VPN.
- **Sensible defaults**: SSH private keys are encrypted with **Android Keystore**, SSH host fingerprints require explicit trust, remote clipboard writes are off by default, and cleartext HTTP/WS is restricted to loopback (`127.0.0.1` / `[::1]`).

### Remote Files, Previews & Transfers
- Use **⋮ → Files** to browse a shell’s working directory, upload files or folders, and download multiple selections. Choose **Open folder in Rex tab** to keep a file browser in the session.
- [Choose a pane type and host](android/README.md#choose-a-pane-type-and-host) on servers that support hosted shells and terminal plugins. Files, attachments and forwards follow the selected pane’s host.
- **Terminal attachments**: Attach files or paste images directly into a controlled pane so Rex inserts the remote path for you.
- **Offline file previews**: Tap remote file paths (including `:42` and `#L42-L48` ranges, plus WSL drive mapping on Windows servers) to preview syntax-highlighted code and logs, Markdown, HTML, SVG, images, video/audio, PDFs, JSON, CSV/TSV tables, DOCX/PPTX/XLSX documents (read-only, no macros or formula evaluation), and ZIP archives.

### Port Forwarding, Alerts & Recovery
- **Port forwarding**: Tap `localhost` links in terminal output, pick auto-detected TCP services running in the current terminal, or configure manual forwards (up to 64 active forwards).
- **Background task alerts**: Opt in to notifications for task completions and requests for attention across connected servers.
- **Resilient reconnection**: Resumes broken terminal streams from the last received byte offset when possible, pauses typing while reconnecting, and warns if the last input was unconfirmed so commands are not silently duplicated.

## Requirements

- **Android device**: ARM64 (`arm64-v8a`) phone or tablet running **Android 9 (API 28)** or newer.
- **Rex server**: A reachable Superlogical Rex server supporting API revision 7 or later. Features such as session bootstrap (rev 8+), file uploads (rev 11+), port forwarding (rev 14+), moving tabs between sessions (rev 22+), and pane close undo (rev 23+) activate automatically when supported by the server. See the [Protocol reference](android/PROTOCOL.md) for details.

## Installation

### Download a prebuilt APK

Stable and Development are release channels for **Concertina** (`io.github.r1x1.concertina`). Both use the same installation, servers and settings. To switch channels, install a build with the same or a higher build number. You can check your version and build number in **Settings → About**.

| Channel | APK | Version |
| --- | --- | --- |
| [Stable](https://github.com/r1x1/concertina/releases/tag/stable) | `concertina-stable-<sha>.apk` | `YYYY.MM.DD-stable` |
| [Development](https://github.com/r1x1/concertina/releases/tag/development) | `concertina-release-<sha>.apk` | `YYYY.MM.DD-development` |

If you installed the older `io.github.r1x1.concertina.stable` package, its data stays in that installation. Keep it until you’ve set up and checked your connections in Concertina.

1. Download the APK from your chosen release.
2. *(Optional)* Verify the signing certificate using the downloaded file's path.

   ```sh
   apksigner verify --print-certs path/to/concertina.apk
   ```

   Both channels use the same SHA-256 certificate digest.

   ```text
   35a5e300d46da8245c4d27aabd60df15a2981d19dedf9674ff341f25c065d013
   ```

3. Install the APK on your Android device (enable *Install unknown apps* for your browser or file manager if prompted).

> **Tip:** Debug builds built from source use `io.github.r1x1.concertina.debug`, so they can be installed side by side with the release app without affecting your saved servers or settings.

## Getting Started

1. **Explore offline (optional):** Tap **Try preview** on the welcome screen to try the terminal, keyboard toolbar, and gestures without connecting to a server.
2. **Add a server:** Tap **Add server** (or open **Workspace → ⋮ → Servers → +**). Enter an HTTPS/WSS URL (such as `https://rex.example.com`) or an SSH address (`ssh://user@host`), choose **Phone network / VPN** or **Built-in Tailscale**, and tap **Save & connect**. See [Connect to Rex](docs/connections.md) for SSH keys, Tailscale SSH, and Headscale setup.
3. **Open a session:** Open **Workspace** (four-window button or two-finger swipe right) to pick an existing session/tab or tap **New session**. Tap a tab to open it, or tap the arrow beside a split tab to pick a specific pane.
4. **Control or watch:** Opening a live pane requests input control and resizes the terminal to fit your screen. Use **⋮ → Release control** to keep watching without resizing other clients, and **⋮ → Take control** when you want to type again.

For touch gestures, keyboard customization, file browsing, previews, uploads, port forwarding, and task alerts, see the full [Android user guide](android/README.md).

## Permissions & Privacy

Concertina includes no analytics or telemetry, disables Tailscale log uploads (`ts_omit_logtail`), and sets `android:allowBackup="false"` so credentials and workspace state are not uploaded to cloud backups.

| Permission | Purpose |
| --- | --- |
| `INTERNET`, `ACCESS_NETWORK_STATE`, `CHANGE_NETWORK_STATE` | Connect to Rex servers and detect network changes for stream recovery. |
| `ACCESS_LOCAL_NETWORK` | Reach Rex servers on your local network. |
| `POST_NOTIFICATIONS` | Show optional task-completion alerts and foreground service status notifications. |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE` | Keep user-started port forwards and optional background task monitoring running when requested. |

## Architecture

Concertina is a multi-language repository combining a Compose Android UI with native Rust and Go libraries:

```text
concertina/
├── android/   Kotlin + Jetpack Compose (Material 3) app, terminal canvas, file/media viewers, and UI tests
├── core/      Rust workspace (concertina-core, concertina-jni, concertina-probe):
│              Rex control/data protocols, file transfers, port forwarding, libghostty bridge, and RXT8 JNI encoder
├── network/   Embedded Go networking library (tailscale.com/tsnet + x/crypto/ssh) for built-in Tailscale/Headscale and SSH
├── docs/      User and protocol guides (connections, recovery, uploads)
└── scripts/   Local signing, APK verification, and release publishing scripts
```

## Building from Source

Builds are supported on **x86-64 Linux** and **macOS**. Install Git, `curl`, a C compiler, `rustup` (Rust 1.93+), and [mise](https://mise.jdx.dev/) (which pins Java, Go, Task, `uv`, and the Android command-line tools via [mise.toml](mise.toml)):

```sh
mise trust
mise install
rustup target add aarch64-linux-android
mise exec -- sdkmanager 'platforms;android-37' 'build-tools;36.0.0' 'ndk;30.0.16248370' 'platform-tools'
```

Gradle automatically builds the Rust, Go, and pinned Ghostty/Zig native libraries. Common tasks from the repository root:

| Command | Description |
| --- | --- |
| `task dev` | Build a debug APK (`android/app/build/outputs/apk/debug/`) |
| `task test` | Run release-script, Go (`-race`), Rust/JNI, and Android JVM unit tests (no device required) |
| `task lint` | Run Android release lint |
| `task preview` | Render Compose UI previews to PNGs without a device (`task preview:list` to see groups) |
| `task build` / `task build:stable` | Build an unsigned ARM64 development or stable APK |
| `task release:local` / `task release:local:stable` | Build, sign, and verify a local development or stable APK |

See [BUILDING.md](BUILDING.md) for full build instructions, local release signing, Clippy checks, and APK verification.

## Documentation

| Topic | Document |
| --- | --- |
| Gestures, keyboard, files, previews, uploads & port forwarding | [Using Concertina on Android](android/README.md) |
| Connecting over HTTPS, WSS, SSH, Tailscale & Headscale | [Connect to Rex](docs/connections.md) |
| Reconnection behavior & handling unconfirmed input | [Connection recovery](docs/connection-recovery.md) |
| Toolchain setup, signing & APK verification | [Building Concertina](BUILDING.md) |
| Compose previews, device tests & live-server checks | [Testing Concertina on Android](android/TESTING.md) |
| Rex API revisions, data streams & `RXT8` JNI packets | [Android protocol reference](android/PROTOCOL.md) |
| Rex compatibility and proposed features | [Feature audit through API 57](docs/rex-feature-audit.md) · [Mobile workspace proposal](docs/rex-workspace-model.md) |
| Terminal file upload reservation & streaming protocol | [Terminal upload protocol](docs/REX_UPLOADS.md) |
| Command-line session inspector & Ghostty viewer | [Rust probe & viewer](core/probe/README.md) |

## Support, Acknowledgments & License

Concertina is independent of Superlogical Rex. Maintenance is best effort, and compatibility with future Rex releases is not guaranteed.

Concertina builds on the work of several open-source projects, including code and artwork adapted from [Rexling](NOTICE) (Apache-2.0), [Ghostty](core/native/GHOSTTY_LICENSE.txt) (`libghostty`), [Tailscale](network/go.mod) (`tsnet`), JetBrains Mono / Nerd Fonts, and Lucide icons.

Original Concertina code is licensed under the [MIT License](LICENSE). See [NOTICE](NOTICE) and [android/app/src/main/assets/licenses](android/app/src/main/assets/licenses) for complete third-party notices and license texts.
