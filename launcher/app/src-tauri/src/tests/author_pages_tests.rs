// The guard of what the launcher repeats of the author's pages settings.html and ai.html (ADR-2001), against the text of the module:
// the table of author_settings.rs (AiConsole.SETTINGS / TABS, the lines of AiLife.readConfig; its words - tests\settingWords.test.ts), every path
// of AiConsole.PATHS, the parts of the state, the bodies of the actions, and what the launcher counts on in AiConsole and AiMap.
// Whatever the author adds is a failure that says where to put it: the screen would show a new key as a strange one, but a merge of
// dev must be noticed. Run it alone with
//     cargo test --offline author_pages -- --show-output

use std::collections::{BTreeMap, BTreeSet};

use serde_json::{json, Value};

use crate::author_settings::{known_key, Bounds, Kind, Known, Source, Unit, TABLE};
use crate::module_api::{self, PARTS};
use crate::world_action::WorldAction;

const CONSOLE: &str = include_str!("../../../../../src/aibots/AiConsole.java");
const LIFE: &str = include_str!("../../../../../src/aibots/AiLife.java");
const MAP: &str = include_str!("../../../../../src/aibots/AiMap.java");
const PANEL: &str = include_str!("../../../../../src/aibots/AiPanel.java");
const KARMA: &str = include_str!("../../../../../src/aibots/AiKarma.java");
const TRADERS: &str = include_str!("../../../../../src/aibots/AiConsoleTraders.java");
const SIGNS: &str = include_str!("../../../../../src/aibots/AiConsoleSigns.java");
const CRYSTAL: &str = include_str!("../../../../../src/aibots/AiCrystal.java");
const MODELS: &str = include_str!("../../../../../src/aibots/AiModels.java");
const CLOUD_SETTINGS: &str = include_str!("../../../../../src/aibots/AiCloudSettings.java");
const CLOUD_KEY: &str = include_str!("../../../../../src/aibots/AiCloudKey.java");

/// The texts the guard reads; a corruption test changes one of them.
#[derive(Clone)]
struct Sources {
    console: String,
    life: String,
    map: String,
    panel: String,
    karma: String,
}

impl Sources {
    fn real() -> Self {
        Self {
            console: CONSOLE.to_string(),
            life: LIFE.to_string(),
            map: MAP.to_string(),
            panel: PANEL.to_string(),
            karma: KARMA.to_string(),
        }
    }

    fn of(&self, file: Source) -> &str {
        match file {
            Source::Life => &self.life,
            Source::Console => &self.console,
            Source::Panel => &self.panel,
            Source::Karma => &self.karma,
        }
    }

    /// One change that must be there, so that a corruption test does not pass by changing nothing.
    fn with(mut self, pick: impl Fn(&mut Self) -> &mut String, from: &str, to: &str) -> Self {
        let text = pick(&mut self);
        assert!(text.contains(from), "the corruption finds nothing to change: {from}");
        *text = text.replacen(from, to, 1);
        self
    }
}

/// The text between two lines of a file; empty if they are not there.
fn block<'a>(text: &'a str, begin: &str, end: &str) -> &'a str {
    let Some(start) = text.find(begin) else {
        return "";
    };
    let rest = &text[start + begin.len()..];
    rest.find(end).map_or("", |stop| &rest[..stop])
}

/// The strings of a Java `List.of("a", "b")`, given the text between its brackets.
fn java_strings(list: &str) -> Vec<String> {
    list.split(',').map(|piece| piece.trim().trim_matches('"').to_string()).filter(|piece| !piece.is_empty()).collect()
}

/// One line of a table of AiConsole that puts keys into the map `map`: the keys and the value given to all of them. The forms the
/// author writes: `m.put("Key", V);`, `List.of("A", "B").forEach(key -> m.put(key, V));` and
/// `AiLife.MIX_GROUPS.forEach(group -> m.put(AiLife.MIX_KEY + group, V));`. None - another form.
fn put_line(line: &str, map: &str, life: &str) -> Option<(Vec<String>, String)> {
    let value = |rest: &str, end: &str| rest.split_once(end).map(|(value, _)| value.trim().to_string());
    if let Some(rest) = line.strip_prefix(&format!("{map}.put(\"")) {
        let (key, rest) = rest.split_once("\", ")?;
        return Some((vec![key.to_string()], value(rest, ");")?));
    }
    if let Some(rest) = line.strip_prefix("List.of(") {
        let (keys, rest) = rest.split_once(").forEach(key -> ")?;
        return Some((java_strings(keys), value(rest.strip_prefix(&format!("{map}.put(key, "))?, "));")?));
    }
    let rest = line.strip_prefix(&format!("AiLife.MIX_GROUPS.forEach(group -> {map}.put(AiLife.MIX_KEY + group, "))?;
    let prefix = block(life, "static final String MIX_KEY = \"", "\";");
    let groups = java_strings(block(life, "static final List<String> MIX_GROUPS = List.of(", ");"));
    let keys = groups.iter().map(|group| format!("{prefix}{group}")).collect();
    (!prefix.is_empty() && !groups.is_empty()).then_some((keys, value(rest, "));")?))
}

/// The table of AiConsole between two lines: (key, value) in its order; the author may put twice in one line. What puts in a form nobody
/// here reads is a pair with an empty key and its text, so that the guard names it.
fn author_table(sources: &Sources, begin: &str, end: &str, map: &str) -> Vec<(String, String)> {
    let mut out = Vec::new();
    let lines = block(&sources.console, begin, end).lines().map(|line| line.split("//").next().unwrap_or_default());
    for put in lines.flat_map(|line| line.split_inclusive(';')).map(str::trim) {
        match put_line(put, map, &sources.life) {
            Some((keys, value)) => out.extend(keys.into_iter().map(|key| (key, value.clone()))),
            None if put.contains(&format!("{map}.put")) => out.push((String::new(), put.to_string())),
            None => {}
        }
    }
    out
}

/// AiConsole.SETTINGS: key -> kind in lower case, in the order of the file.
fn author_settings(sources: &Sources) -> Vec<(String, String)> {
    let table = author_table(sources, "static final Map<String, Kind> SETTINGS;", "SETTINGS = Collections.unmodifiableMap(m);", "m");
    let kind = |value: String| value.strip_prefix("Kind.").map(str::to_lowercase).unwrap_or(value);
    table.into_iter().map(|(key, value)| (key, kind(value))).collect()
}

/// AiConsole.TABS: key -> the value of its TAB_* constant.
fn author_tabs(sources: &Sources) -> BTreeMap<String, String> {
    let table = author_table(sources, "static final Map<String, String> TABS;", "TABS = Collections.unmodifiableMap(t);", "t");
    let value_of = |name: &str| block(&sources.console, &format!("static final String {name} = \""), "\";").to_string();
    table.into_iter().map(|(key, name)| if key.is_empty() { (key, name) } else { (key, value_of(&name)) }).collect()
}

/// "1880", "0.5".
fn number(value: f64) -> String {
    if value.fract() == 0.0 {
        format!("{}", value as i64)
    } else {
        format!("{value}")
    }
}

/// The bounds, the integer cut and the unit of a row agree with the lines of the module it names.
fn bounds_fit(known: &Known) -> Result<(), String> {
    let life: String = known.from.iter().filter(|piece| piece.file == Source::Life).map(|piece| piece.text).collect();
    let others: Vec<&str> = known.from.iter().filter(|piece| piece.file != Source::Life).map(|piece| piece.text).collect();
    let case = format!("case \"{}\" ->", known.key.to_lowercase());
    // The keys of the mix have one line for all of them, in the default branch: the prefix and the list of the groups name them.
    let mixed = known.key.strip_prefix(block(&life, "MIX_KEY = \"", "\";")).filter(|_| life.contains("MIX_KEY = \""));
    let mixed = mixed.is_some_and(|group| java_strings(block(&life, "MIX_GROUPS = List.of(", ");")).iter().any(|one| one == group));
    if !life.contains(&case) && !mixed {
        return Err(format!("{}: no line {case} among its pieces", known.key));
    }
    if let Some(bounds) = known.bounds {
        // A bound is a number of the line, or a constant named there whose own line is among the pieces.
        let constant = |value: &str| {
            let named = known.from.iter().filter_map(|piece| piece.text.strip_prefix("static final int ")).filter_map(|line| line.split_once(" = "));
            named.filter(|(_, number)| number.trim_end_matches(';').replace('_', "") == value).map(|(name, _)| name).next()
        };
        let says = |call: &str, value: &str| {
            let of = |name: &str| life.contains(&format!("{call}({name}, ")) || (life.contains(&format!("{call}(Ai")) && life.contains(&format!(".{name}, ")));
            life.contains(&format!("{call}({value}, ")) || constant(value).is_some_and(of)
        };
        let min = number(bounds.min);
        if !says("Math.max", &min) {
            return Err(format!("{}: the lower bound {min} is not the one of its line", known.key));
        }
        let max_fits = match bounds.max {
            Some(max) if max >= f64::from(i32::MAX) => life.contains("Math.min(Integer.MAX_VALUE, "),
            Some(max) => says("Math.min", &number(max)),
            None => !life.contains("Math.min("),
        };
        if !max_fits {
            return Err(format!("{}: the upper bound {:?} is not the one of its line", known.key, bounds.max));
        }
        if life.contains("value <= 0 ? 0 : ") != bounds.zero {
            return Err(format!("{}: the zero besides the bounds is not the one of its line", known.key));
        }
        if life.contains("(int)") != bounds.integer {
            return Err(format!("{}: the integer cut is not the one of its line", known.key));
        }
    } else if known.kind == Kind::Number {
        return Err(format!("{}: a number without bounds", known.key));
    }
    let unit_of_line = if life.contains("* 60_000") {
        Some(Unit::Minutes)
    } else if life.contains("* 1000)") {
        Some(Unit::Seconds)
    } else {
        None
    };
    if unit_of_line.is_some_and(|unit| known.unit != Some(unit)) {
        return Err(format!("{}: the unit is not the one of its line", known.key));
    }
    if known.kind == Kind::Bool && !life.contains("equalsIgnoreCase(") {
        return Err(format!("{}: a switch whose line reads no true / false", known.key));
    }
    if known.kind == Kind::Choice {
        let list = known.choices.iter().map(|choice| format!("\"{choice}\"")).collect::<Vec<_>>().join(", ");
        let line = format!("static final List<String> PK_PLAYERS = List.of({list});");
        if !others.contains(&line.as_str()) {
            return Err(format!("{}: the choices are not the ones of AiConsole.PK_PLAYERS", known.key));
        }
    }
    Ok(())
}

/// What the launcher counts on in the module, letter by letter.
fn contract() -> Vec<(&'static str, String)> {
    let console = [
        format!("static final String STATE = \"{}\";", module_api::STATE),
        format!("static final String SETTINGS_PATH = \"{}\";", module_api::SETTINGS),
        format!("static final int VALUE_MAX = {};", module_api::VALUE_MAX),
        "m.put(\"settings\", section(\"settings\", AiConsole::settings));".to_string(),
        "m.put(\"key\", e.getKey());".to_string(),
        "m.put(\"value\", k == null ? \"\" : k.value());".to_string(),
        "m.put(\"note\", k == null ? \"\" : k.note());".to_string(),
        "m.put(\"group\", GROUP);".to_string(),
        "m.put(\"tab\", TABS.get(e.getKey()));".to_string(),
        "m.put(\"kind\", e.getValue().name().toLowerCase(Locale.ROOT));".to_string(),
        "m.put(\"choices\", e.getValue() == Kind.CHOICE ? new ArrayList<Object>(PK_PLAYERS) : null);".to_string(),
        "private static String result(boolean ok, String error)".to_string(),
        "m.put(\"ok\", ok);".to_string(),
        "m.put(\"error\", error);".to_string(),
    ];
    let map = [
        "final String bare = host.endsWith(\":\" + _port) ? host.substring(0, host.length() - (\":\" + _port).length()) : (_port == 80 ? host : \"\");",
        "if (!bare.equals(\"127.0.0.1\") && !bare.equals(\"localhost\"))",
        "if (\"POST\".equalsIgnoreCase(ex.getRequestMethod()) && !\"1\".equals(ex.getRequestHeaders().getFirst(\"X-AiMap\")))",
        "ex.sendResponseHeaders(code, data.length == 0 ? -1 : data.length);",
    ];
    let console = console.into_iter().map(|line| ("AiConsole.java", line));
    console.chain(map.into_iter().map(|line| ("AiMap.java", line.to_string()))).collect()
}

/// What is out of step with the module: what it is, and where to put it right.
fn guard(sources: &Sources) -> Vec<String> {
    let mut failures = Vec::new();
    let settings = author_settings(sources);
    let tabs = author_tabs(sources);
    if settings.is_empty() || tabs.is_empty() {
        failures.push("AiConsole.SETTINGS or TABS is not found".to_string());
    }
    for (key, line) in settings.iter().map(|(key, value)| (key, value)).chain(&tabs) {
        if key.is_empty() {
            failures.push(format!("AiConsole: a line of SETTINGS or TABS in a form the guard does not read: {line}"));
        } else if !settings.iter().any(|(known, _)| known == key) || !tabs.contains_key(key) {
            failures.push(format!("AiConsole: {key} is not in both SETTINGS and TABS"));
        }
    }
    let mut seen = BTreeSet::new();
    for known in TABLE {
        if !seen.insert(known.key.to_lowercase()) {
            failures.push(format!("{}: twice in the table", known.key));
        }
        match settings.iter().find(|(key, _)| key == known.key) {
            None => failures.push(format!("{}: not in AiConsole.SETTINGS", known.key)),
            Some((_, kind)) if kind != known.kind.name() => {
                failures.push(format!("{}: the kind is {kind} in AiConsole, {} here", known.key, known.kind.name()))
            }
            Some(_) => {}
        }
        match tabs.get(known.key) {
            Some(tab) if tab == known.tab.name() => {}
            // The screen of a live world follows the server; only the sleeping one is out of date.
            tab => failures.push(format!("{}: the tab is {tab:?} in AiConsole, {} in the TABLE", known.key, known.tab.name())),
        }
        if known.from.is_empty() {
            failures.push(format!("{}: no line of the module is named", known.key));
        }
        for piece in known.from {
            if !sources.of(piece.file).contains(piece.text) {
                failures.push(format!("{}: the line is not in the module: {}", known.key, piece.text));
            }
        }
        if let Err(problem) = bounds_fit(known) {
            failures.push(problem);
        }
    }
    for (key, _) in settings.iter().filter(|(key, _)| !key.is_empty()) {
        if !TABLE.iter().any(|known| known.key == key) {
            failures.push(format!(
                "{key}: a new key of AiConsole.SETTINGS - add its row to TABLE (author_settings.rs) with the bounds and the unit of its \
                 line in AiLife.readConfig, and its words to src/i18n (tests/settingWords.test.ts says which)"
            ));
        }
    }
    // A sleeping world shows the keys as a live one does.
    let order: Vec<&str> = settings.iter().map(|(key, _)| key.as_str()).filter(|key| known_key(key).is_some()).collect();
    if !TABLE.iter().map(|known| known.key).eq(order) {
        failures.push("the order of TABLE is not the one of AiConsole.SETTINGS".to_string());
    }
    for (file, line) in contract() {
        let text = if file == "AiMap.java" { &sources.map } else { &sources.console };
        if !text.contains(&line) {
            failures.push(format!("{file}: changed: {line}"));
        }
    }
    failures
}

#[test]
fn author_settings_guard() {
    let failures = guard(&Sources::real());
    println!("author_settings guard: {} keys", TABLE.len());
    assert!(failures.is_empty(), "{failures:#?}");
    assert_eq!(author_settings(&Sources::real()).len(), 69);
    assert_eq!(TABLE.len(), 69);
}

/// Each corruption: the guard fails and names it.
fn fails(sources: Sources, words: &str) {
    let failures = guard(&sources);
    assert!(failures.iter().any(|failure| failure.contains(words)), "no failure with {words:?}: {failures:#?}");
}

#[test]
fn author_settings_guard_corruptions() {
    let real = Sources::real;
    // A key of the table is gone from SETTINGS.
    fails(real().with(|s| &mut s.console, "m.put(\"GmShop\", Kind.BOOL);", ""), "GmShop: not in AiConsole.SETTINGS");
    // Another kind.
    fails(real().with(|s| &mut s.console, "m.put(\"CursedAura\", Kind.BOOL);", "m.put(\"CursedAura\", Kind.TEXT);"), "CursedAura: the kind");
    // Another tab.
    fails(real().with(|s| &mut s.console, "t.put(key, TAB_SERVER)", "t.put(key, TAB_AI)"), "SiegeHour: the tab");
    fails(real().with(|s| &mut s.console, "static final String TAB_BOTS = \"bots\";", "static final String TAB_BOTS = \"life\";"), "PkPlayers: the tab");
    // A line in a form the guard does not read, a key on no tab.
    fails(real().with(|s| &mut s.console, "m.put(\"GmShop\", Kind.BOOL);", "m.putIfAbsent(\"GmShop\", Kind.BOOL);"), "a form the guard does not read");
    fails(real().with(|s| &mut s.console, "m.put(\"ClassManager\", Kind.BOOL);", "m.putIfAbsent(\"ClassManager\", Kind.BOOL);"), "a form the guard does not read");
    fails(real().with(|s| &mut s.console, "\"GoalRoads\", \"HumanTargets\"", "\"HumanTargets\""), "GoalRoads is not in both");
    fails(real().with(|s| &mut s.life, "static final String MIX_KEY =", "static final String MIX_PREFIX ="), "a form the guard does not read");
    // A new key of the author, on its tab and with its kind: named with the places to put it in.
    let new_key = real().with(|s| &mut s.console, "m.put(\"GmShop\", Kind.BOOL);", "m.put(\"GmShop\", Kind.BOOL);\n\t\tm.put(\"NewKey\", Kind.NUMBER);");
    let new_key = new_key.with(|s| &mut s.console, "List.of(\"GmShop\", ", "List.of(\"GmShop\", \"NewKey\", ");
    fails(new_key, "NewKey: a new key of AiConsole.SETTINGS - add its row to TABLE");
    // A new group of the mix is a new key too.
    fails(real().with(|s| &mut s.life, "\"Summoners\")", "\"Summoners\", \"Singers\")"), "MixSingers: a new key");
    // Another order.
    let moved = real().with(|s| &mut s.console, "m.put(\"SiegeHour\", Kind.NUMBER);", "");
    fails(moved.with(|s| &mut s.console, "m.put(\"GmShop\", Kind.BOOL);", "m.put(\"GmShop\", Kind.BOOL);\n\t\tm.put(\"SiegeHour\", Kind.NUMBER);"), "the order of TABLE");
    // Nothing found is a failure, not a quiet pass.
    fails(real().with(|s| &mut s.console, "SETTINGS = Collections.unmodifiableMap(m);", "SETTINGS = Map.copyOf(m);"), "SETTINGS or TABS is not found");
    // The bounds changed in AiLife.
    fails(real().with(|s| &mut s.life, "Math.max(10, Math.min(600, (int) num(value, 60)))", "Math.max(10, Math.min(900, (int) num(value, 60)))"), "LlmTimeoutSeconds: the line is not in the module");
    fails(real().with(|s| &mut s.panel, "static final int NARROW = 620;", "static final int NARROW = 600;"), "PanelWidth: the line is not in the module");
    fails(real().with(|s| &mut s.karma, "static final int CORE_DEATH_LOSS = 25;", "static final int CORE_DEATH_LOSS = 30;"), "KarmaDeathLossPercent: the line");
    fails(real().with(|s| &mut s.console, "List.of(\"never\", \"grudge\", \"any\")", "List.of(\"never\", \"grudge\", \"any\", \"all\")"), "PkPlayers: the line");
    fails(real().with(|s| &mut s.life, "MOB_CHASE_MAX = 50_000;", "MOB_CHASE_MAX = 60_000;"), "MobChaseRange: the line is not in the module");
    fails(real().with(|s| &mut s.life, "HUNT_SEARCH_MIN = 1400;", "HUNT_SEARCH_MIN = 1200;"), "HuntSearchRange: the line is not in the module");
    fails(real().with(|s| &mut s.life, "Math.min(1000, (int) num(value, MIX_DEFAULT[group]))", "Math.min(500, (int) num(value, MIX_DEFAULT[group]))"), "MixTanks: the line is not in the module");
    // The fields of settings() and result(), the paths, the limit of a value.
    fails(real().with(|s| &mut s.console, "m.put(\"note\", k == null", "m.put(\"comment\", k == null"), "changed: m.put(\"note\"");
    fails(real().with(|s| &mut s.console, "m.put(\"kind\", e.getValue()", "m.put(\"type\", e.getValue()"), "changed: m.put(\"kind\"");
    fails(real().with(|s| &mut s.console, "m.put(\"key\", e.getKey());", "m.put(\"name\", e.getKey());"), "changed: m.put(\"key\"");
    fails(real().with(|s| &mut s.console, "m.put(\"value\", k == null", "m.put(\"current\", k == null"), "changed: m.put(\"value\"");
    fails(real().with(|s| &mut s.console, "m.put(\"tab\", TABS.get(", "m.put(\"page\", TABS.get("), "changed: m.put(\"tab\"");
    fails(real().with(|s| &mut s.console, "m.put(\"choices\", e.getValue()", "m.put(\"options\", e.getValue()"), "changed: m.put(\"choices\"");
    fails(real().with(|s| &mut s.console, "new ArrayList<Object>(PK_PLAYERS) : null", "List.of() : null"), "changed: m.put(\"choices\"");
    fails(real().with(|s| &mut s.console, "m.put(\"error\", error);", "m.put(\"message\", error);"), "changed: m.put(\"error\", error);");
    fails(real().with(|s| &mut s.console, "m.put(\"ok\", ok);", "m.put(\"saved\", ok);"), "changed: m.put(\"ok\", ok);");
    fails(real().with(|s| &mut s.console, "m.put(\"settings\", section(", "m.put(\"lifeIni\", section("), "changed: m.put(\"settings\"");
    fails(real().with(|s| &mut s.console, "\"/api/ai/state\";", "\"/api/ai/status\";"), "changed: static final String STATE");
    fails(real().with(|s| &mut s.console, "\"/api/ai/settings\";", "\"/api/ai/setting\";"), "changed: static final String SETTINGS_PATH");
    fails(real().with(|s| &mut s.console, "static final int VALUE_MAX = 200;", "static final int VALUE_MAX = 300;"), "changed: static final int VALUE_MAX");
    // What AiMap asks of a request and how it answers.
    fails(real().with(|s| &mut s.map, "!bare.equals(\"localhost\")", "!bare.equals(\"localhost\") && !bare.isEmpty()"), "AiMap.java: changed: if (!bare");
    fails(real().with(|s| &mut s.map, "getFirst(\"X-AiMap\")", "getFirst(\"X-AiMap-Token\")"), "AiMap.java: changed: if (\"POST\"");
    fails(real().with(|s| &mut s.map, "host.endsWith(\":\" + _port)", "host.equals(\"127.0.0.1:\" + _port)"), "AiMap.java: changed: final String bare");
    fails(real().with(|s| &mut s.map, "ex.sendResponseHeaders(code, data.length == 0 ? -1 : data.length);", "ex.sendResponseHeaders(code, 0);"), "AiMap.java: changed: ex.sendResponseHeaders");
}

/// A row of the table with a change: `bounds_fit` must find it against its own line of AiLife.
fn wrong(key: &str, change: impl FnOnce(&mut Known)) -> Result<(), String> {
    let mut known = *TABLE.iter().find(|known| known.key == key).unwrap();
    assert!(bounds_fit(&known).is_ok(), "{key} is right before the change");
    change(&mut known);
    bounds_fit(&known)
}

fn bounds_of(known: &Known) -> Bounds {
    known.bounds.unwrap()
}

#[test]
fn bounds_fit_catches_a_wrong_row_of_the_table() {
    let caught = |result: Result<(), String>, words: &str| {
        let problem = result.expect_err(words);
        assert!(problem.contains(words), "{problem:?} has no {words:?}");
    };
    // The lower bound: a number of the line and a named one (AiKarma.CORE_DEATH_LOSS, AiPanel.NARROW).
    caught(wrong("LlmTimeoutSeconds", |k| k.bounds = Some(Bounds { min: 5.0, ..bounds_of(k) })), "LlmTimeoutSeconds: the lower bound 5");
    caught(wrong("KarmaDeathLossPercent", |k| k.bounds = Some(Bounds { min: 30.0, ..bounds_of(k) })), "the lower bound 30");
    caught(wrong("PanelWidth", |k| k.bounds = Some(Bounds { min: 600.0, ..bounds_of(k) })), "PanelWidth: the lower bound 600");
    caught(wrong("SupplyHoursMin", |k| k.bounds = Some(Bounds { min: 1.0, ..bounds_of(k) })), "the lower bound 1");
    // The upper bound: another number, none where the line has one, one where it has none, Integer.MAX_VALUE.
    caught(wrong("LlmTimeoutSeconds", |k| k.bounds = Some(Bounds { max: Some(900.0), ..bounds_of(k) })), "LlmTimeoutSeconds: the upper bound");
    caught(wrong("SiegeHour", |k| k.bounds = Some(Bounds { max: None, ..bounds_of(k) })), "SiegeHour: the upper bound");
    caught(wrong("StrategyMinutes", |k| k.bounds = Some(Bounds { max: Some(600.0), ..bounds_of(k) })), "StrategyMinutes: the upper bound");
    caught(wrong("ProfessionFee1", |k| k.bounds = Some(Bounds { max: Some(1_000_000.0), ..bounds_of(k) })), "ProfessionFee1: the upper bound");
    caught(wrong("SupplyHoursMax", |k| k.bounds = Some(Bounds { max: Some(48.0), ..bounds_of(k) })), "SupplyHoursMax: the upper bound");
    // Named constants of AiLife, the zero besides the bounds, the common line of the mix.
    caught(wrong("HuntSearchRange", |k| k.bounds = Some(Bounds { min: 1000.0, ..bounds_of(k) })), "HuntSearchRange: the lower bound 1000");
    caught(wrong("HuntSearchRange", |k| k.bounds = Some(Bounds { max: Some(1400.0), ..bounds_of(k) })), "HuntSearchRange: the upper bound");
    caught(wrong("MobChaseRange", |k| k.bounds = Some(Bounds { zero: false, ..bounds_of(k) })), "MobChaseRange: the zero");
    caught(wrong("HuntSearchRange", |k| k.bounds = Some(Bounds { zero: true, ..bounds_of(k) })), "HuntSearchRange: the zero");
    caught(wrong("MixTanks", |k| k.bounds = Some(Bounds { max: Some(100.0), ..bounds_of(k) })), "MixTanks: the upper bound");
    caught(wrong("MixTanks", |k| k.key = "MixSingers"), "MixSingers: no line");
    // The integer cut, both ways.
    caught(wrong("LlmTimeoutSeconds", |k| k.bounds = Some(Bounds { integer: false, ..bounds_of(k) })), "LlmTimeoutSeconds: the integer cut");
    caught(wrong("PkPerHour", |k| k.bounds = Some(Bounds { integer: true, ..bounds_of(k) })), "PkPerHour: the integer cut");
    // The unit of a line that multiplies: minutes and seconds.
    caught(wrong("StrategyMinutes", |k| k.unit = Some(Unit::Seconds)), "StrategyMinutes: the unit");
    caught(wrong("ChronicleMinutes", |k| k.unit = Some(Unit::Hours)), "ChronicleMinutes: the unit");
    caught(wrong("ChatJobQuietSeconds", |k| k.unit = Some(Unit::Minutes)), "ChatJobQuietSeconds: the unit");
    caught(wrong("AmbientTalkMinutes", |k| k.unit = None), "AmbientTalkMinutes: the unit");
    // A number without bounds, a switch of a number line, other choices, another key.
    caught(wrong("SiegeHour", |k| k.bounds = None), "SiegeHour: a number without bounds");
    caught(wrong("SiegeHour", |k| {
        k.kind = Kind::Bool;
        k.bounds = None;
    }), "SiegeHour: a switch whose line");
    caught(wrong("PkPlayers", |k| k.choices = &["never", "any"]), "PkPlayers: the choices");
    caught(wrong("GmShop", |k| k.key = "GmShops"), "GmShops: no line");
}

#[test]
fn the_guard_reads_the_whole_table_of_the_author() {
    let settings = author_settings(&Sources::real());
    let tabs = author_tabs(&Sources::real());
    assert_eq!(settings.iter().find(|(key, _)| key == "PkPlayers").map(|(_, kind)| kind.as_str()), Some("choice"));
    assert_eq!(tabs.get("GmShop").map(String::as_str), Some("server"));
    assert_eq!(tabs.get("GoalRoads").map(String::as_str), Some("bots"));
    assert_eq!(tabs.get("BanterMaxMinutes").map(String::as_str), Some("ai"));
    assert_eq!(tabs.get("MixSpoilers").map(String::as_str), Some("bots"));
    assert_eq!(settings.iter().find(|(key, _)| key == "MobDropInfo").map(|(_, kind)| kind.as_str()), Some("bool"));
    // Two keys in one line of the author.
    assert_eq!(settings.iter().find(|(key, _)| key == "ClassManager").map(|(_, kind)| kind.as_str()), Some("bool"));
    assert_eq!(settings.iter().find(|(key, _)| key == "GmShop").map(|(_, kind)| kind.as_str()), Some("bool"));
    assert_eq!(tabs.len(), settings.len());
    let count = |tab: &str| tabs.values().filter(|one| *one == tab).count();
    assert_eq!([count("server"), count("bots"), count("ai")], [24, 33, 12]);
}

// ------------------------------------------------------------------------------------------------------------------ the paths and the parts

/// Paths the launcher leaves to the browser (the button "crystals.html"): 512 items with their pictures.
const BROWSER_ONLY: &[&str] = &["/api/ai/crystals/list", "/api/ai/crystals/save"];

/// One action of every kind and form, as the page sends it.
pub(super) fn every_action() -> Vec<Value> {
    vec![
        json!({ "kind": "bots" }),
        json!({ "kind": "botCloud", "name": "Orard", "cloud": true }),
        json!({ "kind": "botLead", "name": "Orard", "lead": false }),
        json!({ "kind": "botsLocal" }),
        json!({ "kind": "cloudSettings", "values": { "CloudEnabled": "true" } }),
        json!({ "kind": "cloudKey", "key": "sk-test-1" }),
        json!({ "kind": "cloudKeyClear" }),
        json!({ "kind": "cloudTest", "strong": true }),
        json!({ "kind": "cloudModels" }),
        json!({ "kind": "usageReset" }),
        json!({ "kind": "powers", "on": true }),
        json!({ "kind": "companionRelease", "name": "Claude" }),
        json!({ "kind": "puppetRelease", "owner": "Kain", "name": "Gremlin" }),
        json!({ "kind": "agent", "act": "approve", "guide": "raid", "id": 25001 }),
        json!({ "kind": "agent", "act": "quest", "id": 101 }),
        json!({ "kind": "trader", "op": "price", "id": 1865, "price": "100" }),
        json!({ "kind": "trader", "op": "add", "id": 1865 }),
        json!({ "kind": "signsOpen" }),
        json!({ "kind": "signsNext" }),
        json!({ "kind": "crystalsReload" }),
        json!({ "kind": "worldStop" }),
        json!({ "kind": "worldRestart" }),
        json!({ "kind": "worldCancel" }),
    ]
}

/// AiConsole.PATHS: the values of its constants; a name without a constant is itself, so that the guard names it.
fn author_paths(console: &str) -> Vec<String> {
    let value_of = |name: &str| {
        let value = block(console, &format!("static final String {name} = \""), "\";");
        if value.is_empty() { name.to_string() } else { value.to_string() }
    };
    let names = block(console, "static final Set<String> PATHS = Set.of(", ");");
    names.split(',').map(str::trim).filter(|name| !name.is_empty()).map(value_of).collect()
}

/// The parts of the state: every `m.put("name", section("name", ...` of AiConsole.state. A part put there in another way is named by its
/// line, so that the guard fails.
fn author_parts(console: &str) -> Vec<String> {
    let body = block(console, "static String state()", "return json(m);\n\t}");
    let name_of = |line: &str| {
        let (name, rest) = line.strip_prefix("m.put(\"")?.split_once('"')?;
        rest.starts_with(", section(").then(|| name.to_string())
    };
    let puts = body.lines().map(str::trim).filter(|line| line.contains("m.put") || line.contains("section("));
    puts.map(|line| name_of(line).unwrap_or_else(|| line.to_string())).collect()
}

/// The lines of the module the actions count on: the fields of the bodies, what an empty name does, the forms of the answers.
const ACTION_LINES: &[(&str, &str, &str)] = &[
    ("AiConsole.java", CONSOLE, "if (Boolean.TRUE.equals(map.get(\"clear\")))"),
    ("AiConsole.java", CONSOLE, "if (!(map.get(\"key\") instanceof String key) || key.isBlank())"),
    ("AiConsole.java", CONSOLE, "final Object strong = map.get(\"strong\");"),
    ("AiConsole.java", CONSOLE, "m.put(\"ok\", (line != null) && line.startsWith(\"OK\"));"),
    ("AiConsole.java", CONSOLE, "m.put(\"line\", line);"),
    ("AiConsole.java", CONSOLE, "final Object powers = map.get(\"powers\");"),
    ("AiConsole.java", CONSOLE, "!(map.get(\"act\") instanceof String act) || !(map.get(\"id\") instanceof Number id)"),
    ("AiConsole.java", CONSOLE, "final String kind = map.get(\"kind\") instanceof String k ? k : \"quest\";"),
    ("AiConsole.java", CONSOLE, "String why = act.equals(\"quest\") ? AiAgentQuests.want(id.intValue())"),
    ("AiConsole.java", CONSOLE, "if (!(map.get(\"name\") instanceof String name) || name.isBlank())"),
    ("AiConsole.java", CONSOLE, "if (!(map.get(\"owner\") instanceof String owner) || owner.isBlank())"),
    ("AiConsole.java", CONSOLE, "return AiPuppet.releaseAll(owner.trim()) > 0"),
    ("AiConsoleTraders.java", TRADERS, "final String op = map.get(\"op\") instanceof String s ? s.trim() : null;"),
    ("AiConsoleTraders.java", TRADERS, "static final List<String> OPS = List.of(OP_ON, OP_OFF, OP_PRICE, OP_AUTO, OP_ADD, OP_REMOVE);"),
    ("AiConsoleTraders.java", TRADERS, "final Integer id = whole(map.get(\"id\"));"),
    ("AiConsoleTraders.java", TRADERS, "final Object rawPrice = map.get(\"price\");"),
    ("AiConsoleTraders.java", TRADERS, "Pattern.compile(\"[+-]?\\\\d{1,10}\")"),
    ("AiConsoleTraders.java", TRADERS, "m.put(\"traders\", AiTraders.state());"),
    ("AiConsoleSigns.java", SIGNS, "m.put(\"signs\", state());"),
    ("AiCrystal.java", CRYSTAL, "m.put(\"error\", why);\n\t\tm.put(\"crystals\", state());"),
    ("AiModels.java", MODELS, "if (Boolean.FALSE.equals(body.get(\"all\")))"),
    ("AiModels.java", MODELS, "if (body.get(\"cloud\") instanceof Boolean on)"),
    ("AiModels.java", MODELS, "if (body.get(\"lead\") instanceof Boolean on)"),
    ("AiCloudSettings.java", CLOUD_SETTINGS, "case \"cloudtimeoutseconds\" -> _timeout = Math.max(5, Math.min(120, (int) num(value, 20)));"),
    ("AiCloudSettings.java", CLOUD_SETTINGS, "m.put(\"models\", ids);"),
    ("AiCloudKey.java", CLOUD_KEY, "private static final int MAX_KEY = 512;"),
    // KEY_LIMIT, and the words of "keyReason".
    ("AiCloudKey.java", CLOUD_KEY, "private static final int TIMEOUT_SECONDS = 15;"),
    ("AiCloudKey.java", CLOUD_KEY, "return \"ключ сохранён для другого адреса (\" + saved + \")\";\n"),
    ("AiCloudKey.java", CLOUD_KEY, "return _readError == null ? null : \"ключ не читается: \" + _readError;"),
    ("AiConsole.java", CONSOLE, "m.put(\"key\", set ? \"задан\" : hint.isEmpty() ? \"ключ не задан\" : hint);"),
];

/// Java sources come with LF or CRLF.
fn has_line(source: &str, line: &str) -> bool {
    source.replace("\r\n", "\n").contains(line)
}

/// What of AiConsole the launcher does not have, or has and the author has not any more.
fn pages_guard(console: &str) -> Vec<String> {
    let console = &console.replace("\r\n", "\n");
    let mut failures = Vec::new();
    let paths = author_paths(console);
    let parts = author_parts(console);
    if paths.is_empty() {
        failures.push("AiConsole.PATHS is not found".to_string());
    }
    if parts.is_empty() {
        failures.push("the parts of AiConsole.state are not found".to_string());
    }
    let actions = every_action().into_iter().map(|action| WorldAction::of(action).unwrap().request(1).path);
    let launcher: BTreeSet<&str> = actions.chain([module_api::STATE, module_api::SETTINGS]).collect();
    for path in &paths {
        if !launcher.contains(path.as_str()) && !BROWSER_ONLY.contains(&path.as_str()) {
            failures.push(format!(
                "{path}: a new path of AiConsole.PATHS - add its action to WorldAction (world_action.rs) and to every_action here, \
                 or to BROWSER_ONLY here if only the browser needs it"
            ));
        }
    }
    for path in launcher.iter().chain(BROWSER_ONLY) {
        if !paths.iter().any(|one| one == path) {
            failures.push(format!("{path}: not in AiConsole.PATHS any more - world_action.rs, module_api.rs"));
        }
    }
    for part in parts.iter().filter(|part| *part != "settings") {
        if !PARTS.contains(&part.as_str()) {
            failures.push(format!(
                "{part}: a new part of AiConsole.state - add it to PARTS (module_api.rs) and its type to WorldParts (worldState.ts)"
            ));
        }
    }
    for part in PARTS.iter().chain(&["settings"]) {
        if !parts.iter().any(|one| one == part) {
            failures.push(format!("{part}: not a part of AiConsole.state any more - PARTS (module_api.rs)"));
        }
    }
    failures
}

#[test]
fn author_pages_guard() {
    let failures = pages_guard(CONSOLE);
    assert!(failures.is_empty(), "{failures:#?}");
    let console = CONSOLE.replace("\r\n", "\n");
    let (paths, parts) = (author_paths(&console), author_parts(&console));
    println!("author_pages guard: {} paths, {} parts, {} lines", paths.len(), parts.len(), ACTION_LINES.len());
    assert_eq!((paths.len(), parts.len()), (22, 14));
    for (file, source, line) in ACTION_LINES {
        assert!(has_line(source, line), "{file} changed, world_action.rs counts on: {line}");
    }
}

#[test]
fn every_part_has_a_type_on_the_page() {
    const TYPES: &str = include_str!("../../../src/worldState.ts");
    let types = block(TYPES, "export interface WorldParts {", "\n}");
    let names: BTreeSet<&str> = types.lines().filter_map(|line| line.trim().split_once("?:")).map(|(name, _)| name).collect();
    assert_eq!(names, PARTS.iter().copied().collect(), "WorldParts (worldState.ts) against PARTS (module_api.rs)");
}

#[test]
fn author_pages_guard_corruptions() {
    let fails = |from: &str, to: &str, words: &str| {
        let console = CONSOLE.replace("\r\n", "\n");
        assert!(console.contains(from), "the corruption finds nothing to change: {from}");
        let failures = pages_guard(&console.replacen(from, to, 1));
        assert!(failures.iter().any(|failure| failure.contains(words)), "no failure with {words:?}: {failures:#?}");
    };
    let part = "m.put(\"voice\", section(\"voice\", AiConsole::voice));";
    // An extra path: with its constant and without one.
    let with_path = "static final String BANTER_PATH = \"/api/ai/banter\";\n\tstatic final Set<String> PATHS = Set.of(BANTER_PATH, STATE,";
    fails("static final Set<String> PATHS = Set.of(STATE,", with_path, "/api/ai/banter: a new path of AiConsole.PATHS");
    fails("PATHS = Set.of(STATE,", "PATHS = Set.of(STATE, NewClass.PATH,", "NewClass.PATH: a new path");
    // A path moved or gone.
    fails("\"/api/ai/signs/next\"", "\"/api/ai/signs/skip\"", "/api/ai/signs/next: not in AiConsole.PATHS any more");
    fails("CRYSTALS_LIST_PATH, CRYSTALS_SAVE_PATH);", "CRYSTALS_LIST_PATH);", "/api/ai/crystals/save: not in AiConsole.PATHS");
    // An extra part, a part gone, a part under another name.
    fails(part, &format!("{part}\n\t\tm.put(\"raids\", section(\"raids\", AiConsole::voice));"), "raids: a new part of AiConsole.state");
    fails(part, &format!("{part}\n\t\tm.put(RAIDS, section(RAIDS, AiConsole::voice));"), "m.put(RAIDS, section(RAIDS, AiConsole::voice));: a new part");
    fails(part, &format!("{part}\n\t\tm.putAll(more());"), "m.putAll(more());: a new part");
    fails(part, "", "voice: not a part of AiConsole.state any more");
    fails("m.put(\"cloud\", section(", "m.put(\"clouds\", section(", "clouds: a new part");
    // Zero found is a failure.
    fails("Set<String> PATHS = Set.of(", "Set<String> PATHS = setOf(", "AiConsole.PATHS is not found");
    fails("static String state()", "static String status()", "the parts of AiConsole.state are not found");
}
