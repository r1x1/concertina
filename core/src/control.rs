use crate::transport::{self, CONTROL, Endpoint, MAX_MESSAGE, Ws};
use anyhow::{Context, Result, bail, ensure};
use futures_util::SinkExt;
use serde_json::{Value, json};
use std::{
    collections::{BTreeMap, VecDeque},
    fs::{File, OpenOptions},
    io::Write,
    path::Path,
    sync::{Arc, Mutex},
};
use tokio::sync::oneshot;
use tokio_tungstenite::tungstenite::Message;

pub const BOOTSTRAP_TICKETS_API_REVISION: u64 = 8;
pub const PROMPT_API_REVISION: u64 = 17;
pub const TRANSFER_WINDOW_API_REVISION: u64 = 22;
pub const UNDO_CLOSE_API_REVISION: u64 = 23;
pub const PROGRAM_RESUME_API_REVISION: u64 = 24;
pub const IDEMPOTENT_CREATION_API_REVISION: u64 = 26;
pub const TIMED_UNDO_API_REVISION: u64 = 33;
pub const PLUGIN_RESTART_API_REVISION: u64 = 44;
pub const BLOCK_UI_API_REVISION: u64 = 47;
pub const BLOCK_HOST_API_REVISION: u64 = 48;
pub const WORKSPACE_API_REVISION: u64 = 57;

/// Revisions 45–47 can place a block elsewhere without identifying its host
/// in a view. Before 45 every block runs on the session server.
pub fn pane_hosts_known(revision: u64) -> bool {
    !(45..BLOCK_HOST_API_REVISION).contains(&revision)
}

// A bootstrap view covers layout changes, never an outstanding RPC directed
// at this client. Preserve both requests and the events that withdraw them.
fn in_snapshot(message: &Value, snapshot_seq: u64) -> bool {
    message["seq"].as_u64().is_some_and(|seq| seq <= snapshot_seq)
        && !matches!(message["payload"]["type"].as_str(), Some(
            "client_prompt_requested" | "client_prompt_ended" | "client_perform_requested"
                | "client_performed" | "client_call_requested"
        ))
}

pub fn redact(value: &mut Value) {
    match value {
        Value::Object(map) => {
            if matches!(map.get("method").and_then(Value::as_str), Some("client.reply" | "client.perform"))
                || matches!(map.get("type").and_then(Value::as_str),
                    Some("client_prompt_requested" | "client_perform_requested" | "client_call_requested"))
            {
                map.insert("payload".into(), json!("[REDACTED]"));
            }
            for (k, v) in map {
                if matches!(k.as_str(), "reconnect_token" | "ticket") {
                    *v = json!("[REDACTED]");
                } else {
                    redact(v);
                }
            }
        }
        Value::Array(items) => {
            for v in items {
                redact(v);
            }
        }
        _ => (),
    }
}

#[derive(Clone, Default)]
pub struct Trace(Option<Arc<Mutex<File>>>);
impl Trace {
    pub fn create(path: &Path) -> Result<Self> {
        let mut options = OpenOptions::new();
        options.write(true).create_new(true);
        #[cfg(unix)]
        {
            use std::os::unix::fs::OpenOptionsExt;
            options.mode(0o600);
        }
        Ok(Self(Some(Arc::new(Mutex::new(options.open(path)?)))))
    }
    pub fn record(&self, direction: &'static str) -> Result<()> {
        if let Some(file) = &self.0 {
            let mut file = file
                .lock()
                .map_err(|_| anyhow::anyhow!("trace lock poisoned"))?;
            serde_json::to_writer(&mut *file, &json!({"direction":direction}))?;
            writeln!(file)?;
        }
        Ok(())
    }
}

/// Preserve server error codes so callers can distinguish a stale resource from a failed operation.
#[derive(Debug)]
pub struct RpcError {
    pub method: String,
    pub code: String,
    pub message: String,
    pub status: Value,
}
impl std::fmt::Display for RpcError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(
            f,
            "{}: {} (code={}, status={})",
            self.method, self.message, self.code, self.status
        )
    }
}
impl std::error::Error for RpcError {}

/// A request already sent on the control stream. Reading the stream dispatches
/// its reply; awaiting this alone deliberately does not read from the socket.
pub struct PendingCall {
    id: String,
    method: String,
    deadline: tokio::time::Instant,
    receiver: oneshot::Receiver<Result<Value>>,
}
impl PendingCall {
    pub async fn receive(self) -> Result<Value> {
        tokio::time::timeout_at(self.deadline, self.receiver)
            .await
            .with_context(|| {
                format!(
                    "{} timed out; its outcome is unknown, inspect state before retrying",
                    self.method
                )
            })?
            .context("control connection closed; request outcome is unknown")?
    }
}
struct WaitingCall {
    method: String,
    sender: oneshot::Sender<Result<Value>>,
}

pub struct Control {
    ws: Ws,
    endpoint: Endpoint,
    welcome: Value,
    next_id: u64,
    pending: BTreeMap<String, WaitingCall>,
    pub events: VecDeque<Value>,
    last_seq: u64,
    snapshot_seq: u64,
    trace: Trace,
}
impl Control {
    pub async fn connect(endpoint: Endpoint, token: Option<&str>, trace: Trace) -> Result<Self> {
        Self::connect_revision(endpoint, token, trace, 9, "other").await
    }
    pub async fn connect_workspace(endpoint: Endpoint, token: Option<&str>) -> Result<Self> {
        Self::connect_revision(endpoint, token, Trace::default(), WORKSPACE_API_REVISION, "app").await
    }
    /// Only interactive workspaces can answer Rex prompts. A second app identity
    /// for a transfer or status read would also receive those requests.
    pub async fn connect_helper(endpoint: Endpoint, revision: u64) -> Result<Self> {
        Self::connect_revision(endpoint, None, Trace::default(), revision, "other").await
    }
    /// Uploads use their own connection so revision 11 never changes the live terminal contract.
    pub async fn connect_reader(endpoint: Endpoint) -> Result<Self> {
        Self::connect_helper(endpoint, BLOCK_HOST_API_REVISION).await
    }
    pub async fn connect_upload(endpoint: Endpoint) -> Result<Self> {
        Self::connect_helper(endpoint, 11).await
    }
    pub async fn connect_download(endpoint: Endpoint) -> Result<Self> {
        Self::connect_helper(endpoint, 19).await
    }
    pub async fn connect_forward(endpoint: Endpoint, token: Option<&str>) -> Result<Self> {
        Self::connect_revision(endpoint, token, Trace::default(), BLOCK_HOST_API_REVISION, "other").await
    }
    async fn connect_revision(endpoint: Endpoint, token: Option<&str>, trace: Trace, revision: u64, kind: &str) -> Result<Self> {
        let mut ws = endpoint.open("/api/control", CONTROL).await?;
        let platform = match std::env::consts::OS {
            "macos" => "macos",
            "linux" => "linux",
            _ => "other",
        };
        // Older servers can negotiate down to revision 7.
        let mut hello = json!({"type":"hello","api_revision":revision,"api_min_revision":7,"client":{"kind":kind,"name":"concertina","platform":platform,"version":env!("CARGO_PKG_VERSION")}});
        if let Some(token) = token {
            hello["reconnect_token"] = json!(token);
        }
        let encoded = serde_json::to_string(&hello)?;
        ensure!(encoded.len() < 512, "hello must be under 512 bytes");
        trace.record("control.send")?;
        let welcome = tokio::time::timeout(endpoint.timeout, async {
            ws.send(Message::Text(encoded.into())).await?;
            let frame = transport::receive(&mut ws).await?;
            match frame {
                Message::Text(s) => Ok::<Value, anyhow::Error>(serde_json::from_str(&s)?),
                _ => bail!("expected text welcome"),
            }
        })
        .await
        .context("control hello timeout")??;
        trace.record("control.recv")?;
        ensure!(
            welcome["type"] == "welcome" && welcome["protocol"] == CONTROL,
            "invalid control welcome"
        );
        ensure!(
            welcome["api_revision"].as_u64().is_some_and(|n| (7..=revision).contains(&n)),
            "unsupported negotiated API revision"
        );
        ensure!(
            welcome["limits"]["max_message_bytes"]
                .as_u64()
                .is_some_and(|n| n >= 65536),
            "invalid message limit"
        );
        Ok(Self {
            ws,
            endpoint,
            welcome,
            next_id: 1,
            pending: BTreeMap::new(),
            events: VecDeque::new(),
            last_seq: 0,
            snapshot_seq: 0,
            trace,
        })
    }
    pub fn welcome(&self) -> Value {
        let mut v = self.welcome.clone();
        redact(&mut v);
        v
    }
    /// The revision selected for this socket can be lower than server.version.
    pub fn revision(&self) -> u64 {
        self.welcome["api_revision"].as_u64().unwrap_or_default()
    }
    pub fn token(&self) -> Option<&str> {
        self.welcome["client"]["reconnect_token"].as_str()
    }
    pub fn client_id(&self) -> Option<&str> {
        self.welcome["client"]["id"].as_str()
    }
    pub fn last_seq(&self) -> u64 {
        self.last_seq
    }
    pub fn drain_events(&mut self) {
        self.events.clear();
    }

    pub async fn next_message(&mut self) -> Result<Value> {
        loop {
            let frame = transport::receive(&mut self.ws).await?;
            let Message::Text(text) = frame else {
                bail!("binary message on control connection");
            };
            let message: Value = serde_json::from_str(&text)?;
            self.trace.record("control.recv")?;
            if message["type"] == "event" {
                let seq = message["seq"].as_u64().context("event has no seq")?;
                ensure!(
                    seq == self.last_seq + 1,
                    "event sequence gap: expected {}, got {seq}; reload state",
                    self.last_seq + 1
                );
                self.last_seq = seq;
                if in_snapshot(&message, self.snapshot_seq) {
                    continue;
                }
            }
            if message["type"] == "response" {
                let id = message["id"]
                    .as_str()
                    .context("response has no request ID")?;
                let waiting = self.pending.remove(id).context("unexpected response ID")?;
                let result = if let Some(error) = message.get("error").filter(|e| !e.is_null()) {
                    Err(RpcError {
                        method: waiting.method,
                        code: error["code"].as_str().unwrap_or("").into(),
                        message: error["message"]
                            .as_str()
                            .unwrap_or("Server request failed")
                            .into(),
                        status: error["status"].clone(),
                    }
                    .into())
                } else {
                    // Events may precede the snapshot response on the wire. Keep
                    // checking sequence continuity, even for covered events.
                    if waiting.method == "session.bootstrap" {
                        self.snapshot_seq = message["seq"].as_u64().unwrap_or_default();
                        self.events.retain(|event| !in_snapshot(event, self.snapshot_seq));
                    }
                    Ok(message.get("payload").cloned().unwrap_or(Value::Null))
                };
                // Dropping a waiter does not make a late wire reply invalid.
                let _ = waiting.sender.send(result);
            }
            if matches!(message["type"].as_str(), Some("event" | "response")) {
                return Ok(message);
            }
        }
    }
    /// Send without waiting for the reply. The owner must continue calling
    /// next_message (or call) while awaiting the returned ticket.
    pub async fn start_call(&mut self, method: &str, payload: Value) -> Result<PendingCall> {
        ensure!(
            self.pending.len() < 32,
            "too many outstanding control requests"
        );
        let id = self.next_id.to_string();
        self.next_id += 1;
        let request = json!({"type":"request","id":id,"method":method,"payload":payload});
        let text = serde_json::to_string(&request)?;
        let max = self.welcome["limits"]["max_message_bytes"]
            .as_u64()
            .unwrap() as usize;
        ensure!(
            text.len() <= max.min(MAX_MESSAGE),
            "request exceeds message limit"
        );
        self.trace.record("control.send")?;
        let deadline = tokio::time::Instant::now() + self.endpoint.timeout;
        let (sender, receiver) = oneshot::channel();
        self.pending.insert(
            id.clone(),
            WaitingCall {
                method: method.into(),
                sender,
            },
        );
        if let Err(error) =
            tokio::time::timeout_at(deadline, self.ws.send(Message::Text(text.into())))
                .await
                .context("WebSocket request send timed out; outcome is unknown")
                .and_then(|result| {
                    result.context("WebSocket request send failed; outcome is unknown")
                })
        {
            self.pending.remove(&id);
            return Err(error);
        }
        Ok(PendingCall {
            id,
            method: method.into(),
            deadline,
            receiver,
        })
    }
    pub async fn call(&mut self, method: &str, payload: Value) -> Result<Value> {
        let pending = self.start_call(method, payload).await?;
        self.finish_call(pending).await
    }

    /// Retry a missing creation reply once on the *same* connection. A server
    /// error, failed write or disconnect is never a reason to create elsewhere.
    pub async fn create(&mut self, method: &str, mut payload: Value) -> Result<Value> {
        ensure!(
            matches!(method, "session.create" | "session.new_window" | "session.new_split"
                | "session.new_layer" | "session.new_block"),
            "this operation cannot be retried"
        );
        if self.revision() < IDEMPOTENT_CREATION_API_REVISION {
            return self.call(method, payload).await;
        }
        if payload.get("idempotency_key").is_none() {
            let mut bytes = [0; 16];
            getrandom::fill(&mut bytes).map_err(|_| anyhow::anyhow!("Could not create request ID"))?;
            let id = u128::from_be_bytes(bytes);
            payload["idempotency_key"] = json!(format!("concertina-{id:032x}"));
        }
        let pending = self.start_call(method, payload.clone()).await?;
        let wait = async {
            while !self.answered(&pending) {
                self.pump().await?;
            }
            Ok::<_, anyhow::Error>(())
        };
        match tokio::time::timeout_at(pending.deadline, wait).await {
            Ok(result) => {
                result?;
                pending.receive().await
            }
            // Leave the first ID registered so the dispatcher accepts a late reply.
            Err(_) => self.call(method, payload).await,
        }
    }

    pub fn answered(&self, request: &PendingCall) -> bool {
        !self.pending.contains_key(&request.id)
    }

    /// Dispatch one message without losing asynchronous events.
    pub async fn pump(&mut self) -> Result<()> {
        let message = self.next_message().await?;
        if message["type"] == "event" {
            ensure!(self.events.len() < 4096, "too many queued events; reload state");
            self.events.push_back(message);
        }
        Ok(())
    }
    pub async fn pump_until(&mut self, request: &PendingCall) -> Result<()> {
        tokio::time::timeout_at(request.deadline, self.pump()).await.with_context(||format!("{} reply timed out",request.method))?
    }

    /// Drive the shared socket while waiting, preserving intervening events and other replies.
    pub async fn finish_call(&mut self, pending: PendingCall) -> Result<Value> {
        let id = pending.id.clone();
        let reply = pending.receive();
        tokio::pin!(reply);
        let result = loop {
            tokio::select! {
                biased;
                result=&mut reply=>break result,
                result=self.pump()=>if let Err(error)=result {break Err(error);},
            }
        };
        self.pending.remove(&id);
        result
    }
    /// Pipeline independent reads on a dedicated metadata connection.
    /// Per-request RPC errors stay associated with their original arguments.
    pub async fn read_batch(&mut self, calls: Vec<(String, Value)>) -> Result<Vec<Result<Value>>> {
        let mut results = Vec::with_capacity(calls.len());
        let mut calls = calls.into_iter();
        while calls.len() != 0 {
            let mut pending = Vec::new();
            for (method, args) in calls.by_ref().take(8) {
                pending.push(self.start_call(&method, args).await?);
            }
            for request in pending {
                match self.finish_call(request).await {
                    Err(error) if error.downcast_ref::<RpcError>().is_none() => return Err(error),
                    result => results.push(result),
                }
            }
            self.drain_events();
        }
        Ok(results)
    }

    /// A host record is an instruction for Rex to route a block. A filesystem
    /// ID may be shared by several records and must never be used for routing.
    pub async fn describe_block(&mut self, session: &str, id: &str) -> Result<Value> {
        let mut response = self.call("session.describe_block",
            json!({"session_id":session,"block_id":id})).await?;
        let block = response["block"].take();
        ensure!(block.is_object() && block["block_id"].as_str().is_none_or(|value| value == id),
            "Rex returned a different block");
        Ok(block)
    }

    pub async fn verify_route(&mut self, session: &str, id: &str, route: &str) -> Result<()> {
        if route.is_empty() { return Ok(()); }
        ensure!(self.revision() >= BLOCK_HOST_API_REVISION, "Hosted panes require Rex API 48");
        let block = self.describe_block(session, id).await?;
        ensure!(block["host"] == route, "The pane is now on a different host");
        Ok(())
    }

    pub async fn attach(&mut self, session: &str) -> Result<Value> {
        self.call("session.attach", json!({"session_id":session}))
            .await
    }
    /// Terminal UIs can be served by many creators. Full terminal method names
    /// are valid only on the shell creator, including for renderer operations.
    pub fn renderer_call(&self, session: &str, block: &str, method: &str, args: Value) -> (String, Value) {
        let mut payload = json!({"session_id":session,"block_id":block,"args":args});
        if self.revision() >= BLOCK_UI_API_REVISION {
            payload["method"] = json!(method);
            ("block.method".into(), payload)
        } else {
            (format!("com.superlogical.terminal.{method}"), payload)
        }
    }

    pub async fn renderer(&mut self, session: &str, block: &str, method: &str, args: Value) -> Result<Value> {
        let (name, payload) = self.renderer_call(session, block, method, args);
        self.call(&name, payload).await
    }

    pub async fn terminal(
        &mut self,
        session: &str,
        block: &str,
        method: &str,
        args: Value,
    ) -> Result<Value> {
        self.call(
            &format!("com.superlogical.terminal.{method}"),
            json!({"session_id":session,"block_id":block,"args":args}),
        )
        .await
    }
    pub async fn ping(&mut self) -> Result<()> {
        self.ws.send(Message::Ping(Vec::new().into())).await?;
        Ok(())
    }
    pub async fn close(&mut self) -> Result<()> {
        self.pending.clear();
        self.ws.close().await?;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn bootstrap_preserves_client_requests_and_their_end_events() {
        let event = |kind| json!({"seq":3,"payload":{"type":kind}});
        for kind in ["client_prompt_requested", "client_prompt_ended", "client_perform_requested",
            "client_performed", "client_call_requested"] {
            assert!(!in_snapshot(&event(kind), 4));
        }
        assert!(in_snapshot(&event("session_event"), 3));
        assert!(!in_snapshot(&event("session_event"), 2));
    }

    #[test]
    fn client_requests_and_answers_are_private() {
        let mut calls = json!([
            {"type":"event","payload":{"type":"client_prompt_requested","payload":{"value":"secret"}}},
            {"method":"client.reply","payload":{"result":{"text":"secret"}}},
            {"type":"event","payload":{"type":"client_perform_requested","payload":{"args":{"url":"secret"}}}}
        ]);
        redact(&mut calls);
        assert!(!calls.to_string().contains("secret"));
    }

    #[test]
    fn secrets_are_removed_recursively() {
        let mut v = json!({"client":{"reconnect_token":"s"},"items":[{"ticket":"s"}],"seq":4});
        redact(&mut v);
        assert_eq!(v["client"]["reconnect_token"], "[REDACTED]");
        assert_eq!(v["items"][0]["ticket"], "[REDACTED]");
        assert_eq!(v["seq"], 4);
    }
}
