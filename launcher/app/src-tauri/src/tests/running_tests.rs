use std::collections::HashMap;
use std::net::{Ipv4Addr, Ipv6Addr, TcpListener};
use std::process::{Command, Stdio};
use std::time::{Duration, Instant};

use windows::Win32::Foundation::{ERROR_ACCESS_DENIED, ERROR_NO_MORE_FILES, WIN32_ERROR};

use crate::health::Health;
use crate::running::{decide, game, java_of, observe, servers, Activity, Answers, Java, Observed, Running};
use crate::state::Models;
use crate::win;

/// As Windows shows the servers started by the files of step 02.
const GAME: &str = r#""D:\L2Offline\tools\jdk-27+35\bin\java.exe" -server -Xms2g -Xmx8g -XX:+UseZGC -jar ..\libs\GameServer.jar"#;
const LOGIN: &str = r#""D:\L2Offline\tools\jdk-27+35\bin\java.exe"  -Xms128m -Xmx256m -jar ..\libs\LoginServer.jar"#;
const VOICE: &str = r#""D:\L2Offline\tools\jdk-27+35\bin\java.exe" -cp "D:\L2Offline\voice\classes" voice.VoiceHelper"#;

#[test]
fn only_no_more_files_ends_the_list_of_processes() {
    let error = |code: WIN32_ERROR| windows::core::Error::from_hresult(code.to_hresult());
    assert!(win::is_end_of_list(&error(ERROR_NO_MORE_FILES)));
    assert!(!win::is_end_of_list(&error(ERROR_ACCESS_DENIED)));
}

fn names(list: &[(u32, &str)]) -> Option<HashMap<u32, String>> {
    Some(list.iter().map(|(pid, name)| (*pid, name.to_string())).collect())
}

fn seen(v4: &[(u16, u32)], v6: &[(u16, u32)], processes: &[(u32, &str)]) -> Observed {
    Observed {
        listeners_v4: Some(v4.to_vec()),
        listeners_v6: Some(v6.to_vec()),
        processes: names(processes),
        ..Observed::default()
    }
}

/// The java.exe of these pids with their command lines, and the ports they listen on.
fn javas(listeners: &[(u16, u32)], java: &[(u32, Java)]) -> Observed {
    let list: Vec<(u32, &str)> = java.iter().map(|(pid, _)| (*pid, "java.exe")).collect();
    Observed { java: java.iter().cloned().collect(), ..seen(listeners, &[], &list) }
}

fn line(text: &str) -> Java {
    Java::Line(text.to_string())
}

/// What runs when no model is asked.
fn run(seen: &Observed) -> Running {
    decide(seen, Models::default(), Answers::default())
}

/// (game, login)
fn both(seen: &Observed) -> (Activity, Activity) {
    let (game, login) = servers(seen);
    (game.activity, login.activity)
}

#[test]
fn everything_runs() {
    let seen = Observed {
        java: [(1, line(GAME)), (2, line(LOGIN))].into(),
        ..seen(
            &[(8080, 3), (8081, 5), (3306, 4)],
            &[(7777, 1), (2106, 2), (3306, 4), (33060, 4)],
            &[(1, "java.exe"), (2, "JAVA.EXE"), (3, "llama-server.exe"), (4, "mariadbd.exe"), (5, "llama-server.exe")],
        )
    };
    let answers = Answers { chat: Some(Health::Ready), memory: Some(Health::Ready) };
    let run = decide(&seen, Models { chat: true, chat_starts: true, memory: true, memory_starts: true }, answers);
    assert_eq!(run.game_server.activity, Activity::Running);
    assert_eq!(run.login_server.activity, Activity::Running);
    for model in [&run.chat_model, &run.memory_model] {
        assert_eq!((model.service.activity, model.installed), (Activity::Running, true));
    }
    assert_eq!(run.database.activity, Activity::Running);
    assert_eq!(run.database.processes, ["mariadbd.exe"]);
    assert_eq!(run.database.ports, Some(vec![3306, 33060]));
}

#[test]
fn two_database_servers() {
    let listeners = [(3306, 4), (3307, 5), (135, 6)];
    let run = run(&seen(&listeners, &[], &[(4, "mysqld.exe"), (5, "mariadbd.exe"), (6, "svchost.exe")]));
    assert_eq!(run.database.processes, ["mariadbd.exe", "mysqld.exe"]);
    assert_eq!(run.database.ports, Some(vec![3306, 3307]));
}

#[test]
fn nothing_runs() {
    let run = run(&seen(&[(135, 9)], &[], &[(9, "svchost.exe"), (10, "java.exe")]));
    for service in [&run.game_server, &run.login_server, &run.chat_model.service, &run.memory_model.service] {
        assert_eq!((service.activity, &service.occupied_by), (Activity::Stopped, &None));
    }
    assert_eq!(run.database.activity, Activity::Stopped);
}

#[test]
fn port_of_another_program() {
    let run = run(&seen(&[(7777, 5), (8080, 1)], &[], &[(5, "nginx.exe"), (1, "java.exe")]));
    assert_eq!((run.game_server.activity, run.game_server.occupied_by.as_deref()), (Activity::Occupied, Some("nginx.exe")));
    let chat = &run.chat_model.service;
    assert_eq!((chat.activity, chat.occupied_by.as_deref()), (Activity::Occupied, Some("java.exe")));
}

#[test]
fn failed_calls_are_unknown_not_stopped() {
    let nothing = run(&Observed::default());
    assert_eq!((nothing.game_server.activity, nothing.database.activity), (Activity::Unknown, Activity::Unknown));

    // Names without ports.
    let portless = run(&Observed { processes: names(&[(4, "mysqld.exe")]), ..Observed::default() });
    assert_eq!(portless.game_server.activity, Activity::Unknown);
    assert_eq!((portless.database.activity, portless.database.ports), (Activity::Running, None));

    // Free ports without the names: a server may be loading.
    let free = Observed { processes: None, ..seen(&[], &[], &[]) };
    assert_eq!(both(&free), (Activity::Unknown, Activity::Unknown));

    // Half of the table: what is seen counts, what is not seen is unknown.
    let half = Observed { listeners_v4: None, ..seen(&[], &[(7777, 1)], &[(1, "java.exe")]) };
    assert_eq!(both(&half), (Activity::Running, Activity::Unknown));

    // A listener whose process has no name.
    assert_eq!(both(&seen(&[(7777, 77)], &[], &[])).0, Activity::Unknown);
    let nameless = Observed { processes: None, ..seen(&[(7777, 1)], &[], &[]) };
    assert_eq!(both(&nameless).0, Activity::Unknown);
}

#[test]
fn windows_shows_our_own_listeners() {
    let v4 = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
    let pid = std::process::id();
    let port = v4.local_addr().unwrap().port();
    assert!(win::listeners_v4().unwrap().contains(&(port, pid)));
    if let Ok(v6) = TcpListener::bind((Ipv6Addr::LOCALHOST, 0)) {
        let port = v6.local_addr().unwrap().port();
        assert!(win::listeners_v6().unwrap().contains(&(port, pid)));
    }
    let own = std::env::current_exe().unwrap().file_name().unwrap().to_string_lossy().into_owned();
    assert_eq!(win::process_names().unwrap().get(&pid), Some(&own));
}

#[test]
fn a_server_without_its_port_is_starting() {
    let two = [(1, line(GAME)), (2, line(LOGIN))];
    assert_eq!(both(&javas(&[], &two[..1])), (Activity::Starting, Activity::Stopped));
    assert_eq!(both(&javas(&[(2106, 2)], &two)), (Activity::Starting, Activity::Running));
    assert_eq!(both(&javas(&[(2106, 2), (7777, 1)], &two)), (Activity::Running, Activity::Running));
    // The process counts even when the port table is not seen.
    let blind = Observed { listeners_v4: None, ..javas(&[], &two[..1]) };
    assert_eq!(both(&blind), (Activity::Starting, Activity::Unknown));
}

#[test]
fn a_server_is_known_by_its_command_line() {
    for text in [
        GAME,
        // Quotes, letters, slashes, a full path with a space, no other arguments.
        r#"java -jar "C:\My Games\L2\libs\GameServer.jar""#,
        r#""C:\a b\JAVA.EXE" -JAR ../libs/gameserver.JAR"#,
        "java -jar GameServer.jar",
        r"java -jar ..\libs\GameServer.jar -Dx=1",
    ] {
        assert_eq!(both(&javas(&[], &[(1, line(text))])).0, Activity::Starting, "{text}");
    }
    for text in [
        VOICE,
        LOGIN,
        r"java -jar ..\libs\GameServer.jar.bak",
        r"java -jar ..\libs\OldGameServer.jar",
        r#"java -jar "C:\GameServer.jar\tool.jar""#,
        "java -Dname=GameServer.jar.txt -jar minecraft.jar",
        "",
    ] {
        assert_eq!(both(&javas(&[], &[(1, line(text))])).0, Activity::Stopped, "{text}");
    }
}

#[test]
fn another_java_on_the_port_is_not_the_server() {
    let seen = javas(&[(7777, 1)], &[(1, line(VOICE))]);
    let (game, _) = servers(&seen);
    assert_eq!((game.activity, game.occupied_by.as_deref()), (Activity::Occupied, Some("java.exe")));
    // A service of Windows: its command line is closed to us, its port is not.
    assert_eq!(both(&Observed { java: HashMap::new(), ..seen }).0, Activity::Running);
}

#[test]
fn a_java_that_hides_its_command_line_closes_the_start() {
    let never = || -> Option<u32> { panic!("asked for the session") };
    assert_eq!(both(&javas(&[], &[(1, Java::Hidden)])), (Activity::Unknown, Activity::Unknown));
    // What is seen for sure stays.
    let login = javas(&[(2106, 2)], &[(1, Java::Hidden), (2, line(LOGIN))]);
    assert_eq!(both(&login), (Activity::Unknown, Activity::Running));
    assert_eq!(both(&javas(&[], &[(1, Java::Hidden), (2, line(GAME))])), (Activity::Starting, Activity::Unknown));

    let denied = || Err(std::io::Error::from_raw_os_error(ERROR_ACCESS_DENIED.0 as i32));
    // Our own session or the one of another user of this computer, and a session Windows did not name.
    for session in [Some(1), Some(2), Some(7), None] {
        assert_eq!(java_of(denied(), || session), Some(Java::Hidden), "{session:?}");
    }
    // Only a service is surely no player.
    assert_eq!(java_of(denied(), || Some(0)), None);
    // Ended between the list and the question: it is not there, and nothing is in doubt.
    assert_eq!(java_of(Ok(None), never), None);
    assert_eq!(java_of(Ok(Some(GAME.to_string())), never), Some(line(GAME)));
}

#[test]
fn a_model_is_what_it_answers() {
    let seen = seen(&[(8080, 1), (8081, 2)], &[], &[(1, "llama-server.exe"), (2, "nginx.exe")]);
    assert!(seen.model_listens(8080) && !seen.model_listens(8081));
    for (health, activity) in [
        (Some(Health::Ready), Activity::Running),
        (Some(Health::Loading), Activity::Starting),
        (Some(Health::Silent), Activity::Silent),
        (None, Activity::Silent),
    ] {
        let installed = Models { chat: true, chat_starts: true, memory: false, memory_starts: false };
        let run = decide(&seen, installed, Answers { chat: health, memory: None });
        assert_eq!((run.chat_model.service.activity, run.chat_model.installed), (activity, true));
        assert_eq!((run.memory_model.service.activity, run.memory_model.installed), (Activity::Occupied, false));
    }
}

/// A model that start_llm.bat will not start is "switched off" while it is not seen at work.
#[test]
fn a_model_that_will_not_start_is_switched_off() {
    let both = [(8080, 1), (8081, 2)];
    let models = seen(&both, &[], &[(1, "llama-server.exe"), (2, "llama-server.exe")]);
    let taken = seen(&both, &[], &[(1, "nginx.exe"), (2, "nginx.exe")]);
    let nameless = seen(&both, &[], &[]);
    let unasked = Observed { listeners_v6: None, ..seen(&[], &[], &[]) };
    let empty = seen(&[], &[], &[]);
    // (what Windows shows, what the models answer, activity, switched off when it will not start)
    let cases = [
        (&models, Some(Health::Ready), Activity::Running, false),
        (&models, Some(Health::Loading), Activity::Starting, false),
        (&models, Some(Health::Silent), Activity::Silent, false),
        (&models, None, Activity::Silent, false),
        (&empty, None, Activity::Stopped, true),
        (&taken, None, Activity::Occupied, true),
        (&nameless, None, Activity::Unknown, true),
        (&unasked, None, Activity::Unknown, true),
    ];
    for (seen, health, activity, off) in cases {
        for (installed, starts) in [(false, false), (true, false), (true, true)] {
            let files = Models { chat: installed, chat_starts: starts, memory: installed, memory_starts: starts };
            let run = decide(seen, files, Answers { chat: health, memory: health });
            let (memory, chat) = (&run.memory_model, &run.chat_model);
            let case = format!("{activity:?}, installed {installed}, starts {starts}");
            assert_eq!((memory.service.activity, memory.installed), (activity, installed), "{case}");
            assert_eq!(memory.switched_off, off && !starts, "{case}");
            // A chat model that is not installed is "not installed", and only one that is there can be off.
            assert_eq!((chat.service.activity, chat.switched_off), (activity, off && installed && !starts), "{case}");
        }
    }
    let json = serde_json::to_value(run(&empty).memory_model).unwrap();
    assert_eq!(json["switchedOff"], true);
}

/// One start of a program at the wrong moment must not cost the check the sessions of all the processes.
#[test]
fn a_list_that_changes_is_asked_for_again() {
    let asked = |answers: &[u32]| {
        let mut calls = 0;
        let end = win::while_it_changes(|| {
            let code = answers[calls.min(answers.len() - 1)];
            calls += 1;
            if code == 0 { Ok(()) } else { Err(windows::core::HRESULT::from_win32(code).into()) }
        });
        (end.is_ok(), calls)
    };
    assert_eq!(asked(&[0]), (true, 1));
    assert_eq!(asked(&[24, 24, 0]), (true, 3));
    // Access denied: another try gives the same.
    assert_eq!(asked(&[5, 0]), (false, 1));
    assert_eq!(asked(&[24, 5, 0]), (false, 2));
    assert_eq!(asked(&[24]), (false, 8), "not for ever");
}

#[test]
fn windows_gives_the_command_line() {
    let own = win::command_line(std::process::id()).unwrap().unwrap();
    for argument in std::env::args() {
        assert!(own.contains(&argument), "{argument} is not in {own}");
    }
    let mut command = Command::new("cmd.exe");
    command.args(["/d", "/k", "rem", r"C:\a b\GameServer.jar"]).stdin(Stdio::piped()).stdout(Stdio::null());
    let mut child = command.spawn().unwrap();
    let text = win::command_line(child.id()).unwrap().unwrap();
    assert!(text.ends_with(r#""C:\a b\GameServer.jar""#), "{text}");
    let ours = win::session_of(std::process::id());
    assert!(ours.is_some() && win::session_of(child.id()) == ours);
    // It ends with its input. We still hold it, so Windows still opens it.
    drop(child.stdin.take());
    child.wait().unwrap();
    assert_eq!(win::command_line(child.id()).unwrap(), None);
    // A pid that cannot be: they are multiples of four.
    assert_eq!(win::command_line(u32::MAX - 6).unwrap(), None);
    // The system itself is closed to us, and its session is known all the same: so it is with every service of Windows.
    assert!(win::command_line(4).is_err());
    assert_eq!(win::session_of(4), Some(0));
    assert_eq!(win::session_of(u32::MAX - 6), None);
    let program = win::program_path(std::process::id()).unwrap();
    assert!(win::lies_in(&program, std::env::current_exe().unwrap().parent().unwrap()), "{}", program.display());
    assert_eq!(win::program_path(4), None);
    assert_eq!(win::program_path(u32::MAX - 6), None);
}

/// Only looks at this computer, whatever runs here.
#[test]
fn a_real_look_is_quick() {
    let started = Instant::now();
    let seen = observe();
    let took = started.elapsed();
    assert!(took < Duration::from_secs(1), "{took:?}");
    assert!(seen.processes.is_some() && seen.listeners_v4.is_some());
    let hidden = seen.java.values().filter(|java| **java == Java::Hidden).count();
    println!("look: {took:?}, java.exe: {}, hidden: {hidden}", seen.java.len());
}

#[test]
fn the_process_of_the_game_server() {
    let two = [(1, line(GAME)), (2, line(LOGIN)), (3, line(VOICE))];
    let seen = game(&javas(&[(2106, 2)], &two));
    assert_eq!((seen.activity, seen.pids), (Activity::Starting, vec![1]));
    let seen = game(&javas(&[(2106, 2), (7777, 1)], &two));
    assert_eq!((seen.activity, seen.pids), (Activity::Running, vec![1]));
    // Known by the port alone.
    let seen = game(&javas(&[(7777, 9)], &[(9, Java::Hidden)]));
    assert_eq!((seen.activity, seen.pids), (Activity::Running, vec![9]));
    let seen = game(&javas(&[], &two[1..]));
    assert_eq!((seen.activity, seen.pids), (Activity::Stopped, vec![]));
}
