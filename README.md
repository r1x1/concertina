# Concertina Terminal

<img src="android/app/src/main/res/drawable-nodpi/concertina_mark.png" width="96" height="96" alt="Folded Concertina mark">

## Overview

A mobile terminal for Superlogical Rex. Pick up any session, tab, or pane from your phone.
Concertina also runs on Android tablets, with touch controls for everyday shell work, Codex and Claude.

## Build and verify Concertina

The release package is `io.github.r1x1.concertina`. On a configured checkout, run these tasks from the repository root.

```sh
task test
task lint
task release:local
task verify
```

The signed ARM64 APK and SHA-256 checksum are in `android/dist/`.
Android 9 (API 28) or newer is required. First-time builders need the SDK
components and their own release key. [Build instructions](BUILDING.md)

## Security defaults

- Use HTTPS, WSS or SSH for remote Rex servers. Native cleartext connections are limited to numeric loopback for local fixtures. Custom Headscale control and browser sign-in use HTTPS.
- Remote terminal clipboard writes start disabled. Enable them per server in **Preferences → Network**. Terminal input requests private keyboard mode and suppresses suggestions by default. To use the keyboard microphone, turn on **Preferences → Keyboard → Terminal voice typing**. This lets your keyboard apply its usual learning settings to terminal input.
- SSH keys are encrypted individually using Android Keystore. The connection path unlocks the assigned key on demand. Delete a key in **SSH keys** to erase its stored copy.
- Every new phone port forward requires confirmation. An open TCP listener is reachable by other apps on the phone. Use services with their own authentication and stop the forward when finished.
- Downloads are limited to 256 MiB and the free space available above a 64 MiB staging reserve. The native stream enforces the byte limit even if a server misstates its size.
- The embedded Tailscale client is optional and compiled with log uploads disabled. Enabling it still connects to the selected control plane and the network services needed to reach peers.
- The command-line probe escapes control characters in interactive snapshots. Its diagnostic trace records frame directions only. Files explicitly selected for raw captures can contain the full terminal session.

## Features

- **Connection options** — SSH with encrypted key storage or keyless Tailscale SSH,
  optional built-in Tailscale and custom Headscale control servers. [Connection setup](docs/connections.md)
- **Servers and sessions** — connect to multiple Rex servers, create and rename
  sessions, and restore your last session, tab and pane.
- **Workspace browser** — the four-window button opens Workspace. In **Preferences → Display → Workspace view**, choose Overview for thumbnail contact sheets, Sidebar for a text outline beside the open terminal, or Focus for larger pane previews grouped by server, session and tab. Search finds matching panes and shows where they belong. Use a session, tab, or pane’s actions menu to reorder its siblings. To reorder servers, open **⋮ → Servers → Reorder**. Drag a row or tap its arrows. Server and session order is saved on this device. Tab and pane moves update the active Rex session.
- **Automatic pane takeover** — opening a pane takes control and resizes its
  terminal to fit your screen, letting terminal applications reflow their text.
- **Kitty graphics** — display terminal images through libghostty, including
  PNG/RGB/RGBA images, transparency and animation. Images restore with the
  terminal snapshot when reconnecting.
- **Keyboard and touch controls** — customize the keyboard toolbar and Ctrl
  shortcuts. Use the arrow joystick, navigation popup, and function keys.
- **File and image uploads** — attach files or paste images with upload progress
  and cancellation. Rex inserts the uploaded path into the destination terminal.
  Requires Rex API revision 11 or newer.
- **Port forwarding** — open remote TCP services in your phone’s browser, with
  automatic reconnection and background forwarding. Requires Rex API revision 14
  or newer.
- **Task status and alerts** — track working tasks, finished tasks and
  requests for attention directly in the workspace and optional background alerts.
- **Display options** — follow Android’s colors by default or choose from nine Selene palettes separately for light and dark mode. Set appearance, terminal font size and status bar visibility in Preferences.


See the [Android guide](android/README.md) for more details.

## Project status and license

Concertina is an independent, unofficial client maintained on a **best-effort basis**.
Compatibility with future Rex versions and ongoing support are not guaranteed.
The app is provided **AS IS**, under the terms of the license.

Project code is licensed under the [Apache License 2.0](LICENSE). See the [project notice](NOTICE) and [third-party notices](THIRD_PARTY_NOTICES.md) for attribution and asset licenses.
