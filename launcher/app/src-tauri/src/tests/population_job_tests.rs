// The order for the bots as the last stage of the server in an installation: it goes well, it fails, the launcher is closed before it, in
// it and after it. The steps are stand-ins (setup_job_tests.rs, takeover_tests.rs).

use std::fs;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::Duration;

use serde_json::{json, Value};

use super::population_tests::{at_rest, places, population, SIXTY};
use super::setup_job_tests::{finishes, makes, new_folder, numbers, open_gate, setup, states, to_the_end, Stub};
use super::start_tests::FakeWindows;
use super::takeover_tests::{over, Desk};
use super::TempDir;
use crate::hidden_step::{End, FailureKind, StepFailure};
use crate::population::{Population, PopulationLock, Waves, ORDER, SERVER_JAR};
use crate::project::Inspector;
use crate::job_end::settle;
use crate::setup_job::{Fallen, JobResult};
use crate::setup_plan::StageId::{self, Bots, Core, Database, LlmCuda, Schema};
use crate::setup_plan::{runs_of, runs_with, usual_seconds, JobKind, STEP_POPULATION};
use crate::setup_progress::StageState::{Done, Failed, Running, Skipped, Waiting};

const REASON: &str = "SETUP 39 FAILED: the numbers are out of range: x. Nothing was changed.";
const NOT_PLACED: Population = Population::Empty;

fn ordered() -> Population {
    Population::Ordered { order: SIXTY, goes: false }
}

fn why(kind: FailureKind, details: Option<&str>) -> StepFailure {
    StepFailure { kind, details: details.map(str::to_string) }
}

fn not_placed(details: Option<&str>) -> Fallen {
    Fallen { stage: StageId::Population, failure: why(FailureKind::Failed, details) }
}

/// A folder unpacked a moment ago, of a version with step 39.
fn folder() -> (TempDir, Arc<FakeWindows>, Arc<Inspector>) {
    let (temp, windows, inspector) = new_folder();
    temp.file(STEP_POPULATION.file, "");
    (temp, windows, inspector)
}

/// Every step ends well; step 39 waits for the gate and ends with `fails`.
fn steps(windows: &FakeWindows, gate: Arc<AtomicBool>, fails: bool) {
    windows.goes(move |root, run, screen| {
        finishes(root, run, screen);
        makes(root, run);
        if run.step.number == "09" {
            fs::create_dir_all(root.join(r"server\libs")).unwrap();
            fs::write(root.join(SERVER_JAR), "").unwrap();
        }
        if run.step.number != "39" {
            return Ok(Box::new(Stub { gate: open_gate(), code: 0 }));
        }
        if fails {
            for file in [screen.to_path_buf(), root.join(run.step.log)] {
                fs::write(file, format!("x\r\n{REASON}\r\n")).unwrap();
            }
        } else {
            places(root, &run.args, "one");
        }
        Ok(Box::new(Stub { gate: gate.clone(), code: i32::from(fails) }))
    });
}

#[test]
fn the_last_stage_of_the_server() {
    let (temp, windows, inspector) = folder();
    let gate = Arc::new(AtomicBool::new(false));
    steps(&windows, gate.clone(), false);
    let before = population(inspector.inspect());
    assert_eq!((before.state, before.locked, before.most), (NOT_PLACED, Some(PopulationLock::NotInstalled), Some(270)));
    assert!(!setup(&inspector).install.stages.contains(&StageId::Population), "it is asked for by the player alone");
    let state = inspector.install_server(false, true, false, false, Some(SIXTY));
    assert_eq!(state.step_failure, None);
    let stages: Vec<_> = state.setup.as_ref().unwrap().job.as_ref().unwrap().stages.iter().map(|stage| stage.id).collect();
    assert_eq!(stages, [Core, Database, Schema, Bots, StageId::Population, LlmCuda]);
    assert_eq!(serde_json::to_value(StageId::Population).unwrap(), "population");
    // The server is not left alone before the order is placed.
    while numbers(&windows).last() != Some(&"39") {
        assert!(!setup(&inspector).job.unwrap().background);
        std::thread::sleep(Duration::from_millis(2));
    }
    assert_eq!(population(inspector.inspect()).locked, Some(PopulationLock::Updating));
    assert_eq!(serde_json::to_value(setup(&inspector).job.unwrap().now.phase).unwrap(), "population");
    gate.store(true, Ordering::SeqCst);
    let end = to_the_end(&inspector);
    assert_eq!((&end.result, end.population), (&JobResult::Done { changed: true }, None));
    assert_eq!(states(&end), [Core, Database, Schema, Bots, StageId::Population, LlmCuda].map(|stage| (stage, Done)));
    assert_eq!(numbers(&windows), ["01", "32", "02", "09", "39", "08"]);
    assert_eq!(windows.runs.lock().unwrap()[4].args, ["-Bots", "60", "-First", "15", "-Wave", "4", "-Pause", "7"]);
    let view = population(inspector.inspect());
    assert_eq!((view.state, view.failure, view.locked), (ordered(), None, None));
    drop(temp);
}

/// The world is whole, and what comes beside the server is downloaded all the same.
#[test]
fn it_fails() {
    for llm in [true, false] {
        let (_temp, windows, inspector) = folder();
        steps(&windows, open_gate(), true);
        inspector.install_server(false, llm, false, false, Some(SIXTY));
        let end = to_the_end(&inspector);
        assert_eq!((&end.result, &end.also[..]), (&JobResult::Done { changed: true }, &[not_placed(Some(REASON))][..]));
        assert_eq!(states(&end)[3..5], [(Bots, Done), (StageId::Population, Failed)]);
        assert_eq!(states(&end).get(5), llm.then_some(&(LlmCuda, Done)));
        let view = population(inspector.inspect());
        assert_eq!((view.state, view.failure), (NOT_PLACED, Some(why(FailureKind::Failed, Some(REASON)))));
        assert_eq!(view.work, None);
        // The player orders them by the button after that: the words about the first order are over, the rest of the end stays.
        windows.step_does(|root, step| {
            places(root, &step.args, "two");
            Ok(End::Code(0))
        });
        inspector.order_population(SIXTY);
        assert_eq!(at_rest(&inspector).state, ordered());
        let last = setup(&inspector).last.unwrap();
        assert_eq!((last.also, last.result, last.stages), (vec![], end.result, end.stages));
    }
    // The version of the project has lost its step meanwhile.
    let (temp, windows, inspector) = new_folder();
    steps(&windows, open_gate(), false);
    inspector.install_server(false, false, false, false, Some(SIXTY));
    assert_eq!(to_the_end(&inspector).result, JobResult::Done { changed: true });
    let failure = why(FailureKind::NoStep, Some(STEP_POPULATION.file));
    assert_eq!(population(inspector.inspect()).failure, Some(failure.clone()));
    assert_eq!(setup(&inspector).last.unwrap().also, [Fallen { stage: StageId::Population, failure }]);
    assert!(!temp.path().join(ORDER).exists());
}

/// Once the bots are ordered the installation has nothing more to say of them, whatever becomes of the next orders.
#[test]
fn it_fails_and_is_made_good() {
    let (_temp, windows, inspector) = folder();
    steps(&windows, open_gate(), true);
    inspector.install_server(false, false, false, false, Some(SIXTY));
    assert_eq!(to_the_end(&inspector).also, [not_placed(Some(REASON))]);
    let fails = || {
        windows.step_does(|root, _| {
            fs::write(root.join(STEP_POPULATION.log), format!("again\r\n{REASON}\r\n")).unwrap();
            Ok(End::Code(1))
        });
    };
    let also = || setup(&inspector).last.unwrap().also;
    // One more that fails settles nothing.
    fails();
    inspector.order_population(SIXTY);
    assert!(at_rest(&inspector).failure.is_some());
    assert_eq!(also(), [not_placed(Some(REASON))]);
    windows.step_does(|root, step| {
        places(root, &step.args, "two");
        Ok(End::Code(0))
    });
    inspector.order_population(SIXTY);
    assert_eq!((at_rest(&inspector).failure, also()), (None, vec![]));
    fails();
    for press in [Inspector::cancel_population, |inspector: &Inspector| inspector.order_population(SIXTY)] {
        press(&inspector);
        assert!(at_rest(&inspector).failure.is_some(), "Home tells of it");
        assert_eq!(also(), []);
    }
}

/// It is told beside whatever else has failed, and is never the one the work has failed by.
#[test]
fn it_fails_and_not_alone() {
    let (_temp, windows, inspector) = folder();
    windows.goes(|root, run, screen| {
        finishes(root, run, screen);
        makes(root, run);
        let words = match run.step.number {
            "39" => REASON,
            "08" => "SETUP 08 FAILED: no internet",
            _ => return Ok(Box::new(Stub { gate: open_gate(), code: 0 })),
        };
        for file in [screen.to_path_buf(), root.join(run.step.log)] {
            fs::write(file, format!("x\r\n{words}\r\n")).unwrap();
        }
        Ok(Box::new(Stub { gate: open_gate(), code: 1 }))
    });
    inspector.install_server(false, true, false, false, Some(SIXTY));
    let end = to_the_end(&inspector);
    let model = why(FailureKind::Failed, Some("SETUP 08 FAILED: no internet"));
    assert_eq!((&end.result, &end.also[..]), (&JobResult::Failed { stage: LlmCuda, failure: model }, &[not_placed(Some(REASON))][..]));
    let bots = vec![not_placed(None)];
    for result in [JobResult::Done { changed: false }, JobResult::Stopped { stage: LlmCuda }, JobResult::Broken { stage: LlmCuda }] {
        assert_eq!(settle(result.clone(), bots.clone()), (result, bots.clone()));
    }
}

/// A failure before it: the bots were not ordered, and the player is asked about them again with the numbers he has given.
#[test]
fn the_work_has_not_come_to_it() {
    let (temp, windows, inspector) = folder();
    windows.goes(|root, run, screen| {
        finishes(root, run, screen);
        makes(root, run);
        let fails = run.step.number == "02";
        if fails {
            fs::write(root.join(run.step.log), "SETUP 02 FAILED: x\r\n").unwrap();
        }
        Ok(Box::new(Stub { gate: open_gate(), code: i32::from(fails) }))
    });
    inspector.install_server(false, false, false, false, Some(SIXTY));
    let end = to_the_end(&inspector);
    assert_eq!((states(&end)[4], end.population), ((StageId::Population, Waiting), Some(SIXTY)));
    assert!(!temp.path().join(ORDER).exists());
}

#[test]
fn only_with_an_installation_and_whole_numbers() {
    let (_temp, windows, inspector) = folder();
    steps(&windows, open_gate(), false);
    let state = inspector.install_server(false, false, false, false, Some(Waves { wave: 0, ..SIXTY }));
    assert_eq!(state.step_failure, Some(StepFailure::plain(FailureKind::Closed)));
    assert_eq!(numbers(&windows).len(), 0);
    // Without the numbers there is no such step.
    assert!(runs_of(&[StageId::Population]).is_empty());
    let run = runs_with(&[StageId::Population], Some(SIXTY)).pop().unwrap();
    assert_eq!((run.step, run.stages, usual_seconds(&[StageId::Population])), (&STEP_POPULATION, vec![StageId::Population], 3));
    // Nothing is ordered by an installation nobody has asked it of, and there is nothing to install after it.
    inspector.install_server(false, false, false, false, None);
    to_the_end(&inspector);
    assert_eq!(numbers(&windows), ["01", "32", "02", "09"]);
}

/// An installation with the order and the bot AI model, closed 100 seconds after the beginning of the step `waits`.
fn closed_at(waits: &'static str, llm: bool) -> Desk {
    let (temp, windows, first) = folder();
    let desk = Desk::new(temp, windows, waits, "");
    first.install_server(false, llm, false, false, Some(SIXTY));
    desk.waits_for(waits);
    desk.close(&first, Duration::from_secs(100));
    // Step 39 the launcher runs by itself: hidden, as after a press.
    desk.windows.step_does(|root, step| {
        places(root, &step.args, "one");
        Ok(End::Code(0))
    });
    desk
}

fn record(desk: &Desk) -> Value {
    serde_json::from_slice(&fs::read(desk.record()).unwrap()).unwrap()
}

fn placed(desk: &Desk) -> usize {
    desk.windows.steps.lock().unwrap().len()
}

/// The step before it still works: the next launcher goes on with the whole work, and the numbers are not lost.
#[test]
fn closed_before_it() {
    for waits in ["01", "09"] {
        let mut desk = closed_at(waits, true);
        assert_eq!(record(&desk)["population"], json!({"bots": 60, "first": 15, "wave": 4, "pause": 7}));
        let second = desk.open("");
        assert!(setup(&second).job.is_some());
        desk.ends();
        let end = to_the_end(&second);
        assert_eq!(states(&end), [Core, Database, Schema, Bots, StageId::Population, LlmCuda].map(|stage| (stage, Done)));
        let runs = desk.windows.runs.lock().unwrap();
        let run = runs.iter().find(|run| run.step.number == "39").unwrap();
        assert_eq!((run.args.join(" "), runs.len()), ("-Bots 60 -First 15 -Wave 4 -Pause 7".into(), 6), "{waits}");
        drop(runs);
        assert_eq!((placed(&desk), population(second.inspect()).failure), (0, None));
    }
}

/// The step before it has ended while there was no launcher: the next one places the order itself, once.
#[test]
fn it_was_its_turn() {
    for llm in [true, false] {
        let mut desk = closed_at("09", llm);
        desk.ends();
        let second = desk.open("");
        let end = setup(&second).last.unwrap();
        let result = if llm { JobResult::Broken { stage: LlmCuda } } else { JobResult::Done { changed: true } };
        assert_eq!((&end.result, end.population), (&result, None));
        assert_eq!(states(&end)[3..5], [(Bots, Done), (StageId::Population, Skipped)]);
        assert_eq!(states(&end).get(5), llm.then_some(&(LlmCuda, Waiting)));
        let view = at_rest(&second);
        assert_eq!((view.state, view.failure, placed(&desk)), (ordered(), None, 1));
        assert_eq!(numbers(&desk.windows), ["01", "32", "02", "09"], "nothing else is begun without a press");
        // The record stays for what is left of the work, and the order is not placed anew by the launcher after this one.
        assert_eq!(desk.record().exists(), llm);
        let (third, end) = {
            let third = desk.open("");
            let end = setup(&third).last;
            (third, end)
        };
        assert_eq!(end.map(|end| end.result), llm.then_some(result));
        assert_eq!((at_rest(&third).state, placed(&desk)), (ordered(), 1));
    }
}

/// The same, and the step refuses: it is told, and the launcher after this one does not try again.
#[test]
fn it_was_its_turn_and_it_failed() {
    let mut desk = closed_at("09", true);
    desk.ends();
    desk.windows.step_does(|root, _| {
        fs::write(root.join(STEP_POPULATION.log), format!("{REASON}\r\n")).unwrap();
        Ok(End::Code(1))
    });
    let second = desk.open("");
    assert_eq!(setup(&second).last.unwrap().result, JobResult::Broken { stage: LlmCuda });
    let view = at_rest(&second);
    assert_eq!((view.state, view.failure), (NOT_PLACED, Some(why(FailureKind::Failed, Some(REASON)))));
    let third = desk.open("");
    assert_eq!((at_rest(&third).state, placed(&desk)), (NOT_PLACED, 1));
}

/// Something else before it has broken off: whether the work goes on is for the player to say, and the page can ask with his numbers.
#[test]
fn an_end_before_its_turn() {
    let mut desk = closed_at("02", true);
    desk.ends();
    let (second, end) = over(&mut desk);
    assert_eq!((&end.result, end.population), (&JobResult::Broken { stage: Bots }, Some(SIXTY)));
    assert_eq!((at_rest(&second).state, placed(&desk)), (NOT_PLACED, 0));
    // However many times the launcher is opened and closed.
    for _ in 0..2 {
        let end = setup(&desk.open("")).last.unwrap();
        assert_eq!((end.population, end.also), (Some(SIXTY), vec![]));
        assert_eq!(serde_json::to_value(end.population).unwrap(), json!({"bots": 60, "first": 15, "wave": 4, "pause": 7}));
    }
}

#[test]
fn closed_in_the_middle_of_it() {
    // It still works.
    let mut desk = closed_at("39", true);
    let second = desk.open("");
    let job = setup(&second).job.unwrap();
    assert_eq!((job.stages[4].id, job.stages[4].state, job.background), (StageId::Population, Running, false));
    places(desk.temp.path(), &desk.windows.runs.lock().unwrap().last().unwrap().args, "one");
    desk.ends();
    assert_eq!(states(&to_the_end(&second))[4..], [(StageId::Population, Done), (LlmCuda, Done)]);
    assert_eq!((population(second.inspect()).state, placed(&desk)), (ordered(), 0));

    // It has ended well.
    let mut desk = closed_at("39", true);
    places(desk.temp.path(), &desk.windows.runs.lock().unwrap().last().unwrap().args, "one");
    desk.ends();
    let (second, end) = over(&mut desk);
    assert_eq!((&end.result, states(&end)[4]), (&JobResult::Broken { stage: LlmCuda }, (StageId::Population, Done)));
    assert_eq!((at_rest(&second).state, placed(&desk)), (ordered(), 0));

    // It has failed, or has broken off without a word: the world is whole all the same.
    for llm in [true, false] {
        for words in [Some(REASON), None] {
            let mut desk = closed_at("39", llm);
            if let Some(words) = words {
                desk.says(STEP_POPULATION.log, &format!("x\r\n{words}\r\n"));
            }
            desk.end_with(1);
            let (second, end) = over(&mut desk);
            let result = if llm { JobResult::Broken { stage: LlmCuda } } else { JobResult::Done { changed: true } };
            assert_eq!((&end.result, states(&end)[4]), (&result, (StageId::Population, Failed)));
            assert_eq!(end.also, [not_placed(words)]);
            let view = at_rest(&second);
            assert_eq!((view.failure, placed(&desk)), (Some(why(FailureKind::Failed, words)), 0));
        }
    }
}

/// It had failed, and the download after it goes on without a launcher.
#[test]
fn closed_after_it() {
    for (ends, own_log) in [(false, true), (true, true), (true, false)] {
        let (temp, windows, first) = folder();
        let mut desk = Desk::new(temp, windows, "08", "== 1. Video card ==\r\n");
        // The step gives the word for its own failure.
        fs::remove_file(desk.temp.path().join(STEP_POPULATION.file)).unwrap();
        first.install_server(false, true, false, false, Some(SIXTY));
        desk.waits_for("08");
        desk.close(&first, Duration::from_secs(0));
        assert_eq!(record(&desk)["stages"][4]["state"], "failed");
        if own_log {
            desk.says(STEP_POPULATION.log, &format!("{REASON}\r\n"));
            let ended = record(&desk)["stages"][4]["ended"].as_u64().unwrap();
            let log = fs::File::options().write(true).open(desk.temp.path().join(STEP_POPULATION.log)).unwrap();
            log.set_modified(std::time::UNIX_EPOCH + Duration::from_millis(ended)).unwrap();
        }
        if ends {
            desk.ends();
        }
        let second = desk.open("");
        assert_eq!(population(second.inspect()).failure, Some(why(FailureKind::Failed, own_log.then_some(REASON))));
        if !ends {
            assert!(setup(&second).job.unwrap().background);
            desk.ends();
        }
        let end = if ends { setup(&second).last.unwrap() } else { to_the_end(&second) };
        let bots = not_placed(own_log.then_some(REASON));
        assert_eq!((&end.result, &end.also[..]), (&JobResult::Done { changed: true }, &[bots][..]));
        assert_eq!(states(&end)[4..], [(StageId::Population, Failed), (LlmCuda, Done)]);
        assert_eq!(placed(&desk), 0);
    }
}

/// The download after it has broken off too, and the record stays; but the player has ordered the bots by the button meanwhile.
#[test]
fn ordered_anew_since() {
    let (temp, windows, first) = folder();
    let mut desk = Desk::new(temp, windows, "08", "== 1. Video card ==\r\n");
    fs::remove_file(desk.temp.path().join(STEP_POPULATION.file)).unwrap();
    first.install_server(false, true, false, false, Some(SIXTY));
    desk.waits_for("08");
    desk.close(&first, Duration::from_secs(5));
    desk.end_with(1);
    fs::remove_file(desk.temp.path().join(r"setup\logs\launcher_step.log")).unwrap();
    for _ in 0..2 {
        let next = desk.open("");
        assert_eq!(setup(&next).last.unwrap().also, [not_placed(None)]);
        assert_eq!(population(next.inspect()).failure, Some(StepFailure::plain(FailureKind::Failed)));
    }
    places(desk.temp.path(), &["-Cancel".into()], "two");
    let last = desk.open("");
    assert_eq!(population(last.inspect()).failure, None);
    let end = setup(&last).last.unwrap();
    assert_eq!((end.result, end.also), (JobResult::Broken { stage: LlmCuda }, vec![]));
}

/// As a launcher that knew nothing of the bots wrote it, and one somebody has changed.
#[test]
fn other_records() {
    let mut desk = closed_at("09", false);
    let good = record(&desk);
    let mut old = good.clone();
    old.as_object_mut().unwrap().remove("population");
    old["stages"].as_array_mut().unwrap().retain(|stage| stage["id"] != "population");
    fs::write(desk.record(), old.to_string()).unwrap();
    let found = crate::setup_record::read(desk.temp.path()).unwrap();
    assert_eq!((found.kind, found.population, found.rest.len()), (JobKind::Install, None, 0));
    let second = desk.open("");
    desk.ends();
    assert_eq!(states(&to_the_end(&second)), [Core, Database, Schema, Bots].map(|stage| (stage, Done)));
    assert_eq!(placed(&desk), 0);

    type Spoil = fn(&mut Value);
    let spoiled: [Spoil; 5] = [
        |record| record["population"] = Value::Null,
        |record| record["population"]["bots"] = json!(501),
        |record| record["population"]["pause"] = json!("7; calc"),
        |record| drop(record["population"].as_object_mut().unwrap().remove("first")),
        |record| record["kind"] = json!("rebuild"),
    ];
    for spoil in spoiled {
        let mut record = good.clone();
        spoil(&mut record);
        fs::write(desk.record(), record.to_string()).unwrap();
        assert_eq!(crate::setup_record::read(desk.temp.path()), None, "{record}");
    }
}
