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

/// A hosted block issues a ticket on its own Rex server. Reserve the same
/// stream by ref on the session server, which is the phone's only endpoint.
/// Keep the original metadata and never repeat the upload/download operation.
pub(crate) async fn reserve(
    control: &mut Control, session: &str, block: &str, route: &str, method: &str, args: Value,
) -> Result<Value> {
    let mut result = control.call(method, json!({
        "session_id":session,"block_id":block,"args":args
    })).await?;
    if !route.is_empty() {
        let mut proxy = control.call("data.connect", json!({
            "session_id":session,"block_id":block,"data_ref_id":args["ref"],"subprotocol":BYTES
        })).await?;
        result["ticket"] = proxy["ticket"].take();
    }
    Ok(result)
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
    pub route: &'a str,
    pub reference: &'a str,
    pub staged: &'a Path,
    pub archive: Archive,
}

fn filesystem(block: &Value) -> Result<&str> {
    block["host_id"].as_str().filter(|s| !s.is_empty())
        .context("Rex did not identify the filesystem host.")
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
        let reservation = reserve(control, self.session, block, self.route, &method, args);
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
                let mut control = Control::connect_reader(self.endpoint.clone()).await?;
                control.attach(self.session).await?;
                ensure!(crate::control::pane_hosts_known(control.revision()),
                    "Rex API 48 is needed to identify the pane host for file transfers");
                let source = control.describe_block(self.session, self.pane).await?;
                ensure!(self.route.is_empty() || control.revision() >= crate::control::BLOCK_HOST_API_REVISION,
                    "Hosted file transfers require Rex API 48");
                ensure!(source["host"].as_str().unwrap_or_default() == self.route,
                    "The selected pane is on a different host.");
                let pane_host = filesystem(&source)?.to_owned();
                Ok::<_, anyhow::Error>((control, pane_host))
            };
            let (mut control, pane_host) = tokio::select! {
                biased;
                _=&mut cancel => return Ok(Phase::Canceled),
                result=setup => result?,
            };
            // Once creation starts, wait for the ID even on cancellation so we can close it.
            let mut args = json!({
                "session_id":self.session, "flavor":"com.superlogical.fs.fs"
            });
            if control.revision() >= crate::control::IDEMPOTENT_CREATION_API_REVISION {
                args["idempotency_key"] = json!(self.reference);
            }
            if !self.route.is_empty() { args["host"] = json!(self.route); }
            let reply = control.create("session.new_block", args).await?;
            let block = reply["block_id"]
                .as_str()
                .filter(|id| !id.is_empty() && *id != self.pane)
                .context("Rex did not create a filesystem block.")?;
            let result = tokio::select! {
                biased;
                _=&mut cancel => Ok(Phase::Canceled),
                result=async {
                    let helper = control.describe_block(self.session, block).await?;
                    ensure!(helper["host"].as_str().unwrap_or_default() == self.route && filesystem(&helper)? == pane_host,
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
