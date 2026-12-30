// What the launcher does on the server of the world besides the settings of life.ini (ADR-2001): the buttons of the author's pages
// settings.html and ai.html. A closed list: the page names an action and its data, the path and the body are made here, and nothing
// is sent when the data is not what the server takes. The forms of the bodies are the ones of AiConsole.java, AiConsoleTraders.java
// and AiModels.java; tests\author_pages_tests.rs checks them and the list of the paths against the module.
// The key of the cloud goes through here once, from the page to the server: CloudKey never shows it, the Debug of a request shows no
// body, and an answer that says it does not reach the page.

use std::collections::BTreeMap;
use std::fmt;
use std::time::Duration;

use serde::{Deserialize, Serialize};
use serde_json::{json, Map, Value};

use crate::author_settings::{sent, value_fits, Ask, Outcome, Rejected};
use crate::local_http::Request;
use crate::module_api::{self, Acted, KEY_MAX, WRITE_LIMIT};

pub const BOTS: &str = "/api/ai/bots";
pub const BOTS_SET: &str = "/api/ai/bots/set";
pub const CLOUD_SETTINGS: &str = "/api/ai/cloud/settings";
pub const CLOUD_KEY: &str = "/api/ai/cloud/key";
pub const CLOUD_TEST: &str = "/api/ai/cloud/test";
pub const CLOUD_MODELS: &str = "/api/ai/cloud/models";
pub const CLOUD_USAGE_RESET: &str = "/api/ai/cloud/usage/reset";
pub const MODES: &str = "/api/ai/modes";
pub const COMPANIONS_RELEASE: &str = "/api/ai/companions/release";
pub const PUPPETS_RELEASE: &str = "/api/ai/puppets/release";
pub const AGENT: &str = "/api/ai/agent";
pub const TRADERS: &str = "/api/ai/traders";
pub const SIGNS_OPEN: &str = "/api/ai/signs/open";
pub const SIGNS_NEXT: &str = "/api/ai/signs/next";
pub const CRYSTALS_RELOAD: &str = "/api/ai/crystals/reload";
pub const WORLD_STOP: &str = "/api/ai/world/stop";
pub const WORLD_RESTART: &str = "/api/ai/world/restart";
pub const WORLD_CANCEL: &str = "/api/ai/world/cancel";

/// The server itself waits for the cloud up to 120 seconds (CloudTimeoutSeconds) after 5 for the connection.
pub const CLOUD_LIMIT: Duration = Duration::from_secs(150);
/// The key: the server encrypts it by a PowerShell of its own, up to 15 seconds, and may first wait for another such run (AiCloudKey).
pub const KEY_LIMIT: Duration = Duration::from_secs(40);
/// Characters of a name of a bot, an owner or an animated NPC: the longest names of the game are far shorter.
pub const NAME_MAX: usize = 100;
/// Settings of the cloud in one action (AiCloudSettings knows 21).
pub const VALUES_MAX: usize = 40;
const CLOUD_PREFIX: &str = "Cloud";
/// AiCloudKey.MAX_KEY: a key is one line of printable Latin without spaces.
pub const SECRET_MAX: usize = 512;
/// AiConsoleTraders.WHOLE: digits of a price.
const PRICE_DIGITS: usize = 10;
/// Java's int: the number of an item, a quest or a boss.
const ID_MAX: u32 = i32::MAX as u32;

/// The key of the cloud model. It is shown nowhere: its Debug is "***".
#[derive(Clone, PartialEq, Eq, Deserialize)]
#[serde(transparent)]
pub struct CloudKey(String);

impl fmt::Debug for CloudKey {
    fn fmt(&self, f: &mut fmt::Formatter) -> fmt::Result {
        f.write_str("***")
    }
}

impl CloudKey {
    /// As the server cuts it (AiCloudKey).
    fn text(&self) -> &str {
        self.0.trim()
    }

    fn fits(&self) -> bool {
        let text = self.text();
        !text.is_empty() && text.len() <= SECRET_MAX && text.bytes().all(|byte| byte.is_ascii_graphic())
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum GuideAct {
    Approve,
    Reject,
    /// Look into it once more.
    Again,
    /// Take this quest first: there may be no guide yet.
    Quest,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum GuideKind {
    #[default]
    Quest,
    Raid,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum TraderOp {
    On,
    Off,
    /// A price of the owner.
    Price,
    /// Back to the price the server counts.
    Auto,
    Remove,
    /// Without a price - with the price the server counts.
    Add,
}

#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
#[serde(tag = "kind", rename_all = "camelCase", deny_unknown_fields)]
pub enum WorldAction {
    /// The bots with their models and what they spent.
    Bots,
    BotCloud {
        name: String,
        cloud: bool,
    },
    BotLead {
        name: String,
        lead: bool,
    },
    /// Every bot back to the local model.
    BotsLocal,
    CloudSettings {
        values: BTreeMap<String, String>,
    },
    CloudKey {
        key: CloudKey,
    },
    CloudKeyClear,
    CloudTest {
        strong: bool,
    },
    CloudModels,
    UsageReset,
    Powers {
        on: bool,
    },
    CompanionRelease {
        name: String,
    },
    PuppetRelease {
        owner: String,
        name: String,
    },
    Agent {
        act: GuideAct,
        #[serde(default)]
        guide: GuideKind,
        id: u32,
    },
    Trader {
        op: TraderOp,
        id: u32,
        #[serde(default)]
        price: Option<String>,
    },
    SignsOpen,
    SignsNext,
    CrystalsReload,
    /// The three below are sent only by sleeper.rs, which checks whose world answers.
    WorldStop,
    WorldRestart,
    WorldCancel,
}

/// One name in one line. Never an empty one: the server lets ALL animated NPCs of an owner go when it gets no name.
fn name_fits(name: &str) -> bool {
    !name.trim().is_empty() && name.chars().count() <= NAME_MAX && !name.chars().any(char::is_control)
}

fn cloud_setting_fits(key: &str, value: &str) -> bool {
    let rest = key.strip_prefix(CLOUD_PREFIX).unwrap_or_default();
    let key_fits = !rest.is_empty() && key.len() <= KEY_MAX && rest.bytes().all(|byte| byte.is_ascii_alphanumeric());
    key_fits && value_fits(value)
}

fn price_fits(op: TraderOp, price: Option<&str>) -> bool {
    match (op, price) {
        (TraderOp::Price | TraderOp::Add, Some(price)) => {
            (1..=PRICE_DIGITS).contains(&price.len()) && price.bytes().all(|byte| byte.is_ascii_digit())
        }
        (TraderOp::Price, None) | (_, Some(_)) => false,
        (_, None) => true,
    }
}

impl WorldAction {
    /// The action the page asks for. What is wrong with it is not told: the words of serde quote the data, and that may be the key.
    pub fn of(asked: Value) -> Result<Self, Rejected> {
        let action: Self = serde_json::from_value(asked).map_err(|_| Rejected::NotAnAction)?;
        if action.fits() {
            Ok(action)
        } else {
            Err(Rejected::NotAnAction)
        }
    }

    fn fits(&self) -> bool {
        match self {
            Self::BotCloud { name, .. } | Self::BotLead { name, .. } | Self::CompanionRelease { name } => name_fits(name),
            Self::PuppetRelease { owner, name } => name_fits(owner) && name_fits(name),
            Self::CloudSettings { values } => {
                (1..=VALUES_MAX).contains(&values.len()) && values.iter().all(|(key, value)| cloud_setting_fits(key, value))
            }
            Self::CloudKey { key } => key.fits(),
            Self::Agent { id, .. } => *id <= ID_MAX,
            Self::Trader { op, id, price } => *id <= ID_MAX && price_fits(*op, price.as_deref()),
            _ => true,
        }
    }

    /// It puts the world to sleep or restarts it: the page asks for that by commands of their own.
    pub fn is_of_the_sleep(&self) -> bool {
        matches!(self, Self::WorldStop | Self::WorldRestart | Self::WorldCancel)
    }

    /// The path, the body and the time it may take.
    fn parts(&self) -> (&'static str, Value, Duration) {
        let quick = |path, body| (path, body, WRITE_LIMIT);
        match self {
            Self::Bots => quick(BOTS, json!({})),
            Self::BotCloud { name, cloud } => quick(BOTS_SET, json!({ "name": name, "cloud": cloud })),
            Self::BotLead { name, lead } => quick(BOTS_SET, json!({ "name": name, "lead": lead })),
            Self::BotsLocal => quick(BOTS_SET, json!({ "all": false })),
            Self::CloudSettings { values } => quick(CLOUD_SETTINGS, json!(values)),
            Self::CloudKey { key } => (CLOUD_KEY, json!({ "key": key.text() }), KEY_LIMIT),
            Self::CloudKeyClear => (CLOUD_KEY, json!({ "clear": true }), KEY_LIMIT),
            Self::CloudTest { strong } => (CLOUD_TEST, json!({ "strong": strong }), CLOUD_LIMIT),
            Self::CloudModels => (CLOUD_MODELS, json!({}), CLOUD_LIMIT),
            Self::UsageReset => quick(CLOUD_USAGE_RESET, json!({})),
            Self::Powers { on } => quick(MODES, json!({ "powers": on })),
            Self::CompanionRelease { name } => quick(COMPANIONS_RELEASE, json!({ "name": name })),
            Self::PuppetRelease { owner, name } => quick(PUPPETS_RELEASE, json!({ "owner": owner, "name": name })),
            Self::Agent { act: GuideAct::Quest, id, .. } => quick(AGENT, json!({ "act": GuideAct::Quest, "id": id })),
            Self::Agent { act, guide, id } => quick(AGENT, json!({ "act": act, "kind": guide, "id": id })),
            Self::Trader { op, id, price: Some(price) } => quick(TRADERS, json!({ "op": op, "id": id, "price": price })),
            Self::Trader { op, id, price: None } => quick(TRADERS, json!({ "op": op, "id": id })),
            Self::SignsOpen => quick(SIGNS_OPEN, json!({})),
            Self::SignsNext => quick(SIGNS_NEXT, json!({})),
            Self::CrystalsReload => quick(CRYSTALS_RELOAD, json!({})),
            // An empty object, not an empty body: the server fails on that one.
            Self::WorldStop => quick(WORLD_STOP, json!({})),
            Self::WorldRestart => quick(WORLD_RESTART, json!({})),
            Self::WorldCancel => quick(WORLD_CANCEL, json!({})),
        }
    }

    pub fn request(&self, port: u16) -> Request {
        let (path, body, limit) = self.parts();
        module_api::post(port, path, &body, limit)
    }

    /// What must not come back to the page.
    fn secret(&self) -> Option<&str> {
        match self {
            Self::CloudKey { key } => Some(key.text()),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ActionAnswer {
    /// As of a write of a setting; Saved - the server did it. A refusal has the words of the server: its error, else its "line".
    pub outcome: Outcome,
    /// It was done, and the server has something to say all the same (the list of the crystals was read with an error).
    pub warning: Option<String>,
    /// The rest of the answer of the server, without "ok" and "error"; None - there is nothing more.
    pub data: Option<Map<String, Value>>,
}

impl ActionAnswer {
    pub fn plain(outcome: Outcome) -> Self {
        Self { outcome, warning: None, data: None }
    }
}

/// Sends the action to the server of this folder (author_settings::live_port).
pub fn run(action: &WorldAction, port: u16, ask: Ask) -> ActionAnswer {
    match sent(ask(&action.request(port))) {
        Ok(answer) => {
            let Acted { written, warning, data } = module_api::acted_of(&answer, action.secret());
            ActionAnswer { outcome: written.into(), warning, data }
        }
        Err(outcome) => ActionAnswer::plain(outcome),
    }
}
