//! Workspace capabilities from the session server. Keep fixed action arguments
//! on the native side and discard host endpoints, diagnostics and process data.
use crate::blocks;
use anyhow::{Context, Result, ensure};
use concertina_core::control::{
    BLOCK_HOST_API_REVISION, BLOCK_UI_API_REVISION, Control, PLUGIN_RESTART_API_REVISION,
    pane_hosts_known,
};
use serde_json::{Value, json};
use std::{
    future::{Future, pending},
    pin::Pin,
};

pub const DEFAULT_FLAVOR: &str = "com.superlogical.terminal.shell";

type Reply = Pin<Box<dyn Future<Output = Catalog>>>;

#[derive(Default)]
pub struct Discovery {
    pub catalog: Catalog,
    pub local: bool,
    pending: Option<Reply>,
    changed: bool,
}

#[derive(Default)]
pub struct Catalog {
    summary: Value,
    actions: Actions,
    selected: Option<Selected>,
    unknown_host: bool,
}

#[derive(Default)]
struct Actions {
    calls: Vec<Value>,
    choices: Vec<Value>,
}

impl Actions {
    fn extend(&mut self, name: &str, api: &Value) {
        for (method, schema) in api["methods"].as_object().into_iter().flatten() {
            for action in schema["actions"].as_array().into_iter().flatten() {
                let title = string(action, "title");
                if title.is_empty() {
                    continue;
                }
                let index = self.calls.len();
                self.calls.push(
                    json!({"method":method,"args":action.get("args").cloned().unwrap_or(json!({})),
                    "creator":name}),
                );
                self.choices
                    .push(json!({"id":index,"creator":name,"method":method,
                    "title":title,"description":string(action,"description")}));
            }
        }
    }
}

// A renderer can add methods. A plugin with the same name on another
// host can have entirely different actions and fixed arguments.
struct Selected {
    session: String,
    block: Value,
    creator: Value,
    host: Value,
    pending: Option<Pin<Box<dyn Future<Output = Value>>>>,
    actions: Actions,
}

impl Selected {
    fn new(session: &str, block: &Value) -> Self {
        Self {
            session: session.to_owned(),
            block: block["id"].clone(),
            creator: block["details"]["creator"].clone(),
            host: block["details"]["host"].clone(),
            pending: None,
            actions: Actions::default(),
        }
    }

    fn matches(&self, session: &str, block: &Value) -> bool {
        self.session == session
            && self.block == block["id"]
            && self.creator == block["details"]["creator"]
            && self.host == block["details"]["host"]
    }

    fn accept(&mut self, reply: Value) {
        self.pending = None;
        let block = &reply["block"];
        if block["block_id"] == self.block
            && block["creator_name"] == self.creator
            && block["host"] == self.host
            && blocks::ready(block, BLOCK_UI_API_REVISION)
            && let Some(name) = self.creator.as_str()
        {
            self.actions.extend(name, &reply["api"]);
        }
    }
}

fn can_restart(revision: u64, local: bool) -> bool {
    local && revision >= PLUGIN_RESTART_API_REVISION && pane_hosts_known(revision)
}

impl Discovery {
    pub async fn refresh(&mut self, control: &mut Control) {
        let creators_supported = control.revision() >= BLOCK_UI_API_REVISION;
        let local = can_restart(control.revision(), self.local);
        if !creators_supported && !local {
            return;
        }
        if self.pending.is_some() {
            self.changed = true;
            return;
        }
        let creators = if creators_supported {
            control
                .start_call("block_creator.list", json!({}))
                .await
                .ok()
        } else {
            None
        };
        let supported = control.revision() >= BLOCK_HOST_API_REVISION;
        let hosts = if supported {
            control.start_call("hosts.list", json!({})).await.ok()
        } else {
            None
        };
        let unknown_host = !pane_hosts_known(control.revision());
        let status = if unknown_host {
            None
        } else {
            control.start_call("server.status", json!({})).await.ok()
        };
        // Supersede an in-flight description on plugin or host updates.
        if let Some(pane) = &mut self.catalog.selected {
            pane.pending = None;
        }
        let generation = self.catalog.summary["generation"]
            .as_u64()
            .unwrap_or_default()
            + 1;
        self.pending = Some(Box::pin(async move {
            async fn read(reply: Option<concertina_core::control::PendingCall>) -> Value {
                match reply {
                    Some(reply) => reply.receive().await.unwrap_or_default(),
                    None => Value::Null,
                }
            }
            let mut catalog = Catalog::parse(
                if creators_supported {
                    read(creators).await
                } else {
                    json!({"creators":[]})
                },
                if supported {
                    read(hosts).await
                } else {
                    json!({"hosts":[]})
                },
                read(status).await,
                local,
                generation,
            );
            catalog.unknown_host = unknown_host;
            catalog
        }));
    }

    pub async fn select(&mut self, control: &mut Control, session: &str, block: Option<&Value>) {
        if self.pending.is_some() || control.revision() < BLOCK_UI_API_REVISION {
            return;
        }
        let Some(block) = block.filter(|b| self.catalog.needs_info(b) && blocks::renderable(b))
        else {
            self.catalog.selected = None;
            return;
        };
        if self
            .catalog
            .selected
            .as_ref()
            .is_some_and(|s| s.matches(session, block))
        {
            return;
        }
        let mut selected = Selected::new(session, block);
        if let Ok(reply) = control
            .start_call(
                "session.describe_block",
                json!({"session_id":session,"block_id":block["id"]}),
            )
            .await
        {
            selected.pending = Some(Box::pin(async move {
                reply.receive().await.unwrap_or_default()
            }));
        }
        self.catalog.selected = Some(selected);
    }

    pub fn action(&self, command: &Value, block: &Value) -> Result<(&'static str, Value)> {
        ensure!(
            self.pending.is_none(),
            "Pane actions are refreshing. Choose the action again."
        );
        self.catalog.action(command, block)
    }

    /// Returns true if an event requested another refresh while this one was running.
    pub async fn next(&mut self) -> bool {
        if let Some(reply) = &mut self.pending {
            self.catalog = reply.await;
            self.pending = None;
            std::mem::take(&mut self.changed)
        } else if let Some(selected) = &mut self.catalog.selected
            && let Some(reply) = &mut selected.pending
        {
            let description = reply.await;
            selected.accept(description);
            let generation = self.catalog.summary["generation"]
                .as_u64()
                .unwrap_or_default();
            self.catalog.summary["generation"] = json!(generation + 1);
            false
        } else {
            pending().await
        }
    }
}

fn string(value: &Value, key: &str) -> String {
    value[key]
        .as_str()
        .unwrap_or_default()
        .chars()
        .filter(|c| !c.is_control())
        .take(512)
        .collect()
}

impl Catalog {
    fn parse(creators: Value, hosts: Value, status: Value, local: bool, generation: u64) -> Self {
        let mut flavors = vec![];
        let mut actions = Actions::default();
        let mut plugins = vec![];
        for entry in status["plugins"].as_array().into_iter().flatten() {
            plugins.push(
                json!({"name":entry["name"], "availability":entry["availability"],
                "updatePending":entry["update_pending"] == true, "creators":entry["creators"]}),
            );
        }
        for creator in creators["creators"].as_array().into_iter().flatten() {
            let Some(name) = creator["name"].as_str() else {
                continue;
            };
            for flavor in creator["flavors"].as_array().into_iter().flatten() {
                let Some(id) = flavor["flavor"].as_str() else {
                    continue;
                };
                // A detached helper or audio source isn't a placeable terminal.
                if !flavor["ui"]
                    .as_array()
                    .is_some_and(|kinds| kinds.iter().any(|k| k == "terminal"))
                {
                    continue;
                }
                let schema = &flavor["options_schema"];
                let mut fields = vec![];
                for (key, field) in schema["properties"]
                    .as_object()
                    .into_iter()
                    .flatten()
                    .take(64)
                {
                    if id == DEFAULT_FLAVOR && key != "cwd" {
                        continue;
                    }
                    fields.push(json!({"name":key, "type":field["type"], "enum":field["enum"],
                        "description":string(field,"description"),
                        "required":schema["required"].as_array().is_some_and(|keys|keys.contains(&json!(key)))}));
                }
                flavors.push(json!({"flavor":id, "title":string(flavor,"title"),
                    "description":string(flavor,"description"), "creator":name, "plugin":creator["plugin"],
                    "fields":fields, "availability":creator["availability"]}));
            }
            if name == blocks::SHELL {
                actions.extend(name, &creator["api"]);
            }
        }
        let known: Vec<_> = hosts["hosts"]
            .as_array()
            .into_iter()
            .flatten()
            .filter_map(|host| {
                let id = host["id"].as_str().filter(|id| !id.is_empty())?;
                Some(json!({"id":id,"label":string(host,"label")}))
            })
            .collect();
        Self {
            summary: json!({"generation":generation,"hosts":known,"flavors":flavors,
                "plugins":plugins,"canRestart":local,"hostError":!hosts["hosts"].is_array(),
                "creatorError":!creators["creators"].is_array()}),
            actions,
            ..Self::default()
        }
    }

    fn needs_info(&self, block: &Value) -> bool {
        self.unknown_host
            || !block["details"]["host"].is_null()
            || block["details"]["creator"] != blocks::SHELL
    }

    fn actions_for(&self, session: &str, block: &Value) -> Option<&Actions> {
        if self.needs_info(block) {
            self.selected
                .as_ref()
                .filter(|s| s.matches(session, block))
                .map(|s| &s.actions)
        } else {
            Some(&self.actions)
        }
    }

    pub fn summary_for(&self, session: &str, block: Option<&Value>) -> Option<Value> {
        if !self.summary.is_object() {
            return None;
        }
        let mut summary = self.summary.clone();
        if let Some(actions) = block.and_then(|b| self.actions_for(session, b)) {
            summary["actions"] = json!(actions.choices);
        }
        Some(summary)
    }

    pub fn check_launch(&self, revision: u64, host: &str, flavor: &str) -> Result<()> {
        if !host.is_empty() {
            ensure!(
                revision >= BLOCK_HOST_API_REVISION,
                "Choosing a pane host needs Rex API 48"
            );
            ensure!(
                self.summary["hosts"]
                    .as_array()
                    .into_iter()
                    .flatten()
                    .any(|h| h["id"] == host),
                "That host is no longer available. Refresh the workspace."
            );
        }
        if flavor != DEFAULT_FLAVOR {
            let entry = self.summary["flavors"]
                .as_array()
                .into_iter()
                .flatten()
                .find(|entry| entry["flavor"] == flavor)
                .context("This pane type is no longer installed")?;
            ensure!(
                revision >= BLOCK_UI_API_REVISION && entry["availability"].is_null(),
                "This pane type is currently unavailable"
            );
        }
        Ok(())
    }

    fn action(&self, command: &Value, block: &Value) -> Result<(&'static str, Value)> {
        ensure!(
            command["generation"].is_u64() && command["generation"] == self.summary["generation"],
            "Pane actions changed. Choose the action again."
        );
        let details = &block["details"];
        if let Some(plugin) = command["restart"].as_str() {
            ensure!(
                self.summary["canRestart"] == true
                    && details["host"].is_null()
                    && self.summary["plugins"]
                        .as_array()
                        .into_iter()
                        .flatten()
                        .any(|p| p["name"] == plugin
                            && p["creators"]
                                .as_array()
                                .is_some_and(|names| names.contains(&details["creator"]))),
                "Only a local connection can restart this plugin"
            );
            return Ok(("server.plugin_restart", json!({"name":plugin})));
        }
        let actions = self
            .actions_for(command["session"].as_str().unwrap_or_default(), block)
            .context("Choose the action again on this pane")?;
        let action = command["action"]
            .as_u64()
            .and_then(|i| usize::try_from(i).ok())
            .and_then(|i| actions.calls.get(i))
            .context("Unknown pane action")?;
        ensure!(
            blocks::renderable(block) && action["creator"] == details["creator"],
            "The pane type changed. Choose the action again."
        );
        Ok((
            "block.method",
            json!({"session_id":command["session"],"block_id":block["id"],
            "method":action["method"],"args":action["args"]}),
        ))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn restarting_requires_both_a_local_connection_and_a_known_pane_host() {
        for revision in [31, 43, 44, 45, 46, 47, 48, 57] {
            assert!(!can_restart(revision, false));
            assert_eq!(
                can_restart(revision, true),
                matches!(revision, 44 | 48 | 57)
            );
            assert_eq!(pane_hosts_known(revision), !matches!(revision, 45..=47));
        }
    }

    fn example(local: bool) -> Catalog {
        Catalog::parse(
            json!({"creators":[{"name":"logs","flavors":[
            {"flavor":"logs.view","ui":["unknown","terminal"],"options_schema":{
                "properties":{"path":{"type":"string"}},"required":["path"]}},
            {"flavor":"logs.helper"}],
            "api":{"methods":{"show":{"actions":[{"title":"Errors","args":{"filter":"private"}}]}}}}]}),
            json!({"hosts":[{"id":"host:one","label":"Build","endpoints":["private"]}]}),
            json!({"plugins":[{"name":"logger","creators":["logs"]}]}),
            local,
            4,
        )
    }

    #[test]
    fn discovery_keeps_usable_flavors_and_routes_without_secrets() {
        let catalog = example(false);
        let flavors = &catalog.summary["flavors"];
        assert_eq!(flavors.as_array().unwrap().len(), 1);
        assert_eq!(flavors[0]["fields"][0]["required"], true);
        assert!(!catalog.summary.to_string().contains("private"));
        assert!(catalog.check_launch(57, "host:one", "logs.view").is_ok());
        assert!(catalog.check_launch(47, "host:one", "logs.view").is_err());
        assert!(
            catalog
                .check_launch(57, "host:gone", DEFAULT_FLAVOR)
                .is_err()
        );
        assert!(catalog.check_launch(57, "", "logs.helper").is_err());
    }

    #[test]
    fn remote_actions_are_specific_to_the_pane_and_never_inherit_local_calls() {
        let mut catalog = example(false);
        let local = json!({"id":"b","details":{"creator":blocks::SHELL,"terminal":true}});
        let mut remote = local.clone();
        remote["details"]["host"] = json!("host:one");
        catalog.actions.extend(
            blocks::SHELL,
            &json!({"methods":{"show":{"actions":[
            {"title":"Local","args":{"token":"private-local"}}]}}}),
        );
        let cmd = json!({"session":"s","action":0,"generation":4});
        assert_eq!(
            catalog.action(&cmd, &local).unwrap().1["args"]["token"],
            "private-local"
        );
        assert!(catalog.action(&cmd, &remote).is_err());
        let mut selected = Selected::new("s", &remote);
        let mut description = json!({"block":{"block_id":"b","creator_name":blocks::SHELL,
            "host":"host:other","ui":["terminal"]},"api":{"methods":{"show":{"actions":[
            {"title":"Remote","args":{"token":"private-remote"}}]}}}});
        selected.accept(description.clone());
        assert!(selected.actions.calls.is_empty());
        description["block"]["host"] = json!("host:one");
        selected.accept(description);
        catalog.selected = Some(selected);
        let summary = catalog.summary_for("s", Some(&remote)).unwrap();
        assert_eq!(summary["actions"][0]["title"], "Remote");
        assert!(!summary.to_string().contains("private"));
        assert_eq!(
            catalog.action(&cmd, &remote).unwrap().1["args"]["token"],
            "private-remote"
        );
        assert!(
            catalog
                .action(
                    &json!({"session":"other","generation":4,"action":0}),
                    &remote
                )
                .is_err()
        );
        remote["id"] = json!("other");
        assert!(catalog.action(&cmd, &remote).is_err());
        catalog.unknown_host = true;
        assert!(catalog.action(&cmd, &local).is_err());
    }

    #[test]
    fn actions_are_bound_to_creator_generation_and_server_arguments() {
        let mut catalog = example(false);
        let block = json!({"id":"b","details":{"creator":"logs","terminal":true}});
        let mut selected = Selected::new("s", &block);
        selected.accept(json!({"block":{"block_id":"b","creator_name":"logs","ui":["terminal"]},
            "api":{"methods":{"show":{"actions":[{"title":"Errors","args":{"filter":"private"}}]}}}}));
        catalog.selected = Some(selected);
        let mut cmd = json!({"session":"s","action":0,"generation":4,"args":{"filter":"injected"}});
        let (name, args) = catalog.action(&cmd, &block).unwrap();
        assert_eq!(name, "block.method");
        assert_eq!(args["args"]["filter"], "private");
        assert!(
            catalog
                .action(&cmd, &json!({"details":{"creator":"other"}}))
                .is_err()
        );
        let changing = Discovery {
            catalog,
            pending: Some(Box::pin(pending())),
            ..Discovery::default()
        };
        assert!(changing.action(&cmd, &block).is_err());
        let catalog = changing.catalog;
        cmd["generation"] = json!(3);
        assert!(catalog.action(&cmd, &block).is_err());
        let restart = json!({"generation":4,"restart":"logger"});
        assert!(catalog.action(&restart, &block).is_err());
        assert!(example(true).action(&restart, &block).is_ok());
    }
}
