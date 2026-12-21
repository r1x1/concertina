//! Stream a file to a new Android document or a private staging file.
use crate::{
    control::{Control, RpcError},
    files::LocalFile,
    transport::Endpoint,
    upload::{BYTES, Phase, bytes_handshake},
};
use anyhow::{Context, Result, bail, ensure};
use futures_util::{SinkExt, StreamExt};
use serde_json::json;
use std::{
    fs::{File, OpenOptions},
    io::{BufWriter, Seek, Write},
    time::Duration,
};
use tokio::sync::oneshot;
use tokio_tungstenite::tungstenite::{Message, protocol::frame::coding::CloseCode};

fn checked_size(current: u64, additional: u64, budget: u64) -> Result<u64> {
    let size = current
        .checked_add(additional)
        .context("Download size overflow")?;
    ensure!(size <= budget, "Download exceeds the staging limit");
    Ok(size)
}

pub struct Request<'a> {
    pub endpoint: Endpoint,
    pub session: &'a str,
    pub block: &'a str,
    pub route: &'a str,
    pub source: &'a str,
    pub max_bytes: u64,
    pub destination: LocalFile,
    pub reference: &'a str,
}

pub async fn download(
    request: Request<'_>,
    mut cancel: oneshot::Receiver<()>,
    progress: impl Fn(Phase, u64, u64),
) -> (Phase, String) {
    let mut connection = None;
    let operation = async {
        let control = connection.insert(if request.route.is_empty() {
            Control::connect_download(request.endpoint.clone()).await?
        } else {
            Control::connect_reader(request.endpoint.clone()).await?
        });
        control.attach(request.session).await?;
        control.verify_route(request.session, request.block, request.route).await?;
        let reservation = crate::files::reserve(
            control, request.session, request.block, request.route,
            "com.superlogical.terminal.download_begin",
            json!({"ref":request.reference,"path":request.source}),
        );
        let (ticket, upgrade) = match request
            .endpoint
            .reserve_stream(BYTES, false, reservation)
            .await
        {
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
        receive_file(
            upgrade?,
            &ticket,
            request.endpoint.timeout,
            request.destination,
            request.max_bytes,
            progress,
        )
        .await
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

// The worker owns rollback, so cancellation cannot race a final buffered write.
struct PendingDownload {
    file: File,
    clear_on_drop: bool,
}

impl PendingDownload {
    fn open(destination: LocalFile) -> Result<Self> {
        match destination {
            LocalFile::Staged(path) => Ok(Self {
                file: OpenOptions::new()
                    .write(true)
                    .truncate(true)
                    .open(path)
                    .context("Could not stage the download")?,
                clear_on_drop: false,
            }),
            LocalFile::Document(mut file) => {
                let metadata = file.metadata()?;
                ensure!(
                    metadata.is_file() && metadata.len() == 0,
                    "The destination is no longer empty."
                );
                file.rewind()?;
                Ok(Self {
                    file,
                    clear_on_drop: true,
                })
            }
        }
    }
}

impl Drop for PendingDownload {
    fn drop(&mut self) {
        if self.clear_on_drop {
            let _ = self.file.set_len(0);
        }
    }
}

// Other transfers may consume space after a staging file is opened. Check
// the actual filesystem periodically, leaving room for other concurrent writers.
#[cfg(unix)]
fn check_staging_space(file: &File, next: u64) -> Result<()> {
    use std::os::fd::AsRawFd;
    let mut space = std::mem::MaybeUninit::<libc::statvfs>::uninit();
    // SAFETY: the file remains open for the call and a successful fstatvfs
    // initializes the entire result.
    let space = unsafe {
        if libc::fstatvfs(file.as_raw_fd(), space.as_mut_ptr()) != 0 {
            return Err(std::io::Error::last_os_error().into());
        }
        space.assume_init()
    };
    let available = (space.f_bavail as u64).saturating_mul(space.f_frsize as u64);
    checked_size(64 * 1024 * 1024, next, available)?;
    Ok(())
}

pub(crate) async fn receive_file(
    mut stream: crate::transport::Ws,
    ticket: &serde_json::Value,
    timeout: Duration,
    destination: LocalFile,
    max_bytes: u64,
    progress: impl Fn(Phase, u64, u64),
) -> Result<Phase> {
    // Check both the advertised size and each chunk before it reaches storage.
    let size = ticket["size"].as_u64().unwrap_or(0);
    // Filesystem tickets count content only. Tar headers and padding also consume space.
    let total = if ticket.get("roots").is_some() {
        0
    } else {
        size
    };
    checked_size(0, size, max_bytes)?;
    bytes_handshake(&mut stream, ticket, timeout).await?;
    let mut pending = PendingDownload::open(destination)?;
    let mut file = BufWriter::with_capacity(64 * 1024, &pending.file);
    progress(Phase::Receiving, 0, total);
    let mut received = 0_u64;
    #[cfg(unix)]
    let mut next_check = 0;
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
                    ensure!(
                        total == 0 || received <= total,
                        "The file changed during download."
                    );
                    #[cfg(unix)]
                    if !pending.clear_on_drop && received >= next_check {
                        let interval = 1024 * 1024;
                        check_staging_space(&pending.file, bytes.len() as u64 + interval)?;
                        next_check = received.saturating_add(interval);
                    }
                    file.write_all(&bytes)
                        .context("Could not write the download")?;
                    progress(Phase::Receiving, received, total);
                }
            }
            Message::Close(Some(close)) if eof && close.code == CloseCode::Normal => {
                ensure!(
                    total == 0 || received == total,
                    "The file changed during download."
                );
                file.flush().context("Could not finish the download")?;
                drop(file);
                let _ = tokio::time::timeout(Duration::from_secs(2), stream.flush()).await;
                pending.clear_on_drop = false;
                drop(pending);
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
    use tokio_tungstenite::{
        WebSocketStream,
        tungstenite::protocol::{CloseFrame, Role},
    };

    #[test]
    fn checks_advertised_and_streamed_sizes_against_available_space() {
        let budget = 5 * 1024 * 1024 * 1024;
        assert_eq!(checked_size(0, budget, budget).unwrap(), budget);
        assert_eq!(checked_size(budget - 1, 1, budget).unwrap(), budget);
        assert!(checked_size(0, budget + 1, budget).is_err());
        assert!(checked_size(budget, 1, budget).is_err());
        assert!(checked_size(u64::MAX, 1, u64::MAX).is_err());
    }

    #[tokio::test]
    async fn only_a_complete_download_leaves_bytes_in_a_new_document() {
        let path = std::env::temp_dir().join(format!("concertina-download-{}", std::process::id()));
        let file = File::create_new(&path).unwrap();
        std::fs::remove_file(path).unwrap();
        let size = 80 * 1024;
        for mode in [
            "complete",
            "unknown",
            "cancel",
            "overrun",
            "no space",
            "truncated",
            "existing",
        ] {
            file.set_len(if mode == "existing" { 42 } else { 0 })
                .unwrap();
            let (client, server) = tokio::io::duplex(128 * 1024);
            let client = WebSocketStream::from_raw_socket(client, Role::Client, None).await;
            let mut server = WebSocketStream::from_raw_socket(server, Role::Server, None).await;
            let mut welcome = vec![0; 32];
            welcome[0] = 0x81;
            welcome[24] = 1;
            server.send(Message::binary(welcome)).await.unwrap();
            server.send(Message::binary(vec![7; size])).await.unwrap();
            if matches!(mode, "overrun" | "no space") {
                server.send(Message::binary("extra")).await.unwrap();
            }
            if mode != "cancel" {
                server.send(Message::binary("")).await.unwrap();
                server
                    .close(Some(CloseFrame {
                        code: CloseCode::Normal,
                        reason: "".into(),
                    }))
                    .await
                    .unwrap();
            }
            let total = match mode {
                "truncated" => size + 1,
                "unknown" | "no space" => 0,
                _ => size,
            };
            let budget = if mode == "no space" { size } else { size + 64 };
            let ticket = json!({"ticket":"MDEyMzQ1Njc4OWFiY2RlZg", "size":total});
            let (stop, cancel) = oneshot::channel();
            let stop = std::cell::Cell::new(Some(stop));
            let operation = receive_file(
                Box::new(client),
                &ticket,
                Duration::from_secs(1),
                LocalFile::Document(file.try_clone().unwrap()),
                budget as u64,
                |_, bytes, _| {
                    assert!(bytes <= size as u64, "{mode}");
                    if mode == "cancel" && bytes > 0 {
                        assert_eq!(file.metadata().unwrap().len(), bytes);
                        stop.take().unwrap().send(()).unwrap();
                    }
                },
            );
            let result = tokio::select! {
                result = operation => Some(result),
                _ = cancel => None,
            };
            let expected = match mode {
                "complete" | "unknown" => {
                    assert_eq!(result.unwrap().unwrap(), Phase::Done);
                    size as u64
                }
                "cancel" => {
                    assert!(result.is_none());
                    0
                }
                _ => {
                    assert!(result.unwrap().is_err(), "{mode}");
                    if mode == "existing" { 42 } else { 0 }
                }
            };
            assert_eq!(file.metadata().unwrap().len(), expected, "{mode}");
        }
    }
}
