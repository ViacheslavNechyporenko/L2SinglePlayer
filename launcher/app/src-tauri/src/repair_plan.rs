// "Repair" of the page of the diagnostics (ADR-2011): what each of its works is made of in this folder, how long it takes and why it is
// closed. Only rules and files that are read: the steps of setup\ change the folder, and setup_job.rs runs them. The world is moved by
// step 35, and between its first move and its last word the folder has no whole world: a mark lies there meanwhile, and nothing but the
// end of that very work is open.

use std::fs;
use std::path::{Path, PathBuf};
use std::time::SystemTime;

use serde::{Deserialize, Serialize};

use crate::hidden_step::{written, FailureKind};
use crate::local_db::{self, Mark};
use crate::project_git;
use crate::setup_view::Known;
use crate::setup_plan::{
    has_steps, is_unfinished, lacks, path_fits, runs_of, usual_seconds, Closed, JobKind, Order, StageId, StepFile, STEP_BOTS, STEP_SCHEMA,
    STEP_WORLD,
};
use crate::state::{bots_failed, local_database_is_broken, schema, Component, Log, Schema};
use crate::text::{read_text, FileText};

/// What the player has pressed.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum Work {
    Access,
    Reset,
    Return,
    Rebuild,
    /// With the source files of the core downloaded anew, whatever is wrong with them.
    RebuildFresh,
}

impl Work {
    pub fn kind(self) -> JobKind {
        match self {
            Self::Access => JobKind::Access,
            Self::Reset => JobKind::Reset,
            Self::Return => JobKind::Return,
            Self::Rebuild | Self::RebuildFresh => JobKind::Rebuild,
        }
    }
}

/// The steps for a database that is a service of Windows: they ask for its password in a window of their own.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum DatabaseWindow {
    Access,
    /// The password is lost: a new one is given. The file asks for the administrator itself.
    Password,
}

impl DatabaseWindow {
    pub fn file(self) -> &'static str {
        match self {
            Self::Access => r"setup\02_database.bat",
            Self::Password => r"setup\02a_reset_root.bat",
        }
    }
}

/// Why a work is closed. What closes all the works alike (`Closed`) is told before it.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum RepairClosed {
    /// The files of the project are those of two versions.
    Unfinished,
    /// The mark of step 35 says nothing one can read.
    Strange,
    /// Another world is on its way.
    HalfWorld,
    NotInstalled,
    /// The database is a service of Windows, and it may hold what is not of the game.
    System,
    /// There is no world in the folder of the database.
    NoData,
    /// The database of the folder is not whole: "Access" comes first.
    AccessFirst,
    /// The copy cannot be read or is not complete.
    CopyBroken,
    /// The database of that world was itself not filled to the end: step 02 would ask, and nobody could answer it.
    CopyHalf,
    /// It was made with another MariaDB.
    CopyMariadb,
    /// It was made with another server.
    CopyCore,
    /// It was made by a newer version of the project.
    CopyNewer,
    /// The core is to be built, and the path of the folder is not one for that.
    Path,
    /// The project is older than the launcher.
    NoStep,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct Offer {
    pub stages: Vec<StageId>,
    pub seconds: u64,
    pub closed: Option<RepairClosed>,
}

/// The world that was set aside.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize)]
pub struct WorldCopy {
    /// Unix time in milliseconds; None - its record does not say.
    pub time: Option<u64>,
    pub bytes: Option<u64>,
    /// Of the project then.
    pub version: Option<String>,
}

/// The work on the world that has not come to its end.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum HalfWork {
    Reset,
    Return,
    Strange,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Repairs {
    pub access: Offer,
    /// With `pending` - what is left of it.
    pub reset: Offer,
    /// None - there is no copy.
    #[serde(rename = "return")]
    pub back: Option<Offer>,
    pub rebuild: Offer,
    pub rebuild_fresh: Offer,
    /// The last build did not come out: the source files may be spoiled.
    pub build_failed: bool,
    /// The last one: `back` brings it, and `reset` puts another one in its place.
    pub copy: Option<WorldCopy>,
    /// Where the files of that world lie, from the folder of the game; None - there is nothing to bring back.
    pub copy_folder: Option<String>,
    /// The database of now was not filled to the end: set aside, it could not be brought back.
    pub now_half: bool,
    /// After this work the world of the copy could not come back: the server becomes another version.
    pub rebuild_loses_copy: bool,
    pub fresh_loses_copy: bool,
    pub pending: Option<HalfWork>,
}

impl Repairs {
    pub fn of(&self, work: Work) -> Option<&Offer> {
        match work {
            Work::Access => Some(&self.access),
            Work::Reset => Some(&self.reset),
            Work::Return => self.back.as_ref(),
            Work::Rebuild => Some(&self.rebuild),
            Work::RebuildFresh => Some(&self.rebuild_fresh),
        }
    }
}

/// Written by step 35 before its first move, taken away by its last run.
const PENDING: &str = r"setup\logs\35_world_reset_pending.txt";

/// Where the moves of step 35 are.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Moves {
    /// The world of now goes out, or the copy comes in.
    Going,
    /// All of them are made: the database is next.
    Made,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Pending {
    Reset { moves: Moves, copy: String },
    Return { moves: Moves, copy: String },
    /// It is there and is not understood: nothing is known of the world.
    Strange,
}

/// The value of a line `key=value`.
fn value<'a>(text: &'a str, key: &str) -> Option<&'a str> {
    let of_key = |line: &'a str| line.split_once('=').filter(|(name, _)| name.trim() == key).map(|(_, value)| value.trim());
    text.lines().find_map(of_key).filter(|value| !value.is_empty())
}

/// None - no world is on its way.
pub fn pending(root: &Path) -> Option<Pending> {
    let text = match read_text(&root.join(PENDING)) {
        FileText::Absent => return None,
        FileText::Unreadable => return Some(Pending::Strange),
        FileText::Text(text) => text,
    };
    let copy = value(&text, "copy").unwrap_or_default().to_string();
    let first = value(&text, "format") == Some("1");
    Some(match (value(&text, "op"), value(&text, "state")) {
        (Some("reset"), Some("out")) if first => Pending::Reset { moves: Moves::Going, copy },
        (Some("reset"), Some("database")) if first => Pending::Reset { moves: Moves::Made, copy },
        (Some("return"), Some("out" | "in")) if first => Pending::Return { moves: Moves::Going, copy },
        (Some("return"), Some("database")) if first => Pending::Return { moves: Moves::Made, copy },
        _ => Pending::Strange,
    })
}

const COPIES: &str = "backup";
const COPY_START: &str = "reset_";
const COPY_RECORD: &str = "copy.txt";
const COPY_DATA: &str = r"db_data\mysql";
/// The mark of step 02 beside a database that was not filled to the end; step 35 moves it together with that database.
const HALF_FILLED: &str = r"setup_state\db_schema_incomplete.txt";
/// Where the files of a world are while it is not set aside.
const OLD_PLACE: &str = r"database\data";
/// Whose world the project can read.
const WORLD_FORMAT: &str = r"setup\world_format.txt";
const CORE: &str = "L2J_Mobius";
const CORE_PIN: &str = r"setup\01_core_pin.ps1";
/// Written by step 09 when the bots do not build on this core.
const CORE_UNFIT: &str = r"setup\logs\09_core_unfit.txt";

/// "reset_20261228_101500": one that is still being made or deleted has more in its name.
fn is_copy_name(name: &str) -> bool {
    name.strip_prefix(COPY_START).is_some_and(|time| copy_time(time).is_some())
}

/// "20261228_101500", UTC, in milliseconds since 1970.
pub fn copy_time(text: &str) -> Option<u64> {
    let (day, clock) = text.split_once('_')?;
    let is_number = |text: &str, length| text.len() == length && text.bytes().all(|b| b.is_ascii_digit());
    if !is_number(day, 8) || !is_number(clock, 6) {
        return None;
    }
    let part = |text: &str, from: usize, length: usize| text[from..from + length].parse::<u64>().ok();
    let (year, month, date) = (part(day, 0, 4)?, part(day, 4, 2)?, part(day, 6, 2)?);
    let (hour, minute, second) = (part(clock, 0, 2)?, part(clock, 2, 2)?, part(clock, 4, 2)?);
    if year < 1970 || !(1..=12).contains(&month) || !(1..=31).contains(&date) || hour > 23 || minute > 59 || second > 59 {
        return None;
    }
    // The days of the civil calendar, with the year that begins in March: the leap day is its last one.
    let (year, month) = if month > 2 { (year, month - 3) } else { (year - 1, month + 9) };
    let before = year * 365 + year / 4 - year / 100 + year / 400 + (month * 153 + 2) / 5 + date - 1;
    let days = before.checked_sub(719_468)?;
    Some((days * 86_400 + hour * 3600 + minute * 60 + second) * 1000)
}

/// What is said of a copy in its record.
fn copy_of(record: &str) -> WorldCopy {
    let number = |key| value(record, key).and_then(|number| number.parse::<u64>().ok());
    WorldCopy {
        time: value(record, "time").and_then(copy_time),
        bytes: number("db_bytes").map(|bytes| bytes.saturating_add(number("bots_bytes").unwrap_or(0))),
        version: value(record, "version").map(str::to_string),
    }
}

fn record_of(folder: &Path) -> String {
    match read_text(&folder.join(COPY_RECORD)) {
        FileText::Text(text) => text,
        FileText::Absent | FileText::Unreadable => String::new(),
    }
}

/// The copy to bring back, with its record. One of a database that was never finished is not given back to anybody.
fn last_copy(root: &Path) -> Option<(PathBuf, String)> {
    let entries = fs::read_dir(root.join(COPIES)).ok()?.flatten();
    let is_copy = |entry: &fs::DirEntry| entry.file_name().to_str().is_some_and(is_copy_name) && entry.path().is_dir();
    let mut folders: Vec<PathBuf> = entries.filter(is_copy).map(|entry| entry.path()).collect();
    folders.sort();
    let copies: Vec<_> = folders.into_iter().rev().map(|folder| (record_of(&folder), folder)).collect();
    let says = |state| move |copy: &&(String, PathBuf)| value(&copy.0, "state") == Some(state);
    // The one that step 35 takes: a newer copy that cannot come back does not hide the world that can. Without a whole one - the newest of
    // the others, to say so.
    let filled = |copy: &&(String, PathBuf)| says("whole")(copy) && !is_half_filled(&copy.1, &copy.0);
    let found = copies.iter().find(filled).or_else(|| copies.iter().find(says("whole")));
    let found = found.or_else(|| copies.iter().find(|copy| !says("unfinished")(copy)));
    found.map(|(record, folder)| (folder.clone(), record.clone()))
}

/// The same of the database that stands in its place now.
fn is_now_half_filled(root: &Path) -> bool {
    root.join("server").join(HALF_FILLED).is_file()
}

/// Whether the database of the copy was not filled to the end: by its record or by the mark that lies in it.
fn is_half_filled(folder: &Path, record: &str) -> bool {
    value(record, "schema_mark") == Some("yes") || folder.join(HALF_FILLED).is_file()
}

/// Why the world of this copy cannot live here. Its files are counted by the step itself: too long for every check.
fn copy_closed(root: &Path, folder: &Path, record: &str) -> Option<RepairClosed> {
    let of_step_35 = value(record, "format") == Some("1") && value(record, "kind") == Some("reset");
    let is_whole = of_step_35 && value(record, "state") == Some("whole") && folder.join(COPY_DATA).is_dir();
    if !is_whole {
        return Some(RepairClosed::CopyBroken);
    }
    if is_half_filled(folder, record) {
        return Some(RepairClosed::CopyHalf);
    }
    // What is not known on either side is judged by the step.
    let differs =
        |of_copy: Option<&str>, now: Option<String>| of_copy.zip(now).is_some_and(|(copy, now)| !copy.eq_ignore_ascii_case(&now));
    // Where the program itself was asked, the step asks the one of now as well: the number in local_db.json may be another.
    if value(record, "mariadb_program").is_none() && differs(value(record, "mariadb"), local_db::version(root)) {
        return Some(RepairClosed::CopyMariadb);
    }
    let core = value(record, "core_sha").filter(|core| !matches!(*core, "none" | "unknown"));
    if differs(core, project_git::head(&root.join(CORE))) {
        return Some(RepairClosed::CopyCore);
    }
    let format = |text: &str| text.trim().parse::<u64>().unwrap_or(0);
    // A project without this file is of the time before the first format.
    let known = match read_text(&root.join(WORLD_FORMAT)) {
        FileText::Text(text) => text.lines().next().map_or(0, format),
        FileText::Absent | FileText::Unreadable => 0,
    };
    (value(record, "world_format").map_or(0, format) > known).then_some(RepairClosed::CopyNewer)
}

/// Step 01 puts it into the old files it could not delete: the new ones are built.
const OLD_IS_REPLACED: &str = ".l2_replaced";

/// What has to be made before the bots are built; None - the source files of the core and its build are in place. The hooks of step 09
/// change these files, so git itself would say nothing of their health.
fn core_stage(root: &Path, components: &[Component]) -> Option<StageId> {
    const FILES: &str = r"L2J_Mobius\L2J_Mobius_CT_0_Interlude";
    let files = root.join(FILES);
    let has_files = files.join("build.xml").is_file() && files.join("java").is_dir() && files.join("dist").is_dir();
    let has_head = project_git::head(&root.join(CORE)).is_some();
    // The download anew broke off with the old files set aside: it brings itself to the end.
    let old = root.join("L2J_Mobius.old");
    let broke_off = old.is_dir() && !old.join(OLD_IS_REPLACED).is_file() && !(has_head && has_files);
    if broke_off || (has_head && !has_files) {
        Some(StageId::CoreFresh)
    } else {
        (!has_head || lacks(components, "core")).then_some(StageId::Core)
    }
}

/// The commit of the core that step 01 downloads.
fn pinned_core(root: &Path) -> Option<String> {
    let FileText::Text(text) = read_text(&root.join(CORE_PIN)) else { return None };
    let named = text.lines().find_map(|line| line.trim().strip_prefix("$L2CoreCommit"))?;
    named.split('\'').nth(1).filter(|commit| project_git::is_sha(commit)).map(str::to_ascii_lowercase)
}

/// The two rebuilds after which the copy of the world would no longer fit the server: step 01 brings the core to the pinned commit, and
/// step 35 does not give a world back to another core.
fn loses_copy(root: &Path, record: &str, rebuild: &[StageId]) -> [bool; 2] {
    let core = value(record, "core_sha").filter(|core| project_git::is_sha(core));
    let (Some(copy), Some(now), Some(pinned)) = (core, project_git::head(&root.join(CORE)), pinned_core(root)) else { return [false; 2] };
    if now == pinned || copy.eq_ignore_ascii_case(&pinned) {
        return [false; 2];
    }
    // With this mark step 01 downloads nothing anew: it changes the core the mark names, and leaves any other one as it is.
    let unfit = match read_text(&root.join(CORE_UNFIT)) {
        FileText::Absent => None,
        FileText::Unreadable => Some(false),
        FileText::Text(text) => {
            let named = text.lines().find_map(|line| line.strip_prefix("head\t"));
            Some(named.is_some_and(|head| head.trim().eq_ignore_ascii_case(&now)))
        }
    };
    let fresh = unfit.unwrap_or(true);
    [(rebuild.contains(&StageId::CoreFresh) && fresh) || (rebuild.contains(&StageId::Core) && unfit == Some(true)), fresh]
}

fn offer(root: &Path, stages: Vec<StageId>, closed: Option<RepairClosed>) -> Offer {
    let builds_core = stages.iter().any(|stage| matches!(stage, StageId::Core | StageId::CoreFresh));
    // The key of step 01 came to the project together with step 35.
    let knows_fresh = !stages.contains(&StageId::CoreFresh) || root.join(STEP_WORLD.file).is_file();
    let closed = closed
        .or_else(|| (builds_core && !path_fits(root)).then_some(RepairClosed::Path))
        .or_else(|| (!knows_fresh || !has_steps(root, &stages)).then_some(RepairClosed::NoStep));
    Offer { seconds: usual_seconds(&stages), closed, stages }
}

/// `components` and `log` - of the same look.
pub fn look(root: &Path, components: &[Component], log: Log) -> Repairs {
    use StageId::{Aside, Bots, CoreFresh, Database, NewDatabase, Schema as Tables, Seal, Swap};
    let pending = pending(root);
    let mark = local_db::mark(root);
    let unfinished = is_unfinished(root).then_some(RepairClosed::Unfinished);
    let base = unfinished.or(match pending {
        Some(Pending::Strange) => Some(RepairClosed::Strange),
        Some(_) => Some(RepairClosed::HalfWorld),
        None => (schema(root, log) == Schema::NoServer).then_some(RepairClosed::NotInstalled),
    });
    let own = base.or_else(|| mark.is_none().then_some(RepairClosed::System));
    let gone = local_db::data_is_gone(root);
    let broken = mark.is_some_and(|mark| local_database_is_broken(root, mark));
    let world = own.or_else(|| (broken && !gone).then_some(RepairClosed::AccessFirst));

    let access = [broken.then_some(Database), Some(Tables)].into_iter().flatten().collect();
    // Without the mark "ready" and the files of a database step 32 has not come to its end.
    let made = mark == Some(Mark::Ready) && local_db::has_data(root);
    // There is nothing to set aside then; the copy may still come back.
    let set_aside = world.or(gone.then_some(RepairClosed::NoData));
    let whole = vec![Aside, NewDatabase, Tables, Seal];
    let (reset, reset_closed) = match &pending {
        Some(Pending::Reset { moves: Moves::Made, .. }) if made => (vec![Tables, Seal], unfinished),
        Some(Pending::Reset { moves: Moves::Made, .. }) => (vec![NewDatabase, Tables, Seal], unfinished),
        Some(Pending::Reset { moves: Moves::Going, .. }) => (whole, unfinished),
        _ => (whole, set_aside),
    };
    let whole = vec![Swap, Tables, Seal];
    let (back, copy) = match &pending {
        // A return that has begun goes on, whatever the copy is.
        Some(Pending::Return { moves: Moves::Made, copy }) => (Some((vec![Tables, Seal], unfinished)), moved_copy(root, copy)),
        Some(Pending::Return { copy, .. }) => (Some((whole, unfinished)), moved_copy(root, copy)),
        // The old world is whole either here or there: it may come back at any moment.
        Some(Pending::Reset { moves, copy }) => {
            let moved = moved_copy(root, copy);
            let in_copy = moved.as_ref().is_some_and(|(folder, record)| is_half_filled(folder, record));
            // Until the moves are made its mark may still be in its old place.
            let is_half = in_copy || (*moves == Moves::Going && is_now_half_filled(root));
            (Some((whole, unfinished.or(is_half.then_some(RepairClosed::CopyHalf)))), moved)
        }
        Some(Pending::Strange) | None => match last_copy(root) {
            Some((folder, record)) => {
                let closed = world.or_else(|| copy_closed(root, &folder, &record));
                (Some((whole, closed)), Some((folder, record)))
            }
            None => (None, None),
        },
    };
    let copy_folder = back.as_ref().map(|_| {
        let folder = copy.as_ref().and_then(|(folder, _)| folder.strip_prefix(root).ok());
        // Nothing of that world has left its place yet.
        folder.map_or_else(|| OLD_PLACE.to_string(), |folder| folder.display().to_string())
    });
    let rebuild: Vec<StageId> = core_stage(root, components).into_iter().chain([Bots]).collect();
    let back = back.map(|(stages, closed)| offer(root, stages, closed));
    let comes_back = copy.as_ref().filter(|_| back.as_ref().is_some_and(|back| back.closed.is_none()));
    let [rebuild_loses_copy, fresh_loses_copy] = comes_back.map_or([false; 2], |(_, record)| loses_copy(root, record, &rebuild));
    Repairs {
        access: offer(root, access, own.or(gone.then_some(RepairClosed::NoData))),
        reset: offer(root, reset, reset_closed),
        back,
        rebuild: offer(root, rebuild, base),
        rebuild_fresh: offer(root, vec![CoreFresh, Bots], base),
        build_failed: bots_failed(components),
        copy: copy.map(|(_, record)| copy_of(&record)).filter(|copy| matches!(pending, None | Some(Pending::Strange)) || *copy != WorldCopy::default()),
        copy_folder,
        now_half: is_now_half_filled(root),
        rebuild_loses_copy,
        fresh_loses_copy,
        pending: pending.map(|pending| match pending {
            Pending::Reset { .. } => HalfWork::Reset,
            Pending::Return { .. } => HalfWork::Return,
            Pending::Strange => HalfWork::Strange,
        }),
    }
}

/// The copy the mark of step 35 names, by its path from the folder of the game. Only inside of the folder of the copies.
fn moved_copy(root: &Path, copy: &str) -> Option<(PathBuf, String)> {
    let path = copy.replace('/', r"\");
    let name = path.strip_prefix(COPIES)?.strip_prefix('\\')?;
    if !name.starts_with(COPY_START) || name.contains(['\\', ':']) {
        return None;
    }
    // While it is being filled its name has more.
    let folder = [name.to_string(), format!("{name}.part")].map(|name| root.join(COPIES).join(name)).into_iter().find(|path| path.is_dir())?;
    let record = record_of(&folder);
    Some((folder, record))
}

/// A press of the button against what the fresh check says. The world is not put to sleep from here: the page offers it before.
pub fn order(work: Work, closed: Option<Closed>, needs_sleep: bool, repairs: &Repairs) -> Result<Order, FailureKind> {
    match closed {
        Some(closed) if closed.by_a_step() => return Err(FailureKind::Busy),
        Some(_) => return Err(FailureKind::Closed),
        None if needs_sleep => return Err(FailureKind::Closed),
        None => {}
    }
    let offer = repairs.of(work).filter(|offer| offer.closed.is_none()).ok_or(FailureKind::Closed)?;
    Ok(Order { kind: work.kind(), look: None, asleep: false, population: None, runs: runs_of(&offer.stages) })
}

/// Whether a repair that broke off before `stage` has come to its end since, by hand for one. `begun` - the beginning of that work: what
/// the logs said before it is not about it.
pub fn is_over(kind: JobKind, stage: StageId, known: &Known, begun: SystemTime) -> bool {
    let left = |stages: &[StageId]| stages.iter().any(|stage| known.install.stages.contains(stage));
    let made = |step: &StepFile| written(&known.root.join(step.log)).is_some_and(|time| time > begun);
    let has_tables = !left(&[StageId::Database, StageId::Schema]);
    match kind {
        // Before the first move there is no mark, and nothing was done either.
        JobKind::Reset | JobKind::Return => {
            !matches!(stage, StageId::Aside | StageId::Swap) && known.repair.pending.is_none() && has_tables
        }
        JobKind::Access => has_tables && made(&STEP_SCHEMA),
        JobKind::Rebuild => !left(&[StageId::Core, StageId::Bots]) && made(&STEP_BOTS),
        JobKind::Install | JobKind::Update | JobKind::Llm | JobKind::Client | JobKind::Voice => false,
    }
}
