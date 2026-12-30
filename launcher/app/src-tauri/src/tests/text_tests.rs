use std::fs::OpenOptions;
use std::os::windows::fs::OpenOptionsExt;

use super::TempDir;
use crate::text::{hosts_has_login, last_log_end, read_text, FileText};

#[test]
fn encodings() {
    let temp = TempDir::new();
    let text = |name: &str, bytes: &[u8]| read_text(&temp.file(name, bytes));
    assert_eq!(text("plain", "шаг".as_bytes()), FileText::Text("шаг".into()));
    assert_eq!(text("bom", "\u{FEFF}шаг".as_bytes()), FileText::Text("шаг".into()));
    let utf16: Vec<u8> = "\u{FEFF}шаг".encode_utf16().flat_map(u16::to_le_bytes).collect();
    assert_eq!(text("utf16", &utf16), FileText::Text("шаг".into()));
    assert_eq!(text("broken", b"SETUP \xFF"), FileText::Text("SETUP \u{FFFD}".into()));
}

#[test]
fn absent_open_for_writing_and_locked() {
    let temp = TempDir::new();
    assert_eq!(read_text(&temp.path().join("no file")), FileText::Absent);
    assert_eq!(read_text(&temp.path().join(r"no folder\no file")), FileText::Absent);
    let log = temp.file("run.log", "going on");
    {
        // As a running step holds its log: the reader must allow the writer.
        let _writer = OpenOptions::new().append(true).share_mode(0x1 | 0x2 | 0x4).open(&log).unwrap();
        assert_eq!(read_text(&log), FileText::Text("going on".into()));
    }
    let _exclusive = OpenOptions::new().read(true).share_mode(0).open(&log).unwrap();
    assert_eq!(read_text(&log), FileText::Unreadable);
}

#[test]
fn last_end_line_of_a_log() {
    assert_eq!(last_log_end(""), None);
    assert_eq!(last_log_end("SETUP 09 started"), None);
    assert_eq!(last_log_end("a\r\nSETUP 09 FINISHED: ok\r\nSETUP 09 FAILED: x"), Some("SETUP 09 FAILED"));
    assert_eq!(last_log_end("a\r\nSETUP 09 FAILED: x\r\nb SETUP 09 FINISHED"), Some("SETUP 09 FINISHED"));
    assert_eq!(last_log_end("SETUP 09 FINISHED\nSETUP 06b UNDO FAILED"), Some("SETUP 06b UNDO FAILED"));
    assert_eq!(last_log_end("SETUP SETUP 09 FINISHED"), Some("SETUP 09 FINISHED"));
    assert_eq!(last_log_end("SETUP x9 FINISHED SETUP 09  FINISHED"), None);
    assert_eq!(last_log_end("сборка SETUP 09 FINISHED готово"), Some("SETUP 09 FINISHED"));
}

#[test]
fn hosts_lines() {
    for good in [
        "127.0.0.1 l2authd.lineage2.com",
        "# x\r\n  127.0.0.1\tl2authd.lineage2.com\r\n",
        "127.0.0.1 localhost L2AuthD.Lineage2.com # game",
        "127.0.0.1 localhost # l2authd.lineage2.com",
    ] {
        assert!(hosts_has_login(good), "{good:?}");
    }
    for bad in [
        "",
        "# 127.0.0.1 l2authd.lineage2.com",
        "127.0.0.1 l2testauthd.lineage2.com",
        "127.0.0.1 l2authd.lineage2.com.example.org",
        "127.0.0.11 l2authd.lineage2.com",
        "10.0.0.5 l2authd.lineage2.com",
        "127.0.0.1\nl2authd.lineage2.com",
        "127.0.0.1 #l2authd.lineage2.com",
    ] {
        assert!(!hosts_has_login(bad), "{bad:?}");
    }
}
