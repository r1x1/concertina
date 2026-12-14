# Connection recovery

When you return to a terminal, Concertina briefly dims the last screen held in memory and keeps the toolbar in place. Input pauses while the pane reconnects. You can still open **Workspace** to switch panes or servers.

If reconnecting takes longer, the recovery panel shows when the terminal last updated. Network failures and unconfirmed input appear immediately.

**If you see “Last input unconfirmed,” check the pane before repeating a command.** Rex may have received it. Concertina does not resend the input. The warning stays on the affected pane until you dismiss it.

| What you see | What to do |
| --- | --- |
| **Waiting for network** | Restore connectivity. Concertina waits for a network before trying again. |
| **Reconnecting** | Wait for the countdown or tap **Retry now**. The button reads **Reconnect** if input is unconfirmed. It disappears while a connection attempt is in progress. |
| **Starting a session** | If the connection drops, check Workspace for the new session before creating another. Concertina sends the request only once. |
| **Session ended** | Choose another session in **Workspace** or tap **New session**. |
| A live, read-only pane | Another client may have control. Choose **⋮ → Take control** to type. |

## How recovery works

[Android’s workspace model](../android/app/src/main/java/io/github/r1x1/concertina/RexModel.kt) reconnects the active server first, then the other servers marked for connection. Each [native client](../core/jni/src/engine.rs) runs one control handshake at a time. A route change can replace a pending attempt. Healthy connections stay open across network callbacks until I/O fails.

If only the selected pane’s [output stream](../core/jni/src/stream_recovery.rs) breaks, the client tries to resume from the last byte received. An expired or rejected token triggers a fresh snapshot on the same control connection. Switching panes cancels recovery for the previous pane.

The client reconnects with increasing delays of up to 15 seconds if the snapshot request fails, the replacement stream breaks before delivering output, or the control connection drops.

During activity recreation, the old view loses input immediately. The model keeps connections open for up to one second while waiting for the replacement activity. When the app goes into the background, workspace clients pause, try to release their panes and close their sockets. A new process restores the saved destination and waits for fresh terminal content.

## Test recovery

`task test:native` covers [startup and session loss](../core/jni/src/reconnect_tests.rs) and [stream recovery](../core/jni/src/latency_tests.rs). For [device tests](../android/TESTING.md), check rotation, process restart, switching apps during heavy output and reconnecting while another client owns the pane.
