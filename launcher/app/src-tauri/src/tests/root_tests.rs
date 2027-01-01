use std::ffi::OsString;
use std::path::PathBuf;

use super::TempDir;
use crate::root::{find_root, root_argument, ProjectRoot};

const MARK: &str = r"setup\01_setup.ps1";

fn args(list: &[&str]) -> Vec<OsString> {
    list.iter().map(OsString::from).collect()
}

#[test]
fn argument_forms() {
    assert_eq!(root_argument(args(&[])), None);
    assert_eq!(root_argument(args(&["--other", "x"])), None);
    assert_eq!(root_argument(args(&["--root", r"D:\Моя игра"])), Some(PathBuf::from(r"D:\Моя игра")));
    assert_eq!(root_argument(args(&[r"--root=D:\a b"])), Some(PathBuf::from(r"D:\a b")));
    assert_eq!(root_argument(args(&["--root", r"D:\a", "--root", r"D:\b"])), Some(PathBuf::from(r"D:\b")));
    assert_eq!(root_argument(args(&["--root", "D:\\a b\""])), Some(PathBuf::from(r"D:\a b")));
    assert_eq!(root_argument(args(&["--rooted", r"D:\a"])), None);
}

#[test]
fn argument_wins_over_the_exe_folder() {
    let temp = TempDir::new();
    temp.file(&format!(r"near\{MARK}"), "");
    temp.file(&format!(r"given\{MARK}"), "");
    let start = temp.folder(r"near\launcher");
    let given = temp.path().join("given");
    assert_eq!(find_root(Some(&given), &start), ProjectRoot::Found { path: given });
}

#[test]
fn wrong_argument_is_not_replaced_by_another_folder() {
    let temp = TempDir::new();
    temp.file(&format!(r"near\{MARK}"), "");
    let start = temp.folder(r"near\launcher");
    let given = temp.folder("empty");
    assert_eq!(find_root(Some(&given), &start), ProjectRoot::NotFound { given: Some(given) });
}

#[test]
fn nested_working_copy_gives_way_to_the_copy_with_a_server() {
    let temp = TempDir::new();
    temp.file(MARK, "");
    temp.folder(r"server\game");
    temp.file(&format!(r"_worktrees\копия 1\{MARK}"), "");
    let start = temp.folder(r"_worktrees\копия 1\launcher\app\target\release");
    assert_eq!(find_root(None, &start), ProjectRoot::Found { path: temp.path().to_path_buf() });
}

#[test]
fn nearest_server_and_nearest_copy() {
    let temp = TempDir::new();
    temp.file(MARK, "");
    let inner = temp.path().join("inner");
    temp.file(&format!(r"inner\{MARK}"), "");
    let start = temp.folder(r"inner\launcher");
    // No server anywhere: the nearest copy.
    assert_eq!(find_root(None, &start), ProjectRoot::Found { path: inner.clone() });
    // A server in both: the nearest one.
    temp.folder(r"server\game");
    temp.folder(r"inner\server\game");
    assert_eq!(find_root(None, &start), ProjectRoot::Found { path: inner });
}

#[test]
fn nothing_found() {
    let temp = TempDir::new();
    let start = temp.folder(r"a\b");
    assert_eq!(find_root(None, &start), ProjectRoot::NotFound { given: None });
}
