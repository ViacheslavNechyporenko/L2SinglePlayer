// The button that stops a download beside the server, by the commands of the page. The steps and the blow at their processes are
// stand-ins; real processes are ended in step_tree_tests.rs.

use std::fs;
use std::io;
use std::path::Path;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};

use serde_json::{json, Value};

use super::llm_job_tests::Scenery;
use super::setup_job_tests::{failed, finishes, makes, numbers, open_gate, setup, states, to_the_end, Stub, PROCESS};
use super::start_tests::{inspector as another, FakeWindows, Scene};
use super::state_tests::{sparse, MODEL};
use super::takeover_tests::Desk;
use super::voice_job_tests::without_all_three;
use crate::client_plan::GAME;
use crate::hidden_step::{FailureKind, Sought};
use crate::project::{Inspector, ProjectState};
use crate::setup_job::JobResult;
use crate::setup_phases::PhaseId;
use crate::setup_plan::StageId::{Bots, Client, LlmCuda, Voice};
use crate::setup_plan::{JobKind, STEP_VOICE};
use crate::setup_progress::Job;
use crate::setup_progress::StageState::{Done, Failed, Waiting};
use crate::voice_plan;

const RECORD: &str = r"setup\logs\launcher_job.json";
const LOADS: &str = "== 1. Checks ==\r\n== 2. Download ==\r\n";

fn record(root: &Path) -> Option<Value> {
    serde_json::from_slice(&fs::read(root.join(RECORD)).ok()?).ok()
}

/// Step `number` waits with these words on its screen until the gate is open; the others end well at once.
fn waits(windows: &FakeWindows, number: &'static str, words: &'static str) -> Arc<AtomicBool> {
    let gate = Arc::new(AtomicBool::new(false));
    let keeps = gate.clone();
    windows.goes(move |root, run, screen| {
        if run.step.number == number {
            fs::write(screen, words).unwrap();
            return Ok(Box::new(Stub { gate: keeps.clone(), code: 0x5354 }));
        }
        finishes(root, run, screen);
        makes(root, run);
        if run.step.number == "08" {
            sparse(root, MODEL, 2_000_000_001);
        }
        Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
    });
    gate
}

/// The blow ends the step at once.
fn dies(windows: &FakeWindows, gate: &Arc<AtomicBool>) -> Arc<AtomicUsize> {
    let blows = Arc::new(AtomicUsize::new(0));
    let (gate, counts) = (gate.clone(), blows.clone());
    windows.tree_ends(move |_| {
        counts.fetch_add(1, Ordering::SeqCst);
        gate.store(true, Ordering::SeqCst);
        Ok(true)
    });
    blows
}

fn until(inspector: &Inspector, is: impl Fn(&Job) -> bool) -> Job {
    let begun = Instant::now();
    loop {
        let job = setup(inspector).job.expect("the work goes on");
        if is(&job) {
            return job;
        }
        assert!(begun.elapsed() < Duration::from_secs(20), "{job:?}");
        std::thread::sleep(Duration::from_millis(3));
    }
}

fn loads_the_game() -> (Scenery, Arc<AtomicBool>) {
    let scenery = without_all_three();
    let gate = waits(&scenery.1, "37", LOADS);
    scenery.2.install_llm(true, true);
    let job = until(&scenery.2, |job| job.now.phase == PhaseId::ClientDownload);
    assert_eq!((job.can_stop, job.stopping, job.stop_failed), (true, false, None));
    (scenery, gate)
}

fn refused(state: ProjectState) -> Option<FailureKind> {
    state.step_failure.map(|failure| failure.kind)
}

#[test]
fn a_download_is_stopped() {
    let ((temp, windows, inspector), gate) = loads_the_game();
    let blows = dies(&windows, &gate);
    assert_eq!(record(temp.path()).unwrap()["stopped"], false);
    assert_eq!(inspector.stop_loading(false).step_failure, None);
    let end = to_the_end(&inspector);
    // What was done stays done, the one after it is not begun.
    assert_eq!((end.kind, &end.result, end.also.len()), (JobKind::Llm, &JobResult::Stopped { stage: Client }, 0));
    assert_eq!(serde_json::to_value(&end.result).unwrap(), json!({"kind": "stopped", "stage": "client"}));
    assert_eq!(states(&end), [(LlmCuda, Done), (Client, Waiting), (Voice, Waiting)]);
    assert_eq!((numbers(&windows), blows.load(Ordering::SeqCst)), (vec!["08", "37"], 1));
    assert!(!inspector.look_after_the_sleep(), "nobody has asked to close the launcher");
    assert_eq!(record(temp.path()).unwrap()["stopped"], true);

    // The next launcher tells the same and begins nothing, however often it looks.
    let second = another(&temp, &windows);
    for _ in 0..3 {
        let view = setup(&second);
        assert!(view.job.is_none() && view.closed.is_none(), "{view:?}");
        let last = view.last.unwrap();
        assert_eq!((last.kind, last.result.clone(), states(&last)), (end.kind, end.result.clone(), states(&end)));
        assert!(view.install.client.is_some() && view.install.voice.is_some() && view.install.llm.is_none());
    }
    // The world is played in meanwhile, and the words stay: they are about the download.
    second.setup().forget();
    assert!(setup(&second).last.is_some());
    assert_eq!(numbers(&windows), ["08", "37"]);

    // "Go on": the step takes its part from the disk.
    waits(&windows, "", "");
    assert_eq!(second.install_client(true).step_failure, None);
    assert_eq!(to_the_end(&second).result, JobResult::Done { changed: false });
    assert_eq!((numbers(&windows), record(temp.path())), (vec!["08", "37", "37", "25"], None));
}

/// Everything that was left is made by somebody else: there is nothing to go on with.
#[test]
fn until_it_is_made_elsewhere() {
    let ((temp, windows, inspector), gate) = loads_the_game();
    dies(&windows, &gate);
    inspector.stop_loading(false);
    to_the_end(&inspector);
    temp.file(GAME, "");
    assert!(setup(&inspector).last.is_some(), "the voice is still left");
    voice_plan::FILES.iter().for_each(|file| drop(temp.file(file, "")));
    assert!(setup(&inspector).last.is_none());
    assert_eq!(record(temp.path()), None);
}

#[test]
fn stopped_to_close_the_launcher() {
    let ((_temp, windows, inspector), gate) = loads_the_game();
    dies(&windows, &gate);
    inspector.stop_loading(true);
    to_the_end(&inspector);
    assert!(inspector.look_after_the_sleep());
    assert!(!inspector.look_after_the_sleep(), "told once");
    // The download has ended by itself a moment before the press.
    inspector.stop_loading(true);
    assert!(inspector.look_after_the_sleep());
}

/// The files of the game are being changed: the step is let finish, and only what is after it is not begun.
#[test]
fn not_in_the_middle_of_the_files() {
    for (number, words, ends) in [("37", "== 5. Game files ==\r\n", Client), ("08", "== 4. Test ==\r\n", LlmCuda)] {
        let (temp, windows, inspector) = without_all_three();
        // No blow is expected: the stand-in would say so.
        let gate = Arc::new(AtomicBool::new(false));
        let keeps = gate.clone();
        windows.goes(move |root, run, screen| {
            let waits = run.step.number == number;
            finishes(root, run, screen);
            makes(root, run);
            if waits {
                fs::write(screen, words).unwrap();
            }
            Ok(Box::new(Stub { gate: if waits { keeps.clone() } else { open_gate() }, code: 0 }))
        });
        inspector.install_llm(true, true);
        let is_there = |job: &Job| matches!(job.now.phase, PhaseId::ClientFiles | PhaseId::LlmTest) && states_of(job, ends);
        assert!(!until(&inspector, is_there).can_stop);
        inspector.stop_loading(false);
        std::thread::sleep(Duration::from_millis(40));
        assert!(until(&inspector, |_| true).stopping);
        gate.store(true, Ordering::SeqCst);
        let end = to_the_end(&inspector);
        let next = if ends == Client { Voice } else { Client };
        assert_eq!((&end.result, end.also.len()), (&JobResult::Stopped { stage: next }, 0));
        assert!(states(&end).contains(&(ends, Done)) && states(&end).contains(&(next, Waiting)));
        assert_eq!(numbers(&windows).last(), Some(&number));
        assert_eq!(record(temp.path()).unwrap()["stopped"], true);
        let last = setup(&another(&temp, &windows)).last.unwrap();
        assert_eq!((last.result.clone(), states(&last)), (end.result.clone(), states(&end)));
    }
}

fn states_of(job: &Job, stage: crate::setup_plan::StageId) -> bool {
    job.stages.iter().any(|one| one.id == stage && one.state == crate::setup_progress::StageState::Running)
}

/// Pressed, and the step has come to its end that very moment: it is done.
#[test]
fn it_ended_at_the_same_time() {
    for with_voice in [true, false] {
        let (temp, windows, inspector) = without_all_three();
        let gate = waits(&windows, "37", LOADS);
        inspector.install_client(with_voice);
        until(&inspector, |job| job.can_stop);
        let root = temp.path().to_path_buf();
        windows.tree_ends(move |_| {
            fs::write(root.join(r"setup\logs\37_client_get.log"), "SETUP 37 FINISHED\r\n").unwrap();
            fs::create_dir_all(root.join(r"client\system")).unwrap();
            fs::write(root.join(GAME), "").unwrap();
            gate.store(true, Ordering::SeqCst);
            Ok(true)
        });
        inspector.stop_loading(true);
        let end = to_the_end(&inspector);
        let expected = if with_voice { JobResult::Stopped { stage: Voice } } else { JobResult::Done { changed: false } };
        assert_eq!((end.result.clone(), states(&end)[0]), (expected, (Client, Done)));
        assert_eq!(numbers(&windows), ["37"]);
        assert!(inspector.look_after_the_sleep(), "the launcher is closed all the same");
        assert_eq!(record(temp.path()).is_some(), with_voice);
    }
}

/// What has failed by itself before the press is not lost.
#[test]
fn a_failure_before_the_stop() {
    let (_temp, windows, inspector) = without_all_three();
    let gate = Arc::new(AtomicBool::new(false));
    let keeps = gate.clone();
    windows.goes(move |root, run, screen| {
        if run.step.number == "08" {
            fs::write(root.join(run.step.log), "SETUP 08 FAILED: no internet\r\n").unwrap();
            return Ok(Box::new(Stub { gate: open_gate(), code: 1 }));
        }
        fs::write(screen, LOADS).unwrap();
        Ok(Box::new(Stub { gate: keeps.clone(), code: 1 }))
    });
    dies(&windows, &gate);
    inspector.install_llm(true, true);
    until(&inspector, |job| job.can_stop);
    inspector.stop_loading(false);
    let end = to_the_end(&inspector);
    assert_eq!((end.result.clone(), states(&end)), (JobResult::Stopped { stage: Client }, vec![(LlmCuda, Failed), (Client, Waiting), (Voice, Waiting)]));
    assert_eq!((end.also.len(), end.also[0].stage), (1, LlmCuda));
}

/// Windows does not end it: the download goes on, the player is told, and the launcher stays.
#[test]
fn it_does_not_go() {
    let ((temp, windows, inspector), gate) = loads_the_game();
    windows.tree_ends(|_| Err(io::Error::from_raw_os_error(5)));
    inspector.stop_loading(true);
    assert!(until(&inspector, |_| true).stopping);
    let job = until(&inspector, |job| job.stop_failed.is_some());
    assert_eq!((job.stopping, job.can_stop, job.stop_failed.unwrap().kind), (false, true, FailureKind::TimedOut));
    assert!(!inspector.look_after_the_sleep());
    assert_eq!(record(temp.path()).unwrap()["stopped"], false, "it goes on, so does the next launcher");
    // Once more, and now it goes.
    dies(&windows, &gate);
    inspector.stop_loading(false);
    assert_eq!(to_the_end(&inspector).result, JobResult::Stopped { stage: Client });
}

/// The step has gone, and its curl has not: nothing is said to be over, and the launcher stays open to tell of it.
#[test]
fn a_part_of_it_stays() {
    let (_temp, windows, inspector) = without_all_three();
    let gate = waits(&windows, "25", "== 1. Speech recognition: whisper.cpp server ==\r\n");
    inspector.install_voice();
    until(&inspector, |job| job.can_stop);
    windows.tree_ends(move |_| {
        gate.store(true, Ordering::SeqCst);
        Ok(false)
    });
    inspector.stop_loading(true);
    assert_eq!(to_the_end(&inspector).result, failed(Voice, FailureKind::TimedOut, None));
    assert!(!inspector.look_after_the_sleep());
}

/// An archive that is being taken apart is let finish: the step would never look into it again.
#[test]
fn not_in_the_middle_of_an_archive() {
    let (temp, windows, inspector) = without_all_three();
    let zip = temp.file(r"voice\whisper-bin-x64.zip", "");
    let gate = waits(&windows, "25", "== 1. Speech recognition: whisper.cpp server ==\r\n");
    let blows = dies(&windows, &gate);
    inspector.install_voice();
    until(&inspector, |job| job.can_stop);
    inspector.stop_loading(false);
    std::thread::sleep(Duration::from_millis(60));
    assert!(until(&inspector, |_| true).stopping);
    assert_eq!(blows.load(Ordering::SeqCst), 0);
    fs::remove_file(zip).unwrap();
    assert_eq!(to_the_end(&inspector).result, JobResult::Stopped { stage: Voice });
    assert_eq!(blows.load(Ordering::SeqCst), 1);
    // One that stayed from another run means nothing when the next file is on its way.
    temp.file(r"voice\whisper-bin-x64.zip", "");
    assert!(voice_plan::unpacks(temp.path(), PhaseId::VoiceEngine));
    temp.file(r"voice\whisper\ggml-small.bin.part2", "");
    assert!(!voice_plan::unpacks(temp.path(), PhaseId::VoiceEngine));
}

/// A step that changes the server is never broken off.
#[test]
fn the_server_is_not_stopped() {
    let (temp, windows, inspector) = without_all_three();
    temp.file(r"src\new.java", "");
    let gate = waits(&windows, "09", "== 5. Ant build ==\r\n");
    inspector.install_server(false, false, false, true, None);
    let job = until(&inspector, |job| job.now.phase == PhaseId::Compile);
    assert!(!job.can_stop && !job.background);
    assert_eq!(refused(inspector.stop_loading(true)), Some(FailureKind::Closed));
    assert!(!until(&inspector, |_| true).stopping);
    gate.store(true, Ordering::SeqCst);
    assert!(matches!(to_the_end(&inspector).result, JobResult::Failed { stage: Bots, .. }));
    assert!(!inspector.look_after_the_sleep());
}

/// The step of a launcher that was closed is ours by the record: the next one stops it too. And one that was being stopped when its
/// launcher died is ended, not gone on with.
#[test]
fn a_step_of_the_launcher_before() {
    for was_stopped in [false, true] {
        let (temp, windows, first) = without_all_three();
        let desk = Desk::new(temp, windows, "37", LOADS);
        first.install_client(true);
        desk.waits_for("37");
        desk.close(&first, Duration::from_secs(5));
        if was_stopped {
            let mut text = record(desk.temp.path()).unwrap();
            text["stopped"] = json!(true);
            fs::write(desk.record(), text.to_string()).unwrap();
        }
        let gate = Arc::new(AtomicBool::new(false));
        let keeps = gate.clone();
        desk.windows.finds(move |process| match process == PROCESS && !keeps.load(Ordering::SeqCst) {
            true => Sought::Works(Box::new(Stub { gate: keeps.clone(), code: 1 })),
            false => Sought::Gone,
        });
        let blows = dies(&desk.windows, &gate);
        let second = another(&desk.temp, &desk.windows);
        if !was_stopped {
            until(&second, |job| job.can_stop && job.now.phase == PhaseId::ClientDownload);
            second.stop_loading(false);
        }
        let end = to_the_end(&second);
        assert_eq!((end.kind, end.result.clone()), (JobKind::Client, JobResult::Stopped { stage: Client }));
        assert_eq!((numbers(&desk.windows), blows.load(Ordering::SeqCst)), (vec!["37"], 1));
    }
}

/// The step has ended after its launcher: "stopped by the player" is stronger than how it ended.
#[test]
fn it_died_without_a_launcher() {
    for (log, expected, client) in [
        ("SETUP 37 FAILED: curl code 1\r\n", JobResult::Stopped { stage: Client }, Waiting),
        ("x\r\n", JobResult::Stopped { stage: Client }, Waiting),
        ("SETUP 37 FINISHED\r\n", JobResult::Stopped { stage: Voice }, Done),
    ] {
        let (temp, windows, first) = without_all_three();
        let desk = Desk::new(temp, windows, "37", LOADS);
        first.install_client(true);
        desk.waits_for("37");
        desk.close(&first, Duration::from_secs(5));
        let mut text = record(desk.temp.path()).unwrap();
        text["stopped"] = json!(true);
        fs::write(desk.record(), text.to_string()).unwrap();
        desk.says(r"setup\logs\37_client_get.log", log);
        let second = another(&desk.temp, &desk.windows);
        let end = setup(&second).last.unwrap();
        assert_eq!((end.result.clone(), states(&end)), (expected, vec![(Client, client), (Voice, Waiting)]), "{log}");
        assert_eq!(numbers(&desk.windows), ["37"]);
    }
}

/// The record of a launcher that knew neither the button nor the voice.
#[test]
fn an_older_record() {
    let (temp, windows, first) = without_all_three();
    let desk = Desk::new(temp, windows, "37", LOADS);
    first.install_client(false);
    desk.waits_for("37");
    desk.close(&first, Duration::from_secs(5));
    let mut text = record(desk.temp.path()).unwrap();
    text.as_object_mut().unwrap().remove("stopped").unwrap();
    fs::write(desk.record(), text.to_string()).unwrap();
    let second = another(&desk.temp, &desk.windows);
    assert_eq!(setup(&second).last.unwrap().result, JobResult::Broken { stage: Client });
}

/// The world works while the download is stopped: nothing of it is touched.
#[test]
fn the_world_stays_awake() {
    let ((temp, windows, inspector), gate) = loads_the_game();
    windows.now(Scene::Works);
    dies(&windows, &gate);
    inspector.stop_loading(false);
    to_the_end(&inspector);
    assert!(inspector.world_lives());
    assert!(temp.path().join(STEP_VOICE.file).is_file());
}
