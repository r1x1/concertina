# Terminal file uploads

Concertina uploads one file at a time to the selected Rex server, session and pane. The Android app stages a nonempty file of up to 100 MiB. A server can enforce a lower limit. File attachments, photo picker selections, clipboard images and keyboard image input use the same transfer protocol.

## Reserve the upload

The client opens a separate control connection, requesting Rex API revision 11 with a minimum of 7. It checks the negotiated revision before reserving anything. After attaching the target session, it calls `com.superlogical.terminal.upload_begin` with this payload.

```json
{
  "session_id": "session:<uuid>",
  "block_id": "block:<uuid>",
  "args": {
    "ref": "upload:<uuid>",
    "name": "image.png",
    "size": 12345
  }
}
```

The server returns a ticket for the data connection. An older revision or a missing method produces an upgrade prompt.

## Transfer and completion

1. Open a WebSocket at `/api/data` with subprotocol `rex.data.bytes.v1`. Send a binary hello containing `0x01` and the 16 bytes of the base64url-decoded ticket. Validate the 32-byte welcome.
2. Send the raw file in chunks of up to 16 KiB. Ping checkpoints every 256 KiB, earlier on slow sends, and after the last chunk let the client show acknowledged progress and bound unacknowledged data to 4 MiB.
3. Once the server acknowledges receipt of the last chunk, send an empty binary message to mark EOF. A normal server close confirms completion. Rex inserts the path in the original pane.
4. A cancellation before EOF closes the stream. After attempting EOF, a cancellation or lost confirmation leaves the outcome uncertain. Check the original pane before starting another upload.

The loopback tests exercise the real control and data WebSocket exchange. [Upload implementation](../core/src/upload.rs) · [Protocol tests](../core/tests/uploads.rs)
