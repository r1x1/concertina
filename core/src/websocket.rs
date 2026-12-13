//! Shared frame handling for the Android client and command-line probe.
use super::Ws;
use anyhow::{Context, Result, bail};
use tokio_tungstenite::tungstenite::{self, Message};

#[derive(Debug)]
pub(crate) struct WebSocketClosed(pub Option<tungstenite::protocol::CloseFrame>);

impl std::fmt::Display for WebSocketClosed {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "WebSocket closed")?;
        if let Some(frame) = &self.0 {
            write!(f, " ({})", u16::from(frame.code))?;
            if !frame.reason.is_empty() {
                write!(f, ": {}", frame.reason)?;
            }
        }
        Ok(())
    }
}
impl std::error::Error for WebSocketClosed {}

/// Read application frames while servicing automatic WebSocket pong/close replies.
pub async fn receive(ws: &mut Ws) -> Result<Message> {
    use futures_util::{SinkExt, StreamExt};
    loop {
        let frame = ws.next().await.context("WebSocket ended")??;
        match frame {
            Message::Ping(_) | Message::Pong(_) => ws.flush().await?,
            Message::Close(close) => {
                let _ = ws.flush().await;
                bail!(WebSocketClosed(close));
            }
            Message::Frame(_) => continue,
            frame => return Ok(frame),
        }
    }
}
