//! Interactive client calls are scoped to one control connection. They never
//! enter the terminal input stream, the session cache or the background monitor.
use crate::{blocks, inspection};
use anyhow::{Context, Result};
use concertina_core::control::{BLOCK_HOST_API_REVISION, Control, PROMPT_API_REVISION, RpcError};
use serde_json::{Value, json};
use std::{
    collections::HashSet,
    sync::Arc,
    time::{Duration, SystemTime, UNIX_EPOCH},
};
use tokio::time::Instant;

const OPEN: &str = "client.url.open";
const MAX_PENDING: usize = 16;
const MAX_BYTES: usize = 2 * 1024 * 1024;

#[derive(Default)]
pub(crate) struct Requests {
    pending: Vec<Entry>,
    pub snapshot: Arc<Value>,
}

struct Entry {
    item: Value,
    deadline: Instant,
    bytes: usize,
}

fn nonempty(value: &Value) -> Option<&str> {
    value.as_str().filter(|s| !s.is_empty())
}

fn valid_prompt(prompt: &Value) -> bool {
    if nonempty(&prompt["title"]).is_none() {
        return false;
    }
    match prompt["kind"].as_str() {
        Some("input") => true,
        Some("pick") => {
            if prompt["multiple"] == true && prompt["allow_other"] == true {
                return false;
            }
            let Some(items) = prompt["items"].as_array() else {
                return prompt["items"].is_null();
            };
            let mut ids = HashSet::new();
            items.len() <= 2000
                && items
                    .iter()
                    .all(|item| nonempty(&item["id"]).is_some_and(|id| ids.insert(id)))
        }
        _ => false,
    }
}

/// Reconstruct a result from the choices in the live request. Display labels,
/// filtered positions and the order in which the user tapped are never IDs.
fn prompt_result(prompt: &Value, result: &Value) -> Option<Value> {
    if result.as_object()?.len() != 1 {
        return None;
    }
    if result["cancelled"] == true {
        return Some(json!({"cancelled":true}));
    }
    if let Some(text) = result["text"].as_str() {
        return (prompt["kind"] == "input" || prompt["allow_other"] == true)
            .then(|| json!({"text":text}));
    }
    let ids = result["ids"].as_array()?;
    if prompt["kind"] != "pick" || prompt["multiple"] != true && ids.len() != 1 {
        return None;
    }
    let selected = ids.iter().filter_map(Value::as_str).collect::<HashSet<_>>();
    if selected.len() != ids.len() {
        return None;
    }
    let ordered = prompt["items"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|item| item["id"].as_str())
        .filter(|id| selected.contains(id))
        .collect::<Vec<_>>();
    (ordered.len() == selected.len()).then(|| json!({"ids":ordered}))
}

fn failure(id: &str, code: &str) -> Value {
    let message = match code {
        "refused" => "The request was declined or its source is no longer available.",
        "internal" => "Concertina could not open the requested destination.",
        _ => "Concertina cannot perform this request.",
    };
    json!({"call_id":id,"error":{"code":code,"message":message}})
}

async fn answer(control: &mut Control, payload: Value) -> Result<Option<String>> {
    // Never echo server error text. It may include a URL or the submitted value.
    match control.call("client.reply", payload).await {
        Ok(_) => Ok(None),
        Err(error) => match error.downcast_ref::<RpcError>() {
            Some(rpc) => Ok(Some(rpc.code.clone())),
            None => Err(error.context("Failed to send a client response")),
        },
    }
}

fn requester(payload: &Value) -> Option<&str> {
    nonempty(&payload["requester"]["client_id"])
}

fn source_from_view(view: &Value, session: &str, block: &str, revision: u64) -> Option<Value> {
    if view["session_id"] != session {
        return None;
    }
    let (window, pane) = inspection::placed(view, block)?;
    if !pane["availability"].is_null()
        || !pane["host"].is_null()
            && (revision < BLOCK_HOST_API_REVISION || nonempty(&pane["host"]).is_none())
    {
        return None;
    }
    Some(
        json!({"session":session,"sessionLabel":view["label"],"window":window["window_id"],
        "windowLabel":window["label"],"block":block,"blockLabel":blocks::label(pane),
        "host":pane["host"],"creator":pane["creator_name"]}),
    )
}

// Rex authenticates the requester. It deliberately passes session_id and
// block_id through unchecked. Never default either one to the phone's focus.
async fn source(
    control: &mut Control,
    id: &str,
    session: &str,
    block: &str,
) -> Result<Option<Value>> {
    if id.is_empty() || session.is_empty() != block.is_empty() {
        return Ok(None);
    }
    let clients = match control.call("client.list", json!({})).await {
        Ok(data) => data,
        Err(error) if error.is::<RpcError>() => return Ok(None),
        Err(error) => return Err(error),
    };
    let Some(client) = clients["clients"]
        .as_array()
        .into_iter()
        .flatten()
        .find(|client| {
            client["client_id"] == id
                && (client["connection_state"].is_null()
                    || client["connection_state"] == "connected")
        })
    else {
        return Ok(None);
    };
    let mut origin = if session.is_empty() {
        json!({})
    } else {
        let view = match control
            .call("session.view", json!({"session_id":session}))
            .await
        {
            Ok(view) => view,
            Err(error) if error.is::<RpcError>() => return Ok(None),
            Err(error) => return Err(error),
        };
        let Some(origin) = source_from_view(&view, session, block, control.revision()) else {
            return Ok(None);
        };
        origin
    };
    origin["requester"] = json!(id);
    origin["name"] = client["info"]["name"].clone();
    origin["kind"] = client["info"]["kind"].clone();
    Ok(Some(origin))
}

fn ended(item: &Value, event: &Value, client_id: &str) -> bool {
    let payload = &event["payload"];
    match event["type"].as_str() {
        Some("client_prompt_ended") => {
            item["kind"] == "prompt" && item["callId"] == payload["call_id"]
        }
        // Rex serializes performs to each client. Outcome events have no call ID.
        Some("client_performed") => {
            item["kind"] == "open"
                && payload["client_id"] == client_id
                && payload["action"] == OPEN
                && requester(payload).is_some_and(|id| item["source"]["requester"] == id)
        }
        _ => false,
    }
}

impl Requests {
    fn changed(&mut self) {
        self.snapshot = Arc::new(Value::Array(
            self.pending
                .iter()
                .map(|entry| entry.item.clone())
                .collect(),
        ));
    }

    fn rejected(&mut self, index: usize, problem: &str) {
        let item = &mut self.pending[index].item;
        item["attempt"] = json!(item["attempt"].as_u64().unwrap_or_default() + 1);
        item["problem"] = json!(problem);
        self.changed();
    }

    pub fn deadline(&self) -> Option<Instant> {
        self.pending.iter().map(|entry| entry.deadline).min()
    }

    pub fn expire(&mut self) {
        let now = Instant::now();
        self.pending.retain(|entry| entry.deadline > now);
        self.changed();
    }

    pub async fn event(&mut self, control: &mut Control, event: &Value) -> Result<bool> {
        let kind = event["type"].as_str().unwrap_or_default();
        if matches!(kind, "client_prompt_ended" | "client_performed") {
            let before = self.pending.len();
            let client = control.client_id().unwrap_or_default();
            self.pending
                .retain(|entry| !ended(&entry.item, event, client));
            if self.pending.len() != before {
                self.changed();
                return Ok(true);
            }
            return Ok(false);
        }
        let payload = &event["payload"];
        let Some(id) = nonempty(&payload["call_id"]) else {
            return Ok(false);
        };
        if self.pending.iter().any(|entry| entry.item["callId"] == id) {
            return Ok(false);
        }
        let bytes = payload.to_string().len();
        if self.pending.len() >= MAX_PENDING
            || bytes + self.pending.iter().map(|p| p.bytes).sum::<usize>() > MAX_BYTES
        {
            answer(control, failure(id, "not_supported")).await?;
            return Ok(false);
        }
        let start = Instant::now();
        let (item, ttl) = match kind {
            "client_prompt_requested"
                if control.revision() >= PROMPT_API_REVISION
                    && valid_prompt(&payload["prompt"]) =>
            {
                let ms = payload["timeout_ms"]
                    .as_u64()
                    .unwrap_or(300_000)
                    .clamp(1, 3_600_000);
                let expires = SystemTime::now()
                    .duration_since(UNIX_EPOCH)
                    .unwrap_or_default()
                    .as_millis() as u64
                    + ms;
                (
                    json!({"kind":"prompt","callId":id,"action":payload["action"],
                    "prompt":payload["prompt"],"expiresAt":expires}),
                    ms,
                )
            }
            "client_perform_requested"
                if payload["action"] == OPEN && payload["args"]["url"].is_string() =>
            {
                let identity = requester(payload).unwrap_or_default();
                let session = payload["session_id"].as_str().unwrap_or_default();
                let block = payload["block_id"].as_str().unwrap_or_default();
                let Some(origin) = source(control, identity, session, block).await? else {
                    answer(control, failure(id, "refused")).await?;
                    return Ok(false);
                };
                // The sender's timeout is not present on the event. Retire the
                // request on client_performed, with the protocol maximum as a bound.
                (
                    json!({"kind":"open","callId":id,"action":OPEN,"source":origin,
                    "args":payload["args"]}),
                    30_000,
                )
            }
            _ => {
                // Includes client_call_requested. Never proxy an arbitrary RPC.
                answer(control, failure(id, "not_supported")).await?;
                return Ok(false);
            }
        };
        if control.events.iter().any(|event| {
            ended(
                &item,
                &event["payload"],
                control.client_id().unwrap_or_default(),
            )
        }) {
            return Ok(false);
        }
        self.pending.push(Entry {
            item,
            deadline: start + Duration::from_millis(ttl),
            bytes,
        });
        self.changed();
        Ok(true)
    }

    /// Recheck the original source after consent and before any Android effect.
    /// A screen left open across a move or a caller timeout confers no permission.
    pub async fn respond(
        &mut self,
        control: &mut Control,
        command: &Value,
    ) -> Result<Option<&'static str>> {
        let Some(id) = nonempty(&command["callId"]) else {
            return Ok(None);
        };
        let Some(index) = self.pending.iter().position(|p| p.item["callId"] == id) else {
            return Ok(None);
        };
        if self.pending[index].deadline <= Instant::now() {
            self.expire();
            return Ok(Some("The request expired."));
        }
        let item = &self.pending[index].item;
        let open = item["kind"] == "open";
        let payload = if command["type"] == "client_check" {
            let Some(nonce) = command["nonce"].as_u64().filter(|&n| n > 0 && open) else {
                return Ok(None);
            };
            let previous = &item["source"];
            let current = source(
                control,
                previous["requester"].as_str().unwrap_or_default(),
                previous["session"].as_str().unwrap_or_default(),
                previous["block"].as_str().unwrap_or_default(),
            )
            .await?;
            let still_live = self.pending[index].deadline > Instant::now()
                && !control
                    .events
                    .iter()
                    .any(|e| ended(item, &e["payload"], control.client_id().unwrap_or_default()));
            if still_live && current.as_ref() == Some(previous) {
                self.pending[index].item["verified"] = json!(nonce);
                self.changed();
                return Ok(None);
            }
            self.pending.remove(index);
            self.changed();
            if still_live {
                answer(control, failure(id, "refused")).await?;
            }
            return Ok(Some("The request changed or ended. Nothing was opened."));
        } else if let Some(code) = command["error"].as_str() {
            if !matches!(code, "not_supported" | "refused" | "internal") {
                return Ok(None);
            }
            failure(id, code)
        } else if open {
            if !item["verified"].is_u64() || item["verified"] != command["nonce"] {
                return Ok(None);
            }
            json!({"call_id":id,"result":null})
        } else {
            let Some(result) = prompt_result(&item["prompt"], &command["result"]) else {
                self.rejected(index, "That answer isn’t available.");
                return Ok(None);
            };
            json!({"call_id":id,"result":result})
        };
        let max = control.welcome()["limits"]["max_message_bytes"]
            .as_u64()
            .context("Missing message limit")? as usize;
        if payload.to_string().len() + 128 > max.min(concertina_core::transport::MAX_MESSAGE) {
            self.rejected(index, "The answer is too long for this server.");
            return Ok(None);
        }
        let outcome = answer(control, payload).await?;
        if !open && outcome.as_deref() == Some("bad_request") {
            self.rejected(
                index,
                "Rex couldn’t accept that answer. Review it and try again.",
            );
            return Ok(None);
        }
        self.pending.remove(index);
        self.changed();
        Ok(match outcome.as_deref() {
            None => None,
            Some("not_found") => Some("That request already ended."),
            Some(_) => Some("Rex couldn’t accept the response."),
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn no_implicit_submission_or_cancellation() {
        let prompt = json!({"kind":"input","title":"Branch"});
        assert!(valid_prompt(&prompt));
        for value in ["", "  branch  ", "🤖"] {
            let result = json!({"text":value});
            assert_eq!(prompt_result(&prompt, &result), Some(result));
        }
        let cancel = json!({"cancelled":true});
        assert_eq!(prompt_result(&prompt, &cancel), Some(cancel));
        for bad in [
            json!({"ids":["a"]}),
            json!({"text":"ok","cancelled":true}),
            json!({}),
            Value::Null,
        ] {
            assert_eq!(prompt_result(&prompt, &bad), None);
        }
    }

    #[test]
    fn pick_keeps_offered_order_and_respects_single_multiple_and_free_text() {
        let mut prompt = json!({"kind":"pick","title":"Pick","items":[{"id":"b"},{"id":"a"}]});
        assert!(valid_prompt(&prompt));
        assert_eq!(
            prompt_result(&prompt, &json!({"ids":["b"]})),
            Some(json!({"ids":["b"]}))
        );
        for bad in [
            json!({"ids":[]}),
            json!({"ids":["b","a"]}),
            json!({"ids":["unknown"]}),
            json!({"text":"a"}),
        ] {
            assert_eq!(prompt_result(&prompt, &bad), None);
        }
        prompt["allow_other"] = json!(true);
        assert_eq!(
            prompt_result(&prompt, &json!({"text":"a"})),
            Some(json!({"text":"a"}))
        );
        prompt["multiple"] = json!(true);
        assert!(!valid_prompt(&prompt));
        prompt["allow_other"] = json!(false);
        assert_eq!(
            prompt_result(&prompt, &json!({"ids":[]})),
            Some(json!({"ids":[]}))
        );
        assert_eq!(
            prompt_result(&prompt, &json!({"ids":["a","b"]})),
            Some(json!({"ids":["b","a"]}))
        );
        assert_eq!(prompt_result(&prompt, &json!({"ids":["a","a"]})), None);
        prompt["items"][0]["id"] = json!("a");
        assert!(!valid_prompt(&prompt));
        assert!(!valid_prompt(
            &json!({"kind":"pick","title":"x","items":vec![json!({"id":"b"});2001]})
        ));
        assert!(!valid_prompt(&json!({"kind":"approve","title":"x"})));
    }

    #[test]
    fn ignore_unrelated_end_events_and_expire_only_the_due_call() {
        let mut requests = Requests::default();
        let prompt = json!({"kind":"prompt","callId":"p"});
        let open = json!({"kind":"open","callId":"o","source":{"requester":"cli"}});
        let end =
            json!({"type":"client_prompt_ended","payload":{"call_id":"p","reason":"answered"}});
        assert!(ended(&prompt, &end, "phone"));
        assert!(!ended(&open, &end, "phone"));
        let mut timeout = json!({"type":"client_performed","payload":{"client_id":"phone","action":OPEN,
            "requester":{"client_id":"cli"},"outcome":"timeout"}});
        assert!(ended(&open, &timeout, "phone"));
        assert!(!ended(&open, &timeout, "other"));
        timeout["payload"]["requester"]["client_id"] = json!("another");
        assert!(!ended(&open, &timeout, "phone"));
        let now = Instant::now();
        requests.pending.push(Entry {
            item: prompt,
            deadline: now,
            bytes: 42,
        });
        requests.pending.push(Entry {
            item: open,
            deadline: now + Duration::from_secs(10),
            bytes: 140,
        });
        assert_eq!(requests.deadline(), Some(now));
        requests.expire();
        assert_eq!(requests.snapshot[0]["callId"], "o");
        assert_eq!(requests.pending.len(), 1);
    }

    #[test]
    fn open_requires_verified_pane_placement_and_never_uses_filesystem_id_for_routing() {
        let mut view = json!({"session_id":"s","windows":[{"window_id":"w","layers":[{"blocks":[
            {"block_id":"p","host":"vm","host_id":"fs","creator_name":blocks::SHELL}]}]}]});
        let from = |v: &Value, s: &str, p: &str, rev| source_from_view(v, s, p, rev);
        assert!(from(&view, "s", "p", 47).is_none());
        assert!(from(&view, "other", "p", 57).is_none());
        assert!(from(&view, "s", "other", 57).is_none());
        let origin = from(&view, "s", "p", 57).unwrap();
        assert_eq!(origin["host"], "vm");
        assert_eq!(origin["window"], "w");
        view["windows"][0]["layers"][0]["blocks"][0]["placement"] = json!("detached");
        assert!(from(&view, "s", "p", 57).is_none());
    }
}
