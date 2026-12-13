//! Reduce Rex's terminal.ports reply or ports_changed event to forwardable targets.
use serde_json::{Value, json};
use std::{
    collections::{BTreeMap, BTreeSet},
    net::IpAddr,
};

fn host(address: &str) -> Option<String> {
    // A wildcard is a bind address. Dial loopback in the same address family.
    let (ip, zone) = match address.split_once('%') {
        Some((ip, zone)) => (ip, Some(zone.parse::<u32>().ok()?)),
        None => (address, None),
    };
    let ip = ip.parse::<IpAddr>().ok()?;
    if let Some(zone) = zone {
        return matches!(ip, IpAddr::V6(v6) if v6.is_unicast_link_local())
            .then(|| format!("{ip}%{zone}"));
    }
    Some(match ip {
        IpAddr::V4(v4) if v4.is_unspecified() => "127.0.0.1".into(),
        IpAddr::V6(v6) if v6.is_unspecified() => "::1".into(),
        _ => ip.to_string(),
    })
}

fn label(process: &Value) -> Option<String> {
    ["script", "argv0", "name"].into_iter().find_map(|key| {
        let file = process[key].as_str()?.rsplit(['/', '\\']).next()?;
        let text: String = file
            .chars()
            .filter(|c| {
                !c.is_control() && !matches!(c, '\u{202a}'..='\u{202e}' | '\u{2066}'..='\u{2069}')
            })
            .take(80)
            .collect();
        (!text.trim().is_empty()).then(|| text.trim().to_owned())
    })
}

pub(crate) fn snapshot(payload: &Value) -> Value {
    if payload["status"] == "unsupported" {
        return json!({"state":"unsupported"});
    }
    let Some(ports) = payload["ports"].as_array() else {
        return json!({"state":"unavailable"});
    };
    let processes: BTreeMap<_, _> = payload["processes"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|p| Some((p["pid"].as_u64()?, label(p)?)))
        .collect();
    let mut partial = payload["status"] != "ok" || payload["truncated"] == true;
    let mut seen = BTreeSet::new();
    let mut items = Vec::new();
    for entry in ports {
        if entry["protocol"] != "tcp" {
            continue;
        }
        let Some(port) = entry["port"].as_u64().filter(|p| (1..=65535).contains(p)) else {
            partial = true;
            continue;
        };
        let Some(host) = entry["address"].as_str().and_then(host) else {
            partial = true;
            continue;
        };
        if !seen.insert((port, host.clone())) {
            continue;
        }
        // Bound the snapshot repeated in UI updates, even for a very large reply.
        if items.len() == 256 {
            partial = true;
            break;
        }
        let process = entry["pid"].as_u64().and_then(|pid| processes.get(&pid));
        items.push(json!({"host":host,"port":port,"process":process}));
    }
    json!({"state":if partial {"partial"} else {"ok"}, "items":items})
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ports_expose_only_valid_distinct_targets_and_display_names() {
        let reply = json!({"status":"ok","processes":[
        {"pid":1,"script":"/private/bin/vite","argv0":"node","name":"node"},
        {"pid":2,"argv0":r"C:\bin\python.exe","name":"python"}],
        "ports":[
            {"protocol":"tcp","address":"0.0.0.0","port":3000,"pid":1},
            {"protocol":"tcp","address":"127.0.0.1","port":3000,"pid":1},
            {"protocol":"tcp","address":"::","port":3000,"pid":2},
            {"protocol":"udp","address":"127.0.0.1","port":4000},
            {"protocol":"tcp","address":"fe80::1%3","port":8000}
        ]});
        assert_eq!(
            snapshot(&reply),
            json!({"state":"ok","items":[
                {"host":"127.0.0.1","port":3000,"process":"vite"},
                {"host":"::1","port":3000,"process":"python.exe"},
                {"host":"fe80::1%3","port":8000,"process":null}
            ]})
        );
    }

    #[test]
    fn ports_preserve_incomplete_and_unavailable_results() {
        for value in [
            json!({"status":"unknown","ports":[]}),
            json!({"status":"ok","ports":[],"truncated":true}),
            json!({"status":"ok","ports":[{"protocol":"tcp","address":"example.org","port":80},
                {"protocol":"tcp","address":"127.0.0.1","port":65536}]}),
        ] {
            assert_eq!(snapshot(&value), json!({"state":"partial","items":[]}));
        }
        assert_eq!(
            snapshot(&json!({"status":"unsupported"}))["state"],
            "unsupported"
        );
        assert_eq!(snapshot(&Value::Null)["state"], "unavailable");
    }
}
