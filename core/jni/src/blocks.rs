//! A placed Rex block exists independently of whether the phone can draw it.
use concertina_core::control::BLOCK_UI_API_REVISION;
use serde_json::{Value, json};

pub const SHELL: &str = "com.superlogical.terminal";
pub const BROWSER: &str = "com.superlogical.fs.browser";

/// Session views normally convey placement by membership in a layer. Never
/// promote a detached transfer or tunnel helper into the workspace.
pub fn placed(block: &Value) -> bool {
    block["block_id"].as_str().is_some_and(|id| !id.is_empty())
        && (block["placement"].is_null() || block["placement"] == "placed")
}

/// Look up the original window and pane in a Rex session view.
pub fn find_placed<'a>(view: &'a Value, id: &str) -> Option<(&'a Value, &'a Value)> {
    for window in view["windows"].as_array()? {
        for layer in window["layers"].as_array().into_iter().flatten() {
            if let Some(block) = layer["blocks"]
                .as_array()
                .into_iter()
                .flatten()
                .find(|b| b["block_id"] == id && placed(b))
            {
                return Some((window, block));
            }
        }
    }
    None
}

fn terminal(block: &Value, revision: u64) -> bool {
    match block["ui"].as_array() {
        Some(ui) => ui.iter().any(|kind| kind == "terminal"),
        None => revision < BLOCK_UI_API_REVISION && block["creator_name"] == SHELL,
    }
}

pub fn ready(block: &Value, revision: u64) -> bool {
    placed(block) && terminal(block, revision) && block["availability"].is_null()
}

/// Shared by foreground windows and the passive catalog. Keep host (a routing
/// record) separate from host_id (a filesystem identity).
pub fn describe(block: &Value, revision: u64) -> Value {
    let mut info = json!({"creator":block["creator_name"], "terminal":terminal(block,revision)});
    for (source, dest) in [
        ("flavor", "flavor"),
        ("owner", "owner"),
        ("host", "host"),
        ("host_id", "hostId"),
        ("ui", "ui"),
        ("availability", "availability"),
        ("drag", "drag"),
        ("drop", "drop"),
    ] {
        if !block[source].is_null() {
            info[dest] = block[source].clone();
        }
    }
    info
}

pub fn label(block: &Value) -> &str {
    block["label"]
        .as_str()
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| {
            if block["flavor"] == BROWSER {
                "File browser"
            } else if block["creator_name"] == SHELL {
                "Terminal"
            } else {
                block["flavor"]
                    .as_str()
                    .or_else(|| block["creator_name"].as_str())
                    .unwrap_or("Pane")
            }
        })
}

pub fn find<'a>(windows: &'a Value, id: &str) -> Option<&'a Value> {
    windows
        .as_array()?
        .iter()
        .flat_map(|w| w["blocks"].as_array().into_iter().flatten())
        .find(|b| b["id"] == id)
}

pub fn renderable(item: &Value) -> bool {
    // Snapshots from older app versions lack the optional details.
    item["details"]["terminal"] != false && item["details"]["availability"].is_null()
}

pub fn shell(item: &Value) -> bool {
    renderable(item)
        && item["details"]["creator"]
            .as_str()
            .is_none_or(|c| c == SHELL)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ui_order_and_availability_are_independent_of_placement() {
        let mut block = json!({"block_id":"a","creator_name":SHELL});
        assert!(ready(&block, 46));
        assert!(!ready(&block, 47));
        block["creator_name"] = json!("example.browser");
        block["ui"] = json!(["future", "terminal"]);
        block["host"] = json!("host:record");
        block["host_id"] = json!("filesystem");
        assert!(ready(&block, 57));
        let details = describe(&block, 57);
        assert_eq!(details["host"], "host:record");
        assert_eq!(details["hostId"], "filesystem");
        assert!(!shell(&json!({"details":details})));
        for state in ["starting", "unavailable", "future"] {
            block["availability"] = json!({"state":state, "reason":"plugin_updating"});
            assert!(placed(&block));
            assert!(!ready(&block, 57));
            assert!(!renderable(&json!({"details":describe(&block,57)})));
        }
        block["availability"] = Value::Null;
        block["placement"] = json!("detached");
        assert!(!placed(&block));
        assert!(!ready(&block, 57));
    }
}
