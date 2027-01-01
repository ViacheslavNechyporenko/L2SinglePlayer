// Whether the memory of this computer is enough for the world: how much the world needs by the settings of this computer, how much
// is free, and what takes the most now. It is an advice and no lock (ADR-0068): whatever could not be read asks nothing.

use std::collections::{HashMap, HashSet};

use serde::Serialize;

use crate::running::{DATABASES, MODEL};
use crate::win_memory::Memory;

/// Bytes of "GB" everywhere in the launcher: that of -Xmx and of Windows.
pub const GB: u64 = 1 << 30;

/// Bytes. Java itself beyond its limit and the login server (-Xmx256m of run\login.bat) - an estimate of ADR-0068.
const SERVER_EXTRA: u64 = GB / 2;
/// Bytes. The context of the 8B model beyond its file - an estimate of ADR-0068: the model runs on the processor, all of it is in
/// the memory.
const MEMORY_MODEL_EXTRA: u64 = GB * 8 / 10;
/// Bytes. The 4B model: ~1 GB (docs\ARCHITECTURE.md, section 8) and its cache of prompts, up to 2 GB (--cache-ram 2048 of
/// llm\run_4b.bat).
const CHAT_MODEL: u64 = 3 * GB;
/// Bytes. The game: docs\ARCHITECTURE.md, section 8.
const GAME: u64 = 2 * GB;
/// Java takes this part of the computer when nothing limits it (its MaxRAMPercentage of 25).
const JAVA_SHARE: u64 = 4;

/// Bytes. A program that takes less is not named: closing it helps nobody.
const HEAVY: u64 = GB / 2;
/// How many programs are named.
const NAMED: usize = 3;
/// The launcher draws its pages with it, and other programs do too.
const WEB_VIEW: &str = "msedgewebview2.exe";
/// The speech recognition of the project (voice\).
const SPEECH: &str = "whisper-server.exe";

/// How much the game server may take: -Xmx of server\game\java.cfg.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(tag = "kind", rename_all = "camelCase")]
pub enum Limit {
    Set {
        bytes: u64,
    },
    /// There is no -Xmx.
    Absent,
    /// The file was not read, or its -Xmx is no size.
    Unknown,
}

/// The parts of the world that will take memory after the start.
#[derive(Debug, Clone, Copy)]
pub struct Parts {
    pub limit: Limit,
    /// The size of its file; None - it runs already or is not installed.
    pub memory_model: Option<u64>,
    pub chat_model: bool,
    pub game: bool,
}

/// Bytes; None - not known.
pub fn need(parts: Parts, total: u64) -> Option<u64> {
    let server = match parts.limit {
        Limit::Set { bytes } => bytes,
        Limit::Absent => total / JAVA_SHARE,
        Limit::Unknown => return None,
    };
    let memory_model = parts.memory_model.map_or(0, |file| file + MEMORY_MODEL_EXTRA);
    let chat_model = if parts.chat_model { CHAT_MODEL } else { 0 };
    let game = if parts.game { GAME } else { 0 };
    Some(server.saturating_add(SERVER_EXTRA + memory_model + chat_model + game))
}

/// In bytes.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub struct WorldMemory {
    pub need: u64,
    pub free: u64,
    pub total: u64,
    pub short: bool,
}

pub fn compare(parts: Parts, computer: Memory) -> Option<WorldMemory> {
    let need = need(parts, computer.total)?;
    Some(WorldMemory { need, free: computer.free, total: computer.total, short: computer.free < need })
}

/// One process.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Program {
    pub pid: u32,
    pub parent: u32,
    pub name: String,
    pub bytes: u64,
    /// A service, or a program out of the folder of Windows: the player did not start it and must not close it.
    pub of_windows: bool,
}

/// A program as the player knows it: all its processes together.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct Heavy {
    /// The file without ".exe".
    pub name: String,
    pub bytes: u64,
}

/// The launcher and the processes that draw its pages. Only those: what the launcher opened is its child as well, a browser for
/// example.
fn own(programs: &[Program], launcher: u32) -> HashSet<u32> {
    let mut own = HashSet::from([launcher]);
    loop {
        let before = own.len();
        let drawn = programs.iter().filter(|one| one.name.eq_ignore_ascii_case(WEB_VIEW) && own.contains(&one.parent));
        let pids: Vec<u32> = drawn.map(|one| one.pid).collect();
        own.extend(pids);
        if own.len() == before {
            return own;
        }
    }
}

/// The programs that take the most, without those that are the world itself. The servers of the world do not run when this is
/// asked: the question comes only before a start.
pub fn heaviest(programs: &[Program], launcher: u32) -> Vec<Heavy> {
    let own = own(programs, launcher);
    let world = |name: &str| MODEL.iter().chain(DATABASES).chain(&[SPEECH]).any(|one| one.eq_ignore_ascii_case(name));
    let mut sums: HashMap<String, Heavy> = HashMap::new();
    for one in programs.iter().filter(|one| !one.of_windows && !own.contains(&one.pid) && !world(&one.name)) {
        let key = one.name.to_lowercase();
        let name = if key.ends_with(".exe") { &one.name[..one.name.len() - 4] } else { &one.name };
        sums.entry(key).or_insert_with(|| Heavy { name: name.to_string(), bytes: 0 }).bytes += one.bytes;
    }
    let mut heavy: Vec<Heavy> = sums.into_values().filter(|one| one.bytes >= HEAVY).collect();
    heavy.sort_by(|a, b| b.bytes.cmp(&a.bytes).then_with(|| a.name.cmp(&b.name)));
    heavy.truncate(NAMED);
    heavy
}

/// What the player is asked instead of the start.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MemoryQuestion {
    #[serde(flatten)]
    pub memory: WorldMemory,
    /// Empty - nothing heavy runs, or Windows did not tell.
    pub programs: Vec<Heavy>,
}
