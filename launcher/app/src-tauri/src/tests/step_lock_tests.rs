// The locks of the steps on real files, held the way the steps hold them.

use std::fs::{self, File, OpenOptions};
use std::os::windows::fs::OpenOptionsExt;
use std::path::Path;

use super::TempDir;
use crate::setup_plan::Stranger;
use crate::step_lock::{aside_step_runs, step_runs};

pub const UPDATE: &str = r"setup\logs\23_update.lock";
pub const BUILD: &str = r"setup\logs\09_build_bots.lock";
pub const LLM: &str = r"setup\logs\08_llm.lock";
pub const GEODATA: &str = r"setup\logs\36_geodata_get.lock";
pub const CLIENT: &str = r"setup\logs\37_client_get.lock";
pub const VOICE: &str = r"setup\logs\25_voice.lock";
const FILE_SHARE_READ: u32 = 1;

/// Enter-L2StepLock of the steps: open for writing, the others may only read.
pub fn hold(lock: &Path) -> File {
    OpenOptions::new().read(true).write(true).create(true).truncate(false).share_mode(FILE_SHARE_READ).open(lock).unwrap()
}

#[test]
fn held_and_left_behind() {
    let temp = TempDir::new();
    assert!(!step_runs(temp.path()), "no folder of logs");
    temp.folder(r"setup\logs");
    assert!(!step_runs(temp.path()), "no locks");
    for name in [UPDATE, BUILD] {
        let lock = temp.file(name, "token 42");
        let before = fs::metadata(&lock).unwrap().modified().unwrap();
        assert!(!step_runs(temp.path()), "{name} was left behind");
        let step = hold(&lock);
        assert!(step_runs(temp.path()), "{name} is held");
        drop(step);
        assert!(!step_runs(temp.path()), "{name} is free again");
        // Nothing is written into it.
        assert_eq!(fs::read_to_string(&lock).unwrap(), "token 42");
        assert_eq!(fs::metadata(&lock).unwrap().modified().unwrap(), before);
    }
}

/// The model comes beside the game: its lock is not one of those that close it.
#[test]
fn the_step_of_the_model() {
    let temp = TempDir::new();
    let runs = || (step_runs(temp.path()), aside_step_runs(temp.path()));
    assert_eq!(runs(), (false, None));
    let lock = temp.file(LLM, "");
    assert_eq!(runs(), (false, None), "it was left behind");
    let step = hold(&lock);
    assert_eq!(runs(), (false, Some(Stranger::Llm)));
    // Of the two the game closes more.
    let game = hold(&temp.file(CLIENT, ""));
    assert_eq!(runs(), (false, Some(Stranger::Client)));
    drop(step);
    assert_eq!(runs(), (false, Some(Stranger::Client)));
    // The voice, the last of the three, closes the least.
    let voice = hold(&temp.file(VOICE, ""));
    assert_eq!(runs(), (false, Some(Stranger::Client)));
    drop(game);
    assert_eq!(runs(), (false, Some(Stranger::Voice)));
    let model = hold(&lock);
    assert_eq!(runs(), (false, Some(Stranger::Llm)));
    drop((model, voice));
    for lock in [UPDATE, GEODATA] {
        let _other = hold(&temp.file(lock, ""));
        assert_eq!(runs(), (true, None), "{lock}");
    }
}

#[test]
fn no_lock_is_made() {
    let temp = TempDir::new();
    let logs = temp.folder(r"setup\logs");
    assert!(!step_runs(temp.path()) && aside_step_runs(temp.path()).is_none());
    assert_eq!(fs::read_dir(logs).unwrap().count(), 0);
}

/// The wizard takes a file that is closed for writing for a free one; so does the launcher.
#[test]
fn closed_for_writing() {
    let temp = TempDir::new();
    let lock = temp.file(UPDATE, "");
    let mut rights = fs::metadata(&lock).unwrap().permissions();
    rights.set_readonly(true);
    fs::set_permissions(&lock, rights.clone()).unwrap();
    assert!(!step_runs(temp.path()));
    #[expect(clippy::permissions_set_readonly_false, reason = "a test file of Windows, to delete it")]
    rights.set_readonly(false);
    fs::set_permissions(&lock, rights).unwrap();
}
