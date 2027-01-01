// Reading text files another program may be writing right now (a log of a running step), and the rules of the setup wizard for
// them: Read-L2Text, Test-L2LogHas, Test-L2LogEnd, the hosts line (setup\00_wizard.ps1, 00_wizard_steps.ps1).

use std::fs::{File, OpenOptions};
use std::io::{self, Read};
use std::os::windows::fs::OpenOptionsExt;
use std::path::Path;
use std::time::Duration;

/// FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE: the launcher never stands in the way of a writer.
const SHARE_ALL: u32 = 0x1 | 0x2 | 0x4;
const READ_TRIES: usize = 3;
const READ_PAUSE: Duration = Duration::from_millis(150);

/// The name the client asks for its login server (step 03 writes it to hosts).
const LOGIN_HOST: &str = "l2authd.lineage2.com";
const LOCAL_ADDRESS: &str = "127.0.0.1";

#[derive(Debug, PartialEq, Eq)]
pub enum FileText {
    Absent,
    /// The file is there, but it could not be read.
    Unreadable,
    Text(String),
}

pub fn open_shared(path: &Path) -> io::Result<File> {
    OpenOptions::new().read(true).share_mode(SHARE_ALL).open(path)
}

pub fn read_bytes(path: &Path) -> io::Result<Vec<u8>> {
    let mut bytes = Vec::new();
    open_shared(path)?.read_to_end(&mut bytes)?;
    Ok(bytes)
}

/// The file may be closed for a moment while another program writes it.
pub fn read_bytes_patiently(path: &Path) -> io::Result<Vec<u8>> {
    for _ in 1..READ_TRIES {
        match read_bytes(path) {
            Err(e) if !is_absent(&e) => std::thread::sleep(READ_PAUSE),
            other => return other,
        }
    }
    read_bytes(path)
}

pub fn read_text(path: &Path) -> FileText {
    match read_bytes_patiently(path) {
        Ok(bytes) => FileText::Text(decode(&bytes)),
        Err(e) if is_absent(&e) => FileText::Absent,
        Err(_) => FileText::Unreadable,
    }
}

/// No such file, or no such folder on the way to it.
pub fn is_absent(error: &io::Error) -> bool {
    matches!(error.kind(), io::ErrorKind::NotFound | io::ErrorKind::NotADirectory)
}

/// UTF-8 with or without a BOM; a UTF-16 BOM is honoured as the StreamReader of the wizard does.
fn decode(bytes: &[u8]) -> String {
    let utf16 = |rest: &[u8], unit: fn([u8; 2]) -> u16| {
        let units: Vec<u16> = rest.as_chunks::<2>().0.iter().map(|pair| unit(*pair)).collect();
        String::from_utf16_lossy(&units)
    };
    match bytes {
        [0xEF, 0xBB, 0xBF, rest @ ..] => String::from_utf8_lossy(rest).into_owned(),
        [0xFF, 0xFE, rest @ ..] => utf16(rest, u16::from_le_bytes),
        [0xFE, 0xFF, rest @ ..] => utf16(rest, u16::from_be_bytes),
        _ => String::from_utf8_lossy(bytes).into_owned(),
    }
}

/// The last end line of a step log, e.g. "SETUP 09 FINISHED" - the wizard's `SETUP \d+\w*(?: UNDO)? (?:FINISHED|FAILED)`.
pub fn last_log_end(text: &str) -> Option<&str> {
    const START: &str = "SETUP ";
    let mut last = None;
    let mut from = 0;
    while let Some(found) = text[from..].find(START) {
        let start = from + found;
        from = match end_mark_length(&text[start..]) {
            Some(length) => {
                last = Some(&text[start..start + length]);
                start + length
            }
            None => start + START.len(),
        };
    }
    last
}

/// The length of an end mark at the very start of `text` ("SETUP " is already there).
fn end_mark_length(text: &str) -> Option<usize> {
    let after = text.strip_prefix("SETUP ")?;
    if !after.starts_with(|c: char| c.is_ascii_digit()) {
        return None;
    }
    let mut rest = after.trim_start_matches(|c: char| c.is_alphanumeric() || c == '_');
    rest = rest.strip_prefix(" UNDO").unwrap_or(rest);
    let rest = rest.strip_prefix(" FINISHED").or_else(|| rest.strip_prefix(" FAILED"))?;
    Some(text.len() - rest.len())
}

/// True if hosts sends the client to this PC - the wizard's `^\s*127\.0\.0\.1\s+(.*\s)?l2authd\.lineage2\.com(\s|$)`, any case.
pub fn hosts_has_login(text: &str) -> bool {
    text.split('\n').any(|line| {
        let Some(rest) = line.trim_start().strip_prefix(LOCAL_ADDRESS) else {
            return false;
        };
        rest.starts_with(char::is_whitespace) && rest.split_whitespace().any(|word| word.eq_ignore_ascii_case(LOGIN_HOST))
    })
}
