use anyhow::{Context, Result};
use concertina_core::{control::Control, files, transport::Endpoint};
use jni::{
    JNIEnv,
    objects::{JClass, JString},
    sys::jstring,
};
use serde_json::{Value, json};
use std::time::Duration;

/// Dates are optional. Without them the listing is still usable by name.
async fn add_dates(control: &mut Control, session: &str, route: &str, listing: &mut Value) {
    let Some(path) = listing["path"].as_str().filter(|_| listing["status"] == "ok") else { return };
    if listing["entries"].as_array().is_none_or(Vec::is_empty) { return; }
    let Ok(times) = files::modified_times(control, session, route, path).await else {
        listing["undated"] = json!(true);
        return;
    };
    for entry in listing["entries"].as_array_mut().into_iter().flatten() {
        if let Some(time) = entry["name"].as_str().and_then(|name| times.get(name)) {
            entry["modified"] = json!(time);
        }
    }
}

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
    let mut result = files::list_dir(&mut control, session, pane, &path, required("prefix")?).await;
    if value["modified"] == true && let Ok(listing) = &mut result {
        add_dates(&mut control, session, value["route"].as_str().unwrap_or_default(), listing).await;
    }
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

#[cfg(test)]
mod tests {
    use super::*;

    /// REX_TEST_SESSION needs a shell pane. REX_TEST_DIR is a folder on that server with at least one entry.
    #[tokio::test]
    #[ignore]
    async fn live_file_dates_cover_the_listing_and_leave_no_pane() {
        let var = |name| std::env::var(name).unwrap_or_else(|_| panic!("set {name}"));
        let (server, session, path) = (var("REX_TEST_SERVER"), var("REX_TEST_SESSION"), var("REX_TEST_DIR"));
        let endpoint = Endpoint::new(&server, Duration::from_secs(10)).unwrap();
        let mut control = Control::connect_reader(endpoint).await.unwrap();
        control.attach(&session).await.unwrap();
        let view = control.call("session.view", json!({"session_id":session})).await.unwrap().to_string();
        let start = view.find("\"block:").expect("a pane in the session") + 1;
        let block = view[start..].split('"').next().unwrap();
        let mut request = json!({"endpoint":server,"session":session,"block":block,"path":path,"prefix":""});
        let plain = list(&request).await.unwrap();
        assert!(plain["entries"][0]["modified"].is_null());
        request["modified"] = json!(true);
        let dated = list(&request).await.unwrap();
        assert!(dated["undated"].is_null());
        assert_eq!(plain["entries"].as_array().unwrap().len(), dated["entries"].as_array().unwrap().len());
        for entry in dated["entries"].as_array().unwrap() {
            assert!(entry["modified"].is_i64(), "{entry}");
        }
        let after = control.call("session.view", json!({"session_id":session})).await.unwrap();
        assert_eq!(after.to_string().matches("\"block:").count(), view.matches("\"block:").count());
        request["path"] = json!("/nowhere");
        assert_eq!(list(&request).await.unwrap()["status"], "missing");
    }
}
