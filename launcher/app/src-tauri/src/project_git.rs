// Which version of the project lies in the folder, by the files of .git alone: this is asked with every check, and a process for it
// would be too much. Nothing is written.

use std::fs;
use std::path::Path;

use serde::Serialize;

use crate::text::{is_absent, read_text, FileText};

const GIT: &str = ".git";
const BRANCHES: &str = "refs/heads/";
/// The branches step 23 updates from.
const CHANNELS: [&str; 3] = ["main", "stage", "dev"];

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "kind", rename_all = "camelCase")]
pub enum Folder {
    Git {
        branch: String,
        sha: String,
        /// The branch is one of the channels: only such a folder is updated from here.
        channel: bool,
    },
    /// Unpacked from an archive: there is no git, or it has not one commit.
    Zip,
    /// Somebody works on the project here: a working copy of git, a head on no branch, a .git that cannot be read.
    Own,
}

impl Folder {
    pub fn sha(&self) -> Option<&str> {
        match self {
            Folder::Git { sha, .. } => Some(sha),
            Folder::Zip | Folder::Own => None,
        }
    }
}

pub fn is_sha(text: &str) -> bool {
    (40..=64).contains(&text.len()) && text.bytes().all(|b| b.is_ascii_hexdigit())
}

/// The commit of a branch in packed-refs: lines "<sha> refs/heads/<branch>".
fn packed(text: &str, branch: &str) -> Option<String> {
    let of_branch = |line: &str| {
        let (sha, name) = line.trim_end().split_once(' ')?;
        (name.strip_prefix(BRANCHES) == Some(branch) && is_sha(sha)).then(|| sha.to_string())
    };
    text.lines().find_map(of_branch)
}

/// The commit of a working copy that stands on no branch as well: that of the core, L2J_Mobius. None - it cannot be read.
pub fn head(root: &Path) -> Option<String> {
    let git = root.join(GIT);
    let line = |file: &Path| match read_text(file) {
        FileText::Text(text) => Some(text.trim().to_string()),
        FileText::Absent | FileText::Unreadable => None,
    };
    let head = line(&git.join("HEAD"))?;
    let sha = match head.strip_prefix("ref:").map(|name| name.trim().strip_prefix(BRANCHES)) {
        None => head,
        Some(branch) => {
            let branch = branch.filter(|name| !name.contains([':', '\\']) && !name.split('/').any(|part| part == ".."))?;
            line(&git.join(BRANCHES).join(branch)).or_else(|| packed(&line(&git.join("packed-refs"))?, branch))?
        }
    };
    is_sha(&sha).then(|| sha.to_ascii_lowercase())
}

pub fn look(root: &Path) -> Folder {
    let git = root.join(GIT);
    match fs::symlink_metadata(&git) {
        Err(error) if is_absent(&error) => return Folder::Zip,
        Ok(meta) if meta.is_dir() => {}
        // A file: a working copy beside the main one. Or it is closed to us.
        _ => return Folder::Own,
    }
    // A way to keep the branches that is not read here: git itself puts a false HEAD there.
    if git.join("reftable").exists() {
        return Folder::Own;
    }
    let FileText::Text(head) = read_text(&git.join("HEAD")) else {
        return Folder::Own;
    };
    let branch = head.trim().strip_prefix("ref:").and_then(|name| name.trim().strip_prefix(BRANCHES));
    // It becomes the name of a file: git itself allows none of these.
    let is_name = |branch: &&str| !branch.is_empty() && !branch.contains([':', '\\']) && !branch.split('/').any(|part| part == "..");
    let Some(branch) = branch.filter(is_name) else {
        return Folder::Own;
    };
    let sha = match read_text(&git.join(BRANCHES).join(branch)) {
        FileText::Text(text) if is_sha(text.trim()) => text.trim().to_string(),
        FileText::Absent => match read_text(&git.join("packed-refs")) {
            FileText::Text(text) => match packed(&text, branch) {
                Some(sha) => sha,
                None => return Folder::Zip,
            },
            FileText::Absent => return Folder::Zip,
            FileText::Unreadable => return Folder::Own,
        },
        FileText::Text(_) | FileText::Unreadable => return Folder::Own,
    };
    Folder::Git { channel: CHANNELS.contains(&branch), branch: branch.to_string(), sha }
}
