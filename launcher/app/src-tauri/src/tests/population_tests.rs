// The bots of the world by the order of the player: what the two files beside the bots say, and step 39 by the commands of the page. The
// step is a stand-in: it writes the order and the log the way the real one does; the state is written as the module of the server does.

use std::fs;
use std::io;
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};

use serde_json::{json, Value};

use super::local_db_tests::make_database;
use super::sleeper_tests::{self, working};
use super::start_tests::{inspector, project, FakeWindows, Scene};
use super::step_lock_tests::{hold, BUILD, UPDATE};
use super::TempDir;
use crate::hidden_step::{End, FailureKind, StepFailure};
use crate::memory::GB;
use crate::population::{Population, PopulationLock, PopulationView, PopulationWork, Refusal, Waves, ACTIVE, ORDER, SERVER_JAR, STATE};
use crate::project::{Inspector, ProjectState};
use crate::repair_plan::Work;
use crate::setup_plan::{Closed, STEP_POPULATION};
use crate::step_tree::unix_ms;
use crate::verdict::{Action, World};
use crate::win_memory::Memory;

pub const SIXTY: Waves = Waves { bots: 60, first: 15, wave: 4, pause: 7 };
/// Ms: the start of the server that has written the state.
const STARTED: u64 = 1_798_539_300_000;

/// A time of a process as Windows tells it.
fn created(ms: u64) -> u64 {
    let created = 116_444_736_000_000_000 + ms * 10_000;
    assert_eq!(unix_ms(created), ms);
    created
}

pub fn order_text(id: &str, waves: Waves) -> String {
    let Waves { bots, first, wave, pause } = waves;
    json!({"format": 1, "id": id, "bots": bots, "first": first, "wave": wave, "pause": pause}).to_string()
}

fn cancel_text(id: &str) -> String {
    json!({"format": 1, "id": id, "bots": 0, "first": 0, "wave": 0, "pause": 0}).to_string()
}

/// The state of a world with nobody in it that has read `seen`, and `more` over it.
fn told(seen: Value, more: Value) -> String {
    let mut state = json!({
        "format": 1, "started": STARTED, "seen": seen, "waiting": null, "refused": null, "bots": 0, "plan": null, "ours": null,
    });
    for (key, value) in more.as_object().unwrap() {
        state[key] = value.clone();
    }
    state.to_string()
}

fn waits() -> Value {
    json!({"waiting": {"id": "one", "bots": 60, "first": 15, "wave": 4, "pause": 7, "minutes": 119}})
}

fn plan(by: &str) -> Value {
    json!({"bots": 17, "plan": {"by": by, "created": 17, "all": 60, "end": 1_798_546_500_000_u64}})
}

/// A world that is set up and sleeps; it has never worked.
fn world() -> (TempDir, Arc<FakeWindows>, Arc<Inspector>) {
    let (temp, windows) = (project(), FakeWindows::new(Scene::Nothing));
    prepared(&temp);
    let inspector = inspector(&temp, &windows);
    (temp, windows, inspector)
}

fn prepared(temp: &TempDir) {
    temp.file(STEP_POPULATION.file, "");
    temp.file(SERVER_JAR, "");
}

pub fn population(state: ProjectState) -> PopulationView {
    state.population.expect("there is a project")
}

fn seen(inspector: &Inspector) -> Population {
    population(inspector.inspect()).state
}

/// Looks until the step is over.
pub fn at_rest(inspector: &Inspector) -> PopulationView {
    let begun = Instant::now();
    loop {
        let view = population(inspector.inspect());
        if view.work.is_none() {
            return view;
        }
        assert!(begun.elapsed() < Duration::from_secs(20));
        std::thread::sleep(Duration::from_millis(3));
    }
}

/// Step 39 that ends well: `id` - of the order it places.
pub fn places(root: &Path, args: &[String], id: &str) {
    let number = |key: &str| args.iter().position(|arg| arg == key).map(|at| args[at + 1].parse().unwrap());
    let order = match args {
        [cancel] => {
            assert_eq!(cancel, "-Cancel");
            cancel_text(id)
        }
        _ => {
            let [Some(bots), Some(first), Some(wave), Some(pause)] = ["-Bots", "-First", "-Wave", "-Pause"].map(number) else { panic!("{args:?}") };
            assert_eq!(args.len(), 8);
            order_text(id, Waves { bots, first, wave, pause })
        }
    };
    fs::create_dir_all(root.join(ORDER).parent().unwrap()).unwrap();
    fs::write(root.join(ORDER), order).unwrap();
    fs::write(root.join(STEP_POPULATION.log), "x\r\nSETUP 39 FINISHED\r\n").unwrap();
}

/// Every line of the table of the contract that tells of a world that sleeps, or of one the module of this version works in.
#[test]
fn what_the_files_say() {
    let (temp, _windows, inspector) = world();
    let one = order_text("one", SIXTY);
    let waiting = Population::Waiting { order: SIXTY };
    let ordered = Population::Ordered { order: SIXTY, goes: false };
    let goes = |ours| Population::Goes { created: 17, all: 60, end: 1_798_546_500_000, ours };
    let settled = Population::Settled { bots: 60 };
    let sixty = json!({"bots": 60});
    let none = json!({});
    let ours = json!({"ours": {"id": "one", "startMs": 5}});
    type Case = (&'static str, Option<String>, Option<String>, Population);
    let cases: Vec<Case> = vec![
        ("never worked", None, None, Population::Empty),
        ("never worked, ordered", Some(one.clone()), None, ordered.clone()),
        ("never worked, ordered and cancelled", Some(cancel_text("two")), None, Population::Empty),
        ("worked, nothing ordered", None, Some(told(Value::Null, none.clone())), Population::Empty),
        ("not read yet", Some(one.clone()), Some(told(Value::Null, none.clone())), ordered.clone()),
        ("not read yet, another was", Some(order_text("two", SIXTY)), Some(told(json!("one"), none.clone())), ordered.clone()),
        ("a new one over the one that waits", Some(order_text("two", SIXTY)), Some(told(json!("one"), waits())), ordered),
        ("read", Some(one.clone()), Some(told(json!("one"), waits())), waiting.clone()),
        ("read, and its file is gone", None, Some(told(json!("one"), waits())), waiting.clone()),
        ("cancelled before the login", Some(cancel_text("two")), Some(told(json!("one"), waits())), Population::Stopping),
        ("the cancel is read", Some(cancel_text("two")), Some(told(json!("two"), none.clone())), Population::Empty),
        ("a cancel of nothing", Some(cancel_text("two")), Some(told(json!("one"), none.clone())), Population::Empty),
        ("a cancel among the settled", Some(cancel_text("two")), Some(told(json!("one"), sixty.clone())), settled.clone()),
        ("they come", Some(one.clone()), Some(told(json!("one"), plan("order"))), goes(true)),
        ("they come by the word of the administrator", None, Some(told(Value::Null, plan("gm"))), goes(false)),
        ("stopped", Some(cancel_text("two")), Some(told(json!("one"), plan("order"))), Population::Stopping),
        ("all are here", Some(one.clone()), Some(told(json!("one"), sixty)), settled),
        // The world was wiped, and the order of before it is not made a second time.
        ("read long ago", Some(one.clone()), Some(told(json!("one"), ours)), Population::Empty),
    ];
    let count = cases.len();
    for (name, order, state, expected) in cases {
        for (file, text) in [(ORDER, order), (STATE, state)] {
            match text {
                Some(text) => drop(temp.file(file, text)),
                None => drop(fs::remove_file(temp.path().join(file))),
            }
        }
        let view = population(inspector.inspect());
        assert_eq!((view.state, view.refused, view.locked), (expected, None, None), "{name}");
    }
    assert_eq!(count, 18);
    // The step has written the order, and the server reads it seconds later.
    temp.file(ORDER, &one);
    temp.file(STATE, told(Value::Null, json!({})));
    assert!(matches!(seen(&inspector), Population::Ordered { .. }));
    temp.file(STATE, told(json!("one"), waits()));
    assert_eq!(seen(&inspector), waiting);
}

/// The module of this version takes an order over the bots of a world, and says so; the plan itself counts only the bots it brings.
#[test]
fn more_bots_for_a_world_that_has_some() {
    let (temp, _windows, inspector) = world();
    let hundred = Waves { bots: 100, ..SIXTY };
    let end = 1_798_546_500_000_u64;
    let over = |by: &str, more: Value| {
        let mut state = json!({
            "adds": true, "bots": 37, "plan": {"by": by, "created": 17, "all": 40, "end": end}, "ours": {"id": "one", "startMs": 5, "there": 20},
        });
        for (key, value) in more.as_object().unwrap() {
            state[key] = value.clone();
        }
        told(json!("one"), state)
    };
    let look = |order: Option<String>, state: String| {
        match order {
            Some(order) => drop(temp.file(ORDER, order)),
            None => drop(fs::remove_file(temp.path().join(ORDER))),
        }
        temp.file(STATE, state);
        let view = population(inspector.inspect());
        (view.state, view.adds, view.there, view.above)
    };
    let goes = |created, all, ours| Population::Goes { created, all, end, ours };
    let ordered = |goes| Population::Ordered { order: hundred, goes };
    let settled = json!({"adds": true, "bots": 60});
    let two = || Some(order_text("two", hundred));
    assert_eq!(look(None, over("order", json!({}))), (goes(37, 60, true), true, 37, 60), "20 were there, 17 of 40 have come");
    assert_eq!(look(None, over("order", json!({"ours": {"id": "one", "startMs": 5}}))), (goes(17, 40, true), true, 37, 40), "nobody was there");
    assert_eq!(look(None, over("order", json!({"bots": 75}))), (goes(37, 60, true), true, 75, 75), "the administrator has added some");
    assert_eq!(look(None, over("gm", json!({}))), (goes(17, 40, false), true, 37, 37), "a plan of the administrator, after one of ours");
    assert_eq!(look(two(), over("order", json!({}))), (ordered(true), true, 37, 60), "a cancel would stop those that come");
    assert_eq!(look(two(), over("gm", json!({}))), (ordered(false), true, 37, 37));
    assert_eq!(look(two(), told(json!("one"), settled.clone())), (ordered(false), true, 60, 60));
    assert_eq!(look(Some(cancel_text("two")), over("order", json!({}))), (Population::Stopping, true, 37, 60));
    assert_eq!(look(Some(cancel_text("two")), told(json!("one"), settled.clone())), (Population::Settled { bots: 60 }, true, 60, 60), "nothing comes: only the order is taken back");
    let mut waiting = settled;
    waiting["waiting"] = json!({"id": "two", "bots": 100, "first": 15, "wave": 4, "pause": 7, "minutes": 63, "there": 60});
    assert_eq!(look(two(), told(json!("two"), waiting)), (Population::Waiting { order: hundred }, true, 60, 60));
    // A module of before it, and a world nothing is told of.
    assert_eq!(look(None, told(json!("one"), json!({"bots": 60}))), (Population::Settled { bots: 60 }, false, 60, 60));
    assert_eq!(look(None, "{".into()), (Population::Unknown, false, 0, 0));
    assert_eq!(look(None, over("order", json!({"plan": {"by": "order", "created": 1, "all": u32::MAX, "end": end}}))).3, u32::MAX);
    let module = fs::read_to_string(Path::new(env!("CARGO_MANIFEST_DIR")).ancestors().nth(3).unwrap().join(r"src\aibots\AiPopulation.java")).unwrap();
    for word in ["root.put(\"adds\", true);", "ours.put(\"there\", _ours.there());", "plan.put(\"by\", mine(running) ? \"order\" : \"gm\");"] {
        assert!(module.contains(word), "{word}");
    }
}

/// Bots of a world nobody has counted: "no bots" would be a lie.
#[test]
fn a_world_of_before_this_version() {
    let (temp, _windows, inspector) = world();
    temp.file(ACTIVE, "Kain\r\n");
    assert_eq!(seen(&inspector), Population::Unknown);
    temp.file(STATE, told(Value::Null, json!({"bots": 1})));
    assert_eq!(seen(&inspector), Population::Settled { bots: 1 });
}

#[test]
fn files_that_are_not_understood() {
    let (temp, _windows, inspector) = world();
    let good = told(json!("one"), json!({"bots": 60}));
    let strange = |key: &str, value: Value| {
        let mut state: Value = serde_json::from_str(&good).unwrap();
        state[key] = value;
        state.to_string()
    };
    let states = [
        String::new(),
        "{".into(),
        "null".into(),
        "[]".into(),
        "\u{0}\u{0}".into(),
        good[..good.len() / 2].into(),
        strange("format", json!(2)),
        strange("format", Value::Null),
        strange("bots", json!(-1)),
        strange("bots", json!("60")),
        strange("started", Value::Null),
        strange("plan", json!({"by": "order"})),
        strange("waiting", json!("one")),
    ];
    for text in states {
        temp.file(STATE, &text);
        // Whether it has read the order is not known either.
        for order in [order_text("one", SIXTY), cancel_text("two")] {
            temp.file(ORDER, order);
            let view = population(inspector.inspect());
            assert_eq!((view.state, view.refused), (Population::Unknown, None), "{text}");
        }
    }
    let orders = [
        String::new(),
        "{".into(),
        "[]".into(),
        order_text("two", SIXTY).replace("\"format\":1", "\"format\":2"),
        order_text("two", SIXTY).replace("\"id\"", "\"di\""),
        order_text("two", SIXTY).replace("60", "\"60\""),
    ];
    for text in orders {
        temp.file(ORDER, &text);
        // What the server says goes before a file that says nothing.
        temp.file(STATE, &good);
        assert_eq!(seen(&inspector), Population::Settled { bots: 60 }, "{text}");
        temp.file(STATE, told(Value::Null, json!({})));
        assert_eq!(seen(&inspector), Population::Empty, "{text}");
        fs::remove_file(temp.path().join(STATE)).unwrap();
        assert_eq!(seen(&inspector), Population::Unknown, "{text}");
    }
    // Numbers no server takes: the order is not on its way.
    temp.file(ORDER, order_text("two", Waves { bots: 501, ..SIXTY }));
    temp.file(STATE, told(Value::Null, json!({})));
    assert_eq!(seen(&inspector), Population::Empty);
}

/// The module begins a broken state anew at the next start of the world and does not carry out the order that lies there: it takes the id
/// for a read one, or refuses a file without one. Neither may look like an order that is on its way for ever.
#[test]
fn a_broken_state_begun_anew() {
    let (temp, _windows, inspector) = world();
    temp.file(ORDER, order_text("one", SIXTY));
    temp.file(STATE, "{");
    assert_eq!(seen(&inspector), Population::Unknown);
    temp.file(STATE, told(json!("one"), json!({})));
    let view = population(inspector.inspect());
    assert_eq!((view.state, view.refused, view.locked), (Population::Empty, None, None), "it can be ordered again");
    temp.file(ORDER, "{");
    temp.file(STATE, told(Value::Null, json!({"refused": {"id": "", "why": "format"}})));
    let view = population(inspector.inspect());
    assert_eq!((view.state, view.refused), (Population::Empty, Some(Refusal::Format)));
}

#[test]
fn the_order_was_not_taken() {
    let (temp, _windows, inspector) = world();
    let refused = |id: &str, why: &str| told(json!("one"), json!({"bots": 3, "refused": {"id": id, "why": why}}));
    let words = [
        ("format", Some(Refusal::Format)),
        ("numbers", Some(Refusal::Numbers)),
        ("bots", Some(Refusal::Bots)),
        ("late", Some(Refusal::Late)),
        ("gm", Some(Refusal::Gm)),
        ("a new word", None),
    ];
    for (why, expected) in words {
        temp.file(ORDER, order_text("one", SIXTY));
        temp.file(STATE, refused("one", why));
        let view = population(inspector.inspect());
        assert_eq!((view.state, view.refused), (Population::Settled { bots: 3 }, expected), "{why}");
        assert!(expected.is_none_or(|refusal| serde_json::to_value(refusal).unwrap() == why));
        // Of an order of long ago, of one that is not there any more, of one before a file nobody can read.
        temp.file(ORDER, order_text("two", SIXTY));
        assert_eq!(population(inspector.inspect()).refused, None);
        fs::remove_file(temp.path().join(ORDER)).unwrap();
        assert_eq!(population(inspector.inspect()).refused, None);
        temp.file(ORDER, "{");
        assert_eq!(population(inspector.inspect()).refused, None);
    }
    // The module could not make out the id: that is the file that lies there, if its id is nothing for us either.
    temp.file(STATE, refused("", "format"));
    let nameless = json!({"format": 1, "bots": 60}).to_string();
    let long = "a".repeat(41);
    for text in ["", "{", "[]", &nameless, &order_text("", SIXTY), &order_text("one two", SIXTY), &order_text(&long, SIXTY)] {
        temp.file(ORDER, text);
        assert_eq!(population(inspector.inspect()).refused, Some(Refusal::Format), "{text}");
    }
    // The player has ordered anew since: that one is on its way.
    temp.file(ORDER, order_text("two", SIXTY));
    let view = population(inspector.inspect());
    assert_eq!((view.state, view.refused), (Population::Ordered { order: SIXTY, goes: false }, None));
    fs::remove_file(temp.path().join(ORDER)).unwrap();
    assert_eq!(population(inspector.inspect()).refused, None);
    // The id is whole and the rest is not.
    for (text, why, expected) in [
        (order_text("two", SIXTY).replace("\"format\":1", "\"format\":2"), "format", Refusal::Format),
        (order_text("two", SIXTY).replace("60", "\"60\""), "numbers", Refusal::Numbers),
    ] {
        temp.file(ORDER, text);
        temp.file(STATE, told(json!("two"), json!({"bots": 3, "refused": {"id": "two", "why": why}})));
        let view = population(inspector.inspect());
        assert_eq!((view.state, view.refused), (Population::Settled { bots: 3 }, Some(expected)), "{why}");
    }
    // The administrator was first; the refusal alone tells that the order was read.
    let mut state: Value = serde_json::from_str(&told(Value::Null, plan("gm"))).unwrap();
    state["refused"] = json!({"id": "one", "why": "gm"});
    temp.file(ORDER, order_text("one", SIXTY));
    temp.file(STATE, state.to_string());
    let view = population(inspector.inspect());
    assert!(matches!(view.state, Population::Goes { ours: false, .. }) && view.refused == Some(Refusal::Gm), "{view:?}");
}

/// The server works, and what it should have told at its start is not there, or is of a server before it.
#[test]
fn a_server_of_an_older_build() {
    let test = working();
    prepared(&test.temp);
    let begins = |ms: u64| {
        test.windows.created.lock().unwrap().insert(sleeper_tests::GAME, created(ms));
    };
    begins(STARTED);
    assert_eq!(seen(&test.inspector), Population::OldBuild);
    test.temp.file(ORDER, order_text("one", SIXTY));
    assert_eq!(seen(&test.inspector), Population::OldBuild, "nobody will read it");
    test.temp.file(ACTIVE, "Kain\r\n");
    assert_eq!(seen(&test.inspector), Population::OldBuild);

    // Its own start is a little later than that of its process; the clocks may differ by a little too.
    test.temp.file(STATE, told(json!("one"), waits()));
    for (begun, is_old) in [(STARTED - 300, false), (STARTED, false), (STARTED + 1500, false), (STARTED + 2500, true), (STARTED + 90_000, true)] {
        begins(begun);
        assert_eq!(seen(&test.inspector) == Population::OldBuild, is_old, "{begun}");
    }
    // Windows does not tell when it began, or the list is closed: that is no ground for such words.
    test.windows.created.lock().unwrap().clear();
    assert!(matches!(seen(&test.inspector), Population::Waiting { .. }));
    begins(STARTED + 90_000);
    test.windows.lists(|| Err(io::Error::from_raw_os_error(5)));
    assert!(matches!(seen(&test.inspector), Population::Waiting { .. }));
}

/// The server on the port is of another folder of the game: this world sleeps.
#[test]
fn the_server_of_another_folder() {
    let (temp, windows, inspector) = world();
    windows.now(Scene::Works);
    windows.created.lock().unwrap().insert(1, created(STARTED + 90_000));
    assert_eq!(seen(&inspector), Population::Empty);
    temp.file(STATE, told(json!("one"), waits()));
    assert!(matches!(seen(&inspector), Population::Waiting { .. }));
}

#[test]
fn how_many_the_memory_carries() {
    let (temp, windows, inspector) = world();
    for (words, most) in [
        ("-server -Xmx4g -Xms2g", Some(150)),
        ("-Xmx8g", Some(390)),
        ("-Xmx2560m", Some(60)),
        // Less than nobody there is not.
        ("-Xmx1g", Some(0)),
        ("-Xmx64m", Some(0)),
        ("-server", None),
        ("-Xmxmuch", None),
    ] {
        temp.file(r"server\game\java.cfg", words);
        assert_eq!(population(inspector.inspect()).most, most, "{words}");
    }
    fs::remove_file(temp.path().join(r"server\game\java.cfg")).unwrap();
    assert_eq!(population(inspector.inspect()).most, None);
    // There is no server yet: as many as the one that will be made carries.
    fs::remove_dir_all(temp.path().join("server")).unwrap();
    for (computer, most) in [(Some(64 * GB), 270), (Some(159 * GB / 10), 270), (Some(12 * GB), 150), (None, 150)] {
        *windows.computer.lock().unwrap() = computer.map(|total| Memory { total, free: GB });
        assert_eq!(population(inspector.inspect()).most, Some(most), "{computer:?}");
    }
}

/// The numbers of the step and of the module, and four that are lawful at the bounds.
#[test]
fn the_bounds() {
    let good = [
        SIXTY,
        Waves { first: 0, ..SIXTY },
        Waves { bots: 1, first: 0, wave: 1, pause: 1 },
        Waves { bots: 500, first: 50, wave: 20, pause: 60 },
    ];
    assert!(good.iter().all(Waves::fits));
    let bad = [
        Waves { bots: 0, ..SIXTY },
        Waves { bots: 501, ..SIXTY },
        Waves { first: 51, ..SIXTY },
        Waves { wave: 0, ..SIXTY },
        Waves { wave: 21, ..SIXTY },
        Waves { pause: 0, ..SIXTY },
        Waves { pause: 61, ..SIXTY },
        Waves { bots: u32::MAX, ..SIXTY },
    ];
    let (_temp, windows, inspector) = world();
    for waves in bad {
        assert!(!waves.fits(), "{waves:?}");
        let state = inspector.order_population(waves);
        assert_eq!(state.step_failure, Some(StepFailure::plain(FailureKind::Closed)), "{waves:?}");
        assert_eq!(population(state).work, None);
    }
    assert_eq!(windows.steps.lock().unwrap().len(), 0);

    let root = Path::new(env!("CARGO_MANIFEST_DIR")).ancestors().nth(3).unwrap();
    let step = fs::read_to_string(root.join(STEP_POPULATION.file)).unwrap();
    assert!(step.contains("$Bounds = [ordered]@{ Bots = @(0, 500); First = @(0, 50); Wave = @(1, 20); Pause = @(1, 60) }"));
    // What the page translates, and the file the step writes before it takes the place of the order.
    for word in [
        "'the server is not set up'",
        "'the bots are of an older build'",
        "'the world is being changed'",
        "'the numbers are out of range'",
        "'step 39 already runs'",
        "Write-SafeText $OrderFile",
    ] {
        assert!(step.contains(word), "{word}");
    }
    for word in ["SETUP 39 FINISHED", "SETUP 39 FAILED: ", "population_order.json", "[switch]$Cancel", r"logs\39_population.log", r"logs\39_population.lock"] {
        assert!(step.contains(word), "{word}");
    }
}

#[test]
fn an_order_and_a_cancel() {
    let (_temp, windows, inspector) = world();
    let gate = Arc::new(AtomicBool::new(false));
    let opens = gate.clone();
    windows.step_does(move |root, step| {
        while !opens.load(Ordering::SeqCst) {
            std::thread::sleep(Duration::from_millis(1));
        }
        places(root, &step.args, if step.args.len() == 1 { "two" } else { "one" });
        Ok(End::Code(0))
    });
    // Nobody at once is a lawful wish.
    let waves = Waves { first: 0, ..SIXTY };
    let state = inspector.order_population(waves);
    assert_eq!(state.step_failure, None);
    let view = population(state);
    assert_eq!((view.state, view.work, view.locked), (Population::Empty, Some(PopulationWork::Order), None));
    // The second press, and the other button, while the step works.
    assert_eq!(population(inspector.order_population(SIXTY)).work, Some(PopulationWork::Order));
    assert_eq!(population(inspector.cancel_population()).work, Some(PopulationWork::Order));
    gate.store(true, Ordering::SeqCst);
    let view = at_rest(&inspector);
    assert_eq!((view.state, view.failure), (Population::Ordered { order: waves, goes: false }, None));
    gate.store(false, Ordering::SeqCst);
    assert_eq!(population(inspector.cancel_population()).work, Some(PopulationWork::Cancel));
    gate.store(true, Ordering::SeqCst);
    let view = at_rest(&inspector);
    assert_eq!((view.state, view.failure), (Population::Empty, None), "nobody has read it, and there is nothing to stop");
    let steps = windows.steps.lock().unwrap();
    let args: Vec<_> = steps.iter().map(|step| (step.file, step.args.join(" "))).collect();
    let file = STEP_POPULATION.file;
    assert_eq!(args, [(file, "-Bots 60 -First 0 -Wave 4 -Pause 7".to_string()), (file, "-Cancel".to_string())]);
}

/// Step 39 asks no database: the world is woken beside it, and it works beside a world that wakes.
#[test]
fn the_world_does_not_wait_for_it() {
    let (temp, windows, inspector) = world();
    make_database(&temp);
    let gate = Arc::new(AtomicBool::new(false));
    let opens = gate.clone();
    windows.step_does(move |root, step| {
        if step.file == STEP_POPULATION.file {
            while !opens.load(Ordering::SeqCst) {
                std::thread::sleep(Duration::from_millis(1));
            }
            places(root, &step.args, "one");
        }
        Ok(End::Code(0))
    });
    let state = inspector.order_population(SIXTY);
    assert_eq!(state.verdict.action, Some(Action::Wake));
    // The works of the setup do: they would move or replace what it writes beside.
    assert_eq!(state.setup.unwrap().closed, Some(Closed::Busy));
    assert_eq!(inspector.repair_server(Work::Rebuild).step_failure, Some(StepFailure::plain(FailureKind::Busy)));
    let state = inspector.wake_world(true, true).unwrap();
    assert_eq!((state.verdict.world, windows.starts()), (World::Starting, (1, 0)));
    assert_eq!(population(state).work, Some(PopulationWork::Order));
    gate.store(true, Ordering::SeqCst);
    assert_eq!(at_rest(&inspector).failure, None);
    assert_eq!(inspector.cancel_population().step_failure, None);
    assert_eq!(at_rest(&inspector).failure, None);
    let root = Path::new(env!("CARGO_MANIFEST_DIR")).ancestors().nth(3).unwrap();
    assert!(!fs::read_to_string(root.join(STEP_POPULATION.file)).unwrap().contains("Open-L2LocalDbLock"));
}

#[test]
fn a_step_that_fails() {
    let (temp, windows, inspector) = world();
    const REASON: &str = "SETUP 39 FAILED: the bots are of an older build: build it. Nothing was changed.";
    windows.step_does(|root, _| {
        fs::write(root.join(STEP_POPULATION.log), format!("x\r\n{REASON}\r\n")).unwrap();
        Ok(End::Code(1))
    });
    inspector.order_population(SIXTY);
    let view = at_rest(&inspector);
    assert_eq!(view.failure, Some(StepFailure { kind: FailureKind::Failed, details: Some(REASON.into()) }));
    assert_eq!(view.state, Population::Empty);
    // It is told until the next press.
    assert!(population(inspector.inspect()).failure.is_some());
    // The same step in a window: ours says so on its screen alone.
    windows.step_does(|_, _| Ok(End::Code(1)));
    let lock = hold(&temp.file(r"setup\logs\39_population.lock", ""));
    inspector.order_population(SIXTY);
    assert_eq!(at_rest(&inspector).failure, Some(StepFailure::plain(FailureKind::Busy)));
    // That one writes its lines meanwhile, and may come to its good end before ours is looked at.
    let writes = |words: &'static str| {
        windows.step_does(move |root, _| {
            fs::write(root.join(STEP_POPULATION.log), words).unwrap();
            Ok(End::Code(1))
        });
        inspector.order_population(SIXTY);
        at_rest(&inspector).failure
    };
    assert_eq!(writes("Placing the order\r\n"), Some(StepFailure::plain(FailureKind::Busy)));
    drop(lock);
    assert_eq!(writes("Placing it\r\nSETUP 39 FINISHED\r\n"), Some(StepFailure::plain(FailureKind::Busy)));
    assert_eq!(writes("Placing the order of now\r\n").unwrap().kind, FailureKind::Failed);
    windows.step_does(|_, _| panic!("a step that breaks its thread"));
    inspector.cancel_population();
    assert_eq!(at_rest(&inspector).failure, Some(StepFailure::plain(FailureKind::Failed)));
    windows.step_does(|root, step| {
        places(root, &step.args, "one");
        Ok(End::Code(0))
    });
    inspector.order_population(SIXTY);
    assert_eq!(at_rest(&inspector).failure, None);
}

#[test]
fn when_it_is_closed() {
    let closed = |inspector: &Inspector, lock: PopulationLock| {
        assert_eq!(population(inspector.inspect()).locked, Some(lock));
        for state in [inspector.order_population(SIXTY), inspector.cancel_population()] {
            assert_eq!(state.step_failure, Some(StepFailure::plain(FailureKind::Closed)), "{lock:?}");
        }
    };
    let (temp, windows, inspector) = world();
    for file in [BUILD, UPDATE, r"setup\logs\35_world_reset.lock"] {
        let lock = hold(&temp.file(file, ""));
        closed(&inspector, PopulationLock::Updating);
        drop(lock);
    }
    assert_eq!(population(inspector.inspect()).locked, None);
    fs::remove_file(temp.path().join(SERVER_JAR)).unwrap();
    closed(&inspector, PopulationLock::NotInstalled);
    temp.file(SERVER_JAR, "");
    fs::remove_dir_all(temp.path().join(r"server\game\data\aibots")).unwrap();
    closed(&inspector, PopulationLock::NotInstalled);
    fs::remove_file(temp.path().join(STEP_POPULATION.file)).unwrap();
    closed(&inspector, PopulationLock::NoStep);
    assert_eq!(windows.steps.lock().unwrap().len(), 0);

    let nowhere = Inspector::new("0", Some(temp.folder("empty")), Default::default(), windows);
    assert_eq!(nowhere.inspect().population, None);
    assert_eq!(nowhere.order_population(SIXTY).population, None);
}

/// As the page reads it.
#[test]
fn the_words_of_the_answer() {
    let of = |state: Population| serde_json::to_value(state).unwrap();
    let waves = json!({"bots": 60, "first": 15, "wave": 4, "pause": 7});
    assert_eq!(of(Population::Empty), json!({"kind": "empty"}));
    assert_eq!(of(Population::Unknown), json!({"kind": "unknown"}));
    assert_eq!(of(Population::OldBuild), json!({"kind": "oldBuild"}));
    assert_eq!(of(Population::Ordered { order: SIXTY, goes: false }), json!({"kind": "ordered", "order": waves, "goes": false}));
    assert_eq!(of(Population::Waiting { order: SIXTY }), json!({"kind": "waiting", "order": waves}));
    let goes = Population::Goes { created: 1, all: 60, end: 9, ours: false };
    assert_eq!(of(goes), json!({"kind": "goes", "created": 1, "all": 60, "end": 9, "ours": false}));
    assert_eq!(of(Population::Stopping), json!({"kind": "stopping"}));
    assert_eq!(of(Population::Settled { bots: 60 }), json!({"kind": "settled", "bots": 60}));
    let view = PopulationView {
        state: Population::Empty,
        adds: true,
        there: 3,
        above: 60,
        refused: Some(Refusal::Late),
        most: Some(0),
        work: Some(PopulationWork::Cancel),
        failure: None,
        locked: Some(PopulationLock::NotInstalled),
    };
    let expected = json!({"state": {"kind": "empty"}, "adds": true, "there": 3, "above": 60, "refused": "late", "most": 0, "work": "cancel", "failure": null, "locked": "notInstalled"});
    assert_eq!(serde_json::to_value(view).unwrap(), expected);
    let words = [PopulationLock::NoStep, PopulationLock::Updating].map(|lock| serde_json::to_value(lock).unwrap());
    assert_eq!((words, serde_json::to_value(PopulationWork::Order).unwrap()), ([json!("noStep"), json!("updating")], json!("order")));
}
