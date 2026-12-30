// The question about a new version of the launcher. curl is a stand-in here: nothing is asked of the network.

use std::path::PathBuf;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;

use serde_json::{json, Value};

use super::start_tests::{FakeWindows, Scene};
use super::TempDir;
use crate::github::{args, curl};
use crate::launcher_release::{check, page_of, LauncherAnswer, Number, ReleaseAnswer, ACCEPT, SETUP_FILE};
use crate::project::Inspector;
use crate::update_check::ProgramEnd;

fn number(text: &str) -> Number {
    Number::parse(text).unwrap_or_else(|| panic!("{text}"))
}

fn said(code: i32, out: &str, err: &str) -> ProgramEnd {
    ProgramEnd::Code { code, out: out.into(), err: err.into() }
}

fn ask(end: ProgramEnd) -> LauncherAnswer {
    let windows = FakeWindows::new(Scene::Nothing);
    windows.curl_says(move |_| end.clone());
    check(&windows)
}

/// (the release, the trial one)
fn found(list: Value) -> (Option<String>, Option<String>) {
    let answer = ask(said(0, &format!("{list}\n200"), ""));
    assert_eq!((answer.kind, &answer.details), (ReleaseAnswer::Answered, &None));
    (answer.release, answer.trial)
}

/// As GitHub describes it, with a part of what is not looked at.
fn release(tag: &str, prerelease: bool) -> Value {
    json!({
        "html_url": "https://example.com/", "tag_name": tag, "name": "<b>name</b>", "draft": false, "prerelease": prerelease,
        "body": "a\nb", "assets": [{"name": "notes.txt", "state": "uploaded"}, {"name": SETUP_FILE, "state": "uploaded", "size": 1}]
    })
}

fn with(mut release: Value, key: &str, value: Value) -> Value {
    release[key] = value;
    release
}

fn some(release: &str, trial: &str) -> (Option<String>, Option<String>) {
    let text = |text: &str| Some(text.to_string()).filter(|text| !text.is_empty());
    (text(release), text(trial))
}

#[test]
fn the_order_of_the_versions() {
    let order = ["0.1.0-beta.1", "0.1.0", "0.2.0-beta.1", "0.2.0-beta.2", "0.2.0-beta.10", "0.2.0", "0.2.1-beta.1", "0.2.1", "0.10.0", "1.0.0"];
    for (at, text) in order.iter().enumerate() {
        assert_eq!(number(text).to_string(), *text);
        for (other_at, other) in order.iter().enumerate() {
            assert_eq!(number(text).cmp(&number(other)), at.cmp(&other_at), "{text} and {other}");
        }
    }
}

const NO_NUMBERS: [&str; 24] = [
    "", "1", "1.2", "1.2.3.4", "1.2.", ".1.2", "1..2", "v1.2.3", "01.2.3", "1.02.3", "1.2.3-", "1.2.3-beta", "1.2.3-beta.", "1.2.3-beta.0",
    "1.2.3-beta.01", "1.2.3-rc.1", "1.2.3-beta.1.2", "1.2.3+x", " 1.2.3", "1.2.3\n", "+1.2.3", "1.2.4294967296", "1.2.3/../x", "1.2.3-beta.1&calc",
];

#[test]
fn what_is_no_number() {
    for text in NO_NUMBERS {
        assert_eq!(Number::parse(text), None, "{text:?}");
    }
}

/// The three files of the launcher name one version, and it can be compared with the others.
#[test]
fn the_version_of_this_launcher() {
    let own = env!("CARGO_PKG_VERSION");
    assert_eq!(number(own).to_string(), own);
    let version = |text: &str| serde_json::from_str::<Value>(text).unwrap()["version"].clone();
    assert_eq!(version(include_str!("../../tauri.conf.json")), own);
    assert_eq!(version(include_str!("../../../package.json")), own);
    let lock: Value = serde_json::from_str(include_str!("../../../package-lock.json")).unwrap();
    assert_eq!((&lock["version"], &lock["packages"][""]["version"]), (&json!(own), &json!(own)));
}

#[test]
fn the_last_versions_of_the_launcher() {
    let list = json!([
        release("launcher-v0.2.0-beta.2", true),
        release("launcher-v0.3.0-beta.1", true),
        release("launcher-v0.1.0", false),
        release("launcher-v0.2.0", false),
        release("launcher-v0.2.0-beta.10", true),
    ]);
    assert_eq!(found(list), some("0.2.0", "0.3.0-beta.1"));
    // Either mark makes it a trial one.
    assert_eq!(found(json!([release("launcher-v0.4.0", true), release("launcher-v0.3.0-beta.1", false)])), some("", "0.4.0"));
    assert_eq!(found(json!([])), some("", ""));
}

#[test]
fn what_is_passed_by() {
    let good = || release("launcher-v9.0.0", false);
    let assets = |name: &str, state: &str| with(good(), "assets", json!([{"name": name, "state": state}]));
    let others = [
        with(good(), "draft", json!(true)),
        with(good(), "tag_name", json!("v9.0.0")),
        with(good(), "tag_name", json!("9.0.0")),
        with(good(), "tag_name", json!("launcher-v9.0")),
        with(good(), "tag_name", json!("Launcher-v9.0.0")),
        with(good(), "tag_name", json!("launcher-v9.0.0/../../..")),
        with(good(), "tag_name", Value::Null),
        with(good(), "assets", json!([])),
        with(good(), "assets", Value::Null),
        assets("L2SinglePlayer-setup.zip", "uploaded"),
        assets(SETUP_FILE, "starter"),
        json!("launcher-v9.0.0"),
        Value::Null,
    ];
    for other in others {
        assert_eq!(found(json!([other, release("launcher-v0.2.0", false)])), some("0.2.0", ""), "{other}");
    }
    assert_eq!(found(json!([good()])), some("9.0.0", ""));
}

#[test]
fn no_answer() {
    let silent = |kind, details: Option<&str>| LauncherAnswer { kind, release: None, trial: None, details: details.map(str::to_string) };
    assert_eq!(ask(ProgramEnd::Absent), silent(ReleaseAnswer::NoCurl, None));
    assert_eq!(ask(ProgramEnd::TimedOut), silent(ReleaseAnswer::NoAnswer, None));
    let words = "curl: (6) Could not resolve host: api.github.com";
    // curl writes the code also when there was no answer.
    assert_eq!(ask(said(6, "\n000", &format!("{words}\r\n"))), silent(ReleaseAnswer::NoAnswer, Some(words)));
    let list = json!([release("launcher-v9.0.0", false)]);
    for code in [301, 403, 404, 500] {
        let expected = silent(ReleaseAnswer::Refused, Some(&format!("HTTP {code}")));
        assert_eq!(ask(said(0, &format!("{{\"message\": \"<script>\"}}\n{code}"), "")), expected);
        assert_eq!(ask(said(0, &format!("{list}\n{code}"), "")), expected);
    }
    for broken in ["", "[", "{}", "null", "<html></html>"] {
        assert_eq!(ask(said(0, &format!("{broken}\n200"), "")), silent(ReleaseAnswer::Refused, Some("HTTP 200")), "{broken}");
    }
    assert_eq!(ask(said(0, "", "")), silent(ReleaseAnswer::Refused, None));
}

/// The command letter by letter: SECURITY.md tells of it.
#[test]
fn what_is_asked() {
    let expected = [
        ["-q", "-sS", "--proto", "=https", "--connect-timeout", "10", "--max-time", "20"].as_slice(),
        &["--user-agent", "L2SinglePlayer-launcher", "--header", "Accept: application/vnd.github+json"],
        &["--write-out", "\\n%{http_code}", "https://api.github.com/repos/ViacheslavNechyporenko/L2SinglePlayer/releases?per_page=30"],
    ];
    let windows = FakeWindows::new(Scene::Nothing);
    windows.curl_says(move |args| {
        assert_eq!(args, expected.concat());
        said(0, "[]\n200", "")
    });
    assert_eq!(check(&windows).kind, ReleaseAnswer::Answered);
}

/// The curl.exe of this Windows itself, without the network: it takes these arguments and refuses all but https before it goes anywhere.
#[test]
fn the_curl_of_windows() {
    let ProgramEnd::Code { code: 0, out, .. } = curl(&["-q", "--version"]) else { panic!() };
    assert!(out.starts_with("curl ") && out.contains("https"), "{out}");
    let ProgramEnd::Code { code: 1, out, err } = curl(&args(ACCEPT, "http://127.0.0.1:9/")) else { panic!() };
    assert_eq!((out.trim(), err.starts_with("curl: (1) ")), ("000", true), "{err}");
}

/// There is no project at all, and Git is never called.
#[test]
fn the_folder_is_not_asked_about() {
    let temp = TempDir::new();
    let windows = FakeWindows::new(Scene::Nothing);
    let asked = Arc::new(AtomicUsize::new(0));
    let counts = asked.clone();
    windows.curl_says(move |_| {
        counts.fetch_add(1, Ordering::SeqCst);
        said(0, &format!("{}\n200", json!([release("launcher-v0.2.0", false)])), "")
    });
    let inspector = Inspector::new("0.1.0", Some(temp.folder("empty")), PathBuf::new(), windows);
    for times in 1..=2 {
        assert_eq!(inspector.check_launcher().release.as_deref(), Some("0.2.0"));
        assert_eq!(asked.load(Ordering::SeqCst), times);
    }
}

#[test]
fn the_page_of_a_version() {
    let temp = TempDir::new();
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = Inspector::new("0.1.0", Some(temp.folder("empty")), PathBuf::new(), windows.clone());
    for text in NO_NUMBERS.into_iter().chain(["https://example.com/", r"C:\Windows\System32\calc.exe"]) {
        assert_eq!(inspector.open_launcher_page(text), Err("notAVersion".to_string()), "{text:?}");
    }
    assert!(windows.opened.lock().unwrap().is_empty());
    for text in ["0.2.0", "0.2.0-beta.3"] {
        assert_eq!(inspector.open_launcher_page(text), Ok(()));
        let page = format!("https://github.com/ViacheslavNechyporenko/L2SinglePlayer/releases/tag/launcher-v{text}");
        assert_eq!(page_of(number(text)), page);
        assert_eq!(windows.opened.lock().unwrap().pop(), Some(page));
    }
    windows.refuse.store(true, Ordering::SeqCst);
    assert!(inspector.open_launcher_page("0.2.0").is_err());
}

#[test]
fn shape() {
    let answer = ask(said(0, &format!("{}\n200", json!([release("launcher-v0.2.0", false)])), ""));
    assert_eq!(serde_json::to_value(answer).unwrap(), json!({"kind": "answered", "release": "0.2.0", "trial": null, "details": null}));
    let kinds = [ReleaseAnswer::NoCurl, ReleaseAnswer::NoAnswer, ReleaseAnswer::Refused];
    assert_eq!(serde_json::to_value(kinds).unwrap(), json!(["noCurl", "noAnswer", "refused"]));
}
