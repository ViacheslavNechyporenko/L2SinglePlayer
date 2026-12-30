// What the player has put into geodata_src: whether step 06 can make the geodata of it, or it has to be downloaded.

use std::fs;
use std::path::Path;

use serde::Serialize;

use crate::setup_plan::STEP_GEODATA_GET;

/// What lies in geodata_src when the geodata is not installed.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Geodata {
    /// An archive .zip or the files .l2j: step 06 installs them.
    Zip,
    /// Only .l2d: the wizard converts them.
    L2d,
    /// Only .7z or .rar: to be unpacked by hand.
    Packed,
    None,
    /// None of the first, and the launcher downloads it: step 36 is in this project.
    Download,
}

pub const GEODATA_SOURCE: &str = "geodata_src";
/// Step 36 puts it down before the first map goes into its place and takes it away after the last one.
pub const GEODATA_MARK: &str = r"setup\logs\36_geodata_unfinished.txt";

/// Step 36 was stopped in the middle: a part of the maps is in its place, and only that step finishes it. How many maps there have to be
/// is not asked: the player may have a set of his own. A project without the step has nothing to finish it with.
pub fn is_cut(root: &Path) -> bool {
    root.join(GEODATA_MARK).is_file() && downloads(root)
}

/// The launcher gets the maps itself: step 36 is in this project.
pub fn downloads(root: &Path) -> bool {
    root.join(STEP_GEODATA_GET.file).is_file()
}

/// What becomes of it: `downloads` - step 36 is here. It looks for its own archive in the folder itself.
pub fn geodata_source(folder: &Path, downloads: bool) -> Geodata {
    match lies_in(folder) {
        Geodata::Zip => Geodata::Zip,
        _ if downloads => Geodata::Download,
        other => other,
    }
}

/// By the rules of step 06: a .zip is unpacked beside itself into a folder of its name, once; files count in every folder below.
fn lies_in(folder: &Path) -> Geodata {
    let mut found = Found::default();
    found.look(folder, true);
    match found {
        Found { ready: true, .. } | Found { new_zip: true, .. } => Geodata::Zip,
        Found { l2d: true, .. } => Geodata::L2d,
        Found { packed: true, .. } => Geodata::Packed,
        // Unpacked, and nothing one knows is in it: the step will say what it has found.
        Found { old_zip: true, .. } => Geodata::Zip,
        _ => Geodata::None,
    }
}

#[derive(Default)]
struct Found {
    /// 22_18.l2j
    ready: bool,
    l2d: bool,
    packed: bool,
    new_zip: bool,
    old_zip: bool,
}

impl Found {
    fn look(&mut self, folder: &Path, top: bool) {
        for entry in fs::read_dir(folder).into_iter().flatten().flatten() {
            if self.ready || self.new_zip {
                return;
            }
            // A link is no folder here: it may lead anywhere.
            let Ok(kind) = entry.file_type() else {
                continue;
            };
            let path = entry.path();
            if kind.is_dir() {
                self.look(&path, false);
                continue;
            }
            let name = entry.file_name().to_string_lossy().to_ascii_lowercase();
            let (name, extension) = name.rsplit_once('.').unwrap_or((&name, ""));
            match extension {
                "l2j" => self.ready |= is_region(name),
                "l2d" => self.l2d |= is_region(name),
                "7z" | "rar" => self.packed = true,
                "zip" if top && path.with_extension("").is_dir() => self.old_zip = true,
                "zip" if top => self.new_zip = true,
                _ => {}
            }
        }
    }
}

/// "22_18"
fn is_region(name: &str) -> bool {
    matches!(name.as_bytes(), [a, b, b'_', c, d] if [a, b, c, d].into_iter().all(u8::is_ascii_digit))
}
