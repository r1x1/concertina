use crate::job_status::JobStatus;
use anyhow::{Context, Result};
use concertina_core::{
    download,
    files::{self, LocalFile},
    transport::Endpoint,
    upload::{self, Phase, Request},
};
use serde_json::{Value, json};
use std::{
    collections::HashMap,
    fs::File,
    sync::{
        Arc, Mutex, OnceLock,
        atomic::{AtomicU64, Ordering},
    },
    time::Duration,
};
use tokio::sync::oneshot;
struct Job {
    state: Arc<JobStatus>,
    cancel: oneshot::Sender<()>,
    receiving: bool,
}
static JOBS: OnceLock<Mutex<HashMap<u64, Job>>> = OnceLock::new();
static NEXT: AtomicU64 = AtomicU64::new(1);
fn jobs() -> &'static Mutex<HashMap<u64, Job>> {
    JOBS.get_or_init(|| Mutex::new(HashMap::new()))
}
struct Batch {
    runtime: tokio::runtime::Runtime,
    session: Mutex<upload::UploadSession>,
}
impl Batch {
    fn new() -> Result<Self> {
        Ok(Self {
            runtime: tokio::runtime::Builder::new_current_thread()
                .enable_all()
                .build()?,
            session: Mutex::default(),
        })
    }
}
static BATCHES: OnceLock<Mutex<HashMap<u64, Arc<Batch>>>> = OnceLock::new();
fn batches() -> &'static Mutex<HashMap<u64, Arc<Batch>>> {
    BATCHES.get_or_init(Mutex::default)
}
pub fn begin_batch() -> Result<u64> {
    let id = NEXT.fetch_add(1, Ordering::Relaxed);
    batches()
        .lock()
        .unwrap()
        .insert(id, Arc::new(Batch::new()?));
    Ok(id)
}
pub fn end_batch(id: u64) {
    let batch = batches().lock().unwrap().remove(&id);
    if let Some(batch) = batch {
        let _ = std::thread::Builder::new()
            .name("concertina-upload-close".into())
            .spawn(move || {
                if let Ok(mut session) = batch.session.lock() {
                    batch.runtime.block_on(session.close());
                }
            });
    }
}

pub fn create(value: Value, receiving: bool, document: Option<File>) -> Result<u64> {
    let endpoint = Endpoint::new(
        value["endpoint"]
            .as_str()
            .context("File transfer server missing")?,
        Duration::from_secs(10),
    )?;
    let field = |key: &str| {
        value[key]
            .as_str()
            .filter(|v| !v.is_empty())
            .map(str::to_owned)
            .with_context(|| format!("File transfer {key} missing"))
    };
    let session = field("session")?;
    let block = field("block")?;
    let route = value["route"].as_str().unwrap_or_default().to_owned();
    let file = match document {
        Some(file) => LocalFile::Document(file),
        None => LocalFile::Staged(field("path")?.into()),
    };
    let max_bytes = value["max_bytes"].as_u64().unwrap_or(0);
    let reference = field("ref")?;
    let archive = if value["archive"] == true {
        Some(if receiving {
            files::Archive::Download {
                paths: serde_json::from_value(value["paths"].clone())?,
                max_bytes,
            }
        } else {
            files::Archive::Upload {
                directory: field("directory")?,
                roots: value["roots"].as_u64().context("Missing root count")?,
                entries: value["entries"].as_u64().context("Missing entry count")?,
                size: value["size"].as_u64().context("Missing content size")?,
            }
        })
    } else {
        None
    };
    let name = if archive.is_none() {
        field(if receiving { "source" } else { "name" })?
    } else {
        String::new()
    };
    let batch = value["batch"]
        .as_u64()
        .filter(|id| *id != 0)
        .map(|id| {
            batches()
                .lock()
                .unwrap()
                .get(&id)
                .cloned()
                .context("Upload batch closed")
        })
        .transpose()?;
    let state = Arc::new(JobStatus::new(upload::status(Phase::Preparing, 0, 0, "")));
    let shared = state.clone();
    let (tx, rx) = oneshot::channel();
    let id = NEXT.fetch_add(1, Ordering::Relaxed);
    let mut registry = jobs()
        .lock()
        .map_err(|_| anyhow::anyhow!("File transfer registry unavailable"))?;
    anyhow::ensure!(
        registry.values().filter(|job| job.receiving == receiving).count() < 3,
        "Three transfers in this direction are already running"
    );
    let worker = std::thread::Builder::new()
        .name(
            if receiving {
                "concertina-download"
            } else {
                "concertina-upload"
            }
            .into(),
        )
        .spawn(move || {
            let result =
                std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> Result<()> {
                    let grouped = batch.is_some();
                    let standalone;
                    let batch = match batch.as_deref() {
                        Some(batch) => batch,
                        None => {
                            standalone = Batch::new()?;
                            &standalone
                        }
                    };
                    let runtime = &batch.runtime;
                    let last = std::cell::Cell::new(None::<(Phase, std::time::Instant)>);
                    let counts = std::cell::Cell::new((0, 0));
                    let progress = |phase, sent, total| {
                        counts.set((sent, total));
                        if last.get().is_some_and(|(p, time)| {
                            p == phase && time.elapsed() < Duration::from_millis(100)
                        }) && sent != total
                        {
                            return;
                        }
                        last.set(Some((phase, std::time::Instant::now())));
                        shared.set(upload::status(phase, sent, total, ""));
                    };
                    let (phase, error) = if let Some(archive) = archive {
                        let LocalFile::Staged(path) = file else {
                            anyhow::bail!("An archive requires a staging file");
                        };
                        let transfer = files::Transfer {
                            endpoint,
                            session: &session,
                            pane: &block,
                            route: &route,
                            reference: &reference,
                            staged: &path,
                            archive,
                        };
                        runtime.block_on(transfer.run(rx, progress))
                    } else if receiving {
                        runtime.block_on(download::download(
                            download::Request {
                                endpoint,
                                session: &session,
                                block: &block,
                                route: &route,
                                max_bytes,
                                destination: file,
                                source: &name,
                                reference: &reference,
                            },
                            rx,
                            progress,
                        ))
                    } else {
                        runtime.block_on(upload::upload_in_session(
                            &mut batch.session.lock().unwrap(),
                            Request {
                                endpoint,
                                session: &session,
                                block: &block,
                                route: &route,
                                file,
                                name: &name,
                                reference: &reference,
                            },
                            rx,
                            progress,
                        ))
                    };
                    if !receiving && !grouped {
                        runtime.block_on(batch.session.lock().unwrap().close());
                    }
                    let (sent, total) = counts.get();
                    shared.set(upload::status(phase, sent, total, &error));
                    Ok(())
                }));
            let error = match result {
                Ok(Ok(())) => None,
                Ok(Err(error)) => Some(error.to_string()),
                Err(_) => Some("File transfer worker failed".into()),
            };
            if let Some(error) = error {
                let phase = if receiving {
                    Phase::Failed
                } else {
                    Phase::Uncertain
                };
                shared.set(upload::status(phase, 0, 0, &error));
            }
        });
    worker.context("Could not start file transfer worker")?;
    registry.insert(
        id,
        Job {
            state,
            cancel: tx,
            receiving,
        },
    );
    Ok(id)
}
pub fn poll(id: u64) -> Value {
    wait(id, 0)
}
pub fn wait(id: u64, after: u64) -> Value {
    let state = jobs().lock().unwrap().get(&id).map(|job| job.state.clone());
    state.map_or_else(
        || json!({"phase":"failed","error":"File transfer is closed"}),
        |s| s.wait(after),
    )
}
pub fn destroy(id: u64) {
    if let Ok(mut jobs) = jobs().lock()
        && let Some(job) = jobs.remove(&id)
    {
        job.state.close();
        let _ = job.cancel.send(());
    }
}

#[test]
fn independent_transfers_have_separate_direction_budgets() {
    let start = |receiving| create(json!({
        "endpoint":"http://127.0.0.1:1","session":"s","block":"b","path":"unused",
        "ref":"test","source":"/file","name":"file"
    }), receiving, None);
    let first = start(false).unwrap();
    let second = start(false).unwrap();
    let third = start(false).unwrap();
    assert!(start(false).is_err());
    let download = start(true).unwrap();
    destroy(second);
    let replacement = start(false).unwrap();
    for id in [first, third, download, replacement] {
        destroy(id);
    }
}
