use concertina_core::control::Control;
use percent_encoding::percent_decode_str;
use serde_json::{Value, json};
use std::collections::BTreeMap;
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

fn reported_location(pwd: &str, windows: bool) -> Option<(String, Option<String>)> {
    let (path, host) = if pwd.starts_with("file://") {
        let url = Url::parse(pwd).ok()?;
        let path = percent_decode_str(url.path()).decode_utf8().ok()?;
        // OSC 7 writes Windows drive paths as file:///C:/path.
        let path = if windows && path.strip_prefix('/').is_some_and(windows_drive) {
            path[1..].to_owned()
        } else {
            path.into_owned()
        };
        (path, url.host_str().map(str::to_owned))
    } else {
        (pwd.to_owned(), None)
    };
    usable_path(&path, windows).then_some((path, host))
}

fn reported_path(pwd: &str, windows: bool) -> Option<String> {
    reported_location(pwd, windows).map(|(path, _)| path)
}

fn process_path(process: &Value, windows: bool) -> Option<&str> {
    ["foreground", "child"].into_iter().find_map(|source| {
        process[source]["cwd"]
            .as_str()
            .filter(|p| usable_path(p, windows))
    })
}

pub(super) async fn reported(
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

pub(super) fn windows_process(process: &Value) -> bool {
    needs_reported_directory(process) || process["home"].as_str().is_some_and(windows_path)
        || ["child","foreground"].iter().any(|key| {
            ["path","cwd"].iter().any(|field| process[*key][*field].as_str().is_some_and(windows_path))
        })
}

pub(super) fn needs_reported_directory(process: &Value) -> bool {
    is_wsl(&process["foreground"]) || is_wsl(&process["child"])
}

// Only the actor knows which streamed title belongs to this directory reply.
// Display hints never enter the path resolution used for shell creation.
#[derive(Clone)]
pub(super) enum Directory {
    Ready(String),
    Wsl(WslDirectory),
}

pub(super) type WslDirectories = BTreeMap<String, BTreeMap<String, WslDirectory>>;

// A terminal application can use arbitrary titles, including email addresses.
// Only a shell-shaped title should confirm or revoke a remembered home.
pub(super) fn shell_prompt(title: &str) -> Option<(&str, &str, &str)> {
    let (login, path) = title.split_once(':')?;
    let (user, host) = login.split_once('@')?;
    let path = path.trim_start();
    if matches!(user, "" | "." | "..")
        || host.is_empty()
        || host.contains('@')
        || login.contains('/')
        || login.contains(char::is_whitespace)
        || !path.starts_with(['~', '/'])
    {
        return None;
    }
    Some((user, host, path))
}

impl Directory {
    pub(super) fn display(
        self,
        panes: &mut WslDirectories,
        session: &str,
        id: &str,
        title: &str,
        remember: bool,
    ) -> String {
        match self {
            Self::Ready(path) => {
                if remember && let Some(session) = panes.get_mut(session) {
                    session.remove(id);
                }
                path
            }
            Self::Wsl(mut dir) => {
                if let Some(previous) = panes.get(session).and_then(|panes| panes.get(id)) {
                    dir.inherit(previous);
                }
                dir.observe_title(title);
                let path = dir.display();
                if remember {
                    panes
                        .entry(session.to_owned())
                        .or_default()
                        .insert(id.to_owned(), dir);
                }
                path
            }
        }
    }
}

#[derive(Clone)]
pub(super) struct WslDirectory {
    pid: u64,
    host: Option<String>,
    cwd: String,
    home: Option<String>,
}

impl WslDirectory {
    pub(super) fn owned_by(&self, owner: &Value) -> bool {
        is_wsl(owner) && owner["pid"].as_u64() == Some(self.pid)
    }

    fn inherit(&mut self, previous: &Self) {
        if self.pid == previous.pid
            && self.host == previous.host
            && let Some(home) = &previous.home
            && self
                .cwd
                .strip_prefix(home)
                .is_some_and(|tail| tail.is_empty() || tail.starts_with('/'))
        {
            self.home = Some(home.clone());
        }
    }

    // Rex sees the Windows launcher's home. A matching shell prompt can confirm
    // the Linux home. A program title supplies no new evidence either way.
    pub(super) fn observe_title(&mut self, title: &str) -> bool {
        if let Some((user, host, path)) = shell_prompt(title) {
            self.home = self.confirmed_home(user, host, path).map(str::to_owned);
        }
        self.home.is_some()
    }

    pub(super) fn display(&self) -> String {
        format_display_path(&self.cwd, self.home.as_deref().unwrap_or_default())
    }

    fn confirmed_home(&self, user: &str, host: &str, path: &str) -> Option<&str> {
        if self
            .host
            .as_ref()
            .is_some_and(|h| !h.eq_ignore_ascii_case(host))
        {
            return None;
        }
        let relative = path.strip_prefix('~')?.trim_end_matches('/');
        if !relative.is_empty() && !relative.starts_with('/') {
            return None;
        }
        let home = self.cwd.strip_suffix(relative)?;
        (home.strip_prefix("/home/") == Some(user) || (user == "root" && home == "/root"))
            .then_some(home)
    }
}

pub(super) fn directory(process: &Value, pwd: Option<&Value>) -> Directory {
    let home = process["home"].as_str().unwrap_or_default();
    if needs_reported_directory(process) {
        let (cwd, host) = pwd
            .and_then(|p| reported_location(p["pwd"].as_str()?, true))
            .unwrap_or_else(|| {
                (
                    process_path(process, false).unwrap_or_default().to_owned(),
                    None,
                )
            });
        let owner = &process["foreground"];
        if !home.starts_with('/')
            && is_wsl(owner)
            && let Some(pid) = owner["pid"].as_u64().filter(|&pid| pid != 0)
            && pwd.is_none_or(|p| {
                p["owner"].is_null() || (is_wsl(&p["owner"]) && p["owner"]["pid"] == pid)
            })
            && (cwd.starts_with("/home/") || cwd == "/root" || cwd.starts_with("/root/"))
            && cwd.len() <= 4096
            && host.as_ref().is_none_or(|h| h.len() <= 255)
            && !cwd.chars().any(char::is_control)
            && !cwd.split('/').any(|s| matches!(s, "." | ".."))
        {
            return Directory::Wsl(WslDirectory {
                pid,
                host,
                cwd: cwd.trim_end_matches('/').to_owned(),
                home: None,
            });
        }
        return Directory::Ready(format_display_path(&cwd, home));
    }
    let source = if process["foreground"].is_object() {
        &process["foreground"]
    } else {
        &process["child"]
    };
    Directory::Ready(format_display_path(
        source["cwd"].as_str().unwrap_or_default(),
        home,
    ))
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
        let mut process =
            json!({"home":r"C:\Users\Admin","foreground":{"name":"WSL.EXE","pid":42}});
        let display = |process: &Value, pwd: &str, title: &str| {
            directory(process, Some(&json!({"pwd":pwd}))).display(
                &mut WslDirectories::new(),
                "session",
                "pane",
                title,
                true,
            )
        };
        for (pwd, title, expected) in [
            ("/home/al", "al@pc:~", "~"),
            ("/home/al/", "al@pc:~", "~"),
            ("file://pc/home/al/a%20b", "al@pc:~/a b", "~/a b"),
            ("/root/src", "root@pc: ~/src", "~/src"),
            ("/home/alice/src", "al@pc:~/src", "/home/alice/src"),
            ("/home/al/src", "al@pc:~/old", "/home/al/src"),
            ("/home/al/src", "editor", "/home/al/src"),
            ("/mnt/c/src", "al@pc:~/src", "/mnt/c/src"),
            ("file://other/home/al/src", "al@pc:~/src", "/home/al/src"),
            ("/home/al/../bob", "al@pc:~/../bob", "/home/al/../bob"),
            ("/", "al@pc:~", "/"),
        ] {
            assert_eq!(display(&process, pwd, title), expected, "{pwd} {title}");
        }
        process["home"] = json!("/home/other");
        assert_eq!(display(&process, "/home/al", "al@pc:~"), "/home/al");
    }

    #[test]
    fn wsl_home_is_scoped_to_one_session_pane_process_and_host() {
        let mut panes = WslDirectories::new();
        let mut read = |session, id, pid, pwd: &str, title: &str| {
            let owner = json!({"pid":pid,"name":"wsl.exe"});
            directory(
                &json!({"foreground":owner}),
                Some(&json!({"pwd":pwd,"owner":owner})),
            )
            .display(&mut panes, session, id, title, true)
        };
        let root = "file://pc/home/al/";
        let path = "file://pc/home/al/project%20one";
        let full = "/home/al/project one";
        assert_eq!(read("s", "a", 42, root, "al@pc:~"), "~");
        assert_eq!(read("s", "a", 42, path, "Codex"), "~/project one");
        assert_eq!(read("s", "a", 42, root, ""), "~");
        assert_eq!(read("s", "b", 42, path, "Codex"), full);
        assert_eq!(read("t", "a", 42, path, "Codex"), full);
        assert_eq!(
            read("s", "a", 42, "file://pc/home/alice/src", "Codex"),
            "/home/alice/src"
        );
        assert_eq!(read("s", "a", 42, root, "al@pc:~"), "~");
        assert_eq!(read("s", "a", 43, path, "Codex"), full);
        assert_eq!(read("s", "a", 43, root, "al@pc:~"), "~");
        assert_eq!(
            read("s", "a", 43, "file://other/home/al", "Codex"),
            "/home/al"
        );
        assert_eq!(read("s", "a", 43, root, "al@pc:~"), "~");
        assert_eq!(
            read("s", "a", 43, path, "root@pc:/home/al/project one"),
            full
        );
        assert_eq!(read("s", "a", 43, path, "Codex"), full);
    }

    #[test]
    fn wsl_foreign_pwd_and_explicit_linux_home_override_a_previous_inference() {
        let owner = json!({"pid":42,"name":"wsl.exe"});
        let process = json!({"foreground":owner});
        let pwd = json!({"pwd":"/home/al/src","owner":owner});
        let mut panes = WslDirectories::new();
        let mut show = |process: &Value, pwd: &Value, title: &str| {
            directory(process, Some(pwd)).display(&mut panes, "s", "a", title, true)
        };
        for (next, report) in [
            (
                process.clone(),
                json!({"pwd":"/home/al/src","owner":{"pid":43,"name":"wsl.exe"}}),
            ),
            (
                json!({"foreground":owner,"home":"/home/other"}),
                pwd.clone(),
            ),
            (json!({"foreground":{"name":"wsl.exe"}}), pwd.clone()),
        ] {
            assert_eq!(show(&process, &pwd, "al@pc:~/src"), "~/src");
            assert_eq!(show(&next, &report, "al@pc:~/src"), "/home/al/src");
            assert_eq!(show(&process, &pwd, "Codex"), "/home/al/src");
        }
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
