# Concertina protocol probe

The probe connects directly to Rex over HTTPS, WSS or a Unix socket. Numeric loopback addresses also support HTTP and WS for local fixtures. Supply an explicit server URL with `-S` or set `REX_SERVER`. A remote Rex listener must already be reachable from the machine running the probe.

From `core/probe/`, run the following against your server.

```sh
cargo build --locked
export REX_SERVER=https://your-rex-host
../target/debug/concertina-probe connect
../target/debug/concertina-probe sessions
../target/debug/concertina-probe inspect 'session:<id>'
../target/debug/concertina-probe snapshot 'session:<id>' 'block:<id>'
```

`discover` lists the methods and schemas advertised by this server. The probe negotiates API revisions 7–8. The Android workspace negotiates its feature set separately. [Android protocol](../../android/PROTOCOL.md)

Use `watch` to capture the snapshot and live VT bytes. Use `attach` to also send UTF-8 stdin to the selected block. Press Ctrl-] to detach. The capture path must be new. The raw file can contain full terminal content.

```sh
../target/debug/concertina-probe watch 'session:<id>' 'block:<id>' --seconds 10 --output watch.stream
../target/debug/concertina-probe attach 'session:<id>' 'block:<id>' --output attach.stream
```

## Optional Ghostty viewer

Build the host library using the same source and Zig checksums as the app. The helper places libraries and toolchain downloads under `../.build/`. To use an existing library, set `GHOSTTY_PREFIX` to its installation prefix.

```sh
mise exec -- uv run --no-project scripts/build_ghostty.py
cargo build --locked --features ghostty --bins
cargo test --locked --features ghostty
../target/debug/concertina-view decode ../tests/fixtures/ghostty-remote.bin --nonce 11418691820941138289
../target/debug/concertina-view view 'session:<id>' 'block:<id>'
```

The viewer renders the selected pane in the local terminal. Add `--take` to claim the pane and resize it to match the local terminal.

## Live checks

Each check creates and removes a disposable Rex session. Use a server you control with `/bin/sh` and `stty` available.

```sh
../target/debug/concertina-probe self-test
mise exec -- uv run --no-project scripts/smoke.py --server "$REX_SERVER"
../target/debug/concertina-view self-test
mise exec -- uv run --no-project scripts/smoke_view.py --server "$REX_SERVER"
```
