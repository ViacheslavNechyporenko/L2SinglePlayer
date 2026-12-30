// The installation and the update by the commands of the page, on a temporary folder. The steps are stand-ins: they write what the real
// ones do, and no step of setup\ is run.

use std::fs::{self, File, OpenOptions};
use std::io;
use std::os::windows::fs::OpenOptionsExt;
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use serde_json::json;

use super::local_db_tests::{make_database, what_step_32_leaves, LOCK};
use super::project_git_tests::on_branch;
use super::sleeper_tests::{working, Test, CANCEL, MODEL, STOP, STRANGERS};
use super::start_tests::{brief, inspector, project, steps, FakeWindows, Scene};
use super::step_lock_tests::{hold, BUILD, UPDATE};
use super::TempDir;
use crate::hidden_step::{End, FailureKind, Going, Identity, StepFailure};
use crate::memory::GB;
use crate::project::{Inspector, ProjectState};
use crate::project_git::Folder;
use crate::setup_job::{Awake, JobEnd, JobResult};
use crate::setup_plan::StageId::{Bots, Core, Database, Download, Look, Replace, Schema};
use crate::setup_plan::{Closed, InstallClosed, JobKind, PhaseId, Run, StageId};
use crate::setup_progress::StageState::{self, Done, Failed, Skipped, Waiting};
use crate::setup_view::Setup;
use crate::sleep::{REST_LIMIT, STOP_LIMIT};
use crate::state::Condition;
use crate::verdict::{Action, World};
use crate::win_memory::Memory;

const OLD: &str = "1111111111111111111111111111111111111111";
const NEW: &str = "2222222222222222222222222222222222222222";
const LOG_02: &str = r"setup\logs\02_database.log";
const LOG_09: &str = r"setup\logs\09_build_bots.log";
const ENOUGH: Duration = Duration::from_secs(30);

/// The process of every step here.
pub const PROCESS: Identity = Identity { pid: 4242, created: 134_000_000_000_000_001 };

/// A step that ends when the gate is open.
pub struct Stub {
    pub gate: Arc<AtomicBool>,
    pub code: i32,
}

impl Going for Stub {
    fn code(&mut self) -> io::Result<Option<i32>> {
        Ok(self.gate.load(Ordering::SeqCst).then_some(self.code))
    }

    fn identity(&self) -> Option<Identity> {
        Some(PROCESS)
    }
}

pub fn open_gate() -> Arc<AtomicBool> {
    Arc::new(AtomicBool::new(true))
}

fn write(root: &Path, file: &str, text: &str) {
    let path = root.join(file);
    fs::create_dir_all(path.parent().unwrap()).unwrap();
    fs::write(path, text).unwrap();
}

/// A step that ends well: its words are in its log and on its screen.
pub fn finishes(root: &Path, run: &Run, screen: &Path) {
    let words = format!("some words\r\nSETUP {} FINISHED\r\n", run.step.number);
    fs::write(screen, &words).unwrap();
    write(root, run.step.log, &words);
}

/// What the steps of the installation leave in the folder, as far as it is looked at here.
pub fn makes(root: &Path, run: &Run) {
    match run.step.number {
        "01" => {
            fs::create_dir_all(root.join(r"tools\jdk-27+35")).unwrap();
            fs::create_dir_all(root.join(r"tools\apache-ant-1.10.15")).unwrap();
            write(root, r"L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip", "zip");
        }
        "32" => what_step_32_leaves(root).iter().for_each(|(file, text)| write(root, file, text)),
        "02" => fs::create_dir_all(root.join(r"server\game\config")).unwrap(),
        "09" => fs::create_dir_all(root.join(r"server\game\data\aibots\kb")).unwrap(),
        "35" => moves_the_world(root, &run.args[0]),
        "36" => write(root, r"server\game\data\geodata\22_18.l2j", ""),
        "37" => write(root, crate::client_plan::GAME, ""),
        "25" => crate::voice_plan::FILES.iter().for_each(|file| write(root, file, "")),
        _ => {}
    }
}

/// Step 35 of one world: the data folder goes, and its mark says how far the work is.
fn moves_the_world(root: &Path, key: &str) {
    let data = root.join(r"database\data");
    let mark = |op: &str| write(root, r"setup\logs\35_world_reset_pending.txt", &format!("format=1\r\nop={op}\r\ncopy=backup\\reset_20261228_101500\r\nstate=database\r\n"));
    match key {
        "-Reset" => {
            fs::remove_dir_all(data).unwrap();
            mark("reset");
        }
        "-Return" => {
            fs::create_dir_all(data.join("mysql")).unwrap();
            mark("return");
        }
        _ => fs::remove_file(root.join(r"setup\logs\35_world_reset_pending.txt")).unwrap(),
    }
}

pub fn setup(inspector: &Inspector) -> Setup {
    inspector.inspect().setup.unwrap()
}

/// Looks as the page does until the work is over.
pub fn to_the_end(inspector: &Inspector) -> JobEnd {
    let started = Instant::now();
    let mut percent = 0.0;
    loop {
        let setup = setup(inspector);
        match (setup.job, setup.last) {
            (Some(job), None) => {
                assert!(job.percent >= percent && job.percent < 100.0, "{} after {percent}", job.percent);
                percent = job.percent;
            }
            (None, Some(end)) => return end,
            other => panic!("{other:?}"),
        }
        assert!(started.elapsed() < ENOUGH, "it does not end");
        std::thread::sleep(Duration::from_millis(3));
    }
}

pub fn states(end: &JobEnd) -> Vec<(StageId, StageState)> {
    end.stages.iter().map(|stage| (stage.id, stage.state)).collect()
}

pub fn failed(stage: StageId, kind: FailureKind, details: Option<&str>) -> JobResult {
    JobResult::Failed { stage, failure: StepFailure { kind, details: details.map(str::to_string) } }
}

pub fn numbers(windows: &FakeWindows) -> Vec<&'static str> {
    windows.runs.lock().unwrap().iter().map(|run| run.step.number).collect()
}

/// A folder unpacked a moment ago, in a place where the server can be built.
pub fn new_folder() -> (TempDir, Arc<FakeWindows>, Arc<Inspector>) {
    let temp = TempDir::plain();
    steps(&temp);
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    (temp, windows, inspector)
}

#[test]
fn a_whole_installation() {
    let (temp, windows, inspector) = new_folder();
    temp.file(r"geodata_src\geodata.zip", "");
    assert_eq!(brief(&inspector.inspect()), (World::Blocked, Some(Action::Install)));
    let gate = Arc::new(AtomicBool::new(false));
    let keeps = gate.clone();
    windows.goes(move |root, run, screen| {
        finishes(root, run, screen);
        makes(root, run);
        Ok(Box::new(Stub { gate: keeps.clone(), code: 0 }))
    });
    let state = inspector.install_server(false, false, false, false, None);
    assert_eq!((brief(&state), state.step_failure), ((World::Installing, None), None));
    let view = state.setup.unwrap();
    assert_eq!((view.job.unwrap().kind, view.closed, view.last), (JobKind::Install, Some(Closed::Busy), None));
    assert!(inspector.world_lives(), "the window asks before it closes");
    gate.store(true, Ordering::SeqCst);

    let end = to_the_end(&inspector);
    assert_eq!((end.kind, &end.result), (JobKind::Install, &JobResult::Done { changed: true }));
    assert_eq!(states(&end), [Core, Database, Schema, Bots, StageId::Geodata].map(|stage| (stage, Done)));
    assert_eq!(numbers(&windows), ["01", "32", "02", "09", "06"]);
    assert!(windows.runs.lock().unwrap().iter().all(|run| run.args.is_empty()));
    assert!(!inspector.world_lives());
    // What is left is what the folder says now, not what the work has promised.
    let left = setup(&inspector).install.stages;
    assert!(!left.contains(&Core) && !left.contains(&Schema), "{left:?}");
}

/// (total memory of the computer in GB, what step 21 does, the file of the memory before) -> (the calls of step 21, how it all ended)
fn memory_of_a_new_server(total: u64, step: fn() -> io::Result<End>, chosen: Option<&str>) -> (Vec<String>, JobResult, Vec<&'static str>) {
    let (temp, windows, inspector) = new_folder();
    temp.file(r"setup\21_server_memory.ps1", "");
    if let Some(file) = chosen {
        temp.file(file, "");
    }
    *windows.computer.lock().unwrap() = Some(Memory { total: total * GB, free: GB });
    let calls = Arc::new(Mutex::new(Vec::new()));
    let kept = calls.clone();
    windows.step_does(move |root, called| {
        kept.lock().unwrap().push(format!("{} {}", called.file, called.args.join(" ")));
        assert!(root.join(r"server\game\java.cfg").is_file(), "the server is unpacked by now");
        if matches!(step(), Ok(End::Code(0))) {
            write(root, r"server\game\java.cfg", "-server -Xmx6g -Xms2g");
        }
        step()
    });
    windows.goes(|root, run, screen| {
        finishes(root, run, screen);
        makes(root, run);
        if run.step.number == "02" {
            write(root, r"server\game\java.cfg", "-server -Xmx4g -Xms2g");
        }
        Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
    });
    inspector.install_server(false, false, false, false, None);
    let end = to_the_end(&inspector);
    let calls = calls.lock().unwrap().clone();
    (calls, end.result, numbers(&windows))
}

/// 101 bots fill the 4 GB a server comes with: where the computer has 16, a new one gets 6 by itself.
#[test]
fn a_new_server_gets_more_memory() {
    const ALL_STEPS: [&str; 4] = ["01", "32", "02", "09"];
    const GIVES: &str = r"setup\21_server_memory.ps1 -Gb 6";
    let done = JobResult::Done { changed: true };
    let good: fn() -> io::Result<End> = || Ok(End::Code(0));
    // Once: after the second stage of the two there is nothing to give any more.
    assert_eq!(memory_of_a_new_server(16, good, None), (vec![GIVES.to_string()], done.clone(), ALL_STEPS.to_vec()));
    assert_eq!(memory_of_a_new_server(12, good, None), (vec![], done.clone(), ALL_STEPS.to_vec()));
    // The player has changed it, or this server has worked already.
    for file in [r"server\backup\server_memory\java_cfg_before.txt", r"server\game\log\java0.log"] {
        assert_eq!(memory_of_a_new_server(64, good, Some(file)), (vec![], done.clone(), ALL_STEPS.to_vec()), "{file}");
    }
    // It did not work out: tried again after the bots, and the installation goes on.
    let bad: [fn() -> io::Result<End>; 3] = [|| Ok(End::Code(1)), || Ok(End::TimedOut), || Err(io::ErrorKind::NotFound.into())];
    for step in bad {
        let twice = vec![GIVES.to_string(); 2];
        assert_eq!(memory_of_a_new_server(16, step, None), (twice, done.clone(), ALL_STEPS.to_vec()));
    }
}

/// The bar by the words of the screen while the step goes on.
#[test]
fn the_page_sees_the_step() {
    let (temp, windows, inspector) = new_folder();
    let gate = Arc::new(AtomicBool::new(false));
    let keeps = gate.clone();
    windows.goes(move |_, _, screen| {
        fs::write(screen, "===== Checks ===== 1\r\n===== JDK 27 ===== 2\r\nпо").unwrap();
        Ok(Box::new(Stub { gate: keeps.clone(), code: 1 }))
    });
    temp.file(r"backup\download\jdk27.zip.part", vec![0; 5000]);
    inspector.install_server(false, false, false, false, None);
    let started = Instant::now();
    let now = loop {
        let now = setup(&inspector).job.unwrap().now;
        if now.bytes.is_some() {
            break now;
        }
        assert!(started.elapsed() < ENOUGH);
        std::thread::sleep(Duration::from_millis(3));
    };
    assert_eq!((now.phase, now.bytes, now.total, now.slow), (PhaseId::Java, Some(5000), None, false));
    // The log of the button is the screen of the step.
    inspector.open_setup_log().unwrap();
    assert!(windows.opened.lock().unwrap()[0].ends_with(r"setup\logs\01_setup.log"));
    let mut screen = OpenOptions::new().append(true).open(temp.path().join(r"setup\logs\01_setup.log")).unwrap();
    io::Write::write_all(&mut screen, "ка\r\n===== Apache Ant ===== 3\r\nSETUP 01 FAILED: no disk\r\nat line 7\r\n".as_bytes()).unwrap();
    gate.store(true, Ordering::SeqCst);
    let end = to_the_end(&inspector);
    assert_eq!(end.result, failed(Core, FailureKind::Failed, Some("SETUP 01 FAILED: no disk")));
}

#[test]
fn a_failure_in_the_middle() {
    let (temp, windows, inspector) = new_folder();
    windows.goes(|root, run, screen| {
        finishes(root, run, screen);
        makes(root, run);
        let fails = run.step.number == "02";
        if fails {
            let words = "x\r\nSETUP 02 FAILED: the port 3316 is taken\r\nThe local database is stopped again.\r\n";
            fs::write(screen, words).unwrap();
            write(root, run.step.log, words);
        }
        Ok(Box::new(Stub { gate: open_gate(), code: i32::from(fails) }))
    });
    inspector.install_server(false, false, false, false, None);
    let end = to_the_end(&inspector);
    assert_eq!(end.result, failed(Schema, FailureKind::Failed, Some("SETUP 02 FAILED: the port 3316 is taken")));
    assert_eq!(states(&end), [(Core, Done), (Database, Done), (Schema, Failed), (Bots, Waiting)]);
    assert_eq!(numbers(&windows), ["01", "32", "02"]);
    let expected = json!({
        "kind": "install",
        "result": {
            "kind": "failed", "stage": "schema",
            "failure": {"kind": "failed", "details": "SETUP 02 FAILED: the port 3316 is taken"},
        },
        "also": [],
        "stages": serde_json::to_value(&end.stages).unwrap(),
        "seconds": end.seconds,
        "population": null,
    });
    assert_eq!(serde_json::to_value(&end).unwrap(), expected);
    // The step is over: its own log is opened now.
    inspector.open_setup_log().unwrap();
    assert_eq!(windows.opened.lock().unwrap().pop(), Some(temp.path().join(LOG_02).to_string_lossy().into_owned()));
}

/// How a step has ended is told by its code and by what it has written this time.
#[test]
fn an_end_that_is_not_one() {
    type Step = fn(&Path, &Path) -> i32;
    let cases: [(Step, FailureKind, &str); 5] = [
        // "FINISHED" is of the last time.
        (|_, screen| fs::write(screen, "one\r\ntwo\r\n\r\n").map(|_| 0).unwrap(), FailureKind::Failed, "two"),
        (|_, _| 0, FailureKind::Failed, "exit code 0"),
        // Not one line of the script ran.
        (|_, screen| fs::write(screen, "Нет такого файла\r\n").map(|_| 1).unwrap(), FailureKind::NotStarted, "Нет такого файла"),
        // A refusal that is said on the screen only.
        (
            |_, screen| fs::write(screen, "\r\nSETUP 09 FAILED: another build runs\r\n").map(|_| 1).unwrap(),
            FailureKind::Failed,
            "SETUP 09 FAILED: another build runs",
        ),
        // It says that all is well, and its code does not.
        (
            |root, screen| {
                fs::write(screen, "first\r\nlast").unwrap();
                write(root, LOG_09, "SETUP 09 FINISHED");
                5
            },
            FailureKind::Failed,
            "last",
        ),
    ];
    for (step, kind, details) in cases {
        let temp = project();
        temp.file(r"src\new.java", "");
        let windows = FakeWindows::new(Scene::Nothing);
        windows.goes(move |root, _, screen| Ok(Box::new(Stub { gate: open_gate(), code: step(root, screen) })));
        let inspector = inspector(&temp, &windows);
        inspector.install_server(false, false, false, false, None);
        assert_eq!(to_the_end(&inspector).result, failed(Bots, kind, Some(details)));
    }
    // Windows did not start it.
    let temp = project();
    temp.file(r"src\new.java", "");
    let windows = FakeWindows::new(Scene::Nothing);
    windows.goes(|_, _, _| Err(io::Error::from_raw_os_error(2)));
    let inspector = inspector(&temp, &windows);
    inspector.install_server(false, false, false, false, None);
    let JobResult::Failed { failure, .. } = to_the_end(&inspector).result else { panic!() };
    assert!(failure.kind == FailureKind::NotStarted && failure.details.unwrap().contains("os error 2"));
}

/// Step 02 would ask for a password, and there is nobody to answer.
#[test]
fn no_schema_without_a_database_of_the_folder() {
    let (_temp, windows, inspector) = new_folder();
    windows.goes(|root, run, screen| {
        finishes(root, run, screen);
        Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
    });
    inspector.install_server(false, false, false, false, None);
    let end = to_the_end(&inspector);
    assert_eq!(end.result, failed(Schema, FailureKind::Closed, None));
    assert_eq!(numbers(&windows), ["01", "32"]);
}

/// The server was started by hand between two steps.
#[test]
fn a_server_comes_up_meanwhile() {
    let temp = project();
    make_database(&temp);
    fs::remove_file(temp.path().join(LOG_02)).unwrap();
    temp.file(r"src\new.java", "");
    let windows = FakeWindows::new(Scene::Nothing);
    let of = Arc::downgrade(&windows);
    windows.goes(move |root, run, screen| {
        finishes(root, run, screen);
        of.upgrade().unwrap().now(Scene::Works);
        Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
    });
    let inspector = inspector(&temp, &windows);
    inspector.install_server(false, false, false, false, None);
    let end = to_the_end(&inspector);
    assert_eq!((end.result, numbers(&windows)), (failed(Bots, FailureKind::Closed, None), vec!["02"]));
}

/// A check that asks for a log closed to everybody takes at least this long: two pauses between three tries (text.rs).
const CLOSED_LOG: Duration = Duration::from_millis(300);

/// The best of several looks: a busy machine makes one slow, and nothing makes one that opens a closed log fast.
fn fastest_look(inspector: impl Fn() -> Arc<Inspector>) -> Duration {
    let look = |_| {
        let inspector = inspector();
        let started = Instant::now();
        inspector.inspect();
        started.elapsed()
    };
    (0..6).map(look).min().unwrap()
}

/// While a step runs its log is not opened by any check. The logs are closed to everybody here, and what they say has changed: a check
/// that opened one would find the parts in another state.
#[test]
fn the_logs_of_a_running_step_are_not_opened() {
    let closed_to_all = |temp: &TempDir, log: &str| -> File {
        OpenOptions::new().write(true).truncate(true).share_mode(0).open(temp.path().join(log)).unwrap()
    };
    let temp = project();
    make_database(&temp);
    temp.file(r"src\new.java", "");
    let windows = FakeWindows::new(Scene::Nothing);
    let gate = Arc::new(AtomicBool::new(false));
    let keeps = gate.clone();
    windows.goes(move |_, _, screen| {
        fs::write(screen, "== 5. Ant build ==\r\n").unwrap();
        Ok(Box::new(Stub { gate: keeps.clone(), code: 1 }))
    });
    let inspector = inspector(&temp, &windows);
    let before = inspector.inspect();
    inspector.install_server(false, false, false, false, None);
    let held = [LOG_02, LOG_09].map(|log| closed_to_all(&temp, log));
    // The file of the version is replaced by the update.
    temp.file("VERSION", "new\n");
    for state in [inspector.inspect(), inspector.wake_world(true, true).unwrap(), inspector.stop_database().unwrap()] {
        assert_eq!((&state.components, &state.project_version), (&before.components, &before.project_version));
        assert_eq!(state.setup.unwrap().install, before.setup.as_ref().unwrap().install);
    }
    assert!(fastest_look(|| inspector.clone()) < CLOSED_LOG);
    drop(held);
    gate.store(true, Ordering::SeqCst);
    to_the_end(&inspector);
    // Now they are read.
    let state = inspector.inspect();
    assert_eq!(state.project_version.as_deref(), Some("new"));
    assert_eq!(state.setup.unwrap().install.stages, [Schema, Bots]);
    assert_eq!(windows.starts(), (0, 0));
}

/// The same for a step of the wizard, also in a launcher that was opened in the middle of it.
#[test]
fn the_logs_of_a_step_of_the_wizard() {
    for lock in [UPDATE, BUILD, LOCK] {
        let temp = project();
        make_database(&temp);
        let windows = FakeWindows::new(Scene::Nothing);
        let seen_before = inspector(&temp, &windows);
        let before = seen_before.inspect();
        let step = hold(&temp.file(lock, ""));
        let logs = [LOG_02, LOG_09].map(|log| {
            OpenOptions::new().write(true).truncate(true).share_mode(0).open(temp.path().join(log)).unwrap()
        });
        let state = seen_before.inspect();
        assert_eq!((&state.components, state.setup.unwrap().closed), (&before.components, Some(Closed::Busy)), "{lock}");
        let opened_now = || inspector(&temp, &windows);
        assert!(fastest_look(opened_now) < CLOSED_LOG);
        let opened_now = opened_now();
        let state = opened_now.inspect();
        let of = |id: &str| state.components.iter().find(|component| component.id == id).unwrap().state;
        assert_eq!((of("database"), of("bots")), (Condition::Installing, Condition::Installing), "{lock}");
        // Nothing is wrong: no file is called busy, and nobody is sent to the wizard for it.
        let told = state.components.iter().flat_map(|component| &component.messages);
        assert!(told.into_iter().all(|message| message.key != "unreadable"), "{lock}");
        assert!(state.verdict.remarks.is_empty(), "{lock}: {:?}", state.verdict.remarks);
        drop((step, logs));
        temp.file(LOG_02, "SETUP 02 FINISHED");
        temp.file(LOG_09, "SETUP 09 FINISHED");
        assert_eq!(opened_now.inspect().components, before.components);
    }
}

fn refused(state: &ProjectState) -> Option<FailureKind> {
    assert!(state.setup.as_ref().unwrap().job.is_none());
    state.step_failure.as_ref().map(|failure| failure.kind)
}

/// Nothing is begun, and the answer says why.
#[test]
fn what_stands_in_the_way() {
    let (temp, windows, inspector) = new_folder();
    let press = || refused(&inspector.install_server(true, false, false, false, None));
    for lock in [UPDATE, BUILD, LOCK] {
        let step = hold(&temp.file(lock, ""));
        assert_eq!(press(), Some(FailureKind::Busy), "{lock}");
        assert_eq!(setup(&inspector).closed, Some(Closed::Busy), "{lock}");
        drop(step);
    }
    // A step of the wizard without a lock.
    let line = format!("powershell -NoProfile -File \"{}\"", temp.path().join(r"setup\01_setup.ps1").display());
    *windows.powershells.lock().unwrap() = Some(vec![line]);
    assert_eq!((press(), setup(&inspector).closed), (Some(FailureKind::Busy), Some(Closed::Busy)));
    *windows.powershells.lock().unwrap() = Some(vec![]);
    assert_eq!(setup(&inspector).closed, None);
    // The steps of the administrator and of the bots change no server, and the world is not closed under them. In a window they are seen by
    // their locks, and before they have taken them - by a press alone.
    for (file, lock) in [("38_admin_rights.ps1", "38_admin_rights.lock"), ("39_population.ps1", "39_population.lock")] {
        let step = hold(&temp.file(&format!(r"setup\logs\{lock}"), ""));
        assert_eq!((press(), setup(&inspector).closed), (Some(FailureKind::Busy), Some(Closed::Busy)), "{lock}");
        assert_ne!(inspector.inspect().verdict.world, World::Updating, "{lock}");
        drop(step);
        let line = format!("powershell -NoProfile -File \"{}\"", temp.path().join("setup").join(file).display());
        *windows.powershells.lock().unwrap() = Some(vec![line]);
        assert_eq!((press(), setup(&inspector).closed), (Some(FailureKind::Busy), None), "{file}");
        *windows.powershells.lock().unwrap() = Some(vec![]);
    }
    *windows.powershells.lock().unwrap() = None;
    let state = inspector.install_server(false, false, false, false, None);
    assert_eq!(refused(&state), Some(FailureKind::Closed));
    assert!(state.step_failure.unwrap().details.unwrap().contains("os error 5"));
    *windows.powershells.lock().unwrap() = Some(vec![]);
    for (scene, closed) in [
        (Scene::Works, Closed::World),
        (Scene::LoginAlone, Closed::World),
        (Scene::Dark, Closed::Unknown),
    ] {
        windows.now(scene);
        assert_eq!((press(), setup(&inspector).closed), (Some(FailureKind::Closed), Some(closed)));
    }
    // It comes up between the check and the start.
    windows.now(Scene::Nothing);
    windows.then(Scene::GameLoads);
    assert_eq!(press(), Some(FailureKind::Closed));
    windows.now(Scene::Nothing);
    assert!(numbers(&windows).is_empty());

    // A path the server is not built in.
    let temp = TempDir::new();
    temp.file(r"setup\01_setup.ps1", "");
    let inspector = super::start_tests::inspector(&temp, &windows);
    let state = inspector.install_server(true, false, false, false, None);
    assert_eq!((refused(&state), brief(&state)), (Some(FailureKind::Closed), (World::Blocked, None)));
    let setup = state.setup.unwrap();
    assert_eq!((setup.closed, setup.install.closed), (None, Some(InstallClosed::Path)));
    // A project older than the launcher.
    let temp = TempDir::plain();
    steps(&temp);
    fs::remove_file(temp.path().join(r"setup\32_local_db.ps1")).unwrap();
    let inspector = super::start_tests::inspector(&temp, &windows);
    let state = inspector.install_server(true, false, false, false, None);
    assert_eq!((refused(&state), brief(&state)), (Some(FailureKind::Closed), (World::Blocked, None)));
    let setup = state.setup.unwrap();
    assert_eq!((setup.closed, setup.install.closed), (None, Some(InstallClosed::NoStep)));
    // Nothing to set up.
    let temp = project();
    let inspector = super::start_tests::inspector(&temp, &windows);
    assert_eq!(refused(&inspector.install_server(true, false, false, false, None)), Some(FailureKind::Closed));
    assert!(numbers(&windows).is_empty());
}

#[test]
fn two_presses_are_one_work() {
    let temp = project();
    temp.file(r"src\new.java", "");
    on_branch(&temp, "dev", OLD);
    let windows = FakeWindows::new(Scene::Nothing);
    let gate = Arc::new(AtomicBool::new(false));
    let keeps = gate.clone();
    windows.goes(move |root, run, screen| {
        finishes(root, run, screen);
        Ok(Box::new(Stub { gate: keeps.clone(), code: 0 }))
    });
    let inspector = inspector(&temp, &windows);
    let presses: Vec<_> = (0..2)
        .map(|_| {
            let inspector = inspector.clone();
            std::thread::spawn(move || inspector.install_server(false, false, false, false, None))
        })
        .collect();
    for press in presses {
        let state = press.join().unwrap();
        assert_eq!((state.setup.unwrap().job.unwrap().kind, state.step_failure), (JobKind::Install, None));
    }
    // The other button meanwhile.
    let state = inspector.update_project(true, None).unwrap();
    assert_eq!(state.step_failure, Some(StepFailure::plain(FailureKind::Busy)));
    // And all the others are closed.
    let closed = Some(StepFailure::plain(FailureKind::Closed));
    assert_eq!(brief(&inspector.wake_world(true, true).unwrap()), (World::Installing, None));
    inspector.play().unwrap();
    assert_eq!(inspector.stop_database().unwrap().step_failure, closed);
    assert_eq!(inspector.set_server_memory(1).unwrap().step_failure, closed);
    assert_eq!(inspector.set_llm_slots(1).unwrap().step_failure, closed);
    assert_eq!(windows.starts(), (0, 0));
    assert!(windows.steps.lock().unwrap().is_empty());
    gate.store(true, Ordering::SeqCst);
    assert_eq!(to_the_end(&inspector).result, JobResult::Done { changed: true });
    assert_eq!(numbers(&windows), ["09"]);

    // The words about it are over when the world is woken.
    fs::remove_file(temp.path().join(r"src\new.java")).unwrap();
    assert!(setup(&inspector).last.is_some());
    assert_eq!(brief(&inspector.wake_world(true, true).unwrap()), (World::Starting, None));
    assert_eq!(setup(&inspector).last, None);
}

/// (the arguments of step 23, how it was refused) of a press on this folder.
fn update(of: impl Fn(&TempDir), sleep: bool, channel: Option<&str>) -> (Vec<Vec<String>>, Option<FailureKind>) {
    let temp = project();
    of(&temp);
    let windows = FakeWindows::new(Scene::Nothing);
    windows.goes(|root, run, screen| {
        finishes(root, run, screen);
        Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
    });
    let inspector = inspector(&temp, &windows);
    let state = inspector.update_project(sleep, channel).unwrap();
    if state.step_failure.is_none() {
        to_the_end(&inspector);
    }
    let args = windows.runs.lock().unwrap().iter().map(|run| run.args.clone()).collect();
    (args, state.step_failure.map(|failure| failure.kind))
}

#[test]
fn the_channel_of_an_update() {
    let to = |branch: &str| (vec![vec!["-Branch".to_string(), branch.to_string()]], None);
    let closed = (vec![], Some(FailureKind::Closed));
    let zip = |_: &TempDir| {};
    let on = |branch: &'static str| move |temp: &TempDir| on_branch(temp, branch, OLD);
    assert_eq!(update(zip, false, None), closed);
    assert_eq!(update(zip, false, Some("main")), to("main"));
    assert_eq!(update(zip, false, Some("stage")), to("stage"));
    assert_eq!(update(on("dev"), false, Some("main")), to("dev"));
    assert_eq!(update(on("feature/x"), false, Some("main")), closed);
    assert_eq!(update(|temp| drop(temp.file(".git", "gitdir: x")), false, Some("main")), closed);

    let temp = project();
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    for word in ["dev", "", "Main", "main -Undo"] {
        assert_eq!(inspector.update_project(true, Some(word)).unwrap_err(), "notAChannel", "{word}");
    }
}

/// Whether the version is another one is told by the folder itself.
#[test]
fn what_an_update_has_changed() {
    for changes in [true, false] {
        let temp = project();
        on_branch(&temp, "dev", OLD);
        temp.file(r"setup\logs\23_update_pending.txt", "");
        let windows = FakeWindows::new(Scene::Nothing);
        windows.goes(move |root, run, screen| {
            finishes(root, run, screen);
            let words = if changes { "Downloading branch dev\n== Check ==\n== Step 09: rebuild ==\n" } else { "Downloading branch dev\n" };
            fs::write(screen, words).unwrap();
            if changes {
                write(root, r".git\refs\heads\dev", NEW);
                fs::remove_file(root.join(r"setup\logs\23_update_pending.txt")).unwrap();
            }
            Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
        });
        let inspector = inspector(&temp, &windows);
        assert!(setup(&inspector).unfinished);
        inspector.update_project(false, None).unwrap();
        let end = to_the_end(&inspector);
        assert_eq!((end.kind, &end.result), (JobKind::Update, &JobResult::Done { changed: changes }));
        let rest = if changes { Done } else { Skipped };
        assert_eq!(states(&end), [(Look, Done), (Download, Done), (Replace, rest), (Bots, rest)]);
        let view = setup(&inspector);
        let sha = if changes { NEW } else { OLD }.to_string();
        assert_eq!((view.folder, view.unfinished), (Folder::Git { branch: "dev".into(), sha, channel: true }, !changes));
    }
}

/// Step 09 would build the server of the files of two versions. The update goes on, and so does the bot AI model.
#[test]
fn no_server_of_two_versions() {
    let (temp, windows, inspector) = super::llm_job_tests::without_the_model();
    on_branch(&temp, "dev", OLD);
    temp.file(r"src\new.java", "");
    temp.file(r"setup\logs\23_update_pending.txt", "");
    windows.goes(|root, run, screen| {
        finishes(root, run, screen);
        Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
    });
    let state = inspector.inspect();
    // The world that is there wakes as before.
    assert_eq!(brief(&state).1, Some(Action::Wake));
    let view = state.setup.unwrap();
    assert_eq!((view.install.stages.as_slice(), view.install.closed), (&[Bots][..], Some(InstallClosed::Unfinished)));
    assert!(!view.can_install() && view.closed.is_none());
    for llm in [false, true] {
        assert_eq!(refused(&inspector.install_server(false, llm, false, false, None)), Some(FailureKind::Closed));
    }
    // Also after the words about the update are over.
    inspector.setup().forget();
    assert_eq!(refused(&inspector.install_server(false, false, false, false, None)), Some(FailureKind::Closed));
    assert!(numbers(&windows).is_empty());

    assert_eq!(inspector.install_llm(false, false).step_failure, None);
    to_the_end(&inspector);
    assert_eq!(inspector.update_project(false, None).unwrap().step_failure, None);
    to_the_end(&inspector);
    assert_eq!(numbers(&windows), ["08", "23"]);
}

/// A world of this folder that works, on the branch dev; no other folder of the game works beside it. Its database is that of the
/// system: git is asked nothing.
pub fn world_at_work() -> Test {
    let test = working();
    on_branch(&test.temp, "dev", OLD);
    test.computer.lock().unwrap().list.retain(|process| !STRANGERS[3..5].contains(&process.pid));
    let step = |root: &Path, run: &Run, screen: &Path| -> io::Result<Box<dyn Going>> {
        finishes(root, run, screen);
        Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
    };
    test.windows.goes(step);
    test
}

/// Pressed and agreed to; the server says this to the request.
pub fn update_begins(test: &Test, phase: &str) {
    test.answers(STOP, true, test.world(phase, Some("stop"), Some("console"), 30));
    let state = test.inspector.update_project(true, None).unwrap();
    assert_eq!((brief(&state), state.step_failure), ((World::Updating, None), None));
}

/// Until the sleeper follows the server: the work goes on a thread of its own.
pub fn until(test: &Test, what: impl Fn(&Setup, &crate::sleep_view::SleepView) -> bool) {
    let started = Instant::now();
    loop {
        let state = test.inspector.inspect();
        if what(&state.setup.unwrap(), &state.sleep.unwrap()) {
            return;
        }
        assert!(started.elapsed() < ENOUGH);
        std::thread::sleep(Duration::from_millis(3));
    }
}

fn not_asleep(test: &Test, why: Awake) {
    let end = to_the_end(&test.inspector);
    assert_eq!((end.kind, &end.result), (JobKind::Update, &JobResult::NotAsleep { why }));
    assert_eq!(states(&end), [(Look, Done), (StageId::Asleep, Failed), (Download, Waiting), (Replace, Waiting), (Bots, Waiting)]);
    assert!(numbers(&test.windows).is_empty(), "no step runs beside a world that may be awake");
}

#[test]
fn an_update_of_a_world_at_work() {
    let test = world_at_work();
    let view = setup(&test.inspector);
    assert_eq!((view.needs_sleep, view.closed), (true, None));
    // The player has not agreed.
    let state = test.inspector.update_project(false, None).unwrap();
    assert_eq!((refused(&state), brief(&state)), (Some(FailureKind::Closed), (World::Running, Some(Action::Play))));
    assert!(test.posts().is_empty());

    update_begins(&test, "countdown");
    until(&test, |_, sleep| sleep.busy);
    let state = test.inspector.inspect();
    let sleep = state.sleep.unwrap();
    assert_eq!((sleep.can_sleep, sleep.can_restart, sleep.can_cancel), (false, false, true));
    let view = state.setup.unwrap();
    assert_eq!((view.needs_sleep, view.job.unwrap().now.phase), (false, PhaseId::Asleep));
    // The buttons of the sleep change nothing.
    assert!(!test.inspector.sleep_world(true).sleep.unwrap().closing);
    test.inspector.restart_world();
    assert_eq!(test.posts(), [STOP]);
    assert!(numbers(&test.windows).is_empty());
    test.game_ends(true);
    let end = to_the_end(&test.inspector);
    assert_eq!(end.result, JobResult::Done { changed: false });
    assert_eq!(states(&end), [(Look, Done), (StageId::Asleep, Done), (Download, Done), (Replace, Skipped), (Bots, Skipped)]);
    assert_eq!(numbers(&test.windows), ["23"]);
}

#[test]
fn a_world_that_does_not_fall_asleep() {
    // Its log does not say that it was saved.
    let test = world_at_work();
    update_begins(&test, "saving");
    test.game_ends(false);
    not_asleep(&test, Awake::Unknown);

    // The player cancels the countdown.
    let test = world_at_work();
    update_begins(&test, "countdown");
    until(&test, |_, sleep| sleep.can_cancel && sleep.busy);
    test.answers(CANCEL, true, test.world("up", None, None, 0));
    test.inspector.cancel_world_stop();
    not_asleep(&test, Awake::Cancelled);
    assert_eq!(brief(&test.inspector.inspect()), (World::Running, Some(Action::Play)));

    // The player ends it by force.
    let test = world_at_work();
    update_begins(&test, "saving");
    until(&test, |_, sleep| sleep.busy);
    test.passes(STOP_LIMIT + Duration::from_secs(5));
    assert!(test.view().question.is_some());
    test.inspector.answer_stuck(true);
    not_asleep(&test, Awake::Forced);

    // A model of the folder does not end.
    let test = world_at_work();
    test.computer.lock().unwrap().immortal = vec![MODEL];
    update_begins(&test, "saving");
    until(&test, |_, sleep| sleep.busy);
    test.game_ends(true);
    until(&test, |_, sleep| sleep.stage == crate::sleep_view::ViewStage::Rest);
    test.waits(REST_LIMIT);
    not_asleep(&test, Awake::Left);

    // The server refuses.
    let test = world_at_work();
    test.answers(STOP, false, test.world("up", None, None, 0));
    test.inspector.update_project(true, None).unwrap();
    not_asleep(&test, Awake::Refused);
}

/// The world sleeps, and the login server of another folder works: step 23 would refuse.
#[test]
fn another_folder_of_the_game() {
    let test = working();
    on_branch(&test.temp, "dev", OLD);
    update_begins(&test, "saving");
    test.game_ends(true);
    let end = to_the_end(&test.inspector);
    assert_eq!((end.result, numbers(&test.windows)), (failed(Download, FailureKind::Closed, None), vec![]));
    let view = setup(&test.inspector);
    assert_eq!((view.closed, view.needs_sleep), (Some(Closed::World), false));
}

/// A panic of the work must not leave the page with a bar that never ends.
#[test]
fn a_work_that_breaks() {
    let temp = project();
    temp.file(r"src\new.java", "");
    let windows = FakeWindows::new(Scene::Nothing);
    windows.goes(|_, _, _| panic!("the test breaks it"));
    let inspector = inspector(&temp, &windows);
    inspector.install_server(false, false, false, false, None);
    assert_eq!(to_the_end(&inspector).result, failed(Bots, FailureKind::Failed, None));
}

#[test]
fn folders_to_open() {
    let (temp, windows, inspector) = new_folder();
    let opened = || windows.opened.lock().unwrap().pop().unwrap();
    let at = |relative: &str| temp.path().join(relative).to_string_lossy().into_owned();
    inspector.open_setup_log().unwrap();
    assert_eq!(opened(), at("setup"));
    temp.folder(r"setup\logs");
    inspector.open_setup_log().unwrap();
    assert_eq!(opened(), at(r"setup\logs"));
    inspector.open_geodata_folder().unwrap();
    assert_eq!(opened(), temp.path().to_string_lossy());
    temp.folder("geodata_src");
    inspector.open_geodata_folder().unwrap();
    assert_eq!(opened(), at("geodata_src"));
}
