// The commands of the page about the game: the folder the player has already, his files back, and the way into the server. What the
// download of the game is - project.rs, as the other works of the setup.

use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, MutexGuard, PoisonError, TryLockError};

use serde::Serialize;

use crate::client_entry::EntryQuestion;
use crate::client_plan;
use crate::hidden_step::{self, FailureKind, Step, StepFailure};
use crate::outside::Outside;
use crate::project::{lock, Inspector, ProjectState};
use crate::root::ProjectRoot;
use crate::setup_plan::STEP_CLIENT;

/// What step 37 does with the folder of the player.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum FolderWork {
    /// The game in it is made ready, and `client` becomes a link to it.
    Taking,
    /// Its files come back, and the link goes.
    Returning,
}

#[derive(Debug, Clone, Default)]
pub struct FolderView {
    pub work: Option<FolderWork>,
    /// How the last one has ended; None - well, or there was none.
    pub failure: Option<StepFailure>,
}

/// Step 37 in the folder of the player, on a thread of its own: it takes minutes, and the checks and the other commands go on meanwhile.
/// Begun only under the lock of a check, so there are never two of them.
#[derive(Default)]
pub struct FolderJob(Mutex<FolderView>);

impl FolderJob {
    fn lock(&self) -> MutexGuard<'_, FolderView> {
        self.0.lock().unwrap_or_else(PoisonError::into_inner)
    }

    pub fn work(&self) -> Option<FolderWork> {
        self.lock().work
    }

    pub fn view(&self) -> FolderView {
        self.lock().clone()
    }

    /// The player goes on to something else about the game: the words about the last work are over.
    pub fn forget(&self) {
        self.lock().failure = None;
    }

    fn begin(self: &Arc<Self>, work: FolderWork, run: impl FnOnce() -> Option<StepFailure> + Send + 'static) -> Result<(), StepFailure> {
        let mut state = self.lock();
        let job = self.clone();
        // The thread waits for this lock before it tells how it has ended.
        std::thread::Builder::new()
            .name("folder".into())
            .spawn(move || {
                let mut end = End { job, failure: Some(StepFailure::plain(FailureKind::Failed)) };
                end.failure = run();
            })
            .map_err(|error| StepFailure { kind: FailureKind::NotStarted, details: Some(error.to_string()) })?;
        *state = FolderView { work: Some(work), failure: None };
        Ok(())
    }
}

/// Whatever happens in the thread, the work must not go on for good.
struct End {
    job: Arc<FolderJob>,
    failure: Option<StepFailure>,
}

impl Drop for End {
    fn drop(&mut self) {
        *self.job.lock() = FolderView { work: None, failure: self.failure.take() };
    }
}

/// Runs step 37 and waits for its end.
struct Run {
    root: PathBuf,
    step: Step,
    outside: Arc<dyn Outside>,
    /// After a good end the player is asked for the way into the server; None - it is not needed.
    entry: Option<Arc<EntryQuestion>>,
}

impl Run {
    fn go(self) -> Option<StepFailure> {
        let Self { root, step, outside, entry } = self;
        let log = root.join(STEP_CLIENT.log);
        let before = hidden_step::written(&log);
        let failure = hidden_step::failure(outside.run_step(&root, &step), &log, before, client_plan::FINISHED);
        if let Some(entry) = entry.filter(|_| failure.is_none()) {
            entry.ask(&root, outside.places(&root).hosts, outside.clone());
        }
        failure
    }
}

impl Inspector {
    /// Asks the player for the folder of his game and begins to make `client` a link to it. The page tells no path. Err - Windows did not
    /// open its window.
    pub fn use_own_client(&self) -> Result<ProjectState, String> {
        // The second press: the window for the folder is open already.
        let _alone = match self.picking.try_lock() {
            Ok(alone) => alone,
            Err(TryLockError::Poisoned(left)) => left.into_inner(),
            Err(TryLockError::WouldBlock) => return Ok(self.inspect()),
        };
        let state = self.inspect();
        if let Some(refused) = refuse(state, |_| true) {
            return Ok(refused);
        }
        // Without the lock of a check: the page looks on while he makes up his mind.
        let Some(folder) = self.outside.pick_folder().map_err(|error| error.to_string())? else {
            return Ok(self.inspect());
        };
        let step = client_plan::own_step(&folder);
        // Windows does not let the files of an open game be changed. The one of the folder of now is looked at by the check.
        let is_open = self.outside.observe().game_is_open_in(&client_plan::shown(&folder));
        match (step, is_open) {
            (None, _) => Ok(self.with_failure(FailureKind::StrangePath)),
            (Some(_), true) => Ok(self.with_failure(FailureKind::GameOpen)),
            (Some(step), false) => Ok(self.change_client(FolderWork::Taking, step, |_| true)),
        }
    }

    /// Takes back what the project has changed in the game of the player, and removes the link; his folder stays.
    pub fn forget_client(&self) -> ProjectState {
        self.change_client(FolderWork::Returning, client_plan::forget_step(), client_plan::Game::is_link)
    }

    /// Begins step 37 if the fresh check allows it. How it goes and how it has ended is in the answers of the checks.
    fn change_client(&self, work: FolderWork, step: Step, fits: impl Fn(&client_plan::Game) -> bool) -> ProjectState {
        let mut memo = lock(&self.memo);
        let state = self.check(&mut memo);
        let ProjectRoot::Found { path } = &state.root else {
            return state;
        };
        let path = path.clone();
        if let Some(refused) = refuse(state, fits) {
            return refused;
        }
        let entry = (work == FolderWork::Taking).then(|| self.entry.clone());
        let run = Run { root: path, step, outside: self.outside.clone(), entry };
        let step_failure = self.setup.folder.begin(work, move || run.go()).err();
        ProjectState { step_failure, ..self.check(&mut memo) }
    }

    fn with_failure(&self, kind: FailureKind) -> ProjectState {
        ProjectState { step_failure: Some(StepFailure::plain(kind)), ..self.inspect() }
    }

    /// Windows asks the player for the rights to write the line that lets the game in.
    pub fn allow_entry(&self) -> ProjectState {
        let mut memo = lock(&self.memo);
        if let ProjectRoot::Found { path } = self.root() {
            self.setup.folder.forget();
            self.ask_for_entry(&path);
        }
        self.check(&mut memo)
    }

    /// Does not wait for his answer, and does nothing when the line is there.
    pub(crate) fn ask_for_entry(&self, root: &Path) {
        self.entry.ask(root, self.outside.places(root).hosts, self.outside.clone());
    }
}

/// Some - the folder of the game may not be changed now, and the answer says so; without a project folder there is nothing to say.
fn refuse(state: ProjectState, fits: impl Fn(&client_plan::Game) -> bool) -> Option<ProjectState> {
    let Some(client) = &state.client else {
        return Some(state);
    };
    let kind = match client.locked {
        Some(client_plan::ClientLock::GameOpen) => FailureKind::GameOpen,
        None if fits(&client.game) => return None,
        _ => FailureKind::Closed,
    };
    Some(ProjectState { step_failure: Some(StepFailure::plain(kind)), ..state })
}
