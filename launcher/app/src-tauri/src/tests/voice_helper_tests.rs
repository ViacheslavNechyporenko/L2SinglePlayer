// "Turn the voice on" by the command of the page. The start file is a stand-in; the lock of the helper is a real one, held the way Java
// holds it (FileChannel.tryLock - a lock of the bytes, not of the file).

use std::fs::{self, File};
use std::io;
use std::path::Path;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};

use serde_json::json;

use super::llm_job_tests::Scenery;
use super::setup_job_tests::{numbers, open_gate, Stub};
use super::start_tests::{FakeWindows, Scene};
use super::step_lock_tests::{hold, UPDATE, VOICE as VOICE_LOCK};
use super::voice_job_tests::without_all_three;
use super::TempDir;
use crate::hidden_step::{FailureKind, StepFailure};
use crate::project::{Inspector, ProjectState};
use crate::voice_helper::works;
use crate::voice_plan::{self, Engines, Helper, VoiceLock, VoiceView};

const LOCK: &str = r"voice\tmp\helper.lock";
const GUIDES: [&str; 2] = [r"docs\companion_guide.html", r"docs\companion_guide.pdf"];

/// The helper has begun: it keeps the lock as long as the file is open.
fn helper(root: &Path) -> File {
    fs::create_dir_all(root.join(r"voice\tmp")).unwrap();
    let file = File::options().read(true).write(true).create(true).truncate(false).open(root.join(LOCK)).unwrap();
    file.try_lock().unwrap();
    file
}

fn with_engines() -> Scenery {
    let scenery = without_all_three();
    voice_plan::FILES.iter().for_each(|file| drop(scenery.0.file(file, "")));
    scenery.0.file(voice_plan::START, "@echo off\r\n");
    scenery
}

fn voice(state: ProjectState) -> VoiceView {
    state.voice.unwrap()
}

fn answered(inspector: &Inspector) -> Helper {
    let begun = Instant::now();
    loop {
        let helper = voice(inspector.inspect()).helper;
        if helper != Helper::Asking {
            return helper;
        }
        assert!(begun.elapsed() < Duration::from_secs(20));
        std::thread::sleep(Duration::from_millis(3));
    }
}

/// The start file ends with this code as soon as the gate is open. Counts the starts.
fn file_ends(windows: &FakeWindows, gate: &Arc<AtomicBool>, code: i32) -> Arc<AtomicUsize> {
    let starts = Arc::new(AtomicUsize::new(0));
    let (gate, counts) = (gate.clone(), starts.clone());
    windows.voice_does(move |_| {
        counts.fetch_add(1, Ordering::SeqCst);
        Ok(Box::new(Stub { gate: gate.clone(), code }))
    });
    starts
}

fn failed(kind: FailureKind, details: Option<&str>) -> Helper {
    Helper::Failed { failure: StepFailure { kind, details: details.map(str::to_string) } }
}

#[test]
fn the_lock_of_the_helper() {
    let temp = TempDir::new();
    assert!(!works(temp.path()), "no file");
    temp.file(LOCK, "");
    assert!(!works(temp.path()), "it was left behind");
    // Java makes an empty file and writes nothing into it.
    for text in ["", "42"] {
        temp.file(LOCK, text);
        let lock = helper(temp.path());
        assert!(works(temp.path()), "{text:?}");
        drop(lock);
        assert!(!works(temp.path()), "{text:?} is free again");
    }
    // Looking never takes it.
    works(temp.path());
    drop(helper(temp.path()));
}

#[test]
fn turned_on() {
    let (temp, windows, inspector) = with_engines();
    windows.now(Scene::Nothing);
    let before = voice(inspector.inspect());
    assert_eq!((before.engines, before.helper, before.locked), (Engines::Ready, Helper::Off, None), "it needs no world");
    let gate = Arc::new(AtomicBool::new(false));
    let starts = file_ends(&windows, &gate, 0);
    assert_eq!(voice(inspector.start_voice()).helper, Helper::Asking);
    // The question of Windows has no limit.
    std::thread::sleep(Duration::from_millis(400));
    assert_eq!(voice(inspector.start_voice()).helper, Helper::Asking, "the second press");
    gate.store(true, Ordering::SeqCst);
    let lock = helper(temp.path());
    assert_eq!(answered(&inspector), Helper::Works);
    assert_eq!(voice(inspector.start_voice()).helper, Helper::Works);
    assert_eq!(starts.load(Ordering::SeqCst), 1);
    // The player has closed its window.
    std::thread::sleep(Duration::from_millis(50));
    drop(lock);
    assert_eq!(answered(&inspector), Helper::Off);
}

#[test]
fn the_player_said_no() {
    let (temp, windows, inspector) = with_engines();
    file_ends(&windows, &open_gate(), 1);
    assert_eq!(inspector.start_voice().step_failure, None);
    assert_eq!(answered(&inspector), Helper::Refused);
    // The next launch by hand: the old "no" is over for good.
    let lock = helper(temp.path());
    assert_eq!(answered(&inspector), Helper::Works);
    drop(lock);
    assert_eq!(answered(&inspector), Helper::Off);
    // And one more press is one more question.
    let starts = file_ends(&windows, &open_gate(), 1);
    inspector.start_voice();
    answered(&inspector);
    assert_eq!(starts.load(Ordering::SeqCst), 1);
}

/// He said "yes", and the helper has not begun: it could not be built, or its window was closed.
#[test]
fn it_did_not_begin() {
    let (_temp, windows, inspector) = with_engines();
    file_ends(&windows, &open_gate(), 0);
    inspector.start_voice();
    assert_eq!(answered(&inspector), failed(FailureKind::TimedOut, None));
    windows.voice_does(|_| Err(io::Error::other("no such file")));
    inspector.start_voice();
    assert_eq!(answered(&inspector), failed(FailureKind::NotStarted, Some("no such file")));
}

/// A launcher with the rights of the administrator: Windows asks nothing, and the file is the helper itself.
#[test]
fn with_the_rights_already() {
    let (temp, windows, inspector) = with_engines();
    windows.has_rights.store(true, Ordering::SeqCst);
    file_ends(&windows, &open_gate(), 1);
    inspector.start_voice();
    assert_eq!(answered(&inspector), failed(FailureKind::Failed, Some("exit code 1")), "nobody was asked, so nobody refused");
    // It builds the program for good.
    let gate = Arc::new(AtomicBool::new(false));
    file_ends(&windows, &gate, 0);
    inspector.start_voice();
    assert_eq!(answered(&inspector), failed(FailureKind::TimedOut, None));
    inspector.start_voice();
    let _lock = helper(temp.path());
    assert_eq!(answered(&inspector), Helper::Works);
}

#[test]
fn why_it_cannot_be() {
    let (temp, windows, inspector) = without_all_three();
    let press = |expected: VoiceLock| {
        let state = inspector.start_voice();
        assert_eq!(state.step_failure.as_ref().map(|failure| failure.kind), Some(FailureKind::Closed), "{expected:?}");
        assert_eq!(voice(state).locked, Some(expected));
    };
    press(VoiceLock::NoFile);
    temp.file(voice_plan::START, "");
    press(VoiceLock::NotReady);
    assert_eq!(voice(inspector.inspect()).engines, Engines::None);
    temp.file(voice_plan::FILES[0], "");
    press(VoiceLock::NotReady);
    assert_eq!(voice(inspector.inspect()).engines, Engines::Partial);
    voice_plan::FILES.iter().for_each(|file| drop(temp.file(file, "")));
    // Step 25 of the window of the wizard, and one that changes the server.
    for (lock, expected) in [(VOICE_LOCK, VoiceLock::Loading), (UPDATE, VoiceLock::Updating)] {
        temp.folder(r"setup\logs");
        let step = hold(&temp.path().join(lock));
        press(expected);
        drop(step);
    }
    assert_eq!(voice(inspector.inspect()).locked, None);
    assert!(numbers(&windows).is_empty());
}

#[test]
fn the_guide_is_opened() {
    let (temp, windows, inspector) = with_engines();
    assert!(!voice(inspector.open_companion_guide().unwrap()).guide);
    assert!(windows.opened.lock().unwrap().is_empty());
    // The page alone, then the one to print beside it: that one goes first.
    let guides = GUIDES.map(|name| {
        let guide = temp.file(name, "");
        assert!(voice(inspector.open_companion_guide().unwrap()).guide, "{name}");
        guide.to_str().unwrap().to_string()
    });
    assert_eq!(*windows.opened.lock().unwrap(), guides);
}

#[test]
fn what_the_page_gets() {
    let view = |helper, locked| serde_json::to_value(VoiceView { engines: Engines::Ready, helper, locked, guide: true }).unwrap();
    assert_eq!(view(Helper::Works, None), json!({"engines": "ready", "helper": {"kind": "works"}, "locked": null, "guide": true}));
    assert_eq!(
        view(failed(FailureKind::TimedOut, None), Some(VoiceLock::NotReady)),
        json!({
            "engines": "ready",
            "helper": {"kind": "failed", "failure": {"kind": "timedOut", "details": null}},
            "locked": "notReady",
            "guide": true
        })
    );
    for (helper, word) in [(Helper::Off, "off"), (Helper::Asking, "asking"), (Helper::Refused, "refused")] {
        assert_eq!(view(helper, None)["helper"], json!({"kind": word}));
    }
    for (lock, word) in [(VoiceLock::NoFile, "noFile"), (VoiceLock::Updating, "updating"), (VoiceLock::Loading, "loading")] {
        assert_eq!(view(Helper::Off, Some(lock))["locked"], word);
    }
    for (engines, word) in [(Engines::Partial, "partial"), (Engines::None, "none")] {
        assert_eq!(serde_json::to_value(engines).unwrap(), word);
    }
}

/// The start of the real file is not tried here: it asks Windows for the rights.
#[test]
fn no_file_no_window() {
    let temp = TempDir::new();
    let error = crate::launch::start_voice(temp.path()).err().unwrap();
    assert_eq!(error.kind(), io::ErrorKind::NotFound);
}
