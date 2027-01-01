// The checks themselves. Each one follows the state rules of the setup wizard (Get-L2State and Get-L2Steps of
// setup\00_wizard_steps.ps1, Get-L2VoiceState of setup\00_wizard_voice.ps1). The folder server\game\config is only looked up,
// never opened: it holds passwords.

use std::fs;
use std::io;
use std::path::Path;

use serde_json::{Map, Value};

use super::build_record::{self, BadRecord, HashMemo, Verdict};
use super::{keys, Component, Condition, Fix, Message, Models, Places};
use crate::client_plan::{self, Game};
use crate::geodata_source;
use crate::llm_switch;
use crate::local_db::{self, Config, Mark, ServerJava};
use crate::setup_plan::installs_the_model;
use crate::text::{hosts_has_login, is_absent, last_log_end, read_text, FileText};
use crate::voice_plan;

/// A complete geodata pack of Interlude.
const GEODATA_FILES: usize = 139;
/// A smaller model file is a download that did not finish.
const CHAT_MODEL_MIN_BYTES: u64 = 2_000_000_000;
/// How many changed files are named.
const NAMED_FILES: usize = 3;

const DATABASE_LOG: &str = r"setup\logs\02_database.log";
const DATABASE_DONE: &str = "SETUP 02 FINISHED";
/// Repairs the database of the game folder: it downloads the program anew and writes the paths of this folder.
const LOCAL_DATABASE_SETUP: &str = r"setup\32_local_db.bat";
const BOTS_LOG: &str = r"setup\logs\09_build_bots.log";
const BOTS_DONE: &str = "SETUP 09 FINISHED";
const GEODATA_FOLDER: &str = r"server\game\data\geodata";
const BUILD_RECORD: &str = r"server\setup_state\bots_built.txt";
const CHAT_MODEL: &str = r"llm\models\Qwen3-4B-Q4_K_M.gguf";
const BIG_MODEL: &str = r"llm\models\Qwen3-8B-Q4_K_M.gguf";
/// The file that starts the models; since 12.12 (ADR-0054 of the project) it starts the 8B model only beside BIG_SWITCH.
const START_LLM: &str = r"llm\start_llm.bat";
const BIG_SWITCH: &str = r"llm\use_8b.txt";
/// A start_llm.bat without this word is older than the switch: it starts the 8B model whenever its file is there.
const BIG_SWITCH_WORD: &str = "use_8b.txt";
const VOICE_SETUP: &str = r"setup\25_voice.bat";

/// Whether the logs of the steps may be opened. A step opens its log anew for every line, and a line it writes while somebody reads is
/// lost; a lost "FINISHED" makes a good step a failed one.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Log {
    AtRest,
    /// A step writes them right now: they count as ones that cannot be read, and the parts they tell of are being made.
    BeingWritten,
}

impl Log {
    fn text(self, log: &Path) -> FileText {
        match self {
            Log::AtRest => read_text(log),
            Log::BeingWritten => FileText::Unreadable,
        }
    }
}

fn message<const N: usize>(key: &'static str, args: [(&str, Value); N]) -> Message {
    Message { key, args: args.into_iter().map(|(name, value)| (name.to_string(), value)).collect::<Map<_, _>>() }
}

/// A component that does not close the launch and has nothing to remark.
fn component(id: &'static str, step: &'static str, state: Condition, messages: Vec<Message>) -> Component {
    Component {
        id,
        state,
        launch_part: false,
        blocks_launch: false,
        optional: false,
        remark: None,
        messages,
        fix: Fix::Wizard { step },
    }
}

fn unreadable(file: &str) -> Message {
    message(keys::UNREADABLE, [("file", file.into())])
}

/// A step makes this part, and nothing is wrong with it. The launch is as closed as with any other part that is not ready.
fn installing(id: &'static str, step: &'static str) -> Component {
    let found = vec![message(keys::INSTALLING, [])];
    Component { launch_part: true, blocks_launch: true, ..component(id, step, Condition::Installing, found) }
}

/// A sub-folder `<start>*` of `folder`.
fn has_folder(folder: &Path, start: &str) -> bool {
    let Ok(entries) = fs::read_dir(folder) else {
        return false;
    };
    entries.flatten().any(|entry| {
        entry.path().is_dir() && entry.file_name().to_string_lossy().to_ascii_lowercase().starts_with(start)
    })
}

pub fn core(places: &Places) -> Component {
    let tools = places.at("tools");
    let java = has_folder(&tools, "jdk-27");
    let parts: Vec<Value> = [
        ("jdk", java),
        ("ant", has_folder(&tools, "apache-ant-")),
        ("mobius", places.at(r"L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip").is_file()),
    ]
    .into_iter()
    .filter(|(_, there)| !there)
    .map(|(part, _)| part.into())
    .collect();
    let unfit = places.at(r"setup\logs\09_core_unfit.txt").is_file();
    let complete = parts.is_empty();
    let mut messages = Vec::new();
    if unfit {
        messages.push(message(keys::CORE_UNFIT, []));
    }
    if !complete {
        messages.push(message(keys::CORE_PARTS, [("parts", parts.into())]));
    }
    let state = match (unfit, complete) {
        (true, _) => Condition::Attention,
        (false, true) => Condition::Ok,
        (false, false) => Condition::Missing,
    };
    if state == Condition::Ok {
        messages.push(message(keys::CORE_OK, []));
    }
    let remark = match (complete, unfit) {
        (false, _) => Some(keys::REMARK_CORE_PARTS),
        (true, true) => Some(keys::REMARK_CORE_UNFIT),
        (true, false) => None,
    };
    // The files that start the server call the Java of the folder tools by its full path: no Java - no server. The other
    // parts close the launch only together with the database or the bots: check_all.
    Component { launch_part: true, blocks_launch: !java, remark, ..component("core", "build", state, messages) }
}

/// What is wrong with the database of the game folder itself, and what repairs it.
fn local_database(root: &Path, mark: Mark) -> Option<(Condition, Message, Fix)> {
    let wizard = Fix::Wizard { step: "db" };
    let file = Fix::File { file: LOCAL_DATABASE_SETUP };
    let parts = || Some((Condition::Missing, message(keys::DATABASE_LOCAL_PARTS, []), file));
    let moved = || Some((Condition::Attention, message(keys::DATABASE_LOCAL_MOVED, []), file));
    let not_read = |name: &'static str| Some((Condition::Attention, unreadable(name), file));
    match (mark, local_db::config(root)) {
        (Mark::Creating, _) => Some((Condition::Missing, message(keys::DATABASE_LOCAL_CREATING, []), wizard)),
        (Mark::Bad, _) => Some((Condition::Attention, message(keys::DATABASE_LOCAL_BAD_MARK, []), wizard)),
        // Before the program: step 32 refuses, and only a new world helps.
        (Mark::Ready, _) if !local_db::has_data(root) => {
            Some((Condition::Missing, message(keys::DATABASE_LOCAL_NO_DATA, []), Fix::Repair))
        }
        (Mark::Ready, _) if !local_db::program_is_there(root) => parts(),
        (Mark::Ready, Config::Absent | Config::Read { port: None, .. }) => parts(),
        (Mark::Ready, Config::Unreadable) => not_read(local_db::CONFIG),
        (Mark::Ready, Config::Read { elsewhere: true, .. }) => moved(),
        (Mark::Ready, Config::Read { .. }) => match local_db::server_java(root) {
            ServerJava::Own => None,
            ServerJava::Elsewhere => moved(),
            ServerJava::Unreadable(name) => not_read(name),
        },
    }
}

/// The database of the game folder itself is not whole: step 32 repairs it.
pub fn local_database_is_broken(root: &Path, mark: Mark) -> bool {
    local_database(root, mark).is_some()
}

/// How far step 02 has come: the server is unpacked and its tables are in the database.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Schema {
    NoServer,
    NotFinished,
    /// Its log cannot be read, or the step writes it right now.
    Unreadable,
    Done,
}

/// Whether the log of step 02 ends well; None - it cannot be read.
fn schema_log(root: &Path, log: Log) -> Option<bool> {
    match log.text(&root.join(DATABASE_LOG)) {
        FileText::Text(log) => Some(log.contains(DATABASE_DONE)),
        FileText::Absent => Some(false),
        FileText::Unreadable => None,
    }
}

pub fn schema(root: &Path, log: Log) -> Schema {
    if !root.join(r"server\game\config").is_dir() {
        return Schema::NoServer;
    }
    match schema_log(root, log) {
        Some(true) => Schema::Done,
        Some(false) => Schema::NotFinished,
        None => Schema::Unreadable,
    }
}

/// The folder lives on the database of the system, and its step 02 has work to do: the server was unpacked, or the step had finished
/// before the server was taken away. That step asks for a password then, and step 32 refuses a folder like this: only the wizard goes on.
pub fn is_for_the_wizard(root: &Path, log: Log) -> bool {
    let begun = match schema(root, log) {
        Schema::NotFinished => true,
        Schema::NoServer => schema_log(root, log) == Some(true),
        Schema::Unreadable | Schema::Done => false,
    };
    begun && local_db::mark(root).is_none()
}

pub fn database(places: &Places, log: Log) -> Component {
    if log == Log::BeingWritten {
        return installing("database", "db");
    }
    let mark = local_db::mark(&places.root);
    if let Some((state, found, fix)) = mark.and_then(|mark| local_database(&places.root, mark)) {
        return Component { launch_part: true, blocks_launch: true, fix, ..component("database", "db", state, vec![found]) };
    }
    let ok = if mark.is_some() { keys::DATABASE_LOCAL_OK } else { keys::DATABASE_OK };
    let (state, found) = match schema(&places.root, log) {
        Schema::NoServer => (Condition::Missing, message(keys::DATABASE_NO_SERVER, [])),
        Schema::Done => (Condition::Ok, message(ok, [])),
        Schema::Unreadable => (Condition::Attention, unreadable(DATABASE_LOG)),
        Schema::NotFinished => (Condition::Missing, message(keys::DATABASE_NOT_FINISHED, [])),
    };
    let blocks_launch = state != Condition::Ok;
    Component { launch_part: true, blocks_launch, ..component("database", "db", state, vec![found]) }
}

fn count_geodata(folder: &Path) -> io::Result<usize> {
    let entries = match fs::read_dir(folder) {
        Err(e) if is_absent(&e) => return Ok(0),
        other => other?,
    };
    let mut count = 0;
    for entry in entries {
        let path = entry?.path();
        if path.extension().is_some_and(|ext| ext.eq_ignore_ascii_case("l2j")) && path.is_file() {
            count += 1;
        }
    }
    Ok(count)
}

pub fn geodata(places: &Places, log: Log) -> Component {
    let found = geodata_of(count_geodata(&places.at(GEODATA_FOLDER)), geodata_source::is_cut(&places.root), log);
    match found.state {
        Condition::Missing if geodata_source::downloads(&places.root) => Component { fix: Fix::Setup, ..found },
        _ => found,
    }
}

/// `files` - how many of them are in the folder; `cut` - the step that puts them there was stopped in the middle.
pub fn geodata_of(files: io::Result<usize>, cut: bool, log: Log) -> Component {
    let (state, remark, found) = match files {
        // The folder of the server is being unpacked or filled.
        Err(_) if log == Log::BeingWritten => (Condition::Installing, None, message(keys::INSTALLING, [])),
        Err(_) => (Condition::Attention, Some(keys::REMARK_GEODATA_UNREADABLE), unreadable(GEODATA_FOLDER)),
        Ok(0) => (Condition::Missing, Some(keys::REMARK_GEODATA_NONE), message(keys::GEODATA_NONE, [])),
        Ok(_) if cut && log == Log::BeingWritten => (Condition::Installing, None, message(keys::INSTALLING, [])),
        Ok(count) if cut => (Condition::Missing, Some(keys::REMARK_GEODATA_CUT), message(keys::GEODATA_CUT, [("count", count.into())])),
        Ok(count) if count < GEODATA_FILES => {
            let args = [("count", count.into()), ("usual", GEODATA_FILES.into())];
            (Condition::Ok, None, message(keys::GEODATA_FEW, args))
        }
        Ok(count) => (Condition::Ok, None, message(keys::GEODATA_OK, [("count", count.into())])),
    };
    Component { remark, ..component("geodata", "geo", state, vec![found]) }
}

fn build_message(verdict: Verdict) -> Option<Message> {
    Some(match verdict {
        Verdict::Same => return None,
        Verdict::Changed(files) => {
            let named: Vec<Value> = files.iter().take(NAMED_FILES).map(|file| file.as_str().into()).collect();
            message(keys::BOTS_CHANGED, [("count", files.len().into()), ("files", named.into())])
        }
        Verdict::NoRecord => message(keys::BOTS_NO_RECORD, []),
        Verdict::Bad(BadRecord::Unreadable) => message(keys::BOTS_RECORD_UNREADABLE, [("file", BUILD_RECORD.into())]),
        Verdict::Bad(BadRecord::Cut) => message(keys::BOTS_RECORD_CUT, []),
        Verdict::Bad(BadRecord::Format) => message(keys::BOTS_RECORD_FORMAT, []),
        Verdict::Bad(BadRecord::Line(line) | BadRecord::Repeat(line)) => {
            message(keys::BOTS_RECORD_LINE, [("line", line.into())])
        }
    })
}

/// The last build of the bots did not come out.
pub fn bots_failed(components: &[Component]) -> bool {
    components.iter().flat_map(|one| &one.messages).any(|message| message.key == keys::BOTS_BUILD_FAILED)
}

pub fn bots(places: &Places, memo: &mut HashMemo, log: Log) -> Component {
    if log == Log::BeingWritten {
        return installing("bots", "bots");
    }
    let mut missing = Vec::new();
    let mut attention = Vec::new();
    match read_text(&places.at(BOTS_LOG)) {
        FileText::Absent => missing.push(message(keys::BOTS_NOT_BUILT, [])),
        FileText::Unreadable => attention.push(unreadable(BOTS_LOG)),
        FileText::Text(log) => match last_log_end(&log) {
            Some(end) if end.starts_with(BOTS_DONE) => {}
            Some(_) => missing.push(message(keys::BOTS_BUILD_FAILED, [])),
            None => missing.push(message(keys::BOTS_NOT_BUILT, [])),
        },
    }
    // As the launch step of the wizard: only the end of the last build counts, and a log that cannot be read is no good end.
    let blocks_launch = !missing.is_empty() || !attention.is_empty();
    let has_kb = places.at(r"server\game\data\aibots\kb").is_dir();
    if !has_kb {
        missing.push(message(keys::BOTS_NO_KB, []));
    }
    if missing.is_empty() {
        attention.extend(build_message(build_record::compare(&places.root, &places.at(BUILD_RECORD), memo)));
    }
    let (state, messages) = if !missing.is_empty() {
        missing.extend(attention);
        (Condition::Missing, missing)
    } else if !attention.is_empty() {
        (Condition::Attention, attention)
    } else {
        (Condition::Ok, vec![message(keys::BOTS_OK, [])])
    };
    let remark = match state {
        Condition::Ok => None,
        _ if !has_kb => Some(keys::REMARK_BOTS_NO_KB),
        _ => Some(keys::REMARK_BOTS_STALE),
    };
    Component { launch_part: true, blocks_launch, remark, ..component("bots", "bots", state, messages) }
}

/// Whether start_llm.bat of this folder has this word: one older than a switch does not name its file.
pub fn start_llm_knows(root: &Path, word: &str) -> bool {
    matches!(read_text(&root.join(START_LLM)), FileText::Text(text) if text.to_ascii_lowercase().contains(word))
}

/// The files of the language models.
struct ModelFiles {
    engine: bool,
    chat_bytes: Option<u64>,
    chat: bool,
    big: bool,
    /// start_llm.bat lets the 8B model start.
    big_on: bool,
}

/// The switch of the 8B model: llm\use_8b.txt, when start_llm.bat asks for it at all.
fn big_switched_on(places: &Places) -> bool {
    // As before the switch: the file of the model is enough.
    !start_llm_knows(&places.root, BIG_SWITCH_WORD) || places.at(BIG_SWITCH).is_file()
}

fn model_files(places: &Places) -> ModelFiles {
    let chat_bytes = fs::metadata(places.at(CHAT_MODEL)).ok().filter(|meta| meta.is_file()).map(|meta| meta.len());
    ModelFiles {
        engine: places.at(r"llm\bin\llama-server.exe").is_file(),
        chat_bytes,
        chat: chat_bytes.is_some_and(|bytes| bytes > CHAT_MODEL_MIN_BYTES),
        big: places.at(BIG_MODEL).is_file(),
        big_on: big_switched_on(places),
    }
}

/// Which of the two language models can be started at all, and which of them will be.
pub fn models(places: &Places) -> Models {
    let files = model_files(places);
    let on = !llm_switch::is_off(&places.root);
    let (chat, memory) = (files.engine && files.chat, files.engine && files.big);
    Models { chat, chat_starts: chat && on, memory, memory_starts: memory && files.big_on && on }
}

/// The size of the file of the 8B model; None - there is no such file.
pub fn memory_model_bytes(places: &Places) -> Option<u64> {
    fs::metadata(places.at(BIG_MODEL)).ok().filter(|meta| meta.is_file()).map(|meta| meta.len())
}

pub fn llm(places: &Places) -> Component {
    let ModelFiles { engine, chat_bytes: model_bytes, chat: model, big, big_on } = model_files(places);
    let off = llm_switch::is_off(&places.root);
    let mut messages = Vec::new();
    let state = if engine && model {
        messages.push(message(if off { keys::LLM_OFF } else { keys::LLM_OK }, []));
        Condition::Ok
    } else {
        let parts: Vec<Value> = [("engine", engine), ("chatModel", model_bytes.is_some())]
            .into_iter()
            .filter(|(_, there)| !there)
            .map(|(part, _)| part.into())
            .collect();
        if !parts.is_empty() {
            messages.push(message(keys::LLM_PARTS, [("parts", parts.into())]));
        }
        if model_bytes.is_some() && !model {
            messages.push(message(keys::LLM_MODEL_PARTIAL, [("file", CHAT_MODEL.into())]));
        }
        Condition::Missing
    };
    // The switch is for both: with it there is nothing more to say of the big one.
    if !off {
        let big_message = match (big, big_on) {
            (true, true) => keys::LLM_BIG_YES,
            (true, false) => keys::LLM_BIG_OFF,
            (false, _) => keys::LLM_BIG_NO,
        };
        messages.push(message(big_message, []));
    }
    // An older project may have no newer version to update to; the step of its wizard sets the model up all the same.
    let wizard = component("llm", "llm", state, messages);
    let (fix, word) = if installs_the_model(&places.root) { (Fix::LocalAi, keys::REMARK_LLM) } else { (wizard.fix, keys::REMARK_LLM_WIZARD) };
    // Whoever has switched it off knows why the bots are silent.
    let remark = (state != Condition::Ok && !off).then_some(word);
    Component { remark, fix, ..wizard }
}


/// None - this version of the project has no voice at all.
pub fn voice(places: &Places) -> Option<Component> {
    // An older step 25 has no lock, and the launcher does not run it: that is left to the wizard.
    let fix = if voice_plan::offer(&places.root).is_some() {
        Fix::Setup
    } else if places.at(r"setup\00_wizard_voice.ps1").is_file() {
        Fix::Wizard { step: "voice" }
    } else if places.at(VOICE_SETUP).is_file() {
        Fix::File { file: VOICE_SETUP }
    } else {
        return None;
    };
    let there = voice_plan::count(&places.root);
    let total = voice_plan::FILES.len();
    let (state, found) = if there == total {
        (Condition::Ok, message(keys::VOICE_OK, []))
    } else if voice_plan::has_part(&places.at("voice")) {
        (Condition::Attention, message(keys::VOICE_UNFINISHED, []))
    } else if there > 0 {
        (Condition::Attention, message(keys::VOICE_PARTIAL, [("missing", (total - there).into()), ("total", total.into())]))
    } else {
        (Condition::Missing, message(keys::VOICE_NONE, []))
    };
    Some(Component { optional: true, fix, ..component("voice", "voice", state, vec![found]) })
}

/// The game itself: the world wakes and lives without it, only "Play" asks for it (verdict.rs).
pub fn client(places: &Places) -> Component {
    let game = client_plan::game(&places.root);
    let is_own = game.is_link();
    let (there, found) = match game {
        Game::None => (false, message(keys::CLIENT_NONE, [])),
        Game::Here => (true, message(keys::CLIENT_OK, [])),
        Game::Own { path } => (true, message(keys::CLIENT_OWN, [("path", path.into())])),
        Game::Lost { path } => (false, message(keys::CLIENT_LOST, [("path", path.into())])),
    };
    let entry = match read_text(&places.hosts) {
        FileText::Text(hosts) if hosts_has_login(&hosts) => None,
        FileText::Unreadable => Some(unreadable(&places.hosts.to_string_lossy())),
        FileText::Text(_) | FileText::Absent => Some(message(keys::CLIENT_NO_HOSTS, [])),
    };
    let (state, messages) = match (there, entry) {
        (false, _) => (Condition::Missing, vec![found]),
        (true, None) => (Condition::Ok, vec![found]),
        // That it is in place is said by these words too; which folder it is in is not.
        (true, Some(entry)) => (Condition::Attention, if is_own { vec![found, entry] } else { vec![entry] }),
    };
    let wizard = component("client", "client", state, messages);
    let fix = if client_plan::has_step(&places.root) { Fix::Client } else { wizard.fix };
    Component { fix, ..wizard }
}

/// Unlike `installing` it closes nothing: the world lives without this part.
pub fn is_being_made(one: &mut Component) {
    one.state = Condition::Installing;
    one.messages = vec![message(keys::INSTALLING, [])];
}

pub fn has_no_tables(database: &mut Component) {
    database.state = Condition::Missing;
    database.blocks_launch = true;
    database.messages = vec![message(keys::DATABASE_NOT_FINISHED, [])];
}
