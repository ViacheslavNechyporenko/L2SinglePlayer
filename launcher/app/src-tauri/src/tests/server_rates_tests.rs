// The rates of the world: what is read from Rates.ini, what gets into step 33, when it is closed, and the real step on a small
// project of its own.

use std::collections::BTreeMap;
use std::fs;
use std::io;
use std::path::Path;
use std::sync::Arc;
use std::time::Duration;

use super::start_tests::{inspector, project, FakeWindows, Scene};
use super::step_lock_tests::{hold, BUILD, UPDATE};
use super::TempDir;
use crate::hidden_step::{self, End, FailureKind, Step, StepFailure};
use crate::server_rates::{look, parse, Change, Lock, FINISHED, KEYS, LOG};

const STEP: &str = r"setup\33_server_rates.ps1";
const FILE: &str = r"server\game\config\Rates.ini";
const BEFORE: &str = r"server\backup\rates\Rates_before_33.ini";
const REAL_STEP: &str = include_str!("../../../../../setup/33_server_rates.ps1");

const TEXT: &str = "# RateXp = 99\r\n\r\nRateXp = 10\r\nRateSp=10\r\nRatePartyXp = 1\r\nRatePartySp = 0.5\r\nPetXpRate = 1\r\n\
    RateKarmaLost = -1\r\nQuestItemDropAmountMultiplier = 1\r\nDeathDropChanceMultiplier = 3.3333\r\nDeathDropAmountMultiplier = 3\r\n\
    SpoilDropChanceMultiplier = 1\r\nSpoilDropAmountMultiplier = 10\r\nRaidDropChanceMultiplier = 2\r\nRaidDropAmountMultiplier = 1\r\n\
    DropAmountMultiplierByItemId = 1057,3;57,10;6656,1\r\nDropChanceMultiplierByItemId = 57,7\r\nDropMaxOccurrencesNormal = 2\r\n\
    RateQuestRewardXP = 2\r\nRateQuestRewardSP = 2\r\nRateQuestRewardAdena = 2\r\nRateQuestReward = 1\r\nRateDropManor = 3\r\n";

fn asked(pairs: &[(&str, &str)]) -> BTreeMap<String, String> {
    pairs.iter().map(|(key, value)| (key.to_string(), value.to_string())).collect()
}

#[test]
fn the_values_of_the_file() {
    let values = parse(TEXT);
    assert_eq!(values.len(), KEYS.len());
    for (key, value) in [("RateXp", "10"), ("RateSp", "10"), ("RatePartySp", "0.5"), ("ADENA", "10"), ("DeathDropChanceMultiplier", "3.3333")] {
        assert_eq!(values[key], value, "{key}");
    }
    // What the step does not take is not shown either.
    assert!(!values.contains_key("QuestItemDropAmountMultiplier"));
    let same = |text: &str, wanted: &[(&'static str, &str)]| {
        let wanted: BTreeMap<_, _> = wanted.iter().map(|(key, value)| (*key, value.to_string())).collect();
        assert_eq!(parse(text), wanted, "{text:?}");
    };
    same("\u{FEFF}RateXp = 1.", &[("RateXp", "1.")]);
    // The server takes the last one, and the case of a letter counts.
    same("RateXp=1\nRateXp=5\nratexp=7\n!RateXp=9", &[("RateXp", "5")]);
    same("DropAmountMultiplierByItemId = 1057,3;6656,1\nADENA = 5", &[]);
    same("DropAmountMultiplierByItemId = 57,2.5", &[("ADENA", "2.5")]);
    same("DropAmountMultiplierByItemId = 57,1;157,3;57,4", &[("ADENA", "4")]);
    same("DropAmountMultiplierByItemId = 1057,3; 57,2", &[]);
    same("DropAmountMultiplierByItemId = 57,2\nDropAmountMultiplierByItemId = 6656,1", &[]);
    same("RateXp =", &[("RateXp", "")]);
    same(&format!("RateXp = {}", "9".repeat(5_000)), &[("RateXp", &"9".repeat(32))]);
}

#[test]
fn only_plain_numbers_get_into_the_step() {
    for (key, value) in [("RateXp", "10"), ("RatePartyXp", "0.66666667"), ("RateXp", "10000"), ("DropMaxOccurrencesNormal", "7")] {
        let change = Change::of(&asked(&[(key, value)])).unwrap();
        assert_eq!(change.step().args, ["-Set".to_string(), format!("{key}={value}")]);
    }
    for (key, value) in [
        ("RateXp", ""),
        ("RateXp", "0"),
        ("RateSp", "0.0"),
        ("RateXp", "-1"),
        ("RateXp", "+1"),
        ("RateXp", "1,5"),
        ("RateXp", " 1"),
        ("RateXp", "1e3"),
        ("RateXp", "."),
        ("RateXp", "1."),
        ("RateXp", ".5"),
        ("RateXp", "1.5.5"),
        ("RateXp", "10000.1"),
        ("RateXp", "123456"),
        ("RateXp", "1.123456789"),
        ("RateXp", "٣"),
        ("RateXp", "NaN"),
        ("RateXp", "1;RateSp=2"),
        ("RateXp", "1\" -Undo"),
        ("RateDropManor", "1.5"),
        ("DropMaxOccurrencesNormal", "0"),
        ("RateDropManor", "0"),
        ("ADENA", "0"),
        ("RatePartyXp", "0.00000000"),
        ("QuestItemDropAmountMultiplier", "1"),
        ("RateKarmaLost", "1"),
        ("ratexp", "1"),
        ("", "1"),
    ] {
        // One good rate beside it does not help.
        assert!(Change::of(&asked(&[(key, value), ("PetXpRate", "1")])).is_err(), "{key} = {value:?}");
    }
    assert!(Change::of(&BTreeMap::new()).is_err());
    let both = Change::of(&asked(&[("RateSp", "2.5"), ("ADENA", "5")])).unwrap().step();
    assert_eq!((both.file, both.args, both.limit), (STEP, vec!["-Set".into(), "ADENA=5;RateSp=2.5".into()], Duration::from_secs(60)));
    assert_eq!(Change::Undo.step().args, ["-Undo"]);
}

/// A project with step 33; the step writes the log and nothing else.
fn scene() -> (TempDir, Arc<FakeWindows>) {
    let temp = project();
    temp.file(STEP, "");
    temp.file(FILE, TEXT);
    let windows = FakeWindows::new(Scene::Nothing);
    windows.step_does(good_step);
    (temp, windows)
}

fn write_log(root: &Path, end: &str) {
    fs::write(root.join(LOG), format!("33_server_rates 12/25/2026\r\n\r\n{end}\r\n")).unwrap();
}

fn good_step(root: &Path, step: &Step) -> io::Result<End> {
    if step.args[0] == "-Set" {
        fs::write(root.join(FILE), TEXT.replace("RateXp = 10", "RateXp = 25"))?;
        fs::create_dir_all(root.join(BEFORE).parent().unwrap())?;
        fs::write(root.join(BEFORE), TEXT)?;
    } else {
        fs::rename(root.join(BEFORE), root.join(FILE))?;
    }
    write_log(root, "SETUP 33 FINISHED - the new rates work from the next start of the server.");
    Ok(End::Code(0))
}

#[test]
fn set_and_back_while_the_world_lives_too() {
    let (temp, windows) = scene();
    let inspector = inspector(&temp, &windows);
    for now in [Scene::Nothing, Scene::Works, Scene::GameLoads, Scene::Dark] {
        windows.now(now);
        let seen = inspector.inspect().server_rates.unwrap();
        assert_eq!((seen.values["RateXp"].as_str(), seen.can_undo, seen.locked), ("10", false, None));
        let state = inspector.set_server_rates(&asked(&[("RateXp", "25")])).unwrap();
        let rates = state.server_rates.unwrap();
        assert_eq!((state.step_failure, rates.values["RateXp"].as_str(), rates.can_undo), (None, "25", true));
        let state = inspector.undo_server_rates().unwrap();
        let rates = state.server_rates.unwrap();
        assert_eq!((state.step_failure, rates.values["RateXp"].as_str(), rates.can_undo), (None, "10", false));
    }
    let steps: Vec<_> = windows.steps.lock().unwrap().iter().map(|step| step.args.join(" ")).collect();
    assert_eq!(steps, ["-Set RateXp=25", "-Undo"].repeat(4));
    assert_eq!(windows.starts(), (0, 0));
}

#[test]
fn what_stands_in_the_way() {
    let (temp, windows) = scene();
    let inspector = inspector(&temp, &windows);
    let one = asked(&[("RateXp", "25")]);
    let closed = |state: crate::project::ProjectState, locked: Option<Lock>| {
        assert_eq!(state.step_failure, Some(StepFailure::plain(FailureKind::Closed)));
        assert_eq!(state.server_rates.unwrap().locked, locked);
        assert!(windows.steps.lock().unwrap().is_empty());
    };
    assert!(inspector.set_server_rates(&asked(&[("RateXp", "a lot")])).is_err());
    // Nothing was changed before.
    closed(inspector.undo_server_rates().unwrap(), None);
    // The step would refuse a key the file does not have.
    temp.file(FILE, "RateXp = 10\r\n");
    closed(inspector.set_server_rates(&asked(&[("RateXp", "25"), ("RateSp", "25")])).unwrap(), None);
    for name in [UPDATE, BUILD] {
        let _step = hold(&temp.file(name, ""));
        closed(inspector.set_server_rates(&one).unwrap(), Some(Lock::Updating));
    }
    fs::remove_file(temp.path().join(FILE)).unwrap();
    closed(inspector.set_server_rates(&one).unwrap(), Some(Lock::NoFile));
    fs::remove_file(temp.path().join(STEP)).unwrap();
    closed(inspector.set_server_rates(&one).unwrap(), Some(Lock::NoStep));
}

#[test]
fn the_step_did_not_go_well() {
    let (temp, windows) = scene();
    let inspector = inspector(&temp, &windows);
    windows.step_does(|root, _| {
        write_log(root, "SETUP 33 FAILED: Rates.ini is busy");
        Ok(End::Code(1))
    });
    let state = inspector.set_server_rates(&asked(&[("RateXp", "25")])).unwrap();
    let details = Some("SETUP 33 FAILED: Rates.ini is busy".to_string());
    assert_eq!(state.step_failure, Some(StepFailure { kind: FailureKind::Failed, details }));
    // What the file says, not what was asked for.
    assert_eq!(state.server_rates.unwrap().values["RateXp"], "10");
}

/// The rules of the step are repeated here by hand: its list of keys is ours.
#[test]
fn the_step_knows_the_same_keys() {
    for key in KEYS {
        assert!(REAL_STEP.contains(&format!("'{key}'")), "{key}");
    }
    for words in [FINISHED, "SETUP 33 FAILED", r"backup\rates", "Rates_before_33.ini", r"logs\33_server_rates.log"] {
        assert!(REAL_STEP.contains(words), "{words}");
    }
    assert!(!REAL_STEP.contains("Read-Host"));
    assert!(REAL_STEP.is_ascii());
}

/// The real step in PowerShell, the way the launcher runs it: every key in one argument, and back.
#[test]
fn the_real_step_takes_what_the_launcher_sends() {
    let temp = TempDir::new();
    temp.file(STEP, REAL_STEP);
    temp.file(FILE, TEXT);
    let run = |change: &Change| {
        let log = temp.path().join(LOG);
        let before = hidden_step::written(&log);
        let step = Step { limit: Duration::from_secs(120), ..change.step() };
        hidden_step::failure(hidden_step::run(temp.path(), &step), &log, before, FINISHED)
    };
    let mut wanted = BTreeMap::new();
    for (number, key) in KEYS.into_iter().enumerate() {
        let whole = matches!(key, "DropMaxOccurrencesNormal" | "RateDropManor");
        wanted.insert(key, if whole { format!("{}", number + 1) } else { format!("{}.12345678", number + 1) });
    }
    let pairs: BTreeMap<String, String> = wanted.iter().map(|(key, value)| (key.to_string(), value.clone())).collect();
    assert_eq!(run(&Change::of(&pairs).unwrap()), None);
    let after = look(temp.path(), false);
    assert_eq!((&after.values, after.can_undo, after.locked), (&wanted, true, None));
    assert!(fs::read_to_string(temp.path().join(FILE)).unwrap().contains("= 1057,3;57,6.12345678;6656,1\r\n"));
    assert_eq!(run(&Change::Undo), None);
    assert_eq!(fs::read_to_string(temp.path().join(FILE)).unwrap(), TEXT);
    assert!(!look(temp.path(), false).can_undo);
}
