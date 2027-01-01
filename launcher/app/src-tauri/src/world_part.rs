// The part "world" of the state of the game server (src\aibots\AiConsoleWorld.java, ADR-2003): whether the world can be put to sleep and
// restarted from here, what goes on with it, and which folder it is of. It comes with GET /api/ai/state and with every answer of the
// three paths; the launcher decides by it and not by "ok". Here is only the reading: nothing is asked and nothing is sent.
// Two folders of the game on one computer may have the same port of the pages, so a world is ours only by its "home".

use std::path::Path;

use serde::Serialize;
use serde_json::Value;

use crate::local_db::is_remark;
use crate::module_api::{cut, REFUSAL_MAX};
use crate::text::read_bytes_patiently;

/// The working folder of the game server.
const HOME: &str = r"server\game";
const GAME_START: &str = r"run\game.bat";

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Phase {
    Up,
    Countdown,
    Saving,
    /// A countdown was cancelled, its thread has not ended yet.
    Cancelling,
    /// The saving broke off, and the process stays.
    Broken,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Kind {
    Stop,
    Restart,
}

/// Who started the countdown.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum By {
    /// The paths of the console: this launcher, also before it was opened again.
    Console,
    /// The window of the server, a GM, the schedule.
    Other,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct WorldPart {
    pub home: String,
    pub phase: Phase,
    pub kind: Option<Kind>,
    pub by: Option<By>,
    /// Seconds.
    pub left: u32,
}

/// What an answer says about the world.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Said {
    /// No such part: a version of the project before the three paths.
    NotServed,
    /// The server could not say it, or it is not what the launcher knows: a phase it does not know closes the buttons too.
    NotUnderstood,
    /// The three paths cannot act; the words of the server.
    Blind {
        home: String,
        why: Option<String>,
    },
    World(WorldPart),
}

fn part_of(part: &Value) -> Option<Said> {
    let part = part.as_object()?;
    let word = |name: &str| part.get(name).and_then(Value::as_str);
    let home = word("home")?.to_string();
    if !part.get("stop")?.as_bool()? {
        return Some(Said::Blind { home, why: word("why").map(|why| cut(why, REFUSAL_MAX)) });
    }
    let phase = match word("phase")? {
        "up" => Phase::Up,
        "countdown" => Phase::Countdown,
        "saving" => Phase::Saving,
        "cancelling" => Phase::Cancelling,
        "broken" => Phase::Broken,
        _ => return None,
    };
    let kind = match word("kind") {
        None => None,
        Some("stop") => Some(Kind::Stop),
        Some("restart") => Some(Kind::Restart),
        Some(_) => return None,
    };
    // Whoever another one is, it is not us.
    let by = word("by").map(|by| if by == "console" { By::Console } else { By::Other });
    let left = part.get("left")?.as_i64()?.clamp(0, i64::from(u32::MAX)) as u32;
    // A countdown to nobody knows what is not one to follow.
    if matches!(phase, Phase::Countdown | Phase::Saving) && kind.is_none() {
        return None;
    }
    Some(Said::World(WorldPart { home, phase, kind, by, left }))
}

/// The body of an answer with HTTP 200: of the state or of one of the three paths.
pub fn said(body: &[u8]) -> Said {
    let Ok(Value::Object(answer)) = serde_json::from_slice(body) else {
        return Said::NotUnderstood;
    };
    match answer.get("world") {
        None => Said::NotServed,
        Some(part) => part_of(part).unwrap_or(Said::NotUnderstood),
    }
}

/// The refusal of one of the three paths, in the words of the server.
pub fn refusal(body: &[u8]) -> Option<String> {
    let answer: Value = serde_json::from_slice(body).ok()?;
    let error = answer.get("error")?.as_str().filter(|text| !text.is_empty())?;
    Some(cut(error, REFUSAL_MAX))
}

/// A path to compare: in any case of the letters, with any slashes, without the last one.
pub fn plain_path(path: &str) -> String {
    path.replace('/', r"\").trim_end_matches('\\').to_lowercase()
}

/// The world is the one of this folder.
pub fn same_home(home: &str, root: &Path) -> bool {
    plain_path(home) == plain_path(&root.join(HOME).to_string_lossy())
}

/// The file starts the server again when it ends with the code 2: `if %ERRORLEVEL%==2 goto start`. Without it a "restart" would only
/// put the world to sleep.
pub fn starts_again(text: &str) -> bool {
    text.split(['\r', '\n']).filter(|line| !is_remark(line)).map(str::to_lowercase).any(|line| {
        let words: Vec<&str> = line.split(|c: char| !c.is_ascii_alphanumeric()).collect();
        ["errorlevel", "2", "goto"].iter().all(|word| words.contains(word))
    })
}

/// The start file of the game server of this folder has the loop; a file that cannot be read has not.
pub fn has_restart_loop(root: &Path) -> bool {
    // In any code page: the words looked for are plain Latin.
    let text = |bytes: Vec<u8>| bytes.into_iter().map(char::from).collect::<String>();
    read_bytes_patiently(&root.join(GAME_START)).is_ok_and(|bytes| starts_again(&text(bytes)))
}
