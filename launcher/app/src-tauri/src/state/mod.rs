// What is installed: one entry per component of the setup wizard (setup\00_wizard.bat). Read-only. The core gives message keys
// and their arguments, never words: the words live in src\i18n.

pub mod build_record;
mod components;
pub mod keys;

use std::path::{Path, PathBuf};

use serde::Serialize;
use serde_json::{Map, Value};

use self::build_record::HashMemo;
#[cfg(test)]
pub use self::components::geodata_of;
pub use self::components::{bots_failed, is_for_the_wizard, local_database_is_broken, memory_model_bytes, models, schema, start_llm_knows, Log, Schema};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Condition {
    Ok,
    Attention,
    Missing,
    /// A step makes it right now: what it is will be known when the step ends.
    Installing,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Message {
    pub key: &'static str,
    pub args: Map<String, Value>,
}

/// What installs or repairs a component. A wizard step is given by its name: the numbers differ between versions.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(tag = "kind", rename_all = "camelCase")]
pub enum Fix {
    /// The id of the step in setup\00_wizard_text.json without "s_".
    Wizard { step: &'static str },
    /// The launcher itself: "Intelligence", the tab "Local".
    LocalAi,
    /// The launcher itself: "Repair" on the page of the diagnostics.
    Repair,
    /// The launcher itself: the card of the game on the page of the diagnostics.
    Client,
    /// The launcher itself: "Install" on the page of the setup.
    Setup,
    /// A file of the project to start by hand.
    File { file: &'static str },
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Component {
    pub id: &'static str,
    pub state: Condition,
    /// This kind of component can close the launch at all; the others only give remarks, and the client closes "Play" (verdict.rs).
    pub launch_part: bool,
    /// The world cannot be started now because of it. Not the same as `state`: an old build of the bots still starts.
    pub blocks_launch: bool,
    /// The game works in full without it.
    pub optional: bool,
    /// A key of keys::REMARKS: worth repairing, though the launch is open.
    pub remark: Option<&'static str>,
    pub messages: Vec<Message>,
    pub fix: Fix,
}

/// Where the checks look.
pub struct Places {
    pub root: PathBuf,
    pub hosts: PathBuf,
}

impl Places {
    /// The real hosts file of this Windows.
    pub fn of_project(root: &Path) -> Self {
        let windows = std::env::var_os("SystemRoot").unwrap_or_else(|| r"C:\Windows".into());
        Self { root: root.to_path_buf(), hosts: Path::new(&windows).join(r"System32\drivers\etc\hosts") }
    }

    fn at(&self, relative: &str) -> PathBuf {
        self.root.join(relative)
    }
}

/// What is installed of the language models: the program and the file of the model.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct Models {
    /// Talks of the bots (4B).
    pub chat: bool,
    /// start_llm.bat will start it: the program, the file, and the models are not switched off (llm_switch.rs).
    pub chat_starts: bool,
    /// Memory and the chronicle (8B).
    pub memory: bool,
    /// The same, and the switch of the 8B model alone: llm\use_8b.txt.
    pub memory_starts: bool,
}

/// All components in the order of the wizard steps; without the voice when this version of the project has none.
pub fn check_all(places: &Places, memo: &mut HashMemo, log: Log) -> Vec<Component> {
    let mut core = components::core(places);
    let database = components::database(places, log);
    let bots = components::bots(places, memo, log);
    // The wizard opens the launch by the database and the bots alone. Here the core closes it without Java, else only as the
    // step before them: they cannot be made without it.
    core.blocks_launch |= core.state != Condition::Ok && (database.blocks_launch || bots.blocks_launch);
    let mut all = vec![core, database, components::geodata(places, log), bots, components::llm(places)];
    all.extend(components::voice(places));
    all.push(components::client(places));
    all
}

/// The files say less than what is known of the works of the launcher. `loads`, `loads_voice` - step 37, step 25 works or is to come; `no_tables` - the log of
/// step 02 ends well, and that was before a work that has broken off.
pub fn correct(components: &mut [Component], loads: bool, loads_voice: bool, no_tables: bool) {
    for one in components {
        match one.id {
            "client" if loads => components::is_being_made(one),
            "voice" if loads_voice => components::is_being_made(one),
            "database" if no_tables && one.state == Condition::Ok => components::has_no_tables(one),
            _ => {}
        }
    }
}
