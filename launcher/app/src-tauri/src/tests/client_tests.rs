// Where the game is, the folder the player has already, and the way into the server. Neither the window of Windows for a folder nor its
// question about the rights is ever opened here: both are stand-ins (start_tests.rs), and so is step 37.

use std::fs;
use std::io;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};

use serde_json::json;

use super::llm_job_tests::{without_the_model, Scenery};
use super::setup_job_tests::{finishes, makes, open_gate, to_the_end, Stub};
use super::start_tests::{brief, no_rights, FakeWindows, Scene};
use super::TempDir;
use crate::client_entry::Entry;
use crate::client_plan::{self, fixes, folders, game, shown, ClientLock, FixId, Game, GameFix, GAME};
use crate::client_windows::is_refusal;
use crate::hidden_step::{End, FailureKind, StepFailure};
use crate::project::{Inspector, ProjectState};
use crate::project_client::FolderWork;
use crate::repair_plan::Work;
use crate::setup_plan::{Closed, STEP_CLIENT};
use crate::state::{Condition, Fix};
use crate::verdict::{Action, World};

const ENTRY_STEP: &str = r"setup\03_client.ps1";
const ENTRY_LOG: &str = r"setup\logs\03_client.log";
const LINE: &str = "127.0.0.1 l2authd.lineage2.com\r\n";
const ENOUGH: Duration = Duration::from_secs(30);

/// `link` becomes a link to the folder, as step 37 makes it.
pub fn make_link(link: &Path, folder: &Path) {
    let end = Command::new("cmd").args(["/c", "mklink", "/J"]).arg(link).arg(folder).output().unwrap();
    assert!(end.status.success(), "{end:?}");
}

/// The game of the player: a folder with system\l2.exe outside of the project.
pub fn game_of_the_player() -> TempDir {
    let temp = TempDir::named("игра игрока ");
    temp.file(r"system\l2.exe", "");
    temp
}

/// Everything is in place but the bot AI model and the game; steps 03 and 37 are here.
pub fn without_the_game() -> Scenery {
    let (temp, windows, inspector) = without_the_model();
    temp.file(STEP_CLIENT.file, "");
    temp.file(ENTRY_STEP, "");
    fs::remove_dir_all(temp.path().join("client")).unwrap();
    (temp, windows, inspector)
}

/// Step 37 as a quick command: it makes the link, or takes it away.
fn step_37_works(windows: &FakeWindows) {
    windows.step_does(|root, step| {
        assert_eq!(step.file, STEP_CLIENT.file);
        let link = root.join("client");
        match step.args.as_slice() {
            [key, folder] if key == "-Own" => make_link(&link, Path::new(folder)),
            [key] if key == "-Forget" => fs::remove_dir(link).unwrap(),
            other => panic!("{other:?}"),
        }
        fs::write(root.join(STEP_CLIENT.log), "Fix 22: done\r\nFix 13: already\r\nFix 26: skipped\r\nSETUP 37 FINISHED\r\n").unwrap();
        Ok(End::Code(0))
    });
}

fn refused(state: &ProjectState) -> Option<FailureKind> {
    state.step_failure.as_ref().map(|failure| failure.kind)
}

fn client_part(state: &ProjectState) -> (Condition, Vec<&'static str>) {
    let client = state.components.iter().find(|one| one.id == "client").unwrap();
    (client.state, client.messages.iter().map(|message| message.key).collect())
}

/// Looks as the page does until Windows has its answer.
fn answered(inspector: &Inspector) -> Entry {
    let started = Instant::now();
    loop {
        let entry = inspector.inspect().client.unwrap().entry;
        if entry != Entry::Asking {
            return entry;
        }
        assert!(started.elapsed() < ENOUGH, "it does not end");
        std::thread::sleep(Duration::from_millis(3));
    }
}

/// The page waits so for the end of step 37 in the folder of the player.
fn settled(inspector: &Inspector) -> ProjectState {
    let started = Instant::now();
    loop {
        let state = inspector.inspect();
        if state.client.as_ref().unwrap().work.is_none() {
            return state;
        }
        assert!(started.elapsed() < ENOUGH, "it does not end");
        std::thread::sleep(Duration::from_millis(3));
    }
}

/// He shows a folder, and the step is over; None - it was not refused at once.
fn takes_a_folder(inspector: &Inspector) -> (Option<FailureKind>, ProjectState) {
    let state = inspector.use_own_client().unwrap();
    (refused(&state), settled(inspector))
}

/// l2.exe is open, started from this file; None - its path is closed to us.
fn game_is_open(windows: &FakeWindows, program: Option<PathBuf>) {
    const PID: u32 = 99;
    windows.also_tells(move |seen| {
        seen.processes.as_mut().unwrap().insert(PID, "L2.exe".into());
        if let Some(program) = &program {
            seen.programs.insert(PID, program.clone());
        }
    });
}

#[test]
fn where_the_game_is() {
    let (temp, _, inspector) = without_the_game();
    let root = temp.path();
    let brief = || (serde_json::to_value(game(root)).unwrap(), client_part(&inspector.inspect()), client_plan::offer(root).is_some());
    assert_eq!(brief(), (json!({"place": "none"}), (Condition::Missing, vec!["client.none"]), true));
    // An empty folder is no game, and the step may use it.
    temp.folder("client");
    assert_eq!((game(root), client_plan::offer(root).is_some()), (Game::None, true));
    temp.file(GAME, "");
    assert_eq!(brief(), (json!({"place": "here"}), (Condition::Ok, vec!["client.ok"]), false));
    assert!(!game(root).is_link());

    fs::remove_dir_all(root.join("client")).unwrap();
    let theirs = game_of_the_player();
    make_link(&root.join("client"), theirs.path());
    let path = theirs.path().to_str().unwrap().to_string();
    assert_eq!(game(root), Game::Own { path: path.clone() });
    assert_eq!(brief(), (json!({"place": "own", "path": path}), (Condition::Ok, vec!["client.own"]), false));
    temp.file("hosts", "");
    assert_eq!(client_part(&inspector.inspect()), (Condition::Attention, vec!["client.own", "client.noHosts"]));
    temp.file("hosts", LINE);

    // The disk is not connected; and there is no game in the folder any more. Nothing is offered to be downloaded over a link.
    fs::remove_file(theirs.path().join(r"system\l2.exe")).unwrap();
    let lost = || (json!({"place": "lost", "path": path}), (Condition::Missing, vec!["client.lost"]), false);
    assert_eq!(brief(), lost());
    drop(theirs);
    assert_eq!(brief(), lost());
    assert!(game(root).is_link());
}

/// What the page offers for it: its own card where step 37 is, the wizard where it is not.
#[test]
fn who_brings_the_game() {
    let (temp, _, inspector) = without_the_game();
    let fix = |state: ProjectState| state.components.iter().find(|one| one.id == "client").unwrap().fix;
    assert_eq!(fix(inspector.inspect()), Fix::Client);
    assert_eq!(serde_json::to_value(Fix::Client).unwrap(), json!({"kind": "client"}));
    fs::remove_file(temp.path().join(STEP_CLIENT.file)).unwrap();
    let state = inspector.inspect();
    assert_eq!(state.client.as_ref().unwrap().locked, Some(ClientLock::NoStep));
    assert_eq!(state.setup.as_ref().unwrap().install.client, None);
    assert_eq!(fix(state), Fix::Wizard { step: "client" });
}

#[test]
fn what_was_put_into_the_game() {
    let log = "x\r\nFix 22: done\r\n  Fix 13: already\r\nFix 26: skipped\r\nNOTE: Russian letters was not put (step 26): Fix 22: done\r\n";
    let fix = |id, put| GameFix { id, put };
    assert_eq!(fixes(log), [fix(FixId::Temple, true), fix(FixId::Board, true), fix(FixId::Chat, false)]);
    assert_eq!(fixes("Fix 22: perhaps\r\nFix 99: done\r\nSETUP 37 FINISHED"), []);
    assert_eq!(serde_json::to_value(fixes(log)).unwrap()[0], json!({"id": "temple", "put": true}));
}

/// The folder is asked for by the core itself, and nothing but step 37 touches it.
#[test]
fn the_folder_of_the_player() {
    let (temp, windows, inspector) = without_the_game();
    step_37_works(&windows);
    // He has changed his mind.
    windows.picks(|| None);
    let state = inspector.use_own_client().unwrap();
    assert_eq!((refused(&state), windows.steps.lock().unwrap().len()), (None, 0));

    let theirs = game_of_the_player();
    let path = theirs.path().to_path_buf();
    windows.picks(move || Some(path.clone()));
    windows.now(Scene::Works);
    assert_eq!(brief(&inspector.inspect()), (World::Running, None));
    let (no, state) = takes_a_folder(&inspector);
    assert_eq!((no, brief(&state)), (None, (World::Running, Some(Action::Play))));
    let words = theirs.path().to_str().unwrap().to_string();
    let step = windows.steps.lock().unwrap().pop().unwrap();
    assert_eq!((step.file, step.args), (STEP_CLIENT.file, vec!["-Own".to_string(), words.clone()]));
    let client = state.client.unwrap();
    assert_eq!(client.game, Game::Own { path: words.clone() });
    let put: Vec<bool> = client.fixes.iter().map(|fix| fix.put).collect();
    assert_eq!((put, client.locked, client.entry, client.failure), (vec![true, true, false], None, Entry::Open, None));
    // The path is in no file of the launcher, and its own logs are of the installation alone.
    assert!(!temp.path().join(r"setup\logs\launcher_job.json").exists());
    assert!(windows.runs.lock().unwrap().is_empty() && windows.raised.lock().unwrap().is_empty());

    assert_eq!((refused(&inspector.forget_client()), settled(&inspector).client.unwrap().game), (None, Game::None));
    assert_eq!(windows.steps.lock().unwrap().pop().unwrap().args, ["-Forget"]);
    assert!(theirs.path().join(r"system\l2.exe").is_file(), "his folder stays");
    // There is nothing to let go of: a game of the project itself is not one of the player.
    assert_eq!(refused(&inspector.forget_client()), Some(FailureKind::Closed));
    temp.file(GAME, "");
    assert_eq!(refused(&inspector.forget_client()), Some(FailureKind::Closed));
    assert!(windows.steps.lock().unwrap().is_empty());
}

/// The step looks at the folder itself, and the page gets its words.
#[test]
fn a_folder_the_step_refuses() {
    let (temp, windows, inspector) = without_the_game();
    let theirs = TempDir::new();
    let path = theirs.path().to_path_buf();
    windows.picks(move || Some(path.clone()));
    const WORDS: &str = "SETUP 37 FAILED: there is no game in the folder D:\\x (system\\l2.exe was not found). Nothing was changed.";
    windows.step_does(|root, _| {
        fs::write(root.join(STEP_CLIENT.log), format!("37_client_get\r\n{WORDS}\r\n")).unwrap();
        Ok(End::Code(1))
    });
    temp.file("hosts", "");
    let (no, state) = takes_a_folder(&inspector);
    let client = state.client.unwrap();
    assert_eq!((no, client.failure), (None, Some(StepFailure { kind: FailureKind::Failed, details: Some(WORDS.into()) })));
    assert_eq!((client.game, windows.raised.lock().unwrap().len()), (Game::None, 0), "nobody is asked for the rights");
    // The page may be loaded anew: the words stay until he does something else about the game.
    let failure = || inspector.inspect().client.unwrap().failure.map(|failure| failure.kind);
    assert_eq!(failure(), Some(FailureKind::Failed));
    inspector.allow_entry();
    assert_eq!(failure(), None);
    // Whatever happens in its thread, it is not at work for good.
    windows.step_does(|_, _| panic!("of a test"));
    assert_eq!(takes_a_folder(&inspector).1.client.unwrap().failure, Some(StepFailure::plain(FailureKind::Failed)));
    windows.goes(|root, run, screen| {
        finishes(root, run, screen);
        makes(root, run);
        Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
    });
    assert_eq!((refused(&inspector.install_client(false)), failure()), (None, None));
    to_the_end(&inspector);
}

/// The step takes minutes. Nobody waits for it: the page sees it at every look, what it could spoil is closed, and all else answers.
#[test]
fn the_folder_and_the_rest_meanwhile() {
    let (temp, windows, inspector) = without_the_game();
    temp.file("hosts", "");
    windows.now(Scene::Works);
    let theirs = game_of_the_player();
    let path = theirs.path().to_path_buf();
    windows.picks(move || Some(path.clone()));
    let gate = Arc::new(AtomicBool::new(false));
    let keeps = gate.clone();
    windows.step_does(move |root, step| {
        let begun = Instant::now();
        // Not for ever: a call that waits for the step must fail and not hang.
        while !keeps.load(Ordering::SeqCst) && begun.elapsed() < Duration::from_secs(10) {
            std::thread::sleep(Duration::from_millis(3));
        }
        let link = root.join("client");
        if step.args[0] == "-Own" { make_link(&link, Path::new(&step.args[1])) } else { fs::remove_dir(link).unwrap() }
        fs::write(root.join(STEP_CLIENT.log), "Fix 22: done\r\nSETUP 37 FINISHED\r\n").unwrap();
        Ok(End::Code(0))
    });
    for (begin, work, word) in [
        ((|inspector| inspector.use_own_client().unwrap()) as fn(&Inspector) -> ProjectState, FolderWork::Taking, "taking"),
        (|inspector| inspector.forget_client(), FolderWork::Returning, "returning"),
    ] {
        gate.store(false, Ordering::SeqCst);
        let steps = windows.steps.lock().unwrap().len();
        let begun = Instant::now();
        let mut states = vec![begin(&inspector)];
        assert_eq!(refused(&states[0]), None);
        // Our own step is no stranger, and its lock is not even touched.
        let line = format!("powershell -NoProfile -File \"{}\"", temp.path().join(STEP_CLIENT.file).display());
        *windows.powershells.lock().unwrap() = Some(vec![line]);
        states.push(inspector.inspect());
        // Another folder, or the same back: only after this one.
        for again in [inspector.use_own_client().unwrap(), inspector.forget_client()] {
            assert_eq!(refused(&again), Some(FailureKind::Closed));
            states.push(again);
        }
        for closed in [inspector.install_client(false), inspector.install_server(true, true, true, false, None), inspector.repair_server(Work::Access), inspector.update_project(true, None).unwrap()] {
            assert_eq!(refused(&closed), Some(FailureKind::Busy));
            states.push(closed);
        }
        states.push(inspector.cancel_world_stop());
        states.push(inspector.answer_stuck(false));
        for state in &states {
            let (client, setup) = (state.client.as_ref().unwrap(), state.setup.as_ref().unwrap());
            assert_eq!((client.work, client.locked, client.fixes.len()), (Some(work), Some(ClientLock::Loading), 0));
            assert_eq!((setup.closed, setup.job.is_none()), (Some(Closed::OwnFolder), true));
            assert_eq!((brief(state), client_part(state).0), ((World::Running, None), Condition::Installing), "no game yet");

        }
        assert_eq!(serde_json::to_value(work).unwrap(), word);
        assert!(inspector.world_lives());
        windows.now(Scene::Nothing);
        assert!(inspector.world_lives(), "the window asks before it closes, though the world sleeps");
        windows.now(Scene::Works);
        assert!(begun.elapsed() < Duration::from_secs(9), "somebody has waited for the step");
        assert_eq!(windows.steps.lock().unwrap().len(), steps + 1);
        *windows.powershells.lock().unwrap() = Some(vec![]);
        gate.store(true, Ordering::SeqCst);
        let state = settled(&inspector);

        assert_ne!(state.setup.unwrap().closed, Some(Closed::OwnFolder));
        assert_eq!(state.client.unwrap().locked, None);
    }
    assert_eq!(serde_json::to_value(Closed::OwnFolder).unwrap(), "ownFolder");
}

/// A second press opens no second window, and the page looks on while the first one is open.
#[test]
fn one_window_for_the_folder() {
    let (_temp, windows, inspector) = without_the_game();
    let (gate, opened) = (Arc::new(AtomicBool::new(false)), Arc::new(AtomicBool::new(false)));
    let (keeps, tells) = (gate.clone(), opened.clone());
    windows.picks(move || {
        assert!(!tells.swap(true, Ordering::SeqCst), "the second window");
        // Not for ever: a second press that waits for this window would hang here instead of failing.
        let begun = Instant::now();
        while !keeps.load(Ordering::SeqCst) && begun.elapsed() < Duration::from_secs(5) {
            std::thread::sleep(Duration::from_millis(3));
        }
        None
    });
    std::thread::scope(|scope| {
        let first = scope.spawn(|| inspector.use_own_client().unwrap());
        while !opened.load(Ordering::SeqCst) {
            std::thread::sleep(Duration::from_millis(3));
        }
        let begun = Instant::now();
        let second = refused(&inspector.use_own_client().unwrap());
        assert_eq!((second, begun.elapsed() < Duration::from_secs(4)), (None, true));
        assert_eq!(brief(&inspector.inspect()), (World::Playable, Some(Action::Wake)));
        gate.store(true, Ordering::SeqCst);
        first.join().unwrap();
    });
}

/// The files of an open game are held, and Windows tells the path of its program through the link or without it.
#[test]
fn the_game_is_open() {
    let (temp, windows, inspector) = without_the_game();
    let theirs = game_of_the_player();
    let real = theirs.path().to_path_buf();
    let link = temp.path().join("client");
    let lock = || inspector.inspect().client.unwrap().locked;

    // The one he shows: with the folder itself, with `system` inside of it, and by a link of his own.
    let of_his = temp.folder("other").join("link");
    make_link(&of_his, &real);
    for (picked, program) in [
        (real.clone(), Some(real.join(r"system\l2.exe"))),
        (real.join("system"), Some(real.join(r"SYSTEM\L2.EXE"))),
        (of_his.clone(), Some(real.join(r"system\l2.exe"))),
        (real.clone(), None),
    ] {
        windows.picks(move || Some(picked.clone()));
        game_is_open(&windows, program.clone());
        // It is no game of this project yet; one whose path is closed to us may be anything.
        assert_eq!(lock(), program.is_none().then_some(ClientLock::GameOpen));
        assert_eq!(refused(&inspector.use_own_client().unwrap()), Some(FailureKind::GameOpen), "{program:?}");
    }
    assert!(windows.steps.lock().unwrap().is_empty());

    make_link(&link, &real);
    for program in [link.join(r"system\l2.exe"), real.join(r"system\l2.exe")] {
        game_is_open(&windows, Some(program.clone()));
        assert_eq!(lock(), Some(ClientLock::GameOpen), "{program:?}");
        assert_eq!(refused(&inspector.forget_client()), Some(FailureKind::GameOpen));
        assert_eq!(refused(&inspector.use_own_client().unwrap()), Some(FailureKind::GameOpen));
    }
    assert!(windows.steps.lock().unwrap().is_empty());
    // The game of another project; and a neighbour whose name only begins so.
    for other in [r"D:\Other\system\l2.exe".into(), PathBuf::from(format!(r"{}2\system\l2.exe", real.display()))] {
        game_is_open(&windows, Some(other));
        assert_eq!(lock(), None);
    }
    assert!(folders(temp.path()).contains(&real) && folders(temp.path()).contains(&link));
}

#[test]
fn the_folder_he_has_shown() {
    let theirs = game_of_the_player();
    let real = theirs.path().to_path_buf();
    assert_eq!(shown(&real), [real.clone(), real.clone()]);
    assert_eq!(shown(&real.join("System")), [real.clone(), real.clone()]);
    // One that is not there any more: the step says so.
    assert_eq!(shown(Path::new(r"Q:\No\Game")), [PathBuf::from(r"Q:\No\Game")]);
    let step = client_plan::own_step(&real).unwrap();
    assert_eq!((step.file, step.args[0].as_str(), step.args.len()), (STEP_CLIENT.file, "-Own", 2));
}

/// Three fixes that use up the limits the step gives them must not stop it in the middle of the files.
#[test]
fn the_folder_has_more_time_than_its_fixes() {
    let text = include_str!(r"..\..\..\..\..\setup\37_client_get.ps1");
    let one = text.lines().find_map(|line| line.strip_prefix("$FixLimitSec = ")).unwrap();
    let one: u32 = one.split_whitespace().next().unwrap().parse().unwrap();
    let fixes = Duration::from_secs(1) * one * u32::try_from(client_plan::FIXES.len()).unwrap();
    for step in [client_plan::own_step(Path::new(r"C:\Game")).unwrap(), client_plan::forget_step()] {
        assert!(step.limit >= fixes * 2, "{:?} for {fixes:?}", step.limit);
    }
}

/// What closes the folder of the player besides an open game.
#[test]
fn when_the_folder_is_closed() {
    let (temp, windows, inspector) = without_the_game();
    windows.picks(|| panic!("nobody is asked for a folder"));
    let update = super::step_lock_tests::hold(&temp.file(super::step_lock_tests::UPDATE, ""));
    let state = inspector.use_own_client().unwrap();
    assert_eq!((state.client.as_ref().unwrap().locked, refused(&state)), (Some(ClientLock::Updating), Some(FailureKind::Closed)));
    drop(update);
    fs::remove_file(temp.path().join(STEP_CLIENT.file)).unwrap();
    let state = inspector.use_own_client().unwrap();
    assert_eq!((state.client.as_ref().unwrap().locked, refused(&state)), (Some(ClientLock::NoStep), Some(FailureKind::Closed)));
    assert!(windows.steps.lock().unwrap().is_empty());
}

/// The way in: only the answers of Windows are of a test, and the line itself decides.
#[test]
fn the_way_into_the_server() {
    let (temp, windows, inspector) = without_the_game();
    assert_eq!(answered(&inspector), Entry::Open);
    // It is there: nobody is asked.
    inspector.allow_entry();
    assert!(windows.raised.lock().unwrap().is_empty());
    temp.file("hosts", "");
    assert_eq!(answered(&inspector), Entry::Closed);

    let ask = || {
        inspector.allow_entry();
        answered(&inspector)
    };
    // "No" - and it is no failure of anything.
    assert!(is_refusal(&no_rights()) && !is_refusal(&io::Error::from_raw_os_error(5)));
    assert_eq!(ask(), Entry::Refused);
    assert_eq!(inspector.inspect().step_failure, None);
    let step = windows.raised.lock().unwrap().pop().unwrap();
    assert_eq!((step.file, step.args.len(), step.limit), (ENTRY_STEP, 0, Duration::from_secs(120)));

    let failed = |kind, details: &str| Entry::Failed { failure: StepFailure { kind, details: Some(details.into()) } };
    windows.administrator_does(|root, _| {
        let words = "x\r\nSETUP 03 FAILED: an antivirus keeps the file\r\nTry it by hand.\r\n";
        fs::write(root.join(ENTRY_LOG), words).unwrap();
        Ok(End::Code(1))
    });
    assert_eq!(ask(), failed(FailureKind::Failed, "SETUP 03 FAILED: an antivirus keeps the file"));
    // The same log is not of the next time.
    std::thread::sleep(Duration::from_millis(20));
    windows.administrator_does(|_, _| Ok(End::Code(7)));
    assert_eq!(ask(), failed(FailureKind::Failed, "exit code 7"));
    // It says that it is done, and the line is not there.
    windows.administrator_does(|_, _| Ok(End::Code(0)));
    assert_eq!(ask(), failed(FailureKind::Failed, "exit code 0"));
    windows.administrator_does(|_, _| Err(io::Error::from_raw_os_error(5)));
    assert!(matches!(ask(), Entry::Failed { failure } if failure.kind == FailureKind::NotStarted));
    windows.administrator_does(|_, _| panic!("of a test"));
    assert_eq!(ask(), Entry::Failed { failure: StepFailure::plain(FailureKind::Failed) });

    // Whatever the code: the line is there.
    windows.administrator_does(|root, _| {
        fs::write(root.join("hosts"), LINE).unwrap();
        Ok(End::Code(1))
    });
    assert_eq!(ask(), Entry::Open);
    // Somebody has taken it away again: that is no old refusal.
    temp.file("hosts", "");
    assert_eq!(answered(&inspector), Entry::Closed);

    windows.raised.lock().unwrap().clear();
    fs::remove_file(temp.path().join(ENTRY_STEP)).unwrap();
    assert_eq!(ask(), failed(FailureKind::NoStep, ENTRY_STEP));
    assert!(windows.raised.lock().unwrap().is_empty());
}

/// The step took longer than its usual time and still works: two of them would write the same file at once.
#[test]
fn a_step_that_is_late_is_waited_for() {
    let (temp, windows, inspector) = without_the_game();
    temp.file("hosts", "");
    windows.late.store(true, Ordering::SeqCst);
    let gate = Arc::new(AtomicBool::new(false));
    let keeps = gate.clone();
    windows.administrator_does(move |_, _| {
        while !keeps.load(Ordering::SeqCst) {
            std::thread::sleep(Duration::from_millis(3));
        }
        Ok(End::Code(1))
    });
    let entry = || inspector.inspect().client.unwrap().entry;
    inspector.allow_entry();
    let started = Instant::now();
    while entry() == Entry::Asking {
        assert!(started.elapsed() < ENOUGH, "it is not late");
        std::thread::sleep(Duration::from_millis(3));
    }
    assert_eq!(inspector.allow_entry().client.unwrap().entry, Entry::Slow);
    assert_eq!((entry(), windows.raised.lock().unwrap().len()), (Entry::Slow, 1), "no second one");
    // The line is there already, and the step has yet to say so.
    temp.file("hosts", LINE);
    assert_eq!(entry(), Entry::Open);
    temp.file("hosts", "");
    // It ends as any other, and the next one begins from the beginning.
    gate.store(true, Ordering::SeqCst);
    let started = Instant::now();
    while entry() == Entry::Slow {
        assert!(started.elapsed() < ENOUGH, "it does not end");
        std::thread::sleep(Duration::from_millis(3));
    }
    assert!(matches!(entry(), Entry::Failed { failure } if failure.kind == FailureKind::Failed));
    windows.late.store(false, Ordering::SeqCst);
    gate.store(false, Ordering::SeqCst);
    assert_eq!(inspector.allow_entry().client.unwrap().entry, Entry::Asking);
    assert_eq!(windows.raised.lock().unwrap().len(), 2);
    gate.store(true, Ordering::SeqCst);
}

#[test]
fn the_entry_as_the_page_sees_it() {
    let words = |entry: Entry| serde_json::to_value(entry).unwrap();
    let kinds = ["open", "closed", "asking", "slow", "refused"].map(|kind| json!({"kind": kind}));
    assert_eq!([Entry::Open, Entry::Closed, Entry::Asking, Entry::Slow, Entry::Refused].map(words), kinds);
    let failure = StepFailure::plain(FailureKind::TimedOut);
    assert_eq!(words(Entry::Failed { failure }), json!({"kind": "failed", "failure": {"kind": "timedOut", "details": null}}));
}

/// The player is asked while he is here: with the first step of the work, and the work does not wait for his answer.
#[test]
fn the_question_goes_with_the_work() {
    let (temp, windows, inspector) = without_the_game();
    temp.file("hosts", "");
    let gate = Arc::new(AtomicBool::new(false));
    let keeps = gate.clone();
    windows.administrator_does(move |_, _| {
        while !keeps.load(Ordering::SeqCst) {
            std::thread::sleep(Duration::from_millis(3));
        }
        Err(no_rights())
    });
    windows.goes(|root, run, screen| {
        finishes(root, run, screen);
        makes(root, run);
        Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
    });
    let state = inspector.install_client(false);
    assert_eq!((refused(&state), state.client.unwrap().entry), (None, Entry::Asking));
    to_the_end(&inspector);
    // The second question is not asked while the first one is open.
    inspector.allow_entry();
    let state = inspector.inspect();
    assert_eq!((windows.raised.lock().unwrap().len(), state.client.as_ref().unwrap().entry.clone()), (1, Entry::Asking));
    assert_eq!(client_part(&state), (Condition::Attention, vec!["client.noHosts"]));
    gate.store(true, Ordering::SeqCst);
    assert_eq!(answered(&inspector), Entry::Refused);
    // "Play" stays closed until he allows it, and nothing else does.
    windows.now(Scene::Works);
    assert_eq!(brief(&inspector.inspect()), (World::Running, None));
    windows.administrator_does(|root, _| {
        fs::write(root.join("hosts"), LINE).unwrap();
        Ok(End::Code(0))
    });
    inspector.allow_entry();
    assert_eq!(answered(&inspector), Entry::Open);
    assert_eq!(brief(&inspector.inspect()), (World::Running, Some(Action::Play)));
}

/// Who did not tick the game is not asked by Windows about it: neither by the server nor by the model.
#[test]
fn no_question_without_the_game() {
    for model in [false, true] {
        let (temp, windows, inspector) = without_the_game();
        temp.file("hosts", "");
        // The bots are to be built again: the server has something to do.
        temp.file(r"src\new.java", "");
        windows.goes(|root, run, screen| {
            finishes(root, run, screen);
            makes(root, run);
            Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
        });
        let state = if model { inspector.install_llm(false, false) } else { inspector.install_server(false, true, false, false, None) };
        assert_eq!((refused(&state), state.client.unwrap().entry), (None, Entry::Closed));
        to_the_end(&inspector);
        assert!(windows.raised.lock().unwrap().is_empty(), "{model}");
    }
}

/// The same after the folder of the player was taken.
#[test]
fn the_question_after_the_folder() {
    let (temp, windows, inspector) = without_the_game();
    temp.file("hosts", "");
    step_37_works(&windows);
    let theirs = game_of_the_player();
    let path = theirs.path().to_path_buf();
    windows.picks(move || Some(path.clone()));
    assert_eq!(takes_a_folder(&inspector).0, None);
    assert_eq!((answered(&inspector), windows.raised.lock().unwrap().len()), (Entry::Refused, 1));
    // To let it go no way into the server is needed.
    assert_eq!(refused(&inspector.forget_client()), None);
    settled(&inspector);
    assert_eq!(windows.raised.lock().unwrap().len(), 1);
}
