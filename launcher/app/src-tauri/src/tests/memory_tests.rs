// How much the world needs, and the question before the start.

use std::sync::atomic::Ordering;
use std::sync::Arc;

use super::start_tests::{brief, inspector, project, FakeWindows, Scene};
use super::state_tests::{BIG_MODEL_FILE, BIG_SWITCH, NEW_START_LLM, OLD_START_LLM, START_LLM};
use super::step_lock_tests::{hold, UPDATE};
use super::TempDir;
use crate::memory::{compare, heaviest, need, Limit, Parts, Program, GB};
use crate::verdict::{Action, World};
use crate::win_memory::{self, Memory};

/// The real size of Qwen3-8B-Q4_K_M.gguf.
pub const BIG_MODEL: u64 = 5_027_783_488;
/// The whole world without the limit of its server.
pub const ALL: Parts = Parts { limit: Limit::Unknown, memory_model: Some(BIG_MODEL), chat_model: true, game: true };
const TENTH: u64 = GB / 10;

fn limit(gb: u64) -> Limit {
    Limit::Set { bytes: gb * GB }
}

#[test]
fn the_table() {
    let near = |parts: Parts, expected: f64| {
        let real = need(parts, 64 * GB).unwrap() as f64 / GB as f64;
        assert!((real - expected).abs() < 0.05, "{real} is not {expected}");
    };
    near(Parts { limit: limit(4), ..ALL }, 15.0);
    near(Parts { limit: limit(12), ..ALL }, 23.0);
    near(Parts { limit: limit(12), memory_model: None, ..ALL }, 17.5);
    near(Parts { limit: limit(12), chat_model: false, ..ALL }, 20.0);
    near(Parts { limit: limit(4), memory_model: None, chat_model: false, game: false }, 4.5);
    // No -Xmx: Java takes a quarter of the computer, 16 of these 64.
    near(Parts { limit: Limit::Absent, ..ALL }, 27.0);
    // Not read: nothing to say.
    assert_eq!(need(ALL, 64 * GB), None);
}

#[test]
fn short_is_less_than_needed() {
    let parts = Parts { limit: limit(4), memory_model: None, chat_model: false, game: false };
    let at = |free: u64| compare(parts, Memory { total: 16 * GB, free }).unwrap();
    assert!(!at(9 * GB / 2).short);
    assert!(at(9 * GB / 2 - 1).short);
    assert_eq!(compare(ALL, Memory { total: 16 * GB, free: 0 }), None);
}

fn program(pid: u32, parent: u32, name: &str, bytes: u64) -> Program {
    Program { pid, parent, name: name.to_string(), bytes, of_windows: false }
}

#[test]
fn the_heaviest() {
    const LAUNCHER: u32 = 10;
    let list = [
        program(LAUNCHER, 1, "l2sp-launcher.exe", 90 * TENTH),
        // The pages of the launcher: the main process and its child.
        program(11, LAUNCHER, "msedgewebview2.exe", 80 * TENTH),
        program(12, 11, "msedgewebview2.exe", 80 * TENTH),
        // The same program under somebody else.
        program(13, 40, "msedgewebview2.exe", 6 * TENTH),
        // The launcher opened the browser: its child, and still no part of it.
        program(20, LAUNCHER, "chrome.exe", 30 * TENTH),
        program(21, 20, "Chrome.exe", 25 * TENTH),
        program(32, 1, "Blender", 20 * TENTH),
        program(33, 1, "fourth.exe", GB / 2),
        program(41, 1, "llama-server.exe", 55 * TENTH),
        program(42, 1, "mariadbd.exe", 10 * TENTH),
        program(43, 1, "whisper-server.exe", 10 * TENTH),
        Program { of_windows: true, ..program(50, 1, "svchost.exe", 70 * TENTH) },
    ];
    let seen = heaviest(&list, LAUNCHER);
    let seen: Vec<_> = seen.iter().map(|one| (one.name.as_str(), one.bytes / TENTH)).collect();
    assert_eq!(seen, [("chrome", 55), ("Blender", 20), ("msedgewebview2", 6)]);
    // Half a GB is named, a byte less is not.
    let names = |bytes: u64| heaviest(&[program(1, 0, "a.exe", bytes)], LAUNCHER).len();
    assert_eq!((names(GB / 2), names(GB / 2 - 1)), (1, 0));
}

/// This very computer: the numbers make sense, and this test is among the programs.
#[test]
fn what_windows_says() {
    let memory = win_memory::memory().unwrap();
    assert!(memory.total > GB && memory.free > 0 && memory.free < memory.total, "{memory:?}");
    let programs = win_memory::programs().unwrap();
    let test = programs.iter().find(|one| one.pid == std::process::id()).unwrap();
    assert!(!test.of_windows && test.bytes > 0 && test.name.ends_with(".exe"), "{test:?}");
    assert!(programs.iter().filter(|one| one.name.eq_ignore_ascii_case("svchost.exe")).all(|one| one.of_windows));
}

/// A world that needs 4.5 GB for the server, 3 for the model and 2 for the game, and a computer that has `free`.
fn scene(free: u64) -> (TempDir, Arc<FakeWindows>) {
    let temp = project();
    temp.file(r"server\game\java.cfg", "-server -Xmx4g -Xms2g");
    let windows = FakeWindows::new(Scene::Nothing);
    *windows.computer.lock().unwrap() = Some(Memory { total: 16 * GB, free });
    *windows.programs.lock().unwrap() = vec![program(77, 1, "chrome.exe", 6 * GB)];
    (temp, windows)
}

const ENOUGH: u64 = 19 * GB / 2;

#[test]
fn nothing_starts_until_the_player_has_answered() {
    let (temp, windows) = scene(ENOUGH - 1);
    let inspector = inspector(&temp, &windows);
    // A check only tells; the programs are not looked at.
    let state = inspector.inspect();
    let memory = state.memory.unwrap();
    assert_eq!((memory.need, memory.free, memory.total, memory.short), (ENOUGH, ENOUGH - 1, 16 * GB, true));
    assert_eq!((state.memory_question.is_none(), windows.looks.load(Ordering::SeqCst)), (true, 0));
    for _ in 0..3 {
        let state = inspector.wake_world(false, true).unwrap();
        assert_eq!(brief(&state), (World::Ready, Some(Action::Wake)));
        let question = state.memory_question.unwrap();
        assert_eq!((question.memory, question.programs[0].name.as_str()), (memory, "chrome"));
        assert!(!inspector.world_lives());
    }
    assert_eq!(windows.starts(), (0, 0));
    let state = inspector.wake_world(true, true).unwrap();
    assert_eq!((brief(&state), state.memory, state.memory_question.is_none()), ((World::Starting, None), None, true));
    assert_eq!(windows.starts(), (1, 0));
}

#[test]
fn no_question_when_there_is_nothing_to_say() {
    let start = |temp: &TempDir, windows: &Arc<FakeWindows>| {
        let state = inspector(temp, windows).wake_world(false, true).unwrap();
        assert!(state.memory_question.is_none());
        assert_eq!((windows.starts(), windows.looks.load(Ordering::SeqCst)), ((1, 0), 0));
    };
    let (temp, windows) = scene(ENOUGH);
    start(&temp, &windows);
    // Windows did not tell the memory.
    let (temp, windows) = scene(0);
    *windows.computer.lock().unwrap() = None;
    start(&temp, &windows);
    // The setting was not read: no file, no size.
    let (temp, windows) = scene(0);
    std::fs::remove_file(temp.path().join(r"server\game\java.cfg")).unwrap();
    start(&temp, &windows);
    let (temp, windows) = scene(0);
    temp.file(r"server\game\java.cfg", "-Xmxmany");
    start(&temp, &windows);
}

/// "Anyway" is about the memory alone.
#[test]
fn anyway_opens_no_other_lock() {
    for (now, world) in [
        (Scene::Works, World::Running),
        (Scene::GameLoads, World::Starting),
        (Scene::LoginAlone, World::GameStopped),
        (Scene::GamePortTaken, World::Occupied),
        (Scene::Dark, World::Unknown),
    ] {
        let (temp, windows) = scene(0);
        windows.now(now);
        let state = inspector(&temp, &windows).wake_world(true, true).unwrap();
        assert_eq!((state.verdict.world, windows.starts()), (world, (0, 0)));
        assert!(state.memory_question.is_none());
    }
    // A server that comes up between the check and the start.
    let (temp, windows) = scene(0);
    windows.then(Scene::GameLoads);
    inspector(&temp, &windows).wake_world(true, true).unwrap();
    assert_eq!(windows.starts(), (0, 0));
    // An update.
    let (temp, windows) = scene(0);
    let _step = hold(&temp.file(UPDATE, ""));
    assert_eq!(inspector(&temp, &windows).wake_world(true, true).unwrap().verdict.world, World::Updating);
    assert_eq!(windows.starts(), (0, 0));
    // A part that is not installed, with the servers surely down.
    let (temp, windows) = scene(0);
    std::fs::remove_file(temp.path().join(r"setup\logs\09_build_bots.log")).unwrap();
    assert_eq!(inspector(&temp, &windows).wake_world(true, true).unwrap().verdict.world, World::Blocked);
    assert_eq!(windows.starts(), (0, 0));
}

/// The reason that closes the start comes before the question about the memory.
#[test]
fn no_question_about_a_world_that_cannot_start() {
    let (temp, windows) = scene(0);
    windows.now(Scene::Works);
    let state = inspector(&temp, &windows).wake_world(false, true).unwrap();
    assert_eq!((state.verdict.world, state.memory, state.memory_question.is_none()), (World::Running, None, true));
}

#[test]
fn what_runs_already_is_not_counted() {
    let (temp, windows) = scene(0);
    let big = temp.file(r"llm\models\Qwen3-8B-Q4_K_M.gguf", "");
    std::fs::File::options().write(true).open(big).unwrap().set_len(4 * GB).unwrap();
    let need = |scene: Scene| {
        windows.now(scene);
        inspector(&temp, &windows).inspect().memory.unwrap().need
    };
    assert_eq!(need(Scene::Nothing), ENOUGH + 4 * GB + GB * 8 / 10);
    assert_eq!(need(Scene::ModelsAlone), 13 * GB / 2);
}

/// Since 12.12 start_llm.bat starts the 8B model only beside llm\use_8b.txt: without it the world needs no memory for that model.
#[test]
fn the_big_model_counts_only_when_it_starts() {
    let (temp, windows) = scene(0);
    let big = temp.file(BIG_MODEL_FILE, "");
    std::fs::File::options().write(true).open(big).unwrap().set_len(4 * GB).unwrap();
    let with_big = ENOUGH + 4 * GB + GB * 8 / 10;
    let need = || inspector(&temp, &windows).inspect().memory.unwrap().need;
    temp.file(START_LLM, NEW_START_LLM);
    assert_eq!(need(), ENOUGH);
    let switch = temp.file(BIG_SWITCH, "");
    assert_eq!(need(), with_big);
    // What runs already is not counted, as without the switch.
    windows.now(Scene::ModelsAlone);
    assert_eq!(need(), 13 * GB / 2);
    windows.now(Scene::Nothing);
    // An older start_llm.bat has no switch.
    std::fs::remove_file(switch).unwrap();
    temp.file(START_LLM, OLD_START_LLM);
    assert_eq!(need(), with_big);
}
