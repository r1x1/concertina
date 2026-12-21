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
    // fs.browser's terminal renderer adds actions absent from block_creator.list.
    let ready = wait(&app, |v| {
        v["catalog"]["actions"]
            .as_array()
            .is_some_and(|actions| actions.iter().any(|a| a["method"] == "clear"))
    });
    let action = ready["catalog"]["actions"]
        .as_array()
        .unwrap()
        .iter()
        .find(|a| a["method"] == "clear")
        .unwrap();
    app.command(json!({"type":"pane_action","session":session,"block":pane,
        "connectionEpoch":ready["connectionEpoch"],"navigationId":ready["navigationId"],
        "generation":ready["catalog"]["generation"],"action":action["id"]}))
        .unwrap();
    wait(&app, |v| v["notice"] == "Action sent");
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
    wait(&app, |v| {
        v["catalog"]["actions"]
            .as_array()
            .is_some_and(|actions| actions.iter().any(|a| a["method"] == "clear"))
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

fn wait_for_request(app: &Session, accept: impl Fn(&Value) -> bool) -> Value {
    let deadline = std::time::Instant::now() + Duration::from_secs(6);
    loop {
        let requests = app.shared.lock().unwrap().requests.clone();
        if accept(&requests) {
            return requests.as_ref().clone();
        }
        assert!(
            std::time::Instant::now() < deadline,
            "Client request state did not change"
        );
        std::thread::sleep(Duration::from_millis(10));
    }
}

#[test]
#[ignore = "requires an isolated Rex server with client.perform"]
fn live_client_open_rechecks_placement_and_writes_only_to_the_original_caller() {
    let mut workspace = Workspace::new();
    let host = std::env::var("REX_TEST_HOST").unwrap_or_default();
    let mut shell = json!({"flavor":"com.superlogical.terminal.shell"});
    if !host.is_empty() {
        shell["host"] = json!(host);
    }
    let (session, _, pane) = workspace.session(shell);
    let app = workspace.restore(&session, &pane);
    let state = wait(&app, |v| {
        v["selectedBlock"] == pane && !v["screen"].is_null()
    });
    let epoch = state["connectionEpoch"].as_u64().unwrap();
    let rt = &workspace.runtime;
    let writer = &mut workspace.writer;
    let clients = rt.block_on(writer.call("client.list", json!({}))).unwrap();
    let apps = clients["clients"]
        .as_array()
        .unwrap()
        .iter()
        .filter(|c| {
            c["info"]["kind"] == "app"
                && c["info"]["name"] == "concertina"
                && c["client_id"].as_str() != writer.client_id()
                && c["session_ids"]
                    .as_array()
                    .is_some_and(|ids| ids.iter().any(|s| s == &session))
        })
        .collect::<Vec<_>>();
    assert_eq!(apps.len(), 1);
    let phone = &apps[0]["client_id"];
    let request = json!({"action":"client.url.open","client_id":phone,"session_id":session,
        "block_id":pane,"args":{"url":"https://example.test/consent?code=test-value"}});
    let pending = rt
        .block_on(writer.start_call("client.perform", request.clone()))
        .unwrap();
    let item = &wait_for_request(&app, |v| v[0]["kind"] == "open")[0];
    let id = &item["callId"];
    assert_eq!(item["source"]["block"], pane);
    assert_eq!(item["source"]["host"].as_str().unwrap_or_default(), host);
    assert_eq!(item["source"]["requester"].as_str(), writer.client_id());
    assert!(!app.poll(0).unwrap().contains("test-value"));
    let reply = |epoch, code| json!({"type":"client_reply","connectionEpoch":epoch,"callId":id,"error":code});
    app.command(reply(epoch + 1, "refused")).unwrap();
    app.command(json!({"type":"client_reply","connectionEpoch":epoch,"callId":id,"nonce":42}))
        .unwrap();
    app.command(json!({"type":"client_check","connectionEpoch":epoch,"callId":id,"nonce":42}))
        .unwrap();
    wait_for_request(&app, |v| v[0]["verified"] == 42);
    app.command(json!({"type":"client_reply","connectionEpoch":epoch,"callId":id,"nonce":42}))
        .unwrap();
    app.command(reply(epoch, "refused")).unwrap();
    rt.block_on(writer.finish_call(pending)).unwrap();
    wait_for_request(&app, |v| v[0].is_null());

    let mut stale = request.clone();
    stale["block_id"] = json!("block:00000000-0000-0000-0000-000000000001");
    let error = rt
        .block_on(writer.call("client.perform", stale))
        .unwrap_err();
    assert_eq!(error.downcast_ref::<RpcError>().unwrap().code, "refused");
    let mut timed = request.clone();
    timed["timeout_ms"] = json!(500);
    let pending = rt
        .block_on(writer.start_call("client.perform", timed))
        .unwrap();
    wait_for_request(&app, |v| v[0]["kind"] == "open");
    let error = rt.block_on(writer.finish_call(pending)).unwrap_err();
    assert_eq!(error.downcast_ref::<RpcError>().unwrap().code, "timeout");
    wait_for_request(&app, |v| v[0].is_null());

    let pending = rt
        .block_on(writer.start_call("client.perform", request))
        .unwrap();
    let id = &wait_for_request(&app, |v| v[0]["kind"] == "open")[0]["callId"];
    rt.block_on(writer.call("session.destroy", json!({"session_id":session})))
        .unwrap();
    app.command(json!({"type":"client_check","connectionEpoch":epoch,"callId":id,"nonce":72}))
        .unwrap();
    let error = rt.block_on(writer.finish_call(pending)).unwrap_err();
    assert_eq!(error.downcast_ref::<RpcError>().unwrap().code, "refused");
    wait_for_request(&app, |v| v[0].is_null());
}

#[test]
#[ignore = "requires a disposable server configured with the three-prompt test action"]
fn live_client_prompt_replies_in_order_and_dismisses_when_another_app_answers() {
    let action = std::env::var("REX_TEST_PROMPT_ACTION").expect("set REX_TEST_PROMPT_ACTION");
    let mut workspace = Workspace::new();
    let (session, _, pane) = workspace.session(json!({"flavor":"com.superlogical.terminal.shell"}));
    let app = workspace.restore(&session, &pane);
    let state = wait(&app, |v| {
        v["selectedBlock"] == pane && !v["screen"].is_null()
    });
    let epoch = &state["connectionEpoch"];
    let rt = &workspace.runtime;
    let mut caller = rt
        .block_on(Control::connect_reader(
            Endpoint::new(&workspace.server, Duration::from_secs(12)).unwrap(),
        ))
        .unwrap();
    rt.block_on(caller.attach(&session)).unwrap();
    let trigger = json!({"action":action,"origin":"cli","session_id":session,"block_id":pane});
    let pending = rt
        .block_on(caller.start_call("client.action", trigger.clone()))
        .unwrap();
    let send = |id: &Value, result: Value| {
        app.command(json!({"type":"client_reply","connectionEpoch":epoch,
        "callId":id,"result":result}))
            .unwrap()
    };
    let first = &wait_for_request(&app, |v| v[0]["prompt"]["kind"] == "input")[0]["callId"];
    send(first, json!({"text":"  example  "}));
    send(first, json!({"cancelled":true}));
    let second = &wait_for_request(&app, |v| v[0]["prompt"]["multiple"] == true)[0]["callId"];
    send(second, json!({"ids":["unknown"]}));
    wait_for_request(&app, |v| v[0]["attempt"] == 1);
    send(second, json!({"ids":["c","b"]}));
    let third = &wait_for_request(&app, |v| v[0]["prompt"]["allow_other"] == true)[0]["callId"];
    send(third, json!({"text":"  custom  "}));
    let reply = rt.block_on(caller.finish_call(pending)).unwrap();
    assert_eq!(
        reply["result"],
        json!({"name":"  example  ","picks":["b","c"],"other":{"text":"  custom  "}})
    );
    assert!(
        caller
            .events
            .iter()
            .all(|e| e["payload"]["type"] != "client_prompt_requested")
    );
    wait_for_request(&app, |v| v[0].is_null());

    let desktop = &mut workspace.writer;
    rt.block_on(desktop.call("client.list", json!({}))).unwrap();
    desktop.drain_events();
    let pending = rt
        .block_on(caller.start_call("client.action", trigger))
        .unwrap();
    let id = &wait_for_request(&app, |v| v[0]["prompt"]["kind"] == "input")[0]["callId"];
    rt.block_on(desktop.call("client.list", json!({}))).unwrap();
    let call_id = desktop
        .events
        .iter()
        .find(|e| e["payload"]["type"] == "client_prompt_requested")
        .unwrap()["payload"]["payload"]["call_id"]
        .clone();
    rt.block_on(desktop.call(
        "client.reply",
        json!({"call_id":call_id,"result":{"cancelled":true}}),
    ))
    .unwrap();
    assert_eq!(
        rt.block_on(caller.finish_call(pending)).unwrap()["result"],
        "cancelled"
    );
    wait_for_request(&app, |v| v[0].is_null());
    send(id, json!({"text":"too late"}));
}
