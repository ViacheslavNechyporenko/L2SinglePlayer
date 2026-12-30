// A step of setup_job.rs while it works: its process, what it says on its screen, and how much of a download is on the disk.

use std::fs;
use std::io::Read;
use std::path::{Path, PathBuf};
use std::time::SystemTime;

use crate::hidden_step::Going;
use crate::setup_plan::{Growing, Run};
use crate::text::open_shared;
use crate::voice_plan;

/// A step at work: just started, or found by its record.
pub struct AtWork {
    pub going: Box<dyn Going>,
    /// When its log was written last before it.
    pub before: Option<SystemTime>,
    pub screen: PathBuf,
    pub log: PathBuf,
    /// The screen, read as far as it has been heard.
    file: Option<fs::File>,
}

impl AtWork {
    pub fn new(root: &Path, run: &Run, going: Box<dyn Going>, before: Option<SystemTime>) -> Self {
        let (screen, log) = (root.join(run.step.screen), root.join(run.step.log));
        Self { going, before, file: open_shared(&screen).ok(), screen, log }
    }

    /// What is new on the screen.
    pub fn hear(&mut self) -> Vec<u8> {
        let mut bytes = Vec::new();
        if let Some(file) = &mut self.file {
            // What was read before an error is kept, the rest comes next time.
            let _ = file.read_to_end(&mut bytes);
        }
        bytes
    }
}

/// The file is only asked for its size: the one who writes it is not disturbed.
pub fn size(root: &Path, file: Growing) -> Option<u64> {
    let look = |path: PathBuf| fs::metadata(path).ok().filter(|meta| meta.is_file());
    // One of a download that broke off long ago may lie beside it.
    let last_part = |folder: &str, start: &str| {
        let is_part = |name: &str| name.starts_with(start) && name.to_ascii_lowercase().ends_with(".part");
        let parts = fs::read_dir(root.join(folder)).ok()?.flatten().filter(|entry| is_part(&entry.file_name().to_string_lossy()));
        parts.filter_map(|entry| look(entry.path())).max_by_key(|meta| meta.modified().ok())
    };
    let meta = match file {
        Growing::File(file) => look(root.join(file)),
        Growing::Parts(folder) => last_part(folder, ""),
        Growing::Named { folder, start } => last_part(folder, start),
        Growing::Whole(folder) => return voice_plan::downloaded(&root.join(folder)),
    };
    meta.map(|meta| meta.len())
}
