// The part `world` of the answers of AiConsoleWorld.java, whose world it is, and the loop of the start file.

use std::path::Path;

use serde_json::{json, Value};

use super::TempDir;
use crate::world_part::{has_restart_loop, refusal, said, same_home, starts_again, By, Kind, Phase, Said, WorldPart};

const SERVER: &str = include_str!("../../../../../src/aibots/AiConsoleWorld.java");

fn part(phase: Value, kind: Value, by: Value, left: i64) -> Value {
    json!({ "stop": true, "why": null, "home": r"D:\Game\server\game", "phase": phase, "kind": kind, "by": by, "left": left, "players": 1 })
}

fn read(part: Value) -> Said {
    said(json!({ "ok": true, "error": null, "world": part }).to_string().as_bytes())
}

#[test]
fn every_phase_of_the_server() {
    let world = |phase, kind, by, left| {
        Said::World(WorldPart { home: r"D:\Game\server\game".to_string(), phase, kind, by, left })
    };
    let cases = [
        (part(json!("up"), Value::Null, Value::Null, 0), world(Phase::Up, None, None, 0)),
        (part(json!("countdown"), json!("stop"), json!("console"), 30), world(Phase::Countdown, Some(Kind::Stop), Some(By::Console), 30)),
        (part(json!("countdown"), json!("restart"), json!("other"), 5), world(Phase::Countdown, Some(Kind::Restart), Some(By::Other), 5)),
        (part(json!("saving"), json!("stop"), json!("other"), 0), world(Phase::Saving, Some(Kind::Stop), Some(By::Other), 0)),
        (part(json!("cancelling"), Value::Null, json!("console"), 12), world(Phase::Cancelling, None, Some(By::Console), 12)),
        (part(json!("broken"), Value::Null, Value::Null, 0), world(Phase::Broken, None, None, 0)),
        (part(json!("up"), Value::Null, Value::Null, -3), world(Phase::Up, None, None, 0)),
    ];
    for (part, expected) in cases {
        assert_eq!(read(part.clone()), expected, "{part}");
    }
    // The words of the server itself.
    for word in ["cancelling", "saving", "countdown", "broken", "up", "restart", "stop", "console", "other"] {
        assert!(SERVER.contains(&format!("\"{word}\"")), "AiConsoleWorld.java says {word} no more");
    }
    for name in ["stop", "why", "home", "phase", "kind", "by", "left"] {
        assert!(SERVER.contains(&format!("m.put(\"{name}\", ")), "AiConsoleWorld.java has no field {name}");
    }
    assert!(SERVER.contains("static final int LEFT_MIN = 2;"), "sleep_view.rs: CANCEL_FROM");
}

#[test]
fn what_is_not_a_world_to_follow() {
    assert_eq!(said(br#"{"settings":[]}"#), Said::NotServed);
    let blind = json!({ "stop": false, "why": "why not", "home": "H", "phase": null, "kind": null, "by": null, "left": 0, "players": 0 });
    assert_eq!(read(blind), Said::Blind { home: "H".to_string(), why: Some("why not".to_string()) });
    let mut no_home = part(json!("up"), Value::Null, Value::Null, 0);
    no_home.as_object_mut().unwrap().remove("home");
    let strange = [
        // The state failed on the server.
        Value::Null,
        no_home,
        part(json!("dreaming"), Value::Null, Value::Null, 0),
        part(Value::Null, Value::Null, Value::Null, 0),
        part(json!("countdown"), Value::Null, json!("console"), 30),
        part(json!("saving"), json!("sleep"), json!("console"), 0),
        json!([]),
    ];
    for one in strange {
        assert_eq!(read(one.clone()), Said::NotUnderstood, "{one}");
    }
    assert_eq!(said(b"<html>"), Said::NotUnderstood);
    assert_eq!(said(b"[]"), Said::NotUnderstood);
    assert_eq!(refusal(json!({ "ok": false, "error": "поздно" }).to_string().as_bytes()).as_deref(), Some("поздно"));
    assert_eq!(refusal(br#"{"ok":true,"error":null}"#), None);
    assert_eq!(refusal(b"no"), None);
}

#[test]
fn whose_world_it_is() {
    let root = Path::new(r"D:\Игра L2");
    for home in [r"D:\Игра L2\server\game", r"d:\игра l2\SERVER\game\", "D:/Игра L2/server/game", "D:/Игра L2/server/game/"] {
        assert!(same_home(home, root), "{home}");
        assert!(same_home(home, Path::new(r"d:\ИГРА l2\")), "{home}");
    }
    for home in [r"D:\Игра L2Test\server\game", r"D:\Игра L2", r"E:\Игра L2\server\game", r"D:\Игра L2\server\game\data", ""] {
        assert!(!same_home(home, root), "{home}");
    }
}

#[test]
fn the_loop_of_the_start_file() {
    for text in [
        "@echo off\r\n:start\r\njava -jar x.jar\r\nif %ERRORLEVEL%==2 goto start\r\npause\r\n",
        "if errorlevel 2 goto again",
        "  IF \"%ErrorLevel%\" == \"2\" GOTO :start",
    ] {
        assert!(starts_again(text), "{text}");
    }
    for text in ["", "goto start\r\nif %ERRORLEVEL%==2 pause", "rem if %ERRORLEVEL%==2 goto start", ":: if %ERRORLEVEL%==2 goto start", "if %ERRORLEVEL%==12 goto start"] {
        assert!(!starts_again(text), "{text}");
    }
    let temp = TempDir::new();
    assert!(!has_restart_loop(temp.path()));
    // A comment in the code page of the console before it.
    temp.file(r"run\game.bat", [b"rem \xE0\xF1\r\n".as_slice(), b"if %ERRORLEVEL%==2 goto start\r\n"].concat());
    assert!(has_restart_loop(temp.path()));
}
