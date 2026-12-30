// What the launcher asks of the web server of the game server (src\aibots\AiMap.java, the paths /api/ai/* of AiConsole.java,
// ADR-0100, ADR-2001): GET /api/ai/state, POST /api/ai/settings {key, value}, and the actions of world_action.rs. The server wants the
// Host 127.0.0.1:<port> (else 403) and the header X-AiMap on every POST (else 403); every answer of the console is HTTP 200 with
// JSON, a refusal is {"ok": false, "error": "..."}. The body of the state is parsed whole into a serde_json::Value (it must be a JSON
// object). Its part "settings" becomes rows; the parts of the closed list PARTS go to the page as they are, but the cloud says of its
// key only whether there is one and why a saved one is of no use; everything else is dropped with the Value. If any of this changes in the module,
// tests\author_pages_tests.rs fails.

use std::collections::HashSet;
use std::time::Duration;

use serde_json::{Map, Value};

use crate::local_http::{Answer, Request};

/// AiConsole.STATE: the only path the console answers without POST.
pub const STATE: &str = "/api/ai/state";
/// AiConsole.SETTINGS_PATH: one key of life.ini.
pub const SETTINGS: &str = "/api/ai/settings";
/// AiMap: a POST without this header is refused.
const GUARD: (&str, &str) = ("X-AiMap", "1");
const JSON: (&str, &str) = ("Content-Type", "application/json");
pub const READ_LIMIT: Duration = Duration::from_secs(3);
/// A write rereads life.ini on the server: more time.
pub const WRITE_LIMIT: Duration = Duration::from_secs(10);
/// The parts of the state the page gets besides "settings". A new part of the author is not here until the launcher knows it.
pub const PARTS: &[&str] =
    &["cloud", "tutor", "agent", "modes", "companions", "puppets", "banter", "voice", "local", "traders", "signs", "crystals", "world"];
/// The part of the state with the settings and the usage of the cloud model.
const CLOUD: &str = "cloud";
/// Rows of the part "settings" (AiConsole has 61); more - the answer is not understood.
pub const ROWS_MAX: usize = 500;
/// Characters of a comment of a key and of a refusal shown on the page.
pub const NOTE_MAX: usize = 2000;
pub const REFUSAL_MAX: usize = 500;
/// AiConsole.VALUE_MAX: a longer value is refused by the server, in UTF-16 units as Java counts.
pub const VALUE_MAX: usize = 200;
/// Characters of a key: a key of life.ini is one short word.
pub const KEY_MAX: usize = 100;
pub const OK: u16 = 200;
/// The project is older than the console of the settings.
pub const NOT_SERVED: u16 = 404;

pub fn read_state(port: u16) -> Request {
    Request { port, post: false, path: STATE, headers: Vec::new(), body: None, limit: READ_LIMIT }
}

/// A POST to the console. The body is made by serde_json: no value can break out of its string.
pub fn post(port: u16, path: &'static str, body: &Value, limit: Duration) -> Request {
    let headers = [GUARD, JSON].iter().map(|(name, value)| (*name, value.to_string())).collect();
    Request { port, post: true, path, headers, body: Some(body.to_string()), limit }
}

pub fn write_setting(port: u16, key: &str, value: &str) -> Request {
    post(port, SETTINGS, &serde_json::json!({ "key": key, "value": value }), WRITE_LIMIT)
}

/// One row of "settings": {key, value, note, group, tab, kind, choices}. The group of the server is not used.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ServerSetting {
    pub key: String,
    /// As in life.ini; empty - the key is not in the file (or empty there).
    pub value: String,
    /// The comment above the key in life.ini, cut to NOTE_MAX.
    pub note: String,
    pub tab: Option<String>,
    pub kind: String,
    pub choices: Vec<String>,
}

/// Parts of the state by their names, as the server gives them.
pub type Parts = Map<String, Value>;

#[derive(Debug, Clone, PartialEq)]
pub enum State {
    Settings(Vec<ServerSetting>, Parts),
    /// The part is null: it failed on the server.
    NoSettings,
    /// No such part: a version of the project before the settings console.
    NotServed,
    NotUnderstood,
}

/// Only a JSON object is an answer of the console.
fn object(body: &[u8]) -> Option<Map<String, Value>> {
    match serde_json::from_slice(body) {
        Ok(Value::Object(object)) => Some(object),
        _ => None,
    }
}

pub fn cut(text: &str, most: usize) -> String {
    match text.char_indices().nth(most) {
        Some((at, _)) => format!("{}…", &text[..at]),
        None => text.to_string(),
    }
}

fn string_or_null(row: &serde_json::Map<String, Value>, name: &str) -> Option<Option<String>> {
    match row.get(name) {
        None | Some(Value::Null) => Some(None),
        Some(Value::String(text)) => Some(Some(text.clone())),
        Some(_) => None,
    }
}

fn row_of(value: &Value) -> Option<ServerSetting> {
    let row = value.as_object()?;
    let key = row.get("key")?.as_str()?;
    if key.is_empty() || key.chars().count() > KEY_MAX || key.chars().any(|c| c.is_control() || c.is_whitespace()) {
        return None;
    }
    let choices = match row.get("choices") {
        None | Some(Value::Null) => Vec::new(),
        Some(Value::Array(list)) => list.iter().map(|one| one.as_str().map(str::to_string)).collect::<Option<_>>()?,
        Some(_) => return None,
    };
    Some(ServerSetting {
        key: key.to_string(),
        value: row.get("value")?.as_str()?.to_string(),
        note: cut(&string_or_null(row, "note")?.unwrap_or_default(), NOTE_MAX),
        tab: string_or_null(row, "tab")?,
        kind: row.get("kind")?.as_str()?.to_string(),
        choices,
    })
}

/// AiCloudKey.state: why a saved key is of no use - "saved for another address (...)", "cannot be read: ...". Only a text that begins
/// so goes to the page: whatever else stands in the place of the key may be the key.
pub const KEY_REASONS: [&str; 2] = ["ключ сохранён для другого адреса (", "ключ не читается: "];

fn key_reason(text: &str) -> Option<String> {
    KEY_REASONS.iter().any(|begin| text.starts_with(begin)).then(|| cut(text, REFUSAL_MAX))
}

/// The part "cloud" without its key: only "keySet", whether there is one, and "keyReason", why it is of no use. The server itself
/// sends no key there (AiConsole.cloud), and if it ever did, it would stop here.
fn cloud_part(mut cloud: Map<String, Value>) -> Value {
    let key = cloud.remove("key");
    let set = cloud.get("keySet").and_then(Value::as_bool).unwrap_or(false);
    let reason = key.as_ref().and_then(Value::as_str).filter(|_| !set).and_then(key_reason);
    cloud.insert("keySet".to_string(), Value::Bool(set));
    cloud.insert("keyReason".to_string(), reason.into());
    Value::Object(cloud)
}

/// The parts of PARTS that are there; null stays null (the part failed on the server).
fn parts_of(state: &mut Map<String, Value>) -> Parts {
    let mut parts = Parts::new();
    for name in PARTS {
        let part = match state.remove(*name) {
            Some(Value::Object(cloud)) if *name == CLOUD => cloud_part(cloud),
            Some(part) if *name != CLOUD || part.is_null() => part,
            _ => continue,
        };
        parts.insert(name.to_string(), part);
    }
    parts
}

/// The answer of GET STATE with HTTP 200. One row not understood, two rows of one key or too many - nothing is taken.
pub fn state_of(answer: &Answer) -> State {
    let Some(mut state) = object(&answer.body) else {
        return State::NotUnderstood;
    };
    let list = match state.remove("settings") {
        None => return State::NotServed,
        Some(Value::Null) => return State::NoSettings,
        Some(Value::Array(list)) if list.len() <= ROWS_MAX => list,
        Some(_) => return State::NotUnderstood,
    };
    let Some(rows) = list.iter().map(row_of).collect::<Option<Vec<_>>>() else {
        return State::NotUnderstood;
    };
    let mut seen = HashSet::new();
    if !rows.iter().all(|row| seen.insert(row.key.to_ascii_lowercase())) {
        return State::NotUnderstood;
    }
    State::Settings(rows, parts_of(&mut state))
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Written {
    Saved,
    /// The words of the server, cut to REFUSAL_MAX.
    Refused(String),
    NotUnderstood,
}

/// {ok, error} of an answer of the console: AiConsole.result. The error of a success is kept apart: the caller decides.
fn result_of(answer: &Map<String, Value>) -> Option<(bool, Option<String>)> {
    let ok = answer.get("ok")?.as_bool()?;
    let error = string_or_null(answer, "error")?.filter(|text| !text.is_empty());
    Some((ok, error.map(|text| cut(&text, REFUSAL_MAX))))
}

/// The answer of POST SETTINGS with HTTP 200.
pub fn written_of(answer: &Answer) -> Written {
    match object(&answer.body).as_ref().and_then(result_of) {
        Some((true, _)) => Written::Saved,
        Some((false, error)) => Written::Refused(error.unwrap_or_default()),
        None => Written::NotUnderstood,
    }
}

/// The answer of an action with HTTP 200.
#[derive(Debug, Clone, PartialEq)]
pub struct Acted {
    pub written: Written,
    /// The error of an answer with "ok": true - it was done, and something is wrong all the same (the list of the crystals).
    pub warning: Option<String>,
    /// The rest of the answer, without "ok" and "error"; None - nothing more was said.
    pub data: Option<Map<String, Value>>,
}

impl Acted {
    pub fn not_understood() -> Self {
        Self { written: Written::NotUnderstood, warning: None, data: None }
    }
}

/// Whether a text is said anywhere in the value: in a string of it or in a name of a field.
fn says(value: &Value, text: &str) -> bool {
    match value {
        Value::String(one) => one.contains(text),
        Value::Array(list) => list.iter().any(|one| says(one, text)),
        Value::Object(fields) => fields.iter().any(|(name, one)| name.contains(text) || says(one, text)),
        _ => false,
    }
}

/// `secret` - what was sent and must never come back to the page: an answer that says it keeps only its yes or no.
pub fn acted_of(answer: &Answer, secret: Option<&str>) -> Acted {
    let Some(mut fields) = object(&answer.body) else {
        return Acted::not_understood();
    };
    let Some((ok, error)) = result_of(&fields) else {
        return Acted::not_understood();
    };
    if secret.is_some_and(|secret| fields.iter().any(|(name, one)| name.contains(secret) || says(one, secret))) {
        let written = if ok { Written::Saved } else { Written::Refused(String::new()) };
        return Acted { written, warning: None, data: None };
    }
    fields.remove("ok");
    fields.remove("error");
    // The test of the cloud refuses with a line and no error.
    let line = fields.get("line").and_then(Value::as_str).map(|line| cut(line, REFUSAL_MAX));
    let (written, warning) = if ok {
        (Written::Saved, error)
    } else {
        (Written::Refused(error.or(line).unwrap_or_default()), None)
    };
    Acted { written, warning, data: Some(fields).filter(|fields| !fields.is_empty()) }
}
