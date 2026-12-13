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

pub(super) fn is_wsl(owner: &Value) -> bool {
    owner["name"]
        .as_str()
        .is_some_and(|name| name.eq_ignore_ascii_case("wsl.exe"))
}

pub(super) fn needs_reported_directory(process: &Value) -> bool {
    is_wsl(&process["foreground"]) || is_wsl(&process["child"])
}

// Rex sees the Windows launcher's home. Only infer a Linux home when the
// foreground shell's user@host:~/path agrees with the decoded directory.
pub(super) fn abbreviate_wsl_home(cwd: &str, title: &str) -> Option<String> {
    let (login, path) = title.split_once(':')?;
    let (user, host) = login.split_once('@')?;
    let relative = path.trim_start().strip_prefix('~')?.trim_end_matches('/');
    if user.is_empty() || host.is_empty() || user.contains('/') {
        return None;
    }
    if !relative.is_empty() && !relative.starts_with('/') {
        return None;
    }
    let cwd = cwd.trim_end_matches('/');
    let home = cwd.strip_suffix(relative)?;
    (home.strip_prefix("/home/") == Some(user) || (user == "root" && home == "/root"))
        .then(|| format_display_path(cwd, home))
}

pub(super) fn display(process: &Value, pwd: Option<&str>, title: &str) -> String {
    let home = process["home"].as_str().unwrap_or_default();
    if needs_reported_directory(process) {
        let reported_cwd = pwd.and_then(|p| reported_path(p, true));
        let cwd = reported_cwd
            .as_deref()
            .or_else(|| process_path(process, false))
            .unwrap_or_default();
        if !home.starts_with('/')
            && let Some(path) = abbreviate_wsl_home(cwd, title)
        {
            return path;
        }
        return format_display_path(cwd, home);
    }
    let source = if process["foreground"].is_object() {
        &process["foreground"]
    } else {
        &process["child"]
    };
    format_display_path(source["cwd"].as_str().unwrap_or_default(), home)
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
    fn wsl_display_checks_the_shell_title_against_the_decoded_path() {
        let mut process = json!({"home":r"C:\Users\Admin","child":{"name":"WSL.EXE"}});
        for (pwd, title, expected) in [
            ("/home/al", "al@pc:~", "~"),
            ("/home/al/", "al@pc:~", "~"),
            ("file://pc/home/al/a%20b", "al@pc:~/a b", "~/a b"),
            ("/root/src", "root@pc: ~/src", "~/src"),
            ("/home/alice/src", "al@pc:~/src", "/home/alice/src"),
            ("/home/al/src", "al@pc:~/old", "/home/al/src"),
            ("/home/al/src", "editor", "/home/al/src"),
            ("/mnt/c/src", "al@pc:~/src", "/mnt/c/src"),
        ] {
            assert_eq!(
                display(&process, Some(pwd), title),
                expected,
                "{pwd} {title}"
            );
        }
        process["home"] = json!("/home/other");
        assert_eq!(display(&process, Some("/home/al"), "al@pc:~"), "/home/al");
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
