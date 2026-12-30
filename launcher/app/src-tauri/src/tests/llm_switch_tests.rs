// "Use the AI model": the mark llm\off.txt, step 34 and what the launcher says of a model that will not start.

use std::fs;
use std::io;
use std::path::Path;
use std::time::Duration;

use serde_json::json;

use super::project_tests::source;
use super::start_tests::{inspector, project, FakeWindows, Scene};
use super::state_tests::{all, sparse, BIG_MODEL_FILE, BIG_SWITCH, MODEL, NEW_START_LLM, START_LLM};
use super::step_lock_tests::{hold, BUILD, UPDATE};
use super::TempDir;
use crate::hidden_step::{End, FailureKind, Step, StepFailure};
use crate::llm_switch::{is_off, look, Change, LlmSwitch, Lock, LOG};
use crate::memory::GB;
use crate::project::ProjectState;
use crate::running::Activity;
use crate::state::{models, Condition, Fix, Models, Places};

const STEP: &str = r"setup\34_llm_off.ps1";
const OFF: &str = r"llm\off.txt";

/// A project whose start file knows the switch.
pub fn with_the_switch() -> TempDir {
    let temp = project();
    temp.file(START_LLM, format!("{NEW_START_LLM}if exist \"%~dp0Off.txt\" goto close\r\n"));
    temp.file(STEP, "");
    temp
}

fn models_of(temp: &TempDir) -> Models {
    models(&Places { root: temp.path().to_path_buf(), hosts: temp.path().join("hosts") })
}

/// (state, keys of the messages, remark)
fn part(temp: &TempDir) -> (Condition, Vec<&'static str>, Option<&'static str>) {
    let llm = all(temp).into_iter().find(|one| one.id == "llm").unwrap();
    (llm.state, llm.messages.iter().map(|message| message.key).collect(), llm.remark)
}

/// Does what step 34 does.
fn good_step(root: &Path, step: &Step) -> io::Result<End> {
    let undo = step.args == ["-Undo"];
    if undo {
        fs::remove_file(root.join(OFF))?;
    } else {
        fs::write(root.join(OFF), "off")?;
    }
    let words = if undo { "SETUP 34 UNDO FINISHED - the local AI model is on" } else { "SETUP 34 FINISHED - the local AI model is off" };
    fs::create_dir_all(root.join(r"setup\logs"))?;
    fs::write(root.join(LOG), format!("x\r\n\r\n{words}\r\n"))?;
    Ok(End::Code(0))
}

#[test]
fn off_and_on_again() {
    let temp = with_the_switch();
    let windows = FakeWindows::new(Scene::Nothing);
    windows.step_does(good_step);
    let inspector = inspector(&temp, &windows);
    let seen = |state: &ProjectState| (state.llm.clone().unwrap(), state.step_failure.clone());
    let switch = |on| (LlmSwitch { installed: true, on, locked: None }, None);
    assert_eq!(seen(&inspector.inspect()), switch(true));
    for on in [false, true, false] {
        assert_eq!(seen(&inspector.use_llm(on)), switch(on));
    }
    // The world may live: the file counts from its next start.
    windows.now(Scene::WorksWithModels);
    assert_eq!(seen(&inspector.use_llm(true)), switch(true));
    let steps: Vec<_> = windows.steps.lock().unwrap().iter().map(|step| (step.file, step.args.join(" "), step.limit)).collect();
    let minute = Duration::from_secs(60);
    let expected = ["", "-Undo", "", "-Undo"].map(|args| (STEP, args.to_string(), minute));
    assert_eq!(steps, expected);
    assert_eq!(serde_json::to_value(switch(true).0).unwrap(), json!({"installed": true, "on": true, "locked": null}));
}

#[test]
fn what_locks_it() {
    let temp = with_the_switch();
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    let refused = |locked: Lock| {
        let state = inspector.use_llm(false);
        assert_eq!(state.step_failure, Some(StepFailure::plain(FailureKind::Closed)));
        assert_eq!(state.llm.unwrap().locked, Some(locked));
        assert!(windows.steps.lock().unwrap().is_empty());
    };
    for name in [UPDATE, BUILD] {
        let _step = hold(&temp.file(name, ""));
        refused(Lock::Updating);
    }
    // A start file older than the switch would start the models beside the mark: the mark counts for nothing there.
    temp.file(START_LLM, NEW_START_LLM);
    temp.file(OFF, "");
    refused(Lock::NoStep);
    assert!(!is_off(temp.path()) && inspector.inspect().llm.unwrap().on);
    let again = with_the_switch();
    fs::remove_file(again.path().join(STEP)).unwrap();
    assert_eq!(look(again.path(), true, Some(Lock::Updating)).locked, Some(Lock::NoStep));
    let word = |locked| serde_json::to_value(locked).unwrap();
    assert_eq!([Lock::NoStep, Lock::Updating, Lock::LlmElsewhere].map(word), ["noStep", "updating", "llmElsewhere"]);
}

/// The answer is what the folder says after the step, not what was asked for.
#[test]
fn a_step_that_did_not_go_well() {
    let temp = with_the_switch();
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    // The end of the other way is not the end of this one.
    windows.step_does(|root, _| {
        fs::write(root.join(LOG), "SETUP 34 UNDO FINISHED - on\r\n")?;
        Ok(End::Code(0))
    });
    let state = inspector.use_llm(false);
    let failure = StepFailure { kind: FailureKind::Failed, details: Some("SETUP 34 UNDO FINISHED - on".into()) };
    assert_eq!((state.step_failure, state.llm.unwrap().on), (Some(failure), true));
    windows.step_does(|_, _| Ok(End::TimedOut));
    assert_eq!(inspector.use_llm(false).step_failure.unwrap().kind, FailureKind::TimedOut);
}

#[test]
fn what_starts_when_it_is_off() {
    let temp = with_the_switch();
    temp.file(BIG_MODEL_FILE, "");
    temp.file(BIG_SWITCH, "");
    assert_eq!(models_of(&temp), Models { chat: true, chat_starts: true, memory: true, memory_starts: true });
    assert_eq!(part(&temp), (Condition::Ok, vec!["llm.ok", "llm.bigYes"], None));
    let mark = temp.file(OFF, "");
    assert_eq!(models_of(&temp), Models { chat: true, chat_starts: false, memory: true, memory_starts: false });
    assert_eq!(part(&temp), (Condition::Ok, vec!["llm.off"], None));

    let windows = FakeWindows::new(Scene::Nothing);
    let running = || {
        let running = inspector(&temp, &windows).inspect().running;
        [running.chat_model, running.memory_model].map(|model| (model.service.activity, model.installed, model.switched_off))
    };
    assert_eq!(running(), [(Activity::Stopped, true, true); 2]);
    // A model that works on until the world sleeps is seen at work.
    windows.now(Scene::WorksWithModels);
    assert_eq!(running(), [(Activity::Running, true, false), (Activity::Starting, true, false)]);

    // Not installed: whoever has switched it off is not reminded.
    fs::remove_file(temp.path().join(MODEL)).unwrap();
    assert_eq!(part(&temp), (Condition::Missing, vec!["llm.parts"], None));
    fs::remove_file(mark).unwrap();
    assert_eq!(part(&temp), (Condition::Missing, vec!["llm.parts", "llm.bigYes"], Some("llm")));
    // A folder is no mark.
    temp.folder(OFF);
    assert!(!is_off(temp.path()));
}

/// Where to get it: from the launcher, or from the wizard when the step of this project does not know the launcher.
#[test]
fn who_sets_it_up() {
    let temp = with_the_switch();
    fs::remove_file(temp.path().join(MODEL)).unwrap();
    let who = || {
        let llm = all(&temp).into_iter().find(|one| one.id == "llm").unwrap();
        (llm.fix, llm.remark)
    };
    let wizard = (Fix::Wizard { step: "llm" }, Some("llmWizard"));
    assert_eq!(who(), (Fix::LocalAi, Some("llm")));
    let step = temp.file(r"setup\08_llm.ps1", "# Step 08: local LLM.\r\n");
    assert_eq!(who(), wizard);
    fs::remove_file(step).unwrap();
    assert_eq!(who(), wizard);
    temp.file(OFF, "");
    assert_eq!(who(), (Fix::Wizard { step: "llm" }, None));
}

/// Models that will not start take no memory from the world.
#[test]
fn the_memory_of_the_world() {
    let temp = with_the_switch();
    temp.file(r"server\game\java.cfg", "-server -Xmx4g -Xms2g");
    sparse(temp.path(), BIG_MODEL_FILE, 4 * GB);
    temp.file(BIG_SWITCH, "");
    let windows = FakeWindows::new(Scene::Nothing);
    let need = || inspector(&temp, &windows).inspect().memory.unwrap().need;
    let with_both = need();
    let mark = temp.file(OFF, "");
    let without = need();
    fs::remove_file(mark).unwrap();
    fs::remove_file(temp.path().join(BIG_SWITCH)).unwrap();
    let with_chat = need();
    assert!(without < with_chat && with_chat < with_both, "{without} {with_chat} {with_both}");
    // As much as with no model in the folder.
    fs::remove_file(temp.path().join(MODEL)).unwrap();
    assert_eq!(need(), without);
}

/// The step and the start file of this copy of the project say what is expected of them here.
#[test]
fn the_words_of_step_34() {
    let step = source(r"..\..\..\setup\34_llm_off.ps1");
    for change in [Change::On, Change::Off] {
        assert!(step.contains(&format!("`n{}", change.finished())), "{}", change.finished());
        assert_eq!(change.step().file, STEP);
    }
    assert!(step.contains("param([switch]$Undo)") && step.contains(r"logs\34_llm_off.log") && step.contains("'off.txt'"));
    assert!(source(r"..\..\..\llm\start_llm.bat").contains(r#"if exist "%~dp0off.txt""#));
}
