// The slots of the bot AI model: the file, the log of the model, and the step that changes the file. The step is a stand-in that
// writes what the real one writes.

use std::fs;
use std::io;
use std::path::Path;
use std::sync::Arc;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use super::start_tests::{inspector, project, FakeWindows, Scene};
use super::step_lock_tests::{hold, BUILD, UPDATE};
use super::TempDir;
use crate::hidden_step::{End, FailureKind, Step, StepFailure};
use crate::llm_slots::{
    lock, parse_head, parse_setting, read_setting, shortage, Change, Launch, Lock, Setting, FINISHED, HEAD_LIMIT, VARIANTS,
};

const STEP: &str = r"setup\30_llm_slots.ps1";
const FILE: &str = r"llm\slots_4b.txt";
const LOG: &str = r"setup\logs\30_llm_slots.log";
const MODEL_LOG: &str = r"llm\logs\llm_4b.log";
const ENGINE: &str = r"llm\bin\llama-server.exe";

/// The lines of llm\logs\llm_4b.log as llama-server writes them, with the colours of the terminal.
const START: &str = "\x1b[34m0.33.262.473\x1b[0m \x1b[32mI \x1b[0msrv  llama_server: initializing ...\n";
const LOADED: &str = "\x1b[34m0.36.015.551\x1b[0m \x1b[32mI \x1b[0msrv    load_model: initializing, n_slots = 2, n_ctx_slot = 8192, kv_unified = 'true'\n";
const LOADED_ONE: &str = "\x1b[34m0.36.015.551\x1b[0m \x1b[32mI \x1b[0msrv    load_model: initializing, n_slots = 1, n_ctx_slot = 8192\n";
const ALLOC: &str = "\x1b[34m3.29.867.618\x1b[0m \x1b[35mW srv         alloc:  - making room for prompt cache entry, removing oldest entry (size = 40.349 MiB)\x1b[0m\n";
const CUDA_OOM: &str = "\x1b[34m0.35.100.000\x1b[0m \x1b[31mE \x1b[0mggml_backend_cuda_buffer_type_alloc_buffer: allocating 1024.00 MiB on device 0: cudaMalloc failed: out of memory\n";
const FAILED_ALLOC: &str = "\x1b[34m0.35.100.001\x1b[0m \x1b[31mE \x1b[0mllama_init_from_model: Failed to allocate KV cache\n";

fn slots(slots: u32) -> Setting {
    Setting::Slots { slots }
}

fn own(text: &str) -> Setting {
    Setting::Own { text: text.to_string() }
}

#[test]
fn the_value_in_the_file() {
    for (bytes, setting) in [
        (&b"1"[..], slots(1)),
        (b"2", slots(2)),
        (b"2\r\n", slots(2)),
        (b"1\r\n", slots(1)),
        (b" 2 ", slots(2)),
        (b"\t1\t\r\n3\r\n", slots(1)),
        // set /p of run_4b.bat keeps the BOM: the model would not get a number.
        (b"\xEF\xBB\xBF1", own("<U+FEFF>1")),
        (b"3", own("3")),
        (b"0", own("0")),
        (b"02", slots(2)),
        (b"+2", own("+2")),
        (b"-np 2", own("-np 2")),
        (b"two", own("two")),
        (b"99999999999999999999", own("9999999999999999…")),
        (b"\x00\x01", own("<U+0000><U+0001>")),
        // set /p leaves the default when the first line is empty.
        (b"", slots(2)),
        (b"\r\n1\r\n", slots(2)),
        (b"   ", slots(2)),
    ] {
        assert_eq!(parse_setting(bytes), setting, "{bytes:?}");
    }
}

#[test]
fn the_file_on_the_disk() {
    let temp = TempDir::new();
    assert_eq!(read_setting(temp.path()), slots(2));
    temp.file(FILE, "1\r\n");
    assert_eq!(read_setting(temp.path()), slots(1));
    temp.file(FILE, format!("{}\r\n", "7".repeat(100_000)));
    assert_eq!(read_setting(temp.path()), own("7777777777777777…"));
    fs::remove_file(temp.path().join(FILE)).unwrap();
    // A folder in the place of the file: it cannot be read.
    temp.folder(FILE);
    assert_eq!(read_setting(temp.path()), Setting::Unknown);
}

fn launch(slots: Option<u32>, out_of_memory: bool) -> Option<Launch> {
    Some(Launch { slots, out_of_memory })
}

#[test]
fn the_head_of_the_log() {
    assert_eq!(parse_head(""), None);
    assert_eq!(parse_head(LOADED), None, "no start line");
    assert_eq!(parse_head(START), launch(None, false));
    assert_eq!(parse_head(&[START, LOADED, ALLOC].concat()), launch(Some(2), false));
    assert_eq!(parse_head(&[START, LOADED_ONE].concat()), launch(Some(1), false));
    assert_eq!(parse_head(&[START, CUDA_OOM].concat()), launch(None, true));
    assert_eq!(parse_head(&[START, FAILED_ALLOC].concat()), launch(None, true));
    assert_eq!(parse_head(&[START, LOADED_ONE, &CUDA_OOM.to_uppercase()].concat()), launch(Some(1), true));
    // Only the last start counts: what was short before it and its number are of another run.
    assert_eq!(parse_head(&[START, CUDA_OOM, LOADED, START, LOADED_ONE].concat()), launch(Some(1), false));
    assert_eq!(parse_head(&[START, LOADED, START, CUDA_OOM].concat()), launch(None, true));
    assert_eq!(parse_head(&[CUDA_OOM, START, LOADED].concat()), launch(Some(2), false));
    // "load_model: initializing" is no start.
    assert_eq!(parse_head(&[START, LOADED, LOADED_ONE].concat()), launch(Some(2), false));
    assert_eq!(parse_head(&[START, "n_slots = x\n"].concat()), launch(None, false));
}

#[test]
fn the_lines_of_the_real_model_we_rely_on() {
    let run = include_str!("../../../../../llm/run_4b.bat");
    for line in [
        "set SLOTS4=2",
        r#"if exist "%~dp0slots_4b.txt" set /p SLOTS4=<"%~dp0slots_4b.txt""#,
        "-np %SLOTS4%",
        r#"--log-file "%~dp0logs\llm_4b.log""#,
        "--port 8080",
    ] {
        assert!(run.contains(line), "{line}");
    }
}

/// The lines of the real step this module relies on.
#[test]
fn the_step_is_the_one_we_know() {
    let step = include_str!("../../../../../setup/30_llm_slots.ps1");
    for line in [
        "param([string]$Slots = '', [switch]$Undo)",
        "Join-Path $LlmDir 'slots_4b.txt'",
        r"logs\30_llm_slots.log",
        "SETUP 30 FINISHED",
        "SETUP 30 FAILED",
        r"$Slots -cnotmatch '\A[12]\z'",
    ] {
        assert!(step.contains(line), "{line}");
    }
    assert!(!step.contains("Read-Host"));
    assert!(step.is_ascii());
    assert_eq!(FINISHED, "SETUP 30 FINISHED");
}

/// A project with the bot AI model and step 30. The step writes the log and the file as the real one.
fn scene() -> (TempDir, Arc<FakeWindows>) {
    let temp = project();
    temp.file(STEP, "");
    let windows = FakeWindows::new(Scene::Nothing);
    windows.step_does(good_step);
    (temp, windows)
}

fn write_log(root: &Path, end: &str) {
    fs::write(root.join(LOG), format!("30_llm_slots 12/22/2026\r\n\r\n{end}\r\n")).unwrap();
}

fn good_step(root: &Path, step: &Step) -> io::Result<End> {
    fs::write(root.join(FILE), format!("{}\r\n", step.args[1]))?;
    write_log(root, "SETUP 30 FINISHED - restart the language models when it suits you.");
    Ok(End::Code(0))
}

#[test]
fn set_both_ways() {
    let (temp, windows) = scene();
    let inspector = inspector(&temp, &windows);
    let seen = inspector.inspect().llm_slots.unwrap();
    assert_eq!((seen.setting, seen.running, seen.out_of_memory, seen.differs, seen.locked), (slots(2), None, false, false, None));
    for wanted in [1, 2, 1] {
        let state = inspector.set_llm_slots(wanted).unwrap();
        assert_eq!((state.step_failure, state.llm_slots.unwrap().setting), (None, slots(wanted)));
        assert_eq!(fs::read(temp.path().join(FILE)).unwrap(), format!("{wanted}\r\n").into_bytes());
    }
    let steps: Vec<_> = windows.steps.lock().unwrap().iter().map(|step| (step.file, step.args.join(" "), step.limit)).collect();
    let minute = Duration::from_secs(60);
    assert_eq!(
        steps,
        [(STEP, "-Slots 1".to_string(), minute), (STEP, "-Slots 2".to_string(), minute), (STEP, "-Slots 1".to_string(), minute)]
    );
    assert_eq!(Change::of(2).unwrap().step().args, ["-Slots", "2"]);
}

#[test]
fn only_one_or_two_gets_into_the_step() {
    let (temp, windows) = scene();
    let inspector = inspector(&temp, &windows);
    for wanted in [0, 3, 4, 16, u32::MAX] {
        assert!(inspector.set_llm_slots(wanted).is_err(), "{wanted}");
        assert_eq!(Change::of(wanted), None);
    }
    assert!(windows.steps.lock().unwrap().is_empty());
    assert!(!temp.path().join(FILE).exists());
    assert_eq!(VARIANTS, [1, 2]);
}

#[test]
fn the_world_does_not_lock_it() {
    let (temp, windows) = scene();
    let inspector = inspector(&temp, &windows);
    for now in [Scene::Works, Scene::WorksWithModels, Scene::GameLoads, Scene::Dark] {
        windows.now(now);
        let state = inspector.set_llm_slots(1).unwrap();
        assert_eq!((state.step_failure, state.llm_slots.unwrap().locked), (None, None));
    }
    assert_eq!(windows.steps.lock().unwrap().len(), 4);
    assert_eq!(windows.starts(), (0, 0));
}

#[test]
fn locks() {
    assert_eq!(lock(true, false), None);
    assert_eq!(lock(true, true), Some(Lock::Updating));
    assert_eq!(lock(false, true), Some(Lock::NoStep));
    assert_eq!(lock(false, false), Some(Lock::NoStep));
    let (temp, windows) = scene();
    let inspector = inspector(&temp, &windows);
    let try_it = |locked: Lock| {
        let state = inspector.set_llm_slots(1).unwrap();
        assert_eq!(state.step_failure, Some(StepFailure::plain(FailureKind::Closed)));
        assert_eq!(state.llm_slots.unwrap().locked, Some(locked));
        assert!(windows.steps.lock().unwrap().is_empty());
    };
    for name in [UPDATE, BUILD] {
        let _step = hold(&temp.file(name, ""));
        try_it(Lock::Updating);
    }
    // An older version of the project.
    fs::remove_file(temp.path().join(STEP)).unwrap();
    try_it(Lock::NoStep);
    assert!(!temp.path().join(FILE).exists());
}

#[test]
fn no_card_without_the_model() {
    let (temp, windows) = scene();
    let inspector = inspector(&temp, &windows);
    assert!(inspector.inspect().llm_slots.is_some());
    fs::remove_file(temp.path().join(ENGINE)).unwrap();
    assert_eq!(inspector.inspect().llm_slots, None);
    let state = inspector.set_llm_slots(1).unwrap();
    assert_eq!(state.step_failure, Some(StepFailure::plain(FailureKind::Closed)));
    assert!(windows.steps.lock().unwrap().is_empty());
}

#[test]
fn the_step_did_not_go_well() {
    type Stub = fn(&Path, &Step) -> io::Result<End>;
    let (temp, windows) = scene();
    temp.file(FILE, "2\r\n");
    let inspector = inspector(&temp, &windows);
    let cases: [(Stub, FailureKind, Option<&str>); 6] = [
        (
            |root, _| {
                write_log(root, "SETUP 30 FAILED: Not found: llm");
                Ok(End::Code(1))
            },
            FailureKind::Failed,
            Some("SETUP 30 FAILED: Not found: llm"),
        ),
        // Code 0, and the end line of another step.
        (
            |root, _| {
                write_log(root, "SETUP 21 FINISHED - start the server.");
                Ok(End::Code(0))
            },
            FailureKind::Failed,
            Some("SETUP 21 FINISHED - start the server."),
        ),
        (
            |root, _| {
                write_log(root, "SETUP 30 FINISHED - restart the language models when it suits you.");
                Ok(End::Code(1))
            },
            FailureKind::Failed,
            Some("SETUP 30 FINISHED - restart the language models when it suits you."),
        ),
        (|_, _| Ok(End::TimedOut), FailureKind::TimedOut, None),
        (|_, _| Err(io::Error::other("no such program")), FailureKind::NotStarted, Some("no such program")),
        // The log was not touched: the old FINISHED in it is not of this run.
        (|_, _| Ok(End::Code(0)), FailureKind::Failed, Some("exit code 0")),
    ];
    for (stub, kind, details) in cases {
        write_log(temp.path(), "SETUP 30 FINISHED - restart the language models when it suits you.");
        std::thread::sleep(Duration::from_millis(30));
        windows.step_does(stub);
        let state = inspector.set_llm_slots(1).unwrap();
        assert_eq!(state.step_failure, Some(StepFailure { kind, details: details.map(str::to_string) }));
        // What the file says, not what was asked for.
        assert_eq!(state.llm_slots.unwrap().setting, slots(2));
    }
}

#[test]
fn the_model_at_work_and_its_log() {
    let (temp, windows) = scene();
    let inspector = inspector(&temp, &windows);
    let seen = || {
        let slots = inspector.inspect().llm_slots.unwrap();
        (slots.running, slots.out_of_memory, slots.differs, inspector.model_logs_read())
    };
    assert_eq!(seen(), (None, false, false, 0), "no log, nothing read");
    temp.file(MODEL_LOG, [START, LOADED, ALLOC].concat());
    // Not at work: its number is of no matter.
    assert_eq!(seen(), (None, false, false, 1));
    assert_eq!(seen(), (None, false, false, 1), "the same file is not read again");
    windows.now(Scene::WorksWithModels);
    assert_eq!(seen(), (Some(2), false, false, 2));
    // It answers, the log grows: the head of this run says nothing new.
    for _ in 0..3 {
        fs::write(temp.path().join(MODEL_LOG), [START, LOADED, ALLOC, ALLOC, ALLOC].concat()).unwrap();
        assert_eq!(seen(), (Some(2), false, false, 2));
    }
    // The file says one slot: from the next start.
    temp.file(FILE, "1\r\n");
    assert_eq!(seen(), (Some(2), false, true, 2));
    temp.file(FILE, "\u{FEFF}2");
    assert_eq!(seen(), (Some(2), false, false, 2), "an own value is not compared");
    temp.file(FILE, "3");
    assert_eq!(seen(), (Some(2), false, true, 2));
    temp.file(FILE, "2");
    // It stopped; it was started again with one slot and the video memory was short.
    windows.now(Scene::Nothing);
    fs::write(temp.path().join(MODEL_LOG), [START, LOADED_ONE, CUDA_OOM].concat()).unwrap();
    assert_eq!(seen(), (None, true, false, 3));
    assert_eq!(seen(), (None, true, false, 3));
}

#[test]
fn a_model_that_has_not_said_its_number_yet() {
    let (temp, windows) = scene();
    windows.now(Scene::WorksWithModels);
    let inspector = inspector(&temp, &windows);
    let seen = || {
        let slots = inspector.inspect().llm_slots.unwrap();
        (slots.running, inspector.model_logs_read())
    };
    temp.file(MODEL_LOG, START);
    assert_eq!(seen(), (None, 1));
    assert_eq!(seen(), (None, 1), "the same file");
    // A second later: still loading, the file has changed.
    fs::write(temp.path().join(MODEL_LOG), [START, "loading\n"].concat()).unwrap();
    assert_eq!(seen(), (None, 2));
    fs::write(temp.path().join(MODEL_LOG), [START, LOADED].concat()).unwrap();
    assert_eq!(seen(), (Some(2), 3));
    fs::write(temp.path().join(MODEL_LOG), [START, LOADED, ALLOC].concat()).unwrap();
    assert_eq!(seen(), (Some(2), 3), "settled for this process");
}

#[test]
fn only_the_head_of_the_log_is_read() {
    let (temp, windows) = scene();
    windows.now(Scene::WorksWithModels);
    let inspector = inspector(&temp, &windows);
    let seen = || {
        let slots = inspector.inspect().llm_slots.unwrap();
        (slots.running, slots.out_of_memory, inspector.model_logs_read())
    };
    let filler = "x".repeat(HEAD_LIMIT as usize);
    // The start beyond the head is not seen.
    temp.file(MODEL_LOG, [filler.as_str(), START, LOADED].concat());
    assert_eq!(seen(), (None, false, 1));
    // A full head is settled even without a number: it is not read again while the model works.
    fs::write(temp.path().join(MODEL_LOG), [filler.as_str(), START, LOADED, "more\n"].concat()).unwrap();
    assert_eq!(seen(), (None, false, 1));
    // What is short after the head is not seen either.
    windows.now(Scene::Nothing);
    fs::write(temp.path().join(MODEL_LOG), [START, LOADED, filler.as_str(), CUDA_OOM].concat()).unwrap();
    assert_eq!(seen(), (None, false, 2));
}

/// A time on the disk: `seconds` after a fixed moment.
fn at(seconds: u64) -> SystemTime {
    UNIX_EPOCH + Duration::from_secs(1_800_000_000 + seconds)
}

fn age(root: &Path, file: &str, seconds: u64) {
    fs::OpenOptions::new().write(true).open(root.join(file)).unwrap().set_modified(at(seconds)).unwrap();
}

#[test]
fn with_what_slots_the_start_ran_short() {
    let short = launch(None, true).unwrap();
    // Its log says the number; a newer file with another number was changed after that start (review 22.12).
    let said = launch(Some(1), true).unwrap();
    assert_eq!(shortage(&said, &slots(2), Some(at(0)), Some(at(10))), (Some(1), false));
    assert_eq!(shortage(&said, &slots(2), Some(at(20)), Some(at(10))), (Some(1), true));
    assert_eq!(shortage(&said, &slots(1), Some(at(20)), Some(at(10))), (Some(1), false));
    assert_eq!(shortage(&said, &slots(2), None, Some(at(10))), (Some(1), false));
    let said_two = launch(Some(2), true).unwrap();
    assert_eq!(shortage(&said_two, &slots(1), Some(at(20)), Some(at(10))), (Some(2), true));
    assert_eq!(shortage(&said_two, &own("3"), Some(at(20)), Some(at(10))), (Some(2), true));
    assert_eq!(shortage(&said_two, &slots(1), Some(at(10)), Some(at(10))), (Some(2), false));
    // The file is older than the log, or of the same second: that start took it.
    assert_eq!(shortage(&short, &slots(1), Some(at(0)), Some(at(10))), (Some(1), false));
    assert_eq!(shortage(&short, &slots(2), Some(at(0)), Some(at(10))), (Some(2), false));
    assert_eq!(shortage(&short, &slots(1), Some(at(10)), Some(at(10))), (Some(1), false));
    // The file is newer: changed after that start.
    assert_eq!(shortage(&short, &slots(1), Some(at(11)), Some(at(10))), (None, true));
    assert_eq!(shortage(&short, &own("3"), Some(at(11)), Some(at(10))), (None, true));
    // No file: run_4b.bat took 2, but the file is not there to say when - unknown, and nothing was changed.
    assert_eq!(shortage(&short, &slots(2), None, Some(at(10))), (None, false));
    // A value of its own and a file that could not be read say nothing, even when older.
    assert_eq!(shortage(&short, &own("3"), Some(at(0)), Some(at(10))), (None, false));
    assert_eq!(shortage(&short, &own("<U+FEFF>1"), Some(at(0)), Some(at(10))), (None, false));
    assert_eq!(shortage(&short, &Setting::Unknown, Some(at(0)), Some(at(10))), (None, false));
    assert_eq!(shortage(&short, &slots(1), Some(at(0)), None), (None, false));
    // Memory was enough: nothing to say.
    let fine = launch(Some(2), false).unwrap();
    assert_eq!(shortage(&fine, &slots(1), Some(at(0)), Some(at(10))), (None, false));
    assert_eq!(shortage(&launch(None, false).unwrap(), &slots(1), Some(at(20)), Some(at(10))), (None, false));
}

#[test]
fn the_shortage_on_the_page() {
    let (temp, windows) = scene();
    let inspector = inspector(&temp, &windows);
    let seen = || {
        let slots = inspector.inspect().llm_slots.unwrap();
        (slots.out_of_memory, slots.failed_with, slots.changed_since)
    };
    // One slot was written, then the start fell without its number.
    temp.file(FILE, "1\r\n");
    age(temp.path(), FILE, 0);
    temp.file(MODEL_LOG, [START, CUDA_OOM].concat());
    age(temp.path(), MODEL_LOG, 10);
    assert_eq!(seen(), (true, Some(1), false));
    // Two slots after it: not tried yet.
    temp.file(FILE, "2\r\n");
    age(temp.path(), FILE, 20);
    assert_eq!(seen(), (true, None, true));
    // A value of its own, older than the log.
    temp.file(FILE, "3\r\n");
    age(temp.path(), FILE, 0);
    assert_eq!(seen(), (true, None, false));
    // No file.
    fs::remove_file(temp.path().join(FILE)).unwrap();
    assert_eq!(seen(), (true, None, false));
    // A start that said its number before it fell: that number; a newer file with another number - changed after it.
    temp.file(FILE, "2\r\n");
    fs::write(temp.path().join(MODEL_LOG), [START, LOADED_ONE, FAILED_ALLOC].concat()).unwrap();
    age(temp.path(), MODEL_LOG, 10);
    age(temp.path(), FILE, 20);
    assert_eq!(seen(), (true, Some(1), true));
    // The same number written again after it: nothing changed.
    temp.file(FILE, "1\r\n");
    age(temp.path(), FILE, 20);
    assert_eq!(seen(), (true, Some(1), false));
    // A start that went well: nothing of it.
    fs::write(temp.path().join(MODEL_LOG), [START, LOADED].concat()).unwrap();
    age(temp.path(), MODEL_LOG, 30);
    assert_eq!(seen(), (false, None, false));
}
