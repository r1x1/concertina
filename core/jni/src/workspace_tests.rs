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

#[test]
#[ignore = "requires a disposable mixed-host server with REX_TEST_HOST and a remote REX_TEST_FILE"]
fn live_hosted_archive_downloads_from_the_pane_and_cleans_up() {
    use concertina_core::{
        files::{Archive, Transfer},
        upload::Phase,
    };
    let mut workspace = Workspace::new();
    let route = std::env::var("REX_TEST_HOST").unwrap();
    let path = std::env::var("REX_TEST_FILE").unwrap();
    let (session, _, pane) = workspace.session(json!({
        "flavor":"com.superlogical.terminal.shell","host":route
    }));
    let staged = std::env::temp_dir().join(format!("concertina-test-{}.tar", std::process::id()));
    std::fs::File::create_new(&staged).unwrap();
    let transfer = Transfer {
        endpoint: Endpoint::new(&workspace.server, Duration::from_secs(10)).unwrap(),
        session: &session,
        pane: &pane,
        route: &route,
        reference: "download:00000000-0000-4000-8000-000000000001",
        staged: &staged,
        archive: Archive::Download {
            paths: vec![path],
            max_bytes: 65536,
        },
    };
    let (_stop, rx) = tokio::sync::oneshot::channel();
    let result = workspace.runtime.block_on(transfer.run(rx, |_, _, _| {}));
    let bytes = std::fs::read(&staged).unwrap();
    std::fs::remove_file(&staged).unwrap();
    assert_eq!(result, (Phase::Done, String::new()));
    assert!(String::from_utf8_lossy(&bytes).contains("remote archive fixture"));
    let blocks = workspace
        .runtime
        .block_on(
            workspace
                .writer
                .call("session.list_blocks", json!({"session_id":session})),
        )
        .unwrap();
    assert_eq!(blocks["blocks"].as_array().unwrap().len(), 1);
    assert_eq!(blocks["blocks"][0]["block_id"], pane);
}

#[test]
#[ignore = "requires disposable Rex servers with a remote file containing the archive fixture"]
fn live_hosted_terminal_download_and_attachment_use_the_proxy() {
    use concertina_core::{
        download,
        files::LocalFile,
        upload::{self, Phase},
    };
    let mut workspace = Workspace::new();
    let route = std::env::var("REX_TEST_HOST").unwrap();
    let path = std::env::var("REX_TEST_FILE").unwrap();
    let (session, _, pane) = workspace.session(json!({
        "flavor":"com.superlogical.terminal.shell","host":route
    }));
    let staged = std::env::temp_dir().join(format!("concertina-test-{}.txt", std::process::id()));
    std::fs::File::create_new(&staged).unwrap();
    let endpoint = Endpoint::new(&workspace.server, Duration::from_secs(10)).unwrap();
    let (_stop, rx) = tokio::sync::oneshot::channel();
    let download = workspace.runtime.block_on(download::download(
        download::Request {
            endpoint: endpoint.clone(),
            session: &session,
            block: &pane,
            route: &route,
            reference: "download:00000000-0000-4000-8000-000000000002",
            destination: LocalFile::Staged(staged.clone()),
            source: &path,
            max_bytes: 65536,
        },
        rx,
        |_, _, _| {},
    ));
    let text = std::fs::read_to_string(&staged).unwrap();
    let upload = if download.0 == Phase::Done {
        let (_stop, rx) = tokio::sync::oneshot::channel();
        workspace.runtime.block_on(upload::upload(
            upload::Request {
                endpoint,
                session: &session,
                block: &pane,
                route: &route,
                reference: "upload:00000000-0000-4000-8000-000000000003",
                file: LocalFile::Staged(staged.clone()),
                name: "fixture.txt",
            },
            rx,
            |_, _, _| {},
        ))
    } else {
        (Phase::Canceled, String::new())
    };
    std::fs::remove_file(&staged).unwrap();
    assert_eq!(download, (Phase::Done, String::new()));
    assert_eq!(text.trim(), "remote archive fixture");
    assert_eq!(upload, (Phase::Done, String::new()));
}

#[test]
#[ignore = "requires a disposable Rex server running Linux"]
fn live_inspection_leaves_desktop_owner_focus_and_both_grids_alone() {
    let mut workspace = Workspace::new();
    let route = std::env::var("REX_TEST_HOST").unwrap_or_default();
    let mut spec = json!({"flavor":"com.superlogical.terminal.shell","options":{
        "shell":"none","command":["/bin/sh","-c",
        "sleep .3; i=0; while [ $i -lt 6000 ]; do echo line-$i-♥♥♥-ABCDEFGHIJKLMNOPQRSTUVWXYZ; i=$((i+1)); done; echo FINAL-MARKER; sleep 45"]}});
    if !route.is_empty() {
        spec["host"] = json!(route);
    }
    let (session, tab, id) = workspace.session(spec);
    let writer = &mut workspace.writer;
    let rt = &workspace.runtime;
    let other = rt
        .block_on(writer.create(
            "session.new_split",
            json!({"session_id":session,"anchor_id":id,
        "direction":"horizontal","side":"after","focus":true,
        "layout":{"block":{"flavor":"com.superlogical.terminal.shell"}}}),
        ))
        .unwrap()["block_ids"][0]
        .as_str()
        .unwrap()
        .to_owned();
    rt.block_on(writer.call(
        "session.own_block",
        json!({"session_id":session,"block_ids":[id,other],"mode":"take"}),
    ))
    .unwrap();
    for (target, columns) in [(&id, 94), (&other, 68)] {
        rt.block_on(writer.terminal(
            &session,
            target,
            "resize",
            json!({"columns":columns,"rows":23}),
        ))
        .unwrap();
    }
    for _ in 0..40 {
        std::thread::sleep(Duration::from_millis(80));
        let check = rt
            .block_on(writer.terminal(
                &session,
                &id,
                "format",
                json!({"format":"text","trim":true}),
            ))
            .unwrap();
        if check["content"].as_str().unwrap().contains("FINAL-MARKER") {
            break;
        }
    }
    let before = rt
        .block_on(writer.call("session.view", json!({"session_id":session})))
        .unwrap();
    let mut request = json!({"endpoint":workspace.server,"session":session,"block":id,"format":"text","scope":"recent"});
    let read = |request: &Value| rt.block_on(crate::inspection::inspect(request)).unwrap();
    let recent = read(&request);
    assert_eq!(recent["status"], "ok");
    assert_eq!(recent["owner"].as_str(), writer.client_id());
    assert_eq!(recent["window"], tab);
    assert_eq!(recent["columns"], 94);
    assert_eq!(recent["host"].as_str().unwrap_or_default(), route);
    assert_eq!(recent["partial"], true);
    let text = recent["content"].as_str().unwrap();
    assert!(text.contains("FINAL-MARKER") && !text.contains('�') && text.len() <= 48 * 1024);
    request["scope"] = json!("all");
    let full = read(&request);
    let text = full["content"].as_str().unwrap();
    assert!(text.contains("FINAL-MARKER") && !text.contains('�') && text.len() > 192 * 1024);
    request["scope"] = json!("rectangle");
    request["firstColumn"] = json!(1);
    request["lastColumn"] = json!(2);
    request["firstRow"] = json!(1);
    request["lastRow"] = json!(1);
    let selected = read(&request);
    if writer.revision() >= 37 && route.is_empty() {
        assert_eq!(selected["status"], "ok");
        assert_eq!(selected["content"].as_str().unwrap().len(), 2);
        request["scope"] = json!("history");
        let history = read(&request);
        assert!(history["content"].as_str().unwrap().starts_with("line-"));
        request["scope"] = json!("screen");
        for format in ["html", "vt", "text"] {
            request["format"] = json!(format);
            let capture = read(&request);
            assert!(
                capture["content"]
                    .as_str()
                    .unwrap()
                    .contains("FINAL-MARKER")
            );
        }
    } else if writer.revision() < 37 || std::env::var_os("REX_TEST_LEGACY_HOST").is_some() {
        assert_eq!(selected["status"], "noArea");
        assert!(selected["content"].is_null());
    }
    let after = rt
        .block_on(writer.call("session.view", json!({"session_id":session})))
        .unwrap();
    assert_eq!(
        before["windows"][0]["focused_block_id"],
        after["windows"][0]["focused_block_id"]
    );
    for (target, columns) in [(&id, 94), (&other, 68)] {
        let size = rt
            .block_on(writer.terminal(&session, target, "size", json!({})))
            .unwrap();
        assert_eq!(size["columns"], columns);
        assert_eq!(size["rows"], 23);
        let pane = rt
            .block_on(writer.describe_block(&session, target))
            .unwrap();
        assert_eq!(pane["owner"].as_str(), writer.client_id());
    }
}
