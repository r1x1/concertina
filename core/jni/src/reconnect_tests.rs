//! Session shutdown races over a loopback control connection.
use super::*;
use futures_util::{SinkExt, StreamExt};
use tokio_tungstenite::{
    accept_hdr_async,
    tungstenite::{
        Message,
        handshake::server::{Request, Response},
    },
};

const LIVE: &str = "session:live";
const DEAD: &str = "session:gone";

/// Drive one reconnect handshake. `attach` decides whether the viewed session is
/// still there, gone, or unreachable for a reason that must stay retryable.
async fn reconnect(
    attach: Option<(&str, u16)>,
    live_event: Option<&str>,
) -> (Actor, Arc<Mutex<Shared>>) {
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let endpoint = Endpoint::new(
        &format!("http://{}", listener.local_addr().unwrap()),
        Duration::from_secs(3),
    )
    .unwrap();
    let attach = attach.map(|(code, status)| (code.to_owned(), status));
    let peer = tokio::spawn(async move {
        let (socket, _) = listener.accept().await.unwrap();
        #[allow(
            clippy::result_large_err,
            reason = "Tungstenite specifies the handshake callback error type"
        )]
        let mut ws = accept_hdr_async(socket, |request: &Request, mut response: Response| {
            response.headers_mut().insert(
                "Sec-WebSocket-Protocol",
                request.headers()["Sec-WebSocket-Protocol"].clone(),
            );
            Ok(response)
        })
        .await
        .unwrap();
        ws.next().await.unwrap().unwrap();
        ws.send(Message::Text(
            json!({"type":"welcome","protocol":"rex.control.v1","api_revision":7,
                "limits":{"max_message_bytes":1_048_576},"client":{"id":"client:test","resumed":false}})
            .to_string()
            .into(),
        ))
        .await
        .unwrap();
        while let Some(Ok(message)) = ws.next().await {
            if message.is_close() {
                break;
            }
            if !message.is_text() {
                continue;
            }
            let request: Value = serde_json::from_str(message.to_text().unwrap()).unwrap();
            let method = request["method"].as_str().unwrap().to_owned();
            let mut response = json!({"type":"response","id":request["id"],"payload":{}});
            match method.as_str() {
                "session.attach_all" | "session.list" => {
                    response["payload"] = json!({"sessions":[{"session_id":LIVE,"label":"Live"}]})
                }
                "server.whoami" => response["payload"] = json!({"principal":{"display":"tester"}}),
                "server.version" => response["payload"] = json!({"rex_version":"0.1.0-preview.24"}),
                "session.attach" => match &attach {
                    None => {
                        response["payload"] = json!({"view":{"windows":[{"window_id":"w","layers":[{"kind":"tiled","blocks":[]}]}]}})
                    }
                    Some((code, status)) => {
                        response["error"] = json!({"code":code,"message":"fixture","status":status})
                    }
                },
                "session.view" => {
                    response["error"] =
                        json!({"code":"session_not_found","message":"gone","status":404});
                }
                other => panic!("unexpected control call: {other}"),
            }
            ws.send(Message::Text(response.to_string().into()))
                .await
                .unwrap();
        }
    });
    let control = Control::connect(endpoint.clone(), None, Trace::default())
        .await
        .unwrap();
    let shared = Arc::new(Mutex::new(Shared {
        revision: 0,
        json: String::new(),
        pending_previews: BTreeMap::new(),
        frame: None,
        key: String::new(),
        wire: crate::updates::WireBase::default(),
        activity: Arc::default(),
    }));
    let mut actor = Actor::new(shared.clone(), Arc::new(crate::updates::Updates::default()));
    actor.endpoint = Some(endpoint);
    actor.retries = 2;
    actor.phase = "reconnecting".into();
    actor.selected_session = DEAD.into();
    actor.selected_block = "block:b".into();
    actor.controlled = true;
    actor.windows =
        json!([{"id":"w","label":"Tab","blocks":[{"id":"block:b","label":"Terminal"}]}]);
    let result = actor.connected(control).await;
    if let Some(kind) = live_event {
        result.expect("fixture must connect before delivering a live event");
        let payload = if kind == "session_destroyed" {
            json!({"type":kind,"payload":{"session_id":DEAD}})
        } else {
            json!({"type":"session_event","payload":{"session_id":DEAD,"event":{"type":kind}}})
        };
        actor.event(json!({"payload":payload})).await.unwrap();
    } else if let Err(error) = result {
        actor.recover(error);
    }
    // The peer only exits when it sees the close frame, so end the handshake cleanly.
    if let Some(control) = actor.control.as_mut() {
        let _ = control.close().await;
    }
    let _ = tokio::time::timeout(Duration::from_secs(10), peer).await;
    (actor, shared)
}

#[test]
fn a_session_that_ended_while_away_reconnects_without_the_viewed_session() {
    let runtime = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
        .unwrap();
    let (actor, shared) = runtime.block_on(reconnect(Some(("session_not_found", 404)), None));
    // The handshake succeeded, so the client must not fall back into a reconnect loop.
    assert_eq!(actor.phase, "connected");
    assert_eq!(actor.retries, 0);
    assert!(actor.selected_session.is_empty() && actor.selected_block.is_empty());
    assert!(actor.windows.as_array().unwrap().is_empty());
    assert!(!actor.controlled);
    assert_eq!(actor.stale_session, DEAD);
    assert_eq!(actor.sessions.as_array().unwrap().len(), 1);
    let published: Value = serde_json::from_str(&shared.lock().unwrap().json).unwrap();
    assert_eq!(published["phase"], "connected");
    assert_eq!(published["selectedSession"], "");
    assert_eq!(published["staleSession"], DEAD);
    assert_eq!(published["sessions"].as_array().unwrap().len(), 1);
}

#[test]
fn an_attach_failure_that_is_not_a_missing_session_still_asks_for_a_retry() {
    let runtime = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
        .unwrap();
    let (actor, _shared) = runtime.block_on(reconnect(Some(("internal", 500)), None));
    assert_eq!(actor.phase, "reconnecting");
    assert_eq!(actor.retries, 3);
    assert!(actor.retry.is_some());
    // Preserve the target for the next handshake.
    assert_eq!(actor.selected_session, DEAD);
    assert_eq!(actor.selected_block, "block:b");
    assert!(actor.stale_session.is_empty());
}

#[test]
fn closing_the_viewed_session_preserves_control_even_when_its_view_disappears_first() {
    let runtime = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
        .unwrap();
    for event in ["block_closed", "session_destroyed"] {
        let (actor, shared) = runtime.block_on(reconnect(None, Some(event)));
        assert_eq!(actor.phase, "connected");
        assert_eq!(actor.stale_session, DEAD);
        assert!(actor.selected_session.is_empty());
        assert!(actor.retry.is_none());
        let published: Value = serde_json::from_str(&shared.lock().unwrap().json).unwrap();
        assert_eq!(published["sessions"][0]["session_id"], LIVE);
        assert_eq!(published["staleSession"], DEAD);
    }
}

#[tokio::test]
async fn startup_resume_and_validation_do_not_replace_a_pending_handshake() {
    let shared = Arc::new(Mutex::new(Shared {
        revision: 0,
        json: String::new(),
        pending_previews: BTreeMap::new(),
        frame: None,
        key: String::new(),
        wire: crate::updates::WireBase::default(),
        activity: Arc::default(),
    }));
    let mut actor = Actor::new(shared, Arc::new(crate::updates::Updates::default()));
    actor
        .command(json!({"type":"connect","server":"http://127.0.0.1:1234"}))
        .await
        .unwrap();
    actor.retry = None;
    actor.connect_task = Some(Box::pin(pending()));
    for event in [
        json!({"type":"resume"}),
        json!({"type":"network","online":true}),
    ] {
        actor.command(event).await.unwrap();
        assert_eq!(actor.phase, "connecting");
        assert!(actor.connect_task.is_some());
        assert!(actor.retry.is_none());
        assert!(!actor.can_connect());
    }
    actor
        .command(json!({"type":"network","online":true,"force":true}))
        .await
        .unwrap();
    assert!(actor.connect_task.is_none());
    assert!(actor.retry.is_some());
    actor.command(json!({"type":"pause"})).await.unwrap();
    assert!(!actor.can_connect());
    actor.command(json!({"type":"resume"})).await.unwrap();
    assert!(actor.can_connect());
    let due = actor.retry.unwrap();
    actor.command(json!({"type":"resume"})).await.unwrap();
    assert_eq!(actor.retry, Some(due));

    actor.command(json!({"type":"pause"})).await.unwrap();
    actor.command(json!({"type":"resume","online":false})).await.unwrap();
    assert!(!actor.can_connect());
    assert!(actor.retry.is_none());
    actor.command(json!({"type":"pause"})).await.unwrap();
    actor.command(json!({"type":"resume","online":true})).await.unwrap();
    assert!(actor.can_connect());
    assert!(actor.retry.is_some());
}
