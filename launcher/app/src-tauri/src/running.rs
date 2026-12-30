// What runs right now: who listens on which TCP port, the names of the processes, and the command lines of java.exe and
// mariadbd.exe. The game server opens its port minutes after the start, so a server is known by its process too. Here it is a server
// of any folder of the game: a second one must not start beside it. Which of them are of this folder: folder_processes.rs.

use std::collections::{BTreeSet, HashMap};
use std::io;
use std::path::PathBuf;

use serde::Serialize;

use crate::health::Health;
use crate::local_db::LocalDatabase;
use crate::state::Models;
use crate::win;

const GAME_PORT: u16 = 7777;
const LOGIN_PORT: u16 = 2106;
pub const CHAT_MODEL_PORT: u16 = 8080;
pub const MEMORY_MODEL_PORT: u16 = 8081;
/// The same marks as in setup\23_update.ps1.
pub const GAME_JAR: &str = "GameServer.jar";
pub const LOGIN_JAR: &str = "LoginServer.jar";
const JAVA: &[&str] = &["java.exe"];
const MARIADB: &[&str] = &["mariadbd.exe"];
pub const MODEL: &[&str] = &["llama-server.exe"];
/// The services of Windows live here, people never do.
pub const SERVICES_SESSION: u32 = 0;
pub const DATABASES: &[&str] = &["mariadbd.exe", "mysqld.exe"];
const GAME_CLIENT: &[&str] = &["l2.exe"];

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Activity {
    Running,
    /// The process is there, but it does not serve yet.
    Starting,
    /// The game server saves the world: it has served already (wake.rs).
    Stopping,
    Stopped,
    /// Another program listens on the port.
    Occupied,
    /// It listens on its port and does not answer.
    Silent,
    /// Windows gave no answer: this is not "stopped".
    Unknown,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PortService {
    pub activity: Activity,
    pub port: u16,
    pub occupied_by: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ModelService {
    #[serde(flatten)]
    pub service: PortService,
    /// The program and the file of the model are in place.
    pub installed: bool,
    /// start_llm.bat will not start the model (the 8B one without llm\use_8b.txt), and it is not seen at work: the chat model
    /// does its work. Decided here, the page only shows it.
    #[serde(rename = "switchedOff")]
    pub switched_off: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct DatabaseService {
    pub activity: Activity,
    /// The names of the running database servers: there may be more than one.
    pub processes: Vec<String>,
    /// None - the ports are not known.
    pub ports: Option<Vec<u16>>,
    /// The game folder has a database of its own: then `activity` is about it alone, and the two fields above are empty.
    pub local: Option<LocalDatabase>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Running {
    pub game_server: PortService,
    pub login_server: PortService,
    pub chat_model: ModelService,
    pub memory_model: ModelService,
    pub database: DatabaseService,
}

/// What Windows told about one java.exe.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Java {
    /// Its command line.
    Line(String),
    /// Its command line was not given, and it is not surely a service of Windows: it may be a server, of another user too.
    Hidden,
}

/// The answers of Windows; None - that call failed.
#[derive(Debug, Default)]
pub struct Observed {
    pub listeners_v4: Option<Vec<(u16, u32)>>,
    pub listeners_v6: Option<Vec<(u16, u32)>>,
    pub processes: Option<HashMap<u32, String>>,
    /// By pid. Without the services of Windows whose command line is closed to us.
    pub java: HashMap<u32, Java>,
    /// The command lines of mariadbd.exe by pid, by the same rule; None - closed to us.
    pub databases: HashMap<u32, Option<String>>,
    /// The full paths of the programs of both, and of the game; without those that are closed to us.
    pub programs: HashMap<u32, PathBuf>,
}

impl Observed {
    pub fn listeners(&self) -> impl Iterator<Item = (u16, u32)> + '_ {
        self.listeners_v4.iter().chain(&self.listeners_v6).flatten().copied()
    }

    pub fn all_ports_seen(&self) -> bool {
        self.listeners_v4.is_some() && self.listeners_v6.is_some()
    }

    fn processes(&self) -> impl Iterator<Item = (u32, &String)> {
        self.processes.iter().flatten().map(|(pid, name)| (*pid, name))
    }

    /// llama-server listens on the port, so it can be asked how it is.
    pub fn model_listens(&self, port: u16) -> bool {
        port_service(self, port, |_, name| is_one_of(name, MODEL)).activity == Activity::Running
    }

    /// Who is on this port; Running - one of these processes.
    pub fn listener(&self, port: u16, ours: &[u32]) -> PortService {
        port_service(self, port, |pid, _| ours.contains(&pid))
    }

    /// The game is open: it has its memory already.
    pub fn game_is_open(&self) -> bool {
        self.processes().any(|(_, name)| is_one_of(name, GAME_CLIENT))
    }

    /// A game started from one of these folders is open. One whose path is closed to us may be it: the game asks for the rights of the
    /// administrator when the player starts it himself.
    pub fn game_is_open_in(&self, folders: &[PathBuf]) -> bool {
        let is_of = |program: &PathBuf| folders.iter().any(|folder| win::lies_in(program, folder));
        let is_open = |(pid, name): (u32, &String)| is_one_of(name, GAME_CLIENT) && self.programs.get(&pid).is_none_or(is_of);
        self.processes.is_none() || self.processes().any(is_open)
    }
}

fn is_one_of(name: &str, wanted: &[&str]) -> bool {
    wanted.iter().any(|one| one.eq_ignore_ascii_case(name))
}

/// The arguments of a command line. Quotes only keep the spaces of an argument together; those inside of it stay.
pub fn arguments(line: &str) -> impl Iterator<Item = &str> {
    let mut quoted = false;
    line.split(move |c: char| {
        quoted ^= c == '"';
        c.is_whitespace() && !quoted
    })
    .map(|argument| argument.trim_matches('"'))
}

/// One of the arguments is a file with this name.
pub fn names_file(line: &str, file: &str) -> bool {
    arguments(line).any(|argument| argument.rsplit(['\\', '/']).next().is_some_and(|name| name.eq_ignore_ascii_case(file)))
}

/// `ours` - whether this process (pid, name) is the service that has to be on the port.
fn port_service(seen: &Observed, port: u16, ours: impl Fn(u32, &str) -> bool) -> PortService {
    let owners: BTreeSet<u32> = seen.listeners().filter(|(listened, _)| *listened == port).map(|(_, pid)| pid).collect();
    let name_of = |pid: &u32| seen.processes.as_ref().and_then(|names| names.get(pid)).map(|name| (*pid, name));
    let named: Vec<(u32, &String)> = owners.iter().filter_map(name_of).collect();
    let (activity, occupied_by) = if named.iter().any(|(pid, name)| ours(*pid, name)) {
        (Activity::Running, None)
    } else if named.len() < owners.len() {
        // Somebody listens, but the owner has no name: it may be ours as well.
        (Activity::Unknown, None)
    } else if let Some((_, name)) = named.first() {
        (Activity::Occupied, Some(name.to_string()))
    } else if seen.all_ports_seen() {
        (Activity::Stopped, None)
    } else {
        (Activity::Unknown, None)
    };
    PortService { activity, port, occupied_by }
}

/// A java.exe that may serve on the port of this server. One whose command line is closed to us counts by the port alone.
fn may_be(seen: &Observed, pid: u32, name: &str, jar: &str) -> bool {
    is_one_of(name, JAVA) && !matches!(seen.java.get(&pid), Some(Java::Line(line)) if !names_file(line, jar))
}

/// Whether the process is still there and still may be a game server: Windows gives the pid of an ended one to another program.
/// None - Windows did not say. One whose command line is closed to us is not taken for ended.
pub fn game_lives(seen: &Observed, pid: u32) -> Option<bool> {
    let name = seen.processes.as_ref()?.get(&pid);
    Some(name.is_some_and(|name| may_be(seen, pid, name, GAME_JAR)))
}

fn server(seen: &Observed, port: u16, jar: &str) -> PortService {
    let service = port_service(seen, port, |pid, name| may_be(seen, pid, name, jar));
    if service.activity == Activity::Running {
        return service;
    }
    // Whatever the ports say, the process is there, and a second one must not start.
    if seen.java.values().any(|java| matches!(java, Java::Line(line) if names_file(line, jar))) {
        return PortService { activity: Activity::Starting, port, occupied_by: None };
    }
    let in_doubt = seen.processes.is_none() || seen.java.values().any(|java| *java == Java::Hidden);
    if service.activity == Activity::Stopped && in_doubt {
        return PortService { activity: Activity::Unknown, ..service };
    }
    service
}

/// `starts` - start_llm.bat will start this model.
fn model(seen: &Observed, port: u16, installed: bool, starts: bool, health: Option<Health>) -> ModelService {
    let mut service = port_service(seen, port, |_, name| is_one_of(name, MODEL));
    if service.activity == Activity::Running {
        service.activity = match health {
            Some(Health::Ready) => Activity::Running,
            Some(Health::Loading) => Activity::Starting,
            Some(Health::Silent) | None => Activity::Silent,
        };
    }
    let switched_off = !starts && matches!(service.activity, Activity::Stopped | Activity::Occupied | Activity::Unknown);
    ModelService { service, installed, switched_off }
}

fn database_service(seen: &Observed) -> DatabaseService {
    if seen.processes.is_none() {
        return DatabaseService { activity: Activity::Unknown, processes: Vec::new(), ports: None, local: None };
    }
    let servers: HashMap<u32, &String> = seen.processes().filter(|(_, name)| is_one_of(name, DATABASES)).collect();
    if servers.is_empty() {
        return DatabaseService { activity: Activity::Stopped, processes: Vec::new(), ports: None, local: None };
    }
    let ports: BTreeSet<u16> =
        seen.listeners().filter(|(_, owner)| servers.contains_key(owner)).map(|(port, _)| port).collect();
    let names: BTreeSet<&String> = servers.into_values().collect();
    DatabaseService {
        activity: Activity::Running,
        processes: names.into_iter().cloned().collect(),
        ports: (seen.all_ports_seen() || !ports.is_empty()).then(|| ports.into_iter().collect()),
        local: None,
    }
}

/// The game server and the login server.
pub fn servers(seen: &Observed) -> (PortService, PortService) {
    (server(seen, GAME_PORT, GAME_JAR), server(seen, LOGIN_PORT, LOGIN_JAR))
}

/// The game server as wake.rs remembers it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Game {
    pub activity: Activity,
    /// Running - the process on the port, Starting - the processes of the server, else empty.
    pub pids: Vec<u32>,
}

pub fn game(seen: &Observed) -> Game {
    let activity = server(seen, GAME_PORT, GAME_JAR).activity;
    let named = |pid: &u32| seen.processes.as_ref().and_then(|names| names.get(pid));
    let on_port = |pid: &u32| named(pid).is_some_and(|name| may_be(seen, *pid, name, GAME_JAR));
    let pids = match activity {
        Activity::Running => seen.listeners().filter(|(port, _)| *port == GAME_PORT).map(|(_, pid)| pid).filter(on_port).collect(),
        Activity::Starting => {
            let ours = |java: &Java| matches!(java, Java::Line(line) if names_file(line, GAME_JAR));
            seen.java.iter().filter(|(_, java)| ours(java)).map(|(pid, _)| *pid).collect()
        }
        _ => Vec::new(),
    };
    Game { activity, pids }
}

/// What a language model answered, by its port; None - it was not asked.
#[derive(Debug, Default, Clone, Copy)]
pub struct Answers {
    pub chat: Option<Health>,
    pub memory: Option<Health>,
}

/// The answers of Windows and of the models -> what runs.
pub fn decide(seen: &Observed, installed: Models, answers: Answers) -> Running {
    let (game_server, login_server) = servers(seen);
    Running {
        game_server,
        login_server,
        // Not installed is not switched off.
        chat_model: model(seen, CHAT_MODEL_PORT, installed.chat, installed.chat_starts || !installed.chat, answers.chat),
        memory_model: model(seen, MEMORY_MODEL_PORT, installed.memory, installed.memory_starts, answers.memory),
        database: database_service(seen),
    }
}

/// The command line; Some(None) - it is closed to us. None - nothing to count: the process has ended, or it is a service of
/// Windows that is closed to us. `session` is None when it is not known. Another user of this computer may run the server too, so
/// only the session of the services is surely no player.
pub fn told(line: io::Result<Option<String>>, session: impl FnOnce() -> Option<u32>) -> Option<Option<String>> {
    match line {
        Ok(Some(line)) => Some(Some(line)),
        Ok(None) => None,
        Err(_) => (session() != Some(SERVICES_SESSION)).then_some(None),
    }
}

pub fn java_of(line: io::Result<Option<String>>, session: impl FnOnce() -> Option<u32>) -> Option<Java> {
    told(line, session).map(|line| line.map_or(Java::Hidden, Java::Line))
}

/// Takes milliseconds: the window asks this in its own thread before it closes.
pub fn observe() -> Observed {
    // Ports first: a process that starts in between is then at least in the list of names.
    let listeners_v4 = win::listeners_v4().ok();
    let listeners_v6 = win::listeners_v6().ok();
    let mut seen = Observed { listeners_v4, listeners_v6, processes: win::process_names().ok(), ..Observed::default() };
    let pids = |names: &[&str]| seen.processes().filter(|(_, name)| is_one_of(name, names)).map(|(pid, _)| pid).collect::<Vec<_>>();
    let (java, databases, games) = (pids(JAVA), pids(MARIADB), pids(GAME_CLIENT));
    seen.java = java
        .iter()
        .filter_map(|&pid| Some((pid, java_of(win::command_line(pid), || win::session_of(pid))?)))
        .collect();
    seen.databases = databases
        .iter()
        .filter_map(|&pid| Some((pid, told(win::command_line(pid), || win::session_of(pid))?)))
        .collect();
    seen.programs = java.into_iter().chain(databases).chain(games).filter_map(|pid| Some((pid, win::program_path(pid)?))).collect();
    seen
}
