// The pages the game server itself shows in a browser of this computer (src\aibots\AiMap.java): the map of the world and
// the author's pages beside it (src\aibots\web). The launcher finds out whether they are there and opens their address; what it asks of
// the web server behind them itself is in module_api.rs, author_settings.rs and world_action.rs.

use std::path::Path;

use serde::{Deserialize, Serialize};

use crate::running::{Activity, PortService};
use crate::text::{read_text, FileText};

/// The settings of the bots, made by the server at its first start. It holds no password; its neighbours may, and they are never
/// opened.
pub const LIFE_INI: &str = r"server\game\data\aibots\life.ini";
/// The port of the pages, 0 - they are switched off.
const PORT_KEY: &str = "MapPort";

#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum Page {
    Map,
    Ai,
    Settings,
    Crystals,
    GmShop,
    Buffer,
    Textbook,
    Rank,
    Quests,
    DungeonLab,
    RaidLab,
}

impl Page {
    pub fn address(self, port: u16) -> String {
        let file = match self {
            Page::Map => "",
            Page::Ai => "ai.html",
            Page::Settings => "settings.html",
            Page::Crystals => "crystals.html",
            Page::GmShop => "gmshop.html",
            Page::Buffer => "buffer.html",
            Page::Textbook => "textbook.html",
            Page::Rank => "rank.html",
            Page::Quests => "quests.html",
            Page::DungeonLab => "dlab.html",
            Page::RaidLab => "rlab.html",
        };
        format!("http://127.0.0.1:{port}/{file}")
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MapPort {
    Port(u16),
    Off,
    /// There is no file: the server has never been started.
    NeverStarted,
    /// The file was not read, or there is no number under the key. The usual number is not guessed.
    Unknown,
}

/// As the server reads it (AiLife.java): any case of the key, the last one counts, a number is cut to the ports there are.
pub fn parse_port(text: &str) -> MapPort {
    let lines = text.lines().rev().filter(|line| !line.trim_start().starts_with('#'));
    let value = lines.filter_map(|line| line.split_once('=')).find(|(key, _)| key.trim().eq_ignore_ascii_case(PORT_KEY));
    match value.map(|(_, value)| value.trim().parse::<f64>()) {
        Some(Ok(number)) if number.is_finite() => match number.clamp(0.0, f64::from(u16::MAX)) as u16 {
            0 => MapPort::Off,
            port => MapPort::Port(port),
        },
        _ => MapPort::Unknown,
    }
}

pub fn read_port(root: &Path) -> MapPort {
    match read_text(&root.join(LIFE_INI)) {
        FileText::Text(text) => parse_port(&text),
        FileText::Absent => MapPort::NeverStarted,
        FileText::Unreadable => MapPort::Unknown,
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum PagesState {
    Open,
    Asleep,
    /// The game server still loads.
    Waking,
    /// Switched off in the settings of the bots.
    Off,
    NeverStarted,
    /// Another program listens on the port.
    Occupied,
    /// The game server works, and nobody listens on the port.
    Silent,
    Unknown,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Pages {
    pub state: PagesState,
    pub port: Option<u16>,
    pub occupied_by: Option<String>,
}

/// `game` - what the game server does. `listener` - who is on a port: Running means the game server itself.
pub fn judge(port: MapPort, game: Activity, under_way: bool, listener: impl FnOnce(u16) -> PortService) -> Pages {
    let plain = |state| Pages { state, port: None, occupied_by: None };
    let port = match port {
        MapPort::Off => return plain(PagesState::Off),
        // The server makes the file before it opens its port: without it this is no server of this folder.
        MapPort::NeverStarted if game == Activity::Running => return plain(PagesState::Unknown),
        MapPort::NeverStarted => return plain(PagesState::NeverStarted),
        MapPort::Unknown => return plain(PagesState::Unknown),
        MapPort::Port(port) => port,
    };
    let with_port = |state, occupied_by| Pages { state, port: Some(port), occupied_by };
    match game {
        Activity::Running => {
            let service = listener(port);
            let state = match service.activity {
                Activity::Running => PagesState::Open,
                Activity::Occupied => PagesState::Occupied,
                Activity::Stopped => PagesState::Silent,
                _ => PagesState::Unknown,
            };
            with_port(state, service.occupied_by)
        }
        Activity::Unknown => with_port(PagesState::Unknown, None),
        Activity::Starting => with_port(PagesState::Waking, None),
        _ if under_way => with_port(PagesState::Waking, None),
        _ => with_port(PagesState::Asleep, None),
    }
}
