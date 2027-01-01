// The processes the start of the world leaves behind: the servers (java.exe), the language models (llama-server.exe) and the windows of
// their start files (cmd.exe) - which of them are of this folder of the game, and how one of them is ended. When to end them is decided
// in sleep.rs and done by sleeper.rs; the models alone are ended by project_models.rs and guard.rs as well. Everything else on the
// computer - the database and its watchman, the game, the voice, another folder of the game, the player's own console - is never
// touched: what is not surely of this folder is left alone and named.
// A server is known by the window it runs in: the start file opens a console, and java.exe is its child, also after a restart. Where
// the Java lies says nothing: a copied folder may start the Java of the old one, and a folder inside of this one has a Java of its own.

use std::io;
use std::path::{Path, PathBuf};

use windows::Win32::Foundation::{ERROR_ACCESS_DENIED, ERROR_INVALID_PARAMETER};
use windows::Win32::System::Threading::{
    OpenProcess, TerminateProcess, PROCESS_QUERY_LIMITED_INFORMATION, PROCESS_TERMINATE,
};

use crate::running::{names_file, told, CHAT_MODEL_PORT, GAME_JAR, LOGIN_JAR, MEMORY_MODEL_PORT, MODEL};
use crate::win::{self, lies_in, OwnedHandle};
use crate::world_part::plain_path;

const JAVA: &str = "java.exe";
const CONSOLE: &str = "cmd.exe";
const MODEL_PROGRAM: &str = r"llm\bin\llama-server.exe";
/// Starts the models and both servers, each in a window of its own, and ends after the last of them.
const WORLD_FILE: &str = "start_server.bat";
const GAME_WINDOW: &str = r"run\game.bat";
const SERVER_WINDOWS: [&str; 2] = [GAME_WINDOW, r"run\login.bat"];
const MODEL_WINDOWS: &str = "llm";
/// The Java of the folder lies here.
const TOOLS: &str = "tools";
/// Never 2: the start files run a server again after it (`if %ERRORLEVEL%==2 goto start`).
const EXIT_CODE: u32 = 0;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Process {
    pub pid: u32,
    /// Who started it; that one may have ended.
    pub parent: u32,
    pub name: String,
    /// The full path of its program; None - closed to us.
    pub program: Option<PathBuf>,
    /// Its command line; None - closed to us.
    pub line: Option<String>,
}

impl Process {
    /// For the player: which one it is.
    pub fn title(&self) -> String {
        format!("{} ({})", self.name, self.pid)
    }
}

/// The processes of one folder of the game.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Own {
    /// Surely its game servers.
    pub game: Vec<Process>,
    /// Surely its login servers; they are in `rest` too.
    pub login: Vec<Process>,
    /// Its login server is there.
    pub login_runs: bool,
    /// In the order they are ended: the windows first, so that no start file starts the next program after the end of the last one,
    /// then the login server, then the models.
    pub rest: Vec<Process>,
    /// They may be of this folder: Windows did not say what they are, or a server was started by hand. They are only named.
    pub unread: Vec<Process>,
    /// The console of run\game.bat is there: it may be about to start the game server again.
    pub game_file_runs: bool,
    /// The console of start_server.bat is there: the world is being started by hand, and its game server comes last. That console is in
    /// none of the lists here but `all`: it is never ended and never named.
    pub world_file_runs: bool,
    /// Surely the language models of this folder, in the order they are ended: the consoles of llm\*.bat first, then the models. All of
    /// them are in `rest` too.
    pub models: Vec<Process>,
    /// The whole list: a login server whose window was ended first has no parent any more, and it is still the one of `rest`.
    pub all: Vec<Process>,
}

impl Own {
    /// A Java that may be a game server of this folder: Windows did not say what it is, or it was started by hand.
    pub fn may_hide_a_game(&self) -> bool {
        self.unread_java().any(|process| process.line.as_ref().is_none_or(|line| names_file(line, GAME_JAR)))
    }

    /// Though no game server is seen, one may be there or come at any moment.
    pub fn awaits_a_game(&self) -> bool {
        self.game_file_runs || self.world_file_runs || self.may_hide_a_game()
    }

    /// Some server of this folder is there, or its start file.
    pub fn surely_has_servers(&self) -> bool {
        // Whatever is in `rest` besides the models is a login server or the console of a server.
        !self.game.is_empty() || self.world_file_runs || self.rest.len() > self.models.len()
    }

    /// The same, or a Java that may be one of them.
    pub fn has_servers(&self) -> bool {
        self.surely_has_servers() || self.unread_java().next().is_some()
    }

    fn unread_java(&self) -> impl Iterator<Item = &Process> {
        self.unread.iter().filter(|process| is_named(process, JAVA))
    }
}

/// The start file a console was opened for, as plain_path writes it: what stands right after /K or /C. The forms Windows and the start
/// files make: `cmd.exe  /K "D:\Game\run\game.bat"` and `cmd.exe /c ""D:\Game\run\game.bat" "`. A console that only speaks of the file
/// (`cmd /k type D:\Game\run\game.bat`) is not its window. None - it was opened for nothing: the player types in it.
fn starts_file(line: &str) -> Option<String> {
    let line = line.trim_start();
    // The program itself: in quotes, or up to the first space.
    let mut rest = match line.strip_prefix('"') {
        Some(quoted) => quoted.split_once('"')?.1,
        None => line.split_once(char::is_whitespace)?.1,
    };
    loop {
        rest = rest.trim_start().strip_prefix('/')?;
        let switch = rest.chars().next()?;
        if matches!(switch, 'k' | 'K' | 'c' | 'C') {
            let command = rest[1..].trim_start_matches(|c: char| c.is_whitespace() || c == '"');
            return (!command.is_empty()).then(|| command.replace('/', r"\").to_lowercase());
        }
        rest = rest.split_once(char::is_whitespace)?.1;
    }
}

/// Nothing of the name goes on: the file is named whole.
fn ends_here(after: &str) -> bool {
    after.chars().next().is_none_or(|c| c == '"' || c.is_whitespace())
}

fn path_of(root: &Path, file: &str) -> String {
    plain_path(&root.join(file).to_string_lossy())
}

/// `command` - as starts_file gives it.
fn starts(command: &str, root: &Path, file: &str) -> bool {
    command.strip_prefix(&path_of(root, file)).is_some_and(ends_here)
}

fn starts_server(command: &str, root: &Path) -> bool {
    SERVER_WINDOWS.iter().any(|file| starts(command, root, file))
}

fn is_window_of(line: &str, root: &Path) -> bool {
    let Some(command) = starts_file(line) else {
        return false;
    };
    if starts_server(&command, root) {
        return true;
    }
    // Any start file that lies in llm\ itself: start_llm, run_4b, run_8b and those to come.
    let named = command.strip_prefix(&path_of(root, MODEL_WINDOWS)).and_then(|rest| rest.strip_prefix('\\'));
    named.and_then(|name| name.split_once(".bat")).is_some_and(|(name, after)| {
        !name.is_empty() && !name.contains(['\\', '"']) && ends_here(after)
    })
}

/// The model step 08 of the setup tries out: on a free port, not on one of the two the world talks to. It is not of the world, and it
/// ends with its step. A model that names no port is one of the world.
fn is_on_trial(line: &str) -> bool {
    let mut words = line.split_whitespace().skip_while(|word| *word != "--port").skip(1);
    let port = words.next().and_then(|word| word.parse::<u16>().ok());
    port.is_some_and(|port| port != CHAT_MODEL_PORT && port != MEMORY_MODEL_PORT)
}

fn is_named(process: &Process, name: &str) -> bool {
    process.name.eq_ignore_ascii_case(name)
}

/// Whether the console this java.exe runs in was opened for a server of this folder; Some(false) - for something else. None - it is not
/// known: there is no such console any more, it is closed to us, or it was opened for nothing.
fn window_says(java: &Process, list: &[Process], root: &Path) -> Option<bool> {
    let console = list.iter().find(|one| one.pid == java.parent && is_named(one, CONSOLE))?;
    Some(starts_server(&starts_file(console.line.as_ref()?)?, root))
}

/// Which of the processes are of this folder.
pub fn sort(root: &Path, list: &[Process]) -> Own {
    let mut own = Own { all: list.to_vec(), ..Own::default() };
    let (mut windows, mut login, mut models) = (Vec::new(), Vec::new(), Vec::new());
    for process in list {
        let is = |name: &str| is_named(process, name);
        let target = if is(CONSOLE) {
            match &process.line {
                Some(line) if is_window_of(line, root) => &mut windows,
                Some(_) => continue,
                None => &mut own.unread,
            }
        } else if is(JAVA) {
            let runs = |jar: &str| process.line.as_ref().is_none_or(|line| names_file(line, jar));
            if !runs(GAME_JAR) && !runs(LOGIN_JAR) {
                continue;
            }
            match window_says(process, list, root) {
                Some(true) if process.program.is_some() && process.line.is_some() => {
                    if runs(GAME_JAR) {
                        &mut own.game
                    } else {
                        &mut login
                    }
                }
                Some(false) => continue,
                // Not surely ours. Named only when it may well be: a Java somewhere else is of nobody here.
                _ if process.program.as_ref().is_none_or(|program| lies_in(program, &root.join(TOOLS))) => &mut own.unread,
                _ => continue,
            }
        } else if MODEL.iter().any(|name| is(name)) {
            match &process.program {
                Some(program) if plain_path(&program.to_string_lossy()) != path_of(root, MODEL_PROGRAM) => continue,
                Some(_) if process.line.as_deref().is_some_and(is_on_trial) => continue,
                Some(_) => &mut models,
                None => &mut own.unread,
            }
        } else {
            continue;
        };
        target.push(process.clone());
    }
    let command = |window: &Process| window.line.as_deref().and_then(starts_file).unwrap_or_default();
    own.game_file_runs = windows.iter().any(|window| starts(&command(window), root, GAME_WINDOW));
    own.world_file_runs = list.iter().any(|one| is_named(one, CONSOLE) && starts(&command(one), root, WORLD_FILE));
    own.models = windows.iter().filter(|window| !starts_server(&command(window), root)).chain(&models).cloned().collect();
    own.login_runs = !login.is_empty();
    own.rest = [&windows[..], &login, &models].concat();
    own.login = login;
    own
}

/// The candidates on this computer, whatever folder they are of. Without the services of Windows that are closed to us and without
/// those that ended meanwhile.
pub fn list() -> io::Result<Vec<Process>> {
    let wanted = |name: &str| [JAVA, CONSOLE].iter().chain(MODEL).any(|one| one.eq_ignore_ascii_case(name));
    let entries = win::processes()?.into_iter().filter(|entry| wanted(&entry.name));
    let process = |entry: win::Entry| {
        let line = told(win::command_line(entry.pid), || win::session_of(entry.pid))?;
        Some(Process { pid: entry.pid, parent: entry.parent, name: entry.name, program: win::program_path(entry.pid), line })
    };
    Ok(entries.filter_map(process).collect())
}

/// Ends this very process. Windows gives the pid of an ended process to another one, so it is looked at once more while we hold it: a
/// pid cannot change its owner then. Ok - it was told to end, or it is there no more.
pub fn end(process: &Process) -> io::Result<()> {
    // SAFETY: no memory is passed; the handle is owned by the wrapper.
    let opened = unsafe { OpenProcess(PROCESS_TERMINATE | PROCESS_QUERY_LIMITED_INFORMATION, false, process.pid) };
    let handle = match opened.map(OwnedHandle) {
        Ok(handle) => handle,
        // Nobody has this pid any more.
        Err(error) if error.code() == ERROR_INVALID_PARAMETER.to_hresult() => return Ok(()),
        Err(error) => return Err(error.into()),
    };
    let line = win::command_line(process.pid)?;
    if line.is_none() || line != process.line || win::image_of(handle.0) != process.program {
        return Ok(());
    }
    // SAFETY: the handle is open and has the right to end the process.
    match unsafe { TerminateProcess(handle.0, EXIT_CODE) } {
        // So Windows answers for a process that is ending already.
        Err(error) if error.code() == ERROR_ACCESS_DENIED.to_hresult() && win::command_line(process.pid)?.is_none() => Ok(()),
        ended => Ok(ended?),
    }
}
