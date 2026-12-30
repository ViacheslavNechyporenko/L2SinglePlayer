// The settings of the bots on the screen of the launcher (ADR-0100, ADR-2001): the table merged with the answer of the server, life.ini
// read as the server reads it, and the protocol of a write on the stand-in Windows of start_tests.rs. The table itself is checked
// against the module in author_pages_tests.rs, the actions of the world - in module_api_tests.rs.

use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};

use serde_json::{json, Value};

use super::start_tests::{inspector, project, FakeWindows, Scene, MAP_PORT};
use super::TempDir;
use crate::author_settings::{
    from_file, merge, ours, parse_ini, value_fits, IniKey, Kind, Outcome, Rejected, Row, ScreenState, Tab, Unit, TABLE,
};
use crate::local_http::{Answer, HttpError, Request};
use crate::module_api::{self, ServerSetting};
use crate::pages::LIFE_INI;
use crate::project::Inspector;
use crate::text::FileText;

const CONSOLE: &str = include_str!("../../../../../src/aibots/AiConsole.java");
const RU: &str = include_str!("../../../src/i18n/ru.ts");
const EN: &str = include_str!("../../../src/i18n/en.ts");

// ------------------------------------------------------------------------------------------------------------------ the merge

fn server_row(key: &str, value: &str, kind: &str, tab: &str) -> ServerSetting {
    let choices = if kind == "choice" { vec!["never".to_string(), "grudge".to_string(), "any".to_string()] } else { Vec::new() };
    ServerSetting {
        key: key.to_string(),
        value: value.to_string(),
        note: format!("# the comment of {key}"),
        tab: Some(tab.to_string()),
        kind: kind.to_string(),
        choices,
    }
}

fn row<'a>(rows: &'a [Row], key: &str) -> &'a Row {
    rows.iter().find(|row| row.key == key).unwrap_or_else(|| panic!("no row {key}"))
}

#[test]
fn a_key_of_both_sides_gets_the_bounds_of_the_launcher() {
    let rows = merge(&[server_row("LlmTimeoutSeconds", "60", "number", "ai")]);
    let llm = row(&rows, "LlmTimeoutSeconds");
    assert!(llm.known);
    assert_eq!((llm.kind, llm.tab, llm.unit), (Kind::Number, Tab::Ai, Some(Unit::Seconds)));
    // The comment goes with every key: English words of the author, whatever the launcher has of its own.
    assert_eq!(llm.note.as_deref(), Some("# the comment of LlmTimeoutSeconds"));
    let bounds = llm.bounds.unwrap();
    assert_eq!((bounds.min, bounds.max, bounds.integer), (10.0, Some(600.0), true));
    assert_eq!(llm.value.as_deref(), Some("60"));
}

#[test]
fn another_kind_makes_a_strange_row_another_tab_only_moves_it() {
    let rows = merge(&[
        server_row("GmShop", "maybe", "text", "server"),
        server_row("SiegeHour", "20", "number", "bots"),
        server_row("PanelWidth", "950", "number", "window"),
    ]);
    let other_kind = row(&rows, "GmShop");
    assert_eq!((other_kind.known, other_kind.kind, other_kind.tab), (false, Kind::Text, Tab::Server));
    let moved = row(&rows, "SiegeHour");
    assert_eq!((moved.known, moved.tab, moved.unit), (true, Tab::Bots, Some(Unit::HourOfDay)));
    assert_eq!(moved.bounds.unwrap().max, Some(23.0));
    // A tab the launcher does not know, or none: the key is not lost.
    let new_tab = row(&rows, "PanelWidth");
    assert_eq!((new_tab.known, new_tab.tab, new_tab.unit), (true, Tab::Other, Some(Unit::Pixels)));
    let bare = ServerSetting { tab: None, ..server_row("Bare", "1", "number", "") };
    assert_eq!(merge(&[bare])[0].tab, Tab::Other);
}

#[test]
fn a_key_only_of_the_server_is_shown_by_its_name_and_comment() {
    let rows = merge(&[
        server_row("NewKey", "3", "number", "bots"),
        server_row("NewChoice", "any", "choice", "bots"),
        server_row("NewSlider", "5", "slider", "bots"),
        server_row("NewSwitch", "TRUE", "bool", "ai"),
    ]);
    assert!(rows.iter().all(|row| !row.known && row.bounds.is_none() && row.unit.is_none() && row.note.is_some()));
    assert_eq!((row(&rows, "NewKey").tab, row(&rows, "NewSwitch").tab), (Tab::Bots, Tab::Ai));
    assert_eq!(row(&rows, "NewKey").kind, Kind::Number);
    assert_eq!(row(&rows, "NewChoice").choices, ["never", "grudge", "any"]);
    assert_eq!(row(&rows, "NewSlider").kind, Kind::Text);
    assert_eq!(row(&rows, "NewSwitch").switch, Some(true));
    // A choice without choices is typed.
    let mut bare = server_row("Bare", "x", "choice", "bots");
    bare.choices.clear();
    assert_eq!(merge(&[bare])[0].kind, Kind::Text);
}

#[test]
fn a_key_only_of_the_launcher_is_not_shown_on_a_live_world() {
    let rows = merge(&[server_row("GmShop", "true", "bool", "server")]);
    assert_eq!(rows.len(), 1);
    assert!(merge(&[]).is_empty());
}

#[test]
fn the_rows_go_in_the_order_of_the_server() {
    let rows = merge(&[
        server_row("Zeta", "1", "text", "ai"),
        server_row("BanterMaxMinutes", "30", "number", "ai"),
        server_row("GmShop", "true", "bool", "server"),
    ]);
    let keys: Vec<_> = rows.iter().map(|row| row.key.as_str()).collect();
    assert_eq!(keys, ["Zeta", "BanterMaxMinutes", "GmShop"]);
}

#[test]
fn an_empty_value_is_a_value() {
    let rows = merge(&[server_row("ChatLaneJobs", "", "text", "ai")]);
    assert_eq!(row(&rows, "ChatLaneJobs").value.as_deref(), Some(""));
    assert!(row(&rows, "ChatLaneJobs").known);
    let file = from_file(&parse_ini("ChatLaneJobs =\r\n"));
    assert_eq!(row(&file, "ChatLaneJobs").value.as_deref(), Some(""));
}

#[test]
fn a_switch_with_a_value_of_its_own() {
    let rows = merge(&[
        server_row("GmShop", "False", "bool", "server"),
        server_row("ClanCrests", "yes", "bool", "server"),
        server_row("CursedAura", "", "bool", "server"),
    ]);
    assert_eq!(row(&rows, "GmShop").switch, Some(false));
    assert_eq!(row(&rows, "ClanCrests").switch, None);
    assert_eq!(row(&rows, "ClanCrests").value.as_deref(), Some("yes"));
    assert_eq!(row(&rows, "CursedAura").switch, None);
    // A number has no switch at all.
    assert_eq!(merge(&[server_row("SiegeHour", "true", "number", "server")])[0].switch, None);
}

// ------------------------------------------------------------------------------------------------------------------ life.ini

#[test]
fn life_ini_as_the_server_reads_it() {
    let text = "\u{FEFF}# PkPlayers = never\r\n  pkplayers =  grudge \r\nGmShop=true\nGMSHOP = false\n\tSiegeHour\t=\t21\t\r\n=7\nnoise\nChatLaneJobs = a=b\r\n#GoalRoads=false\n";
    let values = parse_ini(text);
    let value = |key: &str| values.get(key).map(|found| found.value.as_str());
    assert_eq!(value("pkplayers"), Some("grudge"));
    assert_eq!(value("gmshop"), Some("false"));
    assert_eq!(value("siegehour"), Some("21"));
    assert_eq!(value("chatlanejobs"), Some("a=b"));
    assert_eq!(value("goalroads"), None);
    assert_eq!(value(""), None);
}

#[test]
fn the_comments_of_life_ini_as_the_console_reads_them() {
    let text = "# a head of the file\r\n\r\nBare = 1\r\n#  two \r\n#lines \r\nFirst = 1\r\nSecond = 2\r\nnoise\r\nThird = 3\r\n\
                # of the fourth\r\nFourth = 4\r\n\r\nFIRST = 5\r\n# newer\r\nsecond = 6\r\n# lost\r\n";
    let keys = parse_ini(text);
    let key = |value: &str, note: &str| IniKey { value: value.to_string(), note: note.to_string() };
    // An empty line ends a comment; the lines of one are joined by a space.
    assert_eq!(keys["bare"], key("1", ""));
    // The next key right under it shares the comment; a line that is no key ends that.
    assert_eq!(keys["third"], key("3", ""));
    assert_eq!(keys["fourth"], key("4", "of the fourth"));
    // A key again: its last value; its old comment unless there is a new one.
    assert_eq!(keys["first"], key("5", "two lines"));
    assert_eq!(keys["second"], key("6", "newer"));
    let rows = from_file(&parse_ini("# How it is\r\nGmShop = true\r\nCursedAura = false\r\n\r\nSiegeHour = 20\r\n"));
    assert_eq!(row(&rows, "GmShop").note.as_deref(), Some("How it is"));
    assert_eq!(row(&rows, "CursedAura").note.as_deref(), Some("How it is"));
    assert_eq!((row(&rows, "SiegeHour").note.as_deref(), row(&rows, "ClanCrests").note.as_deref()), (None, None));
    // The rules are the ones of AiConsole.parseIni, letter by letter.
    for line in [
        "for (String raw : text.split(\"\\r?\\n\"))",
        "comment.add(line.substring(1).trim());",
        "if (line.isEmpty() || (eq <= 0))",
        "final String note = !comment.isEmpty() ? String.join(\" \", comment) : lastNote != null ? lastNote : \"\";",
        "out.put(name, new IniKey(line.substring(eq + 1).trim(), note.isEmpty() && (before != null) ? before.note() : note));",
    ] {
        assert!(CONSOLE.contains(line), "AiConsole.parseIni changed: {line}");
    }
}

#[test]
fn the_rows_of_a_sleeping_world() {
    let rows = from_file(&parse_ini("GmShop = false\r\nPkPlayers = any\r\nNotOurs = 1\r\nMapPort = 8787\r\n"));
    assert_eq!(rows.len(), TABLE.len());
    assert!(rows.iter().all(|row| row.known));
    assert!(!rows.iter().any(|row| row.key == "NotOurs" || row.key == "MapPort"));
    assert_eq!(row(&rows, "GmShop").switch, Some(false));
    assert_eq!(row(&rows, "PkPlayers").choices, ["never", "grudge", "any"]);
    // Not in the file: no value is made up.
    assert_eq!(row(&rows, "SiegeHour").value, None);
    assert_eq!(row(&rows, "ClanCrests").switch, None);
}

#[test]
fn life_ini_is_read_as_the_server_reads_it_with_its_bom() {
    // AiConsole.parseIni(Files.readString(...)) keeps a BOM: the first key is "\u{FEFF}gmshop", not "gmshop".
    let ini = "\u{FEFF}GmShop = false\r\nMapPort = 8787\r\nPkPlayers = grudge\r\n";
    let (world, _) = make_world(Scene::Nothing, ini);
    let screen = world.inspector.author_settings();
    assert_eq!(screen.state, ScreenState::Asleep);
    assert_eq!(row(&screen.rows, "GmShop").value, None, "the server does not see it, nor does the launcher");
    assert_eq!(row(&screen.rows, "PkPlayers").value.as_deref(), Some("grudge"));
    // A live world: the server sends "" for GmShop - the same as the file, so the server is ours.
    let (world, _) = make_world(Scene::WorksWithPages, ini);
    let screen = world.inspector.author_settings();
    assert_eq!((screen.state, screen.editable), (ScreenState::Live, true));
    assert_eq!(row(&screen.rows, "GmShop").value.as_deref(), Some(""));
    // Not UTF-8 (UTF-16 with its BOM): the server reads nothing of it, the launcher - nothing either.
    let (world, _) = make_world(Scene::Nothing, INI);
    let utf16: Vec<u8> = [0xFF, 0xFE].into_iter().chain("GmShop = true\r\n".encode_utf16().flat_map(u16::to_le_bytes)).collect();
    fs::write(world.temp.path().join(LIFE_INI), utf16).unwrap();
    let screen = world.inspector.author_settings();
    assert_eq!((screen.state, screen.rows.len()), (ScreenState::Unreadable, 0));
}

#[test]
fn the_server_of_this_folder() {
    let file = FileText::Text("GmShop = true\r\nPkPlayers = grudge\r\n".to_string());
    let server = [server_row("GmShop", "true", "bool", "server"), server_row("SiegeHour", "", "number", "server")];
    assert!(ours(&server, &file));
    let other = [server_row("GmShop", "false", "bool", "server")];
    assert!(!ours(&other, &file));
    assert!(!ours(&server, &FileText::Absent));
    assert!(!ours(&server, &FileText::Unreadable));
}

#[test]
fn a_value_is_one_line() {
    assert!(value_fits(""));
    assert!(value_fits(&"я".repeat(200)));
    assert!(!value_fits(&"я".repeat(201)));
    // Java counts UTF-16: a letter outside the first plane is two.
    assert!(!value_fits(&"𝄞".repeat(101)));
    for bad in ["a\nb", "a\rb", "a\tb", "a\u{0}b", "a\u{85}b"] {
        assert!(!value_fits(bad), "{bad:?}");
    }
}

// ------------------------------------------------------------------------------------------------------------------ the protocol

/// The keys of the stand-in server: (key, kind, tab).
const SERVED: &[(&str, &str, &str)] =
    &[("GmShop", "bool", "server"), ("PkPlayers", "choice", "bots"), ("ChatLaneJobs", "text", "ai"), ("NewKey", "number", "bots")];

const OK_BODY: &str = r#"{"ok":true,"error":null}"#;

pub(super) fn answer(status: u16, body: &str) -> Result<Answer, HttpError> {
    Ok(Answer { status, body: body.as_bytes().to_vec() })
}

/// The state as AiConsole makes it of a life.ini, with other parts: one of them the launcher must not take.
pub(super) fn state_of(text: &str) -> String {
    let values = parse_ini(text);
    let rows: Vec<Value> = SERVED
        .iter()
        .map(|(key, kind, tab)| {
            let choices = if *kind == "choice" { json!(["never", "grudge", "any"]) } else { Value::Null };
            let value = values.get(&key.to_lowercase()).map_or("", |found| found.value.as_str());
            json!({ "key": key, "value": value, "note": "", "group": "Общие", "tab": tab, "kind": kind, "choices": choices })
        })
        .collect();
    json!({
        "voice": { "lastHeard": "the words of the player" },
        "cloud": { "key": "sk-never", "keySet": true },
        "signs": null,
        "secrets": { "password": "hush" },
        "settings": rows,
    })
    .to_string()
}

/// A game server of this folder: it reads life.ini on every GET and appends the key on a POST, as AiLife.setValue would.
pub(super) struct Module {
    ini: PathBuf,
    refusal: Mutex<Option<String>>,
}

impl Module {
    fn new(root: &Path) -> Arc<Self> {
        Arc::new(Self { ini: root.join(LIFE_INI), refusal: Mutex::default() })
    }

    pub fn answer(&self, request: &Request) -> Result<Answer, HttpError> {
        let text = fs::read_to_string(&self.ini).unwrap_or_default();
        if !request.post {
            return answer(200, &state_of(&text));
        }
        let body: Value = serde_json::from_str(request.body.as_deref().unwrap()).unwrap();
        if let Some(refusal) = self.refusal.lock().unwrap().clone() {
            return answer(200, &json!({ "ok": false, "error": refusal }).to_string());
        }
        let line = format!("{} = {}\r\n", body["key"].as_str().unwrap(), body["value"].as_str().unwrap());
        fs::write(&self.ini, text + &line).unwrap();
        answer(200, OK_BODY)
    }
}

pub(super) struct World {
    temp: TempDir,
    pub windows: Arc<FakeWindows>,
    pub inspector: Arc<Inspector>,
}

impl World {
    pub fn requests(&self) -> Vec<Request> {
        self.windows.requests.lock().unwrap().clone()
    }

    fn posts(&self) -> usize {
        self.requests().iter().filter(|request| request.post).count()
    }

    pub fn file(&self) -> String {
        fs::read_to_string(self.temp.path().join(LIFE_INI)).unwrap()
    }
}

/// A project whose world lives with its pages on MAP_PORT, and its server answering as `module` says.
pub(super) fn make_world(scene: Scene, ini: &str) -> (World, Arc<Module>) {
    let temp = project();
    temp.file(LIFE_INI, ini);
    let windows = FakeWindows::new(scene);
    let module = Module::new(temp.path());
    let serving = module.clone();
    windows.api_does(move |request| serving.answer(request));
    let inspector = inspector(&temp, &windows);
    (World { temp, windows, inspector }, module)
}

pub(super) const INI: &str = "MapPort = 8787\r\nGmShop = true\r\nPkPlayers = grudge\r\nChatLaneJobs =\r\n";

#[test]
fn the_screen_of_a_live_world() {
    let (world, _) = make_world(Scene::WorksWithPages, INI);
    let screen = world.inspector.author_settings();
    assert_eq!((screen.state, screen.editable, screen.port), (ScreenState::Live, true, Some(MAP_PORT)));
    let keys: Vec<_> = screen.rows.iter().map(|row| row.key.as_str()).collect();
    assert_eq!(keys, ["GmShop", "PkPlayers", "ChatLaneJobs", "NewKey"]);
    assert_eq!(row(&screen.rows, "NewKey").value.as_deref(), Some(""));
    assert!(!row(&screen.rows, "NewKey").known);
    let requests = world.requests();
    assert_eq!(requests, [module_api::read_state(MAP_PORT)]);
    // The parts of the list go to the page as they are, the key of the cloud and the rest do not.
    let parts = serde_json::to_value(&screen).unwrap()["parts"].clone();
    let expected = json!({ "voice": { "lastHeard": "the words of the player" }, "cloud": { "keySet": true, "keyReason": null }, "signs": null });
    assert_eq!(parts, expected);
    let page = serde_json::to_string(&screen).unwrap();
    assert!(!page.contains("sk-never") && !page.contains("hush"), "{page}");
}

#[test]
fn saved() {
    let (world, _) = make_world(Scene::WorksWithPages, INI);
    let answer = world.inspector.set_author_setting("gmshop", "false").unwrap();
    assert_eq!(answer.outcome, Outcome::Saved);
    assert_eq!(answer.settings.state, ScreenState::Live);
    assert_eq!(row(&answer.settings.rows, "GmShop").switch, Some(false));
    // A look first (nothing remembered yet), the write by the server's spelling of the key, the look after it.
    let requests = world.requests();
    assert_eq!(requests.len(), 3);
    assert_eq!(requests[1], module_api::write_setting(MAP_PORT, "GmShop", "false"));
    assert!(world.file().ends_with("GmShop = false\r\n"));
    // Remembered now: the write and the look after it.
    let answer = world.inspector.set_author_setting("PkPlayers", "any").unwrap();
    assert_eq!(answer.outcome, Outcome::Saved);
    assert_eq!(world.requests().len(), 5);
    // An empty value goes as it is.
    let answer = world.inspector.set_author_setting("ChatLaneJobs", "").unwrap();
    assert_eq!(answer.outcome, Outcome::Saved);
    assert_eq!(row(&answer.settings.rows, "ChatLaneJobs").value.as_deref(), Some(""));
}

#[test]
fn a_strange_key_of_the_server_is_written_too() {
    let (world, _) = make_world(Scene::WorksWithPages, INI);
    assert!(world.inspector.set_author_setting("NewKey", "5").is_err(), "unknown before the server named it");
    assert!(world.requests().is_empty());
    world.inspector.author_settings();
    let answer = world.inspector.set_author_setting("newkey", "5").unwrap();
    assert_eq!(answer.outcome, Outcome::Saved);
    assert_eq!(row(&answer.settings.rows, "NewKey").value.as_deref(), Some("5"));
}

#[test]
fn refused() {
    let (world, module) = make_world(Scene::WorksWithPages, INI);
    *module.refusal.lock().unwrap() = Some("нужно число не меньше 0".to_string());
    let before = world.file();
    let answer = world.inspector.set_author_setting("PkPlayers", "all").unwrap();
    assert_eq!(answer.outcome, Outcome::Refused { text: "нужно число не меньше 0".to_string() });
    assert_eq!(answer.settings.state, ScreenState::Live);
    assert_eq!(world.file(), before);
}

#[test]
fn unknown() {
    let posts: [fn() -> Result<Answer, HttpError>; 4] = [
        || Err(HttpError::TimedOut),
        || Err(HttpError::NotHttp),
        || answer(200, "<html>"),
        || answer(500, ""),
    ];
    for post in posts {
        let (world, module) = make_world(Scene::WorksWithPages, INI);
        world.windows.api_does(move |request| if request.post { post() } else { module.answer(request) });
        let answer = world.inspector.set_author_setting("GmShop", "false").unwrap();
        assert_eq!(answer.outcome, Outcome::Unknown);
        // The fresh list is there all the same.
        assert_eq!(answer.settings.state, ScreenState::Live);
        assert_eq!(world.posts(), 1);
    }
}

#[test]
fn closed() {
    // The server is gone between the look and the write.
    let (world, module) = make_world(Scene::WorksWithPages, INI);
    world.windows.api_does(move |request| if request.post { Err(HttpError::Refused) } else { module.answer(request) });
    assert_eq!(world.inspector.set_author_setting("GmShop", "false").unwrap().outcome, Outcome::Closed);
    // The world sleeps, its pages are silent or taken: nothing goes to the network.
    for (scene, state) in
        [(Scene::Nothing, ScreenState::Asleep), (Scene::Works, ScreenState::Silent), (Scene::PagesTaken, ScreenState::Occupied)]
    {
        let (world, _) = make_world(scene, INI);
        let answer = world.inspector.set_author_setting("GmShop", "false").unwrap();
        assert_eq!((answer.outcome, answer.settings.state, answer.settings.editable), (Outcome::Closed, state, false));
        assert!(world.requests().is_empty());
        assert_eq!(world.file(), INI);
    }
}

#[test]
fn foreign() {
    let (world, _) = make_world(Scene::WorksWithPages, INI);
    world.windows.api_does(|request| if request.post { answer(200, OK_BODY) } else { answer(200, &state_of("GmShop = false\r\n")) });
    let screen = world.inspector.author_settings();
    assert_eq!((screen.state, screen.editable), (ScreenState::Foreign, false));
    assert!(screen.parts.is_none(), "nothing of the world of another folder");
    assert_eq!(row(&screen.rows, "GmShop").switch, Some(false));
    // Looked twice: the file may have been being written.
    assert_eq!(world.requests().len(), 2);
    let answer = world.inspector.set_author_setting("GmShop", "true").unwrap();
    assert_eq!(answer.outcome, Outcome::Foreign);
    assert_eq!(world.posts(), 0);
}

#[test]
fn ours_at_the_second_look() {
    let (world, module) = make_world(Scene::WorksWithPages, INI);
    let looks = Arc::new(Mutex::new(0));
    world.windows.api_does(move |request| {
        let mut count = looks.lock().unwrap();
        *count += 1;
        if *count == 1 { answer(200, &state_of("GmShop = false\r\n")) } else { module.answer(request) }
    });
    assert_eq!(world.inspector.author_settings().state, ScreenState::Live);
    assert_eq!(world.requests().len(), 2);
}

#[test]
fn nothing_unfit_reaches_the_network() {
    let (world, _) = make_world(Scene::WorksWithPages, INI);
    let long = "1".repeat(201);
    for (key, value) in [("Nope", "1"), ("GmShop", "false\r\nGmShop = true"), ("GmShop", "a\tb"), ("GmShop", long.as_str())] {
        assert!(world.inspector.set_author_setting(key, value).is_err(), "{key} {value:?}");
    }
    assert!(world.requests().is_empty());
    // A key of the table the server does not have: looked, not written.
    world.inspector.author_settings();
    assert_eq!(world.inspector.set_author_setting("SiegeHour", "21"), Err(Rejected::NoSuchKey.code().to_string()));
    assert_eq!(world.posts(), 0);
    // The page gets a code, not English words: "author.reason.<code>" in ru.ts / en.ts.
    assert_eq!(world.inspector.set_author_setting("Nope", "1"), Err("notAKey".to_string()));
    assert_eq!(world.inspector.set_author_setting("GmShop", "a\nb"), Err("notOneLine".to_string()));
    let all = [Rejected::NotOneLine, Rejected::NotAKey, Rejected::NoSuchKey, Rejected::NotAnAction, Rejected::Busy];
    for rejected in all {
        let key = format!("\"author.reason.{}\":", rejected.code());
        assert!(RU.contains(&key) && EN.contains(&key), "{key}");
    }
}

#[test]
fn a_connection_not_taken_in_time_sends_nothing_and_is_not_a_closed_world() {
    let (world, module) = make_world(Scene::WorksWithPages, INI);
    world.windows.api_does(move |request| if request.post { Err(HttpError::NotConnected) } else { module.answer(request) });
    let answer = world.inspector.set_author_setting("GmShop", "false").unwrap();
    assert_eq!((answer.outcome, answer.settings.state), (Outcome::NotSent, ScreenState::Live));
    assert_eq!(world.file(), INI);
    // A look that is not taken in time: no answer, the values of the file.
    let (world, _) = make_world(Scene::WorksWithPages, INI);
    world.windows.api_does(|_| Err(HttpError::NotConnected));
    let screen = world.inspector.author_settings();
    assert_eq!((screen.state, screen.failure.as_deref()), (ScreenState::NoAnswer, Some("not connected")));
}

/// What the invented web server answers to every request.
type Reply = fn(&Request) -> Result<Answer, HttpError>;

#[test]
fn the_states_of_a_world_that_does_not_answer() {
    let cases: [(Reply, ScreenState, Option<&str>); 6] = [
        (|_| answer(404, r#"{"error":"not found"}"#), ScreenState::NotServed, Some("http 404")),
        (|_| answer(200, r#"{"voice":{}}"#), ScreenState::NotServed, None),
        (|_| answer(200, r#"{"settings":null}"#), ScreenState::NoSettings, None),
        (|_| Err(HttpError::TimedOut), ScreenState::NoAnswer, Some("timed out")),
        (|_| answer(403, "forbidden: the secret"), ScreenState::NotUnderstood, Some("http 403")),
        (|_| Err(HttpError::TooLarge), ScreenState::NotUnderstood, Some("too large")),
    ];
    for (stub, state, failure) in cases {
        let (world, _) = make_world(Scene::WorksWithPages, INI);
        world.windows.api_does(stub);
        let screen = world.inspector.author_settings();
        assert_eq!((screen.state, screen.editable, screen.failure.as_deref()), (state, false, failure));
        assert!(screen.parts.is_none());
        // The values of the file of this folder, to read.
        assert_eq!(screen.rows.len(), TABLE.len());
        assert_eq!(row(&screen.rows, "GmShop").switch, Some(true));
        assert!(!serde_json::to_string(&screen).unwrap().contains("secret"));
        assert_eq!(world.inspector.set_author_setting("GmShop", "false").unwrap().outcome, Outcome::Failed);
        assert_eq!(world.posts(), 0);
    }
}

#[test]
fn the_states_of_a_world_that_sleeps() {
    let (world, _) = make_world(Scene::Nothing, INI);
    let screen = world.inspector.author_settings();
    assert_eq!((screen.state, screen.editable, screen.rows.len()), (ScreenState::Asleep, false, TABLE.len()));
    assert!(screen.parts.is_none());
    assert_eq!(row(&screen.rows, "SiegeHour").value, None);
    let (world, _) = make_world(Scene::WorksWithPages, "MapPort = 0\r\nGmShop = true\r\n");
    assert_eq!(world.inspector.author_settings().state, ScreenState::Off);
    assert!(world.requests().is_empty());
    let (world, _) = make_world(Scene::GameLoads, INI);
    assert_eq!(world.inspector.author_settings().state, ScreenState::Waking);
    let (world, _) = make_world(Scene::Nothing, INI);
    fs::remove_file(world.temp.path().join(LIFE_INI)).unwrap();
    let screen = world.inspector.author_settings();
    assert_eq!((screen.state, screen.rows.len()), (ScreenState::NoFile, 0));
    let (world, _) = make_world(Scene::PagesOfTheNeighbour, INI);
    let screen = world.inspector.author_settings();
    assert_eq!((screen.state, screen.port), (ScreenState::Occupied, Some(MAP_PORT)));
    assert!(world.requests().is_empty());
}

#[test]
fn no_project_folder() {
    let empty = TempDir::new();
    let windows = FakeWindows::new(Scene::WorksWithPages);
    let inspector = Arc::new(Inspector::new("0", Some(empty.path().to_path_buf()), PathBuf::new(), windows.clone()));
    assert_eq!(inspector.author_settings().state, ScreenState::NoRoot);
    assert_eq!(inspector.set_author_setting("GmShop", "false").unwrap().outcome, Outcome::Closed);
    assert!(windows.requests.lock().unwrap().is_empty());
}
