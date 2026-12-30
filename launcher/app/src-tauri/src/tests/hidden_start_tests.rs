// The start of the world without windows: what is started and in what order, on a stand-in for Windows; what the launcher repeats of the
// start files of the project, by their texts; and one real hidden start - of a harmless file of the test itself.

use std::fs;
use std::io;
use std::sync::atomic::Ordering;
use std::sync::mpsc;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use super::local_db_tests::make_database;
use super::start_tests::{brief, inspector, project, FakeWindows, Scene};
use super::TempDir;

use crate::folder_processes::{self, sort};
use crate::hidden_start::{
    StartTrouble, TroubleKind, BETWEEN_SERVERS, CHAT_FILE, CHAT_MODEL, ENGINE, GAME_FILE, LOGIN_FILE, MEMORY_FILE, MEMORY_MODEL,
    MEMORY_SWITCH,
};
use crate::hidden_step::End;
use crate::llm_switch::OFF_FILE;
use crate::outside::{Outside, Windows};
use crate::project::Inspector;
use crate::running::{CHAT_MODEL_PORT, MEMORY_MODEL_PORT};
use crate::verdict::{Action, World};

/// Longer than any start on a stand-in.
const SOON: Duration = Duration::from_secs(20);
const DATABASE_STEP: &str = r"setup\32_local_db_run.ps1 -Start";
const PAUSE: &str = "5 s";

/// A folder with both models, all of them switched on.
fn with_models() -> TempDir {
    let temp = project();
    for file in [ENGINE, CHAT_MODEL, MEMORY_MODEL, MEMORY_SWITCH, CHAT_FILE, MEMORY_FILE] {
        temp.file(file, "");
    }
    temp
}

fn wake(inspector: &Inspector) {
    inspector.wake_world(true, false).unwrap();
    assert!(inspector.finish_the_start(SOON));
}

fn parts_of(temp: &TempDir, windows: &Arc<FakeWindows>) -> Vec<String> {
    wake(&inspector(temp, windows));
    assert_eq!(windows.starts(), (0, 0), "the start file with its windows is not touched");
    windows.parts()
}

#[test]
fn the_parts_go_in_the_order_of_the_start_file() {
    let temp = with_models();
    let windows = FakeWindows::new(Scene::Nothing);
    assert_eq!(parts_of(&temp, &windows), [CHAT_FILE, MEMORY_FILE, LOGIN_FILE, PAUSE, GAME_FILE]);
    // With a database of the folder it is the first one.
    make_database(&temp);
    let windows = FakeWindows::new(Scene::Nothing);
    assert_eq!(parts_of(&temp, &windows), [DATABASE_STEP, CHAT_FILE, MEMORY_FILE, LOGIN_FILE, PAUSE, GAME_FILE]);
}

#[test]
fn the_models_start_as_their_own_start_file_would_start_them() {
    const SERVERS: [&str; 3] = [LOGIN_FILE, PAUSE, GAME_FILE];
    let with = |models: &[&'static str]| [models, &SERVERS].concat();
    let parts = |temp: &TempDir, scene| parts_of(temp, &FakeWindows::new(scene));

    let temp = with_models();
    temp.file(OFF_FILE, "");
    assert_eq!(parts(&temp, Scene::Nothing), SERVERS, "switched off");

    let temp = with_models();
    fs::remove_file(temp.path().join(ENGINE)).unwrap();
    assert_eq!(parts(&temp, Scene::Nothing), SERVERS, "no program of the models");

    let temp = with_models();
    assert_eq!(parts(&temp, Scene::ModelsAlone), SERVERS, "both ports are taken");
    // Only the first port is asked by the start file of the world, and it speaks for both models.
    let windows = FakeWindows::new(Scene::Nothing);
    windows.also_tells(|seen| seen.listeners_v4.get_or_insert_default().push((CHAT_MODEL_PORT, 5)));
    assert_eq!(parts_of(&temp, &windows), SERVERS, "the port of the first model is taken");
    let windows = FakeWindows::new(Scene::Nothing);
    windows.also_tells(|seen| seen.listeners_v4.get_or_insert_default().push((MEMORY_MODEL_PORT, 6)));
    assert_eq!(parts_of(&temp, &windows), with(&[CHAT_FILE]), "the port of the second model is taken");

    for (gone, models) in [(MEMORY_SWITCH, [CHAT_FILE]), (MEMORY_MODEL, [CHAT_FILE]), (CHAT_MODEL, [MEMORY_FILE])] {
        let temp = with_models();
        fs::remove_file(temp.path().join(gone)).unwrap();
        assert_eq!(parts(&temp, Scene::Nothing), with(&models), "without {gone}");
    }
}

#[test]
fn a_database_that_does_not_start_stops_the_start() {
    type Stub = fn() -> io::Result<End>;
    let ends: [Stub; 3] = [|| Ok(End::Code(1)), || Ok(End::TimedOut), || Err(io::Error::from_raw_os_error(2))];
    for end in ends {
        let temp = with_models();
        make_database(&temp);
        let windows = FakeWindows::new(Scene::Nothing);
        windows.step_does(move |_, _| end());
        let inspector = inspector(&temp, &windows);
        wake(&inspector);
        assert_eq!(windows.parts(), [DATABASE_STEP]);
        // Known at once, without the minute a game server has to come.
        let state = inspector.inspect();
        assert_eq!(state.start_trouble, Some(StartTrouble { kind: TroubleKind::Database, file: None }));
        assert_eq!((state.verdict.wake_failed, state.verdict.action), (true, Some(Action::Wake)));
        assert!(!inspector.world_lives());
        let told = serde_json::to_value(&state).unwrap();
        assert_eq!(told["startTrouble"], serde_json::json!({ "kind": "database", "file": null }));
        // The next start forgets it.
        windows.step_does(|_, _| Ok(End::Code(0)));
        wake(&inspector);
        let state = inspector.inspect();
        assert_eq!((brief(&state), state.start_trouble), ((World::Starting, None), None));
    }
}

#[test]
fn a_model_that_does_not_start_stops_nothing() {
    for refused in [&[CHAT_FILE][..], &[MEMORY_FILE], &[CHAT_FILE, MEMORY_FILE]] {
        let temp = with_models();
        let windows = FakeWindows::new(Scene::Nothing);
        windows.hidden_does(move |_, file| match refused.contains(&file) {
            true => Err(io::Error::from_raw_os_error(5)),
            false => Ok(()),
        });
        let inspector = inspector(&temp, &windows);
        wake(&inspector);
        assert_eq!(windows.parts(), [CHAT_FILE, MEMORY_FILE, LOGIN_FILE, PAUSE, GAME_FILE], "without {refused:?}");
        let state = inspector.inspect();
        assert_eq!((brief(&state), state.start_trouble), ((World::Starting, None), None));
        assert!(!state.verdict.wake_failed);
    }
}

#[test]
fn a_server_file_that_does_not_start_stops_the_start() {
    let order = [CHAT_FILE, MEMORY_FILE, LOGIN_FILE, PAUSE, GAME_FILE];
    for refused in [LOGIN_FILE, GAME_FILE] {
        let temp = with_models();
        let windows = FakeWindows::new(Scene::Nothing);
        windows.hidden_does(move |_, file| match file == refused {
            true => Err(io::Error::from_raw_os_error(5)),
            false => Ok(()),
        });
        let inspector = inspector(&temp, &windows);
        wake(&inspector);
        let until = order.iter().position(|part| *part == refused).unwrap();
        assert_eq!(windows.parts(), order[..=until]);
        let state = inspector.inspect();
        assert_eq!(state.start_trouble, Some(StartTrouble { kind: TroubleKind::File, file: Some(refused.to_string()) }));
        assert!(state.verdict.wake_failed);
        let told = serde_json::to_value(&state).unwrap();
        assert_eq!(told["startTrouble"], serde_json::json!({ "kind": "file", "file": refused }));
        // A world that works, whoever has started it, is no trouble; and an old one does not come back with its sleep.
        windows.now(Scene::Works);
        assert_eq!(inspector.inspect().start_trouble, None);
        windows.now(Scene::Nothing);
        assert_eq!(inspector.inspect().start_trouble, None);
    }
}

#[test]
fn with_windows_the_start_file_does_everything() {
    let temp = with_models();
    make_database(&temp);
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    assert_eq!(brief(&inspector.wake_world(true, true).unwrap()), (World::Starting, None));
    assert_eq!((windows.starts(), windows.parts()), ((1, 0), Vec::new()));
    // The start file is refused: as before, an error of the command and no trouble of the hidden start.
    let windows = FakeWindows::new(Scene::Nothing);
    windows.refuse.store(true, Ordering::SeqCst);
    let inspector = super::start_tests::inspector(&temp, &windows);
    assert!(inspector.wake_world(true, true).is_err());
    assert_eq!((inspector.inspect().start_trouble, windows.parts()), (None, Vec::new()));
}

#[test]
fn a_second_press_in_the_middle_starts_nothing() {
    let temp = with_models();
    let windows = FakeWindows::new(Scene::Nothing);
    let (go_on, wait) = mpsc::channel::<()>();
    let wait = Mutex::new(wait);
    windows.pause_does(move |time| {
        assert_eq!(time, BETWEEN_SERVERS);
        let _ = wait.lock().unwrap().recv_timeout(SOON);
    });
    let inspector = inspector(&temp, &windows);
    // The answer does not wait for the parts.
    assert_eq!(brief(&inspector.wake_world(true, false).unwrap()), (World::Starting, None));
    for show_windows in [false, true] {
        assert_eq!(brief(&inspector.wake_world(true, show_windows).unwrap()), (World::Starting, None));
    }
    assert!(inspector.world_lives());
    assert!(!inspector.finish_the_start(Duration::from_millis(1)));
    go_on.send(()).unwrap();
    assert!(inspector.finish_the_start(SOON));
    assert_eq!(windows.parts(), [CHAT_FILE, MEMORY_FILE, LOGIN_FILE, PAUSE, GAME_FILE]);
    assert_eq!(windows.starts(), (0, 0));
    // Nothing goes: nothing to wait for.
    assert!(inspector.finish_the_start(Duration::ZERO));
}

// ------------------------------------------------------------------------------------------------- what the launcher repeats

const TEMPLATE: &str = include_str!("../../../../../setup/02_database.ps1");
const MODELS: &str = include_str!("../../../../../llm/start_llm.bat");

/// Each of them is in the text after the one before it.
fn go_in_order(name: &str, text: &str, words: &[&str]) {
    let mut from = 0;
    for word in words {
        let found = text[from..].find(word);
        let at = found.unwrap_or_else(|| {
            panic!(
                "{name}: \"{word}\" is not at its place any more. The launcher repeats this file when it starts the world without \
                 windows: bring src\\hidden_start.rs to the new text, then this test."
            )
        });
        from += at + word.len();
    }
}

#[test]
fn the_start_files_are_as_the_launcher_repeats_them() {
    // Comments speak of the same files. In step 02 every line of the start file is a string of its own.
    let code = |text: &str| {
        let is_comment = |line: &&str| line.trim_start().trim_start_matches('\'').starts_with("rem ");
        text.lines().filter(|line| !is_comment(line)).collect::<Vec<_>>().join("\n")
    };
    let template = TEMPLATE.split_once("$all = (@(").expect("setup\\02_database.ps1 writes the start file somewhere else now").1;
    let template = template.split_once("-join").expect("the end of the start file in setup\\02_database.ps1").0;
    let template = code(template);
    go_in_order(
        r"setup\02_database.ps1, the text of the start file of the world",
        &template,
        &[
            r#"":2106 ""#,
            r#"":7777 ""#,
            r#"if exist "%~dp0database\local_db.json" ("#,
            r#""%~dp0setup\32_local_db_run.ps1" -Start"#,
            "if errorlevel 1 (",
            "exit /b 1",
            r#"":8080 ""#,
            "if errorlevel 1 (",
            r#"start "L2 LLM launcher" "%~dp0llm\start_llm.bat""#,
            r#"start "" "%~dp0run\login.bat""#,
            "timeout /t 5 ",
            r#"start "" "%~dp0run\game.bat""#,
        ],
    );
    // Nothing else is started by it.
    assert_eq!(
        (template.matches("start \"").count(), template.matches("powershell").count()),
        (3, 1),
        "the start file of the world starts something new: src\\hidden_start.rs has to start it too"
    );
    let models = code(MODELS);
    go_in_order(
        r"llm\start_llm.bat",
        &models,
        &[
            r#"if exist "%~dp0off.txt" ("#,
            r#"if not exist "%~dp0bin\llama-server.exe" goto absent"#,
            r#"if exist "%~dp0models\Qwen3-4B-Q4_K_M.gguf" set HAS4=1"#,
            r#"if exist "%~dp0use_8b.txt" if exist "%~dp0models\Qwen3-8B-Q4_K_M.gguf" set HAS8=1"#,
            r#"":8080 ""#,
            r#"start "L2 LLM chat 4B (GPU :8080)" "%~dp0run_4b.bat""#,
            r#"":8081 ""#,
            r#"start "L2 LLM background 8B (CPU :8081)" "%~dp0run_8b.bat""#,
        ],
    );
    assert_eq!(
        models.matches("start \"").count(),
        2,
        "llm\\start_llm.bat starts something new: src\\hidden_start.rs has to start it too"
    );
    // The launcher says the same names.
    let in_models = |file: &str| models.contains(&format!("%~dp0{}\"", file.strip_prefix(r"llm\").unwrap()));
    for file in [OFF_FILE, ENGINE, CHAT_MODEL, MEMORY_MODEL, MEMORY_SWITCH, CHAT_FILE, MEMORY_FILE] {
        assert!(in_models(file), "{file} is not in llm\\start_llm.bat: src\\hidden_start.rs looks for another file");
    }
    for file in [LOGIN_FILE, GAME_FILE, crate::local_db::start_step().file] {
        assert!(template.contains(&format!("%~dp0{file}\"")), "{file} is not in the start file of the world: see src\\hidden_start.rs");
    }
    assert_eq!((CHAT_MODEL_PORT, MEMORY_MODEL_PORT, BETWEEN_SERVERS.as_secs()), (8080, 8081, 5));
}

// ------------------------------------------------------------------------------------------------------------ a real start

fn comes(what: &str, there: impl Fn() -> bool) {
    let begun = Instant::now();
    while !there() {
        assert!(begun.elapsed() < Duration::from_secs(60), "{what}");
        std::thread::sleep(Duration::from_millis(50));
    }
}

#[test]
fn a_real_file_starts_hidden_and_ends_by_itself() {
    let temp = TempDir::named("My Game (1) ");
    let root = temp.path();
    // "ping" is the time to be found in the list of processes; "pause" must not wait for a key nobody can press.
    let text = "@echo off\r\ncd>\"%~dp0started.txt\"\r\nping -n 4 127.0.0.1 >nul\r\npause\r\necho end>\"%~dp0ended.txt\"\r\n";
    temp.file(LOGIN_FILE, text);
    Windows.start_hidden(root, LOGIN_FILE).unwrap();
    comes("the file was not started", || root.join(r"run\started.txt").is_file());
    let consoles = || sort(root, &folder_processes::list().unwrap()).rest;
    // It is known for one of the consoles of this folder: the sleep of the world finds it.
    let own = consoles();
    assert_eq!(own.iter().map(|one| one.name.to_lowercase()).collect::<Vec<_>>(), ["cmd.exe"]);
    assert!(own[0].line.as_ref().unwrap().contains("/c \"\""), "{:?}", own[0].line);
    comes("\"pause\" waits for a key", || root.join(r"run\ended.txt").is_file());
    comes("the console did not close", || consoles().is_empty());
    let folder = fs::read_to_string(root.join(r"run\started.txt")).unwrap();
    assert!(folder.trim_end().ends_with(root.file_name().unwrap().to_str().unwrap()), "started in {folder}");
}

#[test]
fn a_file_that_is_not_there_is_an_error() {
    let temp = TempDir::named("My Game (1) ");
    // cmd itself would start and say it to nobody.
    assert_eq!(Windows.start_hidden(temp.path(), GAME_FILE).unwrap_err().kind(), io::ErrorKind::NotFound);
}
