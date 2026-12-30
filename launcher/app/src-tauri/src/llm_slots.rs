// How many slots the bot AI model (Qwen3-4B, port 8080) keeps: what llm\slots_4b.txt says, what the model at work was started
// with, and whether the video memory was short at its last start (ADR-0100). The file is written only by step 30 of the setup
// (setup\30_llm_slots.ps1); llm\run_4b.bat reads it when the model starts. The rules here repeat both: if they change, look here.

use std::fs::Metadata;
use std::io::Read;
use std::path::{Path, PathBuf};
use std::time::{Duration, SystemTime};

use serde::Serialize;

use crate::hidden_step::Step;
use crate::running::{Observed, CHAT_MODEL_PORT, MODEL};
use crate::text::{is_absent, open_shared};

const STEP: &str = r"setup\30_llm_slots.ps1";
pub const LOG: &str = r"setup\logs\30_llm_slots.log";
/// The last line of the log of a step that went well.
pub const FINISHED: &str = "SETUP 30 FINISHED";
const SLOTS_FILE: &str = r"llm\slots_4b.txt";
const MODEL_LOG: &str = r"llm\logs\llm_4b.log";
/// The step writes one short line: a minute is enough on any computer.
const STEP_LIMIT: Duration = Duration::from_secs(60);

/// What run_4b.bat takes without the file.
pub const DEFAULT_SLOTS: u32 = 2;
/// What step 30 writes; anything else in the file is the player's own.
pub const VARIANTS: [u32; 2] = [1, 2];
/// Bytes of the file: run_4b.bat takes only its first line.
const FILE_LIMIT: u64 = 4096;
/// Characters of an own value shown on the page.
const OWN_LENGTH: usize = 16;
/// Bytes. The model writes its log anew at every start, and the lines of the start come first: only the head is read.
pub const HEAD_LIMIT: u64 = 256 * 1024;
/// The first line of every start of llama-server.
const START_LINE: &str = "llama_server: initializing";
const SLOTS_KEY: &str = "n_slots = ";
/// Lower case: the video memory was not enough.
const SHORT_OF_MEMORY: [&str; 2] = ["out of memory", "failed to allocate"];

/// What llm\slots_4b.txt says.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "kind", rename_all = "camelCase")]
pub enum Setting {
    /// One of VARIANTS; no file is DEFAULT_SLOTS.
    Slots { slots: u32 },
    /// The first line as it is (cut short), with the characters one does not see written out.
    Own { text: String },
    /// The file is there and could not be read.
    Unknown,
}

impl Setting {
    /// The number the model will take, if it is a number.
    fn number(&self) -> Option<u32> {
        match self {
            Setting::Slots { slots } => Some(*slots),
            Setting::Own { text } => digits(text),
            Setting::Unknown => None,
        }
    }
}

/// Why it cannot be changed now.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Lock {
    /// This version of the project has no such step.
    NoStep,
    Updating,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LlmSlots {
    pub setting: Setting,
    /// The slots of the model at work on its port now; None - it does not work, or its log does not say.
    pub running: Option<u32>,
    /// Its log says that at its last start the video memory was not enough.
    pub out_of_memory: bool,
    /// With out_of_memory: the slots of that start, if known - its log says them, or the file has not changed since.
    pub failed_with: Option<u32>,
    /// With out_of_memory: the file was changed after that start - what it says now has not been tried yet.
    pub changed_since: bool,
    /// The model at work has another number than the file: the file works from the next start.
    pub differs: bool,
    pub locked: Option<Lock>,
}

fn digits(text: &str) -> Option<u32> {
    (!text.is_empty() && text.bytes().all(|byte| byte.is_ascii_digit())).then(|| text.parse().ok()).flatten()
}

/// The first line as run_4b.bat takes it: "set /p" keeps the BOM, an empty line leaves the default.
pub fn parse_setting(bytes: &[u8]) -> Setting {
    let text = String::from_utf8_lossy(bytes);
    let line = text.split('\n').next().unwrap_or_default().trim();
    if line.is_empty() {
        return Setting::Slots { slots: DEFAULT_SLOTS };
    }
    match digits(line) {
        Some(slots) if VARIANTS.contains(&slots) => Setting::Slots { slots },
        _ => {
            let mut shown: String = line
                .chars()
                .take(OWN_LENGTH)
                .map(|c| if c.is_control() || c == '\u{FEFF}' { format!("<U+{:04X}>", c as u32) } else { c.to_string() })
                .collect();
            if line.chars().count() > OWN_LENGTH {
                shown.push('…');
            }
            Setting::Own { text: shown }
        }
    }
}

pub fn read_setting(root: &Path) -> Setting {
    let mut bytes = Vec::new();
    match open_shared(&root.join(SLOTS_FILE)).and_then(|file| file.take(FILE_LIMIT).read_to_end(&mut bytes)) {
        Ok(_) => parse_setting(&bytes),
        Err(error) if is_absent(&error) => Setting::Slots { slots: DEFAULT_SLOTS },
        Err(_) => Setting::Unknown,
    }
}

/// What the log says of the last start of the model.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct Launch {
    pub slots: Option<u32>,
    pub out_of_memory: bool,
}

/// The lines after the last start line; None - no start in the text.
pub fn parse_head(text: &str) -> Option<Launch> {
    let start = text.rfind(START_LINE)?;
    let after = &text[start..];
    let slots = after.find(SLOTS_KEY).and_then(|at| {
        let rest = &after[at + SLOTS_KEY.len()..];
        digits(&rest[..rest.find(|c: char| !c.is_ascii_digit()).unwrap_or(rest.len())])
    });
    let lower = after.to_lowercase();
    Some(Launch { slots, out_of_memory: SHORT_OF_MEMORY.iter().any(|words| lower.contains(words)) })
}

/// The process of llama-server on the port of the bot AI model.
pub fn model_pid(seen: &Observed) -> Option<u32> {
    let names = seen.processes.as_ref()?;
    let is_model = |pid: &u32| names.get(pid).is_some_and(|name| MODEL.iter().any(|one| one.eq_ignore_ascii_case(name)));
    seen.listeners_v4
        .iter()
        .chain(&seen.listeners_v6)
        .flatten()
        .filter(|(port, _)| *port == CHAT_MODEL_PORT)
        .map(|(_, pid)| *pid)
        .find(is_model)
}

#[derive(Debug, Clone, PartialEq, Eq)]
enum Key {
    /// The model at work: its head does not change any more.
    Pid(u32),
    /// The file as it was read: the model is not at work, or it has not written its start yet.
    File { length: u64, time: Option<SystemTime> },
}

struct Known {
    log: PathBuf,
    key: Key,
    /// The pid of the model at work when it was read.
    pid: Option<u32>,
    launch: Option<Launch>,
}

/// The log is read again only when it may say something new: once for the model at work, by its size and time otherwise.
/// The model writes it on every answer, and the launcher looks every few seconds.
#[derive(Default)]
pub struct LogMemo {
    known: Option<Known>,
    /// How many times the head of the log was read.
    pub read: usize,
}

fn file_key(meta: &Metadata) -> Key {
    Key::File { length: meta.len(), time: meta.modified().ok() }
}

impl LogMemo {
    /// `pid` - the model at work on its port.
    pub fn launch(&mut self, root: &Path, pid: Option<u32>) -> Option<Launch> {
        let log = root.join(MODEL_LOG);
        let meta = log.metadata().ok();
        if let Some(known) = self.known.as_ref().filter(|known| known.log == log && known.pid == pid) {
            let same = match (&known.key, &meta) {
                (Key::Pid(_), _) => true,
                (key, Some(meta)) => *key == file_key(meta),
                (_, None) => false,
            };
            if same {
                return known.launch;
            }
        }
        let Some(meta) = meta else {
            self.known = None;
            return None;
        };
        let mut head = Vec::new();
        let read = open_shared(&log).and_then(|file| file.take(HEAD_LIMIT).read_to_end(&mut head));
        if read.is_err() {
            self.known = None;
            return None;
        }
        self.read += 1;
        let launch = parse_head(&String::from_utf8_lossy(&head));
        // Settled: the start has said its number, or the head is full and nothing more comes into it.
        let settled = launch.is_some_and(|launch| launch.slots.is_some()) || head.len() as u64 >= HEAD_LIMIT;
        let key = match pid {
            Some(pid) if settled => Key::Pid(pid),
            _ => file_key(&meta),
        };
        self.known = Some(Known { log, key, pid, launch });
        launch
    }
}

pub fn has_step(root: &Path) -> bool {
    root.join(STEP).is_file()
}

pub fn lock(has_step: bool, updating: bool) -> Option<Lock> {
    if !has_step {
        Some(Lock::NoStep)
    } else if updating {
        Some(Lock::Updating)
    } else {
        None
    }
}

/// With what slots the start that ran short of video memory went, and whether the file was changed after it:
/// (failed_with, changed_since). The memory of the context is taken before the line with n_slots, so a start that fell
/// usually does not say its number; then the file says it, if it is not newer than the log (run_4b.bat reads it before the
/// start, the model writes its log from the start on). `file_time` - None: no file (or its time is unknown); `log_time` - the
/// log of the model. A value of its own and a file that could not be read say nothing.
pub fn shortage(
    launch: &Launch,
    setting: &Setting,
    file_time: Option<SystemTime>,
    log_time: Option<SystemTime>,
) -> (Option<u32>, bool) {
    if !launch.out_of_memory {
        return (None, false);
    }
    if let Some(said) = launch.slots {
        // The log names its number; a file newer than the log with another number was changed after that start.
        let newer = matches!((file_time, log_time), (Some(file), Some(log)) if file > log);
        return (Some(said), newer && setting.number() != Some(said));
    }
    match (file_time, log_time) {
        (Some(file), Some(log)) if file <= log => match setting {
            Setting::Slots { slots } => (Some(*slots), false),
            Setting::Own { .. } | Setting::Unknown => (None, false),
        },
        (Some(_), Some(_)) => (None, true),
        _ => (None, false),
    }
}

fn modified(path: &Path) -> Option<SystemTime> {
    path.metadata().ok().and_then(|meta| meta.modified().ok())
}

/// `pid` - the model at work on its port; `updating` - the update or the build of the project runs.
pub fn look(root: &Path, pid: Option<u32>, memo: &mut LogMemo, updating: bool) -> LlmSlots {
    let setting = read_setting(root);
    let launch = memo.launch(root, pid).unwrap_or_default();
    let running = pid.and(launch.slots);
    let differs = running.zip(setting.number()).is_some_and(|(running, file)| running != file);
    let (failed_with, changed_since) = if launch.out_of_memory {
        shortage(&launch, &setting, modified(&root.join(SLOTS_FILE)), modified(&root.join(MODEL_LOG)))
    } else {
        (None, false)
    };
    LlmSlots {
        setting,
        running,
        out_of_memory: launch.out_of_memory,
        failed_with,
        changed_since,
        differs,
        locked: lock(has_step(root), updating),
    }
}

/// One of VARIANTS: nothing else gets into the step.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Change(u32);

impl Change {
    pub fn of(slots: u32) -> Option<Self> {
        VARIANTS.contains(&slots).then_some(Self(slots))
    }

    pub fn step(self) -> Step {
        Step { file: STEP, args: vec!["-Slots".to_string(), self.0.to_string()], limit: STEP_LIMIT }
    }
}
