// One launcher at a time: the lock on real files and with a real step, and two launchers that are open on one folder.

use std::fs::{self, File};
use std::sync::Arc;
use std::time::{Duration, Instant};

use super::llm_job_tests::without_the_model;
use super::setup_guard_tests::world_that_is_looked_at;
use super::setup_job_tests::{new_folder, numbers, setup, to_the_end, update_begins};
use super::start_tests::{brief, inspector, project, FakeWindows, Scene};
use super::takeover_tests::{closed_at, closed_update, Desk, NEW_SOURCE};
use super::TempDir;
use crate::hidden_step::{start, FailureKind, Going};
use crate::job_lock::{is_taken, JobLock};
use crate::project::Inspector;
use crate::setup_job::{JobResult, SetupJob};
use crate::setup_plan::StageId::Core;
use crate::setup_plan::{runs_of, Closed, JobKind, Order};
use crate::verdict::{Action, World};

const FILE: &str = r"setup\logs\launcher_job.lock";
const ENOUGH: Duration = Duration::from_secs(30);

#[test]
fn only_one_has_it() {
    let temp = TempDir::new();
    assert!(!JobLock::is_held(temp.path()));
    assert!(!is_taken(&JobLock::take(temp.path()).unwrap_err()), "there is no folder of the logs");
    assert!(!temp.path().join("setup").exists());

    let lock = JobLock::take_patiently(temp.path()).unwrap();
    assert!(JobLock::is_held(temp.path()));
    for taken in [JobLock::take(temp.path()), JobLock::take_patiently(temp.path())] {
        assert!(is_taken(&taken.unwrap_err()));
    }
    drop(lock);
    // The file is left, and it means nothing.
    assert!(temp.path().join(FILE).is_file() && !JobLock::is_held(temp.path()));
    temp.file(FILE, "token 42");
    drop(JobLock::take(temp.path()).unwrap());
    assert_eq!(fs::read_to_string(temp.path().join(FILE)).unwrap(), "token 42");
}

/// Another launcher that looks whether it is held has the file open for a moment.
#[test]
fn a_look_does_not_stand_in_the_way() {
    let temp = TempDir::new();
    let look = File::open(temp.file(FILE, "")).unwrap();
    assert!(is_taken(&JobLock::take(temp.path()).unwrap_err()));
    let ends = std::thread::spawn(move || {
        std::thread::sleep(Duration::from_millis(60));
        drop(look);
    });
    JobLock::take_patiently(temp.path()).unwrap();
    ends.join().unwrap();
}

/// Else it would be held by the very step the next launcher has to take over.
#[test]
fn a_step_does_not_inherit_it() {
    let temp = TempDir::new();
    temp.file(
        r"setup\01_setup.ps1",
        "[IO.File]::WriteAllText(\"$PSScriptRoot\\went.txt\", '')\n\
         for ($i = 0; $i -lt 1000 -and -not (Test-Path -LiteralPath \"$PSScriptRoot\\gate.txt\"); $i++) { Start-Sleep -Milliseconds 20 }\n",
    );
    let lock = JobLock::take_patiently(temp.path()).unwrap();
    let mut going = start(temp.path(), r"setup\01_setup.ps1", &[], &temp.path().join("screen.log")).unwrap();
    let started = Instant::now();
    while !temp.path().join(r"setup\went.txt").exists() {
        assert!(started.elapsed() < ENOUGH);
        std::thread::sleep(Duration::from_millis(5));
    }
    assert!(JobLock::is_held(temp.path()));
    drop(lock);
    let next = JobLock::take(temp.path());
    let works = going.code().unwrap().is_none();
    temp.file(r"setup\gate.txt", "");
    assert!(next.is_ok() && works, "{next:?}");
    while Going::code(&mut going).unwrap().is_none() {
        assert!(started.elapsed() < ENOUGH);
        std::thread::sleep(Duration::from_millis(5));
    }
}

/// What a launcher shows while another one works on the server.
fn waits(other: &Arc<Inspector>) {
    let state = other.inspect();
    assert_eq!(brief(&state), (World::Updating, None));
    let view = state.setup.unwrap();
    assert_eq!((view.closed, view.job, view.last), (Some(Closed::Busy), None, None));
}

/// The step of another launcher that is open is not taken away from it, and no step is made twice.
#[test]
fn two_launchers_at_once() {
    let (temp, windows, first) = new_folder();
    let other = inspector(&temp, &windows);
    assert_eq!(setup(&other).closed, None);
    let mut desk = Desk::new(temp, windows, "01", "");
    first.install_server(false, false, false, false, None);
    desk.waits_for("01");
    // The step is alive and could be found. One of them was open before the work, the other one is opened now.
    let third = desk.open("32");
    let record = fs::read(desk.record()).unwrap();
    for one in [&other, &third] {
        waits(one);
        let state = one.install_server(false, false, false, false, None);
        assert_eq!(state.step_failure.map(|failure| failure.kind), Some(FailureKind::Busy));
        // Nothing of it is this launcher's to wake a world over or to ask about.
        one.wake_world(true, true).unwrap();
        assert!(!one.world_lives());
    }
    assert_eq!((fs::read(desk.record()).unwrap(), desk.windows.starts()), (record, (0, 0)));

    // The next step is begun once, by the one that works.
    desk.ends();
    desk.waits_for("32");
    for one in [&other, &third] {
        waits(one);
    }
    assert_eq!(numbers(&desk.windows), ["01", "32"]);
    assert!(setup(&first).job.is_some());
}

/// The first one is closed, and the one that has waited goes on.
#[test]
fn the_other_one_takes_over() {
    let (temp, windows, first) = new_folder();
    let other = inspector(&temp, &windows);
    let mut desk = Desk::new(temp, windows, "01", "");
    first.install_server(false, false, false, false, None);
    desk.waits_for("01");
    waits(&other);
    desk.close(&first, Duration::from_secs(100));
    desk.is_for_the_next("");
    let job = setup(&other).job.unwrap();
    assert!((100..110).contains(&job.seconds), "{job:?}");
    // And it has the lock now.
    waits(&inspector(&desk.temp, &desk.windows));
    desk.ends();
    assert_eq!(to_the_end(&other).result, JobResult::Done { changed: true });
    assert_eq!(numbers(&desk.windows), ["01", "32", "02", "09"]);
    assert!(!desk.record().exists() && !JobLock::is_held(desk.temp.path()));
}

/// Beside the model of another launcher the game goes on.
#[test]
fn the_model_of_another_launcher() {
    let (temp, windows, first) = without_the_model();
    let other = inspector(&temp, &windows);
    let desk = Desk::new(temp, windows, "08", "");
    first.install_llm(false, false);
    desk.waits_for("08");
    let state = other.inspect();
    assert_eq!(brief(&state), (World::Playable, Some(Action::Wake)));
    assert_eq!(state.setup.unwrap().closed, Some(Closed::LlmElsewhere));
    other.wake_world(true, true).unwrap();
    assert_eq!(desk.windows.starts(), (1, 0));
    assert!(desk.record().exists() && setup(&first).job.is_some());
}

/// Both tell of a work that broke off. One goes on with it, and what the other does with its words is no matter to the new record.
#[test]
fn both_tell_of_the_same() {
    let desk = closed_at("08", "", true);
    desk.end_with(1);
    let one = inspector(&desk.temp, &desk.windows);
    let other = inspector(&desk.temp, &desk.windows);
    assert!([&one, &other].into_iter().all(|one| matches!(setup(one).last.unwrap().result, JobResult::Broken { .. })));
    let desk = Desk::new(desk.temp, desk.windows, "08", "");
    fs::remove_file(desk.record()).unwrap();
    fs::write(desk.record(), "{}").unwrap();
    one.install_llm(false, false);
    desk.waits_for("08");
    let record = fs::read(desk.record()).unwrap();
    other.setup().forget();
    assert_eq!((setup(&other).last, fs::read(desk.record()).unwrap()), (None, record));

    // The same with the first one closed at once: its lock is free, and the record is still not the one of those words.
    let desk = closed_update("");
    desk.end_with(1);
    let other = inspector(&desk.temp, &desk.windows);
    assert!(setup(&other).last.is_some());
    let mut record: serde_json::Value = serde_json::from_slice(&fs::read(desk.record()).unwrap()).unwrap();
    record["process"]["pid"] = 5.into();
    fs::write(desk.record(), record.to_string()).unwrap();
    other.setup().forget();
    assert!(desk.record().exists());
}

/// It looks at the new version before its first step: there is no record yet, and none of the work before it.
#[test]
fn before_the_first_step() {
    let old = closed_update("");
    let (test, gate) = world_that_is_looked_at();
    let record = test.temp.file(r"setup\logs\launcher_job.json", fs::read(old.record()).unwrap());
    assert!(matches!(setup(&test.inspector).last.unwrap().result, JobResult::Broken { .. }));
    update_begins(&test, "saving");
    assert!(!record.exists());
    let other = inspector(&test.temp, &test.windows);
    let state = other.inspect();
    assert_eq!((state.setup.unwrap().closed, state.sleep.unwrap().can_sleep), (Some(Closed::Busy), false));
    gate.store(true, std::sync::atomic::Ordering::SeqCst);
}

/// The other launcher has died right before this work, and its step goes on: the next look takes it over by the record.
#[test]
fn the_record_of_another_is_left() {
    let desk = closed_at("01", "", false);
    let record = fs::read(desk.record()).unwrap();
    let step = desk.temp.path().join(r"setup\01_setup.ps1");
    *desk.windows.powershells.lock().unwrap() = Some(vec![format!("powershell -File \"{}\"", step.display())]);
    let job = Arc::new(SetupJob::default());
    let order = Order { kind: JobKind::Install, look: None, asleep: false, population: None, runs: runs_of(&[Core]) };
    job.begin(desk.temp.path(), order, Arc::new(desk.windows.clone()), Arc::default()).unwrap();
    let started = Instant::now();
    let end = loop {
        if let (None, Some(end)) = (job.own_work().job, job.last()) {
            break end;
        }
        assert!(started.elapsed() < ENOUGH);
        std::thread::sleep(Duration::from_millis(3));
    };
    assert!(matches!(end.result, JobResult::Failed { failure, .. } if failure.kind == FailureKind::Busy));
    assert_eq!(fs::read(desk.record()).unwrap(), record);
    assert!(!JobLock::is_held(desk.temp.path()) && numbers(&desk.windows) == ["01"]);
}

/// A press that comes in the very moment another launcher has begun.
#[test]
fn a_press_a_moment_too_late() {
    let temp = project();
    temp.file(NEW_SOURCE, "");
    let windows = FakeWindows::new(Scene::Nothing);
    let _lock = JobLock::take_patiently(temp.path()).unwrap();
    let job = Arc::new(SetupJob::default());
    let order = Order { kind: JobKind::Install, look: None, asleep: false, population: None, runs: runs_of(&[Core]) };
    let failure = job.begin(temp.path(), order, Arc::new(windows.clone()), Arc::default()).unwrap_err();
    assert_eq!((failure.kind, job.own_work().job, job.last()), (FailureKind::Busy, None, None));
    assert!(numbers(&windows).is_empty());
}
