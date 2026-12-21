# How Concertina could work on a phone

**Implementation update** · [Workspace → Activity](../android/README.md#review-work-without-taking-control), read-only alerts, [live prompts](../android/README.md#answer-a-rex-prompt), [browser requests](../android/README.md#open-a-link-or-file-from-a-program) and [host-aware pane creation](../android/README.md#choose-a-pane-type-and-host) are available on Android. Pane actions come from the selected creator or renderer. Pinned project actions, desktop handoff and drops remain proposals. The examples and source references below describe the [original build](https://github.com/r1x1/concertina/tree/8aadbc9a38fa51a856b0ddcd807b861c569d4237).

**Let me check on work, answer a question or start a job without moving the cursor on my desktop. When I do want a terminal, let me get straight to it.**

Keep Concertina a standalone Rex client. Give Workspace two ways into the same running sessions. **Activity** shows what needs attention across machines. **Sessions** keeps the existing tree, search, layouts and fast path to a shell. Make **Actions** available in both places. A project can offer its own actions through Rex, so a new workflow can reach Android without a new app release.

The [feature audit](rex-feature-audit.md) covers 48 recommendations and the release evidence. [Tests with simulated clients](#what-worked-in-a-live-experiment) demonstrated the core workflow on **stable Rex 1.0.1, API 31**. This is a design proposal for Android.

## A typical visit

Imagine a build running in a desktop pane while you are away. An alert arrives. In the audited build, [opening an alert](https://github.com/r1x1/concertina/blob/8aadbc9a38fa51a856b0ddcd807b861c569d4237/android/app/src/main/java/io/github/r1x1/concertina/RexModel.kt#L132) navigates to the pane. Once it is visible, [activation](https://github.com/r1x1/concertina/blob/8aadbc9a38fa51a856b0ddcd807b861c569d4237/android/app/src/main/java/io/github/r1x1/concertina/RexConnection.kt#L697) can take control and resize it. The phone has changed someone’s working environment just to answer “What broke?”

Open the alert into a small read-only view. This example uses preview’s ability to run a pane on a second host. On stable the session and its panes run on the same server.

```text
‹ Activity                       Build  ·  studio

API tests failed                         2 min ago
Checkout  /  Verification  /  Tests
Running on buildbox                 Mac has control

  124 passed    1 failed
  test_restore_after_network_loss
  expected 42 rows, received 41

View output                   Run project checks…
Open on Mac                   Take control
```

1. **Read.** Show the relevant status, recent output, source and owner. Expand to watch live at the existing grid size. Back returns to the previous phone screen. Reading marks only the displayed update seen.
2. **Act.** Here the project offers **Run project checks**. Tap it, pick **API** in a Rex prompt, and inspect the resulting background tab. The project defines what runs. The phone never has to type a guessed command into the existing shell.
3. **Continue.** Send the session and tab to a chosen connected desktop, request control when free or take it now. Taking control opens the existing terminal and fits it to the phone. An ordinary, deliberate visit to a shell can still go straight there.

Show only available controls. A plain shell with no status reports still belongs in Sessions. On ordinary launch, return to the last workspace. Open Activity directly from a task notification or a user-selected start screen. On a tablet the activity list and selected result can sit side by side.

## Which interaction deserves a button?

The source of a request determines what the phone can safely offer.

| What arrived | What the user can do | How it ends |
| --- | --- | --- |
| [Program Status](https://www.superlogical.com/rex/docs/build/program-status#keys) says a process is waiting for permission, a question or sign-in | Read context, watch or take control. Show the program’s words as text with their source. | A later report changes or removes the status. Marking it read only affects the phone. |
| A live [`rex.ui` prompt](https://www.superlogical.com/rex/docs/customize/custom-ui#which-apps-are-asked) asks for text or a choice | Reply with text or item IDs. Distinguish leaving the screen from cancelling the request everywhere. | The first answer or cancellation wins. Dismiss on `client_prompt_ended`, timeout or connection loss. |
| A program calls [`rex open`](https://www.superlogical.com/rex/docs/reference/cli#rex-open-urlfile) | Inspect the source and destination, then open a remote file, web link or approved sign-in. Reserve an indicated loopback callback port first. | Reply to the request once. Give temporary forwards an expiry and a visible stop action. Opening a browser does not prove sign-in succeeded. |
| A project advertises a [configured action](https://www.superlogical.com/rex/docs/reference/api#clientaction) | Run it against the chosen project. Show the server and target. Let the user pin frequent actions to the existing Fn menu. | Report the result or uncertainty. A failed action can already have made changes. |

**Never infer an approval from a status message.** Any program can print a convincing prompt. A live Rex request has a specific reply address. Even matching titles, times and pane names cannot establish that two events belong together. The [status protocol](https://www.superlogical.com/rex/docs/build/program-status#security) treats all report text as untrusted.

## Alternatives

| Approach | Where it works well | Where it breaks down |
| --- | --- | --- |
| Extend the existing terminal menus | Familiar for direct shell users. Straightforward for undo, key handling and capture. | Every new block or workflow needs another Android feature. Looking in on a task can still resize the desktop. |
| Make the phone a remote control for the desktop | Excellent for opening work on a particular display and sending files or links across devices. | Depends on an awake, connected desktop that advertises the right actions. Poor fit for a headless server. |
| Put every project behind one Rex home server | One host list, one place to configure workflows and, on preview, one session spanning several machines. | A home server can be unreachable or lack access to a machine the phone can reach. Existing independent sessions still live on their own servers. |
| **Keep the phone a peer and let projects supply actions** | Works directly with headless servers, uses a shared home when available and hands off to a desktop on demand. | Requires clear server identities, a distinction between viewing and controlling, and a way to handle requests while an action is running. |

Start with one Rex session as the project boundary. Show pins and recents across servers. A person can already organize several hosts inside one session on preview. Introduce separately saved collections only if people repeatedly need to group unrelated sessions across independent servers.

## The model underneath

Four things currently tend to travel together when navigating to a terminal. Give each an independent lifetime.

| Question | Source of truth | Rule |
| --- | --- | --- |
| Where does this work live? | A trusted connection and account, then Rex session, window, layer and block IDs. A block may run on another host. | Keep every placed block, including unavailable ones. Use the session server for calls on a block and the block’s `host` when creating a sibling or helper. `host_id` only answers whether files are shared. |
| What changed? | The latest status records within the block and the matching process, plus separately tracked live requests. | Group related record IDs. Preserve terminal failures after process exit. Keep unread state local and versioned. A moved tab can keep its IDs while its session changes. Resolve its current location before acting. |
| What am I looking at? | Local navigation, selected result, file, excerpt or live terminal. | A selection can be private to the phone. Opening a result need not focus a shared tab, mark other tasks seen or create a new shell. |
| What can I do now? | The connection’s negotiated revision, current block capabilities, ownership, approved actions and live request IDs. | Recheck at dispatch. Bind replies to the original connection and call ID. Bind typing to the [existing input target](https://github.com/r1x1/concertina/blob/8aadbc9a38fa51a856b0ddcd807b861c569d4237/core/jni/src/input_queue.rs#L6). Invalidate stale work on reconnect, transfer or account change. |

For example, suppose the session is on **studio**, the tests run on **buildbox**, and a program prints `localhost:8080`. The phone asks studio about the test block. It asks studio to create the tunnel **on buildbox**. Starting a tunnel on studio could open a completely different service. If routing is ambiguous, explain the limitation and stop. Apply the same rule to file transfers, shell startup and path conversion.

This distinction matters even when both connections work. In [mixed-host tests](rex-feature-audit.md#keep-every-pane-visible-and-on-the-right-host), an API 57 session contained a terminal running on API 31. The session server handled timed undo. The terminal silently ignored a request for a two-character selection and returned the whole line. Evaluate each action against the component that actually carries it out.

### Keep the parts that work

- **One interactive identity per connected server.** Keep the Rust [connection actor](https://github.com/r1x1/concertina/blob/8aadbc9a38fa51a856b0ddcd807b861c569d4237/core/jni/src/engine.rs#L800), Go transports, Ghostty renderer and Compose UI. Have only the interactive connection advertise Android actions. Identify transfer and metadata helpers as noninteractive. Keep opt-in background monitoring read-only. A request that expires while disconnected cannot be answered from a cached notification.
- **One description of each block.** Build it from the session view and creator information. Feed the same description to [Workspace](https://github.com/r1x1/concertina/blob/8aadbc9a38fa51a856b0ddcd807b861c569d4237/android/app/src/main/java/io/github/r1x1/concertina/PaneCatalog.kt#L81), [activity](https://github.com/r1x1/concertina/blob/8aadbc9a38fa51a856b0ddcd807b861c569d4237/core/jni/src/activity.rs#L23), layout and close confirmation. Choose the first supported UI. A file browser can use Ghostty while its available actions differ from a shell’s. Keep the native Files picker for phone storage and previews.
- **Read before attaching a screen.** Reuse [existing activity sources](https://github.com/r1x1/concertina/blob/8aadbc9a38fa51a856b0ddcd807b861c569d4237/android/app/src/main/java/io/github/r1x1/concertina/RexModel.kt#L42). Fetch output only for an opened item. Request a region on a known compatible terminal at 37+. Otherwise use a bounded text result and fetch its tail by ID if needed. Keep transcripts in memory. Indicate stale or partial results. [Split previews](https://github.com/r1x1/concertina/blob/8aadbc9a38fa51a856b0ddcd807b861c569d4237/core/jni/src/mirror.rs#L281) currently claim and resize panes, so exclude them from passive viewing.
- **Make control explicit in Activity.** Watching sends no ownership, focus, theme, resize or input changes. [Requesting control](https://www.superlogical.com/rex/docs/reference/api#sessionown_block) puts the phone in line and can grant ownership immediately. Withdraw a pending request when leaving. Rex ownership governs preferences like size. Concertina must enforce its own read-only input rules.
- **One action menu with different permissions.** The same definitions can serve the menu, Fn shortcuts and hardware keys. Expose a smaller allowlist to other clients. While a user action is outstanding, keep handling incoming requests. [Waiting synchronously for the result](https://github.com/r1x1/concertina/blob/8aadbc9a38fa51a856b0ddcd807b861c569d4237/core/src/control.rs#L329) queues the prompt the action needs to finish. Use [pending calls](https://github.com/r1x1/concertina/blob/8aadbc9a38fa51a856b0ddcd807b861c569d4237/core/src/control.rs#L262) and dispatch `client.reply` on the same connection. Give prompts their own deadline.

## What worked in a live experiment

The following sequence worked on **both API 31 and API 57** with simulated phone and desktop connections to isolated Rex servers. A sample [`rex.action`](https://www.superlogical.com/rex/docs/reference/lua#rexaction123--125) used `rex.ui.pick` and `rex.session.new_window` with `focus = false`. The command printed sample output. A second, late reply from the desktop returned `not_found` and only one new tab appeared.

```mermaid
sequenceDiagram
    participant Phone
    participant Rex
    participant Desktop
    Desktop->>Rex: Own the original pane at 134 × 44
    Phone->>Rex: Subscribe and read program status and output
    Phone->>Rex: Discover Run project checks via client.keymap
    Phone->>Rex: Request check_project via client.action
    Rex-->>Phone: Pick API or UI
    Rex-->>Desktop: Same question
    Phone->>Rex: Reply with the API item ID
    Rex-->>Desktop: Dismiss the question
    Rex-->>Phone: Return the new background tab
    Phone->>Rex: Read the result
    Note over Rex,Desktop: Original tab stays active with the same owner and grid
```

Three other observations affect the design.

- A simulated API 19 download helper also got the prompt when identified as an app. Changing its client kind to `other` kept it out of the prompt audience.
- Requesting ownership left the desktop in control. Releasing on desktop transferred control to the phone. Reading the end of a 500-line transcript worked without a terminal stream.
- A simulated desktop advertised [`session.select`](https://www.superlogical.com/rex/docs/reference/ios-actions#session). The phone discovered it via `client.inspect` and received a [`client.perform`](https://www.superlogical.com/rex/docs/reference/api#clientperform) acknowledgement. An undeclared action returned `not_supported`. Actual desktop navigation still needs a test with a compatible Rex app.

## Build in this order

| Milestone | How to tell it works |
| --- | --- |
| 1. Protect running work | Fix [undo and revision gates](rex-feature-audit.md#fix-existing-behavior-first). Count unknown blocks and guard operations with ambiguous hosts immediately. The native undo test should pass unchanged on 31, 37 and 57. A tab with a shell and a file browser should warn about both. |
| 2. Open an alert safely | Start with one read-only result screen using current alerts. Test two clients, a split tab and a reconnect. Before explicit control, verify zero ownership, focus, grid or theme changes on **every** pane. An old alert must never open a different shell in place of a missing one. |
| 3. Answer and run actions | Add the Activity list, request and release, native prompts, `rex open`, sign-in callbacks and pinned project actions. Repeat the experiment above on Android. Race two replies, rotate during a prompt and disconnect during an action. Only one answer should win and no action should replay. |
| 4. Work across devices and hosts | Offer desktop handoff, host-aware creation, plugin rendering, file panes and drops. Test two hosts with the same path and port serving different content, then take one offline. The correct content should open or the operation should stop with a clear reason. |

## What would need Rex to change?

The larger opportunity is a durable list of work that can be reviewed from any device, including after the phone was offline. Rex already provides live status, prompts and actions. To make **Approve once**, **Retry this exact run** or **Open this run’s report** reliable across reconnects, ask upstream for stable run IDs, typed result references, expiring actions bound to a run and caller, and a way to query whether a request is still pending or already answered. That would let agents and ordinary build tools publish the same mobile controls. Until then, offer explicit project actions and live prompts, with the terminal always available for everything else.
