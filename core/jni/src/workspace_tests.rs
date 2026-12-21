//! Opt-in live tests. Each test owns its sessions and destroys them on unwind.
use super::{tests::wait, *};

struct Workspace {
    runtime: tokio::runtime::Runtime,
    server: String,
    writer: Control,
    sessions: Vec<String>,
}

impl Workspace {
    fn new() -> Self {
        let server = std::env::var("REX_TEST_SERVER").expect("set REX_TEST_SERVER");
        let runtime = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .unwrap();
        let endpoint = Endpoint::new(&server, Duration::from_secs(10)).unwrap();
        let writer = runtime
            .block_on(Control::connect_workspace(endpoint, None))
            .unwrap();
        Self {
            runtime,
            server,
            writer,
            sessions: Vec::new(),
        }
    }

    fn session(&mut self, block: Value) -> (String, String, String) {
        let result = self.runtime.block_on(self.writer.create("session.create", json!({
            "label": format!("concertina-integration-{}-{}", std::process::id(), self.sessions.len()),
            "initial_windows": [{"layout":{"block":block}}]
        }))).unwrap();
        let session = result["session_id"].as_str().unwrap().to_owned();
        self.sessions.push(session.clone());
        self.runtime.block_on(self.writer.attach(&session)).unwrap();
        let tab = &result["initial_windows"][0];
        (
            session,
            tab["window_id"].as_str().unwrap().to_owned(),
            tab["block_ids"][0].as_str().unwrap().to_owned(),
        )
    }

    fn restore(&self, id: &str, block: &str) -> Session {
        let app = Session::spawn().unwrap();
        app.command(
            json!({"type":"connect","server":self.server,"restoreSession":id,"restoreBlock":block}),
        )
        .unwrap();
        app
    }
}

impl Drop for Workspace {
    fn drop(&mut self) {
        for id in &self.sessions {
            let _ = self.runtime.block_on(
                self.writer
                    .call("session.destroy", json!({"session_id":id})),
            );
        }
    }
}

#[test]
#[ignore = "requires an explicitly supplied owned Rex server with API 22+"]
fn live_bootstrap_then_move_before_another_tab_preserves_the_stream() {
    let mut workspace = Workspace::new();
    let shell = json!({"flavor":"com.superlogical.terminal.shell"});
    let (from, tab, pane) = workspace.session(shell.clone());
    let (to, before, _) = workspace.session(shell);
    let app = workspace.restore(&from, &pane);
    let opened = wait(&app, |v| {
        v["selectedBlock"] == pane && !v["screen"].is_null()
    });
    assert_eq!(
        opened["serverInfo"]["negotiatedRevision"],
        workspace.writer.revision()
    );
    assert_eq!(opened["supportsTabTransfer"], true);
    app.command(
        json!({"type":"transfer_tab","id":tab,"session":from,"destination":to,
        "connectionEpoch":opened["connectionEpoch"],"block":pane,"navigationId":1,"before":before}),
    )
    .unwrap();
    let moved = wait(&app, |v| {
        v["selectedSession"] == to && !v["screen"].is_null() && v["creating"] == false
    });
    assert_eq!(moved["selectedBlock"], pane);
    assert_eq!(moved["windows"][0]["id"], tab);
    assert_eq!(moved["windows"][1]["id"], before);
    assert_eq!(moved["error"], "");
}

#[test]
#[ignore = "requires an owned Rex API 57 server with two or more entries in its home directory"]
fn live_file_browser_stream_accepts_keys_clicks_and_path_copy() {
    let mut workspace = Workspace::new();
    let (session, _, pane) =
        workspace.session(json!({"flavor":blocks::BROWSER,"options":{"working_dir":"~"}}));
    let app = workspace.restore(&session, &pane);
    let opened = wait(&app, |v| {
        v["selectedBlock"] == pane && !v["screen"].is_null()
    });
    let details = &opened["windows"][0]["blocks"][0]["details"];
    assert_eq!(details["flavor"], blocks::BROWSER);
    assert_eq!(details["terminal"], true);
    assert_eq!(opened["supportsProgramResume"], false);
    app.command(json!({"type":"take","columns":80,"rows":20}))
        .unwrap();
    let view = wait(&app, |v| {
        v["controlled"] == true && tests::text(v).contains("copy path")
    });
    assert_eq!(view["screen"]["input_flags"].as_u64().unwrap() & 1, 1);
    app.command(json!({"type":"input","text":"\x1b[B"}))
        .unwrap();
    wait(&app, |v| tests::text(v).contains("2/"));
    app.command(json!({"type":"click","col":2,"row":1,"cw":8,"ch":16}))
        .unwrap();
    wait(&app, |v| tests::text(v).contains("1/"));
    app.command(json!({"type":"input","text":"r"})).unwrap();
    wait(&app, |v| tests::text(v).contains("Rename:"));
    // Leave the selected file untouched.
    app.command(json!({"type":"input","text":"\x1b"})).unwrap();
    wait(&app, |v| tests::text(v).contains("copy path"));
    app.command(json!({"type":"input","text":"y"})).unwrap();
    wait(&app, |v| {
        v["clipboard"]["text"]
            .as_str()
            .is_some_and(|s| !s.is_empty())
    });
    app.command(json!({"type":"disconnect"})).unwrap();
    wait(&app, |v| v["phase"] == "disconnected");
    let next = workspace.restore(&session, &pane);
    wait(&next, |v| {
        v["selectedBlock"] == pane && !v["screen"].is_null()
    });
}

#[test]
#[ignore = "requires an explicitly supplied owned Rex API 57 server"]
fn live_create_browser_from_advertised_flavors() {
    let mut workspace = Workspace::new();
    let (session, _, pane) = workspace.session(json!({"flavor":crate::discovery::DEFAULT_FLAVOR}));
    let app = workspace.restore(&session, &pane);
    let opened = wait(&app, |v| {
        v["catalog"]["flavors"]
            .as_array()
            .is_some_and(|entries| entries.iter().any(|f| f["flavor"] == blocks::BROWSER))
    });
    app.command(json!({"type":"new_tab","session":session,
        "launch":{"flavor":blocks::BROWSER,"host":"","options":{"working_dir":"~"},
        "connectionEpoch":opened["connectionEpoch"]}}))
        .unwrap();
    let browser = wait(&app, |v| {
        !v["screen"].is_null()
            && v["selectedBlock"] != pane
            && v["windows"].as_array().is_some_and(|w| w.len() == 2)
            && v["creating"] == false
    });
    assert_eq!(
        browser["windows"][1]["blocks"][0]["details"]["flavor"],
        blocks::BROWSER
    );
    assert!(
        !browser["catalog"]["flavors"]
            .as_array()
            .unwrap()
            .iter()
            .any(|entry| entry["flavor"] == "com.superlogical.fs.fs")
    );
}

#[test]
#[ignore = "requires an owned Rex API 57 server and REX_TEST_HOST on another machine"]
fn live_launch_and_split_on_another_host() {
    let mut workspace = Workspace::new();
    let host = std::env::var("REX_TEST_HOST").expect("set REX_TEST_HOST");
    let (session, _, pane) = workspace.session(json!({"flavor":crate::discovery::DEFAULT_FLAVOR}));
    let app = workspace.restore(&session, &pane);
    let opened = wait(&app, |v| {
        v["catalog"]["hosts"]
            .as_array()
            .is_some_and(|entries| entries.iter().any(|h| h["id"] == host))
    });
    app.command(json!({"type":"new_tab","session":session,
        "launch":{"flavor":crate::discovery::DEFAULT_FLAVOR,"host":host,
        "connectionEpoch":opened["connectionEpoch"]}}))
        .unwrap();
    let tab = wait(&app, |v| {
        !v["screen"].is_null() && v["selectedBlock"] != pane && v["creating"] == false
    });
    let first = &tab["windows"][1]["blocks"][0]["details"];
    assert_eq!(first["host"], host);
    assert_ne!(
        first["hostId"],
        tab["windows"][0]["blocks"][0]["details"]["hostId"]
    );
    app.command(json!({"type":"new_pane","session":session,"anchor":tab["selectedBlock"]}))
        .unwrap();
    let split = wait(&app, |v| {
        !v["screen"].is_null()
            && v["selectedBlock"] != tab["selectedBlock"]
            && v["creating"] == false
    });
    let second = &split["windows"][1]["blocks"][1]["details"];
    assert_eq!(second["host"], host);
    assert_eq!(second["hostId"], first["hostId"]);
    app.command(
        json!({"type":"new_tab","session":session,"launch":{"host":"host:missing",
        "connectionEpoch":opened["connectionEpoch"]}}),
    )
    .unwrap();
    let rejected = wait(&app, |v| {
        v["error"]
            .as_str()
            .is_some_and(|e| e.contains("host is no longer available"))
    });
    assert_eq!(rejected["windows"].as_array().unwrap().len(), 2);
}
