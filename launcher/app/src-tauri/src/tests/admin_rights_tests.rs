// The administrator of the world by the commands of the page. Step 38 is a stand-in: it writes the answer and the log the way the real
// one does.

use std::fs;
use std::io;
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use serde_json::{json, Value};

use super::local_db_tests::{make_database, LOCK as DATABASE_LOCK};
use super::sleeper_tests::working;
use super::start_tests::{inspector, project, FakeWindows, Scene};
use super::step_lock_tests::{hold, UPDATE};
use super::TempDir;
use crate::admin_rights::{is_name, AdminView, KnownAdmin, RightsLock, RightsWork, ANSWER, STEP};
use crate::hidden_step::{End, FailureKind, StepFailure};
use crate::project::{Inspector, ProjectState};
use crate::repair_plan::Work;
use crate::setup_plan::{Closed, STEP_SCHEMA, STEP_WORLD};
use crate::sleep_view::RestartClosed;
use crate::verdict::{Action, World};

const LOG: &str = r"setup\logs\38_admin_rights.log";
const LOCK: &str = r"setup\logs\38_admin_rights.lock";
const BAD_NAME: &str = "the name is not a character name";
const WIZARD: &str = r"setup\logs\05_admin.log";
const GIVEN: &str = "Kain is GM now\r\nSETUP 05 FINISHED - log in with Kain again\r\n";

fn now() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_millis() as u64
}

fn person(name: &str, admin: bool) -> Value {
    json!({"name": name, "level": 40, "admin": admin, "online": false, "banned": false})
}

/// The answer of the step, made so many seconds ago.
fn answers(root: &Path, ago: u64, people: &[Value]) {
    let text = json!({"format": 1, "at": now() - ago * 1000, "characters": people}).to_string();
    fs::write(root.join(ANSWER), text).unwrap();
}

/// A log of a step with its time.
fn log(temp: &TempDir, name: &str, words: &str, ago: u64) {
    let file = temp.file(name, words);
    let time = SystemTime::now() - Duration::from_secs(ago);
    fs::File::options().write(true).open(file).unwrap().set_modified(time).unwrap();
}

/// A complete server whose world was made an hour ago.
fn world() -> (TempDir, Arc<FakeWindows>, Arc<Inspector>) {
    let (temp, windows) = (project(), FakeWindows::new(Scene::Nothing));
    temp.file(STEP, "");
    log(&temp, STEP_SCHEMA.log, "SETUP 02 FINISHED\r\n", 3600);
    let inspector = inspector(&temp, &windows);
    (temp, windows, inspector)
}

fn admins(state: ProjectState) -> AdminView {
    state.admins.expect("the server is set up")
}

fn known(inspector: &Inspector) -> (KnownAdmin, usize) {
    let view = admins(inspector.inspect());
    (view.known, view.list.map_or(0, |list| list.len()))
}

fn at_rest(inspector: &Inspector) -> AdminView {
    let begun = Instant::now();
    loop {
        let view = admins(inspector.inspect());
        if view.work.is_none() {
            return view;
        }
        assert!(begun.elapsed() < Duration::from_secs(20));
        std::thread::sleep(Duration::from_millis(3));
    }
}

/// The step ends with these words in its log; a good one leaves the answer first.
fn step_says(windows: &FakeWindows, words: &'static str, people: Vec<Value>) {
    windows.step_does(move |root, _| {
        let is_good = words.contains("FINISHED");
        if is_good {
            answers(root, 0, &people);
        }
        fs::write(root.join(LOG), format!("x\r\n{words}\r\n")).unwrap();
        Ok(End::Code(i32::from(!is_good)))
    });
}

#[test]
fn a_name_for_the_command_line() {
    assert!(["Kain", "a", "Dl0001", &"x".repeat(35)].iter().all(|name| is_name(name)));
    for name in ["", " ", "Kain ", "Ka in", "-List", "Kain;", "'", "\"", "$x", "`n", "Каин", "Kain\n", "a_b", "a.b", &"x".repeat(36)] {
        assert!(!is_name(name), "{name:?}");
    }
}

#[test]
fn only_with_a_server() {
    let temp = TempDir::new();
    temp.file(STEP, "");
    let windows = FakeWindows::new(Scene::Nothing);
    let alone = inspector(&temp, &windows);
    assert_eq!(alone.inspect().admins, None);
    assert_eq!(alone.list_characters().admins, None);
    let (temp, windows, inspector) = world();
    assert_eq!(admins(inspector.inspect()).known, KnownAdmin::Unknown);
    fs::remove_dir_all(temp.path().join(r"server\game")).unwrap();
    assert_eq!(inspector.inspect().admins, None);
    assert_eq!(windows.steps.lock().unwrap().len(), 0, "nothing runs by itself");
}

/// Whoever is told is of the world of now, and an answer that is not understood is none.
#[test]
fn whose_answer_counts() {
    let (temp, _windows, inspector) = world();
    let root = temp.path();
    answers(root, 60, &[person("Kain", false), person("Lena", false)]);
    assert_eq!(known(&inspector), (KnownAdmin::No, 2));
    answers(root, 60, &[]);
    assert_eq!(known(&inspector), (KnownAdmin::No, 0));
    assert_eq!(admins(inspector.inspect()).list, Some(Vec::new()), "nobody, and it is known");
    answers(root, 60, &[person("Kain", true), person("Lena", false)]);
    assert_eq!(known(&inspector), (KnownAdmin::Yes, 2));
    // The world was made anew, or changed for another one of this folder, after it.
    for step in [&STEP_SCHEMA, &STEP_WORLD] {
        log(&temp, step.log, "x", 30);
        assert_eq!(known(&inspector), (KnownAdmin::Unknown, 0), "{}", step.log);
        assert_eq!(admins(inspector.inspect()).list, None);
        log(&temp, step.log, "x", 3600);
        assert_eq!(known(&inspector), (KnownAdmin::Yes, 2), "{}", step.log);
    }
    let whole = json!({"format": 1, "at": now(), "characters": [person("Kain", true)]});
    let mut later = whole.clone();
    later["format"] = json!(2);
    let mut half = whole.clone();
    half["characters"][0].as_object_mut().unwrap().remove("banned").unwrap();
    for text in [String::new(), "{".into(), "[]".into(), later.to_string(), half.to_string()] {
        fs::write(root.join(ANSWER), &text).unwrap();
        assert_eq!(known(&inspector), (KnownAdmin::Unknown, 0), "{text}");
    }
    // A field this launcher does not know, and the mark of UTF-8, are no harm.
    let mut more = whole;
    more["more"] = json!(1);
    fs::write(root.join(ANSWER), format!("\u{feff}{more}")).unwrap();
    assert_eq!(known(&inspector), (KnownAdmin::Yes, 1));
}

/// The rights that were given in the window of the wizard: its step knows no other end than a good one and a bad one.
#[test]
fn given_in_the_wizard() {
    let (temp, _windows, inspector) = world();
    log(&temp, WIZARD, GIVEN, 60);
    assert_eq!(known(&inspector), (KnownAdmin::Yes, 0));
    log(&temp, WIZARD, "SETUP 05 FAILED: no such character\r\n", 60);
    assert_eq!(known(&inspector), (KnownAdmin::Unknown, 0));
    // Before the world of now.
    log(&temp, WIZARD, GIVEN, 7200);
    assert_eq!(known(&inspector), (KnownAdmin::Unknown, 0));
    // Whoever spoke last is right.
    answers(temp.path(), 100, &[person("Kain", false)]);
    log(&temp, WIZARD, GIVEN, 60);
    assert_eq!(known(&inspector), (KnownAdmin::Yes, 1));
    log(&temp, WIZARD, GIVEN, 200);
    assert_eq!(known(&inspector), (KnownAdmin::No, 1), "they were taken since");
}

#[test]
fn asked_given_and_taken() {
    let (_temp, windows, inspector) = world();
    let gate = Arc::new(AtomicBool::new(false));
    let keeps = gate.clone();
    windows.step_does(move |root, _| {
        while !keeps.load(Ordering::SeqCst) {
            std::thread::sleep(Duration::from_millis(2));
        }
        answers(root, 0, &[person("Kain", false), person("Lena", true)]);
        fs::write(root.join(LOG), "SETUP 38 FINISHED\r\n").unwrap();
        Ok(End::Code(0))
    });
    // The page does not wait, and the second press begins no second step.
    let view = admins(inspector.list_characters());
    assert_eq!((view.work, view.failure, view.locked), (Some(RightsWork::List), None, None));
    assert_eq!(admins(inspector.list_characters()).work, Some(RightsWork::List));
    gate.store(true, Ordering::SeqCst);
    let view = at_rest(&inspector);
    assert_eq!((view.known, view.done, view.failure), (KnownAdmin::Yes, None, None), "a list is no news");
    let names: Vec<_> = view.list.unwrap().into_iter().map(|one| one.name).collect();
    assert_eq!(names, ["Kain", "Lena"], "in the order of the step");

    step_says(&windows, "SETUP 38 FINISHED", vec![person("Kain", true), person("Lena", true)]);
    assert_eq!(inspector.give_rights("Kain".into()).step_failure, None);
    let view = at_rest(&inspector);
    assert_eq!((view.done, view.failure), (Some(RightsWork::Give { name: "Kain".into() }), None));
    inspector.take_rights("Lena".into());
    assert_eq!(at_rest(&inspector).done, Some(RightsWork::Take { name: "Lena".into() }));

    let ran = windows.steps.lock().unwrap();
    let words: Vec<_> = ran.iter().map(|step| (step.file, step.args.join(" "))).collect();
    let expected = ["-List", "-Give Kain", "-Take Lena"].map(|args| (STEP, args.to_string()));
    assert_eq!(words, expected);
}

#[test]
fn only_a_name_of_the_list() {
    let (temp, windows, inspector) = world();
    let refused = |state: ProjectState| assert_eq!(state.step_failure.map(|failure| failure.kind), Some(FailureKind::Closed));
    refused(inspector.give_rights("Kain".into()));
    answers(temp.path(), 60, &[person("Kain", false)]);
    for name in ["Lena", "kain", "Kain -Take", "-List", ""] {
        refused(inspector.give_rights(name.into()));
        refused(inspector.take_rights(name.into()));
    }
    let said = |name: &str| inspector.give_rights(name.into()).step_failure.unwrap().details;
    assert_eq!(said("Lena"), None);
    assert_eq!(said("-List").as_deref(), Some(BAD_NAME));
    // The name was of the world before this one.
    log(&temp, STEP_WORLD.log, "x", 30);
    refused(inspector.give_rights("Kain".into()));
    assert_eq!(windows.steps.lock().unwrap().len(), 0);
}

/// The server lets such names in, and the command line of the step does not: the others are seen and get their rights all the same.
#[test]
fn a_strange_name_among_the_others() {
    let (temp, windows, inspector) = world();
    let strange = ["Каин", "Kain-2", "-Give", "Ka in", ""];
    let mut people: Vec<_> = strange.iter().map(|name| person(name, false)).collect();
    people.insert(1, person("Kain", false));
    answers(temp.path(), 60, &people);
    let view = admins(inspector.inspect());
    let names: Vec<_> = view.list.unwrap().into_iter().map(|one| one.name).collect();
    assert_eq!((view.known, &names[..3], names.len()), (KnownAdmin::No, &["Каин".to_string(), "Kain".into(), "Kain-2".into()][..], 6));
    for name in strange {
        for state in [inspector.give_rights(name.into()), inspector.take_rights(name.into())] {
            assert_eq!(state.step_failure, Some(StepFailure { kind: FailureKind::Closed, details: Some(BAD_NAME.into()) }), "{name}");
            assert_eq!(admins(state).work, None);
        }
    }
    assert_eq!(windows.steps.lock().unwrap().len(), 0);
    step_says(&windows, "SETUP 38 FINISHED", vec![person("Каин", true), person("Kain", true)]);
    assert_eq!(inspector.give_rights("Kain".into()).step_failure, None);
    let view = at_rest(&inspector);
    assert_eq!((view.known, view.failure, view.list.unwrap().len()), (KnownAdmin::Yes, None, 2));
}

#[test]
fn the_step_works_in_a_window() {
    let (temp, windows, inspector) = world();
    windows.step_does(|_, _| Ok(End::Code(1)));
    let lock = hold(&temp.file(LOCK, ""));
    inspector.list_characters();
    assert_eq!(at_rest(&inspector).failure, Some(StepFailure::plain(FailureKind::Busy)));
    // It writes its lines meanwhile: they are not about ours.
    windows.step_does(|root, _| {
        fs::write(root.join(LOG), "Asking the database\r\n").unwrap();
        Ok(End::Code(1))
    });
    inspector.list_characters();
    assert_eq!(at_rest(&inspector).failure, Some(StepFailure::plain(FailureKind::Busy)));
    drop(lock);
    // And it may come to its good end before ours is looked at.
    windows.step_does(|root, _| {
        fs::write(root.join(LOG), "Asking the database\r\nSETUP 38 FINISHED\r\n").unwrap();
        Ok(End::Code(1))
    });
    inspector.list_characters();
    assert_eq!(at_rest(&inspector).failure, Some(StepFailure::plain(FailureKind::Busy)));
    windows.step_does(|_, _| Ok(End::Code(1)));
    inspector.list_characters();
    assert_eq!(at_rest(&inspector).failure.unwrap().kind, FailureKind::NotStarted, "not one line of the script ran");
}

/// A step that goes on until the gate opens.
fn slow_step(windows: &FakeWindows) -> Arc<AtomicBool> {
    let gate = Arc::new(AtomicBool::new(false));
    let keeps = gate.clone();
    windows.step_does(move |root, step| {
        // The start of the database of the folder is a step too.
        if step.file == STEP {
            while !keeps.load(Ordering::SeqCst) {
                std::thread::sleep(Duration::from_millis(2));
            }
            answers(root, 0, &[person("Kain", true)]);
            fs::write(root.join(LOG), "SETUP 38 FINISHED\r\n").unwrap();
        }
        Ok(End::Code(0))
    });
    gate
}

/// Step 38 takes the lock of the database a second or two after its beginning: with a start of the world in between the world would not
/// come up.
#[test]
fn the_world_waits_for_the_step() {
    let (temp, windows, inspector) = world();
    make_database(&temp);
    let world_of = |state: &ProjectState| (state.verdict.world, state.verdict.action);
    let ready = (World::Ready, Some(Action::Wake));
    assert_eq!(world_of(&inspector.inspect()), ready);
    let gate = slow_step(&windows);
    assert_eq!(world_of(&inspector.list_characters()), (World::DatabaseBusy, None));
    for with_windows in [true, false] {
        assert_eq!(world_of(&inspector.wake_world(true, with_windows).unwrap()), (World::DatabaseBusy, None));
    }
    assert_eq!((windows.starts(), inspector.world_lives()), ((0, 0), false));
    gate.store(true, Ordering::SeqCst);
    assert_eq!(at_rest(&inspector).failure, None);
    assert_eq!(world_of(&inspector.inspect()), ready);
    // In a window of its own.
    let lock = hold(&temp.file(LOCK, ""));
    assert_eq!(world_of(&inspector.wake_world(true, false).unwrap()), (World::DatabaseBusy, None));
    drop(lock);
    inspector.wake_world(true, true).unwrap();
    assert_eq!(windows.starts(), (1, 0));

    // A service of Windows is started by nobody here: there is nothing to wait for.
    let (_temp, windows, inspector) = self::world();
    let gate = slow_step(&windows);
    assert_eq!(world_of(&inspector.list_characters()), ready);
    inspector.wake_world(true, true).unwrap();
    assert_eq!(windows.starts(), (1, 0));
    gate.store(true, Ordering::SeqCst);
    at_rest(&inspector);
}

#[test]
fn no_restart_under_the_step() {
    let test = working();
    make_database(&test.temp);
    test.temp.file(STEP, "");
    log(&test.temp, STEP_SCHEMA.log, "SETUP 02 FINISHED\r\n", 3600);
    let may = |state: ProjectState| state.sleep.map(|sleep| (sleep.can_sleep, sleep.can_restart)).unwrap();
    let why = |inspector: &Inspector| inspector.inspect().sleep.unwrap().restart_closed;
    assert_eq!((may(test.inspector.inspect()), why(&test.inspector)), ((true, true), None));
    let gate = slow_step(&test.windows);
    assert_eq!(may(test.inspector.list_characters()), (true, false));
    assert_eq!(why(&test.inspector), Some(RestartClosed::Rights));
    assert_eq!(serde_json::to_value(RestartClosed::Rights).unwrap(), json!("rights"));
    let state = test.inspector.restart_world();
    assert_eq!((may(state), test.posts().len()), ((true, false), 0));
    gate.store(true, Ordering::SeqCst);
    at_rest(&test.inspector);
    assert_eq!((may(test.inspector.inspect()), why(&test.inspector)), ((true, true), None));
}

/// Its first seconds pass before it has taken any lock: the setup knows of it by the launcher itself.
#[test]
fn the_setup_waits_for_the_step() {
    for own_database in [true, false] {
        let (temp, windows, inspector) = world();
        if own_database {
            make_database(&temp);
        }
        let closed = || inspector.inspect().setup.unwrap().closed;
        assert_eq!(closed(), None);
        let gate = slow_step(&windows);
        let state = inspector.list_characters();
        assert_ne!(state.verdict.world, World::Updating, "it changes nothing of the server");
        assert_eq!(closed(), Some(Closed::Busy));
        let busy = Some(StepFailure::plain(FailureKind::Busy));
        assert_eq!(inspector.install_server(false, false, false, false, None).step_failure, busy);
        assert_eq!(inspector.repair_server(Work::Rebuild).step_failure, busy);
        assert_eq!(inspector.update_project(false, Some("main")).unwrap().step_failure, busy);
        assert!(windows.runs.lock().unwrap().is_empty());
        gate.store(true, Ordering::SeqCst);
        at_rest(&inspector);
        assert_eq!(closed(), None);
    }
}

/// And the other way round: whoever starts the world has the database first.
#[test]
fn the_step_waits_for_the_world() {
    let closed = |inspector: &Inspector, name: &str| {
        let state = inspector.list_characters();
        assert_eq!(state.step_failure.as_ref().map(|failure| failure.kind), Some(FailureKind::Closed), "{name}");
        let view = admins(state);
        assert_eq!((view.locked, view.work), (Some(RightsLock::Updating), None), "{name}");
    };
    let (temp, windows, inspector) = world();
    make_database(&temp);
    inspector.wake_world(true, true).unwrap();
    closed(&inspector, "asked to wake");
    windows.now(Scene::GameLoads);
    closed(&inspector, "the server loads");
    windows.now(Scene::Works);
    assert_eq!(admins(inspector.inspect()).locked, None, "beside a world that works the step does no harm");
    assert!(!windows.steps.lock().unwrap().iter().any(|step| step.file == STEP));

    // The start file by hand, before there is any server to be seen.
    let (temp, _windows, inspector) = world();
    let lock = hold(&temp.file(DATABASE_LOCK, ""));
    closed(&inspector, "the database is being started");
    // It is the lock of step 38 itself.
    let own = hold(&temp.file(LOCK, ""));
    assert_eq!(admins(inspector.inspect()).locked, None);
    drop((lock, own));
    assert_eq!(admins(inspector.inspect()).locked, None);
}

#[test]
fn why_it_did_not_come_out() {
    let (temp, windows, inspector) = world();
    answers(temp.path(), 60, &[person("Kain", false)]);
    let give = || {
        inspector.give_rights("Kain".into());
        at_rest(&inspector)
    };
    step_says(&windows, "SETUP 38 FAILED: the character is in the game", Vec::new());
    let view = give();
    let failure = view.failure.unwrap();
    assert_eq!((failure.kind, failure.details.as_deref()), (FailureKind::Failed, Some("SETUP 38 FAILED: the character is in the game")));
    assert_eq!((view.known, view.done), (KnownAdmin::No, None));
    windows.step_does(|_, _| Err(io::Error::other("no powershell")));
    assert_eq!(give().failure.unwrap().kind, FailureKind::NotStarted);
    windows.step_does(|_, _| Ok(End::TimedOut));
    assert_eq!(give().failure.unwrap().kind, FailureKind::TimedOut);
    // The log of another run says nothing about this one.
    windows.step_does(|_, _| Ok(End::Code(0)));
    assert!(give().failure.is_some());
    // The work is over even if the thread has fallen, and the next one that comes out takes the failure away.
    windows.step_does(|_, _| panic!("the test wants it"));
    assert_eq!(give().failure.unwrap().kind, FailureKind::Failed);
    step_says(&windows, "SETUP 38 FINISHED", vec![person("Kain", true)]);
    let view = give();
    assert_eq!((view.known, view.failure), (KnownAdmin::Yes, None));
    assert!(view.done.is_some());
}

#[test]
fn why_nothing_can_be_done() {
    let (temp, windows, inspector) = world();
    let press = |expected: RightsLock| {
        let state = inspector.list_characters();
        assert_eq!(state.step_failure.as_ref().map(|failure| failure.kind), Some(FailureKind::Closed));
        assert_eq!(admins(state).locked, Some(expected));
    };
    let update = hold(&temp.path().join(UPDATE));
    press(RightsLock::Updating);
    drop(update);
    assert_eq!(admins(inspector.inspect()).locked, None);
    fs::remove_file(temp.path().join(STEP)).unwrap();
    press(RightsLock::NoStep);
    assert_eq!(windows.steps.lock().unwrap().len(), 0);
}

#[test]
fn what_the_page_gets() {
    let (temp, _windows, inspector) = world();
    let view = || serde_json::to_value(inspector.inspect()).unwrap()["admins"].clone();
    let nothing = json!({"known": "unknown", "list": null, "work": null, "failure": null, "done": null, "locked": null});
    assert_eq!(view(), nothing);
    answers(temp.path(), 60, &[person("Kain", true)]);
    assert_eq!((view()["known"].clone(), view()["list"].clone()), (json!("yes"), json!([person("Kain", true)])));
    let word = |work: RightsWork| serde_json::to_value(work).unwrap();
    assert_eq!(word(RightsWork::List), json!({"kind": "list"}));
    assert_eq!(word(RightsWork::Give { name: "Kain".into() }), json!({"kind": "give", "name": "Kain"}));
    assert_eq!(word(RightsWork::Take { name: "Kain".into() }), json!({"kind": "take", "name": "Kain"}));
    assert_eq!(serde_json::to_value([RightsLock::NoStep, RightsLock::Updating]).unwrap(), json!(["noStep", "updating"]));
    assert_eq!(serde_json::to_value(KnownAdmin::No).unwrap(), "no");
}

/// The words both sides hold on to. Step 05 is not looked into: only its owner runs it, and its last line stands in this file.
#[test]
fn the_words_of_the_step() {
    let step = fs::read_to_string(Path::new(env!("CARGO_MANIFEST_DIR")).join(r"..\..\..").join(STEP)).unwrap();
    for word in [BAD_NAME, "'^[A-Za-z0-9]{1,35}\\z'", "38_admin_rights.lock", "Open-L2LocalDbLock"] {
        assert!(step.contains(word), "{word}");
    }
    for word in ["SETUP 38 FINISHED", "SETUP 38 FAILED: ", r"38_admin_rights.log", "38_admin_rights.json", "List", "Give", "Take"] {
        assert!(step.contains(word), "{word}");
    }
}
