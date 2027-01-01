// The database of the game folder itself (step 32 of the setup, ADR-0106): whether there is one, whether its own process works, and
// whether it stayed at work without the world. The start file of the server starts it and a hidden keeper stops it after the
// servers; when they never came, nobody does. Everything is only read here; it is stopped by step 32 itself. The rules repeat
// setup\32_local_db_lib.ps1: if they change there, look here. The settings of the server are never opened: they hold passwords.

use std::io;
use std::path::{Path, PathBuf};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use serde::Serialize;
use serde_json::Value;

use crate::hidden_step::{exit_code, End, FailureKind, Step, StepFailure};
use crate::running::{self, arguments, Activity, DatabaseService, Observed};
use crate::step_lock::is_held;
use crate::text::{is_absent, read_bytes_patiently, read_text, FileText};
use crate::win::lies_in;

const PROGRAM: &str = r"tools\mariadb\bin\mariadbd.exe";
const FOLDER: &str = "database";
pub const CONFIG: &str = r"database\my.ini";
const MARK: &str = r"database\local_db.json";
const DATA: &str = r"database\data\mysql";
/// Held by everything that works with the database: its start, its stop, step 32 and its undo.
const LOCK: &str = r"setup\logs\32_local_db.lock";
/// The Java of the servers of this folder lies here.
const TOOLS: &str = "tools";
/// The start file of the server runs these two; step 02 writes the full path of the Java into them.
const SERVER_FILES: [&str; 2] = [r"run\login.bat", r"run\game.bat"];
/// When the start file of the server has called the database last.
const STARTED: &str = r"setup\logs\32_local_db_keep.start";

const STEP: &str = r"setup\32_local_db_run.ps1";
const LOG: &str = r"setup\logs\32_local_db_run.log";
/// How the log names the lines of the stop; the start and the keeper write into the same file.
const STOP_LINE: &str = "] [Stop ";
const FINISHED: &str = "SETUP 32 FINISHED (local database, -Stop)";
/// The step waits up to 90 and 60 seconds for the database, and a little for the rest.
const STEP_LIMIT: Duration = Duration::from_secs(4 * 60);

/// The keeper stops the database 15 seconds after the servers, so twice as long means that nobody will.
pub const LEFT_ALONE: Duration = Duration::from_secs(30);

/// So long after the start of the database the world is still on its way, and the step refuses to stop it.
pub const JUST_STARTED: Duration = Duration::from_secs(60);

/// What database\local_db.json says.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Mark {
    /// Step 32 has not finished.
    Creating,
    Ready,
    /// It is there and says nothing one can read.
    Bad,
}

/// None - this folder has no database of its own.
pub fn mark(root: &Path) -> Option<Mark> {
    let bytes = match read_bytes_patiently(&root.join(MARK)) {
        Err(e) if is_absent(&e) => return None,
        Err(_) => return Some(Mark::Bad),
        Ok(bytes) => bytes,
    };
    let text = String::from_utf8(bytes).unwrap_or_default();
    let Ok(Value::Object(mark)) = serde_json::from_str(text.trim_start_matches('\u{FEFF}')) else {
        return Some(Mark::Bad);
    };
    // PowerShell takes the text "1" for the number too, and the words in any case.
    let first = mark.get("format").is_some_and(|format| format.as_f64() == Some(1.0) || format.as_str() == Some("1"));
    let state = mark.get("state").and_then(Value::as_str).unwrap_or_default();
    Some(match state.to_ascii_lowercase().as_str() {
        "creating" if first => Mark::Creating,
        "ready" if first => Mark::Ready,
        _ => Mark::Bad,
    })
}

/// Nothing that is in the folder of the data is looked at but this one: MariaDB makes it with every new database.
pub fn has_data(root: &Path) -> bool {
    root.join(DATA).is_dir()
}

/// Set up, and its files are not there: step 32 leaves such a folder alone.
pub fn data_is_gone(root: &Path) -> bool {
    mark(root) == Some(Mark::Ready) && !has_data(root)
}

/// The version of MariaDB that step 32 has written into the mark; None - it says none.
pub fn version(root: &Path) -> Option<String> {
    let FileText::Text(text) = read_text(&root.join(MARK)) else {
        return None;
    };
    let mark: Value = serde_json::from_str(&text).ok()?;
    mark.get("version")?.as_str().map(str::to_string)
}

/// What database\my.ini says.
#[derive(Debug, PartialEq, Eq)]
pub enum Config {
    Absent,
    Unreadable,
    Read {
        /// None - no port one can listen on.
        port: Option<u16>,
        /// A path leads out of this folder: it was moved or copied, and the database does not start.
        elsewhere: bool,
    },
}

pub fn config(root: &Path) -> Config {
    let text = match read_text(&root.join(CONFIG)) {
        FileText::Absent => return Config::Absent,
        FileText::Unreadable => return Config::Unreadable,
        FileText::Text(text) => text,
    };
    let home = format!(r"{}\", root.join(FOLDER).display()).to_lowercase();
    let mut section = String::new();
    let (mut port, mut has_data, mut elsewhere) = (None, false, false);
    for line in text.lines() {
        if let Some(name) = section_name(line) {
            section = name;
            continue;
        }
        let Some((key, value)) = setting(line) else {
            continue;
        };
        let of_server = section == "mysqld";
        if of_server && key == "port" && port.is_none() && !value.is_empty() && value.bytes().all(|b| b.is_ascii_digit()) {
            // The first such line counts, whatever its number is.
            port = Some(value.parse::<u16>().unwrap_or(0));
        }
        let value = value.trim_matches('"');
        has_data |= of_server && key == "datadir" && !value.is_empty();
        if let Some(path) = full_path(value) {
            elsewhere |= !path.to_string_lossy().to_lowercase().starts_with(&home);
        }
    }
    Config::Read { port: port.filter(|port| *port > 0), elsewhere: elsewhere || !has_data }
}

/// `[name]` at the start of a line, in lower case.
fn section_name(line: &str) -> Option<String> {
    let (name, _) = line.trim_start().strip_prefix('[')?.split_once(']')?;
    (!name.is_empty()).then(|| name.trim().to_lowercase())
}

/// (key in lower case, value)
fn setting(line: &str) -> Option<(String, &str)> {
    let (key, value) = line.split_once('=')?;
    let key = key.trim();
    let named = !key.is_empty() && key.bytes().all(|b| b.is_ascii_alphabetic() || matches!(b, b'_' | b'-'));
    named.then(|| (key.to_ascii_lowercase(), value.trim()))
}

/// A path with the letter of a disk.
fn full_path(value: &str) -> Option<PathBuf> {
    let starts = matches!(value.as_bytes(), [letter, b':', b'\\' | b'/', ..] if letter.is_ascii_alphabetic());
    starts.then(|| std::path::absolute(value.replace('/', r"\")).unwrap_or_default())
}

/// Whose Java the servers of this folder start on.
#[derive(Debug, PartialEq, Eq)]
pub enum ServerJava {
    /// Of this folder, or one the player has chosen; or there are no such files yet.
    Own,
    /// Of another game folder: this one was moved or copied, and the database does not start.
    Elsewhere,
    /// Nobody knows because of this file; the database does not start either.
    Unreadable(&'static str),
}

pub fn server_java(root: &Path) -> ServerJava {
    let mut found = ServerJava::Own;
    for file in SERVER_FILES {
        match read_bytes_patiently(&root.join(file)) {
            Err(e) if is_absent(&e) => {}
            Err(_) => found = ServerJava::Unreadable(file),
            Ok(bytes) => {
                // A letter for a byte, as the step does: the file may be in any code page.
                let text: String = bytes.into_iter().map(char::from).collect();
                if !foreign_java(&text, root).is_empty() {
                    return ServerJava::Elsewhere;
                }
            }
        }
    }
    found
}

/// The full paths `<another folder>\tools\jdk-27*\bin\java.exe` in the text of a start file.
pub fn foreign_java<'a>(text: &'a str, root: &Path) -> Vec<&'a str> {
    let home = root.join(TOOLS);
    let foreign = |java: &&str| full_path(java).is_some_and(|path| path.has_root() && !lies_in(&path, &home));
    text.split(['\r', '\n']).filter(|line| !is_remark(line)).flat_map(java_paths).filter(foreign).collect()
}

/// `rem` or `::`, maybe after an `@`.
pub fn is_remark(line: &str) -> bool {
    let line = line.trim_start();
    let line = line.strip_prefix('@').unwrap_or(line).trim_start();
    line.starts_with("::") || line.split(char::is_whitespace).next().is_some_and(|word| word.eq_ignore_ascii_case("rem"))
}

/// The paths with the letter of a disk that end with the Java of a game folder.
fn java_paths(line: &str) -> Vec<&str> {
    let path_at = |(colon, _): (usize, &str)| {
        let mut before = line[..colon].chars().rev();
        before.next().filter(char::is_ascii_alphabetic)?;
        if before.next().is_some_and(|c| c.is_ascii_alphanumeric() || c == '_') {
            return None;
        }
        // Up to the first sign no path may have.
        let rest = &line[colon + 1..];
        let rest = &rest[..rest.find(['"', ':', '%', '<', '>', '|', '*', '?']).unwrap_or(rest.len())];
        if !rest.starts_with(SLASHES) {
            return None;
        }
        let java_after = |(slash, _): (usize, &str)| Some(slash + 1 + java_length(&rest[slash + 1..])?);
        let length = rest.rmatch_indices(SLASHES).find_map(java_after)?;
        Some(&line[colon - 1..colon + 1 + length])
    };
    line.match_indices(':').filter_map(path_at).collect()
}

const SLASHES: [char; 2] = ['\\', '/'];

/// The length of `tools\jdk-27*\bin\java.exe` at the very start of `path`, when the name of the file ends there.
fn java_length(path: &str) -> Option<usize> {
    const JAVA: &str = "java.exe";
    let begins = |text: &str, with: &str| text.get(..with.len()).is_some_and(|start| start.eq_ignore_ascii_case(with));
    let mut parts = path.splitn(4, SLASHES);
    let (tools, jdk, bin, file) = (parts.next()?, parts.next()?, parts.next()?, parts.next()?);
    let named = tools.eq_ignore_ascii_case(TOOLS) && begins(jdk, "jdk-27") && bin.eq_ignore_ascii_case("bin");
    if !named || !begins(file, JAVA) {
        return None;
    }
    let goes_on = |c: char| c.is_alphanumeric() || matches!(c, '_' | '.' | '-');
    (!file[JAVA.len()..].starts_with(goes_on)).then(|| path.len() - file.len() + JAVA.len())
}

/// The start file of the server has called the database a moment ago. The stamp is UtcNow.Ticks of .NET. One that cannot be read
/// or is of the future (the clock was moved) stands in nobody's way, as in the step.
fn just_started(root: &Path) -> bool {
    /// Of 100 nanoseconds, from the year 1 to 1970.
    const TICKS_BEFORE_UNIX: i128 = 621_355_968_000_000_000;
    let ticks = |time: Duration| (time.as_nanos() / 100) as i128;
    let FileText::Text(stamp) = read_text(&root.join(STARTED)) else {
        return false;
    };
    let (Ok(stamp), Ok(now)) = (stamp.trim().parse::<i64>(), SystemTime::now().duration_since(UNIX_EPOCH)) else {
        return false;
    };
    let age = TICKS_BEFORE_UNIX + ticks(now) - i128::from(stamp);
    (0..ticks(JUST_STARTED)).contains(&age)
}

pub fn program_is_there(root: &Path) -> bool {
    root.join(PROGRAM).is_file()
}

/// Something works with the database of this folder right now: starts it, stops it or sets it up.
pub fn busy(root: &Path) -> bool {
    mark(root).is_some() && lock_is_held(root)
}

/// The same for a folder without a mark yet: step 32 makes the mark long after its start.
pub fn lock_is_held(root: &Path) -> bool {
    is_held(&root.join(LOCK))
}

fn same_path(one: &Path, other: &Path) -> bool {
    one.to_string_lossy().to_lowercase() == other.to_string_lossy().to_lowercase()
}

/// The line starts the database with the settings of this folder. The quotes may stand around the path and around the argument.
fn names_config(line: &str, root: &Path) -> bool {
    arguments(line).filter_map(|argument| argument.split_once('=')).any(|(name, file)| {
        name.eq_ignore_ascii_case("--defaults-file") && same_path(Path::new(file.trim_matches('"')), &root.join(CONFIG))
    })
}

/// The database of this folder: what it does and its process.
fn own_database(root: &Path, port: Option<u16>, seen: &Observed) -> (Activity, Option<u32>) {
    let program = root.join(PROGRAM);
    let mut in_doubt = seen.processes.is_none();
    let mut own = Vec::new();
    for (pid, line) in &seen.databases {
        match (line, seen.programs.get(pid)) {
            (None, _) => in_doubt = true,
            (Some(line), _) if !names_config(line, root) => {}
            (Some(_), None) => in_doubt = true,
            (Some(_), Some(path)) if same_path(path, &program) => own.push(*pid),
            (Some(_), Some(_)) => {}
        }
    }
    let Some(pid) = own.iter().min().copied() else {
        return (if in_doubt { Activity::Unknown } else { Activity::Stopped }, None);
    };
    let listens = seen.listeners().any(|(listened, owner)| Some(listened) == port && own.contains(&owner));
    // Nothing to compare with is no sign of a start.
    let starts = !listens && port.is_some() && seen.all_ports_seen();
    (if starts { Activity::Starting } else { Activity::Running }, Some(pid))
}

/// Whether a process is a program of this folder; None - Windows did not say.
fn of_this_folder(root: &Path, seen: &Observed, pid: u32) -> Option<bool> {
    seen.programs.get(&pid).map(|program| lies_in(program, &root.join(TOOLS)))
}

/// The database of this folder as the page shows it.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LocalDatabase {
    /// None - database\my.ini names none.
    pub port: Option<u16>,
    /// Occupied - the program on that port.
    pub occupied_by: Option<String>,
    /// It is made to the end and lies in its place, so it starts together with the world.
    pub ready: bool,
    /// It stayed at work without the world, and it may be stopped.
    pub stuck: bool,
}

/// One look at the database of this folder.
#[derive(Debug, PartialEq, Eq)]
pub struct Look {
    pub port: Option<u16>,
    pub occupied_by: Option<String>,
    pub ready: bool,
    pub activity: Activity,
    pub pid: Option<u32>,
    /// The same process while it works for nobody.
    pub alone: Option<u32>,
    /// The world of this folder works, and its database does not.
    pub lost: bool,
    pub busy: bool,
}

impl Look {
    pub fn service(&self, stuck: bool) -> DatabaseService {
        let local = LocalDatabase { port: self.port, occupied_by: self.occupied_by.clone(), ready: self.ready, stuck };
        DatabaseService { activity: self.activity, processes: Vec::new(), ports: None, local: Some(local) }
    }
}

/// None - this folder has no database of its own. `starting` - the launcher has started the world, `updating` - the update or the
/// build of the project runs.
pub fn look(root: &Path, seen: &Observed, starting: bool, updating: bool) -> Option<Look> {
    let created = mark(root)? == Mark::Ready;
    let (port, elsewhere) = match config(root) {
        Config::Read { port, elsewhere } => (port, elsewhere),
        Config::Absent | Config::Unreadable => (None, false),
    };
    let (activity, pid) = own_database(root, port, seen);
    // It does not run: is its port free? The database of a copy of this folder has the same one.
    let (activity, occupied_by) = match (activity, port) {
        (Activity::Stopped, Some(port)) => {
            let on_port = seen.listener(port, &[]);
            (on_port.activity, on_port.occupied_by)
        }
        _ => (activity, None),
    };
    let busy = is_held(&root.join(LOCK));
    // A world of any folder: a copied folder starts its servers with the Java of the old one.
    let (game, login) = running::servers(seen);
    let world_sleeps = game.activity == Activity::Stopped && login.activity == Activity::Stopped;
    let at_rest = created && world_sleeps && !starting && !updating && !busy && !just_started(root);
    let game = running::game(seen);
    let world_works =
        game.activity == Activity::Running && game.pids.iter().any(|pid| of_this_folder(root, seen, *pid) == Some(true));
    let in_place = port.is_some() && !elsewhere && program_is_there(root);
    Some(Look {
        port,
        occupied_by,
        ready: created && in_place && server_java(root) == ServerJava::Own,
        activity,
        pid,
        alone: pid.filter(|_| at_rest),
        lost: created && world_works && activity == Activity::Stopped,
        busy,
    })
}

/// What the checks remember of a database that works for nobody. Lives as long as the launcher and is written nowhere.
#[derive(Debug, Clone, Copy, Default)]
pub struct Alone(Option<Watch>);

#[derive(Debug, Clone, Copy)]
struct Watch {
    pid: u32,
    since: Instant,
    last: Instant,
}

impl Alone {
    /// After a look: `alone` is Look::alone. Nobody knows what was between two looks that are far apart.
    pub fn seen(self, alone: Option<u32>, now: Instant) -> Self {
        Self(alone.map(|pid| match self.0 {
            Some(watch) if watch.pid == pid && now.saturating_duration_since(watch.last) <= LEFT_ALONE => {
                Watch { last: now, ..watch }
            }
            _ => Watch { pid, since: now, last: now },
        }))
    }

    pub fn stuck(self) -> bool {
        self.0.is_some_and(|watch| watch.last.saturating_duration_since(watch.since) >= LEFT_ALONE)
    }

    /// As if the watch had begun earlier.
    #[cfg(test)]
    pub fn older(self, by: Duration) -> Self {
        Self(self.0.map(|watch| Watch { since: watch.since - by, ..watch }))
    }
}

/// Starts the database of this folder and its keeper, and waits until it answers.
pub fn start_step() -> Step {
    Step { file: STEP, args: vec!["-Start".to_string()], limit: STEP_LIMIT }
}

pub fn stop_step() -> Step {
    Step { file: STEP, args: vec!["-Stop".to_string()], limit: STEP_LIMIT }
}

/// The length of the log before the step: it is added to, not begun anew.
pub fn log_length(root: &Path) -> usize {
    std::fs::metadata(root.join(LOG)).map_or(0, |meta| meta.len() as usize)
}

/// How the stop has ended; None - well. `before` - the length of the log before it. Other lines may follow those of the step: the
/// keeper of the database writes that it ends too. `still_works` - the same process is there after the step: for a database started
/// by an administrator the step finds nothing to stop and calls that a success.
pub fn stop_failure(end: io::Result<End>, root: &Path, before: usize, still_works: bool) -> Option<StepFailure> {
    let code = match exit_code(end) {
        Ok(code) => code,
        Err(failure) => return Some(failure),
    };
    let bytes = read_bytes_patiently(&root.join(LOG)).unwrap_or_default();
    // A log that has grown too long begins anew.
    let added = String::from_utf8_lossy(bytes.get(before..).unwrap_or(&bytes));
    let words = |line: &'_ str| Some(line.split_once(STOP_LINE)?.1.split_once("] ")?.1.trim().to_string());
    let lines: Vec<String> = added.lines().filter_map(words).collect();
    if code == 0 && !still_works && lines.iter().any(|line| line.starts_with(FINISHED)) {
        return None;
    }
    Some(StepFailure {
        // Not one line of the script ran.
        kind: if lines.is_empty() && code != 0 { FailureKind::NotStarted } else { FailureKind::Failed },
        details: Some(lines.last().cloned().unwrap_or_else(|| format!("exit code {code}"))),
    })
}
