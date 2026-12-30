// The question about a new version for a folder from an archive. curl is a stand-in here: nothing is asked of the network, and git, which
// has no stand-in, would fail the test.

use std::fs;
use std::sync::{Arc, Mutex};

use serde_json::json;

use super::project_git_tests::on_branch;
use super::start_tests::{inspector, project, FakeWindows, Scene};
use super::update_check_tests::said;
use super::TempDir;
use crate::project_git::Folder;
use crate::project_version::{number, of_folder, takes_back, Versions, MAIN, STAGE};
use crate::update_check::{check, AnswerKind, ProgramEnd, UpdateAnswer};

fn ask(main: ProgramEnd, stage: ProgramEnd) -> UpdateAnswer {
    let temp = TempDir::new();
    let windows = FakeWindows::new(Scene::Nothing);
    windows.curl_says(move |args| match *args.last().unwrap() {
        MAIN => main.clone(),
        STAGE => stage.clone(),
        other => panic!("{other}"),
    });
    check(temp.path(), &Folder::Zip, &windows)
}

fn file(text: &str) -> ProgramEnd {
    said(0, &format!("{text}\n200"), "")
}

fn code(code: u16) -> ProgramEnd {
    said(0, &format!("{{\"message\": \"2026.12.25\"}}\n{code}"), "")
}

fn versions(main: &str, stage: &str) -> UpdateAnswer {
    let text = |text: &str| Some(text.to_string()).filter(|text| !text.is_empty());
    UpdateAnswer { versions: Some(Versions { main: text(main), stage: text(stage) }), ..UpdateAnswer::without_commit(AnswerKind::Versions) }
}

fn silent(kind: AnswerKind, details: Option<&str>) -> UpdateAnswer {
    UpdateAnswer { details: details.map(str::to_string), ..UpdateAnswer::without_commit(kind) }
}

#[test]
fn the_number_of_a_file() {
    for good in ["2026.12.24", "2026.12.24.2", "2026.12.24.10", "2026.12.24.999", "2028.02.29", "2000.02.29", "0001.01.31"] {
        for text in [good.to_string(), format!("{good}\n"), format!("{good}\r\n"), format!("\u{feff}{good}\r\n")] {
            assert_eq!(number(&text).as_deref(), Some(good), "{text:?}");
        }
    }
    // The first of the day: it is read so, and never written so.
    assert_eq!(number("2026.12.24.1\r\n").as_deref(), Some("2026.12.24"));
}

#[test]
fn what_is_no_number() {
    let wrong = [
        "", "\n", "2026", "2026.12", "26.12.24", "2026.1.24", "2026.12.4", "2026.13.01", "2026.00.01", "2026.12.00", "2026.12.32", "2026.11.31",
        "2026.02.29", "2100.02.29", "0000.12.24", "2026.12.24.", "2026.12.24.0", "2026.12.24.02", "2026.12.24.1000", "2026.12.24.2.3", "2026.12.24-1",
        "v2026.12.24", " 2026.12.24", "2026.12.24 ", "2026.12.24\r", "2026.12.24\n\n", "2026.12.24\n2026.12.25", "\n2026.12.24", "+026.12.24",
        "2026.12.24.+2", "\u{0662}026.12.24", "2026.12.24<script>", "https://example.com/", "{\"message\": \"Not Found\"}",
    ];
    for text in wrong {
        assert_eq!(number(text), None, "{text:?}");
    }
}

#[test]
fn both_channels() {
    assert_eq!(ask(file("2026.12.24\r\n"), file("\u{feff}2026.12.29.2\n")), versions("2026.12.24", "2026.12.29.2"));
    // One of them has no such file or branch, holds something else, or did not come: the other one is good without it.
    let words = "curl: (28) Operation timed out";
    for (nothing, kind) in [
        (code(404), AnswerKind::Versions),
        (file("<html>"), AnswerKind::Versions),
        (code(403), AnswerKind::Refused),
        (said(28, "\n000", words), AnswerKind::NoAnswer),
        (ProgramEnd::TimedOut, AnswerKind::NoAnswer),
    ] {
        assert_eq!(ask(nothing.clone(), file("2026.12.29")), versions("", "2026.12.29"), "{nothing:?}");
        assert_eq!(ask(file("2026.12.29"), nothing.clone()), versions("2026.12.29", ""), "{nothing:?}");
        assert_eq!(ask(nothing.clone(), nothing).kind, kind);
    }
}

#[test]
fn no_answer() {
    let words = "curl: (6) Could not resolve host: api.github.com";
    let offline = || said(6, "\n000", &format!("{words}\r\n"));
    assert_eq!(ask(offline(), offline()), silent(AnswerKind::NoAnswer, Some(words)));
    assert_eq!(ask(ProgramEnd::Absent, ProgramEnd::Absent), silent(AnswerKind::NoCurl, None));
    for refused in [301, 403, 500] {
        assert_eq!(ask(code(refused), code(refused)), silent(AnswerKind::Refused, Some(&format!("HTTP {refused}"))));
    }
    assert_eq!(ask(said(0, "", ""), said(0, "", "")), silent(AnswerKind::Refused, None));
}

/// The commands letter by letter: SECURITY.md tells of them.
#[test]
fn what_is_asked() {
    let temp = TempDir::new();
    let windows = FakeWindows::new(Scene::Nothing);
    let asked = Arc::new(Mutex::new(Vec::new()));
    let keeps = asked.clone();
    windows.curl_says(move |args| {
        keeps.lock().unwrap().push(args.join(" "));
        file("2026.12.24")
    });
    check(temp.path(), &Folder::Zip, &windows);
    let mut asked = asked.lock().unwrap().clone();
    asked.sort();
    let expected = ["main", "stage"].map(|branch| {
        format!(
            "-q -sS --proto =https --connect-timeout 10 --max-time 20 --user-agent L2SinglePlayer-launcher --header Accept: \
             application/vnd.github.raw+json --write-out \\n%{{http_code}} \
             https://api.github.com/repos/ViacheslavNechyporenko/L2SinglePlayer/contents/VERSION?ref={branch}"
        )
    });
    assert_eq!(asked, expected);
}

/// By the button of the page: a folder without git and with a VERSION of its own. Nobody asks for it here.
#[test]
fn the_folder_from_an_archive() {
    let temp = project();
    let _ = fs::remove_dir_all(temp.path().join(".git"));
    let windows = FakeWindows::new(Scene::Nothing);
    windows.curl_says(|_| file("2026.12.29"));
    let inspector = inspector(&temp, &windows);
    assert_eq!(inspector.inspect().setup.unwrap().folder, Folder::Zip);
    assert_eq!(inspector.check_update(), versions("2026.12.29", "2026.12.29"));
}

/// A folder that knows its commit too: the player looks where he may go. The start-up question is another one, and it asks git.
#[test]
fn the_numbers_for_a_folder_on_a_channel() {
    let temp = project();
    on_branch(&temp, "main", &"a".repeat(40));
    let windows = FakeWindows::new(Scene::Nothing);
    windows.curl_says(|args| file(if *args.last().unwrap() == MAIN { "2026.12.24" } else { "2026.12.25.2" }));
    assert_eq!(inspector(&temp, &windows).check_channels(), versions("2026.12.24", "2026.12.25.2"));
    windows.curl_says(|_| said(6, "\n000", "curl: (6) Could not resolve host"));
    assert_eq!(inspector(&temp, &windows).check_channels().kind, AnswerKind::NoAnswer);

    // Not a folder of the game: nobody is asked.
    let nowhere = TempDir::new();
    windows.curl_says(|_| panic!("asked"));
    assert_eq!(inspector(&nowhere, &windows).check_channels(), UpdateAnswer::closed());
}

#[test]
fn the_number_of_the_folder() {
    let temp = TempDir::new();
    assert_eq!(of_folder(temp.path()), None);
    for (text, expected) in [("2026.12.24\r\n", Some("2026.12.24")), (" x \nmore", Some("x")), ("\n2026.12.24", None), ("", None)] {
        temp.file("VERSION", text);
        assert_eq!(of_folder(temp.path()).as_deref(), expected, "{text:?}");
    }
}

#[test]
fn whether_a_channel_takes_back() {
    let windows = FakeWindows::new(Scene::Nothing);
    let ask = |here: &str, there: ProgramEnd| {
        let temp = TempDir::new();
        temp.file("VERSION", here);
        windows.curl_says(move |args| if *args.last().unwrap() == STAGE { there.clone() } else { panic!("{args:?}") });
        takes_back(temp.path(), "stage", &windows)
    };
    for (here, there, back) in [
        ("2026.12.24", "2026.12.24", false),
        ("2026.12.24", "2026.12.24.2", false),
        ("2026.12.24.1", "2026.12.24", false),
        ("2026.12.24.9", "2026.12.24.10", false),
        ("2026.12.31.4", "2027.01.01", false),
        ("2026.12.24.2", "2026.12.24", true),
        ("2026.12.24.10", "2026.12.24.9", true),
        ("2026.12.29", "2026.12.25.2", true),
    ] {
        assert_eq!(ask(&format!("{here}\r\n"), file(there)), Some(back), "{here} -> {there}");
    }
    // Not known is not "no": there is no number there, no answer, no number here.
    for (here, there) in [("2026.12.24", code(404)), ("2026.12.24", ProgramEnd::TimedOut), ("mine", file("2026.12.24")), ("", file("2026.12.24"))] {
        assert_eq!(ask(here, there), None, "{here}");
    }
    windows.curl_says(|_| panic!("asked"));
    assert_eq!(takes_back(TempDir::new().path(), "dev", &windows), None);
}

#[test]
fn shape() {
    let expected = json!({
        "kind": "versions", "branch": null, "sha": null, "tip": null, "count": null, "versions": {"main": "2026.12.24", "stage": null}, "details": null
    });
    assert_eq!(serde_json::to_value(versions("2026.12.24", "")).unwrap(), expected);
}
