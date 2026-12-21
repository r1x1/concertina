//! Capture output without joining a session or touching its focus, grid or ownership.
use crate::blocks;
use anyhow::{Context, Result, ensure};
use concertina_core::{
    control::{Control, RpcError},
    transport::Endpoint,
};
use jni::{
    JNIEnv,
    objects::{JClass, JString},
    sys::jstring,
};
use serde_json::{Value, json};
use std::time::Duration;

const RECENT: usize = 48 * 1024;
const LIMIT: usize = 1024 * 1024;
const CHUNK: usize = 192 * 1024;
const MIN_AREA: u64 = 37;

fn items(value: &Value) -> impl Iterator<Item = &Value> {
    value.as_array().into_iter().flatten()
}

pub(crate) fn placed<'a>(view: &'a Value, id: &str) -> Option<(&'a Value, &'a Value)> {
    for window in items(&view["windows"]) {
        for layer in items(&window["layers"]) {
            if let Some(block) =
                items(&layer["blocks"]).find(|b| b["block_id"] == id && blocks::placed(b))
            {
                return Some((window, block));
            }
        }
    }
    None
}

// A notification can outlive a tab transfer. Only follow the same immutable
// block ID on the same server. Never substitute a session's focused pane.
async fn locate(
    control: &mut Control,
    sessions: &Value,
    session: &str,
    id: &str,
) -> Result<Option<Value>> {
    let mut ids = items(sessions)
        .filter_map(|s| s["session_id"].as_str())
        .collect::<Vec<_>>();
    ids.sort_by_key(|candidate| *candidate != session);
    let mut partial = false;
    for chunk in ids.split_inclusive(|candidate| *candidate == session) {
        for batch in chunk.chunks(8) {
            let calls = batch
                .iter()
                .map(|s| ("session.view".into(), json!({"session_id":s})))
                .collect();
            for (expected, result) in batch.iter().zip(control.read_batch(calls).await?) {
                match result {
                    Ok(view) if view["session_id"] == **expected && placed(&view, id).is_some() => {
                        return Ok(Some(view));
                    }
                    Ok(_) => (),
                    Err(_) => partial = true,
                }
            }
        }
    }
    ensure!(!partial, "Some session views are unavailable");
    Ok(None)
}

fn supports_area(revision: u64, description: &Value) -> bool {
    // A newer session server can proxy a terminal that ignores area entirely.
    revision >= MIN_AREA
        && description["api"]["methods"]["format"]["input_schema"]["properties"]["area"].is_object()
}

fn point(tag: &str, x: u64, y: u64) -> Value {
    json!({"tag":tag, "x":x, "y":y})
}

// UI coordinates are one-based and inclusive. Never downgrade an explicit
// region to a whole-transcript request, even after a resize or a reconnect.
fn region(request: &Value, size: &Value, supported: bool) -> Result<Option<Value>> {
    let scope = request["scope"].as_str().context("Missing capture area")?;
    if matches!(scope, "recent" | "all") {
        return Ok(None);
    }
    ensure!(supported, "Area unavailable");
    if scope == "screen" {
        return Ok(Some(json!({"from":point("active",0,0)})));
    }
    if scope == "cursor" {
        return Ok(Some(json!({"to":"cursor"})));
    }
    let field = |key: &str| {
        request[key]
            .as_u64()
            .and_then(|n| n.checked_sub(1))
            .filter(|n| *n <= i32::MAX as u64)
            .context("Invalid coordinate")
    };
    let top = field("firstRow")?;
    let bottom = field("lastRow")?;
    ensure!(top <= bottom, "Row order changed");
    let columns = size["columns"]
        .as_u64()
        .filter(|n| *n > 0)
        .context("Missing columns")?;
    if scope == "history" {
        return Ok(Some(
            json!({"from":point("history",0,top),"to":point("history",columns-1,bottom)}),
        ));
    }
    let left = field("firstColumn")?;
    let right = field("lastColumn")?;
    ensure!(
        scope == "rectangle"
            && left <= right
            && right < columns
            && bottom < size["rows"].as_u64().unwrap_or(0),
        "Rectangle outside the live grid"
    );
    Ok(Some(
        json!({"from":point("active",left,top),"to":point("active",right,bottom),"rectangle":true}),
    ))
}

fn matching_chunk(part: &Value, id: u64, total: u64) -> Result<&str> {
    ensure!(
        id != 0 && part["id"] == id && part["total"] == total,
        "Capture changed"
    );
    part["data"]
        .as_str()
        .filter(|s| !s.is_empty())
        .context("Incomplete capture")
}

// A blob_read offset is in bytes, even though max_bytes counts JSON-escaped
// bytes. Use only the ID returned for this exact result. Zero means "latest".
async fn collect(
    control: &mut Control,
    session: &str,
    id: &str,
    response: &Value,
    limit: usize,
) -> Result<(String, bool)> {
    let first = response["content"].as_str().context("Missing capture")?;
    let total = response["total"].as_u64().unwrap_or(first.len() as u64);
    let partial = total > limit as u64;
    ensure!(total >= first.len() as u64, "Invalid capture length");
    if total == first.len() as u64 {
        ensure!(
            response["id"].is_null() && response["eof"] != false,
            "Incomplete capture"
        );
        let mut start = first.len().saturating_sub(limit);
        while !first.is_char_boundary(start) {
            start += 1;
        }
        return Ok((first[start..].to_owned(), partial));
    }
    let blob = response["id"]
        .as_u64()
        .filter(|n| *n != 0)
        .context("Missing capture ID")?;
    let mut output = if partial {
        String::new()
    } else {
        first.to_owned()
    };
    let mut offset = if partial {
        total - limit as u64
    } else {
        first.len() as u64
    };
    let mut skips = 0;
    for _ in 0..48 {
        let part = control
            .renderer(
                session,
                id,
                "blob_read",
                json!({
                    "id":blob,"offset":offset,"max_bytes":CHUNK
                }),
            )
            .await?;
        let text = matching_chunk(&part, blob, total)?;
        // A seek into the middle of a UTF-8 scalar produces replacement
        // characters whose encoded length would make the next offset wrong.
        if partial && output.is_empty() && text.starts_with('�') && skips < 3 {
            offset += 1;
            skips += 1;
            continue;
        }
        ensure!(
            text.len() as u64 <= total - offset && output.len() + text.len() <= limit,
            "Invalid capture chunk length"
        );
        offset += text.len() as u64;
        output.push_str(text);
        if part["eof"] == true {
            ensure!(offset == total, "Incomplete capture");
            return Ok((output, partial));
        }
        ensure!(offset < total, "Missing end of capture");
    }
    anyhow::bail!("Too many capture chunks")
}

async fn capture(control: &mut Control, request: &Value) -> Result<Value> {
    let required = |key: &str| {
        request[key]
            .as_str()
            .filter(|s| !s.is_empty())
            .context("Missing capture field")
    };
    let id = required("block")?;
    let session = required("session")?;
    let format = required("format")?;
    ensure!(matches!(format, "text" | "html" | "vt"), "Invalid format");
    let list = control
        .call("session.attach_all", json!({"event_scope":"session"}))
        .await?;
    let Some(view) = locate(control, &list["sessions"], session, id).await? else {
        return Ok(json!({"status":"gone"}));
    };
    let session = view["session_id"].as_str().context("Missing session")?;
    let (window, block) = placed(&view, id).context("Missing pane")?;
    if !blocks::ready(block, control.revision()) {
        return Ok(
            json!({"status":"unsupported","details":blocks::describe(block,control.revision())}),
        );
    }
    let mut calls = vec![
        (
            "session.describe_block".into(),
            json!({"session_id":session,"block_id":id}),
        ),
        ("session.list_clients".into(), json!({"session_id":session})),
        control.renderer_call(session, id, "size", json!({})),
    ];
    if block["host"].is_string() {
        calls.push(("hosts.list".into(), json!({})));
    }
    let mut metadata = control.read_batch(calls).await?.into_iter();
    let mut next = || metadata.next().and_then(Result::ok).unwrap_or_default();
    let description = next();
    let clients = next();
    let size = next();
    let hosts = next();
    let info = &description["block"];
    let areas = info["block_id"] == id
        && info["host"] == block["host"]
        && supports_area(control.revision(), &description);
    let Ok(area) = region(request, &size, areas) else {
        return Ok(json!({"status": if areas {"range"} else {"noArea"}}));
    };
    let recent = request["scope"] == "recent";
    let limit = if recent { RECENT } else { LIMIT };
    let mut args = json!({"format":format,"max_bytes":limit.min(CHUNK),"trim":true});
    if let Some(area) = &area {
        args["area"] = area.clone();
    }
    let response = match control.renderer(session, id, "format", args).await {
        Ok(value) => value,
        Err(error) => {
            return Ok(
                json!({"status":match error.downcast_ref::<RpcError>().map(|e| e.code.as_str()) {
                    Some("bad_request") if area.is_some() => "range",
                    Some("method_not_found" | "revision_too_low" | "not_supported" | "block_unavailable") => "unsupported",
                    Some("not_found" | "session_not_found") => "gone",
                    _ => "unavailable",
                }}),
            );
        }
    };
    let (content, partial) = collect(control, session, id, &response, limit).await?;
    if partial && format != "text" {
        return Ok(json!({"status":"tooLarge"}));
    }
    let owner = info["owner"]
        .as_str()
        .or_else(|| block["owner"].as_str())
        .unwrap_or_default();
    let client = items(&clients["clients"]).find(|c| c["client_id"] == owner);
    let name = client.and_then(|c| {
        c["label"]
            .as_str()
            .filter(|s| !s.is_empty())
            .or(c["info"]["name"].as_str())
    });
    let host = items(&hosts["hosts"])
        .find(|h| h["id"] == block["host"])
        .and_then(|h| h["label"].as_str());
    Ok(json!({
        "status":"ok","session":session,"sessionLabel":view["label"],"window":window["window_id"],
        "windowLabel":window["label"],"block":id,"blockLabel":blocks::label(block),
        "host":block["host"],"hostLabel":host,"owner":owner,"ownerLabel":name,
        "columns":size["columns"],"rows":size["rows"],"areas":areas,
        "partial":partial,"content":content,
    }))
}

pub(crate) async fn inspect(request: &Value) -> Result<Value> {
    let endpoint = Endpoint::new(
        request["endpoint"].as_str().context("Missing server")?,
        Duration::from_secs(8),
    )?;
    tokio::time::timeout(Duration::from_secs(18), async {
        let mut control = Control::connect_reader(endpoint).await?;
        let result = capture(&mut control, request).await;
        let _ = tokio::time::timeout(Duration::from_secs(1), control.close()).await;
        result
    })
    .await
    .context("Capture timed out")?
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_inspectPane(
    mut env: JNIEnv,
    _class: JClass,
    request: JString,
) -> jstring {
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> Result<Value> {
        let input: String = env.get_string(&request)?.into();
        tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()?
            .block_on(inspect(&serde_json::from_str(&input)?))
    }));
    let response = match result {
        Ok(Ok(value)) => value,
        _ => json!({"status":"unavailable"}),
    };
    crate::string(&mut env, response.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn partial_reads_require_the_actual_panes_schema_and_revision() {
        let schema =
            json!({"api":{"methods":{"format":{"input_schema":{"properties":{"area":{}}}}}}});
        assert!(!supports_area(31, &schema));
        assert!(!supports_area(
            57,
            &json!({"api":{"methods":{"format":{}}}})
        ));
        assert!(supports_area(37, &schema));
        for scope in ["screen", "cursor", "history", "rectangle", "unknown"] {
            assert!(region(&json!({"scope":scope}), &Value::Null, false).is_err());
        }
        assert!(
            region(&json!({"scope":"recent"}), &Value::Null, false)
                .unwrap()
                .is_none()
        );
    }

    #[test]
    fn one_based_capture_coordinates_cannot_expand_to_the_whole_terminal() {
        let size = json!({"columns":80,"rows":24});
        let mut request =
            json!({"scope":"rectangle","firstRow":2,"lastRow":24,"firstColumn":1,"lastColumn":2});
        assert_eq!(
            region(&request, &size, true).unwrap().unwrap(),
            json!({"from":{"tag":"active","x":0,"y":1},"to":{"tag":"active","x":1,"y":23},"rectangle":true})
        );
        for (name, value) in [
            ("firstRow", 0),
            ("lastRow", 1),
            ("lastRow", 25),
            ("firstColumn", 3),
            ("lastColumn", 81),
        ] {
            let mut invalid = request.clone();
            invalid[name] = json!(value);
            assert!(region(&invalid, &size, true).is_err());
        }
        request["scope"] = json!("history");
        assert_eq!(
            region(&request, &size, true).unwrap().unwrap(),
            json!({"from":{"tag":"history","x":0,"y":1},"to":{"tag":"history","x":79,"y":23}})
        );
    }

    #[test]
    fn never_read_the_latest_blob_or_append_a_different_result() {
        let chunk = json!({"id":17,"total":100,"data":"🛠"});
        assert_eq!(matching_chunk(&chunk, 17, 100).unwrap().len(), 4);
        assert!(matching_chunk(&chunk, 18, 100).is_err());
        assert!(matching_chunk(&chunk, 17, 101).is_err());
        assert!(matching_chunk(&json!({"id":0,"total":100,"data":"x"}), 0, 100).is_err());
        assert!(matching_chunk(&json!({"id":17,"total":100,"data":""}), 17, 100).is_err());
    }
}
