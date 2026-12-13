//! The control stream and both passive readers feed the same per-pane snapshot.
//! A poll can finish after an event or a newer poll on the other connection.
use serde_json::{Value, json};

#[derive(Default)]
pub(crate) struct Metadata {
    pub process: Value,
    pub status: Value,
    pub title: Value,
    process_at: u64,
    status_at: u64,
    title_at: u64,
}

impl Metadata {
    pub fn merge(&mut self, snapshot: &Value, started: u64) {
        if started >= self.process_at && snapshot["process"].is_object() {
            self.process = snapshot["process"].clone();
            self.process_at = started;
        }
        if started >= self.status_at && snapshot["status"].is_object() {
            self.status = snapshot["status"].clone();
            if self.status["records"].is_null() {
                self.status["records"] = json!([]);
            }
            self.status_at = started;
        }
        if started >= self.title_at && snapshot["title"].is_object() {
            self.title = snapshot["title"].clone();
            self.title_at = started;
        }
    }

    // False requests a targeted read when the event lacks enough evidence.
    pub fn event(&mut self, name: &str, payload: &Value, serial: u64) -> bool {
        match name {
            "program_status_changed" => {
                let record = &payload["record"];
                let Some(id) = payload["id"].as_str() else {
                    return false;
                };
                if record["id"].as_str().unwrap_or("") != id || !record["state"].is_string() {
                    return false;
                }
                let Some(records) = self.status["records"].as_array_mut() else {
                    return false;
                };
                if let Some(old) = records
                    .iter_mut()
                    .find(|r| r["id"].as_str().unwrap_or("") == id)
                {
                    *old = record.clone();
                } else if records.len() < 64 {
                    records.push(record.clone());
                } else {
                    return false;
                }
                self.status_at = serial;
                // Empty panes are scanned without process/title queries. Verify
                // the first live owner before showing a working or blocked task.
                !record["owner"].is_object()
                    || self.process.is_object()
                    || matches!(record["state"].as_str(), Some("done" | "error"))
            }
            "program_status_removed" => {
                let Some(ids) = payload["ids"]
                    .as_array()
                    .filter(|ids| !ids.is_empty() && ids.iter().all(Value::is_string))
                else {
                    return false;
                };
                let Some(records) = self.status["records"].as_array_mut() else {
                    return false;
                };
                records.retain(|record| {
                    !ids.iter()
                        .any(|id| *id == record["id"].as_str().unwrap_or(""))
                });
                self.status_at = serial;
                true
            }
            "process_changed" | "child_exited" => {
                if name == "process_changed" && payload.get("foreground").is_none() {
                    return false;
                }
                self.process = if name == "child_exited" {
                    json!({})
                } else {
                    payload.clone()
                };
                self.process_at = serial;
                self.status.is_object()
            }
            "title_changed" => {
                self.title = payload.clone();
                self.title_at = serial;
                true
            }
            _ => false,
        }
    }
}
