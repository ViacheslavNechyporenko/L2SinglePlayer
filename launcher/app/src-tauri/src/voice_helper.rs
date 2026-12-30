// "Turn the voice on": start_voice.bat of the project in a window of its own. The file asks Windows for the rights of the administrator,
// and the helper works in another window with those rights: the launcher can neither see it as its child nor end it, the cross of that
// window does. Whether the helper works is told by its lock, voice\tmp\helper.lock. It needs no world: without one it waits.

use std::fs::File;
use std::io::Read;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, MutexGuard, PoisonError};
use std::time::{Duration, Instant};

use windows::Win32::Foundation::ERROR_LOCK_VIOLATION;

use crate::hidden_step::{FailureKind, StepFailure};
use crate::outside::Outside;
use crate::project::{lock, Inspector, ProjectState};
use crate::root::ProjectRoot;
use crate::voice_plan::{self, Helper};

const LOCK: &str = r"voice\tmp\helper.lock";
const LOOK: Duration = Duration::from_millis(if cfg!(test) { 5 } else { 500 });
/// From the "yes" of the player to the lock: a new window, the program built anew by javac, Java.
const LIMIT: Duration = Duration::from_millis(if cfg!(test) { 300 } else { 90_000 });

/// The helper of this folder works. It locks the bytes of the file, not the file: another program may open it and may not read it, and
/// Windows says so of an empty file too. The lock itself is never tried: a helper that begins at that very moment would think that it is
/// the second one, and go.
pub fn works(root: &Path) -> bool {
    let read = File::open(root.join(LOCK)).and_then(|mut file| file.read(&mut [0u8; 1]));
    read.is_err_and(|error| error.raw_os_error() == Some(ERROR_LOCK_VIOLATION.0 as i32))
}

/// What came of the last press. A thread of its own waits for it: the player may think long about the question of Windows.
pub struct VoiceStart(Mutex<Helper>);

impl Default for VoiceStart {
    fn default() -> Self {
        Self(Mutex::new(Helper::Off))
    }
}

impl VoiceStart {
    fn lock(&self) -> MutexGuard<'_, Helper> {
        self.0.lock().unwrap_or_else(PoisonError::into_inner)
    }

    pub fn view(&self, root: &Path) -> Helper {
        // The thread that waits tells of its end only after this look: "off" for a moment, though the helper works, is never said.
        let mut last = self.lock();
        if works(root) {
            // Whoever has turned it on: what was before it is over.
            if *last != Helper::Asking {
                *last = Helper::Off;
            }
            return Helper::Works;
        }
        last.clone()
    }

    fn begin(self: &Arc<Self>, root: PathBuf, outside: Arc<dyn Outside>) -> Result<(), StepFailure> {
        let mut last = self.lock();
        let start = self.clone();
        // The thread waits for this lock before it tells what came of it.
        std::thread::Builder::new()
            .name("voice".into())
            .spawn(move || {
                let mut end = End { start, helper: failed(FailureKind::Failed, None) };
                end.helper = wait(&root, &*outside);
            })
            .map_err(|error| StepFailure { kind: FailureKind::NotStarted, details: Some(error.to_string()) })?;
        *last = Helper::Asking;
        Ok(())
    }
}

/// Whatever happens in the thread, the page must not wait for good.
struct End {
    start: Arc<VoiceStart>,
    helper: Helper,
}

impl Drop for End {
    fn drop(&mut self) {
        *self.start.lock() = std::mem::replace(&mut self.helper, Helper::Off);
    }
}

fn failed(kind: FailureKind, details: Option<String>) -> Helper {
    Helper::Failed { failure: StepFailure { kind, details } }
}

/// Until the helper works, or it is clear that it will not. Off - its lock tells the rest.
fn wait(root: &Path, outside: &dyn Outside) -> Helper {
    let mut file = match outside.start_voice(root) {
        Ok(file) => file,
        Err(error) => return failed(FailureKind::NotStarted, Some(error.to_string())),
    };
    // With the rights of a launcher that has them the file asks nobody: it is the helper then, and it does not end by itself.
    let asks = !outside.is_administrator();
    let mut asked = None;
    loop {
        if works(root) {
            return Helper::Off;
        }
        match (file.code(), asked) {
            // The question of Windows has no limit; without one the file only builds the helper.
            (Ok(None), None) if !asks => asked = Some(Instant::now()),
            (Ok(None), None) => {}
            (Ok(Some(0)), None) if asks => asked = Some(Instant::now()),
            (Ok(Some(code)), None) if asks && code != 0 => return Helper::Refused,
            (Ok(Some(code)), _) if !asks => return failed(FailureKind::Failed, Some(format!("exit code {code}"))),
            (Err(error), _) => return failed(FailureKind::Failed, Some(error.to_string())),
            (_, Some(since)) if since.elapsed() >= LIMIT => return failed(FailureKind::TimedOut, None),
            _ => {}
        }
        std::thread::sleep(LOOK);
    }
}

impl Inspector {
    /// Turns the voice on if the fresh check allows it. Does not wait for the player: what he has answered is in the answers of the checks.
    pub fn start_voice(&self) -> ProjectState {
        let mut memo = lock(&self.memo);
        let state = self.check(&mut memo);
        let (ProjectRoot::Found { path }, Some(voice)) = (&state.root, &state.voice) else {
            return state;
        };
        // The second press, or it was turned on by hand.
        if matches!(voice.helper, Helper::Asking | Helper::Works) {
            return state;
        }
        if voice.locked.is_some() {
            return ProjectState { step_failure: Some(StepFailure::plain(FailureKind::Closed)), ..state };
        }
        let step_failure = self.voice.begin(path.clone(), self.outside.clone()).err();
        ProjectState { step_failure, ..self.check(&mut memo) }
    }

    /// Opens the guide of the companions; nothing happens when this version of the project has none.
    pub fn open_companion_guide(&self) -> Result<ProjectState, String> {
        let state = self.inspect();
        if let ProjectRoot::Found { path } = &state.root {
            if let Some(guide) = voice_plan::guide(path) {
                self.outside.open(guide.as_os_str()).map_err(|error| error.to_string())?;
            }
        }
        Ok(state)
    }
}
