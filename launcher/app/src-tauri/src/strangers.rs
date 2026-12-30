// The steps of setup\ that work without this launcher: of the wizard, or of a launcher that left no record of them (setup_record.rs).
// Steps 23, 09, 35, 36, 08, 37 and 25 are seen by their locks (step_lock.rs), the others only by the command lines of the powershell.exe. To list these
// is too much for every check: it is done when the launcher has been opened, after a press that another step stood in the way of, and
// then for as long as a step is seen. The steps of another launcher that is open are told by its lock (job_lock.rs), with every look.

use std::path::{Path, PathBuf};
use std::sync::{Mutex, MutexGuard, PoisonError};

use crate::outside::Outside;
use crate::setup_plan::{a_step_runs, Stranger};

#[derive(Default)]
struct Seen {
    root: PathBuf,
    /// Windows has answered since there was a reason to ask.
    answered: bool,
    step: Option<Stranger>,
    /// By the record: of another launcher, or a step that is closed to this one.
    recorded: Option<Stranger>,
}

impl Seen {
    fn of(&mut self, root: &Path) -> &mut Self {
        if self.root != root {
            *self = Self { root: root.to_path_buf(), ..Self::default() };
        }
        self
    }
}

#[derive(Default)]
pub struct Strangers(Mutex<Seen>);

impl Strangers {
    fn lock(&self) -> MutexGuard<'_, Seen> {
        self.0.lock().unwrap_or_else(PoisonError::into_inner)
    }

    /// For every check while no work of ours goes on. When Windows does not tell, what was seen stays, and the next check asks again.
    pub fn look(&self, root: &Path, outside: &dyn Outside) {
        let mut seen = self.lock();
        let seen = seen.of(root);
        if seen.answered && seen.step.is_none() {
            return;
        }
        if let Ok(lines) = outside.powershells() {
            seen.step = a_step_runs(&lines, root);
            seen.answered = true;
        }
    }

    /// What the record of the folder says, while it is not for this launcher.
    pub fn told_by_record(&self, root: &Path, step: Option<Stranger>) {
        self.lock().of(root).recorded = step;
    }

    /// By the last look.
    pub fn seen(&self) -> Option<Stranger> {
        let seen = self.lock();
        seen.step.max(seen.recorded)
    }

    /// A step stood in the way of a press or of a work: the next check asks.
    pub fn ask_again(&self) {
        self.lock().answered = false;
    }
}
