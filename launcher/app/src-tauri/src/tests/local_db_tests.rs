// The database of the game folder itself on temporary folders. Windows is a stand-in: no database is started or stopped here.

use std::fs::{self, File, OpenOptions};
use std::io::Write;
use std::os::windows::fs::OpenOptionsExt;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use serde_json::json;

use super::start_tests::{brief, inspector, project, FakeWindows, Scene};
use super::state_tests::all;
use super::step_lock_tests::{hold, BUILD, UPDATE};
use super::TempDir;
use crate::hidden_step::{End, FailureKind, StepFailure};
use crate::local_db::{
    busy, config, foreign_java, look, mark, server_java, stop_failure, stop_step, Alone, Config, Look, Mark, ServerJava,
    JUST_STARTED, LEFT_ALONE,
};
use crate::project::Inspector;
use crate::running::Activity::{self, Occupied, Running as Up, Starting, Stopped, Unknown};
use crate::running::{told, Java, Observed};
use crate::state::{Condition, Fix};
use crate::verdict::{Action, World};

const PROGRAM: &str = r"tools\mariadb\bin\mariadbd.exe";
const CONFIG: &str = r"database\my.ini";
pub const MARK: &str = r"database\local_db.json";
/// One of the files MariaDB makes with a new database.
pub const DATA: &str = r"database\data\mysql\db.frm";
pub const LOCK: &str = r"setup\logs\32_local_db.lock";
const LOG: &str = r"setup\logs\32_local_db_run.log";
const STARTED: &str = r"setup\logs\32_local_db_keep.start";
const SERVER_FILES: [&str; 2] = [r"run\login.bat", r"run\game.bat"];
/// As step 02 writes it, with the Java of another folder.
const OLD_JAVA: &str = "@echo off\r\n\"D:\\Old game\\tools\\jdk-27+35\\bin\\java.exe\" %JAVA_OPTS% -jar x.jar\r\n";
const JAVA: &str = r"tools\jdk-27+35\bin\java.exe";
const PORT: u16 = 3316;
const DATABASE: u32 = 40;
/// The service of Windows on this computer, with the same program elsewhere.
const SERVICE: &str = r#""C:\Program Files\MariaDB 12.0\bin\mariadbd.exe" "--defaults-file=C:\Program Files\MariaDB 12.0\data\my.ini" "MariaDB""#;
const READY: &str = r#"{"format":1,"state":"ready","version":"12.3.4"}"#;
const FINISHED: &str = "[2026-12-25 10:00:09] [Stop 77] SETUP 32 FINISHED (local database, -Stop): stopped - PID 40\r\n";
const KEEPER: &str = "[2026-12-25 10:00:10] [Keep 55] The local database is not running any more - the keeper ends.\r\n";

/// The settings as step 32 writes them.
fn settings(root: &Path, port: &str) -> String {
    let home = root.join("database").display().to_string().replace('\\', "/");
    format!(
        "# step 32\r\n[client]\r\nport=1\r\n[mysqld]\r\ndatadir={home}/data\r\nport={port}\r\nbind-address=127.0.0.1\r\n\
         log-error=\"{home}/logs/mariadb.err\"\r\n[mariadb-admin]\r\nport = 2\r\n"
    )
}

/// A complete game folder with a database of its own.
fn own_folder() -> TempDir {
    let temp = project();
    make_database(&temp);
    temp
}

/// (the file, what is in it)
pub fn what_step_32_leaves(root: &Path) -> [(&'static str, String); 4] {
    [(PROGRAM, String::new()), (CONFIG, settings(root, "3316")), (DATA, String::new()), (MARK, READY.to_string())]
}

pub fn make_database(temp: &TempDir) {
    for (file, text) in what_step_32_leaves(temp.path()) {
        temp.file(file, text);
    }
}

fn line(root: &Path) -> String {
    format!(r#""{}" --defaults-file="{}""#, root.join(PROGRAM).display(), root.join(CONFIG).display())
}

/// One mariadbd.exe on these ports.
fn with_database(root: &Path, line: &str, ports: &[u16]) -> Observed {
    Observed {
        listeners_v4: Some(ports.iter().map(|port| (*port, DATABASE)).collect()),
        listeners_v6: Some(Vec::new()),
        processes: Some([(DATABASE, "mariadbd.exe".to_string())].into()),
        databases: [(DATABASE, Some(line.to_string()))].into(),
        programs: [(DATABASE, root.join(PROGRAM))].into(),
        ..Observed::default()
    }
}

fn nothing() -> Observed {
    Observed {
        listeners_v4: Some(Vec::new()),
        listeners_v6: Some(Vec::new()),
        processes: Some(Default::default()),
        ..Observed::default()
    }
}

/// Another java.exe with this command line and program.
fn add_java(seen: &mut Observed, pid: u32, line: &str, program: Option<&Path>) {
    seen.java.insert(pid, Java::Line(line.to_string()));
    seen.processes.get_or_insert_default().insert(pid, "java.exe".to_string());
    seen.programs.extend(program.map(|program| (pid, program.to_path_buf())));
}

fn at_rest(root: &Path, seen: &Observed) -> Look {
    look(root, seen, false, false).unwrap()
}

fn activity(root: &Path, seen: &Observed) -> Activity {
    at_rest(root, seen).activity
}

#[test]
fn what_the_mark_says() {
    let temp = TempDir::new();
    let says = |text: &[u8]| {
        temp.file(MARK, text);
        mark(temp.path())
    };
    assert_eq!(mark(temp.path()), None);
    temp.folder("database");
    assert_eq!(mark(temp.path()), None);
    assert_eq!(says(READY.as_bytes()), Some(Mark::Ready));
    assert_eq!(says(br#"{"format":1,"state":"creating"}"#), Some(Mark::Creating));
    assert_eq!(says(format!("\u{FEFF}{READY}\r\n").as_bytes()), Some(Mark::Ready));
    // As the comparisons of PowerShell in the library of step 32.
    assert_eq!(says(br#"{"format":"1","state":"Ready"}"#), Some(Mark::Ready));
    for bad in [
        &br#"{"format":2,"state":"ready"}"#[..],
        br#"{"format":"2","state":"ready"}"#,
        br#"{"state":"ready"}"#,
        br#"{"format":1}"#,
        br#"{"format":1,"state":"stopped"}"#,
        br#"{"format":1,"state":7}"#,
        br#"["ready"]"#,
        br#""ready""#,
        br#"{"format":1,"state":"ready""#,
        b"",
        // Not UTF-8.
        b"{\"format\":1,\"state\":\"ready\",\"version\":\"\xFF\"}",
    ] {
        assert_eq!(says(bad), Some(Mark::Bad), "{}", String::from_utf8_lossy(bad));
    }
    // It is there, and nobody may read it.
    let _exclusive = File::options().read(true).share_mode(0).open(temp.file(MARK, READY)).unwrap();
    assert_eq!(mark(temp.path()), Some(Mark::Bad));
}

#[test]
fn the_port_of_the_settings() {
    let temp = TempDir::new();
    assert_eq!(config(temp.path()), Config::Absent);
    let port = |text: String| {
        temp.file(CONFIG, text);
        match config(temp.path()) {
            Config::Read { port, .. } => port,
            other => panic!("{other:?}"),
        }
    };
    for (written, read) in [("3316", Some(3316)), (" 3325 ", Some(3325)), ("0", None), ("70000", None), ("3316 # mine", None), ("", None)] {
        assert_eq!(port(settings(temp.path(), written)), read, "{written}");
    }
    assert_eq!(port("[ MySQLd ] ; the server\n  PORT = 3317\n[client]\nport=1\n".to_string()), Some(3317));
    // Of other programs, before any section, and not the first one.
    assert_eq!(port("port=1\n[client]\nport=2\n[mysqld_safe]\nport=3\n".to_string()), None);
    assert_eq!(port("[mysqld]\nport=3316\nport=3317\n".to_string()), Some(3316));
    let _exclusive = File::options().read(true).share_mode(0).open(temp.path().join(CONFIG)).unwrap();
    assert_eq!(config(temp.path()), Config::Unreadable);
}

#[test]
fn settings_of_another_folder() {
    let temp = TempDir::new();
    let elsewhere = |text: String| {
        temp.file(CONFIG, text);
        matches!(config(temp.path()), Config::Read { elsewhere: true, .. })
    };
    let own = settings(temp.path(), "3316");
    let home = temp.path().join("database").display().to_string();
    assert!(!elsewhere(own.clone()));
    assert!(!elsewhere(own.to_uppercase()));
    assert!(!elsewhere(format!("[mysqld]\ndatadir = \"{home}\\data\"\nsocket = pipe\nplugin-dir = ../lib\n")));
    // The folder was moved or copied: some path is still the old one, in any section.
    assert!(elsewhere(settings(Path::new(r"C:\Old game"), "3316")));
    assert!(elsewhere(format!("{own}[client]\nplugin-dir=C:/Old/tools/plugin\n")));
    assert!(elsewhere(format!("[mysqld]\ndatadir={home}\\..\\..\\other\n")));
    // A folder whose name only begins alike.
    assert!(elsewhere(format!("[mysqld]\ndatadir={home}2\\data\n")));
    assert!(elsewhere("[mysqld]\nport=3316\n".to_string()));
    assert!(elsewhere(format!("[client]\ndatadir={home}\\data\n")));
    // A line that names nothing is no line.
    assert!(elsewhere("[mysqld]\ndatadir=\n".to_string()));
    assert!(elsewhere("[mysqld]\ndatadir = \"\"\n".to_string()));
    assert!(!elsewhere(format!("[mysqld]\ndatadir=\ndatadir={home}\\data\n")));
}

/// (a line of a start file, the Java of other folders in it) - the table of the harness of step 32, so that the rules stay one.
fn java_rows() -> Vec<(&'static str, &'static str)> {
    let harness = include_str!("../../../../../tools/setup_test/LocalDbStepTest.ps1");
    let (_, table) = harness.split_once("$javaRows = @(").unwrap();
    let row = |line: &'static str| {
        line.trim().strip_prefix("@('")?.trim_end_matches([')', ',']).strip_suffix('\'')?.split_once("', '")
    };
    table.lines().skip(1).map_while(row).collect()
}

#[test]
fn the_java_of_another_folder() {
    let root = Path::new(r"D:\Games\L2New");
    let rows = java_rows();
    assert!(rows.len() >= 16 && rows.iter().any(|(_, java)| java.contains('|')), "{rows:?}");
    for (line, java) in rows {
        let text = format!("@echo off\r\n{line}\r\npause");
        assert_eq!(foreign_java(&text, root).join("|"), java, "{line}");
    }
    // What the table does not ask: the last Java of a path, a letter that ends a word, a word that only begins as rem.
    let twice = r"D:\a\tools\jdk-27\bin\java.exe\tools\jdk-27\bin\java.exe";
    assert_eq!(foreign_java(twice, root), [twice]);
    assert!(foreign_java(r"xD:\a\tools\jdk-27\bin\java.exe", root).is_empty());
    assert_eq!(foreign_java("remark D:\\tools\\jdk-27\\bin\\java.exe\nrem", root).len(), 1);
}

#[test]
fn the_start_files_of_the_servers() {
    let temp = own_folder();
    let root = temp.path();
    let ready = || at_rest(root, &nothing()).ready;
    for file in SERVER_FILES {
        temp.file(file, OLD_JAVA);
        assert_eq!((server_java(root), ready()), (ServerJava::Elsewhere, false), "{file}");
        // The words of the player in the code page 1251 are not UTF-8.
        temp.file(file, [b"rem \xCF\xF0\n".as_slice(), OLD_JAVA.as_bytes()].concat());
        assert_eq!(server_java(root), ServerJava::Elsewhere, "{file}");
        temp.file(file, b"rem \xCF\xF0\r\njava -jar ..\\libs\\GameServer.jar\r\n");
        assert_eq!((server_java(root), ready()), (ServerJava::Own, true), "{file}");
        {
            let _exclusive = File::options().read(true).share_mode(0).open(root.join(file)).unwrap();
            assert_eq!((server_java(root), ready()), (ServerJava::Unreadable(file), false));
        }
        fs::remove_file(root.join(file)).unwrap();
        assert_eq!((server_java(root), ready()), (ServerJava::Own, true), "{file}");
    }
}

#[test]
fn the_process_of_this_folder() {
    let temp = own_folder();
    let root = temp.path();
    let (program, file) = (root.join(PROGRAM).display().to_string(), root.join(CONFIG).display().to_string());
    // The folder of the test has a space and Cyrillic letters in its name.
    for own in [
        line(root),
        format!(r#""{program}" "--defaults-file={file}""#),
        format!(r#""{program}" "--defaults-file={file}" --console"#),
        line(root).to_uppercase().replace("--DEFAULTS-FILE", "--defaults-file"),
    ] {
        let seen = with_database(root, &own, &[PORT]);
        assert_eq!((activity(root, &seen), at_rest(root, &seen).alone), (Up, Some(DATABASE)), "{own}");
    }
    let mut capital = with_database(root, &line(root), &[PORT]);
    capital.programs.insert(DATABASE, program.to_uppercase().into());
    assert_eq!(activity(root, &capital), Up);
    for (other, path) in [
        // The service of Windows, even on the port of ours.
        (SERVICE.to_string(), r"C:\Program Files\MariaDB 12.0\bin\mariadbd.exe".to_string()),
        // The same game in another folder, and a folder whose name only begins alike.
        (line(Path::new(r"D:\Other game")), r"D:\Other game\tools\mariadb\bin\mariadbd.exe".to_string()),
        (format!(r#""{program}" --defaults-file="{file}2""#), program.clone()),
        // Our settings with another program, and our program with other settings.
        (line(root), r"C:\MariaDB\bin\mariadbd.exe".to_string()),
        (format!(r#""{program}" --console"#), program.clone()),
        (format!(r#""{program}" --note="{file}""#), program.clone()),
    ] {
        let mut seen = with_database(root, &other, &[PORT]);
        seen.programs.insert(DATABASE, path.into());
        // It is not ours, and it holds the port of ours.
        let now = at_rest(root, &seen);
        assert_eq!((now.activity, now.occupied_by.as_deref(), now.pid), (Occupied, Some("mariadbd.exe"), None), "{other}");
        seen.listeners_v4 = Some(vec![(3306, DATABASE)]);
        let now = at_rest(root, &seen);
        assert_eq!((now.activity, now.occupied_by, now.alone), (Stopped, None, None), "{other}");
    }
}

#[test]
fn what_the_database_does() {
    let temp = own_folder();
    let root = temp.path();
    let sleeps = Look {
        port: Some(PORT),
        occupied_by: None,
        ready: true,
        activity: Stopped,
        pid: None,
        alone: None,
        lost: false,
        busy: false,
    };
    assert_eq!(at_rest(root, &nothing()), sleeps);
    assert_eq!(activity(root, &with_database(root, &line(root), &[])), Starting);
    // Another port is not the one of the settings; no list of the ports is no sign of a start.
    assert_eq!(activity(root, &with_database(root, &line(root), &[3306])), Starting);
    let half = Observed { listeners_v6: None, ..with_database(root, &line(root), &[]) };
    assert_eq!(activity(root, &half), Up);
    assert_eq!(activity(root, &Observed::default()), Unknown);

    // A mariadbd.exe closed to us may be ours, but not a service of Windows.
    let denied = || Err(std::io::Error::from_raw_os_error(5));
    assert_eq!((told(denied(), || Some(1)), told(denied(), || Some(0)), told(Ok(None), || Some(1))), (Some(None), None, None));
    let hidden = Observed { databases: [(41, None)].into(), ..nothing() };
    assert_eq!(activity(root, &hidden), Unknown);
    let mut beside = with_database(root, &line(root), &[PORT]);
    beside.databases.insert(41, None);
    assert_eq!(activity(root, &beside), Up);
    let nameless = Observed { programs: Default::default(), ..with_database(root, &line(root), &[PORT]) };
    assert_eq!(activity(root, &nameless), Unknown);

    // Its port: another program of any name, and one that Windows does not name.
    let mut taken = Observed { listeners_v6: Some(vec![(PORT, 70)]), ..nothing() };
    assert_eq!((activity(root, &taken), at_rest(root, &taken).occupied_by), (Unknown, None));
    taken.processes = Some([(70, "other.exe".to_string())].into());
    assert_eq!((activity(root, &taken), at_rest(root, &taken).occupied_by.as_deref()), (Occupied, Some("other.exe")));
    // In doubt whether ours runs, it may be the one on the port.
    taken.databases.insert(41, None);
    assert_eq!(activity(root, &taken), Unknown);

    // Not made to the end, or without its parts: it will not start with the world.
    for (file, text) in [(MARK, r#"{"format":1,"state":"creating"}"#), (MARK, "{"), (CONFIG, "[mysqld]"), (CONFIG, "[mysqld]\nport=3316")] {
        let whole = fs::read(root.join(file)).unwrap();
        temp.file(file, text);
        assert!(!at_rest(root, &nothing()).ready, "{text}");
        temp.file(file, whole);
    }
    fs::remove_file(root.join(PROGRAM)).unwrap();
    assert!(!at_rest(root, &nothing()).ready);
    temp.file(PROGRAM, "");
    assert!(at_rest(root, &nothing()).ready);

    // Without the port the state is still told, and the page has no number to show.
    temp.file(CONFIG, settings(root, ""));
    let seen = at_rest(root, &with_database(root, &line(root), &[]));
    assert_eq!((seen.port, seen.activity), (None, Up));
    fs::remove_file(root.join(MARK)).unwrap();
    assert_eq!(look(root, &with_database(root, &line(root), &[PORT]), false, false), None);
}

/// Two game folders on one computer. A copied folder starts its servers with the Java of the old one, so any world that works or
/// may work keeps the database from being alone; "the world has no database" is said only of a server of this folder.
#[test]
fn the_servers_and_the_database() {
    let temp = own_folder();
    let root = temp.path();
    let ours = root.join(JAVA);
    let other = Path::new(r"D:\Other game").join(JAVA);
    let game = r"java -jar ..\libs\GameServer.jar";
    let login = r"java -jar ..\libs\LoginServer.jar";
    let database = || with_database(root, &line(root), &[PORT]);
    let alone = |line: &str, program: Option<&Path>| {
        let mut seen = database();
        add_java(&mut seen, 50, line, program);
        at_rest(root, &seen).alone.is_some()
    };
    assert!(at_rest(root, &database()).alone.is_some());
    assert!(!alone(game, Some(&ours)) && !alone(login, Some(&ours)));
    assert!(!alone(game, Some(&other)) && !alone(login, Some(&other)));
    // A java that is no server, though it is of this folder.
    assert!(alone("java -cp classes voice.VoiceHelper", Some(&ours)));
    assert!(!alone(game, None));
    let mut other_program = database();
    other_program.processes.get_or_insert_default().insert(50, "other.exe".to_string());
    other_program.listeners_v4.get_or_insert_default().push((2106, 50));
    assert_eq!(at_rest(root, &other_program).alone, None);
    let mut hidden = database();
    hidden.java.insert(50, Java::Hidden);
    assert_eq!(at_rest(root, &hidden).alone, None);

    // The world works without a database.
    let works = |program: Option<&Path>, databases: Observed| {
        let mut seen = databases;
        add_java(&mut seen, 50, game, program);
        seen.listeners_v4.get_or_insert_default().push((7777, 50));
        at_rest(root, &seen).lost
    };
    assert!(works(Some(&ours), nothing()));
    assert!(!works(Some(&ours), database()));
    assert!(!works(Some(&ours), with_database(root, &line(root), &[])));
    assert!(!works(Some(&other), nothing()));
    // In doubt there is no warning.
    assert!(!works(None, nothing()));
    assert!(!works(Some(&ours), Observed { databases: [(41, None)].into(), ..nothing() }));
    temp.file(MARK, r#"{"format":1,"state":"creating"}"#);
    assert!(!works(Some(&ours), nothing()));
}

#[test]
fn what_keeps_it_from_being_alone() {
    let temp = own_folder();
    let root = temp.path();
    let seen = with_database(root, &line(root), &[PORT]);
    assert_eq!(at_rest(root, &seen).alone, Some(DATABASE));
    assert_eq!(look(root, &seen, true, false).unwrap().alone, None);
    assert_eq!(look(root, &seen, false, true).unwrap().alone, None);
    let lock = temp.file(LOCK, "token");
    assert!(!busy(root));
    let held = hold(&lock);
    let now = at_rest(root, &seen);
    assert_eq!((now.alone, now.busy, busy(root)), (None, true, true));
    drop(held);
    assert_eq!(at_rest(root, &seen).alone, Some(DATABASE));
    for text in [r#"{"format":1,"state":"creating"}"#, "{"] {
        temp.file(MARK, text);
        assert_eq!(at_rest(root, &seen).alone, None);
    }
    // Step 32 begins with no mark yet: such a folder is as before.
    fs::remove_file(root.join(MARK)).unwrap();
    let _held = hold(&lock);
    assert!(!busy(root));
}

#[test]
fn the_world_is_on_its_way_for_a_minute() {
    let temp = own_folder();
    let root = temp.path();
    let seen = with_database(root, &line(root), &[PORT]);
    let alone = |stamp: &str| {
        temp.file(STARTED, stamp);
        at_rest(root, &seen).alone == Some(DATABASE)
    };
    // UtcNow.Ticks of .NET so many seconds ago, counted from the first day of 2000.
    let ticks = |ago: i64| {
        let now = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs() as i64;
        (630_822_816_000_000_000 + (now - 946_684_800 - ago) * 10_000_000).to_string()
    };
    for ago in [0, 30, 55] {
        assert!(!alone(&ticks(ago)), "{ago}");
    }
    assert!(!alone(&format!(" {}\r\n", ticks(5))));
    assert!(alone(&ticks(60)) && alone(&ticks(90_000)));
    // The clock was moved, or the stamp says nothing.
    for strange in [ticks(-100), String::new(), "now".to_string(), "0".to_string(), i64::MIN.to_string(), "9".repeat(30)] {
        assert!(alone(&strange), "{strange}");
    }
    let stamp = temp.file(STARTED, ticks(0));
    let _exclusive = File::options().read(true).share_mode(0).open(stamp).unwrap();
    assert_eq!(at_rest(root, &seen).alone, Some(DATABASE));
}

#[test]
fn left_alone_for_half_a_minute() {
    let begin = Instant::now();
    // (second, process) -> stuck after the last one
    let watch = |looks: &[(u64, Option<u32>)]| {
        let at = |second: u64| begin + Duration::from_secs(second);
        looks.iter().fold(Alone::default(), |alone, (second, pid)| alone.seen(*pid, at(*second))).stuck()
    };
    let own = Some(DATABASE);
    assert_eq!(LEFT_ALONE, Duration::from_secs(30));
    assert!(!watch(&[]) && !watch(&[(0, own)]));
    assert!(!watch(&[(0, own), (10, own), (29, own)]));
    assert!(watch(&[(0, own), (10, own), (20, own), (30, own)]));
    // The keeper was at work, or the world came back.
    assert!(!watch(&[(0, own), (10, own), (20, None), (30, own), (59, own)]));
    assert!(watch(&[(0, own), (20, None), (30, own), (60, own)]));
    assert!(!watch(&[(0, own), (30, own), (40, None)]));
    // Another process of the database.
    assert!(!watch(&[(0, own), (20, own), (30, Some(41)), (45, Some(41))]));
    // The computer slept, or the window was hidden.
    assert!(!watch(&[(0, own), (31, own)]));
    assert!(!watch(&[(0, own), (30, own), (61, own)]));
    assert!(watch(&[(0, own), (31, own), (61, own)]));
}

#[test]
fn the_component_of_a_folder_with_its_own_database() {
    let temp = own_folder();
    let root = temp.path().to_path_buf();
    let seen = || {
        let component = all(&temp).into_iter().find(|c| c.id == "database").unwrap();
        assert!(component.launch_part && component.messages.len() == 1);
        (component.state, component.messages[0].key, component.blocks_launch, component.fix)
    };
    let wizard = Fix::Wizard { step: "db" };
    let file = Fix::File { file: r"setup\32_local_db.bat" };
    let fine = (Condition::Ok, "database.localOk", false, wizard);
    assert_eq!(seen(), fine);
    // The rest of the step is the same as with a database in the system.
    let log = root.join(r"setup\logs\02_database.log");
    let finished = fs::read(&log).unwrap();
    fs::write(&log, "SETUP 02 FAILED").unwrap();
    assert_eq!(seen(), (Condition::Missing, "database.notFinished", true, wizard));
    fs::write(&log, finished).unwrap();

    temp.file(MARK, r#"{"format":1,"state":"creating"}"#);
    assert_eq!(seen(), (Condition::Missing, "database.localCreating", true, wizard));
    temp.file(MARK, "{");
    assert_eq!(seen(), (Condition::Attention, "database.localBadMark", true, wizard));
    temp.file(MARK, READY);

    let parts = (Condition::Missing, "database.localParts", true, file);
    fs::remove_file(root.join(PROGRAM)).unwrap();
    assert_eq!(seen(), parts);
    temp.file(PROGRAM, "");
    fs::remove_file(root.join(CONFIG)).unwrap();
    assert_eq!(seen(), parts);
    temp.file(CONFIG, settings(&root, ""));
    assert_eq!(seen(), parts);
    temp.file(CONFIG, settings(Path::new(r"C:\Old game"), "3316"));
    assert_eq!(seen(), (Condition::Attention, "database.localMoved", true, file));
    let config = temp.file(CONFIG, settings(&root, "3316"));
    {
        let _exclusive = File::options().read(true).share_mode(0).open(&config).unwrap();
        assert_eq!(seen(), (Condition::Attention, "unreadable", true, file));
    }
    assert_eq!(seen(), fine);
    let game = temp.file(SERVER_FILES[1], OLD_JAVA);
    assert_eq!(seen(), (Condition::Attention, "database.localMoved", true, file));
    {
        let _exclusive = File::options().read(true).share_mode(0).open(&game).unwrap();
        assert_eq!(seen(), (Condition::Attention, "unreadable", true, file));
    }
    temp.file(SERVER_FILES[1], "");
    assert_eq!(seen(), fine);
    // Without the mark the leftovers mean nothing.
    fs::remove_file(root.join(MARK)).unwrap();
    fs::remove_file(root.join(PROGRAM)).unwrap();
    assert_eq!(seen(), (Condition::Ok, "database.ok", false, wizard));
}

/// The database of the folder works for this stand-in of Windows until `stopped` is told.
struct OwnDatabase {
    works: Arc<Mutex<bool>>,
    /// The folder whose Java the servers run on.
    java: Arc<Mutex<PathBuf>>,
}

impl OwnDatabase {
    fn starts(temp: &TempDir, windows: &FakeWindows) -> Self {
        let works = Arc::new(Mutex::new(true));
        let java_home = Arc::new(Mutex::new(temp.path().to_path_buf()));
        let (root, still, home) = (temp.path().to_path_buf(), works.clone(), java_home.clone());
        windows.also_tells(move |seen| {
            let java: Vec<u32> = seen.java.keys().copied().collect();
            seen.programs.extend(java.into_iter().map(|pid| (pid, home.lock().unwrap().join(JAVA))));
            if *still.lock().unwrap() {
                seen.databases.insert(DATABASE, Some(line(&root)));
                seen.programs.insert(DATABASE, root.join(PROGRAM));
                seen.processes.get_or_insert_default().insert(DATABASE, "mariadbd.exe".to_string());
                seen.listeners_v4.get_or_insert_default().push((PORT, DATABASE));
            }
        });
        Self { works, java: java_home }
    }

    fn stops(&self) {
        *self.works.lock().unwrap() = false;
    }

    fn servers_of(&self, folder: &str) {
        *self.java.lock().unwrap() = folder.into();
    }
}

/// A database that stayed at work without the world for half a minute.
fn stuck() -> (TempDir, Arc<FakeWindows>, Arc<OwnDatabase>, Arc<Inspector>) {
    let temp = own_folder();
    let windows = FakeWindows::new(Scene::Nothing);
    let database = Arc::new(OwnDatabase::starts(&temp, &windows));
    let inspector = inspector(&temp, &windows);
    assert!(!inspector.inspect().running.database.local.unwrap().stuck);
    inspector.age_the_database(LEFT_ALONE);
    let state = inspector.inspect();
    assert!(state.running.database.local.as_ref().unwrap().stuck);
    // It stands in nobody's way.
    assert_eq!(brief(&state), (World::Ready, Some(Action::Wake)));
    (temp, windows, database, inspector)
}

fn add_to_log(root: &Path, text: &str) {
    let log = root.join(LOG);
    fs::create_dir_all(log.parent().unwrap()).unwrap();
    OpenOptions::new().append(true).create(true).open(log).unwrap().write_all(text.as_bytes()).unwrap();
}

#[test]
fn a_folder_shows_its_own_database_only() {
    let temp = own_folder();
    let windows = FakeWindows::new(Scene::Nothing);
    let database = OwnDatabase::starts(&temp, &windows);
    let inspector = inspector(&temp, &windows);
    // The stand-in always has another mariadbd.exe on 3306.
    let json = |state: &crate::project::ProjectState| serde_json::to_value(&state.running.database).unwrap();
    let local = json!({"port": PORT, "occupiedBy": null, "ready": true, "stuck": false});
    assert_eq!(json(&inspector.inspect()), json!({"activity": "running", "processes": [], "ports": null, "local": local}));
    database.stops();
    let state = inspector.inspect();
    assert_eq!(json(&state), json!({"activity": "stopped", "processes": [], "ports": null, "local": local}));
    assert_eq!(brief(&state), (World::Ready, Some(Action::Wake)));
    // The world came up without it.
    windows.now(Scene::Works);
    assert_eq!(brief(&inspector.inspect()), (World::DatabaseLost, None));
    // The same folder without the mark: all the databases of the computer, as before.
    fs::remove_file(temp.path().join(MARK)).unwrap();
    let state = inspector.inspect();
    assert_eq!(json(&state), json!({"activity": "running", "processes": ["mariadbd.exe"], "ports": [3306], "local": null}));
    assert_eq!(brief(&state), (World::Running, Some(Action::Play)));
}

#[test]
fn a_database_that_is_not_stuck_is_not_stopped() {
    let temp = own_folder();
    let windows = FakeWindows::new(Scene::Nothing);
    let _database = OwnDatabase::starts(&temp, &windows);
    let inspector = inspector(&temp, &windows);
    let closed = Some(StepFailure::plain(FailureKind::Closed));
    for scene in [Scene::Nothing, Scene::Works, Scene::GameLoads, Scene::Dark] {
        windows.now(scene);
        assert_eq!(inspector.stop_database().unwrap().step_failure, closed);
    }
    // Nor the one of the system: this folder has none of its own.
    fs::remove_file(temp.path().join(MARK)).unwrap();
    windows.now(Scene::Nothing);
    assert_eq!(inspector.stop_database().unwrap().step_failure, closed);
    assert!(windows.steps.lock().unwrap().is_empty());
}

#[test]
fn the_stuck_database_is_stopped() {
    let (temp, windows, database, inspector) = stuck();
    // The log keeps what was before; the keeper of the database writes after the step.
    add_to_log(temp.path(), "[2026-12-25 09:00:00] [Start 70] SETUP 32 FINISHED (local database, -Start): started\r\n");
    windows.step_does(move |root, _| {
        database.stops();
        add_to_log(root, "[2026-12-25 10:00:08] [Stop 77] Asked the database to stop.\r\n");
        add_to_log(root, FINISHED);
        add_to_log(root, KEEPER);
        Ok(End::Code(0))
    });
    let state = inspector.stop_database().unwrap();
    assert_eq!((state.step_failure, state.running.database.activity), (None, Stopped));
    assert!(!state.running.database.local.unwrap().stuck);
    assert_eq!(*windows.steps.lock().unwrap(), [stop_step()]);
    let step = stop_step();
    assert_eq!((step.file, step.args, step.limit), (r"setup\32_local_db_run.ps1", vec!["-Stop".to_string()], Duration::from_secs(240)));
}

#[test]
fn the_stop_did_not_go_well() {
    let (_temp, windows, _database, inspector) = stuck();
    windows.step_does(|root, _| {
        add_to_log(root, "[2026-12-25 10:00:00] [Stop 77] SETUP 32 FAILED (local database, -Stop): PID 40 does not stop\r\n");
        add_to_log(root, "[2026-12-25 10:00:01] [Keep 55] SETUP 32 FAILED (local database, -Keep): something else\r\n");
        Ok(End::Code(1))
    });
    let state = inspector.stop_database().unwrap();
    let details = Some("SETUP 32 FAILED (local database, -Stop): PID 40 does not stop".to_string());
    assert_eq!(state.step_failure, Some(StepFailure { kind: FailureKind::Failed, details }));
    // It works on, so the button stays.
    assert!(state.running.database.local.unwrap().stuck);
    assert_eq!(inspector.inspect().step_failure, None);
}

/// The step does not see a database that an administrator started, and says that all is well.
#[test]
fn the_database_works_on_after_the_stop() {
    let (_temp, windows, _database, inspector) = stuck();
    let words = "SETUP 32 FINISHED (local database, -Stop): the local database of this folder is not running - nothing to stop";
    windows.step_does(move |root, _| {
        add_to_log(root, &format!("[2026-12-25 10:00:00] [Stop 77] {words}\r\n"));
        Ok(End::Code(0))
    });
    let state = inspector.stop_database().unwrap();
    assert_eq!(state.step_failure, Some(StepFailure { kind: FailureKind::Failed, details: Some(words.to_string()) }));
    assert_eq!(state.running.database.activity, Up);
}

/// The world of this folder works with the Java of another one: its database is not stopped under it.
#[test]
fn the_world_of_a_copied_folder() {
    let (_temp, windows, database, inspector) = stuck();
    database.servers_of(r"D:\Old game");
    for scene in [Scene::Works, Scene::GameLoads, Scene::LoginAlone] {
        windows.now(scene);
        let state = inspector.inspect();
        assert!(!state.running.database.local.unwrap().stuck);
        assert_ne!(state.verdict.world, World::DatabaseLost);
        inspector.age_the_database(LEFT_ALONE);
        assert!(!inspector.inspect().running.database.local.unwrap().stuck);
        assert_eq!(inspector.stop_database().unwrap().step_failure, Some(StepFailure::plain(FailureKind::Closed)));
    }
    assert!(windows.steps.lock().unwrap().is_empty());
}

/// The copy of a game folder has the same port, and the database of the other one works on it.
#[test]
fn no_start_while_the_port_of_the_database_is_taken() {
    let temp = own_folder();
    let windows = FakeWindows::new(Scene::Nothing);
    windows.also_tells(|seen| {
        seen.processes.get_or_insert_default().insert(90, "mariadbd.exe".to_string());
        seen.listeners_v4.get_or_insert_default().push((PORT, 90));
    });
    let state = inspector(&temp, &windows).wake_world(false, true).unwrap();
    assert_eq!((brief(&state), windows.starts()), ((World::DatabaseOccupied, None), (0, 0)));
    let local = state.running.database.local.unwrap();
    assert_eq!((local.port, local.occupied_by.as_deref()), (Some(PORT), Some("mariadbd.exe")));
}

/// The world comes up, or a step takes the database, between the check and the step.
#[test]
fn the_last_look_before_the_stop() {
    let closed = Some(StepFailure::plain(FailureKind::Closed));
    for scene in [Scene::LoginAlone, Scene::GameLoads, Scene::Works, Scene::Dark] {
        let (_temp, windows, _database, inspector) = stuck();
        windows.then(scene);
        assert_eq!(inspector.stop_database().unwrap().step_failure, closed);
        assert!(windows.steps.lock().unwrap().is_empty());
    }
    for name in [LOCK, UPDATE, BUILD] {
        let (temp, windows, _database, inspector) = stuck();
        let held = held_from_the_second_look(&windows, &temp, name);
        assert_eq!(inspector.stop_database().unwrap().step_failure, closed, "{name}");
        assert!(held.lock().unwrap().is_some() && windows.steps.lock().unwrap().is_empty(), "{name}");
    }
}

/// The lock is free for the check and held right after it.
fn held_from_the_second_look(windows: &FakeWindows, temp: &TempDir, name: &str) -> Arc<Mutex<Option<File>>> {
    let (lock, looks, root) = (temp.file(name, ""), AtomicUsize::new(0), temp.path().to_path_buf());
    let held = Arc::new(Mutex::new(None));
    let keeps = held.clone();
    windows.also_tells(move |seen| {
        seen.databases.insert(DATABASE, Some(line(&root)));
        seen.programs.insert(DATABASE, root.join(PROGRAM));
        seen.listeners_v4.get_or_insert_default().push((PORT, DATABASE));
        if looks.fetch_add(1, Ordering::SeqCst) == 1 {
            *keeps.lock().unwrap() = Some(hold(&lock));
        }
    });
    held
}

#[test]
fn no_start_while_something_works_with_the_database() {
    let temp = own_folder();
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    assert_eq!(brief(&inspector.inspect()), (World::Ready, Some(Action::Wake)));
    let held = held_from_the_second_look(&windows, &temp, LOCK);
    assert_eq!(brief(&inspector.wake_world(false, true).unwrap()), (World::DatabaseBusy, None));
    assert_eq!(windows.starts(), (0, 0));
    held.lock().unwrap().take();
    assert_eq!(brief(&inspector.wake_world(false, true).unwrap()), (World::Starting, None));
    assert_eq!(windows.starts(), (1, 0));

    // A folder without a database of its own does not know this lock.
    let temp = project();
    let _held = hold(&temp.file(LOCK, ""));
    let state = super::start_tests::inspector(&temp, &windows).wake_world(false, true).unwrap();
    assert_eq!((brief(&state), windows.starts()), ((World::Starting, None), (2, 0)));
}

/// The lines of the real step this module relies on.
#[test]
fn the_step_is_the_one_we_know() {
    let step = include_str!("../../../../../setup/32_local_db_run.ps1");
    for line in [
        "param([switch]$Start, [switch]$Stop, [switch]$Keep,",
        r"logs\32_local_db_run.log",
        "] [$ModeName $PID] $Message",
        "elseif ($Stop) { 'Stop' }",
        "SETUP 32 FINISHED (local database, -Stop): $stopped",
        "SETUP 32 FAILED (local database, -$ModeName): ",
    ] {
        assert!(step.contains(line), "{line}");
    }
    assert!(!step.contains("Read-Host"));
    // The keeper has to have its time before the launcher says that nobody stops the database.
    let (_, keeper) = step.split_once("[int]$GoneSeconds = ").unwrap();
    let keeper: u64 = keeper.split_once(',').unwrap().0.parse().unwrap();
    assert!(keeper == 15 && LEFT_ALONE > Duration::from_secs(keeper), "{keeper}");
    // The minute after the start, its stamp, and the Java of another folder.
    let (_, fresh) = step.split_once("[int]$FreshStartSeconds = ").unwrap();
    let fresh: u64 = fresh.split_once(')').unwrap().0.parse().unwrap();
    assert_eq!(JUST_STARTED, Duration::from_secs(fresh));
    let (start, stop) = step.split_once("\n  if ($Start) {").unwrap().1.split_once("} elseif ($Stop) {").unwrap();
    assert!(start.contains("@(Get-L2LocalDbRunForeign $Root)") && start.contains("Set-L2LocalDbKeepStamp"));
    assert!(stop.contains("if (Test-L2LocalDbFreshStart) { throw"));
    assert_eq!(step.matches(&format!("'{}'", STARTED.trim_start_matches(r"setup\"))).count(), 2);
    assert!(step.contains("WriteAllText($stampTemp, \"$([DateTime]::UtcNow.Ticks)\""));
    let library = include_str!("../../../../../setup/32_local_db_lib.ps1");
    let runs = "foreach ($batName in 'login.bat', 'game.bat')";
    for line in [LOCK, r"'tools\mariadb'", "'mariadbd.exe'", "'my.ini'", "'local_db.json'", runs] {
        assert!(library.contains(line), "{line}");
    }
}

#[test]
fn how_the_stop_has_ended() {
    let temp = TempDir::new();
    let root = temp.path();
    let write = |text: &str| temp.file(LOG, text);
    let ended = |code: i32, before: usize| stop_failure(Ok(End::Code(code)), root, before, false);
    let failed = |kind: FailureKind, details: &str| Some(StepFailure { kind, details: Some(details.to_string()) });
    // The words of an older stop are not of this one.
    write(FINISHED);
    assert_eq!(ended(0, 0), None);
    assert_eq!(ended(0, FINISHED.len()), failed(FailureKind::Failed, "exit code 0"));
    assert_eq!(ended(1, FINISHED.len()), failed(FailureKind::NotStarted, "exit code 1"));
    // Too long a log begins anew: it is shorter than before.
    assert_eq!(ended(0, 600_000), None);
    // The code and the words have to agree.
    let words = "SETUP 32 FINISHED (local database, -Stop): stopped - PID 40";
    assert_eq!(ended(1, 0), failed(FailureKind::Failed, words));
    // Only the neighbours have written.
    write(&format!("{KEEPER}[2026-12-25 10:00:11] [Start 78] SETUP 32 FINISHED (local database, -Start): started\r\n"));
    assert_eq!(ended(0, 0), failed(FailureKind::Failed, "exit code 0"));
    fs::remove_file(root.join(LOG)).unwrap();
    assert_eq!(ended(1, 0), failed(FailureKind::NotStarted, "exit code 1"));
    write(FINISHED);
    assert_eq!(stop_failure(Ok(End::TimedOut), root, 0, true), Some(StepFailure::plain(FailureKind::TimedOut)));
    let refused = stop_failure(Err(std::io::Error::from_raw_os_error(2)), root, 0, true).unwrap();
    assert_eq!(refused.kind, FailureKind::NotStarted);
}
