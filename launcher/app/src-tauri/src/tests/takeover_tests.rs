// The launcher is closed in the middle of the work and opened again. The first one stops for good where it stands, as its process would;
// the steps are stand-ins (setup_job_tests.rs), and the computer is the same for both.

use std::fs;
use std::io;
use std::os::windows::fs::OpenOptionsExt;
use std::path::PathBuf;
use std::sync::atomic::Ordering;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant, SystemTime};

use serde_json::{json, Value};

use super::llm_job_tests::without_the_model;
use super::project_git_tests::on_branch;
use super::setup_job_tests::{failed, finishes, makes, new_folder, numbers, setup, states, to_the_end, PROCESS};
use super::start_tests::{brief, inspector, project, FakeWindows, Scene};
use super::state_tests::{sparse, MODEL};
use super::step_lock_tests::hold;
use super::TempDir;
use crate::hidden_step::{FailureKind, Going, Identity, Sought};
use crate::project::Inspector;
use crate::setup_job::{JobEnd, JobResult};
use crate::setup_plan::StageId::{self, Bots, Core, Database, Download, LlmCuda, Look, Replace, Schema};
use crate::setup_plan::{Closed, JobKind, PhaseId};
use crate::setup_progress::StageState::{Done, Failed, Running, Skipped, Waiting};
use crate::takeover::Found;
use crate::verdict::{Action, World};

const RECORD: &str = r"setup\logs\launcher_job.json";
pub const NEW_SOURCE: &str = r"src\new.java";
const PENDING: &str = r"setup\logs\23_update_pending.txt";
const OLD: &str = "1111111111111111111111111111111111111111";
const NEW: &str = "2222222222222222222222222222222222222222";
const ENOUGH: Duration = Duration::from_secs(30);

/// Whether a launcher is closed.
type Launcher = Arc<Mutex<bool>>;
/// The exit code of a step; None - it works.
type End = Arc<Mutex<Option<i32>>>;

/// A step as one launcher sees it.
struct Watched {
    launcher: Launcher,
    end: End,
}

impl Going for Watched {
    fn code(&mut self) -> io::Result<Option<i32>> {
        let closed = self.launcher.lock().unwrap();
        if *closed {
            drop(closed);
            // The thread of a closed launcher does nothing any more. It is never woken.
            loop {
                std::thread::park();
            }
        }
        Ok(*self.end.lock().unwrap())
    }

    fn identity(&self) -> Option<Identity> {
        Some(PROCESS)
    }
}

/// The computer with its folder. One step of a work waits for the word of the test, the others end well at once.
pub struct Desk {
    pub temp: TempDir,
    pub windows: Arc<FakeWindows>,
    launcher: Launcher,
    /// Of the step that waits.
    end: End,
}

impl Desk {
    /// `words` - what the step `waits` has on its screen.
    pub fn new(temp: TempDir, windows: Arc<FakeWindows>, waits: &'static str, words: &'static str) -> Self {
        let desk = Self { temp, windows, launcher: Launcher::default(), end: End::default() };
        desk.steps(waits, words, desk.end.clone());
        desk
    }

    fn steps(&self, waits: &'static str, words: &'static str, end: End) {
        let launcher = self.launcher.clone();
        self.windows.goes(move |root, run, screen| {
            let launcher = launcher.clone();
            if run.step.number == waits {
                fs::write(screen, words).unwrap();
                return Ok(Box::new(Watched { launcher, end: end.clone() }));
            }
            finishes(root, run, screen);
            makes(root, run);
            Ok(Box::new(Watched { launcher, end: Arc::new(Mutex::new(Some(0))) }))
        });
    }

    pub fn record(&self) -> PathBuf {
        self.temp.path().join(RECORD)
    }

    /// Until the step `number` is written down.
    pub fn waits_for(&self, number: &str) {
        let started = Instant::now();
        loop {
            let text = fs::read_to_string(self.record()).unwrap_or_default();
            if serde_json::from_str::<Value>(&text).is_ok_and(|record| record["step"] == number) {
                return;
            }
            assert!(started.elapsed() < ENOUGH, "step {number} was not begun: {text}");
            std::thread::sleep(Duration::from_millis(3));
        }
    }

    /// The launcher is closed, and this much time passes.
    pub fn close(&self, inspector: &Inspector, passed: Duration) {
        *self.launcher.lock().unwrap() = true;
        inspector.setup().lose_the_lock();
        let mut record: Value = serde_json::from_slice(&fs::read(self.record()).unwrap()).unwrap();
        let ms = passed.as_millis() as u64;
        let earlier = |time: &mut Value| {
            if let Some(at) = time.as_u64() {
                *time = json!(at - ms);
            }
        };
        earlier(&mut record["begun"]);
        for stage in record["stages"].as_array_mut().unwrap() {
            earlier(&mut stage["begun"]);
            earlier(&mut stage["ended"]);
        }
        fs::write(self.record(), record.to_string()).unwrap();
        for screen in ["launcher_step.log", "01_setup.log"] {
            if let Ok(file) = fs::File::options().write(true).open(self.temp.path().join(r"setup\logs").join(screen)) {
                file.set_modified(SystemTime::now() - passed).unwrap();
            }
        }
    }

    /// Another launcher on the same folder. `waits` - which of the steps it begins itself never ends.
    pub fn open(&mut self, waits: &'static str) -> Arc<Inspector> {
        self.is_for_the_next(waits);
        inspector(&self.temp, &self.windows)
    }

    /// What is begun or found from now on is of a launcher that is not closed.
    pub fn is_for_the_next(&mut self, waits: &'static str) {
        self.launcher = Launcher::default();
        self.steps(waits, "", End::default());
        let (launcher, end) = (self.launcher.clone(), self.end.clone());
        self.windows.finds(move |process| {
            let works = process == PROCESS && end.lock().unwrap().is_none();
            if works {
                Sought::Works(Box::new(Watched { launcher: launcher.clone(), end: end.clone() }))
            } else {
                Sought::Gone
            }
        });
    }

    /// The step that waits ends well.
    pub fn ends(&self) {
        let run = self.windows.runs.lock().unwrap().last().unwrap().clone();
        finishes(self.temp.path(), &run, &self.temp.path().join(run.step.screen));
        makes(self.temp.path(), &run);
        self.end_with(0);
    }

    /// It ends without a word.
    pub fn end_with(&self, code: i32) {
        *self.end.lock().unwrap() = Some(code);
    }

    /// It ends with this code, and the next one to wait for the word of the test is `waits`.
    pub fn ends_and_goes_to(&mut self, code: i32, waits: &'static str, words: &'static str) {
        let before = std::mem::take(&mut self.end);
        self.steps(waits, words, self.end.clone());
        // The time of its words is not that of its end.
        std::thread::sleep(Duration::from_millis(5));
        *before.lock().unwrap() = Some(code);
    }

    pub fn says(&self, file: &str, words: &str) {
        self.temp.file(file, words);
    }
}

/// A whole installation, closed 100 seconds after the beginning of the step `waits`.
pub fn closed_at(waits: &'static str, words: &'static str, llm: bool) -> Desk {
    let (temp, windows, first) = new_folder();
    temp.file(r"geodata_src\geodata.zip", "");
    let desk = Desk::new(temp, windows, waits, words);
    first.install_server(false, llm, false, false, None);
    desk.waits_for(waits);
    desk.close(&first, Duration::from_secs(100));
    desk
}

#[test]
fn opened_in_the_middle_of_the_first_step() {
    let mut desk = closed_at("01", "===== Checks =====\r\n===== JDK 27 =====\r\nsome", true);
    let asked = desk.windows.powershells_asked.load(Ordering::SeqCst);
    let inspector = desk.open("");
    let state = inspector.inspect();
    assert_eq!(brief(&state), (World::Installing, None));
    let now = state.setup.unwrap();
    assert_eq!((now.closed, now.last), (Some(Closed::Busy), None));
    let job = now.job.unwrap();
    assert_eq!((job.kind, job.background, job.now.phase), (JobKind::Install, false, PhaseId::Java));
    // As if it had not been closed: 100 of the usual 172 seconds of the stage, not its beginning.
    assert!((100..110).contains(&job.seconds) && job.percent > 2.0, "{job:?}");
    let stages: Vec<_> = job.stages.iter().map(|stage| (stage.id, stage.state)).collect();
    let rest = [Database, Schema, Bots, StageId::Geodata, LlmCuda].map(|stage| (stage, Waiting));
    assert_eq!(stages, [&[(Core, Running)][..], &rest].concat());
    assert!(job.stages[0].seconds.unwrap() >= 100);
    assert!(inspector.world_lives());
    // A second press is this very work.
    assert_eq!(inspector.install_server(false, false, false, false, None).step_failure, None);
    assert_eq!(numbers(&desk.windows), ["01"]);
    assert_eq!(desk.windows.powershells_asked.load(Ordering::SeqCst), asked, "our own step is no stranger");

    desk.ends();
    let end = to_the_end(&inspector);
    assert_eq!(end.result, JobResult::Done { changed: true });
    assert_eq!(states(&end), [Core, Database, Schema, Bots, StageId::Geodata, LlmCuda].map(|stage| (stage, Done)));
    assert_eq!(numbers(&desk.windows), ["01", "32", "02", "09", "06", "08"]);
    assert!(end.seconds >= 100 && !desk.record().exists());
}

/// The step has not said a word yet: the stage goes on by its own beginning.
#[test]
fn opened_before_the_first_word() {
    let mut desk = closed_at("01", "", false);
    let job = setup(&desk.open("")).job.unwrap();
    // The first phase is a short one: its share is over, and no word of the next one has come.
    assert!(job.percent > 0.3 && (100..110).contains(&job.stages[0].seconds.unwrap()), "{job:?}");
}

/// The bar goes on from where the phase is by the clock, and the stages that are over keep their times.
#[test]
fn the_stages_before_keep_their_times() {
    let mut desk = closed_at("32", "Archive: x\r\nPort: 3316\r\n", false);
    let record: Value = serde_json::from_slice(&fs::read(desk.record()).unwrap()).unwrap();
    assert_eq!((&record["running"], &record["step"]), (&json!(["database"]), &json!("32")));
    // Step 01 took 40 seconds.
    let mut changed = record.clone();
    changed["stages"][0]["begun"] = json!(record["stages"][0]["ended"].as_u64().unwrap() - 40_000);
    fs::write(desk.record(), changed.to_string()).unwrap();
    let inspector = desk.open("02");
    let job = setup(&inspector).job.unwrap();
    assert_eq!((job.stages[0].state, job.stages[0].seconds), (Done, Some(40)));
    assert_eq!((job.stages[1].state, job.now.phase), (Running, PhaseId::DbMake));

    // Closed and opened once more, in the next step: that one was begun by the second launcher.
    desk.ends();
    desk.waits_for("02");
    assert_eq!(numbers(&desk.windows), ["01", "32", "02"]);
    let record: Value = serde_json::from_slice(&fs::read(desk.record()).unwrap()).unwrap();
    let words: Vec<_> = record["stages"].as_array().unwrap().iter().map(|stage| stage["state"].as_str().unwrap()).collect();
    assert_eq!(words, ["done", "done", "running", "waiting", "waiting"]);
}

/// The last step ends, and nothing is begun after it.
#[test]
fn opened_in_the_last_step() {
    let temp = project();
    temp.file(NEW_SOURCE, "");
    let windows = FakeWindows::new(Scene::Nothing);
    let first = inspector(&temp, &windows);
    let mut desk = Desk::new(temp, windows, "09", "== 5. Ant build ==\r\n");
    first.install_server(false, false, false, false, None);
    desk.waits_for("09");
    desk.close(&first, Duration::from_secs(50));
    let second = desk.open("");
    let job = setup(&second).job.unwrap();
    // About half of the usual 100 seconds of the build.
    assert!((45.0..60.0).contains(&job.percent) && job.now.phase == PhaseId::Compile, "{job:?}");
    desk.end_with(1);
    let end = to_the_end(&second);
    assert_eq!(end.result, failed(Bots, FailureKind::NotStarted, Some("== 5. Ant build ==")));
    assert_eq!((numbers(&desk.windows), desk.record().exists()), (vec!["09"], false));
    // It is this launcher that has seen the end: the next one has nothing to tell.
    assert_eq!(setup(&desk.open("")).last, None);
}

#[test]
fn the_model_in_the_background() {
    let (temp, windows, first) = without_the_model();
    let mut desk = Desk::new(temp, windows, "08", "== 1. Video card ==\r\n== 2. Engine ==\r\n== 3. Model ==\r\n");
    first.install_llm(false, false);
    desk.waits_for("08");
    desk.close(&first, Duration::from_secs(60));
    let part = desk.temp.file(r"llm\models\Qwen3-4B-Q4_K_M.gguf.part", vec![0; 5000]);
    let second = desk.open("");
    let state = second.inspect();
    // The world is open at once, and nobody is called a stranger.
    assert_eq!(brief(&state), (World::Playable, Some(Action::Wake)));
    let view = state.setup.unwrap();
    let job = view.job.unwrap();
    assert_eq!((view.closed, job.kind, job.background, job.now.phase), (Some(Closed::Busy), JobKind::Llm, true, PhaseId::LlmModel));
    assert_eq!(state.llm.unwrap().locked, Some(crate::llm_switch::Lock::Updating));
    // The world wakes, and the next launcher will still know of the download.
    assert_eq!(brief(&second.wake_world(false, true).unwrap()), (World::Starting, None));
    assert!(desk.record().exists());
    fs::remove_file(part).unwrap();
    sparse(desk.temp.path(), MODEL, 2_000_000_001);
    desk.ends();
    let end = to_the_end(&second);
    assert_eq!((end.kind, &end.result), (JobKind::Llm, &JobResult::Done { changed: false }));
    assert_eq!((states(&end), desk.record().exists()), (vec![(LlmCuda, Done)], false));
    assert_eq!(numbers(&desk.windows), ["08"]);
}

/// The same after the server: it holds the world no more from the first look on, before the thread of the work has done anything.
#[test]
fn the_model_after_the_server() {
    let mut desk = closed_at("08", "== 1. Video card ==\r\n", true);
    let second = desk.open("");
    let record = crate::setup_record::read(desk.temp.path()).unwrap();
    let found = crate::takeover::look(desk.temp.path(), record, &desk.windows);
    assert!(matches!(found, Found::Goes { progress, .. } if progress.in_background()));
    let state = second.inspect();
    assert_ne!(brief(&state).0, World::Installing);
    let job = state.setup.unwrap().job.unwrap();
    assert_eq!((job.kind, job.background), (JobKind::Install, true));
    desk.ends();
    assert_eq!(states(&to_the_end(&second)), [Core, Database, Schema, Bots, StageId::Geodata, LlmCuda].map(|stage| (stage, Done)));
    assert_eq!(numbers(&desk.windows), ["01", "32", "02", "09", "06", "08"]);
}

/// Step 23 on the channel dev, closed after `words`.
pub fn closed_update(words: &'static str) -> Desk {
    let temp = project();
    on_branch(&temp, "dev", OLD);
    let windows = FakeWindows::new(Scene::Nothing);
    let first = inspector(&temp, &windows);
    let desk = Desk::new(temp, windows, "23", words);
    first.update_project(false, None).unwrap();
    desk.waits_for("23");
    desk.close(&first, Duration::from_secs(30));
    desk
}

pub fn new_version(desk: &Desk) {
    desk.says(r".git\refs\heads\dev", NEW);
}

#[test]
fn opened_in_the_middle_of_the_update() {
    for (before, after) in [(false, true), (true, false), (false, false)] {
        let mut desk = closed_update("Downloading branch dev\r\n== Check ==\r\n");
        if before {
            new_version(&desk);
        }
        let second = desk.open("");
        let state = second.inspect();
        assert_eq!(brief(&state), (World::Updating, None));
        let job = state.setup.unwrap().job.unwrap();
        assert_eq!((job.kind, job.now.phase), (JobKind::Update, PhaseId::Check));
        let stages: Vec<_> = job.stages.iter().map(|stage| (stage.id, stage.state)).collect();
        assert_eq!(stages, [(Look, Done), (Download, Done), (Replace, Running), (Bots, Waiting)]);
        if after {
            new_version(&desk);
        }
        desk.says(r"setup\logs\23_update.log", "SETUP 23 FINISHED\r\n");
        desk.end_with(0);
        // Against the version before the work, not the one this launcher was opened with.
        assert_eq!(to_the_end(&second).result, JobResult::Done { changed: before || after });
        assert_eq!(numbers(&desk.windows), ["23"]);
    }
}

/// Looks at once and once more: nothing was begun, and the answer is the same.
pub fn over(desk: &mut Desk) -> (Arc<Inspector>, JobEnd) {
    let before = numbers(&desk.windows);
    let inspector = desk.open("");
    let view = setup(&inspector);
    assert!(view.job.is_none() && view.closed.is_none(), "{view:?}");
    let end = view.last.unwrap();
    assert_eq!(setup(&inspector).last.as_ref(), Some(&end));
    assert_eq!(numbers(&desk.windows), before, "nothing is begun without a press");
    assert!(!inspector.world_lives());
    (inspector, end)
}

#[test]
fn it_ended_well_without_us() {
    let temp = project();
    temp.file(NEW_SOURCE, "");
    let windows = FakeWindows::new(Scene::Nothing);
    let first = inspector(&temp, &windows);
    let mut desk = Desk::new(temp, windows, "09", "");
    first.install_server(false, false, false, false, None);
    desk.waits_for("09");
    desk.close(&first, Duration::from_secs(100));
    desk.ends();
    let (second, end) = over(&mut desk);
    assert_eq!((end.result.clone(), states(&end)), (JobResult::Done { changed: true }, vec![(Bots, Done)]));
    // Until the last word of the step, whatever the hour is now.
    assert!((100..110).contains(&end.seconds) && end.stages[0].seconds == Some(end.seconds), "{end:?}");
    second.open_setup_log().unwrap();
    assert!(desk.windows.opened.lock().unwrap()[0].ends_with(r"setup\logs\09_build_bots.log"));
    assert!(!desk.record().exists());
    assert_eq!(setup(&desk.open("")).last, None, "it is told once");

    for changes in [true, false] {
        let mut desk = closed_update("Downloading branch dev\r\n");
        if changes {
            new_version(&desk);
        }
        desk.says(r"setup\logs\23_update.log", "SETUP 23 FINISHED\r\n");
        desk.end_with(0);
        let (_, end) = over(&mut desk);
        assert_eq!((end.kind, &end.result), (JobKind::Update, &JobResult::Done { changed: changes }));
        assert_eq!(states(&end), [(Look, Done), (Download, Done), (Replace, Skipped), (Bots, Skipped)]);
    }
}

#[test]
fn it_failed_without_us() {
    // In the log, and only on the screen.
    let words = "x\r\nSETUP 32 FAILED: no internet\r\nThe rest of the words.\r\n";
    for file in [r"setup\logs\32_local_db.log", r"setup\logs\launcher_step.log"] {
        let mut desk = closed_at("32", "", true);
        desk.says(file, words);
        desk.end_with(1);
        let (_, end) = over(&mut desk);
        assert_eq!(end.result, failed(Database, FailureKind::Failed, Some("SETUP 32 FAILED: no internet")), "{file}");
        assert_eq!(states(&end)[..3], [(Core, Done), (Database, Failed), (Schema, Waiting)]);
        assert!(!desk.record().exists());
        assert_eq!(setup(&desk.open("")).last, None);
    }
}

/// The step has ended well, and the others have not begun: that is for the player.
#[test]
fn the_rest_waits_for_a_press() {
    let mut desk = closed_at("01", "===== ant build =====\r\n", true);
    desk.ends();
    let (_, end) = over(&mut desk);
    assert_eq!(end.result, JobResult::Broken { stage: Database });
    assert_eq!(serde_json::to_value(&end.result).unwrap(), json!({"kind": "broken", "stage": "database"}));
    assert_eq!(states(&end)[..2], [(Core, Done), (Database, Waiting)]);
    // The next launcher tells the same.
    assert!(desk.record().exists());
    let (second, again) = over(&mut desk);
    assert_eq!(again, end);
    // "Go on": what is done is not done again.
    assert_eq!(second.install_server(false, true, false, false, None).step_failure, None);
    assert_eq!(to_the_end(&second).result, JobResult::Done { changed: true });
    assert_eq!(numbers(&desk.windows), ["01", "32", "02", "09", "06", "08"]);
    assert!(!desk.record().exists());
}

/// The computer was switched off: the log has no last word, or only that of the time before.
#[test]
fn it_broke_off_in_the_middle() {
    let mut desk = closed_at("32", "Archive: x\r\n", false);
    desk.says(r"setup\logs\32_local_db.log", "== 1. Download ==\r\nArchive: x\r\n");
    desk.end_with(1);
    let (_, end) = over(&mut desk);
    assert_eq!(end.result, JobResult::Broken { stage: Database });
    assert_eq!(states(&end)[..3], [(Core, Done), (Database, Waiting), (Schema, Waiting)]);
    assert_eq!(end.stages[1].seconds, None);

    let temp = project();
    temp.file(NEW_SOURCE, "");
    temp.file(r"setup\logs\09_build_bots.log", "SETUP 09 FINISHED\r\n");
    let windows = FakeWindows::new(Scene::Nothing);
    let first = inspector(&temp, &windows);
    let mut desk = Desk::new(temp, windows, "09", "");
    first.install_server(false, false, false, false, None);
    desk.waits_for("09");
    desk.close(&first, Duration::ZERO);
    desk.end_with(1);
    assert_eq!(over(&mut desk).1.result, JobResult::Broken { stage: Bots });

    let mut desk = closed_update("Downloading branch dev\r\n== Snapshot and switch ==\r\n");
    desk.says(r"setup\logs\23_update_pending.txt", "");
    desk.end_with(1);
    let (second, end) = over(&mut desk);
    assert_eq!((end.kind, &end.result), (JobKind::Update, &JobResult::Broken { stage: Replace }));
    assert_eq!(states(&end), [(Look, Done), (Download, Done), (Replace, Waiting), (Bots, Waiting)]);
    assert!(setup(&second).unfinished);
}

/// The words about it are over when the rest was done some other way, and when the world was woken.
#[test]
fn until_nothing_is_left_of_it() {
    // By the wizard, while this launcher is open.
    let broken = || {
        let temp = project();
        temp.file(NEW_SOURCE, "");
        let windows = FakeWindows::new(Scene::Nothing);
        let first = inspector(&temp, &windows);
        let mut desk = Desk::new(temp, windows, "09", "");
        first.install_server(false, false, false, false, None);
        desk.waits_for("09");
        desk.close(&first, Duration::from_secs(5));
        desk.end_with(1);
        let (second, end) = over(&mut desk);
        assert_eq!(end.result, JobResult::Broken { stage: Bots });
        (desk, second)
    };
    let (mut desk, second) = broken();
    fs::remove_file(desk.temp.path().join(NEW_SOURCE)).unwrap();
    assert_eq!((setup(&second).last, desk.record().exists()), (None, false));
    assert_eq!(setup(&desk.open("")).last, None);

    let (desk, second) = broken();
    second.wake_world(true, true).unwrap();
    assert_eq!((setup(&second).last, desk.record().exists(), desk.windows.starts()), (None, false, (1, 0)));

    // Only the model was left, and the server is of no matter then.
    let (temp, windows, first) = without_the_model();
    let mut desk = Desk::new(temp, windows, "08", "");
    first.install_llm(false, false);
    desk.waits_for("08");
    desk.close(&first, Duration::from_secs(5));
    desk.end_with(1);
    let (second, end) = over(&mut desk);
    assert_eq!((end.kind, &end.result), (JobKind::Llm, &JobResult::Broken { stage: LlmCuda }));
    assert_eq!(brief(&second.inspect()), (World::Playable, Some(Action::Wake)));
    sparse(desk.temp.path(), MODEL, 2_000_000_001);
    assert_eq!((setup(&second).last, desk.record().exists()), (None, false));
}

/// It is over when the wizard has finished it: the new version is here to the last file, and the bots are built.
#[test]
fn an_update_the_wizard_has_finished() {
    let broken = || {
        let mut desk = closed_update("Downloading branch dev\r\n== Snapshot and switch ==\r\n");
        desk.says(PENDING, "");
        desk.end_with(1);
        let (second, end) = over(&mut desk);
        assert_eq!(end.result, JobResult::Broken { stage: Replace });
        (desk, second)
    };
    let told = |inspector: &Inspector, desk: &Desk| (setup(inspector).last.is_some(), desk.record().exists());
    // The files were brought back, and the version is the old one.
    let (desk, second) = broken();
    fs::remove_file(desk.temp.path().join(PENDING)).unwrap();
    assert_eq!(told(&second, &desk), (true, true));
    // The version is another one, and the files are of both.
    let (mut desk, second) = broken();
    new_version(&desk);
    assert_eq!(told(&second, &desk), (true, true));
    // All the files are new, and the server is not built of them.
    fs::remove_file(desk.temp.path().join(PENDING)).unwrap();
    let source = desk.temp.file(NEW_SOURCE, "");
    assert_eq!(told(&second, &desk), (true, true));
    fs::remove_file(source).unwrap();
    assert_eq!(told(&second, &desk), (false, false));
    assert_eq!(setup(&desk.open("")).last, None);
}

/// Nobody may read the log of a step that works. Its process is not the one of the record: the wizard has begun the same step anew.
#[test]
fn the_same_step_of_somebody_else() {
    for waits in ["09", "08"] {
        let mut desk = closed_at(waits, "", true);
        let run = desk.windows.runs.lock().unwrap().last().unwrap().clone();
        let log = desk.temp.file(run.step.log, "== 1. Old words ==\r\n");
        desk.end_with(1);
        let record = fs::read(desk.record()).unwrap();
        let second = desk.open("");
        let is_left = |closed: Option<Closed>, what: &str| {
            // Whoever opens it with others in the way gets an error; whoever reads it has something to tell.
            let state = second.inspect();
            let view = state.setup.unwrap();
            assert_eq!((view.closed, view.job, view.last), (closed, None, None), "{waits}: {what}");
            assert_eq!(fs::read(desk.record()).unwrap(), record, "{waits}: {what}");
            assert_eq!(state.verdict.world == World::Updating, closed == Some(Closed::Busy));
        };
        let elsewhere = Some(if waits == "08" { Closed::LlmElsewhere } else { Closed::Busy });
        let line = format!("powershell -File \"{}\"", desk.temp.path().join(run.step.file).display());
        *desk.windows.powershells.lock().unwrap() = Some(vec![line]);
        let alone = fs::File::options().write(true).share_mode(0).open(&log).unwrap();
        is_left(elsewhere, "by the command line");
        // The one of the administrator: only its lock is seen.
        *desk.windows.powershells.lock().unwrap() = Some(vec![]);
        let step = hold(&log.with_extension("lock"));
        is_left(elsewhere, "by the lock");
        drop(step);
        *desk.windows.powershells.lock().unwrap() = None;
        is_left(None, "Windows does not tell");
        drop(alone);

        // It has ended: now the log is read, and its last word is the end of this work too.
        *desk.windows.powershells.lock().unwrap() = Some(vec![]);
        fs::write(&log, format!("SETUP {waits} FAILED: no luck\r\n")).unwrap();
        let details = format!("SETUP {waits} FAILED: no luck");
        assert_eq!(setup(&second).last.unwrap().result, failed(run.stages[0], FailureKind::Failed, Some(&details)));
        assert!(!desk.record().exists());
    }
}

/// The step works, and Windows does not let us near it.
#[test]
fn a_step_of_the_administrator() {
    for waits in ["01", "08"] {
        let mut desk = closed_at(waits, "", true);
        let second = desk.open("");
        desk.windows.finds(|_| Sought::Closed);
        let record = fs::read(desk.record()).unwrap();
        for _ in 0..2 {
            let state = second.inspect();
            let view = state.setup.unwrap();
            let closed = if waits == "08" { Closed::LlmElsewhere } else { Closed::Busy };
            assert_eq!((view.closed, view.job, view.last), (Some(closed), None, None), "{waits}");
            assert_eq!(state.verdict.world == World::Updating, waits == "01");
        }
        assert_eq!(fs::read(desk.record()).unwrap(), record);
        desk.windows.finds(|_| Sought::Gone);
        assert!(matches!(setup(&second).last.unwrap().result, JobResult::Broken { .. }));
    }
}

/// An update has broken off since: the next step would build the server of two versions.
#[test]
fn the_rest_is_not_made_of_two_versions() {
    let mut desk = closed_at("01", "", true);
    let second = desk.open("");
    assert!(setup(&second).job.is_some());
    desk.says(PENDING, "");
    desk.ends();
    let end = to_the_end(&second);
    assert_eq!(end.result, failed(Database, FailureKind::Closed, None));
    assert_eq!(numbers(&desk.windows), ["01"]);
    assert!(!setup(&second).can_install());
}

/// The pid of the record belongs to another process now.
#[test]
fn a_process_that_is_not_the_step() {
    let mut desk = closed_at("01", "", false);
    let mut record: Value = serde_json::from_slice(&fs::read(desk.record()).unwrap()).unwrap();
    record["process"]["created"] = json!(PROCESS.created + 1);
    fs::write(desk.record(), record.to_string()).unwrap();
    assert_eq!(over(&mut desk).1.result, JobResult::Broken { stage: Core });
}

/// Nothing can be written down: the work goes on as it did without records.
#[test]
fn a_record_that_cannot_be_written() {
    let (temp, windows, inspector) = new_folder();
    temp.folder(RECORD);
    let desk = Desk::new(temp, windows, "", "");
    inspector.install_server(false, false, false, false, None);
    assert_eq!(to_the_end(&inspector).result, JobResult::Done { changed: true });
    assert_eq!(numbers(&desk.windows), ["01", "32", "02", "09"]);
}
