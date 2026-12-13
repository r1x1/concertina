# Concertina Terminal

<img src="android/app/src/main/res/drawable-nodpi/concertina_mark.png" width="96" height="96" alt="Folded Concertina mark">

Concertina is an unofficial Superlogical Rex terminal client for Android phones and tablets. It runs on ARM64 devices with Android 9 (API 28) or later.

## Get started

Tap **Try preview** to explore the terminal offline. To work with live sessions, tap **Add server** and [connect to Rex](docs/connections.md) over HTTPS, WSS or SSH. You can use the phone’s network, an existing VPN or the built-in Tailscale client.

Open **Workspace** to find a session or tab across connected servers. Tap a tab to open it or use the arrow beside a split tab to choose a pane. Opening a live terminal requests control and resizes the shared terminal. Other attached clients can see the size change. Use **⋮ → Release control** to keep watching.

The [Android guide](android/README.md) covers touch gestures, keyboard shortcuts, task alerts, file previews, uploads and port forwarding.

## Build and test

Follow the [build guide](BUILDING.md) to install the toolchain. From the repository root, run `task dev` for a debug APK, `task test` for host tests and `task lint` for Android lint. The guide also covers signing and verifying a [local release](BUILDING.md#sign-a-local-release).

| For help with | See |
| --- | --- |
| Reconnecting or checking unconfirmed input | [Connection recovery](docs/connection-recovery.md) |
| Testing on a phone or emulator | [Android testing](android/TESTING.md) |
| Rex API revisions and terminal streams | [Protocol reference](android/PROTOCOL.md) |
| Inspecting a session from the command line | [Rust probe and Ghostty viewer](core/probe/README.md) |

## Support and license

Concertina is independent of Superlogical Rex. Maintenance is best effort. Compatibility with future Rex releases is not guaranteed.

Concertina’s original code uses the [MIT License](LICENSE). See [NOTICE](NOTICE) and the [bundled licenses](android/app/src/main/assets/licenses) for third-party code and artwork.
