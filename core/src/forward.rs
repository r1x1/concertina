//! Phone-local TCP listeners carried by owned Rex API 14 tunnel blocks.
#[cfg(test)]
mod callback_tests;
mod listeners;
pub use listeners::Lifetime;
use listeners::Listeners;

use crate::{
    control::{BLOCK_HOST_API_REVISION, Control, RpcError},
    transport::{self, Endpoint, Ws},
    upload::BYTES,
};
use anyhow::{Context, Result, bail, ensure};
use base64::{Engine, engine::general_purpose::URL_SAFE_NO_PAD};
use futures_util::{SinkExt, StreamExt, stream::FuturesUnordered};
use serde_json::{Value, json};
use std::time::Duration;
use tokio::{
    io::{AsyncReadExt, AsyncWriteExt},
    net::TcpStream,
    sync::oneshot,
    task::JoinSet,
};
use tokio_tungstenite::tungstenite::Message;

pub struct Request {
    pub endpoint: Endpoint,
    pub session: String,
    /// Session-server host record for the tunnel. The inner host is the TCP destination.
    pub route: String,
    pub host: String,
    pub port: u16,
    pub local_port: u16,
    pub id: String,
}
fn missing(error: &anyhow::Error) -> bool {
    error.downcast_ref::<RpcError>().is_some_and(|e| {
        matches!(
            e.code.as_str(),
            "not_found"
                | "session_not_found"
                | "bad_request"
                | "forbidden"
                | "unauthorized"
                | "revision_too_low"
                | "method_not_found"
                | "host_unavailable"
                | "block_unavailable"
                | "not_supported"
                | "conflict"
        )
    })
}

const DIAL: &str = "com.superlogical.tunnel.dial";
const WRONG_TUNNEL: &str = "Tunnel or host changed";
const OWNERSHIP_CHANGED: &str = "Tunnel ownership changed";

impl Request {
    fn matches(&self, block: &Value) -> bool {
        block["label"] == format!("Concertina forward {}", self.id)
            && block["placement"] == "detached"
            && block["flavor"] == DIAL
            && block["host"].as_str().unwrap_or_default() == self.route
    }

    async fn check(&self, control: &mut Control, id: &str) -> Result<Value> {
        let block = control.describe_block(&self.session, id).await?;
        ensure!(self.matches(&block), WRONG_TUNNEL);
        Ok(block)
    }

    async fn find(&self, control: &mut Control) -> Result<Option<String>> {
        let blocks = control.call("session.list_blocks", json!({"session_id":self.session})).await?;
        Ok(blocks["blocks"].as_array().into_iter().flatten()
            .find(|block| self.matches(block))
            .and_then(|block| block["block_id"].as_str()).map(str::to_owned))
    }
}

pub async fn run(
    request: Request,
    cancel: oneshot::Receiver<()>,
    status: impl Fn(Value),
) -> Result<()> {
    run_with_lifetime(request, Lifetime::Saved, cancel, status).await
}

pub async fn run_with_lifetime(
    request: Request,
    lifetime: Lifetime,
    mut cancel: oneshot::Receiver<()>,
    status: impl Fn(Value),
) -> Result<()> {
    lifetime.validate(&request)?;
    let temporary = lifetime != Lifetime::Saved;
    let bind_host = if temporary { request.host.as_str() } else { "127.0.0.1" };
    // A replacement may arrive just after its old worker was cancelled.
    // Bind atomically; never probe then relinquish a supposedly available port.
    let deadline=tokio::time::Instant::now()+Duration::from_millis(1000);
    let listener=loop {
        match Listeners::bind(bind_host, request.local_port).await {
            Ok(listener)=>break listener,
            Err(error) if !temporary && request.local_port!=0 && error.kind()==std::io::ErrorKind::AddrInUse && tokio::time::Instant::now()<deadline=> {
                tokio::select! { _=tokio::time::sleep(Duration::from_millis(50))=>(), _=&mut cancel=>return Ok(()) }
            }
            Err(error)=>return Err(anyhow::Error::new(error).context(format!("Phone port {} is unavailable",request.local_port))),
        }
    };
    let address = listener.local_addr()?.to_string();
    let mut block: Option<String> = None;
    let mut token: Option<String> = None;
    let mut owner_id: Option<String> = None;
    let key = connection_ref()?;
    let mut delay = 1;
    let mut created = false;
    let mut taken_over = false;
    let mut finished = None;
    let expiry = lifetime.expiry();
    tokio::pin!(expiry);
    loop {
        status(json!({"phase":if created {"reconnecting"} else {"connecting"},"address":address}));
        let operation =
            async {
                let mut control =
                    Control::connect_forward(request.endpoint.clone(), token.as_deref()).await?;
                ensure!(
                    control.revision() >= 14,
                    "Port forwarding requires Rex API 14 or newer"
                );
                ensure!(
                    request.route.is_empty() || control.revision() >= BLOCK_HOST_API_REVISION,
                    "Hosted forwards require Rex API 48"
                );
                token = control.token().map(str::to_owned);
                control.attach(&request.session).await?;
                if block.is_none() {
                    // Reconcile a lost creation reply before creating another block.
                    block = request.find(&mut control).await?;
                }
                if block.is_none() {
                    let mut payload = json!({
                        "session_id":request.session, "flavor":DIAL,
                        "label":format!("Concertina forward {}", request.id),
                        "options":{"host":request.host,"port":request.port,"client_address":address}
                    });
                    if !request.route.is_empty() {
                        payload["host"] = json!(request.route);
                    }
                    if control.revision() >= crate::control::IDEMPOTENT_CREATION_API_REVISION {
                        payload["idempotency_key"] = json!(key);
                    }
                    let result = control.create("session.new_block", payload).await?;
                    block = Some(
                        result["block_id"]
                            .as_str()
                            .context("Missing tunnel block")?
                            .to_owned(),
                    );
                }
                let block_id = block.as_deref().unwrap();
                let client_id=control.client_id().context("Missing tunnel client identity")?.to_owned();
                let info = request.check(&mut control, block_id).await?;
                if let Some(owner) = info["owner"].as_str().filter(|id| !id.is_empty()) {
                    ensure!(owner == client_id || owner_id.as_deref() == Some(owner), OWNERSHIP_CHANGED);
                }
                let ownership = control
                .call(
                    "session.own_block",
                    json!({"session_id":request.session,"block_ids":[block_id],"mode":"request"}),
                )
                .await?;
                ensure!(
                    ownership["blocks"]
                        .as_array()
                        .is_some_and(|blocks| blocks.iter().any(|b| b["block_id"] == block_id
                            && b["owner"].as_str() == Some(client_id.as_str()))),
                    OWNERSHIP_CHANGED
                );
                owner_id=Some(client_id);
                created = true;
                delay = 1;
                status(json!({"phase":"active","address":address,"block":block_id}));
                serve(&request, &listener, &mut control, block_id, lifetime == Lifetime::Callback).await
            };
        let result = tokio::select! {
            result = operation => result,
            _ = &mut cancel => break,
            _ = &mut expiry => { finished = Some("expired"); break }
        };
        if result.is_ok() {
            finished = Some("completed");
            break;
        }
        if let Err(error) = result {
            if temporary || missing(&error)
                || error.to_string().contains("requires Rex API 14")
                || error.to_string().contains("require Rex API 48")
                || matches!(error.to_string().as_str(), OWNERSHIP_CHANGED | WRONG_TUNNEL)
            {
                taken_over = matches!(error.to_string().as_str(), OWNERSHIP_CHANGED | WRONG_TUNNEL);
                status(json!({"phase":"failed","error":error.to_string(),"address":address}));
                break;
            }
            status(
                json!({"phase":"reconnecting","address":address,"error":"Connection lost; retrying"}),
            );
        }
        tokio::select! { _ = tokio::time::sleep(Duration::from_secs(delay)) => (), _ = &mut cancel => break }
        delay = (delay * 2).min(8);
    }
    // Release the phone port before remote cleanup, which may require a retry.
    drop(listener);
    if let Some(phase) = finished {
        status(json!({"phase":phase}));
    }
    if taken_over {return Ok(());}
    // This connection only closes the detached tunnel that this worker created.
    let cleanup = async {
        let mut control =
            Control::connect_forward(request.endpoint.clone(), token.as_deref()).await?;
        control.attach(&request.session).await?;
        if !request.route.is_empty() && control.revision() < BLOCK_HOST_API_REVISION {
            return Ok(());
        }
        if block.is_none() {
            block = request.find(&mut control).await?;
        }
        if let Some(id) = &block {
            // A stop may race the ownership event on the original control socket.
            let info = request.check(&mut control, id).await?;
            if let Some(current) = info["owner"].as_str().filter(|id| !id.is_empty())
                && owner_id.as_deref() != Some(current) && control.client_id() != Some(current) {
                return Ok(());
            }
            control
                .call(
                    "block.close",
                    json!({"session_id":request.session,"block_id":id}),
                )
                .await?;
        }
        Ok::<_, anyhow::Error>(())
    };
    let _ = tokio::time::timeout(Duration::from_secs(5), cleanup).await;
    Ok(())
}
async fn serve(
    request: &Request,
    listener: &Listeners,
    control: &mut Control,
    block: &str,
    callback: bool,
) -> Result<()> {
    // Bound aggregate socket and relay buffer use across all listeners.
    static SLOTS: tokio::sync::Semaphore = tokio::sync::Semaphore::const_new(256);
    let mut connections = JoinSet::new();
    let mut tickets = FuturesUnordered::new();
    let mut verified = tokio::time::Instant::now();
    loop {
        let active = !tickets.is_empty() || !connections.is_empty();
        let interval = Duration::from_secs(if active {10} else {60});
        let changed = control.events.drain(..).any(|message| ownership_event(&message, &request.session));
        if changed || verified.elapsed() >= interval {
            verify_owner(control, request, block).await?;
            verified = tokio::time::Instant::now();
            continue;
        }
        tokio::select! {
            accepted = async {
                let permit = SLOTS.acquire().await.expect("relay semaphore stays open");
                listener.accept().await.map(|(socket, _)| (socket, permit))
            }, if tickets.len()<8 && tickets.len()+connections.len()<32 => {
                let (socket, permit) = accepted?;
                if verified.elapsed() >= Duration::from_secs(10) {
                    verify_owner(control, request, block).await?;
                    verified = tokio::time::Instant::now();
                }
                let pending = control.start_call("data.connect", json!({"session_id":request.session,"block_id":block,
                    "data_ref_id":connection_ref()?,"subprotocol":BYTES})).await?;
                let endpoint=&request.endpoint;
                tickets.push(async move {(socket,permit,endpoint.reserve_stream(BYTES,false,pending.receive()).await)});
            }
            Some((socket,permit,result)) = tickets.next(), if !tickets.is_empty() => {
                let (ticket,upgrade) = result?;
                let endpoint = request.endpoint.clone();
                connections.spawn(async move {
                    let _permit = permit;
                    relay(endpoint, ticket, upgrade, socket, callback).await
                });
            }
            result = connections.join_next(), if !connections.is_empty() => {
                if callback && matches!(result, Some(Ok(Ok(true)))) {
                    return Ok(());
                }
            },
            message = control.pump() => message?,
            _ = tokio::time::sleep_until(verified + interval) => (),
        }
    }
}
fn ownership_event(message: &Value, session: &str) -> bool {
    let event = &message["payload"];
    event["payload"]["session_id"] == session &&
        (event["type"] == "session_destroyed" ||
        matches!(event["payload"]["event"]["type"].as_str(),Some("block_owner_changed" | "block_closed")))
}
async fn verify_owner(control: &mut Control, request: &Request, block: &str) -> Result<()> {
    // A remote tunnel reports the inter-server connection as last_owner. Only
    // the session server knows which phone or desktop owns the placed proxy.
    let info = request.check(control, block).await?;
    ensure!(control.client_id().is_some() && info["owner"].as_str() == control.client_id(), OWNERSHIP_CHANGED);
    Ok(())
}
fn connection_ref() -> Result<String> {
    let mut bytes = [0u8; 16];
    getrandom::fill(&mut bytes).map_err(|_| anyhow::anyhow!("Could not create connection ID"))?;
    const ALPHABET: &[u8] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    let mut result = String::from("conn:");
    let mut bits = 0u32;
    let mut count = 0;
    for b in bytes {
        bits = (bits << 8) | b as u32;
        count += 8;
        while count >= 5 {
            count -= 5;
            result.push(ALPHABET[((bits >> count) & 31) as usize] as char);
        }
    }
    if count > 0 {
        result.push(ALPHABET[((bits << (5 - count)) & 31) as usize] as char);
    }
    Ok(result)
}
async fn relay(endpoint: Endpoint, ticket: Value, upgrade: Result<Ws>, socket: TcpStream, callback: bool) -> Result<bool> {
    let bytes =
        URL_SAFE_NO_PAD.decode(ticket["ticket"].as_str().context("Missing tunnel ticket")?)?;
    ensure!(bytes.len() == 16, "Invalid tunnel ticket");
    let mut ws = upgrade?;
    let mut hello = vec![1];
    hello.extend(bytes);
    ws.send(Message::Binary(hello.into())).await?;
    let welcome = tokio::time::timeout(endpoint.timeout, transport::receive(&mut ws)).await??;
    ensure!(
        matches!(welcome, Message::Binary(ref b) if b.len()==32 && b[0]==0x81),
        "Tunnel handshake rejected"
    );
    pipe(&mut ws, socket, callback).await
}

// A browser can preconnect and close without sending a request. Count only
// exchanges with bytes in both directions. For HTTP keep-alive, allow the
// response to drain without waiting for the browser to close the connection.
async fn pipe(ws: &mut Ws, socket: TcpStream, callback: bool) -> Result<bool> {
    let (mut reader, mut writer) = socket.into_split();
    let mut input = [0u8; 16384];
    let (mut local_eof, mut remote_eof) = (false, false);
    let (mut sent, mut replied) = (false, false);
    while !local_eof || !remote_eof {
        if callback && replied && remote_eof {
            return Ok(true);
        }
        tokio::select! {
            _ = tokio::time::sleep(Duration::from_secs(3)), if callback && replied => return Ok(true),
            read = reader.read(&mut input), if !local_eof => {
                let size = read?;
                tokio::time::timeout(Duration::from_secs(30),ws.send(Message::Binary(input[..size].to_vec().into()))).await??;
                local_eof = size == 0;
                sent |= !local_eof;
            }
            message = transport::receive(ws), if !remote_eof => {
                let Message::Binary(bytes) = message? else {bail!("Invalid tunnel data");};
                ensure!(bytes.len() <= 65536, "Oversized tunnel data");
                if bytes.is_empty() { remote_eof = true; writer.shutdown().await?; }
                else {
                    tokio::time::timeout(Duration::from_secs(30),writer.write_all(&bytes)).await??;
                    replied |= sent;
                }
            }
        }
    }
    ws.close().await?;
    Ok(replied)
}

#[cfg(test)]
mod tests {
    use super::*;
    use tokio::net::TcpListener;
    #[test]
    fn a_label_cannot_adopt_a_different_route_or_an_unrelated_block() {
        let mut request = Request {
            endpoint: Endpoint::new("http://127.0.0.1:1", Duration::from_secs(1)).unwrap(),
            session: "s".into(), route: "host:remote".into(), host: "localhost".into(),
            port: 3000, local_port: 0, id: "test".into(),
        };
        let mut block = json!({"label":"Concertina forward test","placement":"detached","flavor":DIAL});
        assert!(!request.matches(&block));
        block["host"] = json!("host:remote");
        assert!(request.matches(&block));
        request.route.clear();
        assert!(!request.matches(&block));
        block["host"] = Value::Null;
        block["flavor"] = json!("com.superlogical.terminal.shell");
        assert!(!request.matches(&block));
    }
    #[tokio::test]
    async fn forwards_request_independent_tickets_and_stop_on_remote_takeover() {
        use tokio_tungstenite::{accept_hdr_async,tungstenite::handshake::server::{Request as Upgrade,Response}};
        let server=TcpListener::bind("127.0.0.1:0").await.unwrap();
        let endpoint=Endpoint::new(&format!("http://{}",server.local_addr().unwrap()),Duration::from_secs(2)).unwrap();
        let peer=tokio::spawn(async move {
            let (tcp,_)=server.accept().await.unwrap();
            #[allow(clippy::result_large_err)]
            let mut ws=accept_hdr_async(tcp,|r:&Upgrade,mut reply:Response| {
                reply.headers_mut().insert("Sec-WebSocket-Protocol",r.headers()["Sec-WebSocket-Protocol"].clone());Ok(reply)
            }).await.unwrap();
            ws.next().await.unwrap().unwrap();
            ws.send(Message::text(json!({"type":"welcome","protocol":"rex.control.v1","api_revision":14,
                "client":{"id":"phone"},"limits":{"max_message_bytes":65536}}).to_string())).await.unwrap();
            let mut references=std::collections::BTreeSet::new();
            for _ in 0..6 {
                let r:Value=serde_json::from_str(ws.next().await.unwrap().unwrap().to_text().unwrap()).unwrap();
                assert_eq!(r["method"],"data.connect");
                assert!(references.insert(r["payload"]["data_ref_id"].as_str().unwrap().to_owned()));
            }
            ws.send(Message::text(json!({"type":"event","seq":1,"payload":{"type":"session_event","payload":{
                "session_id":"session:test","event":{"type":"block_owner_changed"}}}}).to_string())).await.unwrap();
            let check:Value=serde_json::from_str(ws.next().await.unwrap().unwrap().to_text().unwrap()).unwrap();
            assert_eq!(check["method"],"session.describe_block");
            ws.send(Message::text(json!({"type":"response","id":check["id"],"payload":{"block":{"label":"Concertina forward test","placement":"detached","flavor":DIAL,"owner":"desktop"}}}).to_string())).await.unwrap();
        });
        let mut control=Control::connect_forward(endpoint.clone(),None).await.unwrap();
        let listener=Listeners::bind("127.0.0.1", 0).await.unwrap();
        let mut sockets=Vec::new();
        for _ in 0..6 {sockets.push(TcpStream::connect(listener.local_addr().unwrap()).await.unwrap());}
        let request=Request {endpoint,session:"session:test".into(),route:String::new(),host:"localhost".into(),port:3000,local_port:0,id:"test".into()};
        let result=tokio::time::timeout(Duration::from_secs(3),serve(&request,&listener,&mut control,"tunnel",false)).await.unwrap();
        assert_eq!(result.unwrap_err().to_string(),"Tunnel ownership changed");
        peer.await.unwrap();
    }
    #[tokio::test]
    async fn occupied_phone_port_reports_the_conflict_before_contacting_rex() {
        let occupied = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let port = occupied.local_addr().unwrap().port();
        let request = Request {
            endpoint: Endpoint::new("http://127.0.0.1:1", Duration::from_millis(100)).unwrap(),
            session: "unused".into(),
            route: String::new(),
            host: "127.0.0.1".into(),
            port: 3000,
            local_port: port,
            id: "occupied-test".into(),
        };
        let (_stop, cancel) = oneshot::channel();
        let error = run(request, cancel, |_| panic!("Should fail before connecting"))
            .await
            .unwrap_err();
        assert!(
            error
                .to_string()
                .contains(&format!("Phone port {port} is unavailable"))
        );
        assert!(error.chain().any(|cause|cause.downcast_ref::<std::io::Error>().is_some_and(|io|io.kind()==std::io::ErrorKind::AddrInUse)));
    }
    #[tokio::test]
    async fn cancelling_releases_the_phone_port_before_slow_remote_cleanup() {
        let upstream=TcpListener::bind("127.0.0.1:0").await.unwrap();
        let request=Request {endpoint:Endpoint::new(&format!("http://{}",upstream.local_addr().unwrap()),Duration::from_secs(2)).unwrap(),session:"unused".into(),route:String::new(),host:"127.0.0.1".into(),port:3000,local_port:0,id:"release-test".into()};
        let (tx,rx)=oneshot::channel();let (frames,mut received)=tokio::sync::mpsc::unbounded_channel();
        let task=tokio::spawn(run(request,rx,move |value|{let _=frames.send(value);}));
        let frame=tokio::time::timeout(Duration::from_secs(1),received.recv()).await.unwrap().unwrap();
        let address=frame["address"].as_str().unwrap();tx.send(()).unwrap();
        let deadline=tokio::time::Instant::now()+Duration::from_millis(300);
        loop {
            if let Ok(listener)=TcpListener::bind(address).await {drop(listener);break;}
            assert!(tokio::time::Instant::now()<deadline,"port remained held during remote cleanup");
            tokio::time::sleep(Duration::from_millis(10)).await;
        }
        assert!(!task.is_finished(),"fixture must still be waiting on remote cleanup");task.abort();drop(upstream);
    }

}
