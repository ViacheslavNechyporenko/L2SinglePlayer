// The addresses of the pages "About" and "Support the project". Nothing is opened here: the browser is a stand-in.

use std::collections::HashSet;
use std::path::PathBuf;
use std::sync::atomic::Ordering;

use super::start_tests::{FakeWindows, Scene};
use super::TempDir;
use crate::links::all;
use crate::project::Inspector;

#[test]
fn every_address_is_a_page_of_the_web() {
    let links = all();
    assert!(links.len() >= 3);
    assert_eq!(links.iter().map(|link| &link.id).collect::<HashSet<_>>().len(), links.len(), "two links with one id");
    for link in links {
        assert!(link.url.starts_with("https://"), "{link:?}");
        assert!(!link.url.chars().any(|sign| sign.is_whitespace() || sign.is_control() || sign == '"'), "{link:?}");
    }
}

#[test]
fn only_a_known_id_is_opened() {
    let temp = TempDir::new();
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = Inspector::new("0.1.0", Some(temp.folder("empty")), PathBuf::new(), windows.clone());
    // "support-card" is a number to copy, not a page.
    for text in ["", "Project", "support-card", "https://example.com/", r"C:\Windows\System32\calc.exe", "https://t.me/L2SinglePlayer"] {
        assert_eq!(inspector.open_link(text), Err("notALink".to_string()), "{text:?}");
    }
    assert!(windows.opened.lock().unwrap().is_empty());
    for link in all() {
        assert_eq!(inspector.open_link(&link.id), Ok(()));
        assert_eq!(windows.opened.lock().unwrap().pop(), Some(link.url));
    }
    windows.refuse.store(true, Ordering::SeqCst);
    assert!(inspector.open_link("project").is_err());
}
