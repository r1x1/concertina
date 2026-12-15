# Terminal upload protocol

[Android](../android/app/src/main/java/io/github/r1x1/concertina/ImageUploads.kt) prepares one nonempty file at a time. Concertina sends the full 64-bit file size to Rex, which can refuse a reservation with `too_large`. A batch shares one control connection to the original server, session and pane. Each file gets its own ticket and data stream.

For a seekable document, Android keeps the descriptor open for retries. The native worker duplicates it and rewinds before sending. For a pipe or a provider that grants only a range of bytes, Android copies the granted stream to a private file in 64 KiB chunks. This gives Rex a known size before reservation and lets a retry start from the beginning.

## Reserve a file

The [upload client](../core/src/upload.rs) negotiates API revisions 7–11 and stops before reservation if Rex selects a revision below 11. It attaches to the session and calls `com.superlogical.terminal.upload_begin` for each file.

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

The client starts the WebSocket upgrade to `/api/data` (`rex.data.bytes.v1`) while awaiting the ticket. If the upgrade returns HTTP 409 or 425, it [retries the upgrade once](../core/src/data.rs) with the reservation already in place.

## Transfer and confirm

1. Send a binary hello containing `0x01` followed by the 16 bytes of the base64url-decoded ticket. Validate the 32-byte welcome.
2. Send chunks of up to 16 KiB. Ping after 256 KiB or 250 ms of sending and after the last chunk. Matching pongs confirm receipt. Pause at 4 MiB of unacknowledged data.
3. After the final pong, send an empty binary message to mark EOF. Only a normal server close confirms success. Rex inserts the path into the original pane.

**If confirmation is lost after attempting EOF, check the pane before uploading again.** The path may already be there. Android disables retry for uncertain outcomes. When retry is available, the batch continues at the failed file.

See the [loopback tests](../core/tests/uploads.rs) and [test command](../BUILDING.md#native-upload-checks).
