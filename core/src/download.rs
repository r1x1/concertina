//! Stream a file from the tapped terminal to a private staging file.
use crate::{
    control::{Control, RpcError},
    transport::Endpoint,
    upload::{BYTES, Phase, bytes_handshake},
};
use anyhow::{Context, Result, bail};
use futures_util::{SinkExt, StreamExt};
use serde_json::json;
use std::{
    fs::OpenOptions,
    io::{BufWriter, Write},
    path::Path,
    time::Duration,
};
use tokio::sync::oneshot;
use tokio_tungstenite::tungstenite::{Message, protocol::frame::coding::CloseCode};

fn checked_size(current: u64, additional: u64, budget: u64) -> Result<u64> {
    let size = current.checked_add(additional).context("Download size overflow")?;
    anyhow::ensure!(size <= budget, "Download exceeds the staging limit");
    Ok(size)
}

pub struct Request<'a> {
    pub endpoint: Endpoint,
    pub session: &'a str,
    pub block: &'a str,
    pub source: &'a str,
    pub max_bytes: u64,
    pub destination: &'a Path,
    pub reference: &'a str,
}

pub async fn download(
    request: Request<'_>,
    mut cancel: oneshot::Receiver<()>,
    progress: impl Fn(Phase, u64, u64),
) -> (Phase, String) {
    let mut connection = None;
    let operation = async {
        let control = connection.insert(Control::connect_download(request.endpoint.clone()).await?);
        control.attach(request.session).await?;
        let reservation = control
            .terminal(
                request.session,
                request.block,
                "download_begin",
                json!({"ref":request.reference,"path":request.source}),
            );
        let (ticket,upgrade) = match request.endpoint.reserve_stream(BYTES,false,reservation).await {
            Ok(ticket) => ticket,
            Err(error)
                if error.downcast_ref::<RpcError>().is_some_and(|e| {
                    matches!(e.code.as_str(), "method_not_found" | "revision_too_low")
                }) =>
            {
                return Ok::<_, anyhow::Error>(Phase::Unsupported);
            }
            Err(error) => return Err(error),
        };
        receive_file(upgrade?, &ticket, request.endpoint.timeout, request.destination, request.max_bytes, progress).await
    };
    let result: Option<Result<Phase>> = tokio::select! {
        biased;
        _ = &mut cancel => None,
        result = operation => Some(result),
    };
    if let Some(mut control) = connection {
        let _ = tokio::time::timeout(Duration::from_secs(2), control.close()).await;
    }
    match result {
        Some(Ok(phase)) => (phase, String::new()),
        Some(Err(error)) => (Phase::Failed, error.to_string()),
        None => (Phase::Canceled, String::new()),
    }
}

pub(crate) async fn receive_file(
    mut stream: crate::transport::Ws,
    ticket: &serde_json::Value,
    timeout: Duration,
    destination: &Path,
    max_bytes: u64,
    progress: impl Fn(Phase, u64, u64),
) -> Result<Phase> {
    // Check both the advertised size and each chunk before it reaches storage.
    let size = ticket["size"].as_u64().unwrap_or(0);
    // Filesystem tickets count content only. Tar headers and padding also consume space.
    let total = if ticket.get("roots").is_some() { 0 } else { size };
    checked_size(0, size, max_bytes)?;
    bytes_handshake(&mut stream, ticket, timeout).await?;
    let mut file = BufWriter::with_capacity(
        64 * 1024,
        OpenOptions::new()
            .write(true)
            .truncate(true)
            .open(destination)
            .context("Could not stage the download")?,
    );
    progress(Phase::Receiving, 0, total);
    let mut received = 0_u64;
    let mut eof = false;
    loop {
        let message = tokio::time::timeout(Duration::from_secs(30), stream.next())
            .await
            .context("Download stalled")?
            .context("Download connection ended before the file was complete")??;
        match message {
            Message::Binary(bytes) if !eof => {
                if bytes.is_empty() {
                    eof = true;
                } else {
                    received = checked_size(received, bytes.len() as u64, max_bytes)?;
                    file.write_all(&bytes)
                        .context("Could not stage the download")?;
                    progress(Phase::Receiving, received, total);
                }
            }
            Message::Close(Some(close)) if eof && close.code == CloseCode::Normal => {
                file.flush().context("Could not finish the download")?;
                let _ = tokio::time::timeout(Duration::from_secs(2), stream.flush()).await;
                progress(Phase::Done, received, received);
                return Ok(Phase::Done);
            }
            Message::Close(_) => bail!("Rex closed the stream before the download finished"),
            Message::Ping(_) | Message::Pong(_) => stream.flush().await?,
            _ => bail!("Unexpected download response"),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn checks_advertised_and_streamed_sizes_against_available_space() {
        let budget = 5 * 1024 * 1024 * 1024;
        assert_eq!(checked_size(0, budget, budget).unwrap(), budget);
        assert_eq!(checked_size(budget - 1, 1, budget).unwrap(), budget);
        assert!(checked_size(0, budget + 1, budget).is_err());
        assert!(checked_size(budget, 1, budget).is_err());
        assert!(checked_size(u64::MAX, 1, u64::MAX).is_err());
    }
}
