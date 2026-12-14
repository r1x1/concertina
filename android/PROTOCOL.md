# Android protocol reference

## Rex control connections

Concertina opens `/api/control` with the WebSocket subprotocol `rex.control.v1`. Each [control connection](../core/src/control.rs) advertises a minimum API revision of 7 and a maximum based on its purpose. Rex selects a revision in that range.

| Connection | Maximum | Feature requirements |
| --- | ---: | --- |
| Foreground workspace | 37 | Minimizing a floating pane requires 9, undoing a pane close requires 23, program resume **status** requires 24, and Concertina enables bootstrap and tab transfers at 37. |
| Background monitor and status queries | 9 | These connections read metadata without taking control of a pane. |
| [File upload](../docs/REX_UPLOADS.md) | 11 | Requires 11 and `upload_begin`. |
| [File download](../core/src/download.rs) | 19 | Requires `download_begin`. The client checks the method by calling it. |
| [TCP forwarding](../core/src/forward.rs) | 14 | Requires 14 and ownership of the tunnel block. |

The [workspace client](../core/jni/src/engine.rs) reads program resume records for the terminal menu. It passes status fields to Android and discards the command.

## Rex data streams

At revision 37 the workspace uses `session.bootstrap` to subscribe, list sessions and restore the saved session with a terminal ticket. Earlier revisions use `session.attach_all` and `session.attach`. Missing or expired tickets fall back to `data.connect`. A separate [WebSocket](../core/src/data.rs) at `/api/data` uses `rex.data.terminal.v1`. Libghostty restores the initial snapshot and applies subsequent terminal output. [Stream recovery](../docs/connection-recovery.md) uses a reconnect token and byte offset.

File transfers and forwarded TCP connections use `rex.data.bytes.v1` on the same data endpoint.

## Native display updates

The [Rust encoder](../core/jni/src/updates.rs) sends `RXT8` packets over JNI to the [Kotlin decoder](app/src/main/java/io/github/r1x1/concertina/TerminalUpdates.kt). Each packet carries a revision, optional metadata, a main frame update and any pane previews.

The main update can replace, patch, clear or retain the frame. Deltas use the last frame sent to Android. An unknown base revision, a different main pane or a grid resize requires a fresh frame. Additional panes keep separate baselines.

Rows carry styled cells and links. Image IDs and generations let placements change without resending pixels. The keyboard can track the input position even when the program hides its cursor.
