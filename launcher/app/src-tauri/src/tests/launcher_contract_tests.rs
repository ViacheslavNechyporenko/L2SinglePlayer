// Whether this launcher understands the project: the number in the folder and in a branch on GitHub. curl is a stand-in here.

use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;

use serde_json::json;

use super::setup_job_tests::{numbers, setup, states, to_the_end, world_at_work};
use super::sleeper_tests::Test;
use super::start_tests::{brief, inspector, project, FakeWindows, Scene};
use super::update_check_tests::said;
use super::TempDir;
use crate::hidden_step::FailureKind;
use crate::launcher_contract::{fits_branch, fits_folder, FILE, KNOWN};
use crate::project_version::ACCEPT;
use crate::setup_job::{JobResult, Unfit};
use crate::setup_plan::StageId::{Asleep, Bots, Download, Look, Replace};
use crate::setup_plan::{Closed, JobKind};
use crate::setup_progress::StageState::{Failed, Waiting};
use crate::update_check::ProgramEnd;

const NEWER: u32 = KNOWN + 1;

/// The project this launcher is built with is one it can work with, and it knows no number that is not there yet.
#[test]
fn the_number_of_this_project() {
    let root = Path::new(env!("CARGO_MANIFEST_DIR")).ancestors().nth(3).unwrap();
    let text = std::fs::read_to_string(root.join(FILE)).unwrap();
    assert_eq!(text.trim(), KNOWN.to_string());
}

#[test]
fn the_number_of_the_folder() {
    let temp = TempDir::new();
    assert!(fits_folder(temp.path()), "a project older than the file");
    let known = KNOWN.to_string();
    for (text, fits) in [
        (known.clone(), true),
        (format!("\u{feff}{known}\r\nwords for people\r\n"), true),
        ("0\n".into(), true),
        (format!("{NEWER}\r\n"), false),
        (String::new(), false),
        ("one\n".into(), false),
        ("-1\n".into(), false),
        ("99999999999999\n".into(), false),
    ] {
        temp.file(FILE, &text);
        assert_eq!(fits_folder(temp.path()), fits, "{text:?}");
    }
}

#[test]
fn the_number_of_a_branch() {
    let ask = |end: ProgramEnd| {
        let windows = FakeWindows::new(Scene::Nothing);
        windows.curl_says(move |args| {
            let url = "https://api.github.com/repos/ViacheslavNechyporenko/L2SinglePlayer/contents/setup/launcher_contract.txt?ref=stage";
            assert_eq!((args[11], *args.last().unwrap()), (ACCEPT, url));
            end.clone()
        });
        fits_branch(&windows, "stage")
    };
    assert_eq!(ask(said(0, &format!("{KNOWN}\r\n\n200"), "")), Some(true));
    assert_eq!(ask(said(0, &format!("{NEWER}\n\n200"), "")), Some(false));
    assert_eq!(ask(said(0, "{\"message\": \"Not Found\"}\n404", "")), Some(true), "a branch older than the file");
    // Nobody has said that it does not fit.
    for silence in [said(0, "{}\n403", ""), said(0, "", ""), said(28, "", "curl: (28)"), ProgramEnd::TimedOut, ProgramEnd::Absent] {
        assert_eq!(ask(silence.clone()), None, "{silence:?}");
    }
}

/// `number` - of the branch the update goes to.
fn world_with(number: u32) -> (Test, Arc<AtomicBool>) {
    let test = world_at_work();
    let asked = Arc::new(AtomicBool::new(false));
    let seen = asked.clone();
    test.windows.curl_says(move |args| {
        assert!(args.last().unwrap().ends_with("?ref=dev"));
        seen.store(true, Ordering::SeqCst);
        said(0, &format!("{number}\n\n200"), "")
    });
    (test, asked)
}

/// The world works on as if nobody had pressed, and git was not asked for anything.
#[test]
fn a_version_for_a_newer_launcher() {
    let (test, asked) = world_with(NEWER);
    let before = brief(&test.inspector.inspect());
    test.inspector.update_project(true, None).unwrap();
    let end = to_the_end(&test.inspector);
    assert!(asked.load(Ordering::SeqCst));
    assert_eq!((end.kind, &end.result), (JobKind::Update, &JobResult::NotFit { why: Unfit::OldLauncher }));
    assert_eq!(serde_json::to_value(&end.result).unwrap(), json!({"kind": "notFit", "why": "oldLauncher"}));
    let waiting = [Asleep, Download, Replace, Bots].map(|stage| (stage, Waiting));
    assert_eq!(states(&end), [&[(Look, Failed)][..], &waiting].concat());
    assert!(test.posts().is_empty() && numbers(&test.windows).is_empty());
    let state = test.inspector.inspect();
    assert_eq!((brief(&state), state.setup.unwrap().closed), (before, None));
}

/// The folder itself: nothing is begun in it, and the world is not asked to fall asleep. To play is not forbidden.
#[test]
fn a_folder_for_a_newer_launcher() {
    let temp = project();
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    let before = inspector.inspect();
    assert_eq!(before.setup.as_ref().unwrap().closed, None);
    temp.file(FILE, format!("{NEWER}\r\n"));
    let after = inspector.inspect();
    assert_eq!(brief(&after), brief(&before));
    assert_eq!(after.setup.unwrap().closed, Some(Closed::OldLauncher));
    assert_eq!(serde_json::to_value(Closed::OldLauncher).unwrap(), json!("oldLauncher"));
    let refused = inspector.update_project(true, Some("stage")).unwrap().step_failure.unwrap();
    assert_eq!(refused.kind, FailureKind::Closed);
    assert!(setup(&inspector).last.is_none() && numbers(&windows).is_empty());
}
