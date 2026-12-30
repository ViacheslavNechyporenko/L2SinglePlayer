// One launcher at a time works on a folder: while it does, it keeps setup\logs\launcher_job.lock open and lets nobody else open it. The
// plugin of the single window does not tell two launchers apart that belong to two sessions of Windows, or one of them to the
// administrator. Windows closes the file with the process, so a launcher that has died keeps nothing; the steps do not inherit it. The
// file stays, and what is in it means nothing.

use std::fs::{self, File, OpenOptions};
use std::io;
use std::os::windows::fs::OpenOptionsExt;
use std::path::Path;
use std::time::Duration;

use windows::Win32::Foundation::ERROR_SHARING_VIOLATION;

use crate::step_lock;

const FILE: &str = r"setup\logs\launcher_job.lock";
const NO_SHARE: u32 = 0;
/// Another launcher that only looks has the file open for a moment.
const TRIES: usize = 10;
const PAUSE: Duration = Duration::from_millis(25);

/// The work of the folder is of this launcher for as long as this lives.
#[derive(Debug)]
pub struct JobLock {
    _file: File,
}

impl JobLock {
    /// One try; the folder of the logs has to be there.
    pub fn take(root: &Path) -> io::Result<Self> {
        let mut options = OpenOptions::new();
        options.read(true).write(true).create(true).truncate(false).share_mode(NO_SHARE);
        Ok(Self { _file: options.open(root.join(FILE))? })
    }

    /// For a work that is to begin now.
    pub fn take_patiently(root: &Path) -> io::Result<Self> {
        if let Some(logs) = root.join(FILE).parent() {
            fs::create_dir_all(logs)?;
        }
        for _ in 1..TRIES {
            match Self::take(root) {
                Err(error) if is_taken(&error) => std::thread::sleep(PAUSE),
                other => return other,
            }
        }
        Self::take(root)
    }

    /// Nothing is made by the look.
    pub fn is_held(root: &Path) -> bool {
        step_lock::is_held(&root.join(FILE))
    }
}

/// Another launcher has it.
pub fn is_taken(error: &io::Error) -> bool {
    error.raw_os_error() == Some(ERROR_SHARING_VIOLATION.0 as i32)
}
