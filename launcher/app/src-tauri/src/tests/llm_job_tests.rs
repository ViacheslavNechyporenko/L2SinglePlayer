// The bot AI model being set up: after the server or alone, and the game that goes on beside it. The steps are stand-ins
// (setup_job_tests.rs).

use std::fs;
use std::io;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};

use super::llm_switch_tests::with_the_switch;
use super::setup_job_tests::{
    failed, finishes, makes, new_folder, numbers, open_gate, setup, states, to_the_end, world_at_work, Stub, PROCESS,
};
use super::sleeper_tests::STOP;
use super::start_tests::{brief, inspector, FakeWindows, Scene};
use super::state_tests::{sparse, MODEL};
use super::step_lock_tests::{hold, LLM, UPDATE};
use super::video_card_tests::{card, AMD, NVIDIA};
use super::TempDir;
use crate::hidden_step::{FailureKind, Going, Identity, StepFailure};
use crate::project::{Inspector, ProjectState};
use crate::root::ProjectRoot;
use crate::setup_job::JobResult;
use crate::setup_plan::StageId::{Bots, Core, Database, LlmCpu, LlmCuda, LlmVulkan, Schema};
use crate::setup_plan::{Closed, JobKind, PhaseId, StageId};
use crate::setup_progress::Job;
use crate::setup_progress::StageState::{Done, Failed, Waiting};
use crate::state::Condition;
use crate::update_check::UpdateAnswer;
use crate::verdict::{Action, World};

const NEW_SOURCE: &str = r"src\new.java";
const STEP_08: &str = r"setup\08_llm.ps1";

pub type Scenery = (TempDir, Arc<FakeWindows>, Arc<Inspector>);

/// Everything is in place but the bot AI model.
pub fn without_the_model() -> Scenery {
    let temp = with_the_switch();
    fs::remove_file(temp.path().join(MODEL)).unwrap();
    for step in ["21_server_memory", "30_llm_slots", "33_server_rates"] {
        temp.file(&format!(r"setup\{step}.ps1"), "");
    }
    temp.file(r"server\game\config\Rates.ini", "RateXp = 10\r\n");
    temp.file(r"server\game\java.cfg", "-server -Xmx4g -Xms2g");
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    (temp, windows, inspector)
}

/// Step 08 at work: the model comes into its place at the end, not at the beginning.
struct Brings {
    root: PathBuf,
    gate: Arc<AtomicBool>,
}

impl Going for Brings {
    fn code(&mut self) -> io::Result<Option<i32>> {
        let ended = self.gate.load(Ordering::SeqCst);
        if ended {
            sparse(&self.root, MODEL, 2_000_000_001);
        }
        Ok(ended.then_some(0))
    }

    fn identity(&self) -> Option<Identity> {
        Some(PROCESS)
    }
}

/// Every step ends well when its gate opens: (of the server, of the model). The build of the bots makes the folder whole.
fn gates(windows: &FakeWindows, code: i32) -> [Arc<AtomicBool>; 2] {
    let gates = [false; 2].map(|open| Arc::new(AtomicBool::new(open)));
    let [server, llm] = gates.clone();
    windows.goes(move |root, run, screen| {
        let is_llm = run.step.number == "08";
        if is_llm && code != 0 {
            fs::write(screen, "x\r\nSETUP 08 FAILED: no internet\r\n").unwrap();
        } else {
            finishes(root, run, screen);
        }
        if run.step.number == "09" {
            drop(fs::remove_file(root.join(NEW_SOURCE)));
        }
        if is_llm && code == 0 {
            return Ok(Box::new(Brings { root: root.to_path_buf(), gate: llm.clone() }));
        }
        Ok(Box::new(Stub { gate: if is_llm { llm.clone() } else { server.clone() }, code: if is_llm { code } else { 0 } }))
    });
    gates
}

fn open(gate: &AtomicBool) {
    gate.store(true, Ordering::SeqCst);
}

/// Looks until the work goes on in the background. A check that was at it when the server was ready still tells of the work before.
fn until_background(inspector: &Inspector) -> ProjectState {
    let started = Instant::now();
    loop {
        let state = inspector.inspect();
        let job = state.setup.as_ref().unwrap().job.as_ref().expect("the work is not over yet");
        if job.background && job.now.phase == PhaseId::LlmCard && state.verdict.world != World::Updating {
            return state;
        }
        assert!(started.elapsed() < Duration::from_secs(30));
        std::thread::sleep(Duration::from_millis(3));
    }
}

fn job(state: &ProjectState) -> Job {
    state.setup.as_ref().unwrap().job.clone().unwrap()
}

/// Which of the settings that a step of the setup writes are closed: the memory of the server, the rates, the switch of the model.
fn locked(state: &ProjectState) -> [bool; 3] {
    let memory = state.server_memory.as_ref().unwrap().locked == Some(crate::server_memory::Lock::Updating);
    let rates = state.server_rates.as_ref().unwrap().locked == Some(crate::server_rates::Lock::Updating);
    [memory, rates, state.llm.as_ref().unwrap().locked == Some(crate::llm_switch::Lock::Updating)]
}

fn bots(state: &ProjectState) -> Condition {
    state.components.iter().find(|component| component.id == "bots").unwrap().state
}

#[test]
fn the_game_goes_on_beside_the_download() {
    let (temp, windows, inspector) = without_the_model();
    temp.file(NEW_SOURCE, "");
    let [server, llm] = gates(&windows, 0);

    // The server is being changed: all is closed, as without the model.
    let state = inspector.install_server(false, true, false, false, None);
    assert_eq!((brief(&state), state.step_failure.clone(), locked(&state)), ((World::Installing, None), None, [true; 3]));
    let now = job(&state);
    assert_eq!((now.kind, now.background), (JobKind::Install, false));
    // The thread of the work may not have begun the first of them yet.
    assert_eq!(now.stages.iter().map(|stage| stage.id).collect::<Vec<_>>(), [Bots, LlmCuda]);
    assert_eq!(now.stages[1].state, Waiting);
    assert!(inspector.world_lives() && inspector.check_update() == UpdateAnswer::closed());
    assert_eq!(brief(&inspector.wake_world(true, true).unwrap()), (World::Installing, None));

    // The server is ready: the files are read again, and the world is as after an installation that has ended.
    open(&server);
    let state = until_background(&inspector);
    assert_eq!((brief(&state), bots(&state)), ((World::Playable, Some(Action::Wake)), Condition::Ok));
    assert_eq!(locked(&state), [false, false, true]);
    assert_eq!(state.setup.as_ref().unwrap().closed, Some(Closed::Busy));
    assert!(inspector.world_lives(), "the window asks before it closes, though the world sleeps");
    // The project is the one the work was begun in, whatever the folder looks like.
    let (mark, aside) = (temp.path().join(r"setup\01_setup.ps1"), temp.path().join("aside"));
    fs::rename(&mark, &aside).unwrap();
    assert!(matches!(inspector.inspect().root, ProjectRoot::Found { path } if path == temp.path()));
    fs::rename(&aside, &mark).unwrap();

    // What a work closes in the background: another one, and the switch of the model.
    let failure = |state: ProjectState| state.step_failure.map(|failure| failure.kind);
    assert_eq!(failure(inspector.update_project(true, Some("main")).unwrap()), Some(FailureKind::Busy));
    assert_eq!(failure(inspector.install_llm(false, false)), Some(FailureKind::Busy));
    assert_eq!(failure(inspector.use_llm(false)), Some(FailureKind::Closed));
    let again = inspector.install_server(false, true, false, false, None);
    assert_eq!((job(&again).kind, again.step_failure), (JobKind::Install, None));

    // The world wakes and is played in; the work is not forgotten by it.
    assert_eq!(brief(&inspector.wake_world(false, true).unwrap()), (World::Starting, None));
    windows.now(Scene::Works);
    let state = inspector.play().unwrap();
    assert_eq!((brief(&state), windows.starts()), ((World::Running, Some(Action::Play)), (1, 1)));
    assert!(job(&state).background && !state.setup.unwrap().needs_sleep);
    assert!(inspector.world_lives());

    open(&llm);
    let end = to_the_end(&inspector);
    assert_eq!((end.kind, &end.result), (JobKind::Install, &JobResult::Done { changed: true }));
    assert_eq!((states(&end), numbers(&windows)), (vec![(Bots, Done), (LlmCuda, Done)], vec!["09", "08"]));
    let state = inspector.inspect();
    assert_eq!((state.setup.unwrap().install.llm, state.llm.unwrap().installed), (None, true));
}

/// The model alone: the world works, and nobody asks it to sleep.
#[test]
fn the_model_alone_beside_a_world_at_work() {
    let test = world_at_work();
    let inspector = &test.inspector;
    assert_eq!(setup(inspector).install.llm, None, "it is installed");
    assert_eq!(inspector.install_llm(false, false).step_failure, Some(StepFailure::plain(FailureKind::Closed)));

    fs::remove_file(test.temp.path().join(MODEL)).unwrap();
    let [_, llm] = gates(&test.windows, 0);
    let state = inspector.install_llm(false, false);
    assert_eq!((brief(&state), state.step_failure.clone()), ((World::Running, Some(Action::Play)), None));
    let now = job(&state);
    assert_eq!((now.kind, now.background, now.stages.len()), (JobKind::Llm, true, 1));
    let sleep = state.sleep.as_ref().unwrap();
    assert_eq!((sleep.can_sleep, sleep.can_restart, sleep.busy), (true, true, false));
    // A second press is the same work.
    assert_eq!(inspector.install_llm(false, false).step_failure, None);
    assert_eq!(inspector.install_server(true, true, false, false, None).step_failure, Some(StepFailure::plain(FailureKind::Busy)));
    assert!(test.posts().is_empty());

    // It can be put to sleep meanwhile, and the download does not stop for it.
    test.answers(STOP, true, test.world("saving", Some("stop"), Some("console"), 0));
    assert_eq!(brief(&inspector.sleep_world(false)), (World::Stopping, None));
    assert_eq!(test.posts(), [STOP]);
    open(&llm);
    let end = to_the_end(inspector);
    assert_eq!((end.kind, &end.result), (JobKind::Llm, &JobResult::Done { changed: false }));
    assert_eq!((states(&end), numbers(&test.windows)), (vec![(LlmCuda, Done)], vec!["08"]));
}

/// Neither servers that cannot be put to sleep nor a Windows that does not tell stand in its way, only another step.
#[test]
fn what_closes_the_model_alone() {
    for scene in [Scene::Works, Scene::LoginAlone, Scene::GameLoads, Scene::Dark] {
        let (_temp, windows, inspector) = without_the_model();
        windows.now(scene);
        assert!(setup(&inspector).closed.is_some());
        let [_, llm] = gates(&windows, 0);
        open(&llm);
        assert_eq!(inspector.install_llm(false, false).step_failure, None);
        assert_eq!(to_the_end(&inspector).result, JobResult::Done { changed: false });
    }
    let (temp, windows, inspector) = without_the_model();
    let step = hold(&temp.file(UPDATE, ""));
    let refused = |kind| {
        let state = inspector.install_llm(false, false);
        assert_eq!((state.step_failure, state.setup.unwrap().job), (Some(StepFailure::plain(kind)), None));
    };
    refused(FailureKind::Busy);
    drop(step);
    // Step 08 of the wizard.
    let line = format!("powershell -NoProfile -File \"{}\" -Build cpu", temp.path().join(STEP_08).display());
    *windows.powershells.lock().unwrap() = Some(vec![line]);
    refused(FailureKind::Busy);
    *windows.powershells.lock().unwrap() = Some(vec![]);
    // A project older than the step.
    fs::remove_file(temp.path().join(STEP_08)).unwrap();
    refused(FailureKind::Closed);
    assert!(numbers(&windows).is_empty());
}

#[test]
fn a_whole_installation_with_the_model_and_without() {
    for (llm, last) in [(true, &[LlmCuda][..]), (false, &[])] {
        let (_temp, windows, inspector) = new_folder();
        windows.goes(|root, run, screen| {
            finishes(root, run, screen);
            makes(root, run);
            Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
        });
        assert!(setup(&inspector).install.llm.is_some());
        inspector.install_server(false, llm, false, false, None);
        let end = to_the_end(&inspector);
        // The plan is made anew after the core, and the model stays the last one.
        let expected: Vec<StageId> = [Core, Database, Schema, Bots].iter().chain(last).copied().collect();
        assert_eq!(states(&end), expected.iter().map(|stage| (*stage, Done)).collect::<Vec<_>>());
        assert_eq!(numbers(&windows).len(), expected.len());
        let runs = windows.runs.lock().unwrap();
        assert!(runs.iter().all(|run| run.args.is_empty() == (run.step.number != "08")));
    }
}

#[test]
fn the_build_that_is_downloaded() {
    let gb = |gb: u64| gb << 30;
    for (cards, stage, word) in [
        (Some(vec![card("a", NVIDIA, gb(8))]), LlmCuda, "cuda"),
        (Some(vec![card("a", AMD, gb(8))]), LlmVulkan, "vulkan"),
        (Some(vec![card("a", NVIDIA, gb(2))]), LlmCpu, "cpu"),
        (Some(vec![]), LlmCpu, "cpu"),
        (None, LlmCpu, "cpu"),
    ] {
        let (_temp, windows, inspector) = without_the_model();
        *windows.cards.lock().unwrap() = cards;
        let [_, llm] = gates(&windows, 0);
        open(&llm);
        inspector.install_llm(false, false);
        assert_eq!(states(&to_the_end(&inspector)), [(stage, Done)]);
        assert_eq!(windows.runs.lock().unwrap()[0].args, ["-Build", word]);
    }
}

/// The server is in place, and the second press goes for the model alone.
#[test]
fn a_failure_of_the_model() {
    let (temp, windows, inspector) = without_the_model();
    temp.file(NEW_SOURCE, "");
    gates(&windows, 1).iter().for_each(|gate| open(gate));
    inspector.install_server(false, true, false, false, None);
    let end = to_the_end(&inspector);
    assert_eq!(end.result, failed(LlmCuda, FailureKind::Failed, Some("SETUP 08 FAILED: no internet")));
    assert_eq!(serde_json::to_value(&end.result).unwrap()["stage"], "llm");
    assert_eq!(states(&end), [(Bots, Done), (LlmCuda, Failed)]);
    let state = inspector.inspect();
    assert_eq!(brief(&state), (World::Playable, Some(Action::Wake)));
    assert_eq!(state.setup.unwrap().install.stages, []);

    // The files came, their test did not go well: the step is still offered.
    sparse(temp.path(), MODEL, 2_000_000_001);
    assert!(setup(&inspector).install.llm.is_some());
    gates(&windows, 0).iter().for_each(|gate| open(gate));
    assert_eq!(inspector.install_llm(false, false).step_failure, None);
    assert_eq!(states(&to_the_end(&inspector)), [(LlmCuda, Done)]);
    assert_eq!(numbers(&windows), ["09", "08", "08"]);
    assert_eq!(setup(&inspector).install.llm, None);
}

/// The project was put back to an older one meanwhile: its step downloads whatever it likes.
#[test]
fn a_step_that_became_older() {
    let old = |root: &std::path::Path| fs::write(root.join(STEP_08), "# Step 08: local LLM.\r\n").unwrap();
    // After a failure the step is offered though the files are in place: not this one.
    let (temp, windows, inspector) = without_the_model();
    gates(&windows, 1).iter().for_each(|gate| open(gate));
    inspector.install_llm(false, false);
    to_the_end(&inspector);
    sparse(temp.path(), MODEL, 2_000_000_001);
    assert!(setup(&inspector).install.llm.is_some());
    old(temp.path());
    assert_eq!(setup(&inspector).install.llm, None);
    assert_eq!(inspector.install_llm(false, false).step_failure, Some(StepFailure::plain(FailureKind::Closed)));

    // Between the press and the turn of the model.
    let (temp, windows, inspector) = without_the_model();
    temp.file(NEW_SOURCE, "");
    windows.goes(move |root, run, screen| {
        finishes(root, run, screen);
        old(root);
        Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
    });
    inspector.install_server(false, true, false, false, None);
    let end = to_the_end(&inspector);
    assert_eq!((end.result, numbers(&windows)), (failed(LlmCuda, FailureKind::NoStep, Some(STEP_08)), vec!["09"]));
}

/// The wizard does it, or a launcher that left no record: the step holds its lock.
#[test]
fn step_08_of_somebody_else() {
    let (temp, windows, inspector) = without_the_model();
    temp.file(NEW_SOURCE, "");
    let lock = temp.file(LLM, "");
    let step = hold(&lock);
    let state = inspector.inspect();
    let view = state.setup.as_ref().unwrap();
    assert_eq!((view.job.is_none(), view.closed), (true, Some(Closed::LlmElsewhere)));
    assert_eq!(serde_json::to_value(view.closed).unwrap(), "llmElsewhere");
    assert_eq!(state.llm.as_ref().unwrap().locked, Some(crate::llm_switch::Lock::LlmElsewhere));
    // The game is open, and so is what belongs to it.
    assert_eq!((brief(&state), locked(&state)), ((World::Playable, Some(Action::Wake)), [false; 3]));
    assert!(!inspector.world_lives());

    let nothing = |state: ProjectState, kind| {
        assert_eq!((state.step_failure, state.setup.unwrap().job), (Some(StepFailure::plain(kind)), None));
    };
    nothing(inspector.install_llm(false, false), FailureKind::Busy);
    nothing(inspector.install_server(true, true, false, false, None), FailureKind::Busy);
    nothing(inspector.update_project(true, Some("main")).unwrap(), FailureKind::Busy);
    nothing(inspector.use_llm(false), FailureKind::Closed);
    assert!(numbers(&windows).is_empty() && windows.steps.lock().unwrap().is_empty());
    assert_eq!(brief(&inspector.wake_world(false, true).unwrap()), (World::Starting, None));
    drop(step);
    assert_eq!(inspector.inspect().llm.unwrap().locked, None);

    // A work of ours holds the same lock: it is said once.
    let [_, llm] = gates(&windows, 0);
    assert_eq!(inspector.install_llm(false, false).step_failure, None);
    let step = hold(&lock);
    let state = inspector.inspect();
    assert_eq!((state.setup.as_ref().unwrap().closed, locked(&state)[2]), (Some(Closed::Busy), true));
    assert!(job(&state).background);
    drop(step);
    open(&llm);
    to_the_end(&inspector);
}

/// The bar by the headings of the step and by the files that grow.
#[test]
fn the_page_sees_the_download() {
    let (temp, windows, inspector) = without_the_model();
    let gate = Arc::new(AtomicBool::new(false));
    let keeps = gate.clone();
    windows.goes(move |_, _, screen| {
        fs::write(screen, "08_llm\r\n== 1. Video card ==\r\n\r\n== 2. Engine ==\r\n").unwrap();
        Ok(Box::new(Stub { gate: keeps.clone(), code: 1 }))
    });
    temp.file(r"backup\llm\llama-b11972-bin-win-cuda-12.4-x64.zip.part", vec![0; 5000]);
    temp.file(r"llm\models\Qwen3-4B-Q4_K_M.gguf.part", vec![0; 7000]);
    inspector.install_llm(false, false);
    let screen = temp.path().join(r"setup\logs\launcher_step.log");
    let says = |words: &str| {
        let mut file = fs::OpenOptions::new().append(true).open(&screen).unwrap();
        std::io::Write::write_all(&mut file, words.as_bytes()).unwrap();
    };
    let until = |phase: PhaseId, bytes: u64| {
        let started = Instant::now();
        loop {
            let now = setup(&inspector).job.unwrap().now;
            if now.phase == phase && now.bytes == Some(bytes) {
                return now.total.unwrap();
            }
            assert!(started.elapsed() < Duration::from_secs(30), "{now:?}");
            std::thread::sleep(Duration::from_millis(3));
        }
    };
    assert_eq!(until(PhaseId::LlmEngine, 5000), 279_764_740);
    says("Downloading cudart-llama-bin-win-cuda-12.4-x64.zip (373 MB)...\r\n");
    assert_eq!(until(PhaseId::LlmLibraries, 5000), 391_443_627);
    says("\r\n== 3. Model ==\r\n");
    assert_eq!(until(PhaseId::LlmModel, 7000), 2_497_280_256);
    open(&gate);
    to_the_end(&inspector);
}

/// A project older than step 08 of today: the server is set up all the same.
#[test]
fn a_project_without_the_step_of_the_model() {
    let (temp, windows, inspector) = new_folder();
    fs::remove_file(temp.path().join(STEP_08)).unwrap();
    windows.goes(|root, run, screen| {
        finishes(root, run, screen);
        makes(root, run);
        Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
    });
    let install = setup(&inspector).install;
    assert_eq!((install.closed, install.llm), (None, None));
    inspector.install_server(false, true, false, false, None);
    assert_eq!(to_the_end(&inspector).result, JobResult::Done { changed: true });
    assert_eq!(numbers(&windows), ["01", "32", "02", "09"]);
}
