# Rex protocol probe

Run these commands from `core/probe/` with Rust 1.93 or later. The probe connects directly to Rex without Android, Ghostty or the Rex CLI. It negotiates API revisions 7–8. The [Android client](../../android/PROTOCOL.md) negotiates separately.

## Inspect a pane

Set `REX_SERVER` or pass `-S URL`. Use HTTPS, WSS or a local Unix socket such as `unix:///tmp/rex.sock`. HTTP and WS work only on numeric loopback addresses.

```sh
cargo build --locked
export REX_SERVER=https://your-rex-host
../target/debug/concertina-probe connect
../target/debug/concertina-probe sessions
```

Copy a full session ID from `sessions` and a terminal block ID from `inspect`. Keep the `session:` and `block:` prefixes. Use `discover` to list server methods and schemas.

```sh
../target/debug/concertina-probe inspect 'session:<id>'
../target/debug/concertina-probe snapshot 'session:<id>' 'block:<id>'
```

## Capture a stream

`watch` records the initial snapshot and live terminal bytes when given `--output`. `attach` also sends UTF-8 input to the pane. Press **Ctrl+]** to detach.

```sh
../target/debug/concertina-probe watch 'session:<id>' 'block:<id>' --seconds 10 --output watch.stream
../target/debug/concertina-probe attach 'session:<id>' 'block:<id>' --output attach.stream
```

Use new filenames. Raw captures can contain the entire session. For diagnostics without message bodies, use `--trace frames.trace.jsonl` to log frame directions. Interactive `snapshot` output escapes terminal control sequences.

## Render with Ghostty

Build the host library with mise and uv, or skip the first command if you already ran `task test:native` from the repository root. For a custom installation, set `GHOSTTY_PREFIX` to its prefix.

```sh
mise exec -- uv run --no-project --python '>=3.12' -- python scripts/build_ghostty.py
cargo build --locked --features ghostty --bins
cargo test --locked --features ghostty
../target/debug/concertina-view decode ../tests/fixtures/ghostty-remote.bin --nonce 11418691820941138289
```

To decode your own capture, use the `data.nonce` printed by `watch` for that stream.

**Live view forwards keystrokes even without `--take`.** Add `--take` to claim the pane and resize it to match your terminal. Press **Ctrl+]** to detach.

```sh
../target/debug/concertina-view view 'session:<id>' 'block:<id>'
```

## Live checks

Use a Rex server you control with `/bin/sh` and `stty`. Each check creates and removes a disposable session. The last two require the Ghostty viewer.

```sh
../target/debug/concertina-probe self-test
mise exec -- uv run --no-project scripts/smoke.py --server "$REX_SERVER"
../target/debug/concertina-view self-test
mise exec -- uv run --no-project scripts/smoke_view.py --server "$REX_SERVER"
```
