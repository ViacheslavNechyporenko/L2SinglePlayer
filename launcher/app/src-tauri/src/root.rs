// The project folder: the argument --root, or the folders above the exe that hold setup\01_setup.ps1.

use std::ffi::OsString;
use std::path::{Path, PathBuf};

use serde::Serialize;

pub const ROOT_ARGUMENT: &str = "--root";
/// A folder with this file is a copy of the project.
const PROJECT_MARK: &str = r"setup\01_setup.ps1";
/// A copy where the server was built; a working copy of git has none.
const SERVER_MARK: &str = r"server\game";

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "state", rename_all = "camelCase")]
pub enum ProjectRoot {
    Found { path: PathBuf },
    /// `given` - the folder of --root when it is not the project.
    NotFound { given: Option<PathBuf> },
}

fn is_project(folder: &Path) -> bool {
    folder.join(PROJECT_MARK).is_file()
}

/// The value of --root: `--root <folder>` or `--root=<folder>`; the last one wins. None - the argument is absent.
pub fn root_argument(args: impl IntoIterator<Item = OsString>) -> Option<PathBuf> {
    let mut value = None;
    let mut args = args.into_iter();
    while let Some(arg) = args.next() {
        let text = arg.to_string_lossy();
        if text == ROOT_ARGUMENT {
            value = Some(args.next().unwrap_or_default());
        } else if let Some(folder) = text.strip_prefix(ROOT_ARGUMENT).and_then(|rest| rest.strip_prefix('=')) {
            value = Some(OsString::from(folder));
        }
    }
    // "D:\My folder\" in a command line ends with an escaped quote, which Windows leaves in the argument.
    value.map(|folder| match folder.to_str().and_then(|text| text.strip_suffix('"')) {
        Some(clean) => PathBuf::from(clean),
        None => PathBuf::from(folder),
    })
}

/// The nearest copy with a built server, else the nearest copy. A given folder is never replaced by another one.
pub fn find_root(given: Option<&Path>, start: &Path) -> ProjectRoot {
    if let Some(folder) = given {
        let path = std::path::absolute(folder).unwrap_or_else(|_| folder.to_path_buf());
        return if is_project(&path) { ProjectRoot::Found { path } } else { ProjectRoot::NotFound { given: Some(path) } };
    }
    let copies: Vec<&Path> = start.ancestors().filter(|folder| is_project(folder)).collect();
    match copies.iter().find(|folder| folder.join(SERVER_MARK).is_dir()).or(copies.first()) {
        Some(folder) => ProjectRoot::Found { path: folder.to_path_buf() },
        None => ProjectRoot::NotFound { given: None },
    }
}
