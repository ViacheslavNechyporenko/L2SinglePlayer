// The steps of the wizard and of launchers that left no record: seen from the first check on, and nobody is asked for nothing.

use std::fs;
use std::sync::atomic::Ordering;
use std::sync::Arc;

use super::llm_job_tests::without_the_model;
use super::setup_job_tests::{new_folder, numbers, setup, world_at_work};
use super::sleeper_tests::{Test, RESTART, STOP};
use super::start_tests::{brief, inspector, project, FakeWindows, Scene};
use super::step_lock_tests::{hold, BUILD};
use super::TempDir;
use crate::hidden_step::FailureKind;
use crate::server_rates::Lock;
use crate::setup_plan::Closed;
use crate::verdict::{Action, World};

fn line(temp: &TempDir, step: &str) -> String {
    format!("powershell -NoProfile -File \"{}\"", temp.path().join("setup").join(step).display())
}

fn runs(windows: &FakeWindows, lines: Vec<String>) {
    *windows.powershells.lock().unwrap() = Some(lines);
}

fn asked(windows: &Arc<FakeWindows>) -> usize {
    windows.powershells_asked.swap(0, Ordering::SeqCst)
}

#[test]
fn seen_at_once_and_as_long_as_it_works() {
    // Neither step has a lock: a folder where nothing is installed, and one where all is.
    let new = (new_folder as fn() -> _, "01_setup.ps1", Lock::NoStep);
    for (scenery, step, locked) in [new, (whole_folder, "06_geodata.ps1", Lock::Updating)] {
        let (temp, windows, inspector): (TempDir, _, Arc<crate::project::Inspector>) = scenery();
        runs(&windows, vec![line(&temp, step)]);
        for _ in 0..3 {
            let state = inspector.inspect();
            assert_eq!(brief(&state), (World::Updating, None), "{step}");
            let view = state.setup.unwrap();
            assert_eq!((view.closed, view.job, view.last, view.needs_sleep), (Some(Closed::Busy), None, None, false));
            assert_eq!(state.server_rates.unwrap().locked, Some(locked));
            assert_eq!(asked(&windows), 1);
        }
        assert!(!inspector.world_lives(), "it is not ours to keep");
        // The world does not wake beside it.
        inspector.wake_world(true, true).unwrap();
        assert_eq!(windows.starts(), (0, 0));

        runs(&windows, vec![]);
        assert_eq!(setup(&inspector).closed, None);
        asked(&windows);
        for _ in 0..5 {
            assert_ne!(brief(&inspector.inspect()).0, World::Updating);
        }
        assert_eq!(asked(&windows), 0, "nothing works, and nobody is asked");
    }
}

fn whole_folder() -> (TempDir, Arc<FakeWindows>, Arc<crate::project::Inspector>) {
    let temp = project();
    temp.file(r"server\game\config\Rates.ini", "RateXp = 10\r\n");
    temp.file(r"setup\33_server_rates.ps1", "");
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    (temp, windows, inspector)
}

/// Begun after the launcher was opened: a press meets it, and from then on it is seen.
#[test]
fn seen_after_a_press() {
    let (temp, windows, inspector) = new_folder();
    inspector.inspect();
    runs(&windows, vec![line(&temp, "02_database.ps1")]);
    assert_eq!(setup(&inspector).closed, None);
    asked(&windows);
    let state = inspector.install_server(false, false, false, false, None);
    assert_eq!(state.step_failure.map(|failure| failure.kind), Some(FailureKind::Busy));
    assert_eq!((state.setup.unwrap().closed, brief(&inspector.inspect()).0), (Some(Closed::Busy), World::Updating));
    runs(&windows, vec![]);
    assert_eq!(setup(&inspector).closed, None);
    assert!(numbers(&windows).is_empty());
}

#[test]
fn the_model_of_somebody_else() {
    let (temp, windows, inspector) = without_the_model();
    runs(&windows, vec![line(&temp, "08_llm.ps1")]);
    let state = inspector.inspect();
    assert_eq!((brief(&state), state.setup.unwrap().closed), ((World::Playable, Some(Action::Wake)), Some(Closed::LlmElsewhere)));
    assert_eq!(state.llm.unwrap().locked, Some(crate::llm_switch::Lock::LlmElsewhere));
    // A step of the server beside it closes the world.
    runs(&windows, vec![line(&temp, "08_llm.ps1"), line(&temp, "32_local_db.ps1")]);
    assert_eq!((brief(&inspector.inspect()).0, setup(&inspector).closed), (World::Updating, Some(Closed::Busy)));
    runs(&windows, vec![]);
    let state = inspector.inspect();
    assert_eq!((state.setup.unwrap().closed, state.llm.unwrap().locked), (None, None));
}

/// Neither can the world be put to sleep beside a step of the server, whoever has begun it: it closes the start in the same way.
#[test]
fn the_world_at_work() {
    let sleep = |test: &Test| test.inspector.inspect().sleep.map(|sleep| (sleep.can_sleep, sleep.can_restart)).unwrap();
    for (step, open) in [("01_setup.ps1", false), ("08_llm.ps1", true)] {
        let test = world_at_work();
        runs(&test.windows, vec![line(&test.temp, step)]);
        assert_eq!(sleep(&test), (open, open), "{step}");
        test.answers(STOP, true, test.world("countdown", Some("stop"), Some("console"), 30));
        test.answers(RESTART, true, test.world("countdown", Some("restart"), Some("console"), 30));
        if !open {
            test.inspector.restart_world();
            test.inspector.sleep_world(false);
            assert!(test.posts().is_empty(), "{step}");
            runs(&test.windows, vec![]);
            assert_eq!(sleep(&test), (true, true));
        }
        test.inspector.sleep_world(false);
        assert_eq!(test.posts(), [STOP], "{step}");
    }
    // By the lock, with nobody asked.
    let test = world_at_work();
    assert_eq!(sleep(&test), (true, true));
    let _step = hold(&test.temp.file(BUILD, ""));
    assert_eq!(sleep(&test), (false, false));
}

/// Windows does not tell: nothing new is known, and it is asked again.
#[test]
fn when_windows_is_silent() {
    let (temp, windows, inspector) = new_folder();
    *windows.powershells.lock().unwrap() = None;
    assert_eq!((setup(&inspector).closed, asked(&windows)), (None, 1));
    runs(&windows, vec![line(&temp, "01_setup.ps1")]);
    assert_eq!(setup(&inspector).closed, Some(Closed::Busy));
    *windows.powershells.lock().unwrap() = None;
    assert_eq!(setup(&inspector).closed, Some(Closed::Busy), "what was seen stays");
    runs(&windows, vec![]);
    assert_eq!(setup(&inspector).closed, None);
}

/// Step 09 is seen both ways; the lock it has left behind is not one.
#[test]
fn a_step_with_a_lock() {
    let (temp, windows, inspector) = whole_folder();
    runs(&windows, vec![line(&temp, "09_build_bots.ps1")]);
    let step = hold(&temp.file(BUILD, ""));
    assert_eq!(setup(&inspector).closed, Some(Closed::Busy));
    drop(step);
    fs::remove_file(temp.path().join(BUILD)).unwrap();
    assert_eq!(setup(&inspector).closed, Some(Closed::Busy));
    runs(&windows, vec![]);
    assert_eq!(setup(&inspector).closed, None);
}
