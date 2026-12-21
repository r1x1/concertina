use anyhow::{Context, Result, ensure};
use concertina_core::{forward, transport::Endpoint};
use futures_util::FutureExt;
use serde_json::{Value, json};
use std::{
    collections::HashMap,
    sync::{
        Arc, Mutex, OnceLock,
        atomic::{AtomicU64, Ordering},
    },
    time::Duration,
};
use tokio::{
    runtime::{Builder, Handle},
    sync::oneshot,
};

// All listeners and relays share one event loop, including during reconnects.
fn runtime() -> Result<&'static Handle> {
    static RUNTIME: OnceLock<Result<Handle, std::io::Error>> = OnceLock::new();
    RUNTIME
        .get_or_init(|| {
            let runtime = Builder::new_current_thread().enable_all().build()?;
            let handle = runtime.handle().clone();
            std::thread::Builder::new()
                .name("concertina-forwards".into())
                .spawn(move || runtime.block_on(std::future::pending::<()>()))?;
            Ok(handle)
        })
        .as_ref()
        .map_err(|e| anyhow::anyhow!("Forward runtime unavailable: {e}"))
}

struct Job {
    state: Arc<crate::job_status::JobStatus>,
    cancel: oneshot::Sender<()>,
}
static JOBS: OnceLock<Mutex<HashMap<u64, Job>>> = OnceLock::new();
static NEXT: AtomicU64 = AtomicU64::new(1);
fn jobs() -> &'static Mutex<HashMap<u64, Job>> {
    JOBS.get_or_init(|| Mutex::new(HashMap::new()))
}
pub fn create(value: Value) -> Result<u64> {
    let field = |key: &str| {
        value[key]
            .as_str()
            .filter(|s| !s.is_empty())
            .map(str::to_owned)
            .with_context(|| format!("Forward {key} missing"))
    };
    let endpoint = Endpoint::new(&field("endpoint")?, Duration::from_secs(10))?;
    let port = value["port"]
        .as_u64()
        .filter(|p| *p > 0 && *p <= 65535)
        .context("Enter a port from 1 to 65535")? as u16;
    let local_port = value["local_port"].as_u64().unwrap_or(0);
    ensure!(local_port <= 65535, "Invalid local port");
    let lifetime = match value
        .get("lifetime")
        .map(|v| v.as_str().unwrap_or_default())
    {
        None | Some("saved") => forward::Lifetime::Saved,
        Some("browser") => forward::Lifetime::Browser,
        Some("callback") => forward::Lifetime::Callback,
        _ => anyhow::bail!("Invalid forward lifetime"),
    };
    let request = forward::Request {
        endpoint,
        session: field("session")?,
        route: value["route"].as_str().unwrap_or_default().into(),
        host: field("host")?,
        port,
        local_port: local_port as u16,
        id: field("id")?,
    };
    ensure!(
        request.id.len() <= 64 && request.host.len() <= 253,
        "Forward address is too long"
    );
    let id = NEXT.fetch_add(1, Ordering::Relaxed);
    let state = Arc::new(crate::job_status::JobStatus::new(
        json!({"phase":"connecting"}),
    ));
    let shared = state.clone();
    let (cancel, rx) = oneshot::channel();
    let mut registry = jobs()
        .lock()
        .map_err(|_| anyhow::anyhow!("Forward registry unavailable"))?;
    ensure!(registry.len() < 64, "All forward slots are in use");
    runtime()?.spawn(async move {
        let result = std::panic::AssertUnwindSafe(forward::run_with_lifetime(
            request,
            lifetime,
            rx,
            |value| {
                shared.set(value);
            },
        ))
        .catch_unwind()
        .await;
        let error: Option<String> = match result {
            Ok(Ok(())) => None,
            Ok(Err(e)) => {
                let busy = e.chain().any(|cause| {
                    cause.downcast_ref::<std::io::Error>().is_some_and(|io| {
                        matches!(
                            io.kind(),
                            std::io::ErrorKind::AddrInUse | std::io::ErrorKind::PermissionDenied
                        )
                    })
                });
                shared.set(json!({"phase":"failed","error":e.to_string(),"port_unavailable":busy}));
                return;
            }
            Err(_) => Some("Forward worker failed".into()),
        };
        if let Some(error) = error {
            shared.set(json!({"phase":"failed","error":error}));
        }
    });
    registry.insert(id, Job { state, cancel });
    Ok(id)
}
pub fn poll(id: u64) -> Value {
    wait(id, 0)
}
pub fn wait(id: u64, after: u64) -> Value {
    let state = jobs().lock().unwrap().get(&id).map(|job| job.state.clone());
    let Some(state) = state else {
        return json!({"phase":"failed","error":"Forward is closed"});
    };
    state.wait(after)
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
fn an_unknown_lifetime_cannot_start_a_saved_forward() {
    for value in [json!(null), json!("unsupported"), json!(true)] {
        assert!(
            create(
                json!({"endpoint":"http://127.0.0.1:1","session":"s","id":"callback",
            "host":"127.0.0.1","port":5000,"lifetime":value})
            )
            .is_err()
        );
    }
}

#[test]
fn ninth_forward_can_run_and_stop_independently() {
    let handles: Vec<_> = (0..9)
        .map(|n| {
            create(json!({"endpoint":"http://127.0.0.1:1",
        "session":"s","host":"localhost","port":8080,"id":n.to_string()}))
            .unwrap()
        })
        .collect();
    for handle in handles {
        assert!(jobs().lock().unwrap().contains_key(&handle));
        destroy(handle);
    }
}
