// What the launcher and the project folder have to agree upon: the steps it runs with their arguments, their words and logs, the files it
// reads and writes, the requests to the world. The file setup\launcher_contract.txt of the project holds one number, and it grows only when
// the launchers that are out would do harm or fail with the new project (ADR-2018). A launcher that is older than the project says so and
// begins nothing; a project without the file is older than the file and fits.

use std::path::Path;

use crate::github::{ask, Reply};
use crate::outside::Outside;
use crate::project_version::ACCEPT;
use crate::text::{read_text, FileText};

/// The greatest number this launcher understands.
pub const KNOWN: u32 = 1;
pub const FILE: &str = r"setup\launcher_contract.txt";
/// The same file of a branch in the main repository; the answer is the file itself.
pub const OF_BRANCH: &str =
    "https://api.github.com/repos/ViacheslavNechyporenko/L2SinglePlayer/contents/setup/launcher_contract.txt?ref=";

/// A file that is there and holds no number is of a project this launcher does not know.
fn is_known(text: &str) -> bool {
    let line = text.trim_start_matches('\u{feff}').lines().next().unwrap_or_default().trim();
    line.parse::<u32>().is_ok_and(|number| number <= KNOWN)
}

/// A file Windows does not give is no reason to close everything: the steps look at their own files.
pub fn fits_folder(root: &Path) -> bool {
    match read_text(&root.join(FILE)) {
        FileText::Text(text) => is_known(&text),
        FileText::Absent | FileText::Unreadable => true,
    }
}

/// None - GitHub did not say. The update goes on then: what it brings is looked at in the folder.
pub fn fits_branch(outside: &dyn Outside, branch: &str) -> Option<bool> {
    match ask(outside, ACCEPT, &format!("{OF_BRANCH}{branch}")) {
        Reply::Answer { code: Some(200), body } => Some(is_known(&body)),
        Reply::Answer { code: Some(404), .. } => Some(true),
        Reply::NoCurl | Reply::Silence(_) | Reply::Answer { .. } => None,
    }
}
