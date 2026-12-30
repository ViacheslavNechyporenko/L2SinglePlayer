// How much memory the game server may take: what is set, what can be chosen on this computer, and whether it can be changed now.
// The file itself is changed only by step 21 of the setup (setup\21_server_memory.ps1): it keeps the line from before and checks
// the limits itself. The rules here repeat it: if it changes, look here too.

use std::collections::HashMap;
use std::fs::File;
use std::io::{self, Read};
use std::path::{Path, PathBuf};
use std::time::{Duration, SystemTime};

use serde::Serialize;

use crate::hidden_step::Step;
use crate::memory::{need, Limit, Parts, GB};
use crate::running::{Activity, Running};
use crate::text::{read_bytes, read_text, FileText};

const STEP: &str = r"setup\21_server_memory.ps1";
pub const LOG: &str = r"setup\logs\21_server_memory.log";
const CONFIG: &str = r"server\game\java.cfg";
/// The line from before the first change; the step makes the file and removes it on the way back.
const BEFORE: &str = r"server\backup\server_memory\java_cfg_before.txt";
/// The first start of the server makes it.
const STARTED: &str = r"server\game\log\java0.log";
/// The step asks Windows two questions and writes one line: a minute is enough on any computer.
const STEP_LIMIT: Duration = Duration::from_secs(60);

/// GB.
pub const VARIANTS: [u32; 5] = [4, 6, 8, 12, 16];
/// GB. What the server comes with from its build (java.cfg of the core).
const BUILT: u32 = 4;
/// GB. What a new server gets on a computer with BIG_COMPUTER GB and more: 101 bots have filled 4 (owner's quiz of 30.12).
const ON_BIG: u32 = 6;
/// GB as written on the box.
const BIG_COMPUTER: u64 = 16;
/// GB the step leaves to Windows, the language models and the game.
const LEFT_TO_OTHERS: u64 = 8;
/// GB the step allows on any computer.
const ALLOWED_ANYWHERE: u64 = 2;
/// GB. The default of the step: more is never advised.
const ADVISED_MOST: u32 = 12;
/// GB Windows and its small programs take beside the world (docs\ARCHITECTURE.md, section 8: 4-5).
const WINDOWS_NEEDS: u64 = 5;

/// The rule of the wizard (Get-L2State of setup\00_wizard_steps.ps1).
const ERROR_LOGS: [&str; 2] = [r"server\game\log\error0.log", r"server\game\log\error1.log"];
/// Bytes. A larger log is not read.
const ERROR_LOG_LIMIT: u64 = 20 * 1024 * 1024;
/// Bytes.
const HEAD_LENGTH: u64 = 64;
const OUT_OF_MEMORY: &[u8] = b"OutOfMemoryError";

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub struct Variant {
    pub gb: u32,
    /// As `bots` counts them.
    pub bots: u32,
    /// The step would take it on this computer.
    pub available: bool,
    pub advised: bool,
}

/// Why it cannot be changed now.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Lock {
    /// This version of the project has no such step.
    NoStep,
    /// A server works, loads or closes: it reads the setting only at its start.
    World,
    /// Another program holds a port of the server.
    Occupied,
    /// Windows did not say whether a server runs.
    Unknown,
    Updating,
    /// There is no size to change: the step would refuse.
    NoSetting,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ServerMemory {
    pub limit: Limit,
    /// The memory of the computer in bytes.
    pub total: Option<u64>,
    pub variants: Vec<Variant>,
    pub can_undo: bool,
    /// The server ran out of it in one of the last runs.
    pub out_of_memory: bool,
    pub locked: Option<Lock>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Change {
    /// GB, one of VARIANTS.
    Set(u32),
    /// Back to the line from before the first change.
    Undo,
}

impl Change {
    pub fn step(self) -> Step {
        let args = match self {
            Change::Set(gb) => vec!["-Gb".to_string(), gb.to_string()],
            Change::Undo => vec!["-Undo".to_string()],
        };
        Step { file: STEP, args, limit: STEP_LIMIT }
    }

    /// The last line of the log of a step that went well.
    pub fn finished(self) -> &'static str {
        match self {
            Change::Set(_) => "SETUP 21 FINISHED",
            Change::Undo => "SETUP 21 UNDO FINISHED",
        }
    }
}

impl ServerMemory {
    pub fn allows(&self, change: Change) -> bool {
        self.locked.is_none()
            && match change {
                Change::Set(gb) => self.variants.iter().any(|one| one.gb == gb && one.available),
                Change::Undo => self.can_undo,
            }
    }
}

/// The size of the last -Xmx: Java takes the last one.
pub fn parse_limit(text: &str) -> Limit {
    const KEY: &str = "-Xmx";
    let Some(start) = text.rfind(KEY) else {
        return Limit::Absent;
    };
    let value = text[start + KEY.len()..].split(|c: char| c.is_whitespace() || c == '"').next().unwrap_or_default();
    let digits = value.trim_end_matches(|c: char| c.is_ascii_alphabetic());
    let unit = match &value[digits.len()..] {
        "" => Some(1),
        "k" | "K" => Some(1 << 10),
        "m" | "M" => Some(1 << 20),
        "g" | "G" => Some(GB),
        "t" | "T" => Some(1 << 40),
        _ => None,
    };
    let bytes = digits.parse::<u64>().ok().zip(unit).and_then(|(number, unit)| number.checked_mul(unit));
    bytes.filter(|bytes| *bytes > 0).map_or(Limit::Unknown, |bytes| Limit::Set { bytes })
}

pub fn read_limit(root: &Path) -> Limit {
    match read_text(&root.join(CONFIG)) {
        FileText::Text(text) => parse_limit(&text),
        FileText::Absent | FileText::Unreadable => Limit::Unknown,
    }
}

/// How many bots the server carries with so much memory: a rough estimate of the step, ~60 for a GB after the first one and a half.
pub fn bots(bytes: u64) -> u32 {
    let bots = (u128::from(bytes) * 60 / u128::from(GB)).saturating_sub(90);
    u32::try_from(bots).unwrap_or(u32::MAX)
}

/// The size written on the box: Windows shows a little less, and the advice must not turn on that little.
fn whole(total: u64) -> u64 {
    total.saturating_add(GB / 2) / GB * GB
}

/// GB a new server gets on this computer. `total` - bytes.
pub fn of_a_new_server(total: Option<u64>) -> u32 {
    if total.is_some_and(|total| whole(total) >= BIG_COMPUTER * GB) { ON_BIG } else { BUILT }
}

/// The server has been unpacked and has never worked, and nobody has chosen its memory: what it gets now. None - it stays as it is.
pub fn for_a_new_server(root: &Path, total: Option<u64>) -> Option<Change> {
    let gb = of_a_new_server(total);
    let is_new = || read_limit(root) == Limit::Set { bytes: u64::from(BUILT) * GB } && !can_undo(root) && !root.join(STARTED).exists();
    (gb > BUILT && has_step(root) && is_new()).then_some(Change::Set(gb))
}

/// `installed` - the parts of the whole world, whatever of it runs now. `total` - bytes.
pub fn variants(total: Option<u64>, installed: Parts) -> Vec<Variant> {
    // The step counts whole GB; a computer "with 16 GB" shows 15.9 and gets what 15 give.
    let allowed = total.map(|total| (total / GB).saturating_sub(LEFT_TO_OTHERS).max(ALLOWED_ANYWHERE));
    let available = |gb: u32| allowed.is_none_or(|most| u64::from(gb) <= most);
    let whole = total.map(whole);
    let fits = |gb: u32| {
        let parts = Parts { limit: Limit::Set { bytes: u64::from(gb) * GB }, ..installed };
        whole.is_some_and(|whole| need(parts, whole).is_some_and(|need| need + WINDOWS_NEEDS * GB <= whole))
    };
    let best = VARIANTS.into_iter().rev().find(|gb| *gb <= ADVISED_MOST && available(*gb) && fits(*gb)).unwrap_or(VARIANTS[0]);
    // The advice is never less than what a new server gets here by itself.
    let best = best.max(of_a_new_server(total));
    VARIANTS
        .into_iter()
        .map(|gb| Variant {
            gb,
            bots: bots(u64::from(gb) * GB),
            available: available(gb),
            advised: total.is_some() && gb == best && available(gb),
        })
        .collect()
}

/// `under_way` - the launcher has started the world, and its process may be not there yet.
pub fn lock(running: &Running, under_way: bool, updating: bool, has_step: bool, limit: Limit) -> Option<Lock> {
    let activities = [running.game_server.activity, running.login_server.activity];
    let any = |wanted: &[Activity]| activities.iter().any(|one| wanted.contains(one));
    if !has_step {
        Some(Lock::NoStep)
    } else if under_way || any(&[Activity::Running, Activity::Starting, Activity::Stopping, Activity::Silent]) {
        Some(Lock::World)
    } else if any(&[Activity::Occupied]) {
        Some(Lock::Occupied)
    } else if activities != [Activity::Stopped; 2] {
        Some(Lock::Unknown)
    } else if updating {
        Some(Lock::Updating)
    } else if !matches!(limit, Limit::Set { .. }) {
        Some(Lock::NoSetting)
    } else {
        None
    }
}

pub fn has_step(root: &Path) -> bool {
    root.join(STEP).is_file()
}

pub fn can_undo(root: &Path) -> bool {
    root.join(BEFORE).is_file()
}

/// What is known of a log of errors.
struct ErrorLog {
    length: u64,
    time: Option<SystemTime>,
    /// The first bytes, with the time of the first record: every run of the server begins a new file under the same name.
    head: Vec<u8>,
    found: bool,
}

/// A log is read again only when it changes, and never while the server writes it: every check would read up to 20 MB.
#[derive(Default)]
pub struct ErrorMemo {
    logs: HashMap<PathBuf, ErrorLog>,
    /// How many times a log was read whole.
    pub read: usize,
}

fn head(log: &Path) -> io::Result<Vec<u8>> {
    let mut head = Vec::new();
    File::open(log)?.take(HEAD_LENGTH).read_to_end(&mut head)?;
    Ok(head)
}

impl ErrorMemo {
    fn says_out_of_memory(&mut self, log: PathBuf) -> bool {
        let Ok(meta) = log.metadata() else {
            return false;
        };
        let (length, time) = (meta.len(), meta.modified().ok());
        if let Some(known) = self.logs.get_mut(&log) {
            if (known.length, known.time) == (length, time) {
                return known.found;
            }
            // The same file has grown: what was found is still there.
            if known.found && length >= known.length && head(&log).is_ok_and(|head| head.starts_with(&known.head)) {
                (known.length, known.time) = (length, time);
                return true;
            }
        }
        if length >= ERROR_LOG_LIMIT {
            return false;
        }
        let Ok(bytes) = read_bytes(&log) else {
            return false;
        };
        self.read += 1;
        let found = bytes.windows(OUT_OF_MEMORY.len()).any(|part| part == OUT_OF_MEMORY);
        let head = bytes[..bytes.len().min(HEAD_LENGTH as usize)].to_vec();
        self.logs.insert(log, ErrorLog { length, time, head, found });
        found
    }

    /// `stopped` - the game server surely does not run. Otherwise the answer is what was found before its start.
    pub fn out_of_memory(&mut self, root: &Path, stopped: bool) -> bool {
        let mut logs = ERROR_LOGS.iter().map(|log| root.join(log));
        if stopped {
            logs.any(|log| self.says_out_of_memory(log))
        } else {
            logs.any(|log| self.logs.get(&log).is_some_and(|known| known.found))
        }
    }
}
