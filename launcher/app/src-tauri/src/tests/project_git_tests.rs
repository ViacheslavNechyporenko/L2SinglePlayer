// The version of the folder by files of .git made here as git makes them.

use std::fs;

use serde_json::json;

use super::TempDir;
use crate::project_git::{look, Folder};

const SHA: &str = "b43f6b2a1c0d9e8f7a6b5c4d3e2f1a0b9c8d7e6f";
const OTHER: &str = "6a22f44a1c0d9e8f7a6b5c4d3e2f1a0b9c8d7e6f";

/// A folder on this branch, with its commit in a file of its own.
pub fn on_branch(temp: &TempDir, branch: &str, sha: &str) {
    temp.file(r".git\HEAD", format!("ref: refs/heads/{branch}\n"));
    temp.file(&format!(".git/refs/heads/{branch}"), format!("{sha}\n"));
}

fn git(branch: &str, channel: bool) -> Folder {
    Folder::Git { branch: branch.into(), sha: SHA.into(), channel }
}

#[test]
fn branches() {
    for (branch, channel) in [("main", true), ("stage", true), ("dev", true), ("Dev", false), ("feature/launcher", false)] {
        let temp = TempDir::new();
        on_branch(&temp, branch, SHA);
        assert_eq!(look(temp.path()), git(branch, channel));
    }
}

#[test]
fn a_commit_in_packed_refs() {
    let temp = TempDir::new();
    temp.file(r".git\HEAD", "ref: refs/heads/main\n");
    let packed = format!(
        "# pack-refs with: peeled fully-peeled sorted \n{OTHER} refs/heads/feature/main\n{SHA} refs/heads/main\n\
         {OTHER} refs/remotes/origin/main\n{OTHER} refs/tags/v1\n^{OTHER}\n"
    );
    temp.file(r".git\packed-refs", &packed);
    assert_eq!(look(temp.path()), git("main", true));
    // A file of its own is newer.
    temp.file(r".git\packed-refs", packed.replace(SHA, OTHER));
    temp.file(r".git\refs\heads\main", SHA);
    assert_eq!(look(temp.path()), git("main", true));
    // Another branch only.
    let temp = TempDir::new();
    temp.file(r".git\HEAD", "ref: refs/heads/main\n");
    temp.file(r".git\packed-refs", format!("{SHA} refs/heads/dev\n"));
    assert_eq!(look(temp.path()), Folder::Zip);
}

#[test]
fn no_version_of_git() {
    let temp = TempDir::new();
    assert_eq!(look(temp.path()), Folder::Zip);
    // "git init", and nothing more.
    temp.file(r".git\HEAD", "ref: refs/heads/main\n");
    temp.folder(r".git\refs\heads");
    assert_eq!(look(temp.path()), Folder::Zip);
}

/// Somebody works on the project here: the launcher touches nothing.
#[test]
fn a_folder_of_a_developer() {
    // A working copy.
    let temp = TempDir::new();
    temp.file(".git", "gitdir: D:/L2Offline/.git/worktrees/proto\n");
    assert_eq!(look(temp.path()), Folder::Own);
    // A head on no branch, a head nobody understands, a strange name, no head.
    for head in [Some(SHA), Some("ref: refs/tags/v1"), Some("ref: refs/heads/"), Some("ref: refs/heads/../../HEAD"), None] {
        let temp = TempDir::new();
        temp.folder(r".git\refs\heads");
        if let Some(head) = head {
            temp.file(r".git\HEAD", head);
        }
        assert_eq!(look(temp.path()), Folder::Own, "{head:?}");
    }
    // Not a commit.
    let temp = TempDir::new();
    on_branch(&temp, "main", "ref: refs/heads/dev");
    assert_eq!(look(temp.path()), Folder::Own);
    // Its branches are kept in another way.
    on_branch(&temp, "main", SHA);
    fs::create_dir(temp.path().join(r".git\reftable")).unwrap();
    assert_eq!(look(temp.path()), Folder::Own);
}

#[test]
fn shape() {
    let json = |folder| serde_json::to_value(folder).unwrap();
    assert_eq!(json(git("dev", true)), json!({"kind": "git", "branch": "dev", "sha": SHA, "channel": true}));
    assert_eq!((json(Folder::Zip), json(Folder::Own)), (json!({"kind": "zip"}), json!({"kind": "own"})));
}
