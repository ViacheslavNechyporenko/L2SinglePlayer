// What the launcher takes of the answers of AiConsole: the rows of the settings and the parts of the closed list of the state, and
// {ok, error} of a write. Then the actions of world_action.rs: what each one sends, what is never sent, that the key of the cloud is
// told nowhere, and the protocol on the stand-in Windows.

use std::sync::mpsc;
use std::sync::Mutex;
use std::time::Duration;

use serde_json::{json, Value};

use super::author_pages_tests::every_action;
use super::author_settings_tests::{answer as http, make_world, state_of as state_body, INI};
use super::start_tests::{Scene, MAP_PORT};
use crate::author_settings::{Outcome, ScreenState};
use crate::local_http::{bytes_of, Answer, HttpError};
use crate::module_api::{
    acted_of, read_state, state_of, write_setting, written_of, ServerSetting, State, Written, NOTE_MAX, PARTS, READ_LIMIT,
    REFUSAL_MAX, ROWS_MAX, WRITE_LIMIT,
};
use crate::world_action::{ActionAnswer, WorldAction, CLOUD_LIMIT, KEY_LIMIT, NAME_MAX, SECRET_MAX, VALUES_MAX};

fn answer(body: serde_json::Value) -> Answer {
    Answer { status: 200, body: body.to_string().into_bytes() }
}

fn row(key: &str, value: &str) -> serde_json::Value {
    json!({ "key": key, "value": value, "note": "# a comment", "group": "Общие", "tab": "server", "kind": "bool", "choices": null })
}

#[test]
fn the_requests() {
    let state = read_state(8787);
    assert_eq!((state.port, state.post, state.path, state.limit), (8787, false, "/api/ai/state", READ_LIMIT));
    assert!(state.headers.is_empty() && state.body.is_none());
    let write = write_setting(8787, "PkPlayers", "any");
    assert_eq!((write.post, write.path, write.limit), (true, "/api/ai/settings", WRITE_LIMIT));
    assert!(write.headers.contains(&("X-AiMap", "1".to_string())));
    assert_eq!(write.body.as_deref(), Some(r#"{"key":"PkPlayers","value":"any"}"#));
}

#[test]
fn the_settings_and_the_parts_of_the_list_are_taken() {
    let body = json!({
        "voice": { "lastHeard": "words", "queue": 1 },
        "cloud": { "key": "sk-never", "keySet": true, "ini": { "CloudEnabled": "true" } },
        "settings": [row("GmShop", "true"), row("ChatLaneJobs", "")],
        "traders": [1, 2, 3],
        "signs": null,
        "passwords": "hush",
    });
    let State::Settings(rows, parts) = state_of(&answer(body)) else { panic!() };
    // As the server gives them; null stays null, a part outside the list and the key of the cloud are gone.
    let expected = json!({
        "voice": { "lastHeard": "words", "queue": 1 },
        "cloud": { "keySet": true, "keyReason": null, "ini": { "CloudEnabled": "true" } },
        "traders": [1, 2, 3],
        "signs": null,
    });
    assert_eq!(Value::Object(parts), expected);
    assert_eq!(rows.len(), 2);
    assert_eq!(
        rows[0],
        ServerSetting {
            key: "GmShop".to_string(),
            value: "true".to_string(),
            note: "# a comment".to_string(),
            tab: Some("server".to_string()),
            kind: "bool".to_string(),
            choices: Vec::new(),
        }
    );
    assert_eq!(rows[1].value, "");
}

#[test]
fn of_the_key_of_the_cloud_only_whether_it_is_there() {
    let cloud_of = |cloud: Value| {
        let State::Settings(_, parts) = state_of(&answer(json!({ "settings": [], "cloud": cloud }))) else { panic!() };
        parts.get("cloud").cloned()
    };
    assert_eq!(cloud_of(json!({ "key": "\u{437}адан", "keySet": true })), Some(json!({ "keySet": true, "keyReason": null })));
    let unset = Some(json!({ "keySet": false, "keyReason": null }));
    assert_eq!(cloud_of(json!({ "key": { "value": "sk-never" } })), unset);
    // Why a saved key is of no use is told; what may be a key is not.
    let why = "ключ сохранён для другого адреса (https://api.example.com)";
    assert_eq!(cloud_of(json!({ "key": why, "keySet": false })), Some(json!({ "keySet": false, "keyReason": why })));
    for key in ["sk-never", "two words", "ключ sk-never", "ключ не задан"] {
        assert_eq!(cloud_of(json!({ "key": key, "keySet": false })), unset, "{key}");
    }
    // Something else under the name: only yes or no may stand there.
    assert_eq!(cloud_of(json!({ "keySet": "sk-never" })), unset);
    assert_eq!(cloud_of(Value::Null), Some(Value::Null));
    assert_eq!(cloud_of(json!("sk-never")), None);
    assert!(PARTS.contains(&"cloud") && !PARTS.contains(&"settings"));
}

#[test]
fn the_part_null_absent_or_not_a_list() {
    assert_eq!(state_of(&answer(json!({ "settings": null, "voice": {} }))), State::NoSettings);
    assert_eq!(state_of(&answer(json!({ "voice": {} }))), State::NotServed);
    assert_eq!(state_of(&answer(json!({ "settings": {} }))), State::NotUnderstood);
    assert_eq!(state_of(&answer(json!([1, 2]))), State::NotUnderstood);
    // serde reads a struct from a list too: a list is no answer of the console.
    assert_eq!(state_of(&answer(json!([]))), State::NotUnderstood);
    assert_eq!(state_of(&answer(json!([null]))), State::NotUnderstood);
    assert_eq!(state_of(&Answer { status: 200, body: b"<html>".to_vec() }), State::NotUnderstood);
    assert_eq!(state_of(&answer(json!({ "settings": [] }))), State::Settings(Vec::new(), Default::default()));
}

#[test]
fn one_bad_row_and_nothing_is_taken() {
    let bad_rows = [
        json!({ "value": "1", "kind": "number" }),
        json!({ "key": "", "value": "1", "kind": "number" }),
        json!({ "key": "Two words", "value": "1", "kind": "number" }),
        json!({ "key": "A\nB", "value": "1", "kind": "number" }),
        json!({ "key": "A", "value": 1, "kind": "number" }),
        json!({ "key": "A", "value": null, "kind": "number" }),
        json!({ "key": "A", "value": "1" }),
        json!({ "key": "A", "value": "1", "kind": "choice", "choices": [1] }),
        json!({ "key": "A", "value": "1", "kind": "choice", "choices": "never" }),
        json!({ "key": "A", "value": "1", "kind": "number", "note": 5 }),
        json!({ "key": "A", "value": "1", "kind": "number", "tab": ["ai"] }),
        json!({ "key": "K".repeat(101), "value": "1", "kind": "number" }),
        json!("GmShop"),
    ];
    for bad in bad_rows {
        let body = json!({ "settings": [row("GmShop", "true"), bad.clone()] });
        assert_eq!(state_of(&answer(body)), State::NotUnderstood, "{bad}");
    }
}

#[test]
fn a_key_twice_or_too_many_rows() {
    let body = json!({ "settings": [row("GmShop", "true"), row("gmshop", "false")] });
    assert_eq!(state_of(&answer(body)), State::NotUnderstood);
    let many: Vec<_> = (0..=ROWS_MAX).map(|n| row(&format!("Key{n}"), "1")).collect();
    assert_eq!(state_of(&answer(json!({ "settings": many }))), State::NotUnderstood);
    let enough: Vec<_> = (0..ROWS_MAX).map(|n| row(&format!("Key{n}"), "1")).collect();
    assert!(matches!(state_of(&answer(json!({ "settings": enough }))), State::Settings(rows, _) if rows.len() == ROWS_MAX));
}

#[test]
fn the_note_is_cut_and_may_be_absent() {
    let body = json!({ "settings": [
        { "key": "Long", "value": "1", "kind": "number", "note": "ё".repeat(NOTE_MAX + 5) },
        { "key": "Bare", "value": "x", "kind": "text" },
    ] });
    let State::Settings(rows, _) = state_of(&answer(body)) else { panic!() };
    assert_eq!(rows[0].note.chars().count(), NOTE_MAX + 1);
    assert!(rows[0].note.ends_with('…'));
    assert_eq!((rows[1].note.as_str(), rows[1].tab.as_deref()), ("", None));
}

#[test]
fn the_choices_as_the_server_gives_them() {
    let body = json!({ "settings": [
        { "key": "PkPlayers", "value": "grudge", "kind": "choice", "tab": "bots", "choices": ["never", "grudge", "any"] },
    ] });
    let State::Settings(rows, _) = state_of(&answer(body)) else { panic!() };
    assert_eq!(rows[0].choices, ["never", "grudge", "any"]);
}

#[test]
fn the_answer_of_a_write() {
    assert_eq!(written_of(&answer(json!({ "ok": true, "error": null }))), Written::Saved);
    assert_eq!(written_of(&answer(json!({ "ok": true }))), Written::Saved);
    let refused = written_of(&answer(json!({ "ok": false, "error": "одна строка до 200 знаков" })));
    assert_eq!(refused, Written::Refused("одна строка до 200 знаков".to_string()));
    assert_eq!(written_of(&answer(json!({ "ok": false, "error": null }))), Written::Refused(String::new()));
    let Written::Refused(long) = written_of(&answer(json!({ "ok": false, "error": "x".repeat(REFUSAL_MAX * 3) }))) else {
        panic!()
    };
    assert_eq!(long.chars().count(), REFUSAL_MAX + 1);
    for body in [json!({ "ok": "yes" }), json!({ "error": "x" }), json!([true])] {
        assert_eq!(written_of(&answer(body)), Written::NotUnderstood);
    }
    assert_eq!(written_of(&Answer { status: 200, body: b"ok".to_vec() }), Written::NotUnderstood);
}

// ------------------------------------------------------------------------------------------------------------------ the actions

#[test]
fn what_every_action_sends() {
    let bodies = [
        ("/api/ai/bots", json!({})),
        ("/api/ai/bots/set", json!({ "name": "Orard", "cloud": true })),
        ("/api/ai/bots/set", json!({ "name": "Orard", "lead": false })),
        ("/api/ai/bots/set", json!({ "all": false })),
        ("/api/ai/cloud/settings", json!({ "CloudEnabled": "true" })),
        ("/api/ai/cloud/key", json!({ "key": "sk-test-1" })),
        ("/api/ai/cloud/key", json!({ "clear": true })),
        ("/api/ai/cloud/test", json!({ "strong": true })),
        ("/api/ai/cloud/models", json!({})),
        ("/api/ai/cloud/usage/reset", json!({})),
        ("/api/ai/modes", json!({ "powers": true })),
        ("/api/ai/companions/release", json!({ "name": "Claude" })),
        ("/api/ai/puppets/release", json!({ "owner": "Kain", "name": "Gremlin" })),
        ("/api/ai/agent", json!({ "act": "approve", "kind": "raid", "id": 25001 })),
        ("/api/ai/agent", json!({ "act": "quest", "id": 101 })),
        ("/api/ai/traders", json!({ "op": "price", "id": 1865, "price": "100" })),
        ("/api/ai/traders", json!({ "op": "add", "id": 1865 })),
        ("/api/ai/signs/open", json!({})),
        ("/api/ai/signs/next", json!({})),
        ("/api/ai/crystals/reload", json!({})),
        ("/api/ai/world/stop", json!({})),
        ("/api/ai/world/restart", json!({})),
        ("/api/ai/world/cancel", json!({})),
    ];
    let actions = every_action();
    assert_eq!(actions.len(), bodies.len());
    for (asked, (path, body)) in actions.into_iter().zip(bodies) {
        let request = WorldAction::of(asked.clone()).unwrap().request(MAP_PORT);
        assert_eq!((request.port, request.post, request.path), (MAP_PORT, true, path), "{asked}");
        assert!(request.headers.contains(&("X-AiMap", "1".to_string())));
        assert_eq!(serde_json::from_str::<Value>(request.body.as_deref().unwrap()).unwrap(), body, "{asked}");
        let limit = match path {
            "/api/ai/cloud/test" | "/api/ai/cloud/models" => CLOUD_LIMIT,
            "/api/ai/cloud/key" => KEY_LIMIT,
            _ => WRITE_LIMIT,
        };
        assert_eq!(request.limit, limit, "{asked}");
    }
    // The server waits for the cloud up to 120 seconds and 5 for the connection.
    assert!(CLOUD_LIMIT > Duration::from_secs(125));
    // It encrypts the key up to 15 seconds, and may wait for another such run first.
    assert!(KEY_LIMIT > Duration::from_secs(30));
    // A guide of a quest is the usual one; every word of an act and of an operation as the server reads it.
    let body = |asked: Value| WorldAction::of(asked).unwrap().request(1).body.unwrap();
    assert_eq!(body(json!({ "kind": "agent", "act": "again", "id": 5 })), r#"{"act":"again","id":5,"kind":"quest"}"#);
    for op in ["on", "off", "auto", "remove"] {
        assert_eq!(body(json!({ "kind": "trader", "op": op, "id": 7 })), format!(r#"{{"id":7,"op":"{op}"}}"#));
    }
}

#[test]
fn what_is_not_sent() {
    let long = "я".repeat(NAME_MAX + 1);
    let many: Value = (0..=VALUES_MAX).map(|n| (format!("CloudKey{n}"), json!("1"))).collect::<serde_json::Map<_, _>>().into();
    let settings = |values: Value| json!({ "kind": "cloudSettings", "values": values });
    let puppet = |owner: &str, name: &str| json!({ "kind": "puppetRelease", "owner": owner, "name": name });
    let trader = |op: &str, price: Value| json!({ "kind": "trader", "op": op, "id": 1865, "price": price });
    let refused = [
        // Not of the list, another shape, a path of the page's own.
        json!({ "kind": "wipe" }),
        json!({ "kind": "Bots" }),
        json!({}),
        json!("bots"),
        json!({ "kind": "botCloud", "name": "Orard" }),
        json!({ "kind": "botCloud", "name": "Orard", "cloud": "yes" }),
        json!({ "kind": "botCloud", "name": "Orard", "cloud": true, "path": "/api/ai/modes" }),
        // The sleep and the restart have commands of their own: only there is it checked whose world answers.
        json!({ "kind": "worldStop" }),
        json!({ "kind": "worldRestart" }),
        json!({ "kind": "worldCancel" }),
        // Without a name the server lets every animated NPC of the owner go.
        puppet("Kain", ""),
        puppet("Kain", "  "),
        puppet("Kain", "\u{a0}"),
        puppet("", "Gremlin"),
        json!({ "kind": "puppetRelease", "owner": "Kain" }),
        json!({ "kind": "companionRelease", "name": " " }),
        json!({ "kind": "companionRelease", "name": "Cla\nude" }),
        json!({ "kind": "botLead", "name": long, "lead": true }),
        // The settings: only the keys of the cloud, one line each.
        settings(json!({})),
        settings(json!({ "GmShop": "false" })),
        settings(json!({ "Cloud": "1" })),
        settings(json!({ "Cloud Model": "1" })),
        settings(json!({ "CloudModel": "a\nGmShop = false" })),
        settings(json!({ "CloudModel": "x".repeat(201) })),
        settings(json!({ "CloudEnabled": true })),
        settings(many),
        // A number, not of Java's int, not whole; a price only where it belongs.
        json!({ "kind": "agent", "act": "approve", "id": 2147483648u32 }),
        json!({ "kind": "agent", "act": "approve", "id": -1 }),
        json!({ "kind": "agent", "act": "approve", "id": 1.5 }),
        json!({ "kind": "agent", "act": "delete", "id": 1 }),
        json!({ "kind": "agent", "act": "approve", "guide": "epic", "id": 1 }),
        json!({ "kind": "trader", "op": "price", "id": 1865 }),
        trader("price", json!("")),
        trader("price", json!("-5")),
        trader("price", json!("1.5")),
        trader("price", json!("12345678901")),
        trader("price", json!(100)),
        trader("on", json!("100")),
        trader("give", Value::Null),
    ];
    let (world, _) = make_world(Scene::WorksWithPages, INI);
    for asked in refused {
        assert_eq!(world.inspector.world_action(asked.clone()), Err("notAnAction".to_string()), "{asked}");
    }
    for key in ["", "  ", "two words", "ключ", "a\nb", "a\u{7f}", "k".repeat(SECRET_MAX + 1).as_str()] {
        let asked = json!({ "kind": "cloudKey", "key": key });
        assert_eq!(world.inspector.world_action(asked), Err("notAnAction".to_string()), "{key:?}");
    }
    assert!(world.requests().is_empty(), "nothing reached the network, not even a look");
}

#[test]
fn the_longest_settings_of_the_cloud_fit_into_a_request() {
    let name = |n: usize| format!("Cloud{}{n:02}", "K".repeat(90));
    let values: serde_json::Map<_, _> = (0..VALUES_MAX).map(|n| (name(n), json!("€".repeat(200)))).collect();
    let action = WorldAction::of(json!({ "kind": "cloudSettings", "values": values })).unwrap();
    assert!(bytes_of(&action.request(MAP_PORT)).is_ok());
}

const SECRET: &str = "sk-ant-very-secret-0123456789";

fn key_action() -> Value {
    json!({ "kind": "cloudKey", "key": format!(" {SECRET} ") })
}

#[test]
fn the_key_of_the_cloud_is_told_nowhere() {
    let action = WorldAction::of(key_action()).unwrap();
    let request = action.request(MAP_PORT);
    // It is sent, cut as the server cuts it, and no Debug says it.
    assert_eq!(request.body.as_deref(), Some(format!(r#"{{"key":"{SECRET}"}}"#).as_str()));
    let shown = format!("{action:?} {request:?} {request:#?}");
    assert!(shown.contains("***") && !shown.contains(SECRET) && !shown.contains("secret"), "{shown}");
    assert!(!format!("{:?}", answer(json!({ "ok": false, "error": SECRET }))).contains("secret"));
    // A key in a wrong place: the reason does not quote it.
    let (world, _) = make_world(Scene::WorksWithPages, INI);
    let wrong = [
        json!({ "kind": "cloudKey", "key": [SECRET] }),
        json!({ "kind": "cloudKey", "key": SECRET, "more": SECRET }),
        json!({ "kind": SECRET }),
        json!({ "kind": "cloudSettings", "values": SECRET }),
        json!({ "kind": "cloudKey", "key": format!("{SECRET} {SECRET}") }),
    ];
    for asked in wrong {
        assert_eq!(world.inspector.world_action(asked), Err("notAnAction".to_string()));
    }
    assert!(world.requests().is_empty());
}

#[test]
fn an_answer_that_says_the_key_does_not_reach_the_page() {
    let answers = [
        json!({ "ok": false, "error": format!("the key {SECRET} is bad") }),
        json!({ "ok": false, "error": null, "line": format!("401: {SECRET}") }),
        json!({ "ok": true, "error": format!("saved {SECRET}") }),
        json!({ "ok": true, "seen": { "deep": [1, { "key": SECRET }] } }),
        json!({ "ok": true, format!("name {SECRET}"): 1 }),
    ];
    for body in answers {
        let (world, module) = make_world(Scene::WorksWithPages, INI);
        let ok = body["ok"] == true;
        world.windows.api_does(move |request| if request.post { http(200, &body.to_string()) } else { module.answer(request) });
        let got = world.inspector.world_action(key_action()).unwrap();
        let outcome = if ok { Outcome::Saved } else { Outcome::Refused { text: String::new() } };
        assert_eq!(got, ActionAnswer { outcome, warning: None, data: None });
        let page = serde_json::to_string(&got).unwrap() + &format!("{got:?}");
        assert!(!page.contains("secret"), "{page}");
    }
    // JSON writes a character in more than one way: what is compared is the text it means.
    let escaped = Answer { status: 200, body: br#"{"ok":false,"error":"\u0073k-1 is bad"}"#.to_vec() };
    assert_eq!(acted_of(&escaped, Some("sk-1")).written, Written::Refused(String::new()));
    assert_eq!(acted_of(&escaped, None).written, Written::Refused("sk-1 is bad".to_string()));
}

#[test]
fn the_answers_of_the_actions() {
    let acted = |body: Value| acted_of(&answer(body), None);
    let data = |body: Value| Some(body.as_object().unwrap().clone());
    let models = acted(json!({ "ok": true, "models": ["a", "b"] }));
    assert_eq!((models.written, models.warning, models.data), (Written::Saved, None, data(json!({ "models": ["a", "b"] }))));
    // Done, and nothing more to say.
    let done = acted(json!({ "ok": true, "error": null }));
    assert_eq!((done.written, done.warning, done.data), (Written::Saved, None, None));
    // The list of the crystals was read again with an error: done, and the error is not lost.
    let crystals = acted(json!({ "ok": true, "error": "crystals.json is broken", "crystals": { "listed": 0 } }));
    assert_eq!(crystals.written, Written::Saved);
    assert_eq!(crystals.warning.as_deref(), Some("crystals.json is broken"));
    assert_eq!(crystals.data, data(json!({ "crystals": { "listed": 0 } })));
    // The test of the cloud refuses with a line, without an error.
    let test = acted(json!({ "ok": false, "error": null, "line": "Не готово: ключ не задан" }));
    assert_eq!(test.written, Written::Refused("Не готово: ключ не задан".to_string()));
    assert_eq!(test.data, data(json!({ "line": "Не готово: ключ не задан" })));
    let both = acted(json!({ "ok": false, "error": "the error", "line": "the line" }));
    assert_eq!(both.written, Written::Refused("the error".to_string()));
    let long = acted(json!({ "ok": false, "line": "x".repeat(REFUSAL_MAX * 2) }));
    assert!(matches!(long.written, Written::Refused(text) if text.chars().count() == REFUSAL_MAX + 1));
    for body in [json!([true]), json!({ "models": [] }), json!({ "ok": "yes" }), json!({ "ok": true, "error": 5 })] {
        assert_eq!(acted(body).written, Written::NotUnderstood);
    }
}

#[test]
fn an_action_on_a_live_world() {
    let (world, module) = make_world(Scene::WorksWithPages, INI);
    world.windows.api_does(move |request| {
        if request.post { http(200, r#"{"ok":true,"error":null,"powers":true}"#) } else { module.answer(request) }
    });
    let powers = || world.inspector.world_action(json!({ "kind": "powers", "on": true })).unwrap();
    let got = powers();
    assert_eq!((got.outcome, got.data.unwrap()["powers"].clone()), (Outcome::Saved, json!(true)));
    // Nothing remembered - a look at the server first; then only the action.
    assert_eq!(world.requests().iter().map(|request| request.post).collect::<Vec<_>>(), [false, true]);
    powers();
    assert_eq!(world.requests().len(), 3);
}

#[test]
fn an_action_goes_only_to_the_server_of_this_folder() {
    let action = || json!({ "kind": "usageReset" });
    for (scene, looks) in [(Scene::Nothing, 0), (Scene::Works, 0), (Scene::PagesTaken, 0), (Scene::GameLoads, 0)] {
        let (world, _) = make_world(scene, INI);
        assert_eq!(world.inspector.world_action(action()), Ok(ActionAnswer::plain(Outcome::Closed)));
        assert_eq!(world.requests().len(), looks);
    }
    let (world, _) = make_world(Scene::WorksWithPages, INI);
    world.windows.api_does(|_| http(200, &state_body("GmShop = false\r\n")));
    assert_eq!(world.inspector.world_action(action()), Ok(ActionAnswer::plain(Outcome::Foreign)));
    assert!(world.requests().iter().all(|request| !request.post));
    let (world, _) = make_world(Scene::WorksWithPages, INI);
    world.windows.api_does(|_| http(404, "{}"));
    assert_eq!(world.inspector.world_action(action()), Ok(ActionAnswer::plain(Outcome::Failed)));
    assert!(world.requests().iter().all(|request| !request.post));
}

/// How an action ends without an answer of the console.
type Lost = fn() -> Result<Answer, HttpError>;

#[test]
fn an_action_without_an_answer() {
    let cases: [(Lost, Outcome); 6] = [
        (|| Err(HttpError::Refused), Outcome::Closed),
        (|| Err(HttpError::NotConnected), Outcome::NotSent),
        (|| Err(HttpError::TimedOut), Outcome::Unknown),
        (|| http(200, "<html>"), Outcome::Unknown),
        (|| http(500, ""), Outcome::Unknown),
        (|| http(403, "forbidden"), Outcome::Failed),
    ];
    for (post, outcome) in cases {
        let (world, module) = make_world(Scene::WorksWithPages, INI);
        world.windows.api_does(move |request| if request.post { post() } else { module.answer(request) });
        let got = world.inspector.world_action(json!({ "kind": "signsNext" })).unwrap();
        assert_eq!(got, ActionAnswer::plain(outcome));
    }
}

#[test]
fn a_long_test_of_the_cloud_stops_neither_the_settings_nor_waits_for_a_second_action() {
    let (world, module) = make_world(Scene::WorksWithPages, INI);
    let (began, seen) = mpsc::channel();
    let (finish, wait) = mpsc::channel::<()>();
    let wait = Mutex::new(wait);
    world.windows.api_does(move |request| {
        if request.path != "/api/ai/cloud/test" {
            return module.answer(request);
        }
        began.send(()).unwrap();
        wait.lock().unwrap().recv_timeout(Duration::from_secs(20)).unwrap();
        http(200, r#"{"ok":true,"error":null,"line":"OK: готово"}"#)
    });
    std::thread::scope(|scope| {
        let inspector = &world.inspector;
        let test = scope.spawn(move || inspector.world_action(json!({ "kind": "cloudTest", "strong": false })).unwrap());
        seen.recv_timeout(Duration::from_secs(20)).unwrap();
        // Under way: the settings are read and written, a second action is refused at once.
        assert_eq!(world.inspector.author_settings().state, ScreenState::Live);
        assert_eq!(world.inspector.set_author_setting("GmShop", "false").unwrap().outcome, Outcome::Saved);
        assert_eq!(world.inspector.world_action(json!({ "kind": "bots" })), Err("busy".to_string()));
        assert!(!test.is_finished());
        finish.send(()).unwrap();
        let got = test.join().unwrap();
        assert_eq!((got.outcome, got.data.unwrap()["line"].clone()), (Outcome::Saved, json!("OK: готово")));
    });
    assert!(world.file().ends_with("GmShop = false\r\n"));
}
