use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::Instant;

use serde_json::{json, Value};

use super::record_tests::{built_project, touch};
use super::start_tests::{FakeWindows, Scene};
use super::TempDir;
use crate::hidden_step::{FailureKind, StepFailure};
use crate::launch::START_FILES;
use crate::memory::{heaviest, Heavy, Limit, MemoryQuestion, WorldMemory};
use crate::outside::{Outside, Windows};
use crate::project::Inspector;
use crate::state::build_record::{compare, HashMemo, Verdict};
use crate::state::keys;

/// A file of the launcher sources, from the folder src-tauri.
pub fn source(relative: &str) -> String {
    std::fs::read_to_string(Path::new(env!("CARGO_MANIFEST_DIR")).join(relative)).unwrap()
}

#[test]
fn every_key_has_words() {
    let words = source(r"..\src\i18n\ru.ts");
    for (kind, list) in [("msg", keys::MESSAGES), ("remark", keys::REMARKS)] {
        assert!(!list.is_empty());
        for key in list {
            assert!(words.contains(&format!("\"{kind}.{key}\":")), "no words for {kind}.{key}");
        }
        let in_words = words.lines().filter(|line| line.trim_start().starts_with(&format!("\"{kind}."))).count();
        assert_eq!(in_words, list.len(), "words of {kind} without a key of the core");
    }
}

/// The steps are called as in the wizard of this copy of the project, without the number.
#[test]
fn steps_are_called_as_in_the_wizard() {
    let wizard = source(r"..\..\..\setup\00_wizard_text.json");
    let wizard: Value = serde_json::from_str(wizard.trim_start_matches('\u{FEFF}')).unwrap();
    for lang in ["ru", "en"] {
        let words = source(&format!(r"..\src\i18n\{lang}.ts"));
        for step in ["build", "db", "geo", "bots", "llm", "voice", "client"] {
            let Some(title) = wizard[lang][format!("s_{step}")].as_str() else {
                // A wizard without the step of the voice; every other step is there.
                assert_eq!(step, "voice", "{lang}");
                continue;
            };
            let name = title.trim_start_matches(|c: char| c.is_ascii_digit()).trim_start_matches(". ");
            assert!(words.contains(&format!("\"step.{step}\": \"{name}\"")), "{lang}: {step} is {name}");
        }
    }
}

#[test]
fn one_version_everywhere() {
    // The fifth place, Cargo.lock, is written by cargo itself.
    for (file, place) in [("tauri.conf.json", "/version"), (r"..\package.json", "/version"), (r"..\package-lock.json", "/version"), (r"..\package-lock.json", "/packages//version")] {
        let json: Value = serde_json::from_str(&source(file)).unwrap();
        assert_eq!(json.pointer(place).unwrap(), env!("CARGO_PKG_VERSION"), "{file}{place}");
    }
}

#[test]
fn shape_of_the_answer() {
    let temp = TempDir::new();
    temp.file(r"setup\01_setup.ps1", "");
    temp.file("VERSION", "2026.12.10.5\r\n");
    let windows = FakeWindows::new(Scene::WorksWithModels);
    let found = Inspector::new("0.1.0", Some(temp.path().to_path_buf()), PathBuf::new(), windows.clone()).inspect();
    let json = serde_json::to_value(&found).unwrap();
    assert_eq!(json["version"], "0.1.0");
    assert_eq!(json["projectVersion"], "2026.12.10.5");
    assert_eq!(json["root"], json!({"state": "found", "path": temp.path()}));
    assert_eq!(json["verdict"]["ready"], false);
    // It works, though nothing is installed: there is no game to open.
    assert_eq!((&json["verdict"]["world"], &json["verdict"]["action"]), (&json!("running"), &json!(null)));
    assert_eq!((&json["verdict"]["tone"], &json["verdict"]["wakeFailed"]), (&json!("ok"), &json!(false)));
    assert_eq!(json["verdict"]["missingFiles"], json!(START_FILES));
    assert_eq!(json["verdict"]["clientReady"], json!(false));
    assert_eq!(json["verdict"]["partsTotal"], 3);
    // This project has no voice.
    assert_eq!(json["components"].as_array().unwrap().len(), 6);
    let core = &json["components"][0];
    assert_eq!(core["fix"], json!({"kind": "wizard", "step": "build"}));
    assert_eq!((&core["state"], &core["blocksLaunch"]), (&json!("missing"), &json!(true)));
    assert!(json["checkedAt"].as_u64().unwrap() > 1_700_000_000_000);
    assert_eq!(json["running"]["gameServer"], json!({"activity": "running", "port": 7777, "occupiedBy": null}));
    let memory = json!({"activity": "starting", "port": 8081, "occupiedBy": null, "installed": false, "switchedOff": false});
    assert_eq!(json["running"]["memoryModel"], memory);
    assert_eq!(json["running"]["chatModel"]["activity"], "running");

    let variant = |gb, bots, advised| json!({"gb": gb, "bots": bots, "available": true, "advised": advised});
    let memory = json!({
        "limit": {"kind": "unknown"},
        "total": 64_u64 << 30,
        "variants": [variant(4, 150, false), variant(6, 270, false), variant(8, 390, false), variant(12, 630, true), variant(16, 870, false)],
        "canUndo": false,
        "outOfMemory": false,
        "locked": "noStep",
    });
    assert_eq!(json["serverMemory"], memory);
    assert_eq!(json["llm"], json!({"installed": false, "on": true, "locked": "noStep"}));
    assert_eq!(json["pages"], json!({"state": "unknown", "port": null, "occupiedBy": null}));
    assert_eq!(json["report"], json!({"state": "noStep", "logs": false}));
    let sleep = json!({
        "stage": "idle", "kind": null, "by": null, "left": null, "busy": false, "closing": false,
        "canSleep": false, "canRestart": false, "canCancel": false, "closed": null, "restartClosed": null,
        "question": null, "outcome": null, "refusal": null, "noticed": false,
    });
    assert_eq!(json["sleep"], sleep);
    let offer = |stages: Value, seconds: u32| json!({"stages": stages, "seconds": seconds, "closed": "notInstalled"});
    let repair = json!({
        "access": offer(json!(["schema"]), 155),
        "reset": offer(json!(["aside", "newDatabase", "schema", "seal"]), 210),
        "return": null,
        "rebuild": offer(json!(["core", "bots"]), 289),
        "rebuildFresh": offer(json!(["coreFresh", "bots"]), 289),
        "buildFailed": false, "copy": null, "copyFolder": null, "nowHalf": false, "rebuildLosesCopy": false, "freshLosesCopy": false, "pending": null,
    });
    let setup = json!({
        "job": null, "last": null, "repair": repair, "folder": {"kind": "zip"}, "unfinished": false, "needsSleep": false, "closed": "world",
        "install": {"stages": ["core", "database", "schema", "bots"], "seconds": 514, "needed": 2_100_000_000u64, "geodata": "none", "closed": "path",
            "llm": null, "client": null, "voice": null},
    });
    assert_eq!(json["setup"], setup);
    // This project is older than step 37.
    let client = json!({"place": "none", "entry": {"kind": "closed"}, "locked": "noStep", "free": 107_374_182_400u64, "fixes": [], "work": null, "failure": null});
    assert_eq!(json["client"], client);
    // Older than its voice too, and without a server there are no characters.
    assert_eq!(json["voice"], json!({"engines": "none", "helper": {"kind": "off"}, "locked": "noFile", "guide": false}));
    assert_eq!(json["admins"], Value::Null);
    let population = json!({
        "state": {"kind": "empty"}, "adds": false, "there": 0, "above": 0,
        "refused": null, "most": 270, "work": null, "failure": null, "locked": "noStep",
    });
    assert_eq!(json["population"], population);
    for name in ["memory", "memoryQuestion", "stepFailure", "modelsLeft"] {
        assert_eq!(json.get(name), Some(&Value::Null), "{name}");
    }

    let missing = Inspector::new("0.1.0", Some(temp.folder("empty")), PathBuf::new(), windows).inspect();
    let json = serde_json::to_value(&missing).unwrap();
    assert_eq!((&json["serverMemory"], &json["pages"], &json["report"]), (&Value::Null, &Value::Null, &Value::Null));
    assert_eq!((&json["sleep"], json.get("setup")), (&Value::Null, Some(&Value::Null)));
    assert_eq!(json.get("client"), Some(&Value::Null));
    assert_eq!(json.get("llm"), Some(&Value::Null));
    assert_eq!(json["root"]["state"], "notFound");
    assert_eq!((&json["verdict"]["world"], &json["components"]), (&json!("noRoot"), &json!([])));
}

/// The parts that are absent in shape_of_the_answer.
#[test]
fn shape_of_the_question_and_of_the_failure() {
    let memory = WorldMemory { need: 3, free: 1, total: 4, short: true };
    let question = MemoryQuestion { memory, programs: vec![Heavy { name: "chrome".into(), bytes: 2 }] };
    let expected = json!({"need": 3, "free": 1, "total": 4, "short": true, "programs": [{"name": "chrome", "bytes": 2}]});
    assert_eq!(serde_json::to_value(question).unwrap(), expected);
    let failure = StepFailure { kind: FailureKind::TimedOut, details: None };
    assert_eq!(serde_json::to_value(failure).unwrap(), json!({"kind": "timedOut", "details": null}));
    assert_eq!(serde_json::to_value(Limit::Set { bytes: 5 }).unwrap(), json!({"kind": "set", "bytes": 5}));
}

#[test]
fn two_calls_at_once_hash_once() {
    let temp = TempDir::new();
    temp.file(r"setup\01_setup.ps1", "");
    temp.file(r"setup\logs\09_build_bots.log", "SETUP 09 FINISHED");
    temp.folder(r"server\game\data\aibots\kb");
    built_project(&temp);
    touch(&temp.path().join(r"kb\npcs.json"), 60);
    touch(&temp.path().join(r"src\datapack\a.xml"), 60);
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = Arc::new(Inspector::new("0.1.0", Some(temp.path().to_path_buf()), PathBuf::new(), windows));
    let calls: Vec<_> = (0..2)
        .map(|_| {
            let inspector = inspector.clone();
            std::thread::spawn(move || inspector.inspect())
        })
        .collect();
    for call in calls {
        let bots = call.join().unwrap().components.into_iter().find(|c| c.id == "bots").unwrap();
        assert_eq!(bots.messages[0].key, "bots.ok");
    }
    assert_eq!(inspector.hashes_computed(), 2);
}

/// Prints the state of a real project (L2SP_ROOT) to compare it with the setup wizard, and how long a check takes; it only reads.
#[test]
#[ignore = "needs a real project in L2SP_ROOT"]
fn print_real_project() {
    let root = PathBuf::from(std::env::var_os("L2SP_ROOT").expect("set L2SP_ROOT"));
    let inspector = Inspector::new(env!("CARGO_PKG_VERSION"), Some(root.clone()), PathBuf::new(), Windows);
    let mut times = Vec::new();
    for _ in 0..8 {
        let started = Instant::now();
        inspector.inspect();
        times.push(format!("{:.0}", started.elapsed().as_secs_f64() * 1000.0));
    }
    println!("{}", serde_json::to_string_pretty(&inspector.inspect()).unwrap());
    println!("checks one after another, ms: {}", times.join(" "));
    println!("heaviest now: {:?}", heaviest(&Windows.programs(), std::process::id()));
    let verdict = compare(&root, &root.join(r"server\setup_state\bots_built.txt"), &mut HashMemo::default());
    match verdict {
        Verdict::Changed(files) => {
            println!("build record: changed {}", files.len());
            files.iter().for_each(|file| println!("  {file}"));
        }
        other => println!("build record: {other:?}"),
    }
}
