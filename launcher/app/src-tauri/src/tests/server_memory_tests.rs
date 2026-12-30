// The memory of the game server: the rules, and the step that changes it. The step is a stand-in that writes what the real one writes.

use std::fs;
use std::io;
use std::path::Path;
use std::sync::mpsc;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use super::memory_tests::ALL;
use super::start_tests::{inspector, project, FakeWindows, Scene};
use super::step_lock_tests::{hold, BUILD, UPDATE};
use super::TempDir;
use crate::hidden_step::{End, FailureKind, Step, StepFailure};
use crate::memory::{Limit, Parts, GB};
use crate::server_memory::{for_a_new_server, lock, of_a_new_server, parse_limit, variants, Change, Lock, VARIANTS};

const CONFIG: &str = r"server\game\java.cfg";
const BEFORE: &str = r"server\backup\server_memory\java_cfg_before.txt";
const LOG: &str = r"setup\logs\21_server_memory.log";
/// The numbers of VARIANTS.
const FOUR: usize = 0;
const TWELVE: usize = 3;

fn gb(size: u64) -> Limit {
    Limit::Set { bytes: size * GB }
}

#[test]
fn the_limit_in_the_file() {
    for (text, limit) in [
        ("-server -Xmx12g -Xms2g", gb(12)),
        ("-Xmx4G\r\n", gb(4)),
        ("-Xmx4096m", gb(4)),
        ("-Xmx1048576k", gb(1)),
        ("-Xmx1073741824", gb(1)),
        ("\"-Xmx10g\"", gb(10)),
        // Java takes the last one.
        ("-Xmx4g -Xmx8g", gb(8)),
        ("-server -Xms2g", Limit::Absent),
        ("", Limit::Absent),
        ("-Xmx", Limit::Unknown),
        ("-Xmx0g", Limit::Unknown),
        ("-Xmx8x", Limit::Unknown),
        ("-Xmxg", Limit::Unknown),
        ("-Xmx99999999999999999g", Limit::Unknown),
    ] {
        assert_eq!(parse_limit(text), limit, "{text:?}");
    }
}

/// (GB that can be chosen, GB that is advised)
fn choice(tenths: u64, parts: Parts) -> (Vec<u32>, Option<u32>) {
    let list = variants(Some(tenths * GB / 10), parts);
    let advised: Vec<u32> = list.iter().filter(|one| one.advised).map(|one| one.gb).collect();
    assert!(advised.len() <= 1);
    (list.iter().filter(|one| one.available).map(|one| one.gb).collect(), advised.first().copied())
}

#[test]
fn what_can_be_chosen_and_what_is_advised() {
    // 6 is what a new server gets there by itself: the advice is not less, with the language models too.
    assert_eq!(choice(159, ALL), (vec![4, 6], Some(6)));
    // By the rule of the step 16 whole GB allow 8 for the server; Windows never shows them whole, and the advice stays.
    assert_eq!(choice(160, ALL), (vec![4, 6, 8], Some(6)));
    assert_eq!(choice(239, ALL), (vec![4, 6, 8, 12], Some(8)));
    assert_eq!(choice(240, ALL), (vec![4, 6, 8, 12, 16], Some(8)));
    assert_eq!(choice(319, ALL), (vec![4, 6, 8, 12, 16], Some(12)));
    assert_eq!(choice(320, ALL), (vec![4, 6, 8, 12, 16], Some(12)));
    assert_eq!(choice(640, ALL), (vec![4, 6, 8, 12, 16], Some(12)));
    // A smaller computer: as it was.
    assert_eq!(choice(154, ALL), (vec![4, 6], Some(4)));
    assert_eq!(choice(119, ALL), (vec![], None));
    assert_eq!(choice(120, ALL), (vec![4], Some(4)));
    // Too small for any: nothing is open, nothing is advised.
    assert_eq!(choice(79, ALL), (vec![], None));
    // Without the language models there is more room.
    assert_eq!(choice(240, Parts { memory_model: None, chat_model: false, ..ALL }).1, Some(12));
    // The memory is not known: the step checks by itself.
    let list = variants(None, ALL);
    assert!(list.iter().all(|one| one.available && !one.advised));
    assert_eq!(list.iter().map(|one| one.bots).collect::<Vec<_>>(), [150, 270, 390, 630, 870]);
    assert_eq!(list.iter().map(|one| one.gb).collect::<Vec<_>>(), VARIANTS);
}

#[test]
fn what_a_new_server_gets() {
    for (tenths, gb) in [(79, 4), (120, 4), (154, 4), (155, 6), (159, 6), (160, 6), (640, 6)] {
        assert_eq!(of_a_new_server(Some(tenths * GB / 10)), gb, "{tenths}");
    }
    assert_eq!(of_a_new_server(None), 4);
    // What it gets the step takes on every computer that gets it.
    for tenths in 80..=700 {
        let total = Some(tenths * GB / 10);
        let given = of_a_new_server(total);
        assert!(given == 4 || variants(total, ALL).iter().any(|one| one.gb == given && one.available), "{tenths}");
    }
}

/// Nobody has chosen the memory and the server has never worked: only then it is given by itself.
#[test]
fn whose_memory_is_changed_by_itself() {
    let (temp, _windows) = scene();
    let given = |total: u64| for_a_new_server(temp.path(), Some(total * GB));
    assert_eq!((given(16), given(8)), (Some(Change::Set(6)), None));
    assert_eq!(for_a_new_server(temp.path(), None), None);
    for words in ["-server -Xmx6g", "-Xmx2g", "-server", "-Xmxmuch"] {
        temp.file(CONFIG, words);
        assert_eq!(given(16), None, "{words}");
    }
    temp.file(CONFIG, "-server -Xmx4g -Xms2g");
    for file in [BEFORE, r"server\game\log\java0.log"] {
        temp.file(file, "");
        assert_eq!(given(16), None, "{file}");
        fs::remove_file(temp.path().join(file)).unwrap();
    }
    assert_eq!(given(16), Some(Change::Set(6)));
    fs::remove_file(temp.path().join(r"setup\21_server_memory.ps1")).unwrap();
    assert_eq!(given(16), None, "an old version of the project");
}

/// The lines of the real step this module relies on.
#[test]
fn the_step_is_the_one_we_know() {
    let step = include_str!("../../../../../setup/21_server_memory.ps1");
    for line in [
        "param([int]$Gb = 12, [switch]$Undo)",
        r"server\game\java.cfg",
        r"server\backup\server_memory\java_cfg_before.txt",
        r"logs\21_server_memory.log",
        "SETUP 21 FINISHED",
        "SETUP 21 UNDO FINISHED",
        "$max = [math]::Max(2, $ram - 8)",
        "($Gb - 1.5) * 60",
    ] {
        assert!(step.contains(line), "{line}");
    }
}

/// A project whose server may take 4 GB. The step writes the log and the file as the real one.
fn scene() -> (TempDir, Arc<FakeWindows>) {
    let temp = project();
    temp.file(r"setup\21_server_memory.ps1", "");
    temp.file(CONFIG, "-server -Xmx4g -Xms2g");
    let windows = FakeWindows::new(Scene::Nothing);
    windows.step_does(good_step);
    (temp, windows)
}

fn write_log(root: &Path, end: &str) {
    fs::write(root.join(LOG), format!("21_server_memory 12/15/2026\r\n\r\n{end}\r\n")).unwrap();
}

fn good_step(root: &Path, step: &Step) -> io::Result<End> {
    let before = root.join(BEFORE);
    if step.args == ["-Undo"] {
        fs::copy(&before, root.join(CONFIG))?;
        fs::remove_file(before)?;
        write_log(root, "SETUP 21 UNDO FINISHED - start the server.");
    } else {
        fs::create_dir_all(before.parent().unwrap())?;
        fs::copy(root.join(CONFIG), before)?;
        fs::write(root.join(CONFIG), format!("-server -Xmx{}g -Xms2g", step.args[1]))?;
        write_log(root, "SETUP 21 FINISHED - start the server (start_server.bat).");
    }
    Ok(End::Code(0))
}

#[test]
fn set_and_back() {
    let (temp, windows) = scene();
    let inspector = inspector(&temp, &windows);
    let memory = inspector.inspect().server_memory.unwrap();
    assert_eq!((memory.limit, memory.can_undo, memory.locked, memory.out_of_memory), (gb(4), false, None, false));
    // Nothing to bring back yet.
    let state = inspector.undo_server_memory().unwrap();
    assert_eq!(state.step_failure, Some(StepFailure::plain(FailureKind::Closed)));
    assert!(windows.steps.lock().unwrap().is_empty());

    let state = inspector.set_server_memory(TWELVE).unwrap();
    let memory = state.server_memory.unwrap();
    assert_eq!((state.step_failure, memory.limit, memory.can_undo), (None, gb(12), true));
    let state = inspector.undo_server_memory().unwrap();
    let memory = state.server_memory.unwrap();
    assert_eq!((state.step_failure, memory.limit, memory.can_undo), (None, gb(4), false));
    let steps: Vec<_> = windows.steps.lock().unwrap().iter().map(|step| (step.file, step.args.join(" "), step.limit)).collect();
    let minute = Duration::from_secs(60);
    const FILE: &str = r"setup\21_server_memory.ps1";
    assert_eq!(steps, [(FILE, "-Gb 12".to_string(), minute), (FILE, "-Undo".to_string(), minute)]);
}

#[test]
fn only_a_known_variant_gets_into_the_step() {
    let (temp, windows) = scene();
    let inspector = inspector(&temp, &windows);
    for variant in [VARIANTS.len(), 12, usize::MAX] {
        assert!(inspector.set_server_memory(variant).is_err());
    }
    // Known, and too much for this computer.
    *windows.computer.lock().unwrap() = Some(crate::win_memory::Memory { total: 159 * GB / 10, free: 8 * GB });
    let state = inspector.set_server_memory(TWELVE).unwrap();
    assert_eq!(state.step_failure, Some(StepFailure::plain(FailureKind::Closed)));
    assert!(windows.steps.lock().unwrap().is_empty());
}

#[test]
fn the_step_never_runs_beside_the_world() {
    let (temp, windows) = scene();
    temp.file(BEFORE, "-server -Xmx2g");
    let inspector = inspector(&temp, &windows);
    let try_both = |locked: Option<Lock>| {
        for state in [inspector.set_server_memory(FOUR).unwrap(), inspector.undo_server_memory().unwrap()] {
            assert_eq!(state.step_failure, Some(StepFailure::plain(FailureKind::Closed)));
            assert_eq!(state.server_memory.unwrap().locked, locked);
        }
        assert!(windows.steps.lock().unwrap().is_empty());
    };
    for (now, locked) in [
        (Scene::Works, Lock::World),
        (Scene::GameLoads, Lock::World),
        (Scene::LoginAlone, Lock::World),
        (Scene::GamePortTaken, Lock::Occupied),
        (Scene::Dark, Lock::Unknown),
    ] {
        windows.now(now);
        try_both(Some(locked));
    }
    windows.now(Scene::Nothing);
    for name in [UPDATE, BUILD] {
        let _step = hold(&temp.file(name, ""));
        try_both(Some(Lock::Updating));
    }
    // The server comes up between the check and the step.
    windows.then(Scene::GameLoads);
    let state = inspector.set_server_memory(FOUR).unwrap();
    assert_eq!(state.step_failure, Some(StepFailure::plain(FailureKind::Closed)));
    // Started by the launcher a moment ago: no process yet.
    windows.now(Scene::Nothing);
    inspector.wake_world(false, true).unwrap();
    try_both(Some(Lock::World));
    assert_eq!(windows.starts(), (1, 0));
}

/// Every pair of the servers: open only when both are surely down.
#[test]
fn the_whole_table_of_locks() {
    use super::verdict_tests::runs;
    use crate::running::Activity::*;
    let all = [Running, Starting, Stopping, Stopped, Occupied, Silent, Unknown];
    let mut open = 0;
    for game in all {
        for login in all {
            for (under_way, updating, has_step) in
                [(false, false, true), (true, false, true), (false, true, true), (false, false, false)]
            {
                let free = game == Stopped && login == Stopped && !under_way && !updating && has_step;
                let seen = lock(&runs(game, login, Running), under_way, updating, has_step, gb(4));
                assert_eq!(seen.is_none(), free, "{game:?} {login:?} {under_way} {updating} {has_step}");
                open += usize::from(seen.is_none());
            }
        }
    }
    assert_eq!(open, 1);
    for limit in [Limit::Absent, Limit::Unknown] {
        assert_eq!(lock(&runs(Stopped, Stopped, Running), false, false, true, limit), Some(Lock::NoSetting));
    }
}

#[test]
fn the_world_waits_for_the_step() {
    let (temp, windows) = scene();
    let inspector = inspector(&temp, &windows);
    let (entered, inside) = mpsc::channel();
    let (go_on, wait) = mpsc::channel::<()>();
    let (entered, wait) = (Mutex::new(entered), Mutex::new(wait));
    windows.step_does(move |root, step| {
        entered.lock().unwrap().send(()).unwrap();
        wait.lock().unwrap().recv().unwrap();
        good_step(root, step)
    });
    let step = std::thread::spawn({
        let inspector = inspector.clone();
        move || inspector.set_server_memory(TWELVE).unwrap()
    });
    inside.recv().unwrap();
    let world = std::thread::spawn({
        let inspector = inspector.clone();
        move || inspector.wake_world(true, true).unwrap()
    });
    std::thread::sleep(Duration::from_millis(200));
    assert_eq!(windows.starts(), (0, 0), "the world started beside the step");
    assert!(!world.is_finished());
    // The window can be closed meanwhile.
    assert!(!inspector.world_lives());
    go_on.send(()).unwrap();
    assert_eq!(step.join().unwrap().server_memory.unwrap().limit, gb(12));
    world.join().unwrap();
    assert_eq!(windows.starts(), (1, 0));
}

#[test]
fn the_step_did_not_go_well() {
    type Stub = fn(&Path, &Step) -> io::Result<End>;
    let (temp, windows) = scene();
    let inspector = inspector(&temp, &windows);
    // Left by an earlier run: it must not speak for this one.
    write_log(temp.path(), "SETUP 21 FINISHED - start the server.");
    let cases: [(Stub, FailureKind, Option<&str>); 8] = [
        (
            |root, _| {
                write_log(root, "SETUP 21 FAILED: -Gb 12 is out of range");
                Ok(End::Code(1))
            },
            FailureKind::Failed,
            Some("SETUP 21 FAILED: -Gb 12 is out of range"),
        ),
        // Code 0, and no FINISHED.
        (
            |root, _| {
                write_log(root, "The line from before saved");
                Ok(End::Code(0))
            },
            FailureKind::Failed,
            Some("The line from before saved"),
        ),
        // FINISHED, and another code.
        (
            |root, _| {
                write_log(root, "SETUP 21 FINISHED - start the server.");
                Ok(End::Code(1))
            },
            FailureKind::Failed,
            Some("SETUP 21 FINISHED - start the server."),
        ),
        // FINISHED of the other direction.
        (
            |root, _| {
                write_log(root, "SETUP 21 UNDO FINISHED - start the server.");
                Ok(End::Code(0))
            },
            FailureKind::Failed,
            Some("SETUP 21 UNDO FINISHED - start the server."),
        ),
        (|_, _| Ok(End::TimedOut), FailureKind::TimedOut, None),
        (|_, _| Err(io::Error::other("no such program")), FailureKind::NotStarted, Some("no such program")),
        // The log was not touched: the old FINISHED in it is not of this run.
        (|_, _| Ok(End::Code(0)), FailureKind::Failed, Some("exit code 0")),
        // An error, and not one line of the script ran: the scripts are forbidden.
        (|_, _| Ok(End::Code(1)), FailureKind::NotStarted, Some("exit code 1")),
    ];
    for (stub, kind, details) in cases {
        write_log(temp.path(), "SETUP 21 FINISHED - start the server.");
        std::thread::sleep(Duration::from_millis(30));
        windows.step_does(stub);
        let state = inspector.set_server_memory(TWELVE).unwrap();
        assert_eq!(state.step_failure, Some(StepFailure { kind, details: details.map(str::to_string) }));
        // What the file says, not what was asked for.
        assert_eq!(state.server_memory.unwrap().limit, gb(4));
    }
    assert_eq!(Change::Set(8).finished(), "SETUP 21 FINISHED");
}

#[test]
fn the_server_ran_out_of_memory() {
    let (temp, windows) = scene();
    let inspector = inspector(&temp, &windows);
    let seen = || inspector.inspect().server_memory.unwrap().out_of_memory;
    temp.file(r"server\game\log\error0.log", "java.lang.NullPointerException");
    assert!(!seen());
    let log = temp.file(r"server\game\log\error1.log", "x java.lang.OutOfMemoryError: Java heap space");
    assert!(seen());
    let read = inspector.error_logs_read();
    assert_eq!(read, 2);
    assert!(seen(), "remembered");
    // Grown, even over the limit: it is still there.
    fs::File::options().write(true).open(&log).unwrap().set_len(20 * 1024 * 1024).unwrap();
    assert!(seen());
    assert_eq!(inspector.error_logs_read(), read);
    // As large, and not known: the wizard does not read it either.
    assert!(!super::start_tests::inspector(&temp, &windows).inspect().server_memory.unwrap().out_of_memory);
    // The next run of the server: another file under the same name, and it is longer than the one that was read.
    fs::write(&log, "y".repeat(21 * 1024 * 1024)).unwrap();
    assert!(!seen());
    fs::remove_file(log).unwrap();
    assert!(!seen());
}

/// The server writes its log of errors, and the launcher looks every few seconds.
#[test]
fn the_errors_are_not_read_while_the_server_works() {
    let (temp, windows) = scene();
    let inspector = inspector(&temp, &windows);
    let seen = || (inspector.inspect().server_memory.unwrap().out_of_memory, inspector.error_logs_read());
    let name = r"server\game\log\error0.log";
    temp.file(name, "java.lang.NullPointerException");
    assert_eq!(seen(), (false, 1));
    for (number, scene) in [Scene::GameLoads, Scene::Works, Scene::Dark].into_iter().enumerate() {
        windows.now(scene);
        temp.file(name, format!("{}java.lang.OutOfMemoryError", "x".repeat(100 * number)));
        assert_eq!(seen(), (false, 1));
    }
    windows.now(Scene::Nothing);
    assert_eq!(seen(), (true, 2));
    assert_eq!(seen(), (true, 2));
    // Known from the last run, and the server has begun a new log.
    windows.now(Scene::Works);
    temp.file(name, "");
    assert_eq!(seen(), (true, 2));
}

#[test]
fn a_panic_inside_the_step() {
    let (temp, windows) = scene();
    let inspector = inspector(&temp, &windows);
    windows.step_does(|_, _| panic!("a panic of the test"));
    let step = std::thread::spawn({
        let inspector = inspector.clone();
        move || inspector.set_server_memory(TWELVE).map(|_| ())
    });
    assert!(step.join().is_err());
    assert_eq!(inspector.inspect().server_memory.unwrap().locked, None);
    windows.step_does(good_step);
    assert_eq!(inspector.set_server_memory(TWELVE).unwrap().server_memory.unwrap().limit, gb(12));
    inspector.wake_world(true, true).unwrap();
    assert_eq!(windows.starts(), (1, 0));
}

#[test]
fn a_project_without_the_step_or_the_setting() {
    let (temp, windows) = scene();
    let inspector = inspector(&temp, &windows);
    let locked = || inspector.inspect().server_memory.unwrap().locked;
    fs::write(temp.path().join(CONFIG), "-server").unwrap();
    assert_eq!(locked(), Some(Lock::NoSetting));
    fs::remove_file(temp.path().join(r"setup\21_server_memory.ps1")).unwrap();
    assert_eq!(locked(), Some(Lock::NoStep));
}
