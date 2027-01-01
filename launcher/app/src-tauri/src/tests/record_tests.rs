use std::fs::{self, File};
use std::os::windows::fs::{MetadataExt, OpenOptionsExt};
use std::path::{Path, PathBuf};
use std::process::Command;
use std::time::{Duration, SystemTime};

use super::TempDir;
use crate::state::build_record::{compare, BadRecord, HashMemo, Verdict};
use crate::win::sha256_file;

const RECORD: &str = r"server\setup_state\bots_built.txt";
const FILES: [&str; 6] = [
    r"kb\npcs.json",
    r"setup\09_build_bots.ps1",
    r"setup\10_server_rules.ps1",
    r"src\aibots\AiBot.java",
    r"src\aibots\web\карта мира.html",
    r"src\datapack\a.xml",
];

fn row(root: &Path, relative: &str) -> String {
    let file = root.join(relative);
    let meta = fs::metadata(&file).unwrap();
    let ticks = meta.last_write_time() + 504_911_232_000_000_000;
    format!("file\t{relative}\t{}\t{ticks}\t{}\r\n", meta.len(), sha256_file(&file).unwrap())
}

/// A small project with its record as step 09 writes it.
pub fn built_project(temp: &TempDir) -> PathBuf {
    let mut text = String::from("format\t1\r\n");
    for relative in FILES {
        temp.file(relative, format!("content of {relative}"));
        text.push_str(&row(temp.path(), relative));
    }
    temp.file(RECORD, text)
}

fn verdict(temp: &TempDir) -> Verdict {
    compare(temp.path(), &temp.path().join(RECORD), &mut HashMemo::default())
}

fn changed(files: &[&str]) -> Verdict {
    Verdict::Changed(files.iter().map(|f| f.to_string()).collect())
}

pub fn touch(path: &Path, seconds: u64) {
    let time = SystemTime::now() + Duration::from_secs(seconds);
    File::options().write(true).open(path).unwrap().set_modified(time).unwrap();
}

#[test]
fn known_hash() {
    let temp = TempDir::new();
    let sha = sha256_file(&temp.file("abc", "abc")).unwrap();
    assert_eq!(sha, "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD");
    let empty = sha256_file(&temp.file("empty", "")).unwrap();
    assert_eq!(empty, "E3B0C44298FC1C149AFBF4C8996FB92427AE41E4649B934CA495991B7852B855");
}

#[test]
fn same_without_hashing() {
    let temp = TempDir::new();
    let record = built_project(&temp);
    let mut memo = HashMemo::default();
    assert_eq!(compare(temp.path(), &record, &mut memo), Verdict::Same);
    assert_eq!(memo.computed, 0);
}

#[test]
fn another_time_same_content_is_same_and_hashed_once() {
    let temp = TempDir::new();
    let record = built_project(&temp);
    touch(&temp.path().join(FILES[0]), 3600);
    let mut memo = HashMemo::default();
    assert_eq!(compare(temp.path(), &record, &mut memo), Verdict::Same);
    assert_eq!(compare(temp.path(), &record, &mut memo), Verdict::Same);
    assert_eq!(memo.computed, 1);
    touch(&temp.path().join(FILES[0]), 7200);
    assert_eq!(compare(temp.path(), &record, &mut memo), Verdict::Same);
    assert_eq!(memo.computed, 2);
}

#[test]
fn another_content_of_the_same_length_and_of_another_length() {
    let temp = TempDir::new();
    built_project(&temp);
    let first = temp.path().join(FILES[3]);
    let content = fs::read_to_string(&first).unwrap();
    fs::write(&first, content.replace("content", "CONTENT")).unwrap();
    touch(&first, 60);
    temp.file(FILES[0], "longer than before, much longer than before");
    assert_eq!(verdict(&temp), changed(&[FILES[0], FILES[3]]));
}

#[test]
fn extra_and_gone_files() {
    let temp = TempDir::new();
    built_project(&temp);
    temp.file(r"src\aibots\AiNew.java", "new");
    fs::remove_file(temp.path().join(FILES[5])).unwrap();
    assert_eq!(verdict(&temp), changed(&[r"src\aibots\AiNew.java", FILES[5]]));
}

#[test]
fn files_that_are_no_inputs() {
    let temp = TempDir::new();
    built_project(&temp);
    temp.file(r"kb\notes.txt", "not json");
    temp.file(r"kb\tools\x.json", "a sub-folder of kb");
    temp.file(r"setup\11_llm_8b.ps1", "another step");
    assert_eq!(verdict(&temp), Verdict::Same);
}

#[test]
fn hidden_files_and_junctions_are_skipped_as_in_powershell() {
    let temp = TempDir::new();
    built_project(&temp);
    let hidden = temp.file(r"src\hidden.txt", "x");
    assert!(Command::new("attrib").arg("+h").arg(&hidden).status().unwrap().success());
    temp.file(r"outside\y.txt", "y");
    let link = temp.path().join(r"src\link");
    let made = Command::new("cmd").args(["/c", "mklink", "/J"]).arg(&link).arg(temp.path().join("outside")).output();
    assert!(made.unwrap().status.success());
    let found = verdict(&temp);
    // The link itself, not what it points to.
    fs::remove_dir(&link).unwrap();
    assert_eq!(found, Verdict::Same);
}

#[test]
fn case_of_paths_does_not_matter() {
    let temp = TempDir::new();
    let record = built_project(&temp);
    let text = fs::read_to_string(&record).unwrap().replace("карта мира", "КАРТА Мира").replace("AiBot", "aibot");
    fs::write(&record, text).unwrap();
    assert_eq!(verdict(&temp), Verdict::Same);
}

#[test]
fn unreadable_input_is_changed() {
    let temp = TempDir::new();
    built_project(&temp);
    let file = temp.path().join(FILES[5]);
    touch(&file, 60);
    let _exclusive = File::options().read(true).share_mode(0).open(&file).unwrap();
    assert_eq!(verdict(&temp), changed(&[FILES[5]]));
}

#[test]
fn records_that_cannot_be_used() {
    let temp = TempDir::new();
    let record = built_project(&temp);
    let good = fs::read_to_string(&record).unwrap();
    let with = |text: &str| {
        fs::write(&record, text).unwrap();
        verdict(&temp)
    };
    let first_row = good.lines().nth(1).unwrap().to_string();
    assert_eq!(with(&format!("\u{FEFF}{good}")), Verdict::Same);
    assert_eq!(with(good.trim_end()), Verdict::Bad(BadRecord::Cut));
    assert_eq!(with(&good[..good.len() - 30]), Verdict::Bad(BadRecord::Cut));
    assert_eq!(with(""), Verdict::Bad(BadRecord::Cut));
    assert_eq!(with(&good.replace("format\t1", "format\t2")), Verdict::Bad(BadRecord::Format));
    assert_eq!(with(&good.replace("\r\n", "\n")), Verdict::Bad(BadRecord::Cut));
    assert_eq!(with(&format!("{good}rubbish\r\n")), Verdict::Bad(BadRecord::Line(FILES.len() + 2)));
    assert_eq!(with(&good.replacen("file\t", "dir\t", 1)), Verdict::Bad(BadRecord::Line(2)));
    assert_eq!(with(&format!("{good}{first_row}\r\n")), Verdict::Bad(BadRecord::Repeat(FILES.len() + 2)));
    fs::write(&record, b"format\t1\r\nfile\t\xFF\r\n").unwrap();
    assert_eq!(verdict(&temp), Verdict::Bad(BadRecord::Unreadable));
    {
        fs::write(&record, &good).unwrap();
        let _exclusive = File::options().read(true).share_mode(0).open(&record).unwrap();
        assert_eq!(verdict(&temp), Verdict::Bad(BadRecord::Unreadable));
    }
    fs::remove_file(&record).unwrap();
    assert_eq!(verdict(&temp), Verdict::NoRecord);
}
