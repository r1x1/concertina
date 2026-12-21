use anyhow::{Context, Result};
use concertina_core::{control::Control, files, transport::Endpoint};
use jni::{
    JNIEnv,
    objects::{JClass, JString},
    sys::jstring,
};
use serde_json::{Value, json};
use std::time::Duration;

async fn list(value: &Value) -> Result<Value> {
    let required = |key: &str| value[key].as_str().context("Missing listing field");
    let endpoint = Endpoint::new(required("endpoint")?, Duration::from_secs(10))?;
    let (session, pane) = (required("session")?, required("block")?);
    let mut control = Control::connect_reader(endpoint).await?;
    control.attach(session).await?;
    control.verify_route(session, pane, value["route"].as_str().unwrap_or_default()).await?;
    let mut path = required("path")?.to_owned();
    // Rex on Windows sees the cwd of wsl.exe. Resolve OSC 7 directly, never
    // expand an abbreviated home from the pane's display title.
    if path.is_empty()
        && let Some(root) = value["wslRoot"].as_str()
        && let Some(cwd) = crate::shell_directory::reported(&mut control, session, pane, true).await
        && cwd.starts_with('/')
        && !cwd.starts_with("//")
        && !cwd.contains([':', '\\'])
        && !cwd.split('/').any(|part| matches!(part, "." | ".."))
    {
        path = format!("{}{}", root, cwd[1..].replace('/', "\\"));
    }
    let result = files::list_dir(&mut control, session, pane, &path, required("prefix")?).await;
    let _ = tokio::time::timeout(Duration::from_secs(2), control.close()).await;
    result
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_listDirectory(
    mut env: JNIEnv,
    _class: JClass,
    request: JString,
) -> jstring {
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> Result<Value> {
        let request: String = env.get_string(&request)?.into();
        let runtime = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()?;
        runtime.block_on(list(&serde_json::from_str(&request)?))
    }));
    let reply = match result {
        Ok(Ok(reply)) => reply,
        Ok(Err(error)) if files::unsupported(&error) => json!({"status":"unsupported"}),
        _ => json!({"status":"unavailable"}),
    };
    crate::string(&mut env, reply.to_string())
}
