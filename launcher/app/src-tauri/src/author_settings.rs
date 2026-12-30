// The settings of the bots (life.ini) on a screen of the launcher (ADR-0100, ADR-2001): the table of the keys the launcher knows, and
// how it is put together with what the server says. The server is the truth of the kind, the tab, the choices, the value, the comment
// and the order: a key the author moved simply stands on its new tab, a key the launcher does not know is shown by its name and
// comment, and a key the server does not have is not shown on a live world (the exe and the module may be of different versions after
// an update). The table gives the bounds and the unit of a key and what a sleeping world shows; the bounds come from
// AiLife.readConfig (src\aibots\AiLife.java), the words - from ru.ts / en.ts ("setting.<Key>.*"); tests\author_pages_tests.rs
// checks both against the module.
// The world lives - the values come from the server and a change goes to it, and with them go the other parts of its state (module_api.rs);
// otherwise they are read from life.ini of this folder, and nothing can be changed here.

use std::collections::HashMap;
use std::path::Path;

use serde::Serialize;

use crate::local_http::{Answer, HttpError, Request};
use crate::module_api::{self, Parts, ServerSetting, State, Written, NOTE_MAX, NOT_SERVED, OK};
use crate::pages::{Pages, PagesState, LIFE_INI};
use crate::text::{is_absent, read_bytes, FileText};

/// AiConsole.Kind in lower case.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Kind {
    Number,
    Bool,
    Choice,
    Text,
}

impl Kind {
    pub fn name(self) -> &'static str {
        match self {
            Kind::Number => "number",
            Kind::Bool => "bool",
            Kind::Choice => "choice",
            Kind::Text => "text",
        }
    }

    /// A kind the launcher does not know is shown as text: the server checks what is written.
    fn of(name: &str) -> Kind {
        [Kind::Number, Kind::Bool, Kind::Choice].into_iter().find(|kind| kind.name() == name).unwrap_or(Kind::Text)
    }
}

/// AiConsole.TABS: the tab of the author's page; Other - one the launcher does not know, or none: the key is shown all the same.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Tab {
    Server,
    Bots,
    Ai,
    Other,
}

impl Tab {
    pub fn name(self) -> &'static str {
        match self {
            Tab::Server => "server",
            Tab::Bots => "bots",
            Tab::Ai => "ai",
            Tab::Other => "other",
        }
    }

    fn of(name: Option<&str>) -> Tab {
        [Tab::Server, Tab::Bots, Tab::Ai].into_iter().find(|tab| Some(tab.name()) == name).unwrap_or(Tab::Other)
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Unit {
    Seconds,
    Minutes,
    Hours,
    /// An hour of the server's clock, 0..23.
    HourOfDay,
    PerHour,
    PerMinute,
    Adena,
    Percent,
    Pixels,
    /// Times the core's own.
    Times,
    /// The distance of the game world.
    GameUnits,
}

/// What the server will use: a value out of them is put into them, a fraction of an integer key is cut.
#[derive(Debug, Clone, Copy, PartialEq, Serialize)]
pub struct Bounds {
    pub min: f64,
    pub max: Option<f64>,
    /// Java's (int): the fraction is cut, and nothing goes over 2 147 483 647.
    pub integer: bool,
    /// Besides min..max the server takes 0: it has a meaning of its own (MobChaseRange: 0 - as in the core).
    pub zero: bool,
}

/// The source of the module a bound is taken from.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Source {
    Life,
    Console,
    Panel,
    Karma,
}

/// A piece of a line of the module: the guard finds it there, else the bounds may be out of date. Only the guard reads it.
#[derive(Debug, Clone, Copy)]
#[cfg_attr(not(test), allow(dead_code))]
pub struct Piece {
    pub file: Source,
    pub text: &'static str,
}

#[derive(Debug, Clone, Copy)]
pub struct Known {
    pub key: &'static str,
    pub kind: Kind,
    /// For a sleeping world only: a live one names the tab itself.
    pub tab: Tab,
    pub bounds: Option<Bounds>,
    pub unit: Option<Unit>,
    /// Only for Choice: what the server takes when the world sleeps (on a live world - its own list).
    pub choices: &'static [&'static str],
    /// Where the bounds, the unit and the choices come from (tests\author_pages_tests.rs).
    #[cfg_attr(not(test), allow(dead_code))]
    pub from: &'static [Piece],
}

const INT_MAX: f64 = 2_147_483_647.0;
const PK_PLAYERS: &[&str] = &["never", "grudge", "any"];

const fn life(text: &'static str) -> Piece {
    Piece { file: Source::Life, text }
}

const fn number(min: f64, max: Option<f64>, integer: bool) -> Option<Bounds> {
    Some(Bounds { min, max, integer, zero: false })
}

const fn known(
    key: &'static str,
    kind: Kind,
    tab: Tab,
    bounds: Option<Bounds>,
    unit: Option<Unit>,
    from: &'static [Piece],
) -> Known {
    Known { key, kind, tab, bounds, unit, choices: &[], from }
}

const fn switch(key: &'static str, tab: Tab, from: &'static [Piece]) -> Known {
    known(key, Kind::Bool, tab, None, None, from)
}

/// fee() of AiLife: (int) Math.max(0, Math.min(Integer.MAX_VALUE, num(value, def))).
const FEE: Piece = life("return (int) Math.max(0, Math.min(Integer.MAX_VALUE, num(value, def)));");
const FEE_BOUNDS: Option<Bounds> = number(0.0, Some(INT_MAX), true);

/// The weight of one group of the professions of the new bots: "Mix" + a name of AiLife.MIX_GROUPS. 0 - none of that group.
const fn mix(key: &'static str) -> Known {
    known(key, Kind::Number, Tab::Bots, number(0.0, Some(1000.0), true), None, MIX)
}

const MIX: &[Piece] = &[
    life("classMix[group] = Math.max(0, Math.min(1000, (int) num(value, MIX_DEFAULT[group]))); // 0 is a value"),
    life(r#"static final String MIX_KEY = "Mix";"#),
    life(r#"static final List<String> MIX_GROUPS = List.of("Spoilers", "Crafters", "Nukers", "Archers", "Fighters", "Buffers", "Healers", "Daggers", "Tanks", "Summoners");"#),
];

use Tab::{Ai, Bots, Server};

/// In the order of AiConsole.SETTINGS: a sleeping world shows its keys as a live one does.
#[rustfmt::skip]
pub const TABLE: &[Known] = &[
    known("LlmTimeoutSeconds", Kind::Number, Ai, number(10.0, Some(600.0), true), Some(Unit::Seconds), &[life(r#"case "llmtimeoutseconds" -> _timeout = Math.max(10, Math.min(600, (int) num(value, 60)));"#)]),
    known("LifeTimeoutSeconds", Kind::Number, Ai, number(30.0, Some(1800.0), true), Some(Unit::Seconds), &[life(r#"case "lifetimeoutseconds" -> _lifeTimeout = Math.max(30, Math.min(1800, (int) num(value, 1200)));"#)]),
    known("StrategyMinutes", Kind::Number, Bots, number(2.0, None, false), Some(Unit::Minutes), &[life(r#"case "strategyminutes" -> _strategyMs = (long) (Math.max(2, num(value, 120)) * 60_000);"#)]),
    known("ChronicleWeight", Kind::Number, Bots, number(1.0, None, true), None, &[life(r#"case "chronicleweight" -> _chronicleWeight = Math.max(1, (int) num(value, 8));"#)]),
    known("ChronicleMinutes", Kind::Number, Bots, number(5.0, None, false), Some(Unit::Minutes), &[life(r#"case "chronicleminutes" -> _chronicleMs = (long) (Math.max(5, num(value, 30)) * 60_000);"#)]),
    known("AmbientTalkMinutes", Kind::Number, Bots, number(0.0, None, false), Some(Unit::Minutes), &[life(r#"case "ambienttalkminutes" -> _ambientMs = (long) (Math.max(0, num(value, 6)) * 60_000);"#)]),
    known("PkPerHour", Kind::Number, Bots, number(0.0, Some(10.0), false), Some(Unit::PerHour), &[life(r#"case "pkperhour" -> _pkPerHour = Math.max(0, Math.min(10, num(value, 0.4)));"#)]),
    Known {
        key: "PkPlayers",
        kind: Kind::Choice,
        tab: Bots,
        bounds: None,
        unit: None,
        choices: PK_PLAYERS,
        from: &[
            life(r#"case "pkplayers" -> _pkPlayers = value.toLowerCase(Locale.ROOT);"#),
            Piece { file: Source::Console, text: r#"static final List<String> PK_PLAYERS = List.of("never", "grudge", "any");"# },
        ],
    },
    known("DuelPerHour", Kind::Number, Bots, number(0.0, Some(20.0), false), Some(Unit::PerHour), &[life(r#"case "duelperhour" -> _duelPerHour = Math.max(0, Math.min(20, num(value, 0.5)));"#)]),
    known("PvpPerHour", Kind::Number, Bots, number(0.0, Some(20.0), false), Some(Unit::PerHour), &[life(r#"case "pvpperhour" -> _pvpPerHour = Math.max(0, Math.min(20, num(value, 0.25)));"#)]),
    known("ProfessionFee1", Kind::Number, Server, FEE_BOUNDS, Some(Unit::Adena), &[life(r#"case "professionfee1" -> PROFESSION_FEES[0][0] = fee(value, AiBrain.PROFESSION_FEE_1);"#), FEE]),
    known("ProfessionFee2", Kind::Number, Server, FEE_BOUNDS, Some(Unit::Adena), &[life(r#"case "professionfee2" -> PROFESSION_FEES[0][1] = fee(value, AiBrain.PROFESSION_FEE_2);"#), FEE]),
    known("ProfessionFee3", Kind::Number, Server, FEE_BOUNDS, Some(Unit::Adena), &[life(r#"case "professionfee3" -> PROFESSION_FEES[0][2] = fee(value, AiBrain.PROFESSION_FEE_3);"#), FEE]),
    known("BotProfessionFee1", Kind::Number, Bots, FEE_BOUNDS, Some(Unit::Adena), &[life(r#"case "botprofessionfee1" -> PROFESSION_FEES[1][0] = fee(value, AiBrain.BOT_PROFESSION_FEE_1);"#), FEE]),
    known("BotProfessionFee2", Kind::Number, Bots, FEE_BOUNDS, Some(Unit::Adena), &[life(r#"case "botprofessionfee2" -> PROFESSION_FEES[1][1] = fee(value, AiBrain.BOT_PROFESSION_FEE_2);"#), FEE]),
    known("BotProfessionFee3", Kind::Number, Bots, FEE_BOUNDS, Some(Unit::Adena), &[life(r#"case "botprofessionfee3" -> PROFESSION_FEES[1][2] = fee(value, AiBrain.BOT_PROFESSION_FEE_3);"#), FEE]),
    known("BotCraftFeePercent", Kind::Number, Bots, number(0.0, Some(100.0), true), Some(Unit::Percent), &[life(r#"case "botcraftfeepercent" -> _botCraftFeePercent = Math.max(0, Math.min(100, (int) num(value, 100)));"#)]),
    known("SupplyHoursMin", Kind::Number, Bots, number(0.5, Some(48.0), false), Some(Unit::Hours), &[life(r#"case "supplyhoursmin" -> _supplyHoursMin = Math.max(0.5, Math.min(48, num(value, 2)));"#)]),
    known("SupplyHoursBase", Kind::Number, Bots, number(0.5, Some(48.0), false), Some(Unit::Hours), &[life(r#"case "supplyhoursbase" -> _supplyHoursBase = Math.max(0.5, Math.min(48, num(value, 4)));"#)]),
    known("SupplyHoursMax", Kind::Number, Bots, number(0.5, Some(72.0), false), Some(Unit::Hours), &[life(r#"case "supplyhoursmax" -> _supplyHoursMax = Math.max(0.5, Math.min(72, num(value, 12)));"#)]),
    known("SupplySharePercent", Kind::Number, Bots, number(0.0, Some(100.0), true), Some(Unit::Percent), &[life(r#"case "supplysharepercent" -> _supplySharePercent = Math.max(0, Math.min(100, (int) num(value, 50)));"#)]),
    known("PanelWidth", Kind::Number, Server, number(620.0, Some(1880.0), true), Some(Unit::Pixels), &[life(r#"case "panelwidth" -> _panelWidth = Math.max(AiPanel.NARROW, Math.min(1880, (int) num(value, AiPanel.WIDE)));"#), Piece { file: Source::Panel, text: "static final int NARROW = 620;" }]),
    switch("ClanCrests", Server, &[life(r#"case "clancrests" -> _clanCrests = !value.equalsIgnoreCase("false");"#)]),
    switch("CursedAura", Server, &[life(r#"case "cursedaura" -> _cursedAura = value.equalsIgnoreCase("true");"#)]),
    known("ClanChatMinutes", Kind::Number, Bots, number(0.0, None, false), Some(Unit::Minutes), &[life(r#"case "clanchatminutes" -> _clanChatMs = (long) (Math.max(0, num(value, 18)) * 60_000);"#)]),
    known("SiegeHour", Kind::Number, Server, number(0.0, Some(23.0), true), Some(Unit::HourOfDay), &[life(r#"case "siegehour" -> _siegeHour = Math.max(0, Math.min(23, (int) num(value, 20)));"#)]),
    switch("ClanAnnounce", Server, &[life(r#"case "clanannounce" -> _clanAnnounce = !value.equalsIgnoreCase("false");"#)]),
    switch("OnlyWhenIdle", Ai, &[life(r#"case "onlywhenidle" -> _onlyWhenIdle = !value.equalsIgnoreCase("false");"#)]),
    known("ChatLaneJobs", Kind::Text, Ai, None, None, &[life(r#"case "chatlanejobs" -> _chatLaneJobs = jobSet(value);"#)]),
    known("ChatJobsPerMinute", Kind::Number, Ai, number(1.0, Some(20.0), true), Some(Unit::PerMinute), &[life(r#"case "chatjobsperminute" -> _chatJobsPerMinute = Math.max(1, Math.min(20, (int) num(value, 3)));"#)]),
    known("ChatJobQuietSeconds", Kind::Number, Ai, number(0.0, Some(600.0), false), Some(Unit::Seconds), &[life(r#"case "chatjobquietseconds" -> _chatJobQuietMs = (long) (Math.max(0, Math.min(600, num(value, 60))) * 1000);"#)]),
    switch("ParallelJobs", Ai, &[life(r#"case "paralleljobs" -> parallelJobs = !value.equalsIgnoreCase("false");"#)]),
    switch("TranslitToCyrillic", Ai, &[life(r#"case "translittocyrillic" -> _translit = !value.equalsIgnoreCase("false");"#)]),
    switch("ChatTranslitToLatin", Ai, &[life(r#"case "chattranslittolatin" -> _chatTranslit = !value.equalsIgnoreCase("false");"#)]),
    switch("CompanionSwearing", Ai, &[life(r#"case "companionswearing" -> _swearing = !value.equalsIgnoreCase("false");"#)]),
    known("BanterMinMinutes", Kind::Number, Ai, number(0.0, Some(240.0), true), Some(Unit::Minutes), &[life(r#"case "banterminminutes" -> _banterMin = Math.max(0, Math.min(240, (int) num(value, BANTER_MIN_DEFAULT)));"#)]),
    known("BanterMaxMinutes", Kind::Number, Ai, number(0.0, Some(240.0), true), Some(Unit::Minutes), &[life(r#"case "bantermaxminutes" -> _banterMax = Math.max(0, Math.min(240, (int) num(value, BANTER_MAX_DEFAULT)));"#)]),
    switch("GoalRoads", Bots, &[life(r#"case "goalroads" -> goalRoads = !value.equalsIgnoreCase("false");"#)]),
    switch("ClassManager", Server, &[life(r#"case "classmanager" -> classManager = !value.equalsIgnoreCase("false");"#)]),
    switch("GmShop", Server, &[life(r#"case "gmshop" -> gmShop = !value.equalsIgnoreCase("false");"#)]),
    known("KarmaWashRate", Kind::Number, Server, number(1.0, Some(1000.0), true), Some(Unit::Times), &[life(r#"case "karmawashrate" -> _karmaWashRate = Math.max(1, Math.min(1000, (int) num(value, AiKarma.WASH_RATE_DEFAULT)));"#)]),
    known("KarmaDeathLossPercent", Kind::Number, Server, number(25.0, Some(100.0), true), Some(Unit::Percent), &[life(r#"case "karmadeathlosspercent" -> _karmaDeathLoss = Math.max(AiKarma.CORE_DEATH_LOSS, Math.min(100, (int) num(value, AiKarma.DEATH_LOSS_DEFAULT)));"#), Piece { file: Source::Karma, text: "static final int CORE_DEATH_LOSS = 25;" }]),
    switch("SignsAlwaysOpen", Server, &[life(r#"case "signsalwaysopen" -> signsAlwaysOpen = value.equalsIgnoreCase("true");"#)]),
    switch("SpoilDwarvesOnly", Server, &[life(r#"case "spoildwarvesonly" -> spoilDwarvesOnly = !value.equalsIgnoreCase("false");"#)]),
    switch("HumanTargets", Bots, &[life(r#"case "humantargets" -> humanTargets = !value.equalsIgnoreCase("false");"#)]),
    switch("SignsDungeons", Server, &[life(r#"case "signsdungeons" -> signsDungeons = !value.equalsIgnoreCase("false");"#)]),
    switch("Festival", Server, &[life(r#"case "festival" -> festival = !value.equalsIgnoreCase("false");"#)]),
    switch("EpicsLevel80", Server, &[life(r#"case "epicslevel80" -> epicsLevel80 = !value.equalsIgnoreCase("false");"#)]),
    switch("NpcBuffer", Server, &[life(r#"case "npcbuffer" -> npcBuffer = value.equalsIgnoreCase("true");"#)]),
    switch("Buffs2Hours", Server, &[life(r#"case "buffs2hours" -> buffs2Hours = !value.equalsIgnoreCase("false");"#)]),
    known("HuntSearchRange", Kind::Number, Bots, number(1400.0, Some(6000.0), true), Some(Unit::GameUnits), &[life(r#"case "huntsearchrange" -> huntSearchRange = Math.max(HUNT_SEARCH_MIN, Math.min(HUNT_SEARCH_MAX, (int) num(value, HUNT_SEARCH_DEFAULT)));"#), life("static final int HUNT_SEARCH_MIN = 1400;"), life("static final int HUNT_SEARCH_MAX = 6000;")]),
    known("MobChaseRange", Kind::Number, Server, Some(Bounds { min: 1000.0, max: Some(50_000.0), integer: true, zero: true }), Some(Unit::GameUnits), &[life(r#"case "mobchaserange" -> mobChaseRange = mobChase((int) num(value, MOB_CHASE_DEFAULT));"#), life("return value <= 0 ? 0 : Math.max(MOB_CHASE_MIN, Math.min(MOB_CHASE_MAX, value));"), life("static final int MOB_CHASE_MIN = 1000;"), life("static final int MOB_CHASE_MAX = 50_000;")]),
    switch("HumanWalk", Bots, &[life(r#"case "humanwalk" -> humanWalk = !value.equalsIgnoreCase("false");"#)]),
    switch("FastHunt", Bots, &[life(r#"case "fasthunt" -> fastHunt = !value.equalsIgnoreCase("false");"#)]),
    switch("PartyPairs", Bots, &[life(r#"case "partypairs" -> partyPairs = !value.equalsIgnoreCase("false");"#)]),
    switch("ShowMobLevel", Server, &[life(r#"case "showmoblevel" -> showMobLevel = !value.equalsIgnoreCase("false");"#)]),
    switch("ShowMobAggro", Server, &[life(r#"case "showmobaggro" -> showMobAggro = !value.equalsIgnoreCase("false");"#)]),
    switch("MobDropInfo", Server, &[life(r#"case "mobdropinfo" -> mobDropInfo = !value.equalsIgnoreCase("false");"#)]),
    switch("DebugLabs", Server, &[life(r#"case "debuglabs" -> debugLabs = !value.equalsIgnoreCase("false");"#)]),
    mix("MixSpoilers"),
    mix("MixCrafters"),
    mix("MixNukers"),
    mix("MixArchers"),
    mix("MixFighters"),
    mix("MixBuffers"),
    mix("MixHealers"),
    mix("MixDaggers"),
    mix("MixTanks"),
    mix("MixSummoners"),
];

pub fn known_key(key: &str) -> Option<&'static Known> {
    TABLE.iter().find(|known| known.key.eq_ignore_ascii_case(key))
}

/// One row of the screen, ready to show.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Row {
    /// As the server (or the table, on a sleeping world) spells it.
    pub key: String,
    /// The launcher has its words, its unit and its bounds for it.
    pub known: bool,
    pub kind: Kind,
    /// As in the file; None - the key is not in the file (only when the world sleeps: the server writes it at its start).
    pub value: Option<String>,
    /// For Bool: true / false in any case; None - a value of its own, shown as it is.
    pub switch: Option<bool>,
    /// The comment above the key in life.ini, in English; None - there is none.
    pub note: Option<String>,
    pub tab: Tab,
    pub choices: Vec<String>,
    pub bounds: Option<Bounds>,
    pub unit: Option<Unit>,
}

fn switch_of(kind: Kind, value: Option<&str>) -> Option<bool> {
    let value = value.filter(|_| kind == Kind::Bool)?;
    if value.eq_ignore_ascii_case("true") {
        Some(true)
    } else if value.eq_ignore_ascii_case("false") {
        Some(false)
    } else {
        None
    }
}

fn some_text(text: &str) -> Option<String> {
    Some(module_api::cut(text, NOTE_MAX)).filter(|text| !text.is_empty())
}

/// The rows of a live world in the order of the server. A key of another kind than here is a strange one: its bounds may be wrong.
pub fn merge(server: &[ServerSetting]) -> Vec<Row> {
    let row = |setting: &ServerSetting| {
        let known = TABLE.iter().find(|known| known.key == setting.key && known.kind.name() == setting.kind);
        let kind = Kind::of(&setting.kind);
        // A choice without choices cannot be chosen: it is typed.
        let kind = if kind == Kind::Choice && setting.choices.is_empty() { Kind::Text } else { kind };
        Row {
            key: setting.key.clone(),
            known: known.is_some(),
            kind,
            switch: switch_of(kind, Some(&setting.value)),
            value: Some(setting.value.clone()),
            note: some_text(&setting.note),
            tab: Tab::of(setting.tab.as_deref()),
            choices: setting.choices.clone(),
            bounds: known.and_then(|known| known.bounds),
            unit: known.and_then(|known| known.unit),
        }
    };
    server.iter().map(row).collect()
}

/// AiConsole.IniKey: the value of the last line of a key and the comment above it.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct IniKey {
    pub value: String,
    pub note: String,
}

/// Java's String.trim: only the characters up to the space.
fn java_trim(text: &str) -> &str {
    text.trim_matches(|c: char| c <= ' ')
}

/// life.ini as the server reads it (AiConsole.parseIni, AiLife.readConfig): "key = value", "#" - a comment, the last line of a key
/// counts, the key in any case. The note of a key - the comment lines right above it; a key right under another one shares its note.
/// Key in lower case -> value and note.
pub fn parse_ini(text: &str) -> HashMap<String, IniKey> {
    let mut keys: HashMap<String, IniKey> = HashMap::new();
    let mut comment: Vec<&str> = Vec::new();
    let mut last_note: Option<String> = None;
    for raw in text.split('\n') {
        let line = java_trim(raw.strip_suffix('\r').unwrap_or(raw));
        if let Some(words) = line.strip_prefix('#') {
            comment.push(java_trim(words));
            last_note = None;
            continue;
        }
        let Some(at) = line.find('=').filter(|at| *at > 0) else {
            comment.clear();
            last_note = None;
            continue;
        };
        let above = if comment.is_empty() { last_note.take().unwrap_or_default() } else { comment.join(" ") };
        comment.clear();
        last_note = Some(above.clone());
        let key = keys.entry(java_trim(&line[..at]).to_lowercase()).or_default();
        key.value = java_trim(&line[at + 1..]).to_string();
        if !above.is_empty() {
            key.note = above;
        }
    }
    keys
}

/// The rows of a sleeping world: only the keys of the table, as the file has them.
pub fn from_file(keys: &HashMap<String, IniKey>) -> Vec<Row> {
    let row = |known: &Known| {
        let found = keys.get(&known.key.to_lowercase());
        Row {
            key: known.key.to_string(),
            known: true,
            kind: known.kind,
            switch: switch_of(known.kind, found.map(|found| found.value.as_str())),
            value: found.map(|found| module_api::cut(&found.value, NOTE_MAX)),
            note: found.and_then(|found| some_text(&found.note)),
            tab: known.tab,
            choices: known.choices.iter().map(|choice| choice.to_string()).collect(),
            bounds: known.bounds,
            unit: known.unit,
        }
    };
    TABLE.iter().map(row).collect()
}

/// Every value of the server is the one of life.ini of this folder: the server is ours. A key the file has not - "" on both sides.
pub fn ours(server: &[ServerSetting], file: &FileText) -> bool {
    let FileText::Text(text) = file else {
        return false;
    };
    let keys = parse_ini(text);
    let value = |key: &str| keys.get(&key.to_lowercase()).map_or("", |found| found.value.as_str());
    server.iter().all(|setting| value(&setting.key) == setting.value)
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum ScreenState {
    /// The server of this folder answered: a change goes to it.
    Live,
    /// On the port answers a server of another folder: its values, nothing changes.
    Foreign,
    /// 404, or the state has no settings: a version of the project without them.
    NotServed,
    /// The part of the settings failed on the server.
    NoSettings,
    /// No answer in time, or the connection was refused.
    NoAnswer,
    /// An answer, but not one the launcher understands.
    NotUnderstood,
    Asleep,
    Waking,
    /// No life.ini: the world has never been woken.
    NoFile,
    Unreadable,
    /// MapPort = 0.
    Off,
    /// Another program on the port of the pages.
    Occupied,
    /// The game server works, nobody is on the port.
    Silent,
    Unknown,
    NoRoot,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AuthorSettings {
    pub state: ScreenState,
    /// Only Live: a change goes to the server.
    pub editable: bool,
    pub port: Option<u16>,
    pub occupied_by: Option<String>,
    /// The kind of the trouble and the HTTP code, never a body.
    pub failure: Option<String>,
    pub rows: Vec<Row>,
    /// The other parts of the state of the world (module_api::PARTS) as the server gives them; None - not Live.
    pub parts: Option<Parts>,
}

impl AuthorSettings {
    pub fn plain(state: ScreenState) -> Self {
        Self { state, editable: false, port: None, occupied_by: None, failure: None, rows: Vec::new(), parts: None }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "kind", rename_all = "camelCase")]
pub enum Outcome {
    Saved,
    /// The words of the server as they are.
    Refused {
        text: String,
    },
    /// Sent, and no answer understood: whether it was written is not known.
    Unknown,
    /// The world is not live, or its port is not of the game server.
    Closed,
    /// The server did not take the connection in time: nothing was sent, a second try may go.
    NotSent,
    Foreign,
    Failed,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SettingAnswer {
    pub outcome: Outcome,
    pub settings: AuthorSettings,
}

/// The keys of the last answer of the server of this folder, while it is the same process on the same port.
#[derive(Debug, Default)]
pub struct ApiMemo {
    server: Option<(u32, u16, Vec<String>)>,
}

impl ApiMemo {
    fn keys(&self, pid: Option<u32>, port: u16) -> Option<&[String]> {
        match &self.server {
            Some((known_pid, known_port, keys)) if Some(*known_pid) == pid && *known_port == port => Some(keys),
            _ => None,
        }
    }

    fn any_key(&self, key: &str) -> bool {
        self.server.as_ref().is_some_and(|(_, _, keys)| keys.iter().any(|one| one.eq_ignore_ascii_case(key)))
    }
}

/// The way to the web server: Outside::module_api.
pub type Ask<'a> = &'a dyn Fn(&Request) -> Result<Answer, HttpError>;

/// What the screen needs to know of the world: the pages of the game server, its process and this folder.
pub struct World<'a> {
    pub root: &'a Path,
    pub pages: &'a Pages,
    /// The game server that listens.
    pub pid: Option<u32>,
}

const READ_TRIES: usize = 3;
const READ_PAUSE: std::time::Duration = std::time::Duration::from_millis(50);

/// life.ini as the server reads it (AiConsole.parseIni of Files.readString, AiLife of Files.readAllLines - UTF-8): a BOM stays a
/// part of the first line, so the first key after it is not seen by the server and not by the launcher either; a file that is not
/// UTF-8 is not read at all. Not text::read_text: it drops a BOM and reads UTF-16, as the wizard does.
fn read_file(root: &Path) -> FileText {
    let path = root.join(LIFE_INI);
    for attempt in 0..READ_TRIES {
        match read_bytes(&path) {
            Ok(bytes) => return String::from_utf8(bytes).map_or(FileText::Unreadable, FileText::Text),
            Err(error) if is_absent(&error) => return FileText::Absent,
            Err(_) if attempt + 1 < READ_TRIES => std::thread::sleep(READ_PAUSE),
            Err(_) => {}
        }
    }
    FileText::Unreadable
}

/// The values of life.ini, nothing to change.
fn of_file(state: ScreenState, pages: &Pages, file: FileText, failure: Option<String>) -> AuthorSettings {
    let (state, rows) = match file {
        FileText::Absent => (ScreenState::NoFile, Vec::new()),
        FileText::Unreadable => (ScreenState::Unreadable, Vec::new()),
        FileText::Text(text) => (state, from_file(&parse_ini(&text))),
    };
    AuthorSettings { state, editable: false, port: pages.port, occupied_by: pages.occupied_by.clone(), failure, rows, parts: None }
}

fn http_failure(status: u16) -> Option<String> {
    Some(format!("http {status}"))
}

/// The screen now. The world lives - GET STATE (and once more at once, if the values are not of this folder's file: it may be
/// being written); otherwise life.ini of this folder.
pub fn look(world: &World, ask: Ask, memo: &mut ApiMemo) -> AuthorSettings {
    let pages = world.pages;
    let state = match pages.state {
        PagesState::Open => None,
        PagesState::Asleep => Some(ScreenState::Asleep),
        PagesState::Waking => Some(ScreenState::Waking),
        PagesState::Off => Some(ScreenState::Off),
        PagesState::NeverStarted => Some(ScreenState::NoFile),
        PagesState::Occupied => Some(ScreenState::Occupied),
        PagesState::Silent => Some(ScreenState::Silent),
        PagesState::Unknown => Some(ScreenState::Unknown),
    };
    let (Some(port), None) = (pages.port, state) else {
        memo.server = None;
        return of_file(state.unwrap_or(ScreenState::Unknown), pages, read_file(world.root), None);
    };
    for attempt in 0..2 {
        let (state, failure) = match ask(&module_api::read_state(port)) {
            Err(error) => {
                let state = if matches!(error, HttpError::Refused | HttpError::NotConnected | HttpError::TimedOut) {
                    ScreenState::NoAnswer
                } else {
                    ScreenState::NotUnderstood
                };
                (state, Some(error.word().to_string()))
            }
            Ok(answer) if answer.status == NOT_SERVED => (ScreenState::NotServed, http_failure(answer.status)),
            Ok(answer) if answer.status != OK => (ScreenState::NotUnderstood, http_failure(answer.status)),
            Ok(answer) => match module_api::state_of(&answer) {
                State::NotServed => (ScreenState::NotServed, None),
                State::NoSettings => (ScreenState::NoSettings, None),
                State::NotUnderstood => (ScreenState::NotUnderstood, None),
                State::Settings(list, parts) => {
                    let mine = ours(&list, &read_file(world.root));
                    if !mine && attempt == 0 {
                        continue;
                    }
                    memo.server = match (mine, world.pid) {
                        (true, Some(pid)) => Some((pid, port, list.iter().map(|setting| setting.key.clone()).collect())),
                        _ => None,
                    };
                    let state = if mine { ScreenState::Live } else { ScreenState::Foreign };
                    return AuthorSettings {
                        state,
                        editable: mine,
                        port: Some(port),
                        occupied_by: None,
                        failure: None,
                        rows: merge(&list),
                        parts: mine.then_some(parts),
                    };
                }
            },
        };
        memo.server = None;
        return of_file(state, pages, read_file(world.root), failure);
    }
    unreachable!("the second attempt always returns")
}

/// One line of the value, as AiConsole.problem wants it, and no character one does not see. The rest is checked by the server.
pub fn value_fits(value: &str) -> bool {
    value.encode_utf16().count() <= module_api::VALUE_MAX && !value.chars().any(char::is_control)
}

/// Why a write or an action was not sent at all. The page has the words: "author.reason.<code>".
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Rejected {
    /// The value is not one line of up to VALUE_MAX characters.
    NotOneLine,
    /// Neither a key of the table nor one the server named.
    NotAKey,
    /// A key of the table this server does not have.
    NoSuchKey,
    /// Not an action of the closed list (world_action.rs), or its data is not what the server takes.
    NotAnAction,
    /// Another action is under way.
    Busy,
}

impl Rejected {
    pub fn code(self) -> &'static str {
        match self {
            Rejected::NotOneLine => "notOneLine",
            Rejected::NotAKey => "notAKey",
            Rejected::NoSuchKey => "noSuchKey",
            Rejected::NotAnAction => "notAnAction",
            Rejected::Busy => "busy",
        }
    }
}

/// The port of the server of this folder, for a write or an action: remembered, or found by a fresh look. Err - why nothing may be
/// sent, with the screen as it is now.
pub fn live_port(world: &World, ask: Ask, memo: &mut ApiMemo) -> Result<u16, Box<SettingAnswer>> {
    let closed = |outcome, settings| Err(Box::new(SettingAnswer { outcome, settings }));
    let (PagesState::Open, Some(port)) = (world.pages.state, world.pages.port) else {
        return closed(Outcome::Closed, look(world, ask, memo));
    };
    if memo.keys(world.pid, port).is_some() {
        return Ok(port);
    }
    let before = look(world, ask, memo);
    match before.state {
        ScreenState::Live => Ok(port),
        ScreenState::Foreign => closed(Outcome::Foreign, before),
        _ => closed(Outcome::Failed, before),
    }
}

/// The answer of the console to a POST, or what is known without one.
pub fn sent(answer: Result<Answer, HttpError>) -> Result<Answer, Outcome> {
    match answer {
        Err(HttpError::Refused) => Err(Outcome::Closed),
        Err(HttpError::NotConnected) => Err(Outcome::NotSent),
        Err(HttpError::Unfit) => Err(Outcome::Failed),
        Err(_) => Err(Outcome::Unknown),
        Ok(answer) if answer.status == OK => Ok(answer),
        Ok(answer) if answer.status >= 500 => Err(Outcome::Unknown),
        Ok(_) => Err(Outcome::Failed),
    }
}

impl From<Written> for Outcome {
    fn from(written: Written) -> Self {
        match written {
            Written::Saved => Outcome::Saved,
            Written::Refused(text) => Outcome::Refused { text },
            Written::NotUnderstood => Outcome::Unknown,
        }
    }
}

/// Writes one key on a live world of this folder and looks again. Err - the key is not one of the list, or the value is not one
/// line: nothing is sent then.
pub fn write(world: &World, key: &str, value: &str, ask: Ask, memo: &mut ApiMemo) -> Result<SettingAnswer, Rejected> {
    if !value_fits(value) {
        return Err(Rejected::NotOneLine);
    }
    if known_key(key).is_none() && !memo.any_key(key) {
        return Err(Rejected::NotAKey);
    }
    let port = match live_port(world, ask, memo) {
        Ok(port) => port,
        Err(closed) => return Ok(*closed),
    };
    let Some(spelled) = memo.keys(world.pid, port).and_then(|keys| keys.iter().find(|one| one.eq_ignore_ascii_case(key))).cloned()
    else {
        // A key of the table this server does not have: it is not on the screen of a live world.
        return Err(Rejected::NoSuchKey);
    };
    let outcome = match sent(ask(&module_api::write_setting(port, &spelled, value))) {
        Ok(answer) => module_api::written_of(&answer).into(),
        Err(outcome) => outcome,
    };
    Ok(SettingAnswer { outcome, settings: look(world, ask, memo) })
}
