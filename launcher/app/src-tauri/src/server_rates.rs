// The rates of the world (server\game\config\Rates.ini): what the file says now, and the step that changes it (ADR-2002). The file
// is written only by step 33 of the setup (setup\33_server_rates.ps1), the server reads it only at its start. The numbers here are
// those of the file; the total rates, the parity of the drop with the experience and the presets are counted by the page
// (src\rates.ts). The rules of a number repeat the step: if they change, look here.

use std::collections::BTreeMap;
use std::path::Path;
use std::time::Duration;

use serde::Serialize;

use crate::hidden_step::Step;
use crate::text::{read_text, FileText};

const STEP: &str = r"setup\33_server_rates.ps1";
pub const LOG: &str = r"setup\logs\33_server_rates.log";
/// The last line of the log of a step that went well, both ways.
pub const FINISHED: &str = "SETUP 33 FINISHED";
const CONFIG: &str = r"server\game\config\Rates.ini";
/// The file from before the first change; the step makes it and removes it on the way back.
const BEFORE: &str = r"server\backup\rates\Rates_before_33.ini";
/// The step rewrites one small file: a minute is enough on any computer.
const STEP_LIMIT: Duration = Duration::from_secs(60);

/// Not a key of the file: the amount of adena, the entry of ADENA_ID in the list ADENA_LIST (the word of steps 16 and 33).
const ADENA: &str = "ADENA";
const ADENA_LIST: &str = "DropAmountMultiplierByItemId";
const ADENA_ID: &str = "57";

/// What the step takes, all of it. QuestItemDropAmountMultiplier is left out on purpose: above 1 it breaks quests (ADR-0056).
pub const KEYS: [&str; 18] = [
    "RateXp",
    "RateSp",
    "RatePartyXp",
    "RatePartySp",
    "PetXpRate",
    ADENA,
    "DeathDropChanceMultiplier",
    "DeathDropAmountMultiplier",
    "SpoilDropChanceMultiplier",
    "SpoilDropAmountMultiplier",
    "DropMaxOccurrencesNormal",
    "RateQuestRewardXP",
    "RateQuestRewardSP",
    "RateQuestRewardAdena",
    "RateQuestReward",
    "RaidDropChanceMultiplier",
    "RaidDropAmountMultiplier",
    "RateDropManor",
];
/// The server reads them as whole numbers.
const WHOLE: [&str; 2] = ["DropMaxOccurrencesNormal", "RateDropManor"];
const MOST: f64 = 10_000.0;
/// Digits before and after the point.
const DIGITS: (usize, usize) = (5, 8);
/// Characters of a value of the file on the page: a number is shorter.
const SHOWN: usize = 32;

/// Why they cannot be changed now.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Lock {
    /// This version of the project has no such step.
    NoStep,
    /// The server is not installed yet, or the file could not be read.
    NoFile,
    Updating,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ServerRates {
    /// Those of KEYS the file has, each as it is written there.
    pub values: BTreeMap<&'static str, String>,
    pub can_undo: bool,
    pub locked: Option<Lock>,
}

/// As the server and the step look for it: no blanks around the id, the last one of two.
fn adena(list: &str) -> Option<&str> {
    list.split(';').rev().filter_map(|entry| entry.split_once(',')).find(|(id, _)| *id == ADENA_ID).map(|(_, amount)| amount.trim())
}

/// Of a key written twice the server takes the last one.
pub fn parse(text: &str) -> BTreeMap<&'static str, String> {
    let mut values = BTreeMap::new();
    for line in text.trim_start_matches('\u{FEFF}').lines() {
        let line = line.trim();
        if line.starts_with(['#', '!']) {
            continue;
        }
        let Some((name, value)) = line.split_once('=') else {
            continue;
        };
        let (name, value) = (name.trim(), value.trim());
        let short = |value: &str| value.chars().take(SHOWN).collect();
        if name == ADENA_LIST {
            // A list without the adena takes it away from the one above.
            match adena(value) {
                Some(amount) => values.insert(ADENA, short(amount)),
                None => values.remove(ADENA),
            };
        } else if let Some(key) = KEYS.into_iter().find(|key| *key == name && *key != ADENA) {
            values.insert(key, short(value));
        }
    }
    values
}

pub fn look(root: &Path, updating: bool) -> ServerRates {
    let values = match read_text(&root.join(CONFIG)) {
        FileText::Text(text) => parse(&text),
        FileText::Absent | FileText::Unreadable => BTreeMap::new(),
    };
    let locked = if !root.join(STEP).is_file() {
        Some(Lock::NoStep)
    } else if values.is_empty() {
        Some(Lock::NoFile)
    } else if updating {
        Some(Lock::Updating)
    } else {
        None
    };
    ServerRates { values, can_undo: root.join(BEFORE).is_file(), locked }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Change {
    /// Checked pairs: only `of` makes them.
    Set(Vec<(&'static str, String)>),
    /// Back to the rates from before the first change.
    Undo,
}

/// Digits with one point at most: no sign, no exponent, nothing that means something to a command line. No rate is a zero (owner,
/// 25.12); below 1 may be the multipliers of a party and of a pet, the page does not let a rate itself go there.
fn fits(key: &str, value: &str) -> bool {
    let (whole, part) = value.split_once('.').map_or((value, None), |(whole, part)| (whole, Some(part)));
    let digits = |text: &str, most: usize| (1..=most).contains(&text.len()) && text.bytes().all(|byte| byte.is_ascii_digit());
    digits(whole, DIGITS.0)
        && part.is_none_or(|part| digits(part, DIGITS.1) && !WHOLE.contains(&key))
        && value.parse::<f64>().is_ok_and(|number| number > 0.0 && number <= MOST)
}

impl Change {
    /// What the page asks for. The keys go into the step from KEYS, a value only when it is a plain number: no free text of the
    /// page gets into the command line.
    pub fn of(asked: &BTreeMap<String, String>) -> Result<Self, String> {
        if asked.is_empty() {
            return Err("no rates to change".to_string());
        }
        let pair = |(name, value): (&String, &String)| {
            let key = KEYS.into_iter().find(|key| key == name).ok_or_else(|| "a rate the launcher does not know".to_string())?;
            fits(key, value).then(|| (key, value.clone())).ok_or_else(|| format!("{key}: not a number the server takes"))
        };
        asked.iter().map(pair).collect::<Result<_, _>>().map(Self::Set)
    }

    pub fn step(&self) -> Step {
        let args = match self {
            Self::Set(pairs) => {
                let pairs: Vec<_> = pairs.iter().map(|(key, value)| format!("{key}={value}")).collect();
                vec!["-Set".to_string(), pairs.join(";")]
            }
            Self::Undo => vec!["-Undo".to_string()],
        };
        Step { file: STEP, args, limit: STEP_LIMIT }
    }
}

impl ServerRates {
    pub fn allows(&self, change: &Change) -> bool {
        self.locked.is_none()
            && match change {
                Change::Set(pairs) => pairs.iter().all(|(key, _)| self.values.contains_key(key)),
                Change::Undo => self.can_undo,
            }
    }
}
