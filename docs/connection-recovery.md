# Reducing reconnects in Concertina

This is a proposal for the Android workspace. The first two changes remove
avoidable handshakes without adding probes, polling or a background service.

## 1. Allow one connection attempt per server

[RexModel](../android/app/src/main/java/io/github/r1x1/concertina/RexModel.kt)
starts the saved connections during initialization. The first activity start
also sends `resume` to every client. In the [native actor](../core/jni/src/engine.rs),
an in-flight handshake has a `connect_task` but no `control` yet. A resume at
that point can schedule a second attempt that survives the first success.

In a local test with a delayed loopback welcome, one `connect` advanced
`connectionEpoch` to 1. Sending `resume` during that welcome advanced it to 2.
With the following two changes, both cases ended at 1.

- Ignore `resume` unless the actor was paused. Keep the first attempt in
  `connecting` so a cold start doesn't suggest an outage.
- Clear the retry deadline on success. Only start a scheduled attempt when
  there is no live control connection or pending handshake.

Also coalesce repeated online notifications for the same route during an
attempt. Keep explicit cancellation on network loss, route replacement or
settings changes. Preserve the existing behavior that keeps a healthy
connection across network callbacks until I/O fails.

## 2. Separate activity replacement from leaving the app

[MainActivity.onStop](../android/app/src/main/java/io/github/r1x1/concertina/MainActivity.kt)
guards the alerts flag during configuration changes, but always calls
`model.pause()`. That makes every client release its panes and drop its sockets.

During configuration replacement, detach the old view and cancel key repeats,
composition and pending input. Keep the retained model and its connections
through the handoff. Only the new, focused view can accept input. Ensure a
real background transition or final teardown still releases control even if
the replacement never becomes visible.

For genuine backgrounding, keep the current release and disconnect behavior.
Even a short grace period with a live terminal can download a busy build log
while the app is hidden. A new process needs fresh sockets. Restore the
selected server first and preserve the user's other connected servers.

## 3. Narrow the recovery when only terminal output failed

Today a read failure on the selected data stream also discards the control
connection. If control is healthy, try the existing [stream resume](../core/src/data.rs)
once for the same server, session, pane and connection epoch. Keep the replica
and resume from its byte offset. Skip a known-expired resume window. Fall back
to a fresh snapshot if the token is rejected, or full recovery if control
also fails. Cancel stale work on navigation. Measure bytes before adopting
this path since a failed resume can still cost an extra request.

## What the user sees

Block terminal taps, keyboard, paste, shortcuts and repeats immediately.
Keep Workspace accessible. For a short wait, show a lock in place of input
controls. After about 400 ms, expand the same area to explain the next step.

| Situation | Presentation |
| --- | --- |
| Returning to the same pane | Dim only its last in-memory frame and label it as stale. |
| Cold start or new session | Show the destination on an empty surface. Creating a session already uses the connected server. |
| Waiting between attempts | Show the next retry time from the actor and offer **Retry now**. Hide the action during a handshake. |
| No network | Wait for a route change without a timer or retry button. |
| Session ended | Offer Workspace and stop retrying that session. |
| Lost acknowledgment | Tell the user to check the pane before repeating a command. Never replay input or session creation. |

Expose the retry deadline and attempt state through the existing update
channel. Count down locally and announce phase changes once. Enable typing
only after the selected pane is current, its display is ready and control
is confirmed. Keep a live read-only pane distinct from a disconnected one.

## Verification

Compare successful control connections, data resumes, full snapshots, bytes
received while hidden and time until typing works. Exercise delayed startup,
activity recreation, a quick app switch with heavy output, process restart,
offline recovery, a pane that closed while away and session creation with a
lost reply. Check for duplicate commands and accidental ownership changes on
a second client. Use local counters without collecting terminal contents.
