// The voice as a work of the launcher: the last of those beside the server, after the bot AI model and the game or alone. The steps are
// stand-ins (setup_job_tests.rs).

use std::fs;
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;

use serde_json::json;

use super::llm_job_tests::{without_the_model, Scenery};
use super::setup_job_tests::{failed, finishes, makes, numbers, open_gate, setup, states, to_the_end, Stub};
use super::start_tests::{brief, FakeWindows, Scene};
use super::state_tests::{sparse, MODEL};
use super::step_lock_tests::{hold, VOICE as VOICE_LOCK};
use super::TempDir;
use crate::client_plan::GAME;
use crate::hidden_step::{FailureKind, StepFailure};
use crate::job_end::settle;
use crate::project::{Inspector, ProjectState};
use crate::setup_job::{Fallen, JobResult};
use crate::setup_phases::{SPARE_BYTES, VOICE_ENGINE_FOLDER};
use crate::setup_plan::StageId::{Bots, Client, LlmCuda, Voice};
use crate::setup_plan::{Closed, JobKind, PhaseId, STEP_CLIENT, STEP_VOICE};
use crate::setup_progress::StageState::{Done, Failed};
use crate::state::{Condition, Fix};
use crate::text::last_log_end;
use crate::verdict::World;
use crate::voice_plan::{self, Engines, VoiceLock};

const MB: u64 = 1_000_000;
const LAST_LINE: &str =
    "SETUP 25 FINISHED - start start_voice.bat next to the game (hold the middle mouse button in the game window and speak).";

/// The step as the launcher needs it.
pub fn with_the_voice(temp: &TempDir) {
    temp.file(STEP_VOICE.file, format!("$LockFile = Join-Path $PSScriptRoot '{}'\r\n", voice_plan::STEP_WORD));
}

/// Everything is in place but the bot AI model, the game and the voice.
pub fn without_all_three() -> Scenery {
    let (temp, windows, inspector) = without_the_model();
    temp.file(STEP_CLIENT.file, "");
    with_the_voice(&temp);
    fs::remove_file(temp.path().join(GAME)).unwrap();
    drop(fs::remove_dir_all(temp.path().join("voice")));
    (temp, windows, inspector)
}

/// The steps end at once, and these of them badly.
fn all_but(windows: &FakeWindows, fail: &'static [&'static str]) {
    windows.goes(move |root, run, screen| {
        let number = run.step.number;
        let fails = fail.contains(&number);
        if fails {
            let words = format!("x\r\nSETUP {number} FAILED: no internet\r\n");
            fs::write(screen, &words).unwrap();
            fs::write(root.join(run.step.log), words).unwrap();
        } else {
            finishes(root, run, screen);
            makes(root, run);
            if number == "08" {
                sparse(root, MODEL, 2_000_000_001);
            }
            if number == "25" {
                fs::write(root.join(run.step.log), format!("x\r\n{LAST_LINE}\r\n")).unwrap();
            }
        }
        Ok(Box::new(Stub { gate: open_gate(), code: i32::from(fails) }))
    });
}

fn voice_part(state: &ProjectState) -> (Condition, Fix) {
    let voice = state.components.iter().find(|one| one.id == "voice").unwrap();
    (voice.state, voice.fix)
}

fn refused(state: ProjectState) -> Option<FailureKind> {
    state.step_failure.map(|failure| failure.kind)
}

#[test]
fn what_the_page_offers() {
    let temp = TempDir::new();
    let offer = || voice_plan::offer(temp.path());
    assert_eq!(offer(), None, "this version has no voice");
    // A step without a lock: two of them could write into one file.
    temp.file(STEP_VOICE.file, "SETUP 25");
    assert_eq!(offer(), None);
    with_the_voice(&temp);
    let whole = offer().unwrap();
    assert_eq!((whole.bytes, whole.needed), (640 * MB, whole.disk + 22 * MB + SPARE_BYTES));
    assert!(whole.disk >= whole.bytes && whole.seconds > 0);
    assert_eq!(serde_json::to_value(&whole).unwrap(), json!({
        "bytes": whole.bytes, "disk": whole.disk, "needed": whole.needed, "seconds": whole.seconds,
    }));
    // What is here is not downloaded again; two parts of one file are the same bytes, and the settings are of no download.
    temp.file(r"voice\voice.ini", vec![0; 999]);
    temp.folder(r"voice\whisper");
    temp.folder(r"voice\voices");
    sparse(temp.path(), r"voice\whisper\ggml-small.bin.part1", 100 * MB);
    sparse(temp.path(), r"voice\whisper\ggml-small.bin.part2", 300 * MB);
    sparse(temp.path(), r"voice\voices\ru_RU-irina-medium.onnx", 60 * MB);
    assert_eq!(offer().unwrap().needed, whole.needed - 360 * MB);
    // More than the wizard has counted is not less than nothing.
    sparse(temp.path(), r"voice\whisper\ggml-small.bin", 900 * MB);
    assert_eq!(offer().unwrap().needed, whole.needed - 550 * MB);
    voice_plan::FILES.iter().for_each(|file| drop(temp.file(file, "")));
    assert_eq!(offer(), None);
}

#[test]
fn how_the_engines_stand() {
    let temp = TempDir::new();
    let engines = || voice_plan::engines(temp.path());
    assert_eq!(engines(), Engines::None);
    temp.file(r"voice\voice.ini", "");
    assert_eq!(engines(), Engines::None);
    temp.file(r"voice\piper_windows_amd64.zip.part1", "");
    assert_eq!(engines(), Engines::Partial);
    fs::remove_file(temp.path().join(r"voice\piper_windows_amd64.zip.part1")).unwrap();
    temp.file(voice_plan::FILES[1], "");
    assert_eq!(engines(), Engines::Partial);
    voice_plan::FILES.iter().for_each(|file| drop(temp.file(file, "")));
    assert_eq!(engines(), Engines::Ready);
}

/// The step says more after "FINISHED": the word for word line of it ends the work well.
#[test]
fn the_last_line_of_the_step() {
    let step = Path::new(env!("CARGO_MANIFEST_DIR")).ancestors().nth(3).unwrap().join(STEP_VOICE.file);
    let step = fs::read_to_string(step).unwrap();
    assert!(step.contains(&format!("\"`n{LAST_LINE}\"")));
    assert_eq!(last_log_end(&format!("x\r\n{LAST_LINE}\r\n")), Some("SETUP 25 FINISHED"));
    assert!(step.contains("+ '.unpack')"));
}

/// An archive is taken apart beside its place: what is in there is neither ready, nor a download that has stopped, nor a part of the bar.
#[test]
fn an_archive_that_is_being_unpacked() {
    let temp = TempDir::new();
    with_the_voice(&temp);
    let whole = voice_plan::offer(temp.path()).unwrap();
    let grown = || voice_plan::downloaded(&temp.path().join(VOICE_ENGINE_FOLDER)).unwrap_or(0);
    temp.folder(r"voice\whisper-bin-x64.unpack\Release");
    temp.folder(r"voice\piper_windows_amd64.unpack\piper");
    sparse(temp.path(), r"voice\whisper-bin-x64.unpack\Release\whisper-server.exe", 90 * MB);
    sparse(temp.path(), r"voice\piper_windows_amd64.unpack\piper\piper.exe", 5 * MB);
    assert_eq!((voice_plan::engines(temp.path()), voice_plan::count(temp.path()), grown()), (Engines::None, 0, 0));
    assert_eq!(voice_plan::offer(temp.path()), Some(whole));
    // Its archive is still there: it is not a good moment to end the step.
    assert!(!voice_plan::unpacks(temp.path(), PhaseId::VoiceEngine));
    sparse(temp.path(), r"voice\whisper-bin-x64.zip", 8 * MB);
    assert!(voice_plan::unpacks(temp.path(), PhaseId::VoiceEngine));
    // The folder of a run that broke off is not in the way of an engine that is whole.
    voice_plan::FILES.iter().for_each(|file| drop(temp.file(file, "")));
    assert_eq!(voice_plan::engines(temp.path()), Engines::Ready);
}

/// The server, then the model, the game and the voice: always in this order.
#[test]
fn the_voice_is_the_last_one() {
    let (temp, windows, inspector) = without_all_three();
    temp.file(r"src\new.java", "");
    all_but(&windows, &[]);
    let state = inspector.inspect();
    assert_eq!(voice_part(&state), (Condition::Missing, Fix::Setup));
    assert!(state.setup.unwrap().install.voice.is_some());
    inspector.install_server(false, true, true, true, None);
    let end = to_the_end(&inspector);
    assert_eq!((&end.result, end.also.len()), (&JobResult::Done { changed: true }, 0));
    assert_eq!(states(&end), [(Bots, Done), (LlmCuda, Done), (Client, Done), (Voice, Done)]);
    assert_eq!(numbers(&windows), ["09", "08", "37", "25"]);
    assert!(windows.runs.lock().unwrap().last().unwrap().args.is_empty());
    let state = inspector.inspect();
    assert_eq!((voice_part(&state).0, state.setup.unwrap().install.voice), (Condition::Ok, None));
    // There is nothing to download any more.
    assert_eq!(refused(inspector.install_voice()), Some(FailureKind::Closed));
}

#[test]
fn what_else_was_asked_for() {
    type Press = fn(&crate::project::Inspector) -> ProjectState;
    let presses: [(Press, JobKind, &[&str]); 5] = [
        (|inspector| inspector.install_llm(false, true), JobKind::Llm, &["08", "25"]),
        (|inspector| inspector.install_llm(true, true), JobKind::Llm, &["08", "37", "25"]),
        (|inspector| inspector.install_client(true), JobKind::Client, &["37", "25"]),
        (|inspector| inspector.install_client(false), JobKind::Client, &["37"]),
        (|inspector| inspector.install_voice(), JobKind::Voice, &["25"]),
    ];
    for (press, kind, expected) in presses {
        let (_temp, windows, inspector) = without_all_three();
        all_but(&windows, &[]);
        assert_eq!(press(&inspector).step_failure, None);
        let end = to_the_end(&inspector);
        assert_eq!((end.kind, end.result), (kind, JobResult::Done { changed: kind == JobKind::Install }));
        assert_eq!(numbers(&windows), expected);
    }
    assert_eq!(serde_json::to_value([JobKind::Voice]).unwrap(), json!(["voice"]));
    assert_eq!(serde_json::to_value([Voice]).unwrap(), json!(["voice"]));
}

/// None of the three waits for the good end of another, and the page is told of every one that did not come out.
#[test]
fn all_that_failed_is_told() {
    let of = |stage, number: &str| Fallen {
        stage,
        failure: StepFailure { kind: FailureKind::Failed, details: Some(format!("SETUP {number} FAILED: no internet")) },
    };
    let all = [of(LlmCuda, "08"), of(Client, "37"), of(Voice, "25")];
    for (fail, fell) in [
        (&["08", "37", "25"][..], &all[..]),
        (&["37", "25"][..], &all[1..]),
        (&["08", "37"][..], &all[..2]),
        (&["25"][..], &all[2..]),
    ] {
        let (_temp, windows, inspector) = without_all_three();
        all_but(&windows, fail);
        inspector.install_llm(true, true);
        let end = to_the_end(&inspector);
        assert_eq!(numbers(&windows), ["08", "37", "25"]);
        let Fallen { stage, failure } = fell[0].clone();
        assert_eq!((&end.result, &end.also[..]), (&JobResult::Failed { stage, failure }, &fell[1..]));
        for (stage, state) in states(&end) {
            assert_eq!(state == Failed, fell.iter().any(|one| one.stage == stage), "{stage:?}");
        }
    }
    // Whatever else ends the work, nothing that has failed is lost.
    let stopped = JobResult::Stopped { stage: Voice };
    assert_eq!(settle(stopped.clone(), all[..2].to_vec()), (stopped, all[..2].to_vec()));
    assert_eq!(settle(JobResult::Done { changed: false }, vec![]), (JobResult::Done { changed: false }, vec![]));
}

/// The world is open beside the download, the voice itself is not.
#[test]
fn the_world_goes_on_beside_the_voice() {
    let (temp, windows, inspector) = without_all_three();
    temp.file(voice_plan::START, "");
    let gate = Arc::new(AtomicBool::new(false));
    let keeps = gate.clone();
    windows.goes(move |root, run, screen| {
        fs::write(screen, "25_voice\r\n\n== 1. Speech recognition: whisper.cpp server ==\r\n  downloading https://x\r\n").unwrap();
        fs::create_dir_all(root.join(r"voice\whisper")).unwrap();
        sparse(root, r"voice\whisper\ggml-small.bin.part1", 123 * MB);
        fs::write(root.join(run.step.log), "SETUP 25 FINISHED").unwrap();
        Ok(Box::new(Stub { gate: keeps.clone(), code: 0 }))
    });
    windows.now(Scene::Works);
    inspector.install_voice();
    let state = loop {
        let state = inspector.inspect();
        if state.setup.as_ref().unwrap().job.as_ref().unwrap().now.bytes.is_some() {
            break state;
        }
    };
    assert_eq!(brief(&state).0, World::Running);
    let job = state.setup.as_ref().unwrap().job.clone().unwrap();
    assert_eq!((job.background, job.now.phase, job.now.bytes), (true, PhaseId::VoiceEngine, Some(123 * MB)));
    assert_eq!(job.now.total, Some(490 * MB));
    assert_eq!(voice_part(&state).0, Condition::Installing);
    assert_eq!(state.voice.as_ref().unwrap().locked, Some(VoiceLock::Loading));
    assert_eq!(refused(inspector.start_voice()), Some(FailureKind::Closed));
    assert_eq!(refused(inspector.install_client(false)), Some(FailureKind::Busy));
    assert_eq!(refused(inspector.install_voice()), None, "the second press");
    gate.store(true, Ordering::SeqCst);
    assert_eq!(to_the_end(&inspector).result, JobResult::Done { changed: false });
}

/// The wizard has begun step 25: it is seen by its lock, and nothing else is begun beside it.
#[test]
fn step_25_of_somebody_else() {
    let (temp, windows, inspector) = without_all_three();
    temp.file(voice_plan::START, "");
    let held = hold(&temp.file(VOICE_LOCK, ""));
    let state = inspector.inspect();
    let view = state.setup.as_ref().unwrap();
    assert_eq!((view.closed, view.job.is_none()), (Some(Closed::VoiceElsewhere), true));
    assert_eq!(serde_json::to_value(view.closed).unwrap(), json!("voiceElsewhere"));
    assert_eq!(voice_part(&state).0, Condition::Installing);
    assert_eq!(state.voice.unwrap().locked, Some(VoiceLock::Loading));
    assert_eq!(refused(inspector.install_client(true)), Some(FailureKind::Busy));
    // It is not ours to stop: whatever is pressed, no process is touched (the stand-in would say so).
    inspector.stop_loading(false);
    assert!(numbers(&windows).is_empty());
    drop(held);
    assert_eq!(setup(&inspector).closed, None);
}

/// Steps 38 and 39 last for seconds, and no download is begun over them. They are seen by their locks, and before they have taken them - by a
/// press alone.
#[test]
fn no_download_is_begun_under_the_short_steps() {
    type Press = fn(&Inspector) -> ProjectState;
    let loads: [(&str, Press); 3] = [
        ("08", |inspector| inspector.install_llm(false, false)),
        ("37", |inspector| inspector.install_client(false)),
        ("25", |inspector| inspector.install_voice()),
    ];
    let steps = [("38_admin_rights.ps1", "38_admin_rights.lock"), ("39_population.ps1", "39_population.lock")];
    for (number, press) in loads {
        let (temp, windows, inspector) = without_all_three();
        all_but(&windows, &[]);
        for (file, lock) in steps {
            let step = hold(&temp.file(&format!(r"setup\logs\{lock}"), ""));
            assert_eq!(setup(&inspector).closed, Some(Closed::Busy), "{number}, {lock}");
            assert_eq!(refused(press(&inspector)), Some(FailureKind::Busy), "{number}, {lock}");
            drop(step);
            let line = format!("powershell -NoProfile -File \"{}\"", temp.path().join("setup").join(file).display());
            *windows.powershells.lock().unwrap() = Some(vec![line]);
            assert_eq!(refused(press(&inspector)), Some(FailureKind::Busy), "{number}, {file}");
            *windows.powershells.lock().unwrap() = Some(vec![]);
        }
        assert!(numbers(&windows).is_empty(), "{number}");
        assert_eq!(refused(press(&inspector)), None, "{number}");
        to_the_end(&inspector);
        assert_eq!(numbers(&windows), [number]);
    }
}

/// The other way round: one of them comes while a download goes on, and neither of the two is in the way of the other.
#[test]
fn a_download_goes_on_under_the_short_steps() {
    let (temp, windows, inspector) = without_all_three();
    let gate = Arc::new(AtomicBool::new(false));
    let keeps = gate.clone();
    windows.goes(move |root, run, screen| {
        finishes(root, run, screen);
        makes(root, run);
        if run.step.number == "25" {
            fs::write(root.join(run.step.log), format!("x\r\n{LAST_LINE}\r\n")).unwrap();
        }
        Ok(Box::new(Stub { gate: keeps.clone(), code: 0 }))
    });
    // The game first, the voice after it.
    inspector.install_client(true);
    while numbers(&windows).is_empty() {
        std::thread::yield_now();
    }
    let locks = ["38_admin_rights.lock", "39_population.lock"].map(|lock| hold(&temp.file(&format!(r"setup\logs\{lock}"), "")));
    let line = |file: &str| format!("powershell -NoProfile -File \"{}\"", temp.path().join("setup").join(file).display());
    *windows.powershells.lock().unwrap() = Some(vec![line("38_admin_rights.ps1"), line("39_population.ps1")]);
    assert!(setup(&inspector).job.is_some_and(|job| job.background));
    gate.store(true, Ordering::SeqCst);
    let end = to_the_end(&inspector);
    assert_eq!((end.result, numbers(&windows)), (JobResult::Done { changed: false }, vec!["37", "25"]));
    drop(locks);
}

/// The project has become an older one since the offer.
#[test]
fn a_step_without_a_lock_is_not_run() {
    let (temp, windows, inspector) = without_all_three();
    let file = temp.path().join(STEP_VOICE.file);
    windows.goes(move |root, run, screen| {
        finishes(root, run, screen);
        makes(root, run);
        fs::write(&file, "SETUP 25").unwrap();
        Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
    });
    inspector.install_client(true);
    let end = to_the_end(&inspector);
    assert_eq!((end.result, numbers(&windows)), (failed(Voice, FailureKind::NoStep, Some(STEP_VOICE.file)), vec!["37"]));
}
