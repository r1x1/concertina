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
