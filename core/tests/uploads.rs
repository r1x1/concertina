//! Loopback uploads: real WebSocket control/data framing, no production hosts.
use concertina_core::{
    files::LocalFile,
    transport::{CONTROL, Endpoint},
    upload::{self, BYTES, Phase, Request},
};
use futures_util::{SinkExt, StreamExt};
use serde_json::{Value, json};
use std::{
    sync::{
        Arc, Mutex,
        atomic::{AtomicU64, Ordering},
    },
    time::Duration,
};
use tokio::sync::oneshot;
use tokio_tungstenite::{
    WebSocketStream, accept_hdr_async,
    tungstenite::{
        Message,
        handshake::server::{Request as Upgrade, Response},
        protocol::{CloseFrame, frame::coding::CloseCode},
    },
};
type Ws = WebSocketStream<tokio::net::TcpStream>;
#[allow(
    clippy::result_large_err,
    reason = "Tungstenite specifies the handshake callback error type"
)]
async fn accept(listener: &tokio::net::TcpListener, protocol: &str) -> Ws {
    let (tcp, _) = listener.accept().await.unwrap();
    let protocol = protocol.to_string();
    accept_hdr_async(tcp, move |request: &Upgrade, mut response: Response| {
        assert_eq!(request.headers()["Sec-WebSocket-Protocol"], protocol);
        response
            .headers_mut()
            .insert("Sec-WebSocket-Protocol", protocol.parse().unwrap());
        Ok(response)
    })
    .await
    .unwrap()
}
async fn request(ws: &mut Ws) -> Value {
    serde_json::from_str(ws.next().await.unwrap().unwrap().to_text().unwrap()).unwrap()
}
async fn reply(ws: &mut Ws, r: &Value, payload: Value) {
    ws.send(Message::Text(
        json!({"type":"response","id":r["id"],"payload":payload})
            .to_string()
            .into(),
    ))
    .await
    .unwrap();
}
async fn run(mode: &'static str) -> (Phase, String, Vec<(Phase, u64, u64)>) {
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let endpoint = Endpoint::new(
        &format!("http://{}", listener.local_addr().unwrap()),
        Duration::from_secs(2),
    )
    .unwrap();
    static ID: AtomicU64 = AtomicU64::new(1);
    let path = std::env::temp_dir().join(format!(
        "concertina-upload-test-{}-{}",
        std::process::id(),
        ID.fetch_add(1, Ordering::Relaxed)
    ));
    let bytes = if mode == "slow" { 1536 * 1024 } else { 70000 };
    let expected = (0..bytes).map(|i| (i % 251) as u8).collect::<Vec<_>>();
    let size = if mode == "too_large" {
        // A sparse fixture exercises a 64-bit reservation without sending its contents.
        let size = 5_u64 * 1024 * 1024 * 1024;
        std::fs::File::create(&path).unwrap().set_len(size).unwrap();
        size
    } else {
        std::fs::write(&path, &expected).unwrap();
        expected.len() as u64
    };
    let (cancel_tx, cancel_rx) = oneshot::channel();
    let (started_tx, started_rx) = oneshot::channel();
    let received_count = Arc::new(AtomicU64::new(0));
    let server_received = received_count.clone();
    let server = tokio::spawn(async move {
        let mut control = accept(&listener, CONTROL).await;
        let hello = request(&mut control).await;
        assert_eq!(hello["api_revision"], 11);
        assert_eq!(hello["api_min_revision"], 7);
        control.send(Message::Text(json!({"type":"welcome","protocol":CONTROL,"api_revision":if mode=="old" {8}else{11},"limits":{"max_message_bytes":65536}}).to_string().into())).await.unwrap();
        if mode == "old" {
            return;
        }
        let attach = request(&mut control).await;
        assert_eq!(attach["method"], "session.attach");
        assert_eq!(attach["payload"]["session_id"], "session:original");
        reply(&mut control, &attach, json!({"view":{}})).await;
        let mut started_tx = Some(started_tx);
        for file in 0..if mode == "batch" { 2 } else { 1 } {
            let begin = request(&mut control).await;
            if mode == "batch" {
                assert_eq!(begin["payload"]["args"]["name"], format!("batch-{file}"));
            }
            assert_eq!(begin["method"], "com.superlogical.terminal.upload_begin");
            assert_eq!(begin["payload"]["block_id"], "block:original");
            assert_eq!(begin["payload"]["args"]["size"], size);
            if matches!(mode, "method_not_found" | "revision_too_low" | "too_large") {
                control.send(Message::Text(json!({"type":"response","id":begin["id"],"error":{"code":mode,"message":"fixture rejection"}}).to_string().into())).await.unwrap();
                return;
            }
            // The upload must start the upgrade before the server releases its ticket.
            if mode == "require_ticket" {
                let (early, _) = listener.accept().await.unwrap();
                #[allow(clippy::result_large_err, reason = "Tungstenite handshake callback")]
                let reject = |_: &Upgrade, _: Response| {
                    Err(tokio_tungstenite::tungstenite::http::Response::builder()
                        .status(425).body(Some("Ticket pending".to_owned())).unwrap())
                };
                assert!(accept_hdr_async(early, reject).await.is_err());
            }
            let early=if mode=="overlap" {
                Some(tokio::time::timeout(Duration::from_secs(1),accept(&listener,BYTES)).await.unwrap())
            } else {None};
            let (ticket, expected_hello) = if file == 0 {
                ("MDEyMzQ1Njc4OWFiY2RlZg", b"\x010123456789abcdef")
            } else {
                ("ZmVkY2JhOTg3NjU0MzIxMA", b"\x01fedcba9876543210")
            };
            reply(
                &mut control,
                &begin,
                json!({"ticket":ticket,"expires_in_ms":60000}),
            )
            .await;
            let mut stream = match early {Some(ws)=>ws,None=>accept(&listener,BYTES).await};
            let hello = stream.next().await.unwrap().unwrap();
            assert_eq!(hello, Message::binary(expected_hello.as_slice()));
            if mode == "cancel" {
                let _ = started_tx.take().unwrap().send(());
                let close = stream.next().await.unwrap().unwrap();
                assert!(matches!(close,Message::Close(Some(c)) if c.code==CloseCode::Normal));
                return;
            }
            let mut welcome = vec![0; 32];
            welcome[0] = 0x81;
            welcome[24] = 1;
            stream.send(Message::Binary(welcome.into())).await.unwrap();
            let mut received = Vec::new();
            loop {
                let message = stream.next().await.unwrap().unwrap();
                match message {
                    Message::Ping(_) => {
                        stream.flush().await.unwrap();
                    }
                    Message::Binary(bytes) => {
                        if bytes.is_empty() {
                            break;
                        }
                        assert!(bytes.len() <= 16384);
                        received.extend_from_slice(&bytes);
                        server_received.store(received.len() as u64, Ordering::SeqCst);
                        if mode == "slow" {
                            tokio::time::sleep(Duration::from_millis(15)).await;
                        }
                    }
                    other => panic!("Unexpected upload message: {other:?}"),
                }
            }
            assert_eq!(received, expected);
            if mode == "lost" {
                return;
            }
            let code = if mode == "rejected" {
                CloseCode::Library(4006)
            } else {
                CloseCode::Normal
            };
            stream
                .send(Message::Close(Some(CloseFrame {
                    code,
                    reason: "".into(),
                })))
                .await
                .unwrap();
        }
    });
    let events = Arc::new(Mutex::new(Vec::new()));
    let observed = events.clone();
    let cancellation = tokio::spawn(async move {
        if mode == "cancel" {
            started_rx.await.unwrap();
            cancel_tx.send(()).unwrap();
        } else {
            std::future::pending::<()>().await;
        }
    });
    let mut session = upload::UploadSession::default();
    let request = Request {
        endpoint: endpoint.clone(),
        session: "session:original",
        block: "block:original",
        route: "",
        file: if mode == "document" {
            use std::io::{Seek, SeekFrom};
            let mut file = std::fs::File::open(&path).unwrap();
            file.seek(SeekFrom::End(0)).unwrap();
            LocalFile::Document(file)
        } else {
            LocalFile::Staged(path.clone())
        },
        name: if mode == "batch" {
            "batch-0"
        } else {
            "image.png"
        },
        reference: "upload:00000000-0000-4000-8000-000000000001",
    };
    let progress = move |p, s, t| {
        if p == Phase::Sending {
            assert!(
                s <= received_count.load(Ordering::SeqCst),
                "Progress cannot precede remote receipt"
            );
        }
        observed.lock().unwrap().push((p, s, t));
    };
    let result = if mode == "batch" {
        let second = Request {
            endpoint: request.endpoint.clone(),
            file: LocalFile::Staged(path.clone()),
            name: "batch-1",
            reference: "upload:00000000-0000-4000-8000-000000000002",
            ..request
        };
        let first = upload::upload_in_session(&mut session, request, cancel_rx, &progress).await;
        assert_eq!(first.0, Phase::Done, "{}", first.1);
        let (_tx, rx) = oneshot::channel();
        upload::upload_in_session(&mut session, second, rx, &progress).await
    } else {
        upload::upload(request, cancel_rx, progress).await
    };
    session.close().await;
    server.await.unwrap();
    cancellation.abort();
    std::fs::remove_file(path).unwrap();
    let events = events.lock().unwrap().clone();
    (result.0, result.1, events)
}
#[tokio::test]
async fn streams_chunks_half_closes_and_waits_for_server_confirmation() {
    let (phase, error, events) = run("ok").await;
    assert_eq!(phase, Phase::Done, "{error}");
    assert!(events.iter().any(|e| e.0 == Phase::Finishing));
    assert_eq!(events.last(), Some(&(Phase::Done, 70000, 70000)));
}
#[tokio::test]
async fn retry_rewinds_a_previously_read_document() {
    let (phase, error, events) = run("document").await;
    assert_eq!(phase, Phase::Done, "{error}");
    assert_eq!(events.last(), Some(&(Phase::Done, 70000, 70000)));
}
#[tokio::test]
async fn a_selection_reuses_control_and_confirms_each_file_in_order() {
    let (phase, error, events) = run("batch").await;
    assert_eq!(phase, Phase::Done, "{error}");
    assert_eq!(events.iter().filter(|e| e.0 == Phase::Done).count(), 2);
}
#[tokio::test]
async fn older_servers_are_unsupported_before_reservation() {
    assert_eq!(run("old").await.0, Phase::Unsupported);
}
#[tokio::test]
async fn compatibility_errors_allow_fallback() {
    for code in ["method_not_found", "revision_too_low"] {
        assert_eq!(run(code).await.0, Phase::Unsupported, "{code}");
    }
}
#[tokio::test]
async fn sends_large_file_sizes_to_rex_and_respects_its_limit() {
    let (phase, error, _) = tokio::time::timeout(Duration::from_secs(5), run("too_large"))
        .await
        .expect("The upload must reach the server");
    assert_eq!(phase, Phase::Failed);
    assert!(error.contains("server's upload limit"), "{error}");
}
#[tokio::test]
async fn missing_or_rejected_confirmation_never_reports_success() {
    for mode in ["lost", "rejected"] {
        let (phase, _, events) = run(mode).await;
        assert_eq!(phase, Phase::Uncertain, "{mode}");
        assert_eq!(events.last(), Some(&(Phase::Finishing, 70000, 70000)), "{mode}");
        assert!(!events.iter().any(|e| e.0 == Phase::Done), "{mode}");
    }
}
#[tokio::test]
async fn cancellation_closes_stream_while_waiting_for_welcome() {
    assert_eq!(run("cancel").await.0, Phase::Canceled);
}

#[tokio::test]
async fn slow_receiver_reports_multiple_confirmed_progress_updates_before_finishing() {
    let (phase, error, events) = run("slow").await;
    assert_eq!(phase, Phase::Done, "{error}");
    let progress = events
        .iter()
        .filter(|e| e.0 == Phase::Sending && e.1 > 0 && e.1 < e.2)
        .collect::<Vec<_>>();
    assert!(
        progress.len() >= 4,
        "Expected intermediate confirmed progress: {events:?}"
    );
    assert!(progress.windows(2).all(|p| p[1].1 > p[0].1));
    let finishing = events.iter().position(|e| e.0 == Phase::Finishing).unwrap();
    assert!(
        events[..finishing]
            .iter()
            .any(|e| e.0 == Phase::Sending && e.1 == 1536 * 1024)
    );
}

#[tokio::test]
async fn upload_opens_data_socket_while_ticket_is_pending() {
    assert_eq!(run("overlap").await.0,Phase::Done);
}

#[tokio::test]
async fn premature_upgrade_retries_with_the_issued_upload_ticket() {
    let (phase, error, _) = run("require_ticket").await;
    assert_eq!(phase, Phase::Done, "{error}");
}

async fn browser_control(listener: &tokio::net::TcpListener) -> Ws {
    let mut control = accept(listener, CONTROL).await;
    let hello = request(&mut control).await;
    control
        .send(Message::Text(
            json!({"type":"welcome","protocol":CONTROL,"api_revision":hello["api_revision"],
        "limits":{"max_message_bytes":65536}})
            .to_string()
            .into(),
        ))
        .await
        .unwrap();
    let attach = request(&mut control).await;
    assert_eq!(attach["method"], "session.attach");
    reply(&mut control, &attach, json!({})).await;
    control
}

#[tokio::test]
async fn files_list_the_original_pane_with_a_prefix() {
    use concertina_core::{control::Control, files};
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let endpoint = Endpoint::new(
        &format!("http://{}", listener.local_addr().unwrap()),
        Duration::from_secs(2),
    )
    .unwrap();
    let server = tokio::spawn(async move {
        let mut control = browser_control(&listener).await;
        let list = request(&mut control).await;
        assert_eq!(list["method"], "com.superlogical.terminal.list_dir");
        assert_eq!(
            list["payload"],
            json!({"session_id":"s","block_id":"pane",
            "args":{"path":"","files":true,"prefix":"foo"}})
        );
        reply(&mut control, &list, json!({"status":"ok","path":"/work"})).await;
    });
    let mut client = Control::connect_workspace(endpoint, None).await.unwrap();
    client.attach("s").await.unwrap();
    assert_eq!(
        files::list_dir(&mut client, "s", "pane", "", "foo")
            .await
            .unwrap()["path"],
        "/work"
    );
    server.await.unwrap();
}

#[tokio::test]
async fn files_use_detached_blocks_and_close_them_even_on_failure_or_cancel() {
    use concertina_core::files::{Archive, Transfer};
    for mode in ["download", "upload", "mismatch", "cancel", "glob", "wrong-route"] {
        let route = if matches!(mode, "download" | "wrong-route") { "host:build" } else { "" };
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let endpoint = Endpoint::new(
            &format!("http://{}", listener.local_addr().unwrap()),
            Duration::from_secs(2),
        )
        .unwrap();
        let (tx, rx) = oneshot::channel();
        let server = tokio::spawn(async move {
            let mut control = browser_control(&listener).await;
            for id in ["pane", "fs"] {
                let describe = request(&mut control).await;
                assert_eq!(describe["method"], "session.describe_block");
                assert_eq!(describe["payload"]["block_id"], id);
                let host = if mode == "mismatch" && id == "fs" {
                    "other"
                } else {
                    "local"
                };
                let actual = if mode == "wrong-route" && id == "fs" { "host:other" } else { route };
                reply(&mut control, &describe, json!({"block":{"host_id":host,"host":actual}})).await;
                if id == "pane" {
                    let create = request(&mut control).await;
                    assert_eq!(create["method"], "session.new_block");
                    assert_eq!(create["payload"]["flavor"], "com.superlogical.fs.fs");
                    assert_eq!(create["payload"]["host"].as_str(), (!route.is_empty()).then_some(route));
                    if mode == "cancel" {
                        tx.send(()).unwrap();
                        reply(&mut control, &create, json!({"block_id":"fs"})).await;
                        break;
                    }
                    reply(&mut control, &create, json!({"block_id":"fs"})).await;
                }
            }
            if matches!(mode, "download" | "upload") {
                let begin = request(&mut control).await;
                assert_eq!(begin["payload"]["block_id"], "fs");
                assert_eq!(begin["method"], format!("com.superlogical.fs.{mode}_begin"));
                if mode == "download" {
                    assert_eq!(
                        begin["payload"]["args"],
                        json!({"ref":"ref","paths":["/dir","/file"],"recursive":true})
                    );
                } else {
                    assert_eq!(
                        begin["payload"]["args"],
                        json!({"ref":"ref","path":"/dir/","roots":1,"entries":3,"size":2})
                    );
                }
                reply(
                    &mut control,
                    &begin,
                    json!({"ticket":if route.is_empty() { "MDEyMzQ1Njc4OWFiY2RlZg" } else { "remote-only" },
                        "roots":2,"entries":3,"size":2}),
                )
                .await;
                if !route.is_empty() {
                    let proxy = request(&mut control).await;
                    assert_eq!(proxy["method"], "data.connect");
                    assert_eq!(proxy["payload"], json!({"session_id":"s","block_id":"fs",
                        "data_ref_id":"ref","subprotocol":BYTES}));
                    reply(&mut control, &proxy, json!({"ticket":"MDEyMzQ1Njc4OWFiY2RlZg"})).await;
                }
                let mut stream = accept(&listener, BYTES).await;
                assert_eq!(
                    stream.next().await.unwrap().unwrap(),
                    Message::binary(b"\x010123456789abcdef".as_slice())
                );
                let mut welcome = vec![0; 32];
                welcome[0] = 0x81;
                welcome[24] = 1;
                stream.send(Message::binary(welcome)).await.unwrap();
                if mode == "upload" {
                    // Rex filesystem uploads half-close their unused output before the first pong.
                    stream.send(Message::binary("")).await.unwrap();
                }
                if mode == "download" {
                    stream.send(Message::binary("archive")).await.unwrap();
                    stream.send(Message::binary("")).await.unwrap();
                } else {
                    assert_eq!(
                        stream.next().await.unwrap().unwrap(),
                        Message::binary("archive")
                    );
                    assert!(matches!(
                        stream.next().await.unwrap().unwrap(),
                        Message::Ping(_)
                    ));
                    stream.flush().await.unwrap();
                    assert_eq!(stream.next().await.unwrap().unwrap(), Message::binary(""));
                }
                stream
                    .close(Some(CloseFrame {
                        code: CloseCode::Normal,
                        reason: "".into(),
                    }))
                    .await
                    .unwrap();
            }
            let close = request(&mut control).await;
            assert_eq!(close["method"], "block.close");
            assert_eq!(close["payload"], json!({"session_id":"s","block_id":"fs"}));
            reply(&mut control, &close, json!({})).await;
        });
        let path = std::env::temp_dir().join(format!("concertina-files-{}", std::process::id()));
        std::fs::write(&path, if mode == "upload" { "archive" } else { "" }).unwrap();
        let archive = if mode == "upload" {
            Archive::Upload {
                directory: "/dir/".into(),
                roots: 1,
                entries: 3,
                size: 2,
            }
        } else {
            Archive::Download {
                paths: vec![
                    "/dir".into(),
                    if mode == "glob" { "/f*" } else { "/file" }.into(),
                ],
                max_bytes: 100,
            }
        };
        let transfer = Transfer {
            endpoint,
            session: "s",
            pane: "pane",
            route,
            reference: "ref",
            staged: &path,
            archive,
        };
        let (phase, error) = transfer.run(rx, |_, _, _| {}).await;
        server.await.unwrap();
        assert_eq!(
            phase,
            match mode {
                "cancel" => Phase::Canceled,
                "mismatch" | "glob" | "wrong-route" => Phase::Failed,
                _ => Phase::Done,
            },
            "{mode}: {error}"
        );
        if mode == "download" {
            assert_eq!(std::fs::read(&path).unwrap(), b"archive");
        }
        std::fs::remove_file(path).unwrap();
    }
}
