# Connection recovery in Concertina

## Opening the app

[RexModel](../android/app/src/main/java/io/github/r1x1/concertina/RexModel.kt)
starts the active server first, then the other servers the user chose to
keep connected. Each [native client](../core/jni/src/engine.rs) runs one
control handshake at a time. Resuming an already active client, validating
the same route or tapping **Retry now** just as a handshake begins leaves
that attempt running. A successful handshake clears the retry deadline.

A route replacement can cancel a pending handshake. A healthy connection
stays up through route callbacks until I/O fails. Without an available
network, the app waits for the next route instead of running a retry timer.

## Activity and process lifetime

When Android replaces the activity, the old view loses input immediately.
The retained model keeps its connections. If the replacement never starts,
a one-second timeout releases control and pauses the clients.

Leaving the app normally pauses the clients immediately. They attempt a
bounded release of owned panes and drop the sockets. A new process must
open fresh connections. The app remembers the session label and whether
the terminal was open per endpoint. Recovery uses terminal contents only
from the current process's memory.

## Terminal output

If the selected output stream fails while control is healthy, the
[stream recovery code](../core/jni/src/stream_recovery.rs) tries to resume
from the last received byte. A known-expired token skips that request.
Rejection falls back to a fresh snapshot on the same control connection.
If the replacement fails before any output arrives, or control fails, the
client uses normal reconnect backoff. Navigation cancels obsolete work.

This adds no polling or keepalives. A rejected resume can cost one extra
request. The loopback tests count data tickets and control connections.
They do not measure total bandwidth on a real network.

## What the user sees

| Situation | Presentation |
| --- | --- |
| Returning to the same pane | A compact restoring bar expands after 400 ms. The previous frame is dimmed and timestamped. |
| Waiting between attempts | The countdown uses the native retry deadline. Retry disappears during a handshake. |
| No network | A static illustration and Workspace action replace the countdown. |
| Reopening the app | The saved destination appears on an empty surface until the pane is ready. |
| Creating a session | An empty screen identifies the server. Creation uses the connected server and is never replayed. |
| Lost input acknowledgment | A warning remains on the affected pane after recovery until dismissed. The client never resends that input. |
| Session ended | The client forgets that session and offers Workspace and New session. |
| Connected | A controlled pane accepts input again. A pane controlled elsewhere keeps its read-only controls. |

During recovery the terminal preview has no input connection, mouse actions
or toolbar. Workspace remains available for switching servers. The retry
clock updates locally and only the heading announces phase changes.

## Verification

Run `task test` and `task lint`. The native tests exercise delayed welcome,
route changes, session loss, stream resumption and snapshot fallback.
[Android testing](../android/TESTING.md) covers the device setup for the
Compose and activity recreation tests. On a phone, also check light and dark
themes, a process restart, rotation, switching apps during heavy output and
recovery while another client owns the pane.
