use concertina_core::control::Control;
use percent_encoding::percent_decode_str;
use serde_json::{Value, json};
use url::Url;

fn windows_drive(path: &str) -> bool {
    matches!(path.as_bytes(), [letter, b':', b'/' | b'\\', ..] if letter.is_ascii_alphabetic())
}

pub(super) fn windows_path(path: &str) -> bool {
    windows_drive(path) || path.starts_with(r"\\")
}

fn usable_path(path: &str, windows: bool) -> bool {
    !path.contains('\0') && (path.starts_with('/') || (windows && windows_path(path)))
}

fn reported_path(pwd: &str, windows: bool) -> Option<String> {
    let path = if pwd.starts_with("file://") {
        let url = Url::parse(pwd).ok()?;
        let path = percent_decode_str(url.path()).decode_utf8().ok()?;
        // OSC 7 writes Windows drive paths as file:///C:/path.
        if windows && path.strip_prefix('/').is_some_and(windows_drive) {
            path[1..].to_owned()
        } else {
            path.into_owned()
        }
    } else {
        pwd.to_owned()
    };
    usable_path(&path, windows).then_some(path)
}

fn process_path(process: &Value, windows: bool) -> Option<&str> {
    ["foreground", "child"].into_iter().find_map(|source| {
        process[source]["cwd"]
            .as_str()
            .filter(|p| usable_path(p, windows))
    })
}

async fn reported(
    control: &mut Control,
    session: &str,
    pane: &str,
    windows: bool,
) -> Option<String> {
    let reply = control
        .terminal(session, pane, "pwd", json!({}))
        .await
        .ok()?;
    reported_path(reply["pwd"].as_str()?, windows)
}

pub(super) async fn display(
    control: &mut Control,
    session: &str,
    pane: &str,
    process: &Value,
) -> String {
    let wsl = ["foreground", "child"].into_iter().any(|source| {
        process[source]["name"]
            .as_str()
            .is_some_and(|name| name.eq_ignore_ascii_case("wsl.exe"))
    });
    let reported_cwd;
    let cwd = if wsl {
        // The launcher exposes a Windows cwd even when the WSL shell is elsewhere.
        reported_cwd = reported(control, session, pane, true).await;
        reported_cwd
            .as_deref()
            .or_else(|| process_path(process, false))
    } else {
        let source = if process["foreground"].is_object() {
            &process["foreground"]
        } else {
            &process["child"]
        };
        source["cwd"].as_str()
    };
    format_display_path(
        cwd.unwrap_or_default(),
        process["home"].as_str().unwrap_or_default(),
    )
}

fn format_display_path(cwd: &str, home: &str) -> String {
    let home = home.trim_end_matches('/');
    let display = if !home.is_empty() && cwd == home {
        "~".to_owned()
    } else if !home.is_empty()
        && let Some(relative) = cwd.strip_prefix(&format!("{home}/"))
    {
        format!("~/{relative}")
    } else {
        cwd.to_owned()
    };
    display
        .chars()
        .filter(|c| !c.is_control())
        .take(1024)
        .collect()
}

pub(super) async fn resolve(
    control: &mut Control,
    session: &str,
    pane: &str,
    windows: bool,
) -> Option<String> {
    if pane.is_empty() || session.is_empty() {
        return None;
    }

    // Windows sees wsl.exe's host-side cwd, so prefer the path reported by its shell.
    if windows && let Some(path) = reported(control, session, pane, true).await {
        return Some(path);
    }
    let process = control
        .terminal(session, pane, "process", json!({}))
        .await
        .unwrap_or_default();
    if let Some(path) = process_path(&process, windows) {
        return Some(path.to_owned());
    }
    if windows {
        return None;
    }
    reported(control, session, pane, false).await
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn display_abbreviates_only_the_real_home() {
        assert_eq!(format_display_path("/home/al/code", "/home/al"), "~/code");
        assert_eq!(format_display_path("/home/al", "/home/al/"), "~");
        assert_eq!(
            format_display_path("/home/alice/code", "/home/al"),
            "/home/alice/code"
        );
    }

    #[test]
    fn process_directory_uses_the_full_foreground_path_then_the_child() {
        let process =
            json!({"home":"/home/me","foreground":{"cwd":"/home/me/src "},"child":{"cwd":"/old"}});
        assert_eq!(process_path(&process, false), Some("/home/me/src "));
        assert_eq!(
            process_path(&json!({"foreground":{},"child":{"cwd":"/old"}}), false),
            Some("/old")
        );
        assert_eq!(process_path(&json!({}), false), None);
    }

    #[test]
    fn reported_directories_decode_osc7_and_preserve_plain_paths() {
        for (pwd, windows, expected) in [
            ("file://wsl/home/me/a%20b%23c", true, Some("/home/me/a b#c")),
            ("file:///C:/Program%20Files", true, Some("C:/Program Files")),
            ("file:///C:/project", false, Some("/C:/project")),
            (r"C:\work", true, Some(r"C:\work")),
            ("/projects/%20", false, Some("/projects/%20")),
            ("", true, None),
            ("~/project", false, None),
            ("file:///bad%00path", false, None),
        ] {
            assert_eq!(reported_path(pwd, windows).as_deref(), expected);
        }
    }
}
