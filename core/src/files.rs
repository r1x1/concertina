//! Browser transfers use a temporary detached filesystem block. The terminal
//! remains in its window and never receives input or a pasted file path.
use crate::{
    control::{Control, RpcError},
    download,
    transport::Endpoint,
    upload::{self, BYTES, Phase},
};
use anyhow::{Context, Result, ensure};
use serde_json::{Value, json};
use std::{
    fs::File,
    path::{Path, PathBuf},
    time::Duration,
};
use tokio::sync::oneshot;

/// Private staging files are opened by path. Android documents are already open
/// and their provider may grant access only through the descriptor.
pub enum LocalFile {
    Staged(PathBuf),
    Document(File),
}

pub fn unsupported(error: &anyhow::Error) -> bool {
    error.downcast_ref::<RpcError>().is_some_and(|rpc| {
        matches!(rpc.code.as_str(), "method_not_found" | "revision_too_low")
            || (rpc.method == "session.new_block" && rpc.code == "not_found")
    })
}

pub async fn list_dir(
    control: &mut Control,
    session: &str,
    block: &str,
    path: &str,
    prefix: &str,
) -> Result<Value> {
    control
        .terminal(
            session,
            block,
            "list_dir",
            json!({
                "path":path, "prefix":prefix, "files":true
            }),
        )
        .await
}

pub enum Archive {
    Download {
        paths: Vec<String>,
        max_bytes: u64,
    },
    Upload {
        directory: String,
        roots: u64,
        entries: u64,
        size: u64,
    },
}

pub struct Transfer<'a> {
    pub endpoint: Endpoint,
    pub session: &'a str,
    pub pane: &'a str,
    pub reference: &'a str,
    pub staged: &'a Path,
    pub archive: Archive,
}

async fn host(control: &mut Control, session: &str, block: &str) -> Result<String> {
    let reply = control
        .call(
            "session.describe_block",
            json!({"session_id":session,"block_id":block}),
        )
        .await?;
    Ok(reply["block"]["host_id"]
        .as_str()
        .filter(|s| !s.is_empty())
        .context("Rex did not identify the filesystem host.")?
        .to_owned())
}

impl Transfer<'_> {
    async fn stream(
        &self,
        control: &mut Control,
        block: &str,
        phase: &mut Phase,
        progress: &impl Fn(Phase, u64, u64),
    ) -> Result<()> {
        let (method, args, large) = match &self.archive {
            Archive::Download { paths, .. } => {
                // Never let a selected literal name turn into a server-side glob.
                ensure!(
                    !paths.is_empty()
                        && paths
                            .iter()
                            .all(|p| !p.is_empty() && !p.contains(['*', '?', '['])),
                    "Rex cannot download this selection as literal paths."
                );
                (
                    "download_begin",
                    json!({"ref":self.reference,"paths":paths,"recursive":true}),
                    false,
                )
            }
            Archive::Upload {
                directory,
                roots,
                entries,
                size,
            } => {
                ensure!(
                    *roots > 0 && entries >= roots && directory.ends_with(['/', '\\']),
                    "Invalid upload destination or selection"
                );
                (
                    "upload_begin",
                    json!({"ref":self.reference,"path":directory,"roots":roots,"entries":entries,"size":size}),
                    *size >= 1024 * 1024,
                )
            }
        };
        let method = format!("com.superlogical.fs.{method}");
        let reservation = control.call(
            &method,
            json!({
                "session_id":self.session,"block_id":block,"args":args
            }),
        );
        let (ticket, upgrade) = self
            .endpoint
            .reserve_stream(BYTES, large, reservation)
            .await?;
        let mut stream = upgrade?;
        match &self.archive {
            Archive::Download { paths, max_bytes } => {
                ensure!(
                    ticket["roots"].as_u64() == Some(paths.len() as u64),
                    "Unexpected number of download items"
                );
                download::receive_file(
                    stream,
                    &ticket,
                    self.endpoint.timeout,
                    LocalFile::Staged(self.staged.to_owned()),
                    *max_bytes,
                    progress,
                )
                .await?;
                *phase = Phase::Done;
            }
            Archive::Upload { .. } => {
                let mut file = std::fs::File::open(self.staged)?;
                let len = file.metadata()?.len();
                upload::bytes_handshake(&mut stream, &ticket, self.endpoint.timeout).await?;
                upload::send_file(&mut stream, &mut file, len, phase, progress).await?;
            }
        }
        Ok(())
    }

    pub async fn run(
        &self,
        mut cancel: oneshot::Receiver<()>,
        progress: impl Fn(Phase, u64, u64),
    ) -> (Phase, String) {
        let mut phase = Phase::Preparing;
        let operation = async {
            let setup = async {
                let mut control = Control::connect_workspace(self.endpoint.clone(), None).await?;
                control.attach(self.session).await?;
                let pane_host = host(&mut control, self.session, self.pane).await?;
                Ok::<_, anyhow::Error>((control, pane_host))
            };
            let (mut control, pane_host) = tokio::select! {
                biased;
                _=&mut cancel => return Ok(Phase::Canceled),
                result=setup => result?,
            };
            // Once creation starts, wait for the ID even on cancellation so we can close it.
            let reply=control.call("session.new_block",json!({
                "session_id":self.session, "flavor":"com.superlogical.fs.fs","idempotency_key":self.reference
            })).await?;
            let block = reply["block_id"]
                .as_str()
                .filter(|id| !id.is_empty() && *id != self.pane)
                .context("Rex did not create a filesystem block.")?;
            let result = tokio::select! {
                biased;
                _=&mut cancel => Ok(Phase::Canceled),
                result=async {
                    ensure!(host(&mut control,self.session,block).await? == pane_host,
                        "The filesystem and terminal are on different hosts.");
                    self.stream(&mut control,block,&mut phase,&progress).await?;
                    Ok::<_,anyhow::Error>(Phase::Done)
                } => result,
            };
            let _ = tokio::time::timeout(
                Duration::from_secs(3),
                control.call(
                    "block.close",
                    json!({"session_id":self.session,"block_id":block}),
                ),
            )
            .await;
            let _ = tokio::time::timeout(Duration::from_secs(2), control.close()).await;
            result
        };
        let result = operation.await;
        if phase == Phase::Finishing {
            return (
                Phase::Uncertain,
                "Check the remote folder before trying again.".into(),
            );
        }
        match result {
            Ok(phase) => (phase, String::new()),
            Err(error) if unsupported(&error) => (Phase::Unsupported, String::new()),
            Err(error) => (Phase::Failed, error.to_string()),
        }
    }
}
