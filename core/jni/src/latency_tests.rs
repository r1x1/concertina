//! Real actor + Ghostty + loopback protocol peers with deliberately held replies.
use super::*;
use futures_util::{SinkExt, StreamExt, stream::FuturesUnordered};
use std::sync::atomic::{AtomicUsize, Ordering};
use tokio::sync::Semaphore;
use tokio_tungstenite::{
    accept_hdr_async,
    tungstenite::{
        Message,
        handshake::server::{Request, Response},
    },
};

const NONCE: u64 = 11418691820941138289;
const SNAPSHOT: &[u8] = include_bytes!("../../tests/fixtures/ghostty-remote.bin");
struct Peer {
    endpoint: Endpoint,
    gate: Arc<Semaphore>,
    snapshot_gate: Arc<Semaphore>,
    view_gate: Arc<Semaphore>,
    data_closes: Arc<AtomicUsize>,
    close_block: Arc<Semaphore>,
    missing_method: Arc<Mutex<Option<&'static str>>>,
    resume_offset: Arc<AtomicUsize>,
    resume_gate: Arc<Semaphore>,
    reject_resume: Arc<std::sync::atomic::AtomicBool>,
    mirror_gate: Arc<Semaphore>,
    mirror_disconnect: Arc<Semaphore>,
    writes: Arc<Mutex<Vec<String>>>,
    acknowledged: Arc<AtomicUsize>,
    methods: Arc<Mutex<Vec<String>>>,
    creations: Arc<Mutex<Vec<Value>>>,
    transfers: Arc<Mutex<Vec<Value>>>,
    preview_calls: Arc<Mutex<Vec<(String,Value)>>>,
    output: mpsc::Sender<Vec<u8>>,
    task: tokio::task::JoinHandle<()>,
}
impl Drop for Peer {
    fn drop(&mut self) {
        self.task.abort();
    }
}
impl Peer {
    async fn new(delay: Duration, reject: bool, drop_first: bool) -> Self {
        Self::with_floating(delay,reject,drop_first,false).await
    }
    async fn with_floating(delay:Duration,reject:bool,drop_first:bool,floating:bool)->Self {
        Self::with_snapshot(delay,reject,drop_first,floating,false).await
    }
    async fn with_snapshot(delay:Duration,reject:bool,drop_first:bool,floating:bool,slow_snapshot:bool)->Self {
        Self::with_options(delay, reject, drop_first, floating, slow_snapshot, false).await
    }
    async fn with_options(delay: Duration,reject: bool,drop_first: bool,floating: bool,slow_snapshot: bool,tiled: bool) -> Self {
        Self::with_views(delay, reject, drop_first, floating, slow_snapshot, tiled, Vec::new()).await
    }
    async fn with_views(delay: Duration, reject: bool, drop_first: bool, floating: bool,
        slow_snapshot: bool, tiled: bool, views: Vec<Value>) -> Self {
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let endpoint = Endpoint::new(
            &format!("http://{}", listener.local_addr().unwrap()),
            Duration::from_secs(3),
        )
        .unwrap();
        let gate = Arc::new(Semaphore::new(0));
        let snapshot_gate=Arc::new(Semaphore::new(if slow_snapshot {0} else {128}));
        let history_gate=snapshot_gate.clone();
        let view_gate=Arc::new(Semaphore::new(1));
        let view_replies=view_gate.clone();
        let data_closes=Arc::new(AtomicUsize::new(0));
        let closed=data_closes.clone();
        let close_block = Arc::new(Semaphore::new(0));
        let exits = close_block.clone();
        let missing_method = Arc::new(Mutex::new(None));
        let missing = missing_method.clone();
        let resume_offset=Arc::new(AtomicUsize::new(0));
        let resumed=resume_offset.clone();
        let resume_gate = Arc::new(Semaphore::new(1));
        let resume_permits = resume_gate.clone();
        let reject_resume = Arc::new(std::sync::atomic::AtomicBool::new(false));
        let rejected = reject_resume.clone();
        let mirror_gate=Arc::new(Semaphore::new(0));
        let mirror_disconnect=Arc::new(Semaphore::new(0));
        let ticket_gate=mirror_gate.clone();
        let close_mirror=mirror_disconnect.clone();
        let writes = Arc::new(Mutex::new(Vec::new()));
        let acknowledged = Arc::new(AtomicUsize::new(0));
        let methods = Arc::new(Mutex::new(Vec::new()));
        let creations = Arc::new(Mutex::new(Vec::new()));
        let creation_log = creations.clone();
        let transfers = Arc::new(Mutex::new(Vec::new()));
        let transfer_log = transfers.clone();
        let preview_calls=Arc::new(Mutex::new(Vec::new()));
        let preview_log=preview_calls.clone();
        let (output_tx, output_rx) = mpsc::channel::<Vec<u8>>(128);
        let output_rx = Arc::new(tokio::sync::Mutex::new(output_rx));
        let (g, w, a, m) = (
            gate.clone(),
            writes.clone(),
            acknowledged.clone(),
            methods.clone(),
        );
        let output=output_tx.clone();
        let views = Arc::new(Mutex::new(std::collections::VecDeque::from(views)));
        let task = tokio::spawn(async move {
            let mut peers = tokio::task::JoinSet::new();
            loop {
                let Ok((socket, _)) = listener.accept().await else {
                    break;
                };
                socket.set_nodelay(true).unwrap();
                let (gate, writes, acks, methods, output, rx) = (
                    g.clone(),
                    w.clone(),
                    a.clone(),
                    m.clone(),
                    output_tx.clone(),
                    output_rx.clone(),
                );
                let history_gate=history_gate.clone();
                let view_replies=view_replies.clone();
                let closed=closed.clone();
                let exits = exits.clone();
                let missing = missing.clone();
                let resumed=resumed.clone();
                let resume_gate = resume_permits.clone();
                let reject_stream = rejected.clone();
                let ticket_gate=ticket_gate.clone();
                let close_mirror=close_mirror.clone();
                let views = views.clone();
                let creations = creation_log.clone();
                let transfers = transfer_log.clone();
                let preview_log=preview_log.clone();
                peers.spawn(async move {
                    #[allow(clippy::result_large_err, reason = "Tungstenite specifies the handshake callback error type")]
                    let mut ws=accept_hdr_async(socket,|request:&Request,mut response:Response|{
                        response.headers_mut().insert("Sec-WebSocket-Protocol",request.headers()["Sec-WebSocket-Protocol"].clone());Ok(response)
                    }).await.unwrap();
                    let Some(Ok(hello))=ws.next().await else{return;};
                    if hello.is_binary() {
                        let hello=hello.into_data();
                        let resume=hello.first()==Some(&2);
                        let mirror=tiled && !resume && hello.get(1)==Some(&1);
                        let mut welcome=vec![0;32];welcome[0]=0x81;welcome[1..17].fill(1);
                        welcome[20..24].copy_from_slice(&60000u32.to_le_bytes());welcome[24..32].copy_from_slice(&NONCE.to_le_bytes());
                        if resume {
                            resumed.store(u64::from_le_bytes(hello[17..25].try_into().unwrap()) as usize,Ordering::SeqCst);
                            let _permit = resume_gate.acquire().await.unwrap();
                            if reject_stream.load(Ordering::SeqCst) {
                                let _ = ws.send(Message::Binary(vec![0x82, 1].into())).await;
                                return;
                            }
                        }
                        if ws.send(Message::Binary(welcome.into())).await.is_err() {return;}
                        if slow_snapshot && !resume {
                            let mut end=10;
                            loop {
                                let tag=u16::from_le_bytes(SNAPSHOT[end..end+2].try_into().unwrap());
                                end+=10+u32::from_le_bytes(SNAPSHOT[end+2..end+6].try_into().unwrap()) as usize;
                                if tag==5 {break;}
                            }
                            ws.send(Message::Binary(SNAPSHOT[..end].to_vec().into())).await.unwrap();
                            let permit=history_gate.acquire().await.unwrap();permit.forget();
                            if ws.send(Message::Binary(SNAPSHOT[end..].to_vec().into())).await.is_err() {return;}
                        } else if !resume {ws.send(Message::Binary(SNAPSHOT.to_vec().into())).await.unwrap();}
                        if mirror {
                            tokio::select! {
                                permit=close_mirror.acquire() => {permit.unwrap().forget();let _=ws.close(None).await;},
                                _=ws.next()=>{},
                            }
                            return;
                        }
                        let mut rx=rx.lock().await;
                        loop {tokio::select! {
                            permit = exits.acquire() => {
                                permit.unwrap().forget();
                                let _ = ws.close(Some(tokio_tungstenite::tungstenite::protocol::CloseFrame {
                                    code: 4000.into(), reason: "block closed".into(),
                                })).await;
                                break;
                            },
                            data=rx.recv()=>{
                                let Some(data)=data else{break;};
                                if data.is_empty() || ws.send(Message::Binary(data.into())).await.is_err(){break;}
                            },
                            msg=ws.next()=>if !matches!(msg,Some(Ok(msg)) if !msg.is_close()){break;}
                        }}
                        closed.fetch_add(1,Ordering::SeqCst);
                    } else {
                        let hello: Value = serde_json::from_str(hello.to_text().unwrap()).unwrap();
                        let revision = if hello["client"]["kind"] == "app" {
                            assert_eq!(hello["api_revision"], 57);
                            31 // stable server negotiating down
                        } else { 8 };
                        ws.send(Message::Text(json!({"type":"welcome","protocol":"rex.control.v1","api_revision":revision,"limits":{"max_message_bytes":1_048_576},"client":{"id":"client:test","resumed":false}}).to_string().into())).await.unwrap();
                        let (mut sink,mut stream)=ws.split();
                        let mut replies=FuturesUnordered::<Pin<Box<dyn Future<Output=(Value,bool)>+Send>>>::new();
                        let mut catalog_reader=false;
                        loop {tokio::select! {
                            msg=stream.next()=>{
                                let Some(Ok(msg))=msg else{break;};if msg.is_close(){break;}
                                if !msg.is_text(){continue;}
                                let request:Value=serde_json::from_str(msg.to_text().unwrap()).unwrap();
                                let method=request["method"].as_str().unwrap().to_owned();methods.lock().unwrap().push(method.clone());
                                if method == "session.transfer_window" || (revision >= 22 && method == "data.connect") {
                                    transfers.lock().unwrap().push(request.clone());
                                }
                                if method=="client.set_label" && request["payload"]["label"]=="concertina-android-preview" {catalog_reader=true;}
                                if catalog_reader {preview_log.lock().unwrap().push((method.clone(),request["payload"].clone()));}
                                let input=method=="com.superlogical.terminal.write" ||
                                    (method=="block.event" && request["payload"]["event"]["type"]!="focus");
                                let mirror_ticket=tiled && method=="data.connect" && request["payload"]["block_id"]=="block:mirror";
                                let mut response=json!({"type":"response","id":request["id"],"payload":{}});
                                if input {
                                    let text=if method=="block.event" {request["payload"]["event"]["payload"]["text"].as_str().unwrap()} else {request["payload"]["args"]["data"].as_str().unwrap()};
                                    let first={let mut w=writes.lock().unwrap();w.push(text.into());w.len()==1};
                                    let _=output.send(b"\r\nVT_BEFORE_ACK\r\n".to_vec()).await;
                                    if drop_first && first {break;}
                                    if reject {response["error"]=json!({"code":"not_owner","message":"Control changed","status":403});}
                                } else if method=="data.connect" {response["payload"]=json!({"ticket":if mirror_ticket {"AQAAAAAAAAAAAAAAAAAAAA"} else {"AAAAAAAAAAAAAAAAAAAAAA"}});}
                                else if method=="session.close_window" {
                                    assert_eq!(request["payload"], json!({"session_id":"session:test","window_id":"w"}));
                                }
                                else if method=="com.superlogical.terminal.ports" {
                                    assert_eq!(request["payload"], json!({"session_id":"session:test","block_id":"block:test","args":{}}));
                                    response["payload"] = json!({"status":"ok","ports":[
                                        {"protocol":"tcp","address":"127.0.0.1","port":5173}
                                    ]});
                                }
                                else if method=="com.superlogical.terminal.process" {
                                    let block = request["payload"]["block_id"].as_str().unwrap();
                                    response["payload"] = match block {
                                        "block:wsl" | "block:wsl-home" | "block:wsl-no-pwd" => json!({
                                            "home": r"C:\Users\Admin",
                                            "foreground": {"pid": 42, "name": "wsl.exe", "cwd": r"C:\Users\Admin"},
                                        }),
                                        "block:windows" => json!({
                                            "home": r"C:\Users\Admin",
                                            "foreground": {"name": "powershell.exe", "cwd": r"C:\Users\Admin"},
                                        }),
                                        "block:child-cwd" => json!({"child": {"cwd": "/tmp"}}),
                                        "block:private-cwd" => json!({"foreground": {"name": "private"}, "child": {"cwd": "/old"}}),
                                        _ => json!({"foreground": {"cwd": format!("/work/{block}")}, "child": {"cwd": "/old"}}),
                                    };
                                }
                                else if method=="com.superlogical.terminal.pwd" && request["payload"]["block_id"]=="block:wsl" {
                                    response["payload"] = json!({"pwd": "file://wsl/home/me/a%20b"});
                                }
                                else if request["payload"]["block_id"]=="block:wsl-home" {
                                    let owner = json!({"pid": 42, "name": "wsl.exe"});
                                    response["payload"] = match method.as_str() {
                                        "com.superlogical.terminal.pwd" => json!({"owner":owner,"pwd":"file://descent/home/anon/repos/concertina"}),
                                        "com.superlogical.terminal.title" => json!({"owner":owner,"title":"anon@descent:~/repos/concertina"}),
                                        _ => json!({}),
                                    };
                                }
                                else if method == "session.move_window" {
                                    assert_eq!(request["payload"], json!({"session_id":"session:test",
                                        "window_id":"new","before_window_id":"next"}));
                                }
                                else if method == "session.new_window" && !views.lock().unwrap().is_empty() {
                                    creations.lock().unwrap().push(request);
                                    response["payload"] = json!({"window_id":"new","block_ids":["block:new"]});
                                }
                                else if matches!(method.as_str(), "session.create" | "session.new_window" | "session.new_split") {
                                    creations.lock().unwrap().push(request);
                                    response["error"]=json!({"code":"conflict","message":"fixture captured creation","status":409});
                                }
                                else if method=="session.bootstrap" {
                                    assert_eq!(request["payload"]["attach_session_ids"], json!(["session:test"]));
                                    assert_eq!(request["payload"]["data_tickets"][0]["data_ref_id"], "terminal");
                                    let session = json!({"session_id":"session:test"});
                                    let mut view = terminal_view(&["block:test"]);
                                    view["revision"] = json!(5);
                                    response["payload"] = json!({"attach_all":{"sessions":[session]},
                                        "attached_sessions":[{"session":session,"view":view}],
                                        "data_tickets":[{"session_id":"session:test","block_id":"block:test",
                                            "data_ref_id":"terminal","ticket":"AAAAAAAAAAAAAAAAAAAAAA"}]});
                                }
                                else if method=="session.list" || method=="session.attach_all" {response["payload"]=json!({"sessions":[]});}
                                else if method=="session.view" || method=="session.attach" {
                                    let mut view=json!({"windows":[{"window_id":"window:test","layers":[{"blocks":[{"block_id":"block:test","creator_name":"com.superlogical.terminal","owner":if reject {"client:other"} else {"client:test"}}]}]}]});
                                    if floating {
                                        view["windows"][0]["layers"][0]["kind"]=json!("floating");
                                        view["windows"][0]["layers"][0]["layout"]=json!({"block_id":"block:test","rect":[0,0,1,1]});
                                        view["windows"][0]["layers"].as_array_mut().unwrap().push(json!({"kind":"tiled","blocks":[{"block_id":"block:tiled","creator_name":"com.superlogical.terminal"}],"layout":{"block_id":"block:tiled","rect":[0,0,1,1]}}));
                                    }
                                    if tiled {
                                        let layer=&mut view["windows"][0]["layers"][0];
                                        layer["kind"]=json!("tiled");
                                        layer["blocks"].as_array_mut().unwrap().push(json!({"block_id":"block:mirror","creator_name":"com.superlogical.terminal","owner":"client:test"}));
                                        layer["layout"]=json!({"rect":[0,0,1,1],"split":{"split_id":"split:test","direction":"horizontal","ratio":0.5,
                                            "before":{"rect":[0,0,0.5,1],"block_id":"block:test"},"after":{"rect":[0.5,0,0.5,1],"block_id":"block:mirror"}}});
                                    }
                                    response["payload"]=if method=="session.attach" {json!({"view":view})}
                                        else {views.lock().unwrap().pop_front().unwrap_or(view)};
                                }
                                if missing.lock().unwrap().take_if(|name| *name == method).is_some() {
                                    response["error"] = if method == "session.transfer_window" {
                                        json!({"code":"conflict","message":"Destination is full","status":409})
                                    } else {
                                        json!({"code":"not_found","message":"gone","status":404})
                                    };
                                }
                                let gate=gate.clone();
                                let view_replies=view_replies.clone();
                                let ticket_gate=ticket_gate.clone();
                                replies.push(Box::pin(async move {
                                    if method=="session.view" {drop(view_replies.acquire().await.unwrap());}
                                    if mirror_ticket {ticket_gate.acquire().await.unwrap().forget();}
                                    if input {let permit=gate.acquire().await.unwrap();permit.forget();tokio::time::sleep(delay).await;}
                                    (response,input)
                                }));
                            },
                            reply=replies.next(),if !replies.is_empty()=>{
                                let (response,input)=reply.unwrap();if sink.send(Message::Text(response.to_string().into())).await.is_err(){break;}
                                if input {acks.fetch_add(1,Ordering::SeqCst);}
                            }
                        }}
                    }
                });
            }
        });
        Self {
            endpoint,
            gate,
            snapshot_gate,view_gate,data_closes,resume_offset,resume_gate,reject_resume,
            close_block,
            missing_method,
            mirror_gate,
            mirror_disconnect,
            writes,
            acknowledged,
            methods,
            creations,
            transfers,
            preview_calls,
            output,
            task,
        }
    }
    async fn actor(&self, limit: usize, batch: bool) -> (Actor, Arc<Mutex<Shared>>) {
        let shared = Arc::new(Mutex::new(Shared::default()));
        let mut actor = Actor::new(shared.clone(), Arc::new(crate::updates::Updates::default()));
        let mut control = Control::connect(self.endpoint.clone(), None, Trace::default())
            .await
            .unwrap();
        let mut data = Data::open(
            &self.endpoint,
            &mut control,
            "session:test",
            "block:test",
            Trace::default(),
        )
        .await
        .unwrap();
        let mut replica = Replica::new(data.nonce);
        replica.feed(&data.read().await.unwrap()).unwrap();
        actor.endpoint = Some(self.endpoint.clone());
        actor.control = Some(control);
        actor.data = Some(data);
        actor.replica = Some(replica);
        actor.phase = "connected".into();
        actor.controlled = true;
        actor.connection_epoch = 1;
        actor.selected_session = "session:test".into();
        actor.selected_block = "block:test".into();
        actor.input_limit = limit;
        actor.batch_text = batch;
        actor.program_refresh = tokio::time::Instant::now() + Duration::from_secs(3600);
        actor.activity_refresh = actor.program_refresh;
        (actor, shared)
    }
}

#[tokio::test]
async fn pane_header_displays_the_wsl_directory_reported_by_rex() {
    let peer = Peer::new(Duration::ZERO, false, false).await;
    let expected = [
        ("block:wsl", "/home/me/a b"),
        ("block:wsl-home", "~/repos/concertina"),
        ("block:wsl-no-pwd", ""),
        ("block:windows", "~"),
        ("block:unix", "/work/block:unix"),
        ("block:child-cwd", "/tmp"),
        ("block:private-cwd", ""),
    ];
    let ids = expected.iter().map(|(id, _)| (*id).to_owned()).collect();
    let metadata = program_task(peer.endpoint.clone(), "session:test".into(), ids,ReaderCache::default())
        .next().await.unwrap()
        .unwrap();
    let (mut actor, _) = peer.actor(8, true).await;
    actor.windows = json!([{"blocks":expected.iter().map(|(id,_)|json!({"id":id})).collect::<Vec<_>>()}]);
    actor.apply_program_details(metadata);
    for (id, directory) in expected {
        assert_eq!(actor.directories[id], directory, "{id}");
    }
}

#[tokio::test]
async fn wsl_home_survives_a_codex_title_and_metadata_refresh_but_shells_use_the_full_path() {
    let peer = Peer::new(Duration::ZERO, false, false).await;
    let (mut actor, shared) = peer.actor(1, false).await;
    let block = "block:wsl-home";
    actor.selected_block = block.into();
    actor.windows = json!([{"blocks":[{"id":block}]}]);
    actor.server_version = ServerVersion::from_reply(&json!({"platform":"windows_amd64"}));
    let read = || program_task(peer.endpoint.clone(), "session:test".into(), vec![block.into()], ReaderCache::default());
    actor.apply_program_details(read().next().await.unwrap().unwrap());
    let title = "Polish high-traffic UI transitions | concertina";
    actor.program_event(block, "title_changed", &json!({"owner":{"pid":42,"name":"wsl.exe"},"title":title}));
    // The next poll has no shell title to establish the mapping again.
    *peer.missing_method.lock().unwrap() = Some("com.superlogical.terminal.title");
    actor.apply_program_details(read().next().await.unwrap().unwrap());
    actor.publish();
    let state: Value = serde_json::from_str(&shared.lock().unwrap().json).unwrap();
    assert_eq!(state["titles"][block], title);
    assert_eq!(state["directories"][block], "~/repos/concertina");
    assert!(!state.to_string().contains("/home/anon"));
    assert!(peer.writes.lock().unwrap().is_empty());

    actor.execute_command(json!({"type":"new_tab","session":"session:test","windowsShell":"wsl"})).await;
    let request = peer.creations.lock().unwrap().pop().unwrap();
    assert_eq!(request["payload"]["layout"]["block"]["options"]["args"],
        json!(["--cd", "/home/anon/repos/concertina"]));
}

#[tokio::test]
async fn rex_names_new_tabs_including_the_first_tab_of_a_session() {
    let mut view = terminal_view(&["block:new"]);
    view["windows"][0]["window_id"] = json!("new");
    view["windows"][0]["label"] = json!("Build logs");
    let peer = Peer::with_views(Duration::ZERO, false, false, false, false, false, vec![view]).await;
    let (mut actor, _) = peer.actor(1, false).await;

    actor.execute_command(json!({"type":"new_tab","session":"session:test"})).await;
    let tab = peer.creations.lock().unwrap().pop().unwrap();
    assert!(tab["payload"].get("window_label").is_none());
    assert_eq!(actor.windows[0]["label"], "Build logs");

    actor.execute_command(json!({"type":"new_session","label":"Work"})).await;
    let session = peer.creations.lock().unwrap().pop().unwrap();
    assert_eq!(session["payload"]["label"], "Work");
    let initial = &session["payload"]["initial_windows"][0];
    assert!(initial["layout"].is_object());
    assert!(initial.get("window_label").is_none());
}

#[tokio::test]
async fn new_tab_inserts_after_the_header_tab_and_otherwise_appends() {
    let view = |ids: &[&str]| {
        let windows: Vec<_> = ids.iter().map(|id| {
            let mut window = terminal_view(&[&format!("block:{id}")])["windows"][0].take();
            window["window_id"] = json!(id);
            window
        }).collect();
        json!({"windows": windows})
    };
    let appended = ["first", "test", "next", "new"];
    let inserted = ["first", "test", "new", "next"];
    for (after, reject_move) in [("test", false), ("", false), ("next", false), ("gone", false), ("test", true)] {
        let peer = Peer::with_views(Duration::ZERO, false, false, false, false, false,
            vec![view(&appended), view(&inserted)]).await;
        let (mut actor, _) = peer.actor(1, false).await;
        if after == "next" { actor.selected_block = "block:next".into(); }
        actor.set_view(&view(&["first", "test", "next"]));
        if reject_move { *peer.missing_method.lock().unwrap() = Some("session.move_window"); }
        actor.execute_command(json!({"type":"new_tab","session":"session:test","afterTab":after})).await;
        assert_eq!(peer.creations.lock().unwrap().len(), 1);
        assert_eq!(peer.methods.lock().unwrap().iter().filter(|m| *m == "session.move_window").count(),
            usize::from(after == "test"), "after {after}");
        let ids: Vec<_> = actor.windows.as_array().unwrap().iter().map(|w| w["id"].as_str().unwrap()).collect();
        assert_eq!(ids, if after == "test" && !reject_move { inserted } else { appended });
        assert_eq!(!actor.error.is_empty(), reject_move);
        assert_eq!(actor.selected_block, "block:new");
        assert!(!actor.creating);
    }
}

#[tokio::test]
async fn new_shells_inherit_the_selected_pane_directory_even_when_splitting_another_pane() {
    let peer = Peer::new(Duration::ZERO, false, false).await;
    let (mut actor, _) = peer.actor(1, false).await;
    actor.windows = json!([{"blocks":[{"id":"first"},{"id":"second"}]}]);
    for (selected, command, layout_path) in [
        ("first", json!({"type":"new_tab","session":"session:test"}), "/layout"),
        ("second", json!({"type":"new_pane","session":"session:test","anchor":"first"}), "/layout"),
        ("second", json!({"type":"new_session"}), "/initial_windows/0/layout"),
        ("", json!({"type":"new_session"}), "/initial_windows/0/layout"),
    ] {
        actor.selected_block = selected.into();
        actor.execute_command(command).await;
        let request = peer.creations.lock().unwrap().pop().expect("creation request");
        let block = &request["payload"].pointer(layout_path).unwrap()["block"];
        if selected.is_empty() {
            assert!(block.get("options").is_none());
        } else {
            assert_eq!(block["options"]["cwd"], format!("/work/{selected}"));
        }
    }
}

#[tokio::test]
async fn windows_shell_preference_applies_to_new_sessions_tabs_and_panes() {
    let peer = Peer::new(Duration::ZERO, false, false).await;
    let (mut actor, _) = peer.actor(1, false).await;
    actor.server_version = ServerVersion::from_reply(&json!({"platform": "windows_amd64"}));
    actor.windows = json!([{"blocks": [{"id": "block:test"}]}]);
    for (command, layout_path, shell) in [
        (json!({"type": "new_session", "windowsShell": "cmd"}), "/initial_windows/0/layout", "cmd.exe"),
        (json!({"type": "new_tab", "session": "session:test", "windowsShell": "powershell"}), "/layout", "powershell.exe"),
        (json!({"type": "new_pane", "session": "session:test", "anchor": "block:test", "windowsShell": "pwsh"}), "/layout", "pwsh.exe"),
    ] {
        actor.execute_command(command).await;
        let request = peer.creations.lock().unwrap().pop().expect("creation request");
        let options = &request["payload"].pointer(layout_path).unwrap()["block"]["options"];
        assert_eq!(options, &json!({"shell": shell}));
    }
}

async fn until(mut condition: impl FnMut() -> bool) {
    tokio::time::timeout(Duration::from_secs(4), async {
        while !condition() {
            tokio::time::sleep(Duration::from_millis(2)).await;
        }
    })
    .await
    .expect("actor did not reach expected state");
}
async fn input(tx: &mpsc::Sender<Value>, text: &str) {
    tx.send(json!({"type":"input","text":text})).await.unwrap();
}
async fn shutdown(tx: &mpsc::Sender<Value>) {
    tx.send(json!({"type":"shutdown"})).await.unwrap();
}

fn floating_view(minimized: &str) -> Value {
    let layers: Vec<_> = ["block:tiled", "block:test", "block:floating"].into_iter().map(|id| {
        json!({"kind":if id=="block:tiled" {"tiled"} else {"floating"},"layer_id":format!("layer:{id}"),"bounds":[0,0,1,1],
            "state":if id == minimized {"minimized"} else {"normal"},
            "layout":{"block_id":id,"rect":[0,0,1,1]},
            "blocks":[{"block_id":id,"creator_name":"com.superlogical.terminal"}]})
    }).collect();
    let focused = if minimized == "block:test" { "block:floating" } else { "block:test" };
    json!({"windows":[{"window_id":"window:test","focused_block_id":focused,"layers":layers}]})
}

#[tokio::test]
async fn refresh_stops_when_all_three_views_minimize_the_selected_pane() {
    let views = ["block:test", "block:floating", "block:test", ""].map(floating_view).to_vec();
    let peer = Peer::with_views(Duration::ZERO, false, false, false, false, false, views).await;
    let (mut actor, shared) = peer.actor(1, false).await;
    actor.mirror.request("session:test", vec![crate::mirror::Wanted {
        block: "block:tiled".into(), columns: 80, rows: 24,
    }]);
    actor.refresh_view().await.unwrap();
    assert_eq!(peer.methods.lock().unwrap().iter().filter(|method| *method == "session.view").count(), 3);
    assert!(actor.selected_block.is_empty() && actor.data.is_none() && !actor.controlled);
    assert!(actor.mirror.wants("session:test", "block:tiled"));
    assert!(actor.error.contains("Floating panes are changing"));
    let awaiting_selection = || {
        serde_json::from_str::<Value>(&shared.lock().unwrap().json).unwrap()["awaitingPaneSelection"] == true
    };
    assert!(awaiting_selection());
    actor.command(json!({"type":"block","id":"block:tiled"})).await.unwrap();
    assert_eq!(actor.selected_block, "block:tiled");
    assert!(!awaiting_selection());
}

#[tokio::test]
async fn acknowledged_restore_opens_the_stream_before_fetching_the_view() {
    let peer = Peer::with_views(Duration::ZERO, false, false, false, false, false, vec![floating_view("")]).await;
    let (mut actor, _) = peer.actor(1, false).await;
    actor.set_view(&floating_view("block:floating"));
    peer.methods.lock().unwrap().clear();
    actor.command(json!({"type":"block","id":"block:floating","restoreMinimized":true})).await.unwrap();
    let methods = peer.methods.lock().unwrap();
    let relevant: Vec<_> = methods.iter().map(String::as_str)
        .filter(|method| matches!(*method, "session.set_layer_state" | "data.connect" | "session.view")).collect();
    assert_eq!(relevant, ["session.set_layer_state", "data.connect", "session.view"]);
    assert_eq!(actor.selected_block, "block:floating");
}

#[tokio::test]
async fn synchronized_redraw_never_publishes_the_intermediate_blank_screen() {
    let peer=Peer::new(Duration::ZERO,false,false).await;
    let (mut actor,shared)=peer.actor(1,false).await;
    actor.dirty=true;
    let (tx,rx)=mpsc::channel(128);
    tokio::join!(actor.run(rx),async {
        until(||shared.lock().unwrap().frame.is_some()).await;
        let complete=shared.lock().unwrap().frame.clone().unwrap();
        peer.output.send(b"\x1b[?2026h\x1b[2J\x1b[H".to_vec()).await.unwrap();
        tokio::time::sleep(Duration::from_millis(80)).await;
        assert!(Arc::ptr_eq(shared.lock().unwrap().frame.as_ref().unwrap(),&complete),"Clearing inside a synchronized redraw must retain the old complete frame");
        peer.output.send(b"partial redraw".to_vec()).await.unwrap();
        tokio::time::sleep(Duration::from_millis(80)).await;
        assert!(Arc::ptr_eq(shared.lock().unwrap().frame.as_ref().unwrap(),&complete),"A partial redraw must not reach the Android renderer");
        peer.output.send(b" completed\x1b[?2026l".to_vec()).await.unwrap();
        until(||shared.lock().unwrap().frame.as_ref().is_some_and(|frame|frame.text().contains("partial redraw completed"))).await;
        shutdown(&tx).await;
    });
}

#[tokio::test]
async fn output_and_rendering_continue_before_input_acknowledgment() {
    let peer = Peer::new(Duration::ZERO, false, false).await;
    let (actor, shared) = peer.actor(1, false).await;
    let (tx, rx) = mpsc::channel(128);
    let scenario = async {
        input(&tx, "hello").await;
        until(|| {
            shared
                .lock()
                .unwrap()
                .frame
                .as_ref()
                .is_some_and(|f| f.text().contains("VT_BEFORE_ACK"))
        })
        .await;
        assert_eq!(
            peer.acknowledged.load(Ordering::SeqCst),
            0,
            "output must paint while acknowledgment is held"
        );
        peer.gate.add_permits(1);
        until(|| peer.acknowledged.load(Ordering::SeqCst) == 1).await;
        shutdown(&tx).await;
    };
    tokio::join!(actor.run(rx), scenario);
}

#[tokio::test]
async fn wheel_echo_renders_with_two_batches_in_flight_and_coalesces_waiting_motion() {
    let peer = Peer::new(Duration::ZERO, false, false).await;
    let (mut actor, shared) = peer.actor(8, true).await;
    actor.replica.as_mut().unwrap().feed(b"\x1b[?1049h\x1b[?1000h\x1b[?1006h").unwrap();
    let (tx, rx) = mpsc::channel(128);
    let wheel = || json!({"type":"wheel","lines":1,"col":4,"row":5,"cw":10,"ch":20});
    tokio::join!(actor.run(rx), async {
        tx.send(wheel()).await.unwrap();
        until(|| shared.lock().unwrap().frame.as_ref().is_some_and(|frame| frame.text().contains("VT_BEFORE_ACK"))).await;
        assert_eq!(peer.acknowledged.load(Ordering::SeqCst),0);
        tx.send(wheel()).await.unwrap();
        until(||peer.writes.lock().unwrap().len()==2).await;
        for _ in 0..8 { tx.send(wheel()).await.unwrap(); }
        until(||tx.capacity()==128).await;
        assert_eq!(peer.writes.lock().unwrap().len(),2);
        assert_eq!(peer.acknowledged.load(Ordering::SeqCst),0);
        peer.gate.add_permits(1);
        until(||peer.writes.lock().unwrap().len()==3).await;
        assert_eq!(peer.writes.lock().unwrap()[2], "\x1b[<65;5;6M".repeat(8));
        peer.gate.add_permits(2);
        until(||peer.acknowledged.load(Ordering::SeqCst)==3).await;
        shutdown(&tx).await;
    });
}

#[tokio::test]
async fn rejected_input_discards_unsent_text_without_reconnecting_or_taking_control() {
    let peer = Peer::new(Duration::ZERO, true, false).await;
    let (actor, shared) = peer.actor(1, false).await;
    let (tx, rx) = mpsc::channel(128);
    tokio::join!(actor.run(rx), async {
        input(&tx, "first").await;
        input(&tx, "must-not-send").await;
        until(|| peer.writes.lock().unwrap().len() == 1).await;
        peer.gate.add_permits(1);
        until(|| {
            serde_json::from_str::<Value>(&shared.lock().unwrap().json).unwrap()["controlled"]
                == false
        })
        .await;
        tokio::time::sleep(Duration::from_millis(30)).await;
        assert_eq!(*peer.writes.lock().unwrap(), ["first"]);
        assert!(
            !peer
                .methods
                .lock()
                .unwrap()
                .iter()
                .any(|m| m == "session.own_block")
        );
        shutdown(&tx).await;
    });
}

#[tokio::test]
async fn connection_loss_discards_queued_input_and_stale_bindings_cannot_send() {
    let peer = Peer::new(Duration::ZERO, false, true).await;
    let (actor, shared) = peer.actor(1, false).await;
    let (tx, rx) = mpsc::channel(128);
    tokio::join!(actor.run(rx), async {
        // Wrong activation cannot write even while this connection is healthy.
        tx.send(json!({"type":"input","text":"wrong-pane","block":"block:other"}))
            .await
            .unwrap();
        tx.send(json!({"type":"input","text":"old-connection","connectionEpoch":0}))
            .await
            .unwrap();
        input(&tx, "uncertain").await;
        input(&tx, "queued").await;
        until(|| {
            serde_json::from_str::<Value>(&shared.lock().unwrap().json).unwrap()["phase"]
                == "reconnecting"
        })
        .await;
        let state: Value = serde_json::from_str(&shared.lock().unwrap().json).unwrap();
        assert!(state["notice"].as_str().unwrap().contains("not resent"));
        assert_eq!(state["uncertainInput"], 1);
        assert!(state["retryAtMs"].is_u64());
        assert_eq!(*peer.writes.lock().unwrap(), ["uncertain"]);
        until(|| {
            let v: Value = serde_json::from_str(&shared.lock().unwrap().json).unwrap();
            v["phase"] == "connected" && v["connectionEpoch"] == 2
        })
        .await;
        let state: Value = serde_json::from_str(&shared.lock().unwrap().json).unwrap();
        assert_eq!(state["uncertainInput"], 1);
        assert!(state["retryAtMs"].is_null());
        tx.send(json!({"type":"dismiss_uncertain","session":"session:test","block":"block:test","connectionEpoch":1})).await.unwrap();
        until(|| serde_json::from_str::<Value>(&shared.lock().unwrap().json).unwrap()["uncertainInput"].is_null()).await;
        tx.send(json!({"type":"input","text":"stale-after-reconnect","connectionEpoch":1}))
            .await
            .unwrap();
        peer.gate.add_permits(8);
        input(&tx, "fresh").await;
        until(|| peer.acknowledged.load(Ordering::SeqCst) == 1).await;
        assert_eq!(*peer.writes.lock().unwrap(), ["uncertain", "fresh"]);
        shutdown(&tx).await;
    });
}

async fn timed_run(limit: usize) -> Duration {
    let peer = Peer::new(Duration::from_millis(100), false, false).await;
    let (actor, _) = peer.actor(limit, false).await;
    let (tx, rx) = mpsc::channel(128);
    peer.gate.add_permits(24);
    let start = tokio::time::Instant::now();
    tokio::join!(actor.run(rx), async {
        for n in 0..24 {
            input(&tx, &format!("{n},")).await;
        }
        until(|| peer.acknowledged.load(Ordering::SeqCst) == 24).await;
        shutdown(&tx).await;
    });
    assert_eq!(
        *peer.writes.lock().unwrap(),
        (0..24).map(|n| format!("{n},")).collect::<Vec<_>>()
    );
    start.elapsed()
}
#[tokio::test]
async fn bounded_pipeline_removes_the_per_keystroke_round_trip_backlog() {
    let serial = timed_run(1).await;
    let pipelined = timed_run(8).await;
    eprintln!(
        "24 ordered inputs, 100ms held replies: one in flight={serial:?}, eight={pipelined:?}"
    );
    assert!(
        pipelined < serial / 2,
        "pipelining must improve acknowledgment throughput without changing order"
    );
}

#[tokio::test]
async fn rejected_paste_reply_identifies_the_prompt_and_drops_enter() {
    let peer = Peer::new(Duration::ZERO, true, false).await;
    let (actor, shared) = peer.actor(8, true).await;
    let (tx, rx) = mpsc::channel(16);
    tokio::join!(actor.run(rx), async {
        tx.send(json!({"type":"paste","promptId":42,"text":"prompt"})).await.unwrap();
        input(&tx, "\r").await;
        until(|| peer.writes.lock().unwrap().len() == 1).await;
        peer.gate.add_permits(2);
        let state = || serde_json::from_str::<Value>(&shared.lock().unwrap().json).unwrap();
        until(|| state()["controlled"] == false).await;
        assert_eq!(state()["rejectedPromptId"], 42);
        assert_eq!(state()["pasteRejected"], true);
        assert_eq!(*peer.writes.lock().unwrap(), ["prompt"]);
        shutdown(&tx).await;
    });
}

#[tokio::test]
async fn rejected_paste_stops_queued_and_late_enter_until_the_same_pane_acknowledges() {
    // Exercise both queue admission and the larger serialized JSON request.
    for (text, id) in [("x".repeat(1_048_577), 7), ("\n".repeat(550_000), 8), ("x".repeat(1_048_577), 0)] {
        let peer = Peer::new(Duration::ZERO, false, false).await;
        let (actor, shared) = peer.actor(8, true).await;
        let mut dismiss = json!({"type":"dismiss_paste"});
        actor.input_target().bind(&mut dismiss);
        let (tx, rx) = mpsc::channel(16);
        tokio::join!(actor.run(rx), async {
            input(&tx, "echo ").await;
            until(|| peer.writes.lock().unwrap().len() == 1).await;
            tx.send(json!({"type":"paste","text":text,"promptId":id})).await.unwrap();
            input(&tx, "\r").await;
            until(|| tx.capacity() == 16).await;
            peer.gate.add_permits(8);
            let blocked = || serde_json::from_str::<Value>(&shared.lock().unwrap().json).unwrap()["pasteRejected"] == true;
            until(blocked).await;
            let rejected = || serde_json::from_str::<Value>(&shared.lock().unwrap().json).unwrap()["rejectedPromptId"].as_u64();
            assert_eq!(rejected(), (id != 0).then_some(id));
            let mut stale = dismiss.clone();
            stale["connectionEpoch"] = json!(0);
            tx.send(stale).await.unwrap();
            input(&tx, "\r").await;
            tx.send(dismiss).await.unwrap();
            until(|| !blocked()).await;
            assert_eq!(rejected(), None);
            input(&tx, "edited").await;
            until(|| peer.writes.lock().unwrap().len() >= 2).await;
            assert_eq!(*peer.writes.lock().unwrap(), ["echo ", "edited"]);
            shutdown(&tx).await;
        });
    }
}

#[tokio::test]
async fn hiding_a_server_drains_keys_behind_paste_before_disowning() {
    let peer = Peer::new(Duration::ZERO, false, false).await;
    let (actor, _) = peer.actor(8, true).await;
    let (tx, rx) = mpsc::channel(16);
    tokio::join!(actor.run(rx), async {
        tx.send(json!({"type":"paste","text":"echo ready"})).await.unwrap();
        until(|| peer.writes.lock().unwrap().len() == 1).await;
        input(&tx, "\r").await;
        tx.send(json!({"type":"release"})).await.unwrap();
        tx.send(json!({"type":"visibility","visible":false})).await.unwrap();
        input(&tx, "late").await;
        until(|| tx.capacity() == 16).await;
        let released = || peer.methods.lock().unwrap().iter().any(|m| m == "session.disown_block");
        assert!(!released());
        peer.gate.add_permits(1);
        until(|| peer.writes.lock().unwrap().len() == 2).await;
        assert_eq!(*peer.writes.lock().unwrap(), ["echo ready", "\r"]);
        assert!(!released());
        peer.gate.add_permits(1);
        until(released).await;
        shutdown(&tx).await;
    });
}

#[tokio::test]
async fn paste_remains_a_barrier_even_with_eight_input_requests_allowed() {
    let peer = Peer::new(Duration::ZERO, false, false).await;
    let (actor, _) = peer.actor(8, true).await;
    let (tx, rx) = mpsc::channel(128);
    tokio::join!(actor.run(rx), async {
        input(&tx, "before").await;
        tx.send(json!({"type":"paste","text":"PASTE"}))
            .await
            .unwrap();
        input(&tx, "after").await;
        until(|| peer.writes.lock().unwrap().len() == 1).await;
        tokio::time::sleep(Duration::from_millis(25)).await;
        assert_eq!(*peer.writes.lock().unwrap(), ["before"]);
        peer.gate.add_permits(1);
        until(|| peer.writes.lock().unwrap().len() == 2).await;
        tokio::time::sleep(Duration::from_millis(25)).await;
        assert_eq!(*peer.writes.lock().unwrap(), ["before", "PASTE"]);
        peer.gate.add_permits(1);
        until(|| peer.writes.lock().unwrap().len() == 3).await;
        assert_eq!(*peer.writes.lock().unwrap(), ["before", "PASTE", "after"]);
        peer.gate.add_permits(1);
        until(|| peer.acknowledged.load(Ordering::SeqCst) == 3).await;
        shutdown(&tx).await;
    });
}

#[tokio::test(flavor="current_thread")]
async fn minimized_floating_terminal_reopens_live_without_another_snapshot() {
    let peer=Peer::with_floating(Duration::ZERO,false,false,true).await;
    let (mut actor,_)=peer.actor(8,true).await;
    actor.controlled=false; // Viewing must never take ownership.
    actor.refresh_view().await.unwrap();
    let nonce=actor.data.as_ref().unwrap().nonce;
    actor.open_block("block:tiled".into()).await.unwrap();
    assert_eq!(actor.retained_floating.as_ref().unwrap().block,"block:test");
    let cached=actor.retained_floating.as_mut().unwrap();
    cached.replica.feed(b"\r\nUPDATED_WHILE_MINIMIZED\r\n").unwrap();
    let before=peer.methods.lock().unwrap().iter().filter(|m|m.as_str()=="data.connect").count();
    actor.open_block("block:test".into()).await.unwrap();
    assert_eq!(actor.data.as_ref().unwrap().nonce,nonce);
    assert!(actor.replica.as_mut().unwrap().terminal().unwrap().frame().unwrap().text().contains("UPDATED_WHILE_MINIMIZED"));
    assert!(actor.dirty);
    assert!(actor.retained_floating.is_none());
    assert_eq!(before,peer.methods.lock().unwrap().iter().filter(|m|m.as_str()=="data.connect").count());
    // Recovery must never reuse a stream from the old connection.
    actor.controlled=false;
    actor.open_block("block:tiled".into()).await.unwrap();
    assert!(actor.retained_floating.is_some());
    actor.lose_connections();
    assert!(actor.retained_floating.is_none());
}

#[tokio::test(flavor="current_thread")]
async fn opening_a_floating_overlay_keeps_the_tiled_stream_for_return_focus() {
    let peer=Peer::with_floating(Duration::ZERO,false,false,true).await;
    let (mut actor,_)=peer.actor(8,true).await;
    actor.controlled=false;
    actor.refresh_view().await.unwrap();
    actor.open_block("block:tiled".into()).await.unwrap();
    let count_data_opens=||peer.methods.lock().unwrap().iter().filter(|m|m.as_str()=="data.connect").count();
    let before=count_data_opens();

    actor.command(json!({"type":"block","id":"block:test","keepTiled":true})).await.unwrap();
    assert_eq!(actor.selected_block,"block:test");
    assert!(actor.mirror.wants("session:test","block:tiled"));

    actor.command(json!({"type":"block","id":"block:tiled","keepTiled":true})).await.unwrap();
    assert_eq!(actor.selected_block,"block:tiled");
    assert!(actor.mirror.wants("session:test","block:test"));
    assert!(actor.retained_floating.is_none());
    actor.command(json!({"type":"mirror","session":"session:test","window":"window:test",
        "panes":[{"block":"block:test","rows":24,"columns":80}]})).await.unwrap();
    assert!(actor.mirror.wants("session:test","block:test"));
    assert_eq!(count_data_opens(),before);
}

#[tokio::test(flavor="current_thread")]
async fn retained_floating_stream_consumes_hidden_output_without_publishing_or_clipboard_replay() {
    let peer=Peer::with_floating(Duration::ZERO,false,false,true).await;
    let (mut actor,shared)=peer.actor(8,true).await;
    actor.refresh_view().await.unwrap();
    actor.open_block("block:tiled".into()).await.unwrap();
    let before=peer.methods.lock().unwrap().iter().filter(|m|m.as_str()=="data.connect").count();
    let (tx,rx)=mpsc::channel(128);
    tokio::join!(actor.run(rx),async {
        until(||shared.lock().unwrap().frame.is_some()).await;
        peer.output.send(b"\r\nHIDDEN_LIVE_UPDATE\r\n\x1b]52;c;aGlkZGVu\x07".to_vec()).await.unwrap();
        tokio::time::sleep(Duration::from_millis(80)).await;
        assert!(!shared.lock().unwrap().frame.as_ref().unwrap().text().contains("HIDDEN_LIVE_UPDATE"));
        tx.send(json!({"type":"block","id":"block:test","navigationId":1})).await.unwrap();
        until(||shared.lock().unwrap().frame.as_ref().is_some_and(|f|f.text().contains("HIDDEN_LIVE_UPDATE"))).await;
        let state:Value=serde_json::from_str(&shared.lock().unwrap().json).unwrap();
        assert!(state["clipboard"].is_null(),"hidden clipboard writes cannot replay on reopen");
        assert_eq!(before,peer.methods.lock().unwrap().iter().filter(|m|m.as_str()=="data.connect").count());
        shutdown(&tx).await;
    });
}

#[tokio::test(flavor="current_thread")]
async fn renders_the_screen_while_initial_history_is_still_blocked_on_the_network() {
    let peer=Peer::with_snapshot(Duration::ZERO,false,false,false,true).await;
    let (mut actor,shared)=peer.actor(8,true).await;
    assert!(actor.replica.as_ref().unwrap().ready());
    assert!(!actor.replica.as_ref().unwrap().snapshot_complete());
    actor.dirty=true;
    let (tx,rx)=mpsc::channel(128);
    tokio::join!(actor.run(rx),async {
        until(||shared.lock().unwrap().frame.is_some()).await;
        assert_eq!(peer.snapshot_gate.available_permits(),0,"first frame must precede history delivery");
        let first=shared.lock().unwrap().frame.clone().unwrap();
        assert!(!first.text().trim().is_empty());
        peer.snapshot_gate.add_permits(1);
        peer.output.send(b"\r\nLIVE_AFTER_HISTORY\r\n".to_vec()).await.unwrap();
        until(||shared.lock().unwrap().frame.as_ref().is_some_and(|f|f.text().contains("LIVE_AFTER_HISTORY"))).await;
        shutdown(&tx).await;
    });
}

#[tokio::test]
async fn catalog_previews_keep_sessions_distinct_and_cancel_unfinished_reads() {
    let peer=Peer::with_snapshot(Duration::ZERO,false,false,false,true).await;
    let (mut actor,shared)=peer.actor(1,false).await;
    let sessions=["session:one","session:two","session:held","session:queued"];
    let items:Vec<_>=sessions.iter().map(|session|json!({"session":session,"block":"same"})).collect();
    actor.pane_catalog=json!({"items":items});
    actor.pane_catalog_open=true;
    actor.pane_catalog_stale=false;
    let (tx,rx)=mpsc::channel(8);
    tokio::join!(actor.run(rx),async {
        // Finish the main snapshot and two previews. The third preview blocks halfway through.
        peer.snapshot_gate.add_permits(3);
        tx.send(json!({"type":"catalog_previews","items":items})).await.unwrap();
        let ticket_sessions=||peer.preview_calls.lock().unwrap().iter().filter(|(method,_)|method=="data.connect")
            .map(|(_,payload)|payload["session_id"].as_str().unwrap().to_owned()).collect::<Vec<_>>();
        until(||ticket_sessions().len()==3).await;
        {
            let state=shared.lock().unwrap();
            for session in &sessions[..2] {
                let frame=&state.pending_previews[&format!("\0{session}\0same")];
                assert!(!frame.text().trim().is_empty());
            }
            let app:Value=serde_json::from_str(&state.json).unwrap();
            assert_eq!(app["selectedSession"],"session:test");
            assert_eq!(app["selectedBlock"],"block:test");
            assert_eq!(app["controlled"],true);
        }
        tx.send(json!({"type":"pane_catalog","open":false})).await.unwrap();
        until(||serde_json::from_str::<Value>(&shared.lock().unwrap().json).unwrap()["paneCatalog"].is_null()).await;
        peer.snapshot_gate.add_permits(4);
        tokio::time::sleep(Duration::from_millis(80)).await;
        assert_eq!(ticket_sessions(),sessions[..3]);
        assert!(!shared.lock().unwrap().pending_previews.contains_key("\0session:held\0same"));
        assert!(peer.preview_calls.lock().unwrap().iter().all(|(method,_)|
            matches!(method.as_str(),"client.set_label"|"session.attach"|"data.connect")));
        shutdown(&tx).await;
    });
}

#[tokio::test]
async fn slow_mirror_ticket_does_not_block_input_and_two_pane_focus_reuses_both_streams() {
    let peer = Peer::with_options(Duration::ZERO, false, false, false, false, true).await;
    let (mut actor, shared) = peer.actor(1, false).await;
    actor.refresh_view().await.unwrap();
    actor.dirty = true;
    let (tx, rx) = mpsc::channel(128);
    let ticket_count = || peer.methods.lock().unwrap().iter().filter(|m| *m == "data.connect").count();
    let mirror = |block| json!({"type":"mirror","session":"session:test","window":"window:test",
        "panes":[{"block":block,"columns":40,"rows":20}]});
    tokio::join!(actor.run(rx), async {
        tx.send(mirror("block:mirror")).await.unwrap();
        until(|| ticket_count() == 2).await;
        input(&tx, "while-the-ticket-is-held").await;
        tokio::time::timeout(Duration::from_secs(1), until(|| {
            shared.lock().unwrap().frame.as_ref().is_some_and(|frame| frame.text().contains("VT_BEFORE_ACK"))
        })).await.expect("focused input must echo before the held mirror ticket times out");
        peer.gate.add_permits(1);
        peer.mirror_gate.add_permits(1);
        until(|| shared.lock().unwrap().pending_previews.contains_key("block:mirror")).await;

        // A failed mirror retries independently and advertises stale content until it has a frame.
        peer.mirror_disconnect.add_permits(1);
        until(|| shared.lock().unwrap().json.contains(r#""mirrorWaiting":["block:mirror"]"#)).await;
        until(|| ticket_count() == 3).await;
        peer.mirror_gate.add_permits(1);
        until(|| shared.lock().unwrap().json.contains(r#""mirrorWaiting":[]"#)).await;

        for (next, previous) in [("block:mirror", "block:test"), ("block:test", "block:mirror")] {
            tx.send(json!({"type":"block","id":next})).await.unwrap();
            until(|| {
                let state = shared.lock().unwrap();
                state.key.ends_with(next) && state.frame.is_some()
            }).await;
            tx.send(mirror(previous)).await.unwrap();
            until(|| shared.lock().unwrap().pending_previews.contains_key(previous)).await;
            assert_eq!(ticket_count(), 3, "focus handoff must preserve both data streams");
        }
        shutdown(&tx).await;
    });
}

#[tokio::test]
async fn another_sessions_ownership_change_does_not_query_the_viewed_session() {
    let peer = Peer::new(Duration::ZERO, false, false).await;
    let (mut actor, _) = peer.actor(8, true).await;
    peer.methods.lock().unwrap().clear();
    actor.event(json!({"payload":{"type":"session_event","payload":{
        "session_id":"session:other","event":{"type":"block_owner_changed"}}}})).await.unwrap();
    assert!(peer.methods.lock().unwrap().is_empty());
}

#[tokio::test]
async fn incremental_metadata_keeps_other_panes_and_updates_targeted_status() {
    let peer=Peer::new(Duration::ZERO,false,false).await;
    let (mut actor,_)=peer.actor(8,true).await;
    let ids:Vec<_>=(0..10).map(|i|format!("p{i}")).collect();
    actor.windows=json!([{"blocks":ids.iter().map(|id|json!({"id":id})).collect::<Vec<_>>()}]);
    let mut pages=program_task(peer.endpoint.clone(),"session:test".into(),ids,ReaderCache::default());
    actor.apply_program_details(pages.next().await.unwrap().unwrap());
    assert_eq!(actor.programs.as_object().unwrap().len(),8);
    actor.apply_program_details(pages.next().await.unwrap().unwrap());
    assert_eq!(actor.programs.as_object().unwrap().len(),10);
    assert_eq!(actor.directories["p0"],"/work/p0");
    let view=json!({"windows":[{"window_id":"w","layers":[{"blocks":[
        {"creator_name":"com.superlogical.terminal","block_id":"p0"},
        {"creator_name":"com.superlogical.terminal","block_id":"new"}]}]}]});
    actor.set_view(&view);
    assert_eq!(actor.directories["p0"],"/work/p0");
    assert_eq!(actor.program_pending,BTreeSet::from(["new".to_owned()]));
    actor.apply_program_details(PaneMetadata {
        value: json!({"programs":{"p9":["old"]},"working":["p9"]}), directories: vec![],
    });
    assert!(actor.programs.get("p9").is_none());
    assert!(actor.working.as_array().unwrap().is_empty());
    assert!(pages.next().await.is_none());
}

#[tokio::test]
async fn new_pane_publishes_a_frame_before_the_view_reply_and_gates_input() {
    let peer=Peer::new(Duration::ZERO,false,false).await;
    let (mut actor,shared)=peer.actor(8,true).await;
    let hold=peer.view_gate.acquire().await.unwrap();
    actor.data=None;
    actor.replica=None;
    let (result,())=tokio::join!(actor.open_block("block:test".into()),async {
        until(||shared.lock().unwrap().frame.is_some()).await;
        let state:Value=serde_json::from_str(&shared.lock().unwrap().json).unwrap();
        assert_eq!(state["selectedBlock"],"block:test");
        assert_eq!(state["controlled"],false);
        drop(hold);
    });
    result.unwrap();
    assert!(actor.controlled);
}

#[tokio::test]
async fn hidden_terminal_parks_then_resumes_from_its_last_byte() {
    let peer=Peer::new(Duration::ZERO,false,false).await;
    let (actor,shared)=peer.actor(8,true).await;
    let (tx,rx)=mpsc::channel(16);
    tokio::join!(actor.run(rx),async {
        tx.send(json!({"type":"visibility","visible":false})).await.unwrap();
        tokio::time::timeout(Duration::from_secs(8),async {
            while peer.data_closes.load(Ordering::SeqCst)==0 { tokio::time::sleep(Duration::from_millis(25)).await; }
        }).await.unwrap();
        tx.send(json!({"type":"visibility","visible":true})).await.unwrap();
        until(||peer.resume_offset.load(Ordering::SeqCst)==SNAPSHOT.len()).await;
        peer.output.send(b"\r\nRESUMED_TERMINAL\r\n".to_vec()).await.unwrap();
        until(||shared.lock().unwrap().frame.as_ref().is_some_and(|f|f.text().contains("RESUMED_TERMINAL"))).await;
        shutdown(&tx).await;
    });
}

#[tokio::test]
async fn completed_program_reads_reuse_only_the_matching_attachment() {
    let peer=Peer::new(Duration::ZERO,false,false).await;
    let reader=ReaderCache::default();
    for session in ["session:test","session:test","session:other"] {
        let mut pages=program_task(peer.endpoint.clone(),session.into(),vec!["p".into()],reader.clone());
        assert!(pages.next().await.unwrap().is_ok());
        assert!(pages.next().await.is_none());
    }
    assert_eq!(peer.methods.lock().unwrap().iter().filter(|m|m.as_str()=="client.set_label").count(),2);
}

#[tokio::test]
async fn activity_refresh_reuses_the_passive_reader_and_full_scans_refresh_topology() {
    let peer = Peer::new(Duration::ZERO, false, false).await;
    let reader = ReaderCache::default();
    let pane = json!({"session":{"session_id":"s"},"block":{"block_id":"p"}});
    for _ in 0..2 {
        let result = crate::activity::refresh(peer.endpoint.clone(), vec![pane.clone()], reader.clone()).await.unwrap();
        assert_eq!(result["partial"], false);
        assert_eq!(result["snapshots"][crate::activity::pane_key("s", "p")]["status"]["records"], json!([]));
    }
    let result = crate::activity::scan(peer.endpoint.clone(), reader, BTreeSet::new()).await.unwrap();
    assert_eq!(result["full"], true);
    let methods = peer.methods.lock().unwrap();
    assert_eq!(methods.iter().filter(|m| m.as_str() == "client.set_label").count(), 1);
    assert_eq!(methods.iter().filter(|m| m.as_str() == "session.attach_all").count(), 2);
    assert!(!methods.iter().any(|m| matches!(m.as_str(), "session.attach" | "data.connect")));
}

#[tokio::test]
async fn stream_repair_keeps_control_pauses_input_and_only_requests_a_snapshot_after_rejection() {
    for reject in [false, true] {
        let peer = Peer::new(Duration::ZERO, false, false).await;
        let hold = peer.resume_gate.acquire().await.unwrap();
        peer.reject_resume.store(reject, Ordering::SeqCst);
        let (actor, shared) = peer.actor(8, true).await;
        let (tx, rx) = mpsc::channel(16);
        let state = || serde_json::from_str::<Value>(&shared.lock().unwrap().json).unwrap();
        tokio::join!(actor.run(rx), async {
            peer.output.send(vec![]).await.unwrap();
            until(|| peer.resume_offset.load(Ordering::SeqCst) == SNAPSHOT.len()).await;
            assert_eq!(state()["restoringStream"], true);
            assert_eq!(state()["controlled"], false);
            let revision = shared.lock().unwrap().revision;
            input(&tx, "paused").await;
            tx.send(json!({"type":"activity_seen","items":{}})).await.unwrap();
            until(|| shared.lock().unwrap().revision > revision).await;
            drop(hold);
            until(|| state()["restoringStream"] == false).await;
            assert_eq!(state()["controlled"], true);
            assert_eq!(state()["connectionEpoch"], 1);
            assert!(peer.writes.lock().unwrap().is_empty());
            let tickets = peer.methods.lock().unwrap().iter().filter(|m| *m == "data.connect").count();
            assert_eq!(tickets, if reject {2} else {1});
            peer.output.send(b"\r\nREADY_AGAIN\r\n".to_vec()).await.unwrap();
            until(|| shared.lock().unwrap().frame.as_ref().is_some_and(|f| f.text().contains("READY_AGAIN"))).await;
            shutdown(&tx).await;
        });
    }
}

#[tokio::test]
async fn stream_repair_is_bound_to_the_original_navigation() {
    let peer = Peer::new(Duration::ZERO, false, false).await;
    let (mut actor, _) = peer.actor(8, true).await;
    actor.stream_failed(anyhow::anyhow!("data lost"));
    assert!(actor.restoring_stream());
    actor.navigation_id += 1;
    actor.drop_stale_recovery();
    assert!(!actor.restoring_stream());
    assert!(actor.control.is_some());
    assert!(actor.data.is_none());
}

fn terminal_view(blocks: &[&str]) -> Value {
    let blocks: Vec<_> = blocks.iter().map(|id| json!({
        "block_id":id, "creator_name":"com.superlogical.terminal", "owner":"client:test"
    })).collect();
    json!({"windows":[{"window_id":"w","layers":[{"kind":"tiled","blocks":blocks}]}]})
}

#[tokio::test]
async fn shell_exit_before_the_control_event_switches_panes_without_recovery() {
    let before = terminal_view(&["left", "block:test", "right"]);
    let next = terminal_view(&["left", "right"]);
    let peer = Peer::with_views(Duration::ZERO, false, false, false, false, false,
        vec![before.clone(), next]).await;
    let hold = peer.view_gate.acquire().await.unwrap();
    let (mut actor, shared) = peer.actor(1, false).await;
    actor.set_view(&before);
    let target = actor.input_target();
    let (tx, rx) = mpsc::channel(16);
    let state = || serde_json::from_str::<Value>(&shared.lock().unwrap().json).unwrap();
    tokio::join!(actor.run(rx), async {
        // Keep the EOF acknowledgement in flight as the terminal goes away.
        input(&tx, "\u{4}").await;
        until(|| !peer.writes.lock().unwrap().is_empty()).await;
        let mut queued = json!({"type":"input", "text":"never send to the neighbour"});
        target.bind(&mut queued);
        tx.send(queued).await.unwrap();
        peer.close_block.add_permits(1);
        until(|| peer.methods.lock().unwrap().iter().any(|m| m == "session.view")).await;
        let assert_connected = || {
            let value = state();
            assert_eq!(value["phase"], "connected");
            assert_eq!(value["connectionEpoch"], 1);
            assert_eq!(value["restoringStream"], false);
            assert_eq!(value["error"], "");
            assert!(value["retryAtMs"].is_null() && value["uncertainInput"].is_null());
            assert_eq!(peer.resume_offset.load(Ordering::SeqCst), 0);
        };
        assert_connected();
        drop(hold);
        until(|| state()["selectedBlock"] == "right" && shared.lock().unwrap().frame.is_some()).await;
        assert_connected();
        peer.gate.add_permits(1);
        until(|| peer.acknowledged.load(Ordering::SeqCst) == 1).await;
        assert_eq!(&*peer.writes.lock().unwrap(), &["\u{4}"]);
        shutdown(&tx).await;
    });
}

#[tokio::test]
async fn closing_the_last_tab_is_permanent_and_keeps_the_session_connected() {
    let peer = Peer::with_views(Duration::ZERO, false, false, false, false, false,
        vec![terminal_view(&["block:test"]), json!({"windows":[]})]).await;
    let (mut actor, shared) = peer.actor(1, false).await;
    actor.disconnect().await;
    actor.startup_target = Some(("session:test".into(), "block:test".into()));
    let control = Control::connect_workspace(peer.endpoint.clone(), None).await.unwrap();
    actor.connected(control).await.unwrap();
    actor.command(json!({"type":"close_tab","session":"session:test","id":"w","blocks":["block:test"]})).await.unwrap();

    assert!(peer.methods.lock().unwrap().iter().any(|m| m == "session.close_window"));
    let state: Value = serde_json::from_str(&shared.lock().unwrap().json).unwrap();
    assert_eq!(state["phase"], "connected");
    assert_eq!(state["windows"], json!([]));
    assert_eq!(state["recentClose"]["tab"], true);
    assert!(state["undoClose"].is_null());
    actor.command(json!({"type":"undo_close","session":"session:test","serial":state["recentClose"]["serial"],
        "connectionEpoch":state["connectionEpoch"],"navigationId":state["navigationId"]})).await.unwrap();
    assert!(!peer.methods.lock().unwrap().iter().any(|m| m == "client.undo_close"));
}

#[tokio::test]
async fn local_and_remote_closes_keep_the_same_neighbour_and_ignore_duplicate_events() {
    for local in [true, false] {
        let before = terminal_view(&["first", "second", "block:test"]);
        let after = terminal_view(&["first", "second"]);
        let mut views = vec![after.clone(); 3];
        if local { views.insert(0, before.clone()); }
        let peer = Peer::with_views(Duration::ZERO, false, false, false, false, false, views).await;
        let (mut actor, _) = peer.actor(1, false).await;
        actor.set_view(&before);
        let event = json!({"payload":{"type":"session_event","payload":{
            "session_id":"session:test","event":{"type":"block_closed"}}}});
        if local {
            actor.command(json!({"type":"close_pane","session":"session:test","id":"block:test"})).await.unwrap();
        } else {
            actor.event(event.clone()).await.unwrap();
        }
        assert_eq!(actor.selected_block, "second");
        actor.event(event).await.unwrap();
        assert_eq!(actor.selected_block, "second");
        assert_eq!(actor.recent_close.is_some(), local);
        assert!(actor.controlled && actor.error.is_empty() && !actor.restoring_stream());
        assert_eq!(peer.methods.lock().unwrap().iter().filter(|m| *m == "data.connect").count(), 2);
    }
}

#[tokio::test]
async fn missing_terminal_during_resize_leaves_an_empty_session_connected() {
    let peer = Peer::with_views(Duration::ZERO, false, false, false, false, false,
        vec![json!({"windows":[]})]).await;
    let (mut actor, shared) = peer.actor(1, false).await;
    actor.set_view(&terminal_view(&["block:test"]));
    *peer.missing_method.lock().unwrap() = Some("com.superlogical.terminal.resize");
    actor.execute_command(json!({"type":"resize","columns":90,"rows":30})).await;
    assert_eq!(actor.selected_session, "session:test");
    assert!(actor.selected_block.is_empty() && actor.data.is_none() && !actor.controlled);
    assert!(actor.control.is_some() && actor.retry.is_none() && actor.error.is_empty());
    assert!(shared.lock().unwrap().frame.is_none());
}

#[tokio::test]
async fn close_during_ticket_replacement_keeps_the_session_connected() {
    let peer = Peer::with_views(Duration::ZERO, false, false, false, false, false,
        vec![json!({"windows":[]})]).await;
    let (mut actor, shared) = peer.actor(1, false).await;
    actor.set_view(&terminal_view(&["block:test"]));
    peer.reject_resume.store(true, Ordering::SeqCst);
    *peer.missing_method.lock().unwrap() = Some("data.connect");
    let (tx, rx) = mpsc::channel(16);
    let state = || serde_json::from_str::<Value>(&shared.lock().unwrap().json).unwrap();
    tokio::join!(actor.run(rx), async {
        peer.output.send(vec![]).await.unwrap();
        until(|| state()["selectedBlock"] == "").await;
        let value = state();
        assert_eq!(value["selectedSession"], "session:test");
        assert_eq!(value["phase"], "connected");
        assert_eq!(value["connectionEpoch"], 1);
        assert_eq!(value["restoringStream"], false);
        assert_eq!(value["error"], "");
        shutdown(&tx).await;
    });
}

#[test]
fn closing_a_tab_skips_empty_tabs_and_minimized_panes() {
    let old = json!([{"id":"a","blocks":[{"id":"keep"}]},
        {"id":"b","blocks":[{"id":"first"},{"id":"closed"}]}]);
    let next = json!([old[0], {"id":"empty","blocks":[]},
        {"id":"next","blocks":[{"id":"hidden"},{"id":"visible"},{"id":"last"}],
        "layout":[{"id":"hidden","minimized":true}]}]);
    assert_eq!(neighbour_after_close(&old, "closed", &next).as_deref(), Some("visible"));
    assert_eq!(neighbour_after_close(&old, "closed", &json!([old[0]])).as_deref(), Some("keep"));
    assert_eq!(neighbour_after_close(&old, "closed", &json!([])), None);
}

#[tokio::test]
async fn disappearing_split_does_not_interrupt_the_focused_pane() {
    let peer = Peer::with_options(Duration::ZERO, false, false, false, false, true).await;
    let (mut actor, shared) = peer.actor(1, false).await;
    actor.refresh_view().await.unwrap();
    *peer.missing_method.lock().unwrap() = Some("data.connect");
    peer.mirror_gate.add_permits(1);
    let (tx, rx) = mpsc::channel(16);
    let state = || serde_json::from_str::<Value>(&shared.lock().unwrap().json).unwrap();
    tokio::join!(actor.run(rx), async {
        tx.send(json!({"type":"mirror","session":"session:test","window":"window:test",
            "panes":[{"block":"block:mirror","columns":40,"rows":20}]})).await.unwrap();
        until(|| state()["windows"][0]["blocks"].as_array().unwrap().len() == 1).await;
        let value = state();
        assert_eq!(value["selectedBlock"], "block:test");
        assert_eq!(value["controlled"], true);
        assert_eq!(value["connectionEpoch"], 1);
        assert_eq!(value["mirrorWaiting"], json!([]));
        assert_eq!(value["error"], "");
        input(&tx, "still here").await;
        until(|| !peer.writes.lock().unwrap().is_empty()).await;
        shutdown(&tx).await;
    });
}

#[tokio::test]
async fn session_ending_during_refresh_or_departure_keeps_the_connection() {
    for leaving in [false, true] {
        let peer = Peer::new(Duration::ZERO, false, false).await;
        let (mut actor, _) = peer.actor(1, false).await;
        if leaving {
            *peer.missing_method.lock().unwrap() = Some("session.detach");
            actor.execute_command(json!({"type":"session","id":"next","navigationId":1})).await;
            assert_eq!(actor.selected_session, "next");
        } else {
            *peer.missing_method.lock().unwrap() = Some("session.view");
            actor.execute_command(json!({"type":"refresh"})).await;
            assert_eq!(actor.stale_session, "session:test");
            assert!(actor.selected_session.is_empty());
        }
        assert_eq!(actor.phase, "connected");
        assert!(actor.error.is_empty() && actor.retry.is_none());
    }
}

#[tokio::test]
async fn bootstrap_restores_the_saved_pane_and_falls_back_on_a_fresh_connection() {
    for unsupported in [false, true] {
        let peer = Peer::new(Duration::ZERO, false, false).await;
        let (mut actor, _) = peer.actor(1, false).await;
        actor.disconnect().await;
        actor.selected_session.clear();
        actor.selected_block.clear();
        actor.startup_target = Some(("session:test".into(), "block:test".into()));
        peer.methods.lock().unwrap().clear();
        if unsupported { *peer.missing_method.lock().unwrap() = Some("session.bootstrap"); }
        let control = Control::connect_workspace(peer.endpoint.clone(), None).await.unwrap();
        actor.connected(control).await.unwrap();
        let methods = peer.methods.lock().unwrap();
        assert_eq!(methods[0], "session.bootstrap");
        assert_eq!(methods.iter().any(|m| m == "session.attach_all"), unsupported);
        assert!(!methods.iter().any(|m| matches!(m.as_str(), "session.attach" | "data.connect")));
        if unsupported {
            assert!(actor.bootstrap_disabled);
        } else {
            assert_eq!(actor.view_revision, Some(5));
            assert_eq!(actor.selected_block, "block:test");
            assert!(actor.data.is_some());
        }
    }
}

#[tokio::test]
async fn view_revisions_coalesce_and_geometry_does_not_rescan_activity() {
    let mut view = terminal_view(&["block:test"]);
    view["revision"] = json!(9);
    let peer = Peer::with_views(Duration::ZERO, false, false, false, false, false, vec![view.clone()]).await;
    let (mut actor, _) = peer.actor(1, false).await;
    view["revision"] = json!(5);
    actor.set_view(&view);
    let event = |revision| json!({"payload":{"type":"session_event","payload":{
        "session_id":"session:test","event":{"type":"session_view_changed","payload":{"revision":revision}}}}});
    for revision in [5, 3] { actor.event(event(revision)).await.unwrap(); }
    assert!(actor.view_due.is_none());
    for revision in [7, 6, 9] { actor.event(event(revision)).await.unwrap(); }
    assert!(actor.view_due.is_some());
    actor.refresh_close_view(None).await.unwrap();
    actor.event(event(8)).await.unwrap();
    assert!(actor.view_due.is_none() && !actor.activity_full && actor.activity_views.is_empty());
    assert_eq!(peer.methods.lock().unwrap().iter().filter(|m| *m == "session.view").count(), 1);
}

#[tokio::test]
async fn status_events_update_activity_and_programs_without_reads_and_survive_late_snapshots() {
    let peer = Peer::new(Duration::ZERO, false, false).await;
    let (mut actor, _) = peer.actor(1, false).await;
    actor.windows = json!([{"id":"w","blocks":[{"id":"block:test"}]}]);
    let pane = |sid| json!({"session":{"session_id":sid},"window":{"window_id":"w"},"block":{"block_id":"block:test"}});
    actor.activity_panes = json!([pane("session:test"),pane("other")]);
    let owner = json!({"pid":4,"name":"node"});
    let snapshot = json!({"process":{"foreground":owner},"status":{"records":[]},
        "title":{"owner":owner,"title":"Live task"}});
    let batch = || PaneMetadata { value:json!({"snapshots":{"block:test":snapshot},"working":[]}), directories:vec![] };
    actor.apply_program_details(batch());
    actor.metadata.entry(crate::activity::pane_key("other","block:test")).or_default().merge(&snapshot,0);
    let event = |sid, name, payload: Value| json!({"payload":{"type":"session_event","payload":{
        "session_id":sid,"event":{"type":"block_event","payload":{"block_id":"block:test",
            "creator_name":"com.superlogical.terminal","name":name,"payload":payload}}}}});
    let report = |state| json!({"id":"","record":{"owner":owner,"app":"codex","state":state}});
    actor.event(event("session:test","program_status_changed",report("working"))).await.unwrap();
    assert_eq!(actor.working, json!(["block:test"]));
    assert_eq!(actor.programs["block:test"][0], "codex");
    assert_eq!(actor.activity[0]["title"], "Live task");
    actor.event(event("other","program_status_changed",report("done"))).await.unwrap();
    actor.event(event("session:test","program_status_changed",json!({"id":"sub","record":{
        "id":"sub","state":"blocked","title":"Permission","owner":owner}}))).await.unwrap();
    actor.apply_program_details(batch());
    assert_eq!(actor.attention_count, 2);
    assert_eq!(actor.activity.as_array().unwrap().len(), 3);
    actor.event(event("session:test","program_status_removed",json!({"ids":["","sub"]}))).await.unwrap();
    actor.apply_program_details(batch());
    assert_eq!(actor.working, json!([]));
    assert_eq!(actor.programs["block:test"], json!(["node"]));
    assert_eq!(actor.attention_count, 1);
    assert_eq!(actor.activity[0]["session"], "other");
    assert!(actor.activity_pending.is_empty() && actor.program_pending.is_empty() && !actor.activity_full);
    actor.event(event("other","program_status_changed",json!({}))).await.unwrap();
    assert_eq!(actor.activity_pending, BTreeSet::from([crate::activity::pane_key("other","block:test")]));
    assert!(actor.program_pending.is_empty());
}

#[tokio::test]
async fn transfers_follow_only_the_active_tab_and_reopen_its_stream_in_the_destination() {
    for active in [true, false] {
        let peer = Peer::new(Duration::ZERO, false, false).await;
        let (mut actor, _) = peer.actor(1, false).await;
        actor.sessions = json!([{"session_id":"session:test"},{"session_id":"to"}]);
        actor.windows = json!([
            {"id":"window:test","blocks":[{"id":"block:test"}]},
            {"id":"background","blocks":[{"id":"block:other"}]}
        ]);
        let id = if active { "window:test" } else { "background" };
        let mut request = json!({"type":"transfer_tab","id":id,"session":"session:test",
            "destination":"to","connectionEpoch":1});
        if active {
            request["block"] = json!("block:test");
            request["navigationId"] = json!(3);
        } else {
            request["before"] = json!("destination-tab");
        }
        assert!(actor.command(request.clone()).await.is_err(), "old server");
        actor.control = Some(Control::connect_workspace(peer.endpoint.clone(), None).await.unwrap());
        for (field, stale) in [("connectionEpoch",json!(0)), ("destination",json!("session:test")),
            ("destination",json!("gone")), ("id",json!("gone")), ("session",json!("other"))] {
            let mut invalid = request.clone();
            invalid[field] = stale;
            assert!(actor.command(invalid).await.is_err());
        }
        assert!(peer.transfers.lock().unwrap().is_empty());
        actor.command(request).await.unwrap();
        assert!(!actor.creating && actor.data.is_some());
        assert_eq!(actor.selected_block, "block:test");
        assert_eq!(actor.selected_session, if active { "to" } else { "session:test" });
        let calls = peer.transfers.lock().unwrap();
        assert_eq!(calls.len(), if active { 2 } else { 1 });
        assert_eq!(calls[0]["method"], "session.transfer_window");
        let mut expected = json!({"session_id":"session:test","window_id":id,
            "to_session_id":"to","focus":active});
        if !active { expected["before_window_id"] = json!("destination-tab"); }
        assert_eq!(calls[0]["payload"], expected);
        if active {
            assert_eq!(actor.navigation_id, 3);
            assert_eq!(calls[1]["method"], "data.connect");
            assert_eq!(calls[1]["payload"]["session_id"], "to");
            assert_eq!(calls[1]["payload"]["block_id"], "block:test");
        }
    }
}

#[tokio::test]
async fn rejected_transfer_keeps_the_source_stream_and_does_not_retry() {
    let peer = Peer::new(Duration::ZERO, false, false).await;
    let (mut actor, _) = peer.actor(1, false).await;
    actor.control = Some(Control::connect_workspace(peer.endpoint.clone(), None).await.unwrap());
    actor.sessions = json!([{"session_id":"session:test"},{"session_id":"to"}]);
    actor.windows = json!([{"id":"w","blocks":[{"id":"block:test"}]}]);
    *peer.missing_method.lock().unwrap() = Some("session.transfer_window");
    actor.execute_command(json!({"type":"transfer_tab","id":"w","session":"session:test",
        "destination":"to","connectionEpoch":1,"block":"block:test","navigationId":4})).await;
    assert_eq!(actor.selected_session, "session:test");
    assert_eq!(actor.selected_block, "block:test");
    assert!(actor.data.is_some() && actor.controlled && !actor.creating);
    assert_eq!(actor.navigation_id, 4);
    assert!(actor.error.contains("Destination is full"));
    assert_eq!(peer.transfers.lock().unwrap().len(), 1);
}

#[tokio::test]
async fn ports_watch_reads_once_and_tolerates_missing_methods() {
    for missing in [false, true] {
        let peer = Peer::new(Duration::ZERO, false, false).await;
        let (mut actor, shared) = peer.actor(1, false).await;
        actor.controlled = false;
        let method = "com.superlogical.terminal.ports";
        if missing { *peer.missing_method.lock().unwrap() = Some(method); }
        let mut command = json!({"type":"ports","watch":true});
        actor.input_target().bind(&mut command);
        let (tx, rx) = mpsc::channel(4);
        tokio::join!(actor.run(rx), async {
            let state = || serde_json::from_str::<Value>(&shared.lock().unwrap().json).unwrap();
            tx.send(command.clone()).await.unwrap();
            until(|| state()["ports"].is_object()).await;
            if missing {
                assert_eq!(state()["ports"]["state"], "unavailable");
                assert_eq!(state()["phase"], "connected");
            } else {
                assert_eq!(state()["ports"]["items"][0]["port"], 5173);
            }
            command["watch"] = json!(false);
            tx.send(command).await.unwrap();
            until(|| state()["ports"].is_null()).await;
            assert_eq!(peer.methods.lock().unwrap().iter().filter(|m| *m == method).count(), 1);
            drop(tx);
        });
    }
}

#[tokio::test]
async fn ports_events_replace_the_list_only_for_the_watched_pane_and_beat_late_replies() {
    let peer = Peer::new(Duration::ZERO, false, false).await;
    let (mut actor, shared) = peer.actor(1, false).await;
    let target = actor.input_target();
    let mut command = json!({"type":"ports","watch":true});
    target.bind(&mut command);
    actor.command(command).await.unwrap();
    let event = |sid, block, ports: Value| json!({"payload":{"type":"session_event","payload":{
        "session_id":sid,"event":{"type":"block_event","payload":{"block_id":block,
            "creator_name":"com.superlogical.terminal","name":"ports_changed",
            "payload":{"status":"ok","ports":ports}}}}}});
    actor.event(event("other", "block:test", json!([]))).await.unwrap();
    actor.event(event("session:test", "other", json!([]))).await.unwrap();
    assert!(actor.ports.as_ref().unwrap().status.is_null());
    actor.event(event("session:test", "block:test", json!([
        {"protocol":"tcp","address":"::1","port":8000}
    ]))).await.unwrap();
    actor.control.as_mut().unwrap().next_message().await.unwrap();
    let late = PaneWatch::initial(&mut actor.ports).await;
    assert!(!actor.ports.as_mut().unwrap().finish(&target, late, crate::ports::snapshot));
    let state = || serde_json::from_str::<Value>(&shared.lock().unwrap().json).unwrap();
    assert_eq!(state()["ports"]["items"][0]["port"], 8000);
    actor.event(event("session:test", "block:test", json!([]))).await.unwrap();
    assert_eq!(state()["ports"]["items"], json!([]));
    actor.navigation_id += 1;
    actor.publish();
    assert!(state()["ports"].is_null());
}

#[tokio::test]
async fn unavailable_and_unknown_panes_stay_in_place_without_claims_and_recover_in_place() {
    let peer = Peer::new(Duration::ZERO, false, false).await;
    let (mut actor, _) = peer.actor(1, false).await;
    let mut view = json!({"windows":[{"window_id":"w","layers":[{"kind":"tiled","blocks":[
        {"block_id":"block:test","creator_name":"example.tools","ui":["terminal"],
            "availability":{"state":"unavailable","reason":"plugin_crashed","message":"Relaunching"}},
        {"block_id":"unknown","creator_name":"future","ui":["video"]},
        {"block_id":"helper","creator_name":"other","placement":"detached"}
    ]}]}]});
    actor.set_view(&view);
    assert_eq!(actor.windows[0]["blocks"].as_array().unwrap().len(), 2);
    assert_eq!(actor.selected_block, "block:test");
    assert!(actor.screen.is_none() && actor.data.is_none() && actor.replica.is_none());
    assert!(!actor.controlled && !actor.restoring_stream());
    assert!(actor.take_selected().await.is_err());
    assert!(catalog_preview_batches(&json!([{"session":"session:test","block":"unknown"}]),
        &Value::Null, &actor.selected_session, &actor.windows).is_empty());
    view["windows"][0]["layers"][0]["blocks"][0]["availability"] = Value::Null;
    actor.reconcile_view(Some(view), None).await.unwrap();
    assert!(actor.data.is_some() && actor.replica.is_some());
    assert_eq!(actor.selected_block, "block:test");
    assert!(!actor.controlled);
    assert!(!peer.methods.lock().unwrap().iter().any(|m| m == "session.own_block"));
}

#[tokio::test]
async fn a_new_non_terminal_pane_invalidates_tab_close_confirmation() {
    let mut view = terminal_view(&["block:test"]);
    view["windows"][0]["layers"][0]["blocks"].as_array_mut().unwrap()
        .push(json!({"block_id":"new","creator_name":"example.video","ui":["video"]}));
    let peer = Peer::with_views(Duration::ZERO,false,false,false,false,false,vec![view]).await;
    let (mut actor, _) = peer.actor(1, false).await;
    let error = actor.command(json!({"type":"close_tab","session":"session:test","id":"w",
        "blocks":["block:test"]})).await.unwrap_err();
    assert!(error.to_string().contains("tab changed"));
    assert!(!peer.methods.lock().unwrap().iter().any(|m| m == "session.close_window"));
}
