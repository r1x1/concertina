# Concertina protocol implementation

## Rex connections

Concertina opens `/api/control` with the WebSocket subprotocol `rex.control.v1`. The hello advertises a range of Rex API revisions. The server selects the negotiated revision. Foreground workspaces request up to revision 24. Background monitoring and status queries request up to revision 9. Both accept revision 7 or newer within their advertised range. [Control negotiation](../core/src/control.rs)

| Operation | API revision used by the client |
| --- | --- |
| File upload | 11 on a dedicated connection |
| TCP forwarding | 14 on a dedicated connection |
| File download | Up to 19 on a dedicated connection with `download_begin` support |
| Undo Close | 23 or newer on the workspace connection |
| Resume a program | 24 on the workspace connection |

The control connection attaches a session and obtains a ticket for a block. Terminal data uses a separate WebSocket at `/api/data` with subprotocol `rex.data.terminal.v1`. The client restores the snapshot in libghostty and applies the subsequent VT bytes. Data resume uses the stream's reconnect token and byte offset. File transfers use the `rex.data.bytes.v1` subprotocol. [Terminal data](../core/src/data.rs) · [File uploads](../docs/REX_UPLOADS.md)

## Native display updates

The native actor publishes revisioned updates to the Kotlin renderer. The current JNI envelope starts with `RXT8`. It carries changed metadata and either a full frame, a delta, a clear instruction or an unchanged-frame marker. A missing base revision or a changed pane identity resets the baseline. Grid dimension changes require a full frame.

Rows include styled cells and hyperlink ranges. Image updates identify pixel data by image ID and generation, and carry placements separately. The encoder tracks the input position independently of visible cursor presentation. This allows the IME to anchor input while a terminal program hides its cursor. [Frame encoder](../core/jni/src/updates.rs)

For a foreground image clipped at the top or bottom, Android can reuse an earlier bitmap and adjust the source rectangle. The encoder checks every visible RGBA byte against the earlier source before doing this. It only omits the pixel payload when the decoder already has that source in the preceding frame. The [source cache](../core/jni/src/image_cache.rs) retains at most 16 images and 4 MiB per handle and resets on a full frame or clear.
