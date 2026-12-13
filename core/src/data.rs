use crate::{
    control::{Control, Trace},
    transport::{self, Endpoint, TERMINAL, Ws},
};
use anyhow::{Context, Result, bail, ensure};
use base64::{Engine, engine::general_purpose::URL_SAFE_NO_PAD};
use futures_util::SinkExt;
use serde_json::{Value, json};
use tokio_tungstenite::tungstenite::Message;

pub use tokio_tungstenite::tungstenite::Bytes;

/// Rex explicitly ends a terminal stream when its block is removed.
/// An ordinary WebSocket close can still require stream recovery.
pub fn block_closed(error: &anyhow::Error) -> bool {
    matches!(error.downcast_ref::<transport::WebSocketClosed>(),
        Some(transport::WebSocketClosed(Some(frame)))
            if u16::from(frame.code) == 4000 && frame.reason == "block closed")
}

/// Some servers require a pending ticket before accepting the data upgrade.
pub(crate) async fn reserve_with<T, U>(
    reservation: impl Future<Output = Result<T>>,
    upgrade: impl Fn() -> U,
) -> Result<(T, Result<Ws>)>
where
    U: Future<Output = Result<Ws>>,
{
    let (ticket, socket) = tokio::try_join!(reservation, async { Ok(upgrade().await) })?;
    let socket = match socket {
        Err(error) if matches!(error.downcast_ref::<tokio_tungstenite::tungstenite::Error>(),
            Some(tokio_tungstenite::tungstenite::Error::Http(response)) if matches!(response.status().as_u16(), 409 | 425)) => upgrade().await,
        other => other,
    };
    Ok((ticket, socket))
}

pub struct Data {
    ws: Ws,
    token: [u8; 16],
    pub received: u64,
    pub nonce: u64,
    pub resume_ms: u32,
    trace: Trace,
}
pub struct Resume {
    expires: std::time::Instant,
    token: [u8; 16],
    received: u64,
    nonce: u64,
    trace: Trace,
}
impl Resume {
    pub async fn connect(self, endpoint: &Endpoint) -> Result<Data> {
        ensure!(std::time::Instant::now() < self.expires, "data resume window expired");
        let mut message = vec![2];
        message.extend(self.token);
        message.extend(self.received.to_le_bytes());
        Data::handshake(
            endpoint,
            endpoint.open("/api/data", TERMINAL).await?,
            message,
            self.received,
            Some(self.nonce),
            self.trace,
        )
        .await
    }
}
impl Data {
    pub async fn open(
        endpoint: &Endpoint,
        control: &mut Control,
        session: &str,
        block: &str,
        trace: Trace,
    ) -> Result<Self> {
        let ticket = control.call("data.connect", json!({"session_id":session,"block_id":block,"data_ref_id":"terminal","subprotocol":TERMINAL}));
        let (ticket, socket) = reserve_with(ticket, || endpoint.open("/api/data", TERMINAL)).await?;
        Self::handshake(endpoint,socket?,Self::ticket_hello(ticket)?,0,None,trace).await
    }
    /// Complete the data handshake after the control connection has issued a ticket.
    pub async fn open_ticket(endpoint: &Endpoint, ticket: Value, trace: Trace) -> Result<Self> {
        let hello = Self::ticket_hello(ticket)?;
        Self::handshake(endpoint, endpoint.open("/api/data", TERMINAL).await?, hello, 0, None, trace).await
    }
    fn ticket_hello(ticket: Value) -> Result<Vec<u8>> {
        let bytes = URL_SAFE_NO_PAD.decode(ticket["ticket"].as_str().context("no ticket")?)?;
        ensure!(bytes.len() == 16, "ticket must be 16 bytes");
        let mut hello = vec![1];
        hello.extend(bytes);
        Ok(hello)
    }
    pub async fn resume(self, endpoint: &Endpoint) -> Result<Self> {
        self.disconnect().connect(endpoint).await
    }
    pub fn disconnect(self) -> Resume {
        let state = Resume {
            expires: std::time::Instant::now() + std::time::Duration::from_millis(self.resume_ms.into()),
            token: self.token,
            received: self.received,
            nonce: self.nonce,
            trace: self.trace.clone(),
        };
        // Dropping without a close frame models a network loss, preserving the stream.
        drop(self);
        state
    }
    async fn handshake(
        endpoint: &Endpoint,
        mut ws: Ws,
        hello: Vec<u8>,
        received: u64,
        nonce: Option<u64>,
        trace: Trace,
    ) -> Result<Self> {
        trace.record("data.send")?;
        let welcome = tokio::time::timeout(endpoint.timeout, async {
            ws.send(Message::Binary(hello.into())).await?;
            let frame = transport::receive(&mut ws).await?;
            let Message::Binary(bytes) = frame else {
                bail!("expected binary data welcome");
            };
            parse_welcome(&bytes)
        })
        .await
        .context("data handshake timeout")??;
        if let Some(nonce) = nonce {
            ensure!(nonce == welcome.nonce, "nonce changed on data resume");
        }
        trace.record("data.recv")?;
        Ok(Self {
            ws,
            token: welcome.token,
            received,
            nonce: welcome.nonce,
            resume_ms: welcome.resume_ms,
            trace,
        })
    }
    pub async fn read(&mut self) -> Result<Bytes> {
        let frame = transport::receive(&mut self.ws).await?;
        let Message::Binary(bytes) = frame else {
            bail!("expected binary stream data");
        };
        ensure!(
            !bytes.is_empty() && bytes.len() <= 65536,
            "invalid stream chunk size"
        );
        self.received = self
            .received
            .checked_add(bytes.len() as u64)
            .context("stream offset overflow")?;
        self.trace.record("data.recv")?;
        Ok(bytes)
    }
    pub fn summary(&self) -> Value {
        json!({"nonce":self.nonce,"resume_ms":self.resume_ms,"stream_offset":self.received})
    }
    pub async fn ping(&mut self) -> Result<()> {
        self.ws.send(Message::Ping(Vec::new().into())).await?;
        Ok(())
    }
    pub async fn close(&mut self) -> Result<()> {
        use tokio_tungstenite::tungstenite::protocol::{CloseFrame, frame::coding::CloseCode};
        self.ws
            .send(Message::Close(Some(CloseFrame {
                code: CloseCode::Normal,
                reason: "".into(),
            })))
            .await?;
        Ok(())
    }
}

struct Welcome {
    token: [u8; 16],
    resume_ms: u32,
    nonce: u64,
}
fn parse_welcome(bytes: &[u8]) -> Result<Welcome> {
    if bytes.len() == 2 && bytes[0] == 0x82 {
        bail!(
            "data REJECT reason 0x{:02x}; start over with a fresh ticket if resuming",
            bytes[1]
        );
    }
    ensure!(
        bytes.len() == 32 && bytes[0] == 0x81,
        "malformed data WELCOME"
    );
    ensure!(
        bytes[17..20] == [0, 0, 0],
        "nonzero reserved data WELCOME bytes"
    );
    let nonce = u64::from_le_bytes(bytes[24..32].try_into()?);
    ensure!(nonce != 0, "zero channel nonce");
    Ok(Welcome {
        token: bytes[1..17].try_into()?,
        resume_ms: u32::from_le_bytes(bytes[20..24].try_into()?),
        nonce,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn only_the_rex_block_close_frame_signals_a_removed_terminal() {
        use tokio_tungstenite::tungstenite::protocol::CloseFrame;
        let close = |code: u16, reason: &str| {
            anyhow::Error::new(transport::WebSocketClosed(Some(CloseFrame {
                code: code.into(),
                reason: reason.to_owned().into(),
            })))
        };
        let closed = close(4000, "block closed");
        assert_eq!(closed.to_string(), "WebSocket closed (4000): block closed");
        assert!(block_closed(&closed.context("reading terminal")));
        assert!(!block_closed(&close(4000, "other reason")));
        assert!(!block_closed(&close(1000, "block closed")));
        assert!(!block_closed(&transport::WebSocketClosed(None).into()));
        assert!(!block_closed(&anyhow::anyhow!("block closed")));
    }

    #[test]
    fn welcome_layout_and_rejection() {
        let mut bytes = vec![0; 32];
        bytes[0] = 0x81;
        bytes[1..17].fill(42);
        bytes[20..24].copy_from_slice(&60000u32.to_le_bytes());
        bytes[24..32].copy_from_slice(&987654321u64.to_le_bytes());
        let w = parse_welcome(&bytes).unwrap();
        assert_eq!(w.token, [42; 16]);
        assert_eq!(w.resume_ms, 60000);
        assert_eq!(w.nonce, 987654321);
        assert!(parse_welcome(&bytes[..31]).is_err());
        bytes[24..32].fill(0);
        assert!(parse_welcome(&bytes).is_err());
        assert!(
            parse_welcome(&[0x82, 7])
                .err()
                .unwrap()
                .to_string()
                .contains("0x07")
        );
    }
}
