// What keeps a work from doing harm: the look at the new version before the world falls asleep, the last look before a step, and the plan
// made anew when step 01 has set the server aside. The steps and git are stand-ins (setup_job_tests.rs).

use std::fs;
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};

use serde_json::json;

use super::local_db_tests::make_database;
use super::setup_job_tests::{
    failed, finishes, makes, new_folder, numbers, open_gate, setup, states, to_the_end, until, update_begins, world_at_work, Stub,
};
use super::sleeper_tests::{Test, STOP};
use super::start_tests::{brief, inspector, project, FakeWindows, Scene};
use super::update_check_tests::{git_of, LOOK_FOLDER};
use super::TempDir;
use crate::hidden_step::FailureKind;
use crate::project::Inspector;
use crate::setup_job::{JobResult, Unfit};
use crate::setup_plan::StageId::{Asleep, Bots, Core, Database, Download, Look, Replace, Schema};
use crate::setup_plan::{JobKind, PhaseId, Run, StageId};
use crate::setup_progress::StageState::{Done, Failed, Skipped, Waiting};
use crate::update_check::ProgramEnd;
use crate::verdict::Action;

const BOTH: &str = "setup/32_local_db.ps1\nsetup/32_local_db_run.ps1\n";
const LOG_02: &str = r"setup\logs\02_database.log";

/// The world at work, with a database of its own, and git that waits for the gate before it names the files.
fn world_with_a_database(files: ProgramEnd) -> (Test, Arc<AtomicBool>) {
    let test = world_at_work();
    make_database(&test.temp);
    let gate = Arc::new(AtomicBool::new(false));
    let (keeps, git) = (gate.clone(), git_of("dev", files));
    test.windows.git_says(move |inside, args| {
        while !keeps.load(Ordering::SeqCst) {
            std::thread::sleep(Duration::from_millis(3));
        }
        git(inside, args)
    });
    (test, gate)
}

/// The look at the new version goes on until the gate is open.
pub fn world_that_is_looked_at() -> (Test, Arc<AtomicBool>) {
    world_with_a_database(said(BOTH))
}

fn said(out: &str) -> ProgramEnd {
    ProgramEnd::Code { code: 0, out: out.into(), err: String::new() }
}

/// The game goes on until it is known that the update will be.
#[test]
fn first_the_look_then_the_sleep() {
    let (test, gate) = world_with_a_database(said(BOTH));
    update_begins(&test, "saving");
    let started = Instant::now();
    while started.elapsed() < Duration::from_millis(100) {
        let view = setup(&test.inspector);
        assert_eq!(view.job.unwrap().now.phase, PhaseId::Look);
        assert!(test.posts().is_empty() && numbers(&test.windows).is_empty(), "the world is not touched before the answer");
        std::thread::sleep(Duration::from_millis(3));
    }
    gate.store(true, Ordering::SeqCst);
    until(&test, |_, sleep| sleep.busy);
    assert_eq!(test.posts(), [STOP]);
    assert!(numbers(&test.windows).is_empty());
    test.game_ends(true);
    let end = to_the_end(&test.inspector);
    assert_eq!(end.result, JobResult::Done { changed: false });
    assert_eq!(states(&end), [(Look, Done), (Asleep, Done), (Download, Done), (Replace, Skipped), (Bots, Skipped)]);
    assert_eq!(numbers(&test.windows), ["23"]);
    assert!(!test.temp.path().join(LOOK_FOLDER).exists());
}

/// The world works on as if nobody had pressed.
#[test]
fn a_version_that_is_not_taken() {
    let one = BOTH.lines().next().unwrap();
    for (files, why, word) in [
        (said(one), Unfit::NoLocalDb, "noLocalDb"),
        (said(""), Unfit::NoLocalDb, "noLocalDb"),
        (ProgramEnd::Absent, Unfit::Unknown, "unknown"),
        (ProgramEnd::TimedOut, Unfit::Unknown, "unknown"),
    ] {
        let (test, gate) = world_with_a_database(files);
        gate.store(true, Ordering::SeqCst);
        let before = brief(&test.inspector.inspect());
        update_begins(&test, "saving");
        let end = to_the_end(&test.inspector);
        assert_eq!((end.kind, &end.result), (JobKind::Update, &JobResult::NotFit { why }));
        assert_eq!(serde_json::to_value(&end.result).unwrap(), json!({"kind": "notFit", "why": word}));
        let waiting = [Asleep, Download, Replace, Bots].map(|stage| (stage, Waiting));
        assert_eq!(states(&end), [&[(Look, Failed)][..], &waiting].concat());
        assert!(test.posts().is_empty() && numbers(&test.windows).is_empty());
        let state = test.inspector.inspect();
        assert_eq!(brief(&state), before);
        let sleep = state.sleep.unwrap();
        assert!(!sleep.busy && sleep.can_sleep && !test.temp.path().join(LOOK_FOLDER).exists());
        // It may be tried again.
        assert_eq!(state.setup.unwrap().closed, None);
    }
}

/// An archive has no branch: the one the player has picked is looked at, also with the world asleep.
#[test]
fn the_look_at_the_picked_channel() {
    let temp = project();
    make_database(&temp);
    let windows = FakeWindows::new(Scene::Nothing);
    windows.git_says(git_of("stage", said(BOTH)));
    windows.goes(|root, run, screen| {
        finishes(root, run, screen);
        Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
    });
    let inspector = inspector(&temp, &windows);
    inspector.update_project(false, Some("stage")).unwrap();
    let end = to_the_end(&inspector);
    assert_eq!(states(&end), [(Look, Done), (Download, Done), (Replace, Skipped), (Bots, Skipped)]);
    assert_eq!(windows.runs.lock().unwrap()[0].args, ["-Branch", "stage"]);
}

/// The steps go well, and this is done besides when one of them runs.
fn goes_and(windows: &FakeWindows, also: impl Fn(&Path, &Run) + Send + Sync + 'static) {
    windows.goes(move |root, run, screen| {
        finishes(root, run, screen);
        makes(root, run);
        also(root, run);
        Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
    });
}

#[test]
fn a_step_that_is_gone() {
    // Between two steps.
    let (_temp, windows, inspector) = new_folder();
    goes_and(&windows, |root, run| {
        if run.step.number == "32" {
            fs::remove_file(root.join(r"setup\02_database.ps1")).unwrap();
        }
    });
    inspector.install_server(false, false, false, false, None);
    let end = to_the_end(&inspector);
    assert_eq!(end.result, failed(Schema, FailureKind::NoStep, Some(r"setup\02_database.ps1")));
    assert_eq!(serde_json::to_value(&end.result).unwrap()["failure"]["kind"], "noStep");
    assert_eq!(numbers(&windows), ["01", "32"]);

    // The update has no other look at its file than this one.
    let temp = project();
    fs::remove_file(temp.path().join(r"setup\23_update.ps1")).unwrap();
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = super::start_tests::inspector(&temp, &windows);
    inspector.update_project(false, Some("main")).unwrap();
    assert_eq!(to_the_end(&inspector).result, failed(Download, FailureKind::NoStep, Some(r"setup\23_update.ps1")));
    assert!(numbers(&windows).is_empty());
}

/// Steps 01 and 06 have no locks: somebody may begin one in a console at any moment.
#[test]
fn a_step_of_somebody_else_meanwhile() {
    // (after which step, before which stage, what is left undone)
    for (after, stage, went) in [("01", Database, vec!["01"]), ("32", Schema, vec!["01", "32"])] {
        for (told, kind, details) in [(true, FailureKind::Busy, None), (false, FailureKind::Closed, Some("os error 5"))] {
            let (temp, windows, inspector) = new_folder();
            let line = |file: &str| format!("powershell -NoProfile -File \"{}\"", temp.path().join(file).display());
            // The keeper of the database is there from the beginning: it is no step.
            let keeper = line(r"setup\32_local_db_run.ps1") + " -Keep";
            *windows.powershells.lock().unwrap() = Some(vec![keeper.clone()]);
            let list = told.then(|| vec![keeper, line(r"setup\06_geodata.ps1")]);
            let of = Arc::downgrade(&windows);
            goes_and(&windows, move |_, run| {
                if run.step.number == after {
                    *of.upgrade().unwrap().powershells.lock().unwrap() = list.clone();
                }
            });
            inspector.install_server(false, false, false, false, None);
            let end = to_the_end(&inspector);
            let JobResult::Failed { stage: at, failure } = &end.result else { panic!("{:?}", end.result) };
            assert_eq!((*at, failure.kind, numbers(&windows)), (stage, kind, went.clone()));
            assert_eq!(failure.details.as_ref().map(|words| words.contains(details.unwrap())), details.map(|_| true));
        }
    }
}

/// A folder that has everything but the core, and a step 01 that sets its server aside, as it does with one of another core.
fn an_old_core(own_database: bool) -> (TempDir, Arc<FakeWindows>, Arc<Inspector>) {
    let (temp, windows, inspector) = new_folder();
    temp.folder(r"server\game\config");
    temp.file(LOG_02, "SETUP 02 FINISHED");
    if own_database {
        make_database(&temp);
    }
    goes_and(&windows, |root, run| {
        if run.step.number == "01" {
            fs::create_dir_all(root.join("backup")).unwrap();
            fs::rename(root.join("server"), root.join(r"backup\server_other_core")).unwrap();
        }
    });
    (temp, windows, inspector)
}

#[test]
fn the_server_is_set_aside() {
    let (temp, windows, inspector) = an_old_core(true);
    temp.file(r"geodata_src\geodata.zip", "");
    assert_eq!(setup(&inspector).install.stages, [Core, Bots, StageId::Geodata]);
    inspector.install_server(false, false, false, false, None);
    // It sees that the bar does not go back.
    let end = to_the_end(&inspector);
    assert_eq!(end.result, JobResult::Done { changed: true });
    assert_eq!(states(&end), [Core, Schema, Bots, StageId::Geodata].map(|stage| (stage, Done)));
    assert_eq!(numbers(&windows), ["01", "02", "09", "06"]);
}

/// The database of the system: only the wizard knows its password.
#[test]
fn the_server_of_the_wizard_is_set_aside() {
    let (temp, windows, inspector) = an_old_core(false);
    assert_eq!(setup(&inspector).install.stages, [Core, Bots]);
    inspector.install_server(false, false, false, false, None);
    let end = to_the_end(&inspector);
    assert_eq!(end.result, failed(Bots, FailureKind::WizardDatabase, None));
    assert_eq!(serde_json::to_value(&end.result).unwrap()["failure"]["kind"], "wizardDatabase");
    assert_eq!(states(&end), [(Core, Done), (Bots, Failed)]);
    assert_eq!(numbers(&windows), ["01"]);
    // Nothing is left for the launcher here, and no button offers it.
    let state = inspector.inspect();
    assert_eq!(state.setup.as_ref().unwrap().install.stages, []);
    assert_ne!(brief(&state).1, Some(Action::Install));
    assert!(!temp.path().join("server").exists());
}
