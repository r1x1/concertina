# Android protocol reference

## Rex control connections

Concertina opens `/api/control` with the WebSocket subprotocol `rex.control.v1`. Each [control connection](../core/src/control.rs) advertises a minimum API revision of 7 and a maximum based on its purpose. Rex selects a revision in that range.

| Connection | Maximum | Feature requirements |
| --- | ---: | --- |
| Foreground workspace | 57 | Bootstrap with data tickets requires 8, minimizing a floating pane 9, tab transfer 22, pane undo 23, program resume status 24 and creation retry keys 26. |
| Background monitor and URL check | 9 | These connections read metadata without taking control of a pane. |
| Activity, program and pane catalogs | 48 | Read the block UI and placement on the same revision as the workspace when possible. |
| [Read-only output](../core/jni/src/inspection.rs) | 48 | Requires a terminal renderer with `format`. Regions require 37 and the block’s own `area` support. |
| [File upload](../docs/REX_UPLOADS.md) | 11 or 48 | Requires 11 and `upload_begin`. Hosted terminals use 48. |
| [File download](../core/src/download.rs) | 19 or 48 | Requires `download_begin`. Hosted terminals use 48. |
| [Files and archives](../core/src/files.rs) | 48 | Requires `list_dir` to browse and `fs.fs` for archive transfers. |
| [TCP forwarding](../core/src/forward.rs) | 48 | Requires 14 and ownership of the tunnel block. Hosted forwards require 48. |

The [workspace client](../core/jni/src/engine.rs) reads program resume records for the terminal menu. It passes status fields to Android and discards the command.

The negotiated revision in each welcome determines which features that connection can use. The server maximum is shown separately. Only foreground workspaces advertise an interactive app identity.

Pane close requests ask for 60 seconds of retention at revision 33 and above. Revisions 23–32 use the original boolean flag. The Undo button expires after 55 seconds. Closing a tab is permanent. Creation requests with a retry key may retry a missing reply once on the same socket. Disconnects, server rejections, input and tab moves never trigger that retry.

At revisions 45–47 a pane can live elsewhere while views omit the host record. New tabs explicitly target the session server, and splits require confirmation. Concertina skips directory inheritance and withholds host-dependent pane and plugin operations. At 44 and earlier, panes run on the session server. Restarting a plugin requires revision 44 or later and a confirmed local connection.

## Rex data streams

From revision 8 the workspace uses `session.bootstrap` to subscribe, list sessions and restore the saved session with a terminal ticket. Revision 7 and a fresh connection after rejected bootstrap use `session.attach_all` and `session.attach`. Missing or expired tickets fall back to `data.connect`. A separate [WebSocket](../core/src/data.rs) at `/api/data` uses `rex.data.terminal.v1`. Libghostty restores the initial snapshot and applies subsequent terminal output. [Stream recovery](../docs/connection-recovery.md) uses a reconnect token and byte offset.

File transfers and forwarded TCP connections use `rex.data.bytes.v1` on the same data endpoint. At 48+ the host record travels with the operation. The session server creates detached filesystem and tunnel blocks on that host and reports their ownership. For archives, both the routing record and the filesystem identity must match the original pane. Hosted file reservations issue a ticket for the remote server. Concertina asks the session server for a proxy ticket with `data.connect` and the same stream reference, without reserving the file a second time.

From revision 47, a block that advertises the terminal UI uses the same stream as a shell, with renderer operations dispatched through `block.method` and input through `block.event`. Older revisions use the creator name. Placed blocks remain in the layout and close checks when unavailable or unsupported. They have no preview or input until an available, supported UI is reported. Detached helpers stay outside the pane list.

The Android picker omits `com.superlogical.fs.browser` because Concertina has its own Files view. Browser panes already in a Rex session remain valid terminal renderers.

The workspace refreshes `block_creator.list`, `hosts.list` and `server.status` after reconnect and capability changes. New panes inherit their anchor’s routing record unless a different target is selected. Only the session server's catalog is available up front. A remote server can still reject the chosen flavor. A host record is never replaced with a filesystem ID. The client uses per-pane process evidence for Windows terminals on other hosts and otherwise leaves the shell choice to the host.

The pane menu exposes actions with fixed server-provided arguments. Local shells use the creator list. Plugins, file browsers and hosted panes use the selected block’s own `session.describe_block` response. Actions stay bound to the session, pane, host, creator and catalog generation through confirmation. The session server’s plugin updates apply only to panes on that server. Plugin restart is restricted to a matching local plugin and a Unix socket or named pipe peer reported by Rex. These actions are separate from custom server key bindings.

## Activity and output

A separate reader uses `session.attach_all` and `session.view` to locate the exact placed block, even after a tab moves. It never joins a session, changes focus, takes a block or resizes a terminal. `format` and `blob_read` use the same block and connection. Long responses must retain the original blob ID, byte offset and total. A region request fails if the pane’s own format schema lacks `area` since older hosts can otherwise silently return an entire transcript.

Activity and notification routes bind to a saved server ID, endpoint, block, task key and reported version. Reading a report leaves other tasks and newer versions unread. Input stays detached during review. The switch to interactive mode requires explicit user action and a matching navigation response from the selected workspace.

## Client requests

Interactive requests belong to a specific control connection. A bootstrap view can supersede layout events but cannot replace a prompt or a pending call. The workspace retains those events, removes pending requests on disconnect and excludes request contents from status polling and traces. Android receives a bounded list of requests when the list changes or the frame baseline resets.

Only live `client_prompt_requested` events at revision 17+ can accept text, item IDs or an explicit cancellation. The first response ends the prompt on other devices through `client_prompt_ended`. A refusal to display an unsupported prompt is separate from cancelling it for everyone. Unsupported cross-server calls and unknown actions receive `not_supported`.

For `client_perform_requested`, the server identifies the requester but passes through the supplied session and block IDs. Concertina verifies the caller in `client.list` and checks the exact pane and host in `session.view` without focusing the pane. It repeats the check after consent. Rex serializes actions per client. The outcome event `client_performed` includes the recipient, requester and action but no call ID. It retires a timed-out request even when the requester chose a shorter timeout than the default ten seconds.

For `client.url.open`, the UI confirms an HTTP(S) origin or a remote file. An explicit web request can arrive without a session. A file, loopback link or callback requires a verified source pane. A second check binds the approval to the same connection, call and source. If a forward was needed, Concertina rechecks after binding and before opening. The terminal connection sends `client.reply` with a null result for an accepted handoff, or with `refused`, `not_supported` or `internal`. Dispatching a URL does not establish whether a sign-in succeeded.

The foreground port service owns temporary listeners independently of the workspace. A sign-in uses the supplied `args.forward` or a loopback OAuth `redirect_uri` on older CLIs. Conflicting destinations are rejected. The callback binds the specified port on IPv4, IPv6 or both for `localhost`. It never falls back to another port or replaces a saved forward. The first bidirectional exchange ends it at remote EOF or after three idle seconds for keep-alive. Empty TCP preconnections do not count. The native worker enforces a five-minute callback limit and a 30-minute browser link limit. A temporary listener stops on connection failure.

## Native display updates

The [Rust encoder](../core/jni/src/updates.rs) sends `RXT8` packets over JNI to the [Kotlin decoder](app/src/main/java/io/github/r1x1/concertina/TerminalUpdates.kt). Each packet carries a revision, optional metadata, a main frame update and any pane previews.

The main update can replace, patch, clear or retain the frame. Deltas use the last frame sent to Android. An unknown base revision, a different main pane or a grid resize requires a fresh frame. Additional panes keep separate baselines.

Rows carry styled cells and links. Image IDs and generations let placements change without resending pixels. The keyboard can track the input position even when the program hides its cursor.
