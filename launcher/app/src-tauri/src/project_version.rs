// The numbers of the project (the file VERSION): of this folder, and of the channels on GitHub. A folder from an archive does not know its
// commit, so whether it has a newer version is told by them; the comparing is for the page (src\setup.ts), for only the player knows his
// channel. And before a folder goes to another channel the core itself looks whether that would take it back. Not one word of the answer
// goes to the page as it came - only a number, taken apart and put together anew.

use std::path::Path;

use serde::Serialize;

use crate::github::{ask, code_word, Reply};
use crate::outside::Outside;
use crate::text::{read_text, FileText};
use crate::update_check::{AnswerKind, UpdateAnswer};

/// The channels an archive may be of.
pub const MAIN: &str = "https://api.github.com/repos/ViacheslavNechyporenko/L2SinglePlayer/contents/VERSION?ref=main";
pub const STAGE: &str = "https://api.github.com/repos/ViacheslavNechyporenko/L2SinglePlayer/contents/VERSION?ref=stage";
/// The answer is the file itself.
pub const ACCEPT: &str = "Accept: application/vnd.github.raw+json";

/// None - this channel has no number: there is no such file or branch, or it is no number.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize)]
pub struct Versions {
    pub main: Option<String>,
    pub stage: Option<String>,
}

/// The number a file VERSION holds, by the rules of Read-L2Version (setup\00_version.ps1): yyyy.MM.dd or yyyy.MM.dd.N, N up to 999, ".1" is
/// read and never written. Nothing but the number may be there.
pub fn number(text: &str) -> Option<String> {
    let text = text.strip_prefix('\u{feff}').unwrap_or(text);
    let text = text.strip_suffix('\n').map_or(text, |line| line.strip_suffix('\r').unwrap_or(line));
    let mut parts = text.split('.');
    let (year, month, day) = (digits(parts.next()?, 4)?, digits(parts.next()?, 2)?, digits(parts.next()?, 2)?);
    let merge = match parts.next() {
        None => 1,
        Some(merge) if (1..=3).contains(&merge.len()) && !merge.starts_with('0') => digits(merge, merge.len())?,
        Some(_) => return None,
    };
    let good = parts.next().is_none() && year > 0 && (1..=days_of(year, month)).contains(&day);
    let suffix = if merge > 1 { format!(".{merge}") } else { String::new() };
    good.then(|| format!("{year:04}.{month:02}.{day:02}{suffix}"))
}

fn digits(text: &str, length: usize) -> Option<u32> {
    (text.len() == length && text.bytes().all(|byte| byte.is_ascii_digit())).then(|| text.parse().ok()).flatten()
}

/// 0 - there is no such month.
fn days_of(year: u32, month: u32) -> u32 {
    let leap = year.is_multiple_of(4) && (!year.is_multiple_of(100) || year.is_multiple_of(400));
    match month {
        2 => 28 + u32::from(leap),
        4 | 6 | 9 | 11 => 30,
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        _ => 0,
    }
}

/// The first line of the file of this folder, whatever it holds.
pub fn of_folder(root: &Path) -> Option<String> {
    match read_text(&root.join("VERSION")) {
        FileText::Text(text) => text.lines().next().map(str::trim).filter(|line| !line.is_empty()).map(str::to_string),
        FileText::Absent | FileText::Unreadable => None,
    }
}

/// Whether `a` goes before `b`. None - one of them is no number.
fn is_older(a: &str, b: &str) -> Option<bool> {
    let parts = |text: &str| Some(number(text)?.split('.').filter_map(|part| part.parse().ok()).collect::<Vec<u32>>());
    // The first of the day has no fourth part, and a shorter list goes before a longer one.
    Some(parts(a)? < parts(b)?)
}

/// Whether the version of this channel is older than the one of the folder. None - it is not known: no answer, no number there or here.
pub fn takes_back(root: &Path, branch: &str, outside: &dyn Outside) -> Option<bool> {
    let url = match branch {
        "main" => MAIN,
        "stage" => STAGE,
        _ => return None,
    };
    is_older(&of_channel(outside, url).ok()??, &of_folder(root)?)
}

/// Why there is no answer, and the words for it.
type Failure = (AnswerKind, Option<String>);

/// Err - GitHub did not say whether the channel has a number.
fn of_channel(outside: &dyn Outside, url: &str) -> Result<Option<String>, Failure> {
    match ask(outside, ACCEPT, url) {
        Reply::NoCurl => Err((AnswerKind::NoCurl, None)),
        Reply::Silence(words) => Err((AnswerKind::NoAnswer, words)),
        Reply::Answer { code: Some(200), body } => Ok(number(&body)),
        Reply::Answer { code: Some(404), .. } => Ok(None),
        Reply::Answer { code, .. } => Err((AnswerKind::Refused, code_word(code))),
    }
}

/// Both at once: without the internet each of them may wait for long. One that answered is enough.
pub fn check(outside: &dyn Outside) -> UpdateAnswer {
    let (main, stage) = std::thread::scope(|scope| {
        let stage = scope.spawn(|| of_channel(outside, STAGE));
        let main = of_channel(outside, MAIN);
        (main, stage.join().unwrap_or_else(|panic| std::panic::resume_unwind(panic)))
    });
    match (main, stage) {
        (Err((kind, details)), Err(_)) => UpdateAnswer { details, ..UpdateAnswer::without_commit(kind) },
        (main, stage) => {
            let versions = Versions { main: main.unwrap_or_default(), stage: stage.unwrap_or_default() };
            UpdateAnswer { versions: Some(versions), ..UpdateAnswer::without_commit(AnswerKind::Versions) }
        }
    }
}
