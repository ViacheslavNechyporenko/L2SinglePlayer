use std::fs::{self, File};
use std::os::windows::fs::OpenOptionsExt;
use std::path::Path;
use std::process::Command;

use serde_json::{json, Value};

use super::record_tests::{built_project, touch};
use super::TempDir;
use crate::setup_plan::STEP_VOICE;
use crate::state::build_record::HashMemo;
use crate::state::Condition::{Attention, Missing, Ok as Good};
use crate::state::{check_all, geodata_of, models, Component, Condition, Fix, Log, Places};

const GOOD_HOSTS: &str = "127.0.0.1 localhost\r\n127.0.0.1 l2authd.lineage2.com\r\n";
const LOG_02: &str = r"setup\logs\02_database.log";
const LOG_09: &str = r"setup\logs\09_build_bots.log";
pub const MODEL: &str = r"llm\models\Qwen3-4B-Q4_K_M.gguf";
const VOICE_SETUP: &str = r"setup\25_voice.bat";
const VOICE: [&str; 7] = [
    r"voice\whisper\Release\whisper-server.exe",
    r"voice\whisper\ggml-small.bin",
    r"voice\piper\piper.exe",
    r"voice\voices\ru_RU-irina-medium.onnx",
    r"voice\voices\ru_RU-irina-medium.onnx.json",
    r"voice\voices\ru_RU-ruslan-medium.onnx",
    r"voice\voices\ru_RU-ruslan-medium.onnx.json",
];
const OPEN: (bool, Option<&str>) = (false, None);
const ENGINE: &str = r"llm\bin\llama-server.exe";
pub const BIG_MODEL_FILE: &str = r"llm\models\Qwen3-8B-Q4_K_M.gguf";
pub const START_LLM: &str = r"llm\start_llm.bat";
pub const BIG_SWITCH: &str = r"llm\use_8b.txt";
/// start_llm.bat since 12.12: the 8B model starts only beside llm\use_8b.txt.
pub const NEW_START_LLM: &str =
    "@echo off\r\nset HAS8=0\r\nif exist \"%~dp0use_8b.txt\" if exist \"%~dp0models\\Qwen3-8B-Q4_K_M.gguf\" set HAS8=1\r\n";
/// start_llm.bat before 12.12: the file of the model is enough.
pub const OLD_START_LLM: &str = "@echo off\r\nset HAS8=0\r\nif exist \"%~dp0models\\Qwen3-8B-Q4_K_M.gguf\" set HAS8=1\r\n";

pub fn all(temp: &TempDir) -> Vec<Component> {
    let places = Places { root: temp.path().to_path_buf(), hosts: temp.path().join("hosts") };
    check_all(&places, &mut HashMemo::default(), Log::AtRest)
}

/// A step that unpacks the server or the geodata: what cannot be read is being made. Without one it is a trouble.
#[test]
fn the_geodata_while_a_step_works() {
    for (log, state, key) in [(Log::BeingWritten, Condition::Installing, "installing"), (Log::AtRest, Condition::Attention, "unreadable")] {
        let geodata = geodata_of(Err(std::io::ErrorKind::PermissionDenied.into()), false, log);
        assert_eq!((geodata.state, geodata.messages[0].key), (state, key));
    }
    // Its maps come one by one: they are being put, not cut.
    for (log, state, key) in [(Log::BeingWritten, Condition::Installing, "installing"), (Log::AtRest, Condition::Missing, "geodata.cut")] {
        let geodata = geodata_of(Ok(57), true, log);
        assert_eq!((geodata.state, geodata.messages[0].key), (state, key));
    }
}

fn one(temp: &TempDir, id: &str) -> Component {
    all(temp).into_iter().find(|c| c.id == id).unwrap()
}

/// (state, keys of the messages)
fn brief(temp: &TempDir, id: &str) -> (Condition, Vec<&'static str>) {
    let component = one(temp, id);
    (component.state, component.messages.iter().map(|m| m.key).collect())
}

/// (closes the launch, remark)
fn launch(temp: &TempDir, id: &str) -> (bool, Option<&'static str>) {
    let component = one(temp, id);
    (component.blocks_launch, component.remark)
}

fn blocks(temp: &TempDir, id: &str) -> bool {
    one(temp, id).blocks_launch
}

fn args(temp: &TempDir, id: &str, key: &str) -> Value {
    Value::from(one(temp, id).messages.into_iter().find(|m| m.key == key).unwrap().args)
}

/// A sparse file: `length` bytes that take no place on the disk.
pub fn sparse(root: &Path, relative: &str, length: u64) {
    let path = root.join(relative);
    fs::create_dir_all(path.parent().unwrap()).unwrap();
    fs::write(&path, "").unwrap();
    assert!(Command::new("fsutil").args(["sparse", "setflag"]).arg(&path).output().unwrap().status.success());
    File::options().write(true).open(&path).unwrap().set_len(length).unwrap();
}

fn sized_file(temp: &TempDir, relative: &str, length: u64) {
    sparse(temp.path(), relative, length);
}

/// Everything but the voice.
pub fn installed() -> TempDir {
    let temp = TempDir::new();
    temp.folder(r"tools\jdk-27+35");
    temp.folder(r"tools\apache-ant-1.10.15");
    temp.file(r"L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip", "zip");
    temp.folder(r"server\game\config");
    temp.file(LOG_02, "\u{FEFF}=== SETUP 02 FINISHED ===\r\n");
    for number in 0..139 {
        temp.file(&format!(r"server\game\data\geodata\{number}_20.l2j"), "");
    }
    temp.folder(r"server\game\data\aibots\kb");
    temp.file(LOG_09, "SETUP 09 FINISHED\r\n");
    built_project(&temp);
    temp.file(r"llm\bin\llama-server.exe", "");
    sized_file(&temp, MODEL, 2_000_000_001);
    temp.file(r"setup\08_llm.ps1", "param([string]$Build = 'auto')\r\n");
    temp.file(VOICE_SETUP, "");
    temp.file(r"client\system\l2.exe", "");
    temp.file("hosts", GOOD_HOSTS);
    temp
}

#[test]
fn complete_project() {
    let temp = installed();
    let components = all(&temp);
    let wizard = |step| Fix::Wizard { step };
    let seen: Vec<_> = components.iter().map(|c| (c.id, c.state, c.launch_part, c.optional, c.fix)).collect();
    assert_eq!(
        seen,
        [
            ("core", Good, true, false, wizard("build")),
            ("database", Good, true, false, wizard("db")),
            ("geodata", Good, false, false, wizard("geo")),
            ("bots", Good, true, false, wizard("bots")),
            ("llm", Good, false, false, Fix::LocalAi),
            ("voice", Missing, false, true, Fix::File { file: VOICE_SETUP }),
            ("client", Good, false, false, wizard("client")),
        ]
    );
    assert!(components.iter().all(|c| !c.blocks_launch && c.remark.is_none()));
    assert_eq!(args(&temp, "geodata", "geodata.ok"), json!({"count": 139}));
}

#[test]
fn empty_project() {
    let temp = TempDir::new();
    let components = all(&temp);
    assert!(components.iter().all(|c| c.state == Missing));
    let blocking: Vec<&str> = components.iter().filter(|c| c.blocks_launch).map(|c| c.id).collect();
    assert_eq!(blocking, ["core", "database", "bots"]);
    assert_eq!(args(&temp, "core", "core.parts"), json!({"parts": ["jdk", "ant", "mobius"]}));
    assert_eq!(args(&temp, "llm", "llm.parts"), json!({"parts": ["engine", "chatModel"]}));
}

#[test]
fn core_states() {
    let temp = installed();
    assert_eq!(brief(&temp, "core"), (Good, vec!["core.ok"]));
    let mark = temp.file(r"setup\logs\09_core_unfit.txt", "");
    assert_eq!(brief(&temp, "core"), (Attention, vec!["core.unfit"]));
    assert_eq!(launch(&temp, "core"), (false, Some("coreUnfit")));
    fs::remove_dir(temp.path().join(r"tools\apache-ant-1.10.15")).unwrap();
    assert_eq!(brief(&temp, "core"), (Attention, vec!["core.unfit", "core.parts"]));
    fs::remove_file(mark).unwrap();
    assert_eq!(brief(&temp, "core"), (Missing, vec!["core.parts"]));
    assert_eq!(args(&temp, "core", "core.parts"), json!({"parts": ["ant"]}));
    // A downloaded archive is not a folder.
    temp.file(r"tools\apache-ant-1.10.15.zip", "");
    assert_eq!(one(&temp, "core").state, Missing);
}

/// The wizard opens the launch by the database and the bots alone; the core matters while one of them is to be made, and its
/// Java always: the server is started with it.
#[test]
fn core_closes_the_launch_only_before_the_database_and_the_bots() {
    let temp = installed();
    fs::remove_dir(temp.path().join(r"tools\apache-ant-1.10.15")).unwrap();
    assert_eq!(launch(&temp, "core"), (false, Some("coreParts")));
    temp.file(LOG_09, "SETUP 09 FAILED");
    assert!(blocks(&temp, "core"));
    temp.file(LOG_09, "SETUP 09 FINISHED");
    temp.file(LOG_02, "SETUP 02 FAILED");
    assert!(blocks(&temp, "core"));
    temp.file(LOG_02, "SETUP 02 FINISHED");
    assert!(!blocks(&temp, "core"));
    fs::remove_dir(temp.path().join(r"tools\jdk-27+35")).unwrap();
    assert!(blocks(&temp, "core"));
}

#[test]
fn database_states() {
    let temp = TempDir::new();
    temp.file(LOG_02, "SETUP 02 FINISHED");
    assert_eq!(brief(&temp, "database"), (Missing, vec!["database.noServer"]));
    assert!(blocks(&temp, "database"));
    temp.folder(r"server\game\config");
    assert_eq!(brief(&temp, "database"), (Good, vec!["database.ok"]));
    assert_eq!(launch(&temp, "database"), OPEN);
    temp.file(LOG_02, "SETUP 02 FAILED");
    assert_eq!(brief(&temp, "database"), (Missing, vec!["database.notFinished"]));
    assert!(blocks(&temp, "database"));
    // As the wizard: once finished stays finished.
    let log = temp.file(LOG_02, "SETUP 02 FINISHED\r\nSETUP 02 FAILED");
    assert_eq!(one(&temp, "database").state, Good);
    // A log that cannot be read is no finished step for the wizard either.
    let _exclusive = File::options().read(true).share_mode(0).open(&log).unwrap();
    assert_eq!(brief(&temp, "database"), (Attention, vec!["unreadable"]));
    assert_eq!(args(&temp, "database", "unreadable"), json!({"file": LOG_02}));
    assert!(blocks(&temp, "database"));
}

#[test]
fn geodata_states() {
    let temp = TempDir::new();
    assert_eq!(brief(&temp, "geodata"), (Missing, vec!["geodata.none"]));
    assert_eq!(launch(&temp, "geodata"), (false, Some("geodataNone")));
    temp.file(r"server\game\data\geodata\Readme.txt", "");
    assert_eq!(one(&temp, "geodata").state, Missing);
    temp.file(r"server\game\data\geodata\20_20.L2J", "");
    assert_eq!(brief(&temp, "geodata"), (Good, vec!["geodata.few"]));
    assert_eq!(args(&temp, "geodata", "geodata.few"), json!({"count": 1, "usual": 139}));
    assert_eq!(launch(&temp, "geodata"), OPEN);
}

#[test]
fn bots_states_by_log() {
    let temp = installed();
    assert_eq!(brief(&temp, "bots"), (Good, vec!["bots.ok"]));
    assert_eq!(launch(&temp, "bots"), OPEN);
    temp.file(LOG_09, "SETUP 09 FINISHED\r\nSETUP 09 FAILED: javac");
    assert_eq!(brief(&temp, "bots"), (Missing, vec!["bots.buildFailed"]));
    assert!(blocks(&temp, "bots"));
    let log = temp.file(LOG_09, "SETUP 09 FAILED: javac\r\nSETUP 09 FINISHED");
    assert_eq!(one(&temp, "bots").state, Good);
    {
        let _exclusive = File::options().read(true).share_mode(0).open(&log).unwrap();
        assert_eq!(brief(&temp, "bots"), (Attention, vec!["unreadable"]));
        assert!(blocks(&temp, "bots"));
    }
    // The launch step of the wizard looks only at the log of the build.
    fs::remove_dir(temp.path().join(r"server\game\data\aibots\kb")).unwrap();
    assert_eq!(brief(&temp, "bots"), (Missing, vec!["bots.noKb"]));
    assert_eq!(launch(&temp, "bots"), (false, Some("botsNoKb")));
    fs::remove_file(&log).unwrap();
    assert_eq!(brief(&temp, "bots"), (Missing, vec!["bots.notBuilt", "bots.noKb"]));
    assert!(blocks(&temp, "bots"));
}

#[test]
fn bots_states_by_record() {
    let temp = installed();
    touch(&temp.path().join(r"kb\npcs.json"), 60);
    assert_eq!(one(&temp, "bots").state, Good);
    for name in ["d", "a", "c", "b"] {
        temp.file(&format!(r"src\{name}.java"), "");
    }
    let stale = (false, Some("botsStale"));
    assert_eq!(brief(&temp, "bots"), (Attention, vec!["bots.changed"]));
    assert_eq!(launch(&temp, "bots"), stale);
    let expected = json!({"count": 4, "files": [r"src\a.java", r"src\b.java", r"src\c.java"]});
    assert_eq!(args(&temp, "bots", "bots.changed"), expected);

    let record = r"server\setup_state\bots_built.txt";
    for (text, key) in [
        ("format\t1\r\nrubbish\r\n", "bots.recordLine"),
        ("format\t2\r\n", "bots.recordFormat"),
        ("format\t1", "bots.recordCut"),
    ] {
        temp.file(record, text);
        assert_eq!(brief(&temp, "bots"), (Attention, vec![key]));
        assert_eq!(launch(&temp, "bots"), stale);
    }
    let path = temp.file(record, b"\xFF\r\n");
    assert_eq!(brief(&temp, "bots"), (Attention, vec!["bots.recordUnreadable"]));
    fs::remove_file(path).unwrap();
    assert_eq!(brief(&temp, "bots"), (Attention, vec!["bots.noRecord"]));
    assert_eq!(launch(&temp, "bots"), stale);
}

#[test]
fn llm_states() {
    let temp = TempDir::new();
    temp.file(r"llm\bin\llama-server.exe", "");
    assert_eq!(brief(&temp, "llm"), (Missing, vec!["llm.parts", "llm.bigNo"]));
    assert_eq!(launch(&temp, "llm"), (false, Some("llmWizard")), "there is no step 08 here");
    temp.file(MODEL, "a download that stopped");
    assert_eq!(brief(&temp, "llm"), (Missing, vec!["llm.modelPartial", "llm.bigNo"]));
    sized_file(&temp, MODEL, 2_000_000_000);
    assert_eq!(one(&temp, "llm").state, Missing);
    sized_file(&temp, MODEL, 2_000_000_001);
    assert_eq!(brief(&temp, "llm"), (Good, vec!["llm.ok", "llm.bigNo"]));
    assert_eq!(launch(&temp, "llm"), OPEN);
    temp.file(r"llm\models\Qwen3-8B-Q4_K_M.gguf", "");
    assert_eq!(brief(&temp, "llm"), (Good, vec!["llm.ok", "llm.bigYes"]));
}

#[test]
fn voice_states() {
    let temp = TempDir::new();
    temp.file(VOICE_SETUP, "");
    temp.file(r"voice\voice.ini", "");
    assert_eq!(brief(&temp, "voice"), (Missing, vec!["voice.none"]));
    // Step 25 has a part for every address it tries.
    for part in [r"voice\whisper\ggml-small.bin.part", r"voice\voices\ru_RU-irina-medium.onnx.part2", r"voice\whisper-bin-x64.zip.PART1"] {
        let part = temp.file(part, "");
        assert_eq!(brief(&temp, "voice"), (Attention, vec!["voice.unfinished"]));
        fs::remove_file(part).unwrap();
    }
    temp.file(VOICE[0], "");
    assert_eq!(brief(&temp, "voice"), (Attention, vec!["voice.partial"]));
    assert_eq!(args(&temp, "voice", "voice.partial"), json!({"missing": 6, "total": 7}));
    assert_eq!(launch(&temp, "voice"), OPEN);
    for file in VOICE {
        temp.file(file, "");
    }
    assert_eq!(brief(&temp, "voice"), (Good, vec!["voice.ok"]));
}

#[test]
fn voice_by_the_version_of_the_project() {
    let temp = TempDir::new();
    temp.file(VOICE[0], "");
    assert!(all(&temp).iter().all(|c| c.id != "voice"));
    temp.file(VOICE_SETUP, "");
    assert_eq!(one(&temp, "voice").fix, Fix::File { file: VOICE_SETUP });
    temp.file(r"setup\00_wizard_voice.ps1", "");
    assert_eq!(one(&temp, "voice").fix, Fix::Wizard { step: "voice" });
    // An older step 25 has no lock.
    temp.file(STEP_VOICE.file, "$VoiceDir = 'voice'");
    assert_eq!(one(&temp, "voice").fix, Fix::Wizard { step: "voice" });
    temp.file(STEP_VOICE.file, "$LockFile = 'logs\\25_voice.lock'");
    assert_eq!(one(&temp, "voice").fix, Fix::Setup);
}

/// Whatever is wrong with the game itself, the start of the world stays open.
#[test]
fn client_states() {
    let temp = TempDir::new();
    let hosts = temp.file("hosts", GOOD_HOSTS);
    assert_eq!(brief(&temp, "client"), (Missing, vec!["client.none"]));
    assert_eq!(launch(&temp, "client"), OPEN);
    temp.file(r"client\system\l2.exe", "");
    assert_eq!(brief(&temp, "client"), (Good, vec!["client.ok"]));
    assert_eq!(launch(&temp, "client"), OPEN);
    {
        let _exclusive = File::options().read(true).share_mode(0).open(&hosts).unwrap();
        assert_eq!(brief(&temp, "client"), (Attention, vec!["unreadable"]));
        assert_eq!(launch(&temp, "client"), OPEN);
    }
    temp.file("hosts", "#127.0.0.1 l2authd.lineage2.com");
    assert_eq!(brief(&temp, "client"), (Attention, vec!["client.noHosts"]));
    assert_eq!(launch(&temp, "client"), OPEN);
    fs::remove_file(&hosts).unwrap();
    assert_eq!(brief(&temp, "client"), (Attention, vec!["client.noHosts"]));
}

/// (the 8B model is installed, start_llm.bat will start it, the message about it)
fn big_model(temp: &TempDir) -> (bool, bool, &'static str) {
    let installed = models(&Places { root: temp.path().to_path_buf(), hosts: temp.path().join("hosts") });
    let (_, messages) = brief(temp, "llm");
    (installed.memory, installed.memory_starts, *messages.last().unwrap())
}

#[test]
fn the_big_model_starts_by_start_llm() {
    let upper = NEW_START_LLM.to_ascii_uppercase();
    // (the text of start_llm.bat, it asks for the switch)
    let starts: [(Option<&str>, bool); 5] =
        [(None, false), (Some(""), false), (Some(OLD_START_LLM), false), (Some(NEW_START_LLM), true), (Some(&upper), true)];
    for (start, asks) in starts {
        for switch in [false, true] {
            for file in [false, true] {
                let temp = TempDir::new();
                let engine = temp.file(ENGINE, "");
                if let Some(text) = start {
                    temp.file(START_LLM, text);
                }
                if switch {
                    temp.file(BIG_SWITCH, "");
                }
                if file {
                    temp.file(BIG_MODEL_FILE, "");
                }
                let on = !asks || switch;
                let message = match (file, on) {
                    (true, true) => "llm.bigYes",
                    (true, false) => "llm.bigOff",
                    (false, _) => "llm.bigNo",
                };
                let case = format!("start_llm {start:?}, switch {switch}, file {file}");
                assert_eq!(big_model(&temp), (file, file && on, message), "{case}");
                // Without the program nothing starts; the message is about the file and the switch alone.
                fs::remove_file(engine).unwrap();
                assert_eq!(big_model(&temp), (false, false, message), "{case}, no program");
            }
        }
    }
}

#[test]
fn the_switch_of_the_big_model() {
    let temp = TempDir::new();
    temp.file(ENGINE, "");
    temp.file(BIG_MODEL_FILE, "");
    let start = temp.file(START_LLM, NEW_START_LLM);
    // A folder is no switch.
    temp.folder(BIG_SWITCH);
    assert_eq!(big_model(&temp), (true, false, "llm.bigOff"));
    // The state of the component does not follow the 8B model.
    assert_eq!(one(&temp, "llm").state, Missing);
    sized_file(&temp, MODEL, 2_000_000_001);
    assert_eq!(brief(&temp, "llm"), (Good, vec!["llm.ok", "llm.bigOff"]));
    assert_eq!(launch(&temp, "llm"), OPEN);
    // start_llm.bat that cannot be read: as before the switch.
    let _exclusive = File::options().read(true).share_mode(0).open(&start).unwrap();
    assert_eq!(big_model(&temp), (true, true, "llm.bigYes"));
}
