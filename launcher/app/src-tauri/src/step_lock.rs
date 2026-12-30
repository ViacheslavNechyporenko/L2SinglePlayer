// Whether the update (step 23), the build (step 09), the change of the world (step 35), the download of the geodata (36), or one of the
// steps that touch no server - of the bot AI model (08), of the game (37) and of the voice (25) - runs now in the project. The rule of the
// setup wizard: Test-L2StepLock of setup\00_wizard_steps.ps1. The step keeps its lock file open for writing and lets others only read it, so an attempt
// to open the file for writing is refused. The file stays after the step: that it is there means nothing.
// The steps of the administrator (38) and of the bots (39) are not here: under them the server is not being changed, and the world is not
// closed. A work of the setup waits for them all the same (project.rs).

use std::fs::OpenOptions;
use std::path::Path;

use windows::Win32::Foundation::ERROR_ACCESS_DENIED;

use crate::setup_plan::Stranger;
use crate::text::is_absent;

const LOCKS: [&str; 4] = [
    r"setup\logs\23_update.lock",
    r"setup\logs\09_build_bots.lock",
    r"setup\logs\35_world_reset.lock",
    r"setup\logs\36_geodata_get.lock",
];
const LLM_LOCK: &str = r"setup\logs\08_llm.lock";
const CLIENT_LOCK: &str = r"setup\logs\37_client_get.lock";
const VOICE_LOCK: &str = r"setup\logs\25_voice.lock";

/// The file is never made or changed, and it is closed at once.
pub fn is_held(lock: &Path) -> bool {
    match OpenOptions::new().read(true).write(true).open(lock) {
        Ok(_) => false,
        // As in the wizard: no file, or a file closed to us for good, is no sign of a step; any other refusal is.
        Err(e) => !is_absent(&e) && e.raw_os_error() != Some(ERROR_ACCESS_DENIED.0 as i32),
    }
}

/// One of those that change the server.
pub fn step_runs(root: &Path) -> bool {
    LOCKS.iter().any(|lock| is_held(&root.join(lock)))
}

/// Steps 08, 37 and 25 change nothing of the server: the world wakes and is played in beside them. Steps 08 and 25 older than the launcher
/// have no lock.
pub fn aside_step_runs(root: &Path) -> Option<Stranger> {
    let steps = [(CLIENT_LOCK, Stranger::Client), (LLM_LOCK, Stranger::Llm), (VOICE_LOCK, Stranger::Voice)];
    steps.into_iter().find(|(lock, _)| is_held(&root.join(lock))).map(|(_, step)| step)
}
