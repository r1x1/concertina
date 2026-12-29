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
    collections::HashMap,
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

const TIMES_BEGIN: &str = "concertina-times";
const TIMES_END: &str = "concertina-end";
// Both commands stop at 2000 entries, the most one list_dir reply holds.
const UNIX_TIMES: &str = r#"export LC_ALL=C
cd -- "$CONCERTINA_DIRECTORY" || exit
if stat -c %Y . >/dev/null 2>&1; then flag=-c format='%Y %n'; else flag=-f format='%m %N'; fi
echo concertina-times
find . ! -name . -prune -exec stat -L "$flag" "$format" {} + 2>/dev/null |
  tr -d '\001-\011\013-\037\177' | sort -rn | head -n 2000
echo concertina-end
exec sleep 20"#;
const WINDOWS_TIMES: &str = "$ErrorActionPreference='SilentlyContinue'
[Console]::OutputEncoding=New-Object Text.UTF8Encoding $false
$epoch=New-Object DateTime 1970,1,1
'concertina-times'
Get-ChildItem -LiteralPath $env:CONCERTINA_DIRECTORY -Force | Sort-Object LastWriteTimeUtc -Descending |
  Select-Object -First 2000 | ForEach-Object {
    '{0} ./{1}' -f [long][Math]::Floor(($_.LastWriteTimeUtc-$epoch).TotalSeconds),$_.Name }
'concertina-end'
Start-Sleep 20";

fn parse_times(output: &str) -> Option<HashMap<String, i64>> {
    let mut lines = output.lines().map(str::trim_end).skip_while(|line| *line != TIMES_BEGIN);
    lines.next()?;
    let mut times = HashMap::new();
    for line in lines {
        if line == TIMES_END {
            return Some(times);
        }
        if let Some((time, name)) = line.split_once(" ./")
            && let Ok(time) = time.parse()
        {
            times.insert(name.to_owned(), time);
        }
    }
    None
}

/// Rex listings carry no dates. Read them all at once in a detached block with
/// a fixed command. The path travels in the environment and is never parsed as
/// code. The command exits by itself if this connection ends before the close.
pub async fn modified_times(
    control: &mut Control, session: &str, route: &str, path: &str,
) -> Result<HashMap<String, i64>> {
    let windows = path.starts_with(r"\\") || path.as_bytes().get(1) == Some(&b':');
    let command = if windows {
        json!(["powershell.exe", "-NoLogo", "-NoProfile", "-NonInteractive", "-Command", WINDOWS_TIMES])
    } else {
        json!(["/bin/sh", "-c", UNIX_TIMES])
    };
    let mut args = json!({
        "session_id":session, "flavor":"com.superlogical.terminal.shell", "label":"File dates",
        "options":{
            "shell":"none", "command":command, "env":{"CONCERTINA_DIRECTORY":path},
            "size":{"columns":300,"rows":24}
        }
    });
    if !route.is_empty() { args["host"] = json!(route); }
    let reply = control.call("session.new_block", args).await?;
    let block = reply["block_id"].as_str().filter(|id| !id.is_empty())
        .context("Rex did not create a block for file dates.")?;
    let times = tokio::time::timeout(Duration::from_secs(10), async {
        let mut wait = 30;
        loop {
            tokio::time::sleep(Duration::from_millis(wait)).await;
            wait = (wait * 3 / 2).min(400);
            let screen = control.terminal(session, block, "format",
                json!({"format":"text","trim":true,"unwrap":true})).await?;
            if let Some(times) = parse_times(screen["content"].as_str().unwrap_or_default()) {
                return Ok::<_, anyhow::Error>(times);
            }
        }
    }).await;
    close_block(control, session, block).await;
    times.context("Reading file dates timed out")?
}

async fn close_block(control: &mut Control, session: &str, block: &str) {
    let _ = tokio::time::timeout(
        Duration::from_secs(3),
        control.call("block.close", json!({"session_id":session,"block_id":block})),
    )
    .await;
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
            close_block(&mut control, self.session, block).await;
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn dates_need_complete_output_and_keep_odd_names() {
        let output = "noise\nconcertina-times\n30 ./new file ./x\n-5 ./.old  \nbad ./y\nconcertina-end\n";
        let times = parse_times(output).unwrap();
        assert_eq!(times.len(), 2);
        assert_eq!(times["new file ./x"], 30);
        assert_eq!(times[".old"], -5);
        assert!(parse_times("concertina-times\n30 ./partial").is_none());
        assert!(parse_times("30 ./scrolled\nconcertina-end").is_none());
    }

    #[cfg(unix)]
    #[test]
    fn unix_dates_treat_the_directory_as_data_and_strip_escapes() {
        use std::time::SystemTime;
        let root = std::env::temp_dir().join(format!("concertina $(id) '\" {}", std::process::id()));
        std::fs::create_dir_all(root.join("folder")).unwrap();
        for (name, age) in [("-old name", 100), (".hidden", 50), ("esc\u{1b}]52;c;AA\u{7}", 10)] {
            let file = File::create(root.join(name)).unwrap();
            file.set_modified(SystemTime::UNIX_EPOCH + Duration::from_secs(1_000_000 - age)).unwrap();
        }
        let output = std::process::Command::new("/bin/sh")
            .args(["-c", &UNIX_TIMES.replace("exec sleep 20", "")])
            .env("CONCERTINA_DIRECTORY", &root).output().unwrap();
        std::fs::remove_dir_all(&root).unwrap();
        let text = String::from_utf8(output.stdout).unwrap();
        assert!(!text.contains('\u{1b}') && !text.contains('\u{7}'));
        let times = parse_times(&text).unwrap();
        assert_eq!(times["-old name"], 999_900);
        assert_eq!(times[".hidden"], 999_950);
        assert!(times.contains_key("folder"));
    }
}
