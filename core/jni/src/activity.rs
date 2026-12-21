//! Read-only status snapshots. This connection never opens PTY data or takes ownership.
use crate::metadata_reader::ReaderCache;
use anyhow::{Context,Result};
use concertina_core::{control::Control,transport::Endpoint};
use serde_json::{Value,json};
use std::time::Duration;

fn plain(value: &Value,limit: usize)->String {
    value.as_str().unwrap_or("").chars().filter(|c|!c.is_control() && !matches!(*c,'\u{202a}'..='\u{202e}'|'\u{2066}'..='\u{2069}')).take(limit).collect()
}
fn stable_title(value: &str)->String {
    // Animated braille prefixes are redundant beside the sheet's explicit status.
    let mut chars=value.chars();let first=chars.next();
    if first.is_some_and(|c|('\u{2800}'..='\u{28ff}').contains(&c)) && chars.clone().next().is_some_and(char::is_whitespace) {chars.as_str().trim_start().to_owned()} else {value.to_owned()}
}
/// Codex's explicit attention title, not arbitrary task text containing those words.
pub(crate) fn codex_attention_title(title: &str)->bool {
    let Some(rest)=title.strip_prefix('[') else {return false;};
    let Some((marker,rest))=rest.split_once(']') else {return false;};
    !marker.is_empty() && marker.len()<=8 && marker.chars().all(|c|c==' ' || c=='.' || c=='!') &&
        marker.chars().any(|c|c=='.' || c=='!') && rest.trim_start().starts_with("Action Required | ")
}
pub fn records(process: &Value,status: &Value,title: &Value,session: &Value,window: &Value,block: &Value)->Vec<Value> {
    status["records"].as_array().into_iter().flatten().filter_map(|record| {
        let state=record["state"].as_str()?;
        if !matches!(state,"working"|"blocked"|"done"|"error"|"idle") {return None;}
        // Completed/error reports intentionally survive process exit. Live states
        // with a known owner must still belong to the foreground process.
        let owner=&record["owner"];let foreground=&process["foreground"];
        if !matches!(state,"done"|"error") && owner.is_object() &&
            (owner["pid"]!=foreground["pid"] || owner["name"]!=foreground["name"]) {return None;}
        let app=record["effective_app"].as_str().or(record["app"].as_str()).or(owner["name"].as_str()).unwrap_or("");
        let label=plain(&record["title"],256);
        let root=record["id"].as_str().is_none_or(str::is_empty);
        let live=if root && owner["pid"].is_number() && owner["pid"]==foreground["pid"] && owner["name"]==foreground["name"] {super::engine::program_title(process,status,title)} else {String::new()};
        let label=stable_title(&if !live.is_empty() {live} else {label});
        let mut item=json!({"session":session["session_id"],"sessionLabel":plain(&session["label"],256),
            "window":window["window_id"],"windowLabel":plain(&window["label"],256),
            "block":block["block_id"],"blockLabel":plain(&block["label"],256),
            "id":plain(&record["id"],128),"app":app,"owner":plain(&owner["name"],64),"ownerPid":owner["pid"],"reportedTitle":plain(&record["title"],256),
            "title":label,"message":plain(&record["msg"],2048),"state":state,"kind":plain(&record["kind"],32),
            "progress":record["progress"].as_u64().filter(|p|*p<=100),"updatedAt":plain(&record["updated_at"],64)});
        let eligible=root && state=="working" && owner["name"]=="codex" && owner["pid"].is_number() &&
            owner["pid"]==foreground["pid"] && owner["name"]==foreground["name"];
        item["codexTitleEligible"]=json!(eligible);
        item["codexTitleAttention"]=json!(eligible && title["owner"]["pid"]==owner["pid"] && title["owner"]["name"]==owner["name"] && codex_attention_title(title["title"].as_str().unwrap_or("")));
        item["attentionKey"]=json!(json!([item["session"],item["block"],item["id"]]).to_string());
        let stamp=json!([item["state"],item["kind"],item["updatedAt"],item["message"],item["ownerPid"]]).to_string();
        let hash=stamp.bytes().fold(0xcbf29ce484222325u64,|h,b|(h^u64::from(b)).wrapping_mul(0x100000001b3));
        item["attentionVersion"]=json!(format!("{hash:016x}"));
        Some(item)
    }).collect()
}
/// Only the root report of this exact process follows the terminal's OSC title.
pub fn apply_title(items: &mut Value,session: &str,block: &str,event: &Value)->bool {
    let Some(records)=items.as_array_mut() else {return false;};
    let mut changed=false;
    for record in records {
        if record["session"]==session && record["block"]==block && record["id"].as_str().is_none_or(str::is_empty)
            && event["owner"]["pid"].is_number() && record["ownerPid"]==event["owner"]["pid"] && record["owner"]==event["owner"]["name"] {
            let title=stable_title(&plain(&event["title"],256));
            let next=if title.is_empty() {record["reportedTitle"].clone()} else {json!(title)};
            if record["title"]!=next {record["title"]=next;changed=true;}
            if record["codexTitleEligible"]==true {
                let attention=json!(codex_attention_title(event["title"].as_str().unwrap_or("")));
                if record["codexTitleAttention"]!=attention {record["codexTitleAttention"]=attention;changed=true;}
            }
        }
    }
    changed
}
pub fn pane_key(session: &str,block: &str)->String {json!([session,block]).to_string()}
pub fn attention_count(items: &Value,seen: &Value)->usize {
    items.as_array().into_iter().flatten().filter(|item| {
        matches!(item["state"].as_str(),Some("blocked"|"error"|"done")) && item["attentionKey"].as_str().is_some_and(|key|seen.get(key)!=Some(&item["attentionVersion"]))
    }).count()
}
async fn open(endpoint: Endpoint)->Result<(Control,Value)> {
    let mut control=Control::connect_reader(endpoint).await?;
    control.call("client.set_label",json!({"label":"concertina-android-activity"})).await?;
    // Passive server attachment permits read-only methods without joining sessions.
    let sessions = attach_all(&mut control).await?;
    Ok((control,sessions))
}

async fn attach_all(control: &mut Control) -> Result<Value> {
    Ok(control.call("session.attach_all", json!({"event_scope":"session"})).await?["sessions"].clone())
}
async fn read_panes(control: &mut Control, panes: &[Value], deadline: tokio::time::Instant)
    -> Result<(Value, bool)> {
    let mut snapshots = json!({});
    let mut count = 0;
    let mut partial = false;
    for batch in panes.chunks(8) {
        if tokio::time::Instant::now() >= deadline {partial=true;break;}
        let mut statuses=Vec::new();
        for pane in batch {
            let sid=pane["session"]["session_id"].as_str().context("missing session")?;
            let bid=pane["block"]["block_id"].as_str().context("missing block")?;
            statuses.push(super::engine::terminal_read(control,sid,bid,"program_status"));
        }
        let Ok(results)=tokio::time::timeout_at(deadline,control.read_batch(statuses)).await else {
            partial=true;break;
        };
        let mut active=Vec::new();
        let mut queries=Vec::new();
        for (pane,status) in batch.iter().zip(results?) {
            let sid=pane["session"]["session_id"].as_str().unwrap();
            let bid=pane["block"]["block_id"].as_str().unwrap();
            match status {
                Ok(status) if status["records"].as_array().is_some_and(|v|!v.is_empty()) => {
                    active.push((status,pane_key(sid,bid)));
                    queries.extend(["process","title"].map(|method|super::engine::terminal_read(control,sid,bid,method)));
                }
                Ok(_) => snapshots[pane_key(sid,bid)] = json!({"status":{"records":[]}}),
                Err(error) if super::engine::missing_terminal(&error) => snapshots[pane_key(sid,bid)] = json!({"status":{"records":[]}}),
                Err(_) => partial=true,
            }
        }
        let Ok(results)=tokio::time::timeout_at(deadline,control.read_batch(queries)).await else {
            partial=true;break;
        };
        let mut results=results?.into_iter();
        for (status,key) in active {
            let process=results.next().unwrap();
            let title=results.next().unwrap().unwrap_or(Value::Null);
            if let Ok(process)=process {
                count += status["records"].as_array().unwrap().len();
                snapshots[key] = json!({"process":process,"status":status,"title":title});
            } else {partial=true;}
        }
        if count>=1024 {partial=true;break;}
    }
    Ok((snapshots,partial))
}
pub fn key(pane: &Value) -> String {
    pane_key(pane["session"]["session_id"].as_str().unwrap_or(""), pane["block"]["block_id"].as_str().unwrap_or(""))
}
pub fn view_panes<'a>(session: &'a Value, view: &'a Value, revision: u64) -> impl Iterator<Item=Value> + 'a {
    view["windows"].as_array().into_iter().flatten().flat_map(move |window| {
        window["layers"].as_array().into_iter().flatten()
            .flat_map(|layer| layer["blocks"].as_array().into_iter().flatten())
            .filter(move |block| crate::blocks::ready(block, revision))
            .map(move |block| json!({
                "session":{"session_id":session["session_id"],"label":plain(&session["label"],256)},
                "window":{"window_id":window["window_id"],"label":plain(&window["label"],256)},
                "block":{"block_id":block["block_id"],"label":plain(&block["label"],256)}
            }))
    })
}

// Bound resident topology, independently of the number of sessions queried.
pub(super) const MAX_PANES: usize = 2048;

pub async fn views(endpoint: Endpoint, sessions: Vec<Value>, reader: ReaderCache) -> Result<Value> {
    tokio::time::timeout(Duration::from_secs(15), async {
        let mut control = match reader.take("").await {Some(c)=>c,None=>open(endpoint).await?.0};
        let queries = sessions.iter().map(|s| ("session.view".into(), json!({"session_id":s["session_id"]}))).collect();
        let mut changes = json!({});
        for (session, result) in sessions.iter().zip(control.read_batch(queries).await?) {
            let view = result?;
            let id = session["session_id"].as_str().context("missing session")?;
            changes[id] = json!({"revision":view["revision"],"panes":view_panes(session, &view, control.revision()).take(MAX_PANES + 1).collect::<Vec<_>>()});
        }
        reader.park(String::new(), control);
        Ok(json!({"views":changes}))
    }).await.context("Activity view refresh timed out")?
}

pub async fn scan(endpoint: Endpoint, reader: ReaderCache, shared: std::collections::BTreeSet<String>)->Result<Value> {
    tokio::time::timeout(Duration::from_secs(60),async {
        let (mut control,sessions)=match reader.take("").await {
            Some(mut control)=>{
                let sessions = attach_all(&mut control).await?;
                (control,sessions)
            }
            None=>open(endpoint).await?,
        };
        let sessions=sessions.as_array().context("missing sessions")?;
        let mut panes=Vec::new();
        let mut revisions=json!({});
        let mut partial=false;
        let deadline=tokio::time::Instant::now()+Duration::from_secs(55);
        'topology: for batch in sessions.chunks(8) {
            let sessions:Vec<_>=batch.iter().filter(|s|s["session_id"].is_string()).collect();
            let queries=sessions.iter().map(|s|("session.view".into(),json!({"session_id":s["session_id"]}))).collect();
            let Ok(views)=tokio::time::timeout_at(deadline,control.read_batch(queries)).await else {partial=true;break;};
            for (session,view) in sessions.into_iter().zip(views?) {
                let Ok(view)=view else {partial=true;continue;};
                revisions[session["session_id"].as_str().unwrap()] = view["revision"].clone();
                for pane in view_panes(session, &view, control.revision()) {
                    if panes.len()>=MAX_PANES {partial=true;break 'topology;}
                    panes.push(pane);
                }
            }
        }
        // Foreground batches already read all three fields on the program connection.
        let passive: Vec<_> = panes.iter().filter(|p| !shared.contains(&key(p))).cloned().collect();
        let (snapshots,incomplete)=read_panes(&mut control,&passive,deadline).await?;
        if !partial && !incomplete {reader.park(String::new(),control);}
        Ok::<_,anyhow::Error>(json!({"full":true,"revisions":revisions,"snapshots":snapshots,"panes":panes,"partial":partial || incomplete}))
    }).await.context("Activity refresh timed out")?
}
pub async fn refresh(endpoint: Endpoint,panes: Vec<Value>,reader: ReaderCache)->Result<Value> {
    tokio::time::timeout(Duration::from_secs(60),async {
        let mut control=match reader.take("").await {Some(c)=>c,None=>open(endpoint).await?.0};
        let (snapshots,partial)=read_panes(&mut control,&panes,tokio::time::Instant::now()+Duration::from_secs(55)).await?;
        if !partial {reader.park(String::new(),control);}
        Ok::<_,anyhow::Error>(json!({"full":false,"snapshots":snapshots,"partial":partial}))
    }).await.context("Activity refresh timed out")?
}
#[cfg(test)] mod tests {
    use super::*;
    #[test] fn live_owners_are_checked_but_completed_records_survive_exit() {
        let process=json!({"foreground":{"pid":2,"name":"fish"}});
        let status=json!({"records":[
            {"state":"working","owner":{"pid":1,"name":"codex"}},
            {"state":"blocked","owner":{"pid":2,"name":"other"}},
            {"state":"done","owner":{"pid":1,"name":"codex"},"title":"Ready","msg":"Result"},
            {"state":"error","owner":{"pid":1,"name":"codex"}},
            {"state":"future"},{"state":"working","owner":null}]});
        let items=records(&process,&status,&json!({}),&json!({"session_id":"s"}),&json!({"window_id":"w"}),&json!({"block_id":"b"}));
        assert_eq!(items.len(),3);assert_eq!(items[0]["state"],"done");assert_eq!(items[0]["app"],"codex");
        assert!(items.iter().all(|v|v["session"]=="s" && v["block"]=="b"));
    }
    #[test] fn root_titles_follow_live_osc_but_children_and_exited_owners_keep_their_titles() {
        let process=json!({"foreground":{"pid":2,"name":"codex"}});
        let status=json!({"records":[
            {"state":"working","owner":{"pid":2,"name":"codex"},"title":"Status title"},
            {"state":"blocked","id":"child","owner":{"pid":2,"name":"codex"},"title":"Child task"},
            {"state":"done","owner":{"pid":1,"name":"codex"},"title":"Previous result"}]});
        let mut items=json!(records(&process,&status,&json!({"owner":{"pid":2,"name":"codex"},"title":"Live task"}),&json!({"session_id":"s"}),&json!({}),&json!({"block_id":"b"})));
        assert_eq!(items[0]["title"],"Live task");assert_eq!(items[1]["title"],"Child task");assert_eq!(items[2]["title"],"Previous result");
        apply_title(&mut items,"s","b",&json!({"owner":{"pid":2,"name":"codex"},"title":"⠙ Changed task"}));
        assert_eq!(items[0]["title"],"Changed task");assert_eq!(items[1]["title"],"Child task");assert_eq!(items[2]["title"],"Previous result");
        apply_title(&mut items,"s","b",&json!({"owner":{"pid":99,"name":"codex"},"title":"Wrong owner"}));
        assert_eq!(items[0]["title"],"Changed task");
        apply_title(&mut items,"other","b",&json!({"owner":{"pid":2,"name":"codex"},"title":"Wrong session"}));
        assert_eq!(items[0]["title"],"Changed task");
        apply_title(&mut items,"s","b",&json!({"owner":{"pid":2,"name":"codex"},"title":""}));
        assert_eq!(items[0]["title"],"Status title");
    }

    #[test] fn seen_stamps_ignore_title_animation_and_new_reports_realert() {
        let process=json!({"foreground":{"pid":1,"name":"codex"}});
        let report=|msg:&str|json!({"records":[{"state":"blocked","kind":"permission","owner":{"pid":1,"name":"codex"},"msg":msg,"updated_at":"2026-11-02T00:00:00Z"}]});
        let mut items=json!(records(&process,&report("Approve"),&json!({}),&json!({"session_id":"s"}),&json!({}),&json!({"block_id":"b"})));
        assert_eq!(attention_count(&items,&json!({})),1);
        let key=items[0]["attentionKey"].as_str().unwrap().to_owned();let seen=json!({key:items[0]["attentionVersion"]});
        assert_eq!(attention_count(&items,&seen),0);
        apply_title(&mut items,"s","b",&json!({"owner":{"pid":1,"name":"codex"},"title":"⠋ Task"}));
        assert!(!apply_title(&mut items,"s","b",&json!({"owner":{"pid":1,"name":"codex"},"title":"⠙ Task"})));
        assert_eq!(attention_count(&items,&seen),0);
        let changed=json!(records(&process,&report("A new approval"),&json!({}),&json!({"session_id":"s"}),&json!({}),&json!({"block_id":"b"})));
        assert_eq!(attention_count(&changed,&seen),1);
    }

    #[test] fn completions_badge_until_seen_and_new_finishes_relight_it() {
        for app in ["codex","claude"] {
            let process=json!({"foreground":{"pid":7,"name":app}});
            let report=|state:&str,msg:&str|json!({"records":[{"state":state,"owner":{"pid":7,"name":app},"msg":msg}]});
            let make=|state:&str,msg:&str|json!(records(&process,&report(state,msg),&json!({}),&json!({"session_id":"s"}),&json!({}),&json!({"block_id":"b"})));
            let mut items=make("done","Result ready");
            assert_eq!(attention_count(&items,&json!({})),1);
            let key=items[0]["attentionKey"].as_str().unwrap().to_owned();let seen=json!({key:items[0]["attentionVersion"]});
            assert_eq!(attention_count(&items,&seen),0);
            apply_title(&mut items,"s","b",&json!({"owner":{"pid":7,"name":app},"title":"New animated title"}));
            assert_eq!(attention_count(&items,&seen),0);
            assert_eq!(attention_count(&make("done","Next result"),&seen),1);
            for state in ["working","idle"] {assert_eq!(attention_count(&make(state,""),&json!({})),0);}
        }
    }

    #[test] fn codex_attention_signal_is_explicit_owned_root_work_and_clears_on_resume() {
        let process=json!({"foreground":{"pid":7,"name":"codex"}});
        let status=json!({"records":[{"state":"working","owner":{"pid":7,"name":"codex"}},
            {"state":"working","id":"child","owner":{"pid":7,"name":"codex"}}]});
        for title in ["[!] Action Required | Task","[ . ] Action Required | Task","[.  ] Action Required | Task"] {
            let mut items=json!(records(&process,&status,&json!({"title":title,"owner":{"pid":7,"name":"codex"}}),&json!({"session_id":"s"}),&json!({}),&json!({"block_id":"b"})));
            assert_eq!(items[0]["state"],"working"); // Native emits a guarded signal; Kotlin preference controls inference.
            assert_eq!(items[0]["codexTitleAttention"],true);assert_eq!(items[1]["codexTitleAttention"],false);
            assert!(!apply_title(&mut items,"s","b",&json!({"title":"Normal","owner":{"pid":8,"name":"codex"}})));
            assert!(apply_title(&mut items,"s","b",&json!({"title":"⠋ Task","owner":{"pid":7,"name":"codex"}})));
            assert_eq!(items[0]["codexTitleAttention"],false);
        }
        for title in ["Action Required | Task","[abc] Action Required | Task","[!] Discuss Action Required | Task","[!] Action Required","[ ] Action Required | Task"] {assert!(!codex_attention_title(title));}
        let wrong=json!(records(&process,&status,&json!({"title":"[!] Action Required | Task","owner":{"pid":8,"name":"codex"}}),&json!({"session_id":"s"}),&json!({}),&json!({"block_id":"b"})));
        assert_eq!(wrong[0]["codexTitleAttention"],false);
        let claude=json!(records(&json!({"foreground":{"pid":7,"name":"claude"}}),&json!({"records":[{"state":"working","owner":{"pid":7,"name":"claude"}}]}),&json!({"title":"[!] Action Required | Task","owner":{"pid":7,"name":"claude"}}),&json!({"session_id":"s"}),&json!({}),&json!({"block_id":"b"})));
        assert_eq!(claude[0]["codexTitleEligible"],false);
    }

}
