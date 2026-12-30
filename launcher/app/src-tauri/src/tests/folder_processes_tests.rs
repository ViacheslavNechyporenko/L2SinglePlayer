// Which processes are of this folder of the game, on lists made here; then the real list and the real end, tried only on a process this
// test has started itself.

use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::time::{Duration, Instant};

use crate::folder_processes::{end, list, sort, Own, Process};
use crate::win;

const ROOT: &str = r"D:\Игра L2";

pub fn process(pid: u32, name: &str, program: Option<&str>, line: Option<&str>) -> Process {
    Process { pid, parent: 0, name: name.to_string(), program: program.map(PathBuf::from), line: line.map(str::to_string) }
}

impl Process {
    pub fn child_of(self, parent: u32) -> Process {
        Process { parent, ..self }
    }
}

/// The console of a start file.
pub fn window(pid: u32, root: &str, file: &str) -> Process {
    process(pid, "cmd.exe", Some(r"C:\WINDOWS\system32\cmd.exe"), Some(&format!(r#"C:\WINDOWS\system32\cmd.exe  /K "{root}\{file}""#)))
}

/// The console of a double click on the start file of the whole world.
pub fn world_file(pid: u32, root: &str) -> Process {
    let line = format!(r#"C:\WINDOWS\system32\cmd.exe /c ""{root}\start_server.bat" ""#);
    process(pid, "cmd.exe", Some(r"C:\WINDOWS\system32\cmd.exe"), Some(&line))
}

/// (the game servers, the rest, the unread)
fn sorted_for(root: &str, list: &[Process]) -> (Vec<u32>, Vec<u32>, Vec<u32>) {
    let pids = |list: &[Process]| list.iter().map(|process| process.pid).collect::<Vec<_>>();
    let own = sort(Path::new(root), list);
    let servers = !own.game.is_empty() || own.rest.iter().any(|process| !own.models.contains(process));
    assert_eq!(own.surely_has_servers(), servers || own.world_file_runs);
    assert_eq!(own.has_servers(), own.surely_has_servers() || own.unread.iter().any(|process| process.name == "java.exe"));
    let Own { game, login, login_runs, rest, game_file_runs, world_file_runs: _, models, unread, all } = own;
    // In the order of `rest`: the consoles of the models come before the models there too.
    let is_model = |process: &&Process| {
        process.name == "llama-server.exe" || process.line.as_ref().is_some_and(|line| line.to_lowercase().replace('/', r"\").contains(r"\llm\"))
    };
    assert_eq!(models, rest.iter().filter(is_model).cloned().collect::<Vec<_>>());
    let is_game_file = |process: &Process| {
        process.name == "cmd.exe" && process.line.as_ref().is_some_and(|line| line.to_lowercase().replace('/', r"\").contains(r"\run\game.bat"))
    };
    assert_eq!(game_file_runs, rest.iter().any(is_game_file));
    let is_login = |process: &Process| process.line.as_ref().is_some_and(|line| line.contains("LoginServer.jar"));
    assert_eq!((login_runs, all.as_slice()), (rest.iter().any(is_login), list));
    assert_eq!(login, rest.iter().filter(|process| is_login(process)).cloned().collect::<Vec<_>>());
    (pids(&game), pids(&rest), pids(&unread))
}

fn sorted(list: &[Process]) -> (Vec<u32>, Vec<u32>, Vec<u32>) {
    sorted_for(ROOT, list)
}

fn console(line: &str) -> bool {
    let (game, rest, unread) = sorted(&[process(1, "cmd.exe", Some(r"C:\WINDOWS\system32\cmd.exe"), Some(line))]);
    assert!(game.is_empty() && unread.is_empty());
    rest == [1]
}

#[test]
fn the_windows_of_the_start_files() {
    for line in [
        // As the start file opens them.
        r#"C:\WINDOWS\system32\cmd.exe  /K "D:\Игра L2\run\game.bat""#,
        r#"C:\WINDOWS\system32\cmd.exe  /K "D:\Игра L2\run\login.bat""#,
        r#"C:\WINDOWS\system32\cmd.exe  /K "D:\Игра L2\llm\start_llm.bat""#,
        r#"C:\WINDOWS\system32\cmd.exe  /K "D:\Игра L2\llm\run_4b.bat""#,
        r#"cmd.exe /K "D:\Игра L2\llm\run_8b.bat""#,
        r#"cmd.exe /K "D:\Игра L2\llm\start_llm_4b.bat""#,
        // A double click in Explorer.
        r#"C:\Windows\system32\cmd.exe /c ""D:\Игра L2\run\game.bat" ""#,
        // Started by the launcher without a window.
        r#""C:\WINDOWS\system32\cmd.exe" /c ""D:\Игра L2\run\game.bat"""#,
        r#""C:\WINDOWS\system32\cmd.exe" /c ""D:\Игра L2\run\login.bat"""#,
        r#""C:\WINDOWS\system32\cmd.exe" /c ""D:\Игра L2\llm\run_4b.bat"""#,
        r#""C:\WINDOWS\system32\cmd.exe" /c ""D:\Игра L2\llm\run_8b.bat"""#,
        // Any case, any slashes, other switches, arguments.
        r#""C:\Windows\System32\cmd.exe" /d /k "d:/ИГРА l2/RUN/Game.BAT" fast"#,
        r"cmd /c D:\Игра L2\run\login.bat",
    ] {
        assert!(console(line), "{line}");
    }
    for line in [
        // Another folder of the game, also one whose name begins the same.
        r#"C:\WINDOWS\system32\cmd.exe  /K "D:\Игра L2Test\run\game.bat""#,
        r#"C:\WINDOWS\system32\cmd.exe  /K "E:\Игра L2\run\game.bat""#,
        r#"C:\WINDOWS\system32\cmd.exe  /K "D:\Игра L2Test\llm\run_4b.bat""#,
        // Not one of these files.
        r#"cmd.exe /K "D:\Игра L2\run\game.bat.old""#,
        r#"cmd.exe /K "D:\Игра L2\start_server.bat""#,
        r#"cmd.exe /K "D:\Игра L2\setup\09_build_bots.bat""#,
        r#"cmd.exe /K "D:\Игра L2\llm\tools\run.bat""#,
        r#"cmd.exe /K "D:\Игра L2\llm\models.txt""#,
        r#"cmd.exe /K "D:\Игра L2\llm\.bat""#,
        // Only speaks of the file.
        r#"cmd.exe /k type "D:\Игра L2\run\game.bat""#,
        r#"cmd.exe /k cd /d "D:\Игра L2\run""#,
        r#"C:\WINDOWS\system32\cmd.exe"#,
        r#""C:\WINDOWS\system32\cmd.exe" "#,
        r#"cmd.exe /"#,
        "",
    ] {
        assert!(!console(line), "{line}");
    }
}

#[test]
fn the_servers_and_the_models() {
    let java = r"D:\Игра L2\tools\jdk-27+35\bin\java.exe";
    let game = r#""D:\Игра L2\tools\jdk-27+35\bin\java.exe" -Xmx8g -jar ..\libs\GameServer.jar"#;
    let login = r#""java" -Xmx256m -jar ..\libs\LoginServer.jar"#;
    let list = [
        process(11, "java.exe", Some(java), Some(login)).child_of(13),
        process(10, "java.exe", Some(&java.to_uppercase()), Some(game)).child_of(14),
        process(12, "llama-server.exe", Some(r"d:\игра l2\LLM\bin\llama-server.exe"), Some("llama-server.exe -m x")),
        process(13, "cmd.exe", None, Some(r#"cmd.exe  /K "D:\Игра L2\run\login.bat""#)),
        window(14, ROOT, r"run\game.bat"),
        // Of nobody here: another folder, another place, another program of the same folder.
        process(20, "java.exe", Some(r"D:\Игра L2Test\tools\jdk\bin\java.exe"), Some(login)),
        process(21, "java.exe", Some(r"C:\Java\bin\java.exe"), Some(login)),
        process(22, "java.exe", Some(java), Some(r"java -cp voice VoiceHelper")),
        process(23, "llama-server.exe", Some(r"D:\Игра L2\voice\llama-server.exe"), Some("x")),
        process(24, "java.exe", Some(r"C:\Java\bin\java.exe"), None),
        process(25, "java.exe", None, Some("java -jar other.jar")),
        // The database, its watchman, the game: never.
        process(26, "mariadbd.exe", Some(r"D:\Игра L2\tools\mariadb\bin\mariadbd.exe"), Some("mariadbd")),
        process(27, "powershell.exe", Some(r"C:\ps.exe"), Some(r#"powershell -File "D:\Игра L2\setup\32_local_db_run.ps1" -Keep"#)),
        process(28, "L2.exe", Some(r"D:\Игра L2\client\system\l2.exe"), Some("l2.exe")),
        // Windows does not say: named, not touched.
        process(30, "java.exe", None, Some(login)),
        process(31, "java.exe", Some(java), None),
        process(32, "cmd.exe", None, None),
        process(33, "llama-server.exe", None, Some(r"D:\Игра L2\llm\bin\llama-server.exe")),
    ];
    // The windows first, then the login server, then the models.
    assert_eq!(sorted(&list), (vec![10], vec![13, 14, 11, 12], vec![30, 31, 32, 33]));
    assert_eq!(list[0].title(), "java.exe (11)");
}

/// Step 08 tries the model out on a free port, with the same program.
#[test]
fn the_model_on_trial() {
    let of_the_world = |line: Option<&str>| {
        let model = process(1, "llama-server.exe", Some(r"D:\Игра L2\llm\bin\llama-server.exe"), line);
        let (game, rest, unread) = sorted(&[model]);
        assert!(game.is_empty() && unread.is_empty());
        rest == [1]
    };
    let line = |port: &str| format!(r#""D:\Игра L2\llm\bin\llama-server.exe" -m "D:\Игра L2\llm\x.gguf" --host 127.0.0.1 {port} -c 8192"#);
    // No port, or none that can be read: as the model of the world.
    for port in ["--port 8080", "--port 8081", "", "--port x", "--ports 51234"] {
        assert!(of_the_world(Some(&line(port))), "{port}");
    }
    assert!(of_the_world(Some("--port")) && of_the_world(None));
    for port in ["--port 51234", "--port  8082"] {
        assert!(!of_the_world(Some(&line(port))), "{port}");
    }
}

/// The list of Windows has an order of its own: a model may come before the start file that runs it again.
#[test]
fn the_models_and_the_game_file() {
    let model = process(1, "llama-server.exe", Some(r"D:\Game\llm\bin\llama-server.exe"), Some("llama-server.exe --port 8080"));
    let on_trial = process(2, "llama-server.exe", Some(r"D:\Game\llm\bin\llama-server.exe"), Some("llama-server.exe --port 51234"));
    let foreign = process(3, "llama-server.exe", Some(r"D:\GameX\llm\bin\llama-server.exe"), Some("llama-server.exe --port 8080"));
    let list = [
        model,
        on_trial,
        foreign,
        window(4, r"D:\Game", r"run\login.bat"),
        window(5, r"D:\Game", r"llm\run_4b.bat"),
        window(6, r"D:\GameX", r"run\game.bat"),
        window(7, r"D:\GameX", r"llm\run_8b.bat"),
        window(8, r"D:\Game", r"llm\run_8b.bat"),
    ];
    let own = sort(Path::new(r"D:\Game"), &list);
    let pids = |list: &[Process]| list.iter().map(|process| process.pid).collect::<Vec<_>>();
    assert_eq!((pids(&own.models), own.game_file_runs), (vec![5, 8, 1], false));
    assert_eq!(pids(&own.rest), [4, 5, 8, 1]);
    let own = sort(Path::new(r"D:\Game"), &[window(6, r"D:\Game", r"run\game.bat")]);
    assert!(own.game_file_runs && own.models.is_empty() && own.has_servers());
}

/// The world is being started by hand: that console is seen, and it is in nothing that is ended or named.
#[test]
fn the_start_file_of_the_world() {
    let root = r"D:\Game";
    let by = |process: Process| sort(Path::new(root), &[process]);
    let line = |line: &str| process(1, "cmd.exe", None, Some(line));
    for console in [
        world_file(1, root),
        window(1, root, "start_server.bat"),
        line(r#""C:\WINDOWS\system32\cmd.exe" /c "d:/GAME/Start_Server.BAT""#),
    ] {
        let own = by(console.clone());
        assert!(own.world_file_runs && own.has_servers() && own.surely_has_servers() && own.awaits_a_game(), "{console:?}");
        assert_eq!(own, Own { world_file_runs: true, all: vec![console], ..Own::default() });
    }
    for console in [
        world_file(1, r"D:\GameX"),
        world_file(1, r"D:\Game\_worktrees\X"),
        window(1, root, "start_server.bat.old"),
        line(r"cmd.exe /k type D:\Game\start_server.bat"),
        process(1, "cmd.exe", None, None),
        Process { name: "java.exe".to_string(), ..world_file(1, root) },
    ] {
        let own = by(console.clone());
        assert!(!own.world_file_runs && !own.has_servers() && !own.awaits_a_game(), "{console:?}");
    }
}

/// A console Windows does not let us read says nothing of a server, nor does a login server that was read.
#[test]
fn a_java_that_may_be_the_game_server() {
    let seen = |process: Process| {
        let own = sort(Path::new(r"D:\Game"), &[process]);
        (own.unread.len(), own.may_hide_a_game(), own.has_servers())
    };
    let by_hand = |line: Option<&str>| Process { line: line.map(str::to_string), ..java(9, 1, r"D:\Game", "") };
    assert_eq!(seen(by_hand(None)), (1, true, true));
    assert_eq!(seen(by_hand(Some(GAME_LINE))), (1, true, true));
    assert_eq!(seen(by_hand(Some(LOGIN_LINE))), (1, false, true));
    assert_eq!(seen(process(9, "java.exe", None, None)), (1, true, true));
    assert_eq!(seen(process(9, "cmd.exe", None, None)), (1, false, false));
    assert_eq!(seen(process(9, "llama-server.exe", None, None)), (1, false, false));
}

const GAME_LINE: &str = r#""java.exe" -server -Xmx8g -jar ..\libs\GameServer.jar"#;
const LOGIN_LINE: &str = r#""java.exe" -server -Xmx256m -jar ..\libs\LoginServer.jar"#;

fn java(pid: u32, parent: u32, root: &str, line: &str) -> Process {
    process(pid, "java.exe", Some(&format!(r"{root}\tools\jdk-27.0.1.1+4\bin\java.exe")), Some(line)).child_of(parent)
}

/// The list of a live world (26.12), with the root changed only.
fn live(root: &str) -> Vec<Process> {
    vec![
        window(17672, root, r"llm\start_llm.bat").child_of(38380),
        window(24180, root, r"run\login.bat").child_of(38380),
        window(34444, root, r"llm\run_4b.bat").child_of(17672),
        java(18356, 24180, root, LOGIN_LINE),
        window(41840, root, r"run\game.bat").child_of(38380),
        java(26136, 41840, root, GAME_LINE),
    ]
}

const NOBODY: (Vec<u32>, Vec<u32>, Vec<u32>) = (vec![], vec![], vec![]);

#[test]
fn a_live_world_and_its_neighbours() {
    let own = (vec![26136], vec![17672, 24180, 34444, 41840, 18356], vec![]);
    assert_eq!(sorted_for(r"D:\Game", &live(r"D:\Game")), own);
    // A folder inside of this one has a server and a Java of its own; so has one whose name begins the same.
    for (there, here) in [(r"D:\Game\_worktrees\X", r"D:\Game"), (r"D:\GameX", r"D:\Game"), (r"D:\Game", r"D:\Game\_worktrees\X")] {
        assert_eq!(sorted_for(here, &live(there)), NOBODY, "{there} for {here}");
        assert_eq!(sorted_for(there, &live(there)), own);
    }
    // A copied folder: its start files still name the Java of the old one.
    let mut copied = live(r"D:\Game");
    for process in copied.iter_mut().filter(|process| process.name == "java.exe") {
        process.program = Some(PathBuf::from(r"D:\Old\tools\jdk-27.0.1.1+4\bin\java.exe"));
    }
    assert_eq!(sorted_for(r"D:\Game", &copied), own);
    assert_eq!(sorted_for(r"D:\Old", &copied), NOBODY);
}

/// Not surely ours: never in what is ended.
#[test]
fn a_server_without_its_window() {
    let by_hand = [
        // Typed in a console, a console opened for nothing, no parent any more, a parent that is no console or is closed to us.
        process(1, "cmd.exe", None, Some(r#""C:\WINDOWS\system32\cmd.exe" "#)),
        process(1, "cmd.exe", None, Some("cmd.exe /k ")),
        process(2, "cmd.exe", None, Some(r"cmd.exe /k D:\Game\run\game.bat")),
        java(1, 0, r"D:\Game", "java -jar other.jar"),
    ];
    for parent in by_hand {
        for line in [GAME_LINE, LOGIN_LINE] {
            let list = |root| [parent.clone(), java(9, 1, root, line)];
            let rest = if parent.pid == 2 { vec![2] } else { vec![] };
            assert_eq!(sorted_for(r"D:\Game", &list(r"D:\Game")), (vec![], rest.clone(), vec![9]), "{parent:?}");
            // A Java from elsewhere, also from a folder inside of this one: of nobody here.
            for root in [r"C:\Java", r"D:\Game\_worktrees\X", r"D:\GameX"] {
                assert_eq!(sorted_for(r"D:\Game", &list(root)), (vec![], rest.clone(), vec![]), "{parent:?}");
            }
        }
    }
    let closed = process(1, "cmd.exe", None, None);
    assert_eq!(sorted_for(r"D:\Game", &[closed, java(9, 1, r"D:\Game", GAME_LINE)]), (vec![], vec![], vec![1, 9]));
    // The window is ours, the server itself is closed to us.
    let own = window(1, r"D:\Game", r"run\game.bat");
    let closed = [Process { line: None, ..java(9, 1, r"D:\Game", "") }, Process { program: None, ..java(9, 1, "", GAME_LINE) }];
    for server in closed {
        assert_eq!(sorted_for(r"D:\Game", &[own.clone(), server]), (vec![], vec![1], vec![9]));
    }
    // The Java of this folder in the window of another one, or of something else.
    for window in [window(1, r"D:\Other", r"run\login.bat"), window(1, r"D:\Game", r"llm\run_4b.bat"), window(1, r"D:\Game", "my.bat")] {
        let rest = if window.line.as_ref().unwrap().contains("llm") { vec![1] } else { vec![] };
        for line in [GAME_LINE, LOGIN_LINE] {
            assert_eq!(sorted_for(r"D:\Game", &[window.clone(), java(9, 1, r"D:\Game", line)]), (vec![], rest.clone(), vec![]));
        }
    }
}

/// The real thing, on a console of our own.
#[test]
fn a_process_of_this_test_is_ended() {
    let spawn = |mark: &str| {
        let mut command = Command::new("cmd.exe");
        command.args(["/d", "/k", "rem", mark]).stdin(Stdio::piped()).stdout(Stdio::null());
        command.spawn().unwrap()
    };
    let (mut child, mut other) = (spawn("ended by the test"), spawn("stays"));
    let found = |pid: u32| list().unwrap().into_iter().find(|process| process.pid == pid);
    let seen = found(child.id()).unwrap();
    assert!(seen.name.eq_ignore_ascii_case("cmd.exe"));
    assert!(seen.line.as_ref().unwrap().contains("ended by the test"), "{seen:?}");
    assert_eq!((&seen.program, seen.parent), (&win::program_path(child.id()), std::process::id()));

    // Another process under the same number: not the one that was looked at, so it stays.
    let stranger = Process { pid: other.id(), ..seen.clone() };
    end(&stranger).unwrap();
    end(&Process { program: None, ..seen.clone() }).unwrap();
    end(&Process { line: None, ..seen.clone() }).unwrap();
    std::thread::sleep(Duration::from_millis(200));
    assert!(other.try_wait().unwrap().is_none() && child.try_wait().unwrap().is_none());

    end(&seen).unwrap();
    let started = Instant::now();
    let status = loop {
        if let Some(status) = child.try_wait().unwrap() {
            break status;
        }
        assert!(started.elapsed() < Duration::from_secs(10));
        std::thread::sleep(Duration::from_millis(20));
    };
    // Not 2: a start file would run the server again.
    assert_eq!(status.code(), Some(0));
    // There no more, though we still hold it; and a number nobody has.
    end(&seen).unwrap();
    end(&Process { pid: u32::MAX - 6, ..seen }).unwrap();
    assert!(found(child.id()).is_none());
    drop(other.stdin.take());
    other.wait().unwrap();
}
