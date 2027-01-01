// The project against the record of the last bot build: the rules of Compare-L2BuildRecord, Read-L2BuildRecord and
// Get-L2BuildInputs (setup\09_build_record.ps1). The wizard and the launcher must give the same verdict.

use std::collections::HashMap;
use std::fs::{self, Metadata};
use std::os::windows::fs::MetadataExt;
use std::path::{Path, PathBuf};

use crate::text::{is_absent, read_bytes};
use crate::win::sha256_file;

/// .NET ticks (since 0001-01-01) of the FILETIME epoch (1601-01-01).
const FILETIME_EPOCH_TICKS: u64 = 504_911_232_000_000_000;
const ATTRIBUTE_HIDDEN: u32 = 0x2;
const ATTRIBUTE_DIRECTORY: u32 = 0x10;
const ATTRIBUTE_REPARSE_POINT: u32 = 0x400;
const STEP_FILES: [&str; 4] = ["09_build_bots.ps1", "09_build_record.ps1", "10_server_rules.ps1", "10_rules_keep.ps1"];
const RECORD_HEADER: &str = "format\t1";

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum BadRecord {
    Unreadable,
    /// The last line has no line end.
    Cut,
    Format,
    /// Number of the line that is not a record.
    Line(usize),
    /// Number of the line that repeats a file.
    Repeat(usize),
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Verdict {
    Same,
    /// Added, gone or changed files: paths from the project folder, sorted.
    Changed(Vec<String>),
    NoRecord,
    Bad(BadRecord),
}

struct Row {
    path: String,
    length: u64,
    ticks: u64,
    sha: String,
}

struct Input {
    path: String,
    file: PathBuf,
    length: u64,
    ticks: u64,
}

/// Hashes of the files whose time differs from the record, kept for the life of the launcher: a file is read again only
/// when its length or time changes.
#[derive(Default)]
pub struct HashMemo {
    known: HashMap<(PathBuf, u64, u64), String>,
    /// How many files were really read (tests).
    pub computed: usize,
}

impl HashMemo {
    fn sha(&mut self, input: &Input) -> std::io::Result<String> {
        let key = (input.file.clone(), input.length, input.ticks);
        if let Some(sha) = self.known.get(&key) {
            return Ok(sha.clone());
        }
        let sha = sha256_file(&input.file)?;
        self.computed += 1;
        self.known.insert(key, sha.clone());
        Ok(sha)
    }
}

/// Paths are compared without regard to case, as the wizard does (StringComparer.OrdinalIgnoreCase).
fn path_key(path: &str) -> String {
    path.to_uppercase()
}

fn ticks_of(meta: &Metadata) -> u64 {
    meta.last_write_time() + FILETIME_EPOCH_TICKS
}

fn has(meta: &Metadata, attribute: u32) -> bool {
    meta.file_attributes() & attribute != 0
}

/// Get-ChildItem -File without -Force: hidden entries are not seen; -Recurse does not follow junctions and links.
fn add_files(folder: &Path, prefix: &str, recurse: bool, wanted: &dyn Fn(&str) -> bool, out: &mut Vec<Input>) {
    let Ok(entries) = fs::read_dir(folder) else {
        return;
    };
    for entry in entries.flatten() {
        let Ok(meta) = entry.metadata() else {
            continue;
        };
        if has(&meta, ATTRIBUTE_HIDDEN) {
            continue;
        }
        let name = entry.file_name().to_string_lossy().into_owned();
        let path = format!("{prefix}\\{name}");
        if has(&meta, ATTRIBUTE_DIRECTORY) {
            if recurse && !has(&meta, ATTRIBUTE_REPARSE_POINT) {
                add_files(&entry.path(), &path, recurse, wanted, out);
            }
        } else if wanted(&name) {
            out.push(Input { path, file: entry.path(), length: meta.file_size(), ticks: ticks_of(&meta) });
        }
    }
}

/// What goes into the server by step 09.
fn build_inputs(root: &Path) -> HashMap<String, Input> {
    let mut found = Vec::new();
    add_files(&root.join("src"), "src", true, &|_| true, &mut found);
    add_files(&root.join("kb"), "kb", false, &|name| name.to_ascii_lowercase().ends_with(".json"), &mut found);
    for step in STEP_FILES {
        let path = format!("setup\\{step}");
        let file = root.join(&path);
        if let Ok(meta) = fs::symlink_metadata(&file) {
            if !has(&meta, ATTRIBUTE_HIDDEN) && !has(&meta, ATTRIBUTE_DIRECTORY) {
                found.push(Input { path, file, length: meta.file_size(), ticks: ticks_of(&meta) });
            }
        }
    }
    found.into_iter().map(|input| (path_key(&input.path), input)).collect()
}

fn parse_row(line: &str) -> Option<Row> {
    let cells: Vec<&str> = line.split('\t').collect();
    let [kind, path, length, ticks, sha] = cells[..] else {
        return None;
    };
    let number = |text: &str, digits: usize| -> Option<u64> {
        let good = (1..=digits).contains(&text.len()) && text.bytes().all(|b| b.is_ascii_digit());
        // The wizard keeps the numbers in a signed 64-bit integer.
        good.then(|| text.parse::<i64>().ok()).flatten().and_then(|value| u64::try_from(value).ok())
    };
    if kind != "file" || path.is_empty() || sha.len() != 64 || !sha.bytes().all(|b| b.is_ascii_hexdigit()) {
        return None;
    }
    Some(Row { path: path.to_string(), length: number(length, 18)?, ticks: number(ticks, 19)?, sha: sha.to_ascii_uppercase() })
}

/// Ok(None) - there is no record.
fn read_record(record: &Path) -> Result<Option<HashMap<String, Row>>, BadRecord> {
    let bytes = match read_bytes(record) {
        Ok(bytes) => bytes,
        Err(e) if is_absent(&e) => return Ok(None),
        Err(_) => return Err(BadRecord::Unreadable),
    };
    let text = String::from_utf8(bytes).map_err(|_| BadRecord::Unreadable)?;
    let body = text.trim_start_matches('\u{FEFF}').strip_suffix("\r\n").ok_or(BadRecord::Cut)?;
    let mut lines = body.split("\r\n");
    if lines.next() != Some(RECORD_HEADER) {
        return Err(BadRecord::Format);
    }
    let mut rows = HashMap::new();
    for (index, line) in lines.enumerate() {
        let number = index + 2;
        let row = parse_row(line).ok_or(BadRecord::Line(number))?;
        if rows.insert(path_key(&row.path), row).is_some() {
            return Err(BadRecord::Repeat(number));
        }
    }
    Ok(Some(rows))
}

pub fn compare(root: &Path, record: &Path, memo: &mut HashMemo) -> Verdict {
    let rows = match read_record(record) {
        Ok(Some(rows)) => rows,
        Ok(None) => return Verdict::NoRecord,
        Err(why) => return Verdict::Bad(why),
    };
    let inputs = build_inputs(root);
    let mut changed: Vec<String> =
        rows.iter().filter(|(key, _)| !inputs.contains_key(*key)).map(|(_, row)| row.path.clone()).collect();
    for (key, input) in &inputs {
        let same = rows.get(key).is_some_and(|row| {
            input.length == row.length
                && (input.ticks == row.ticks || memo.sha(input).is_ok_and(|sha| sha == row.sha))
        });
        if !same {
            changed.push(input.path.clone());
        }
    }
    if changed.is_empty() {
        return Verdict::Same;
    }
    // StringComparer.Ordinal: by UTF-16 units.
    changed.sort_by_cached_key(|path| path.encode_utf16().collect::<Vec<u16>>());
    Verdict::Changed(changed)
}
