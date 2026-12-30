// The administrator of the world: who of the characters of the player has the rights to make bots, and step 38 that gives and takes them.
// The step alone asks the database; its answer is setup\logs\38_admin_rights.json. It runs only by a press, on a thread of its own.

use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, MutexGuard, PoisonError};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use serde::{Deserialize, Serialize};

use crate::hidden_step::{self, written, FailureKind, Step, StepFailure};
use crate::local_db;
use crate::outside::Outside;
use crate::project::{lock, Inspector, ProjectState};
use crate::root::ProjectRoot;
use crate::setup_plan::{StepFile, STEP_SCHEMA, STEP_WORLD};
use crate::step_lock::is_held;
use crate::text::{last_log_end, read_text, FileText};

pub const STEP: &str = r"setup\38_admin_rights.ps1";
const LOG: &str = r"setup\logs\38_admin_rights.log";
const LOCK: &str = r"setup\logs\38_admin_rights.lock";
pub const ANSWER: &str = r"setup\logs\38_admin_rights.json";
const FINISHED: &str = "SETUP 38 FINISHED";
const FORMAT: u32 = 1;
/// The other way to the rights: the player has typed the name in the window of the wizard.
const WIZARD_LOG: &str = r"setup\logs\05_admin.log";
const WIZARD_FINISHED: &str = "SETUP 05 FINISHED";
/// A step opens its log anew for every line, and a reader makes it lose one: a log written this very moment is left alone.
const AT_REST: Duration = Duration::from_secs(if cfg!(test) { 0 } else { 5 });
/// The step may have to start the database of the folder and to put it out again.
const LIMIT: Duration = Duration::from_secs(300);
/// Longer than any name of the game; the same rule as in the step.
const NAME_LENGTH: usize = 35;
/// Of a name that cannot go into its command line the step says the same.
const BAD_NAME: &str = "the name is not a character name";

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Character {
    pub name: String,
    pub level: u32,
    pub admin: bool,
    /// By the database: he may be in the game right now.
    pub online: bool,
    pub banned: bool,
}

#[derive(Deserialize)]
struct Answer {
    format: u32,
    /// Unix time in milliseconds.
    at: u64,
    characters: Vec<Character>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum KnownAdmin {
    Yes,
    No,
    /// Nobody has looked since the world was made.
    Unknown,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "kind", rename_all = "camelCase")]
pub enum RightsWork {
    List,
    Give { name: String },
    Take { name: String },
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum RightsLock {
    /// The project is older than the launcher.
    NoStep,
    /// A step changes the server, or the world is on its way up or down: step 38 needs the database of the folder for itself.
    Updating,
}

/// The part of the answer about the administrator.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct AdminView {
    pub known: KnownAdmin,
    /// Those who were in the world last come first. None - nobody has looked since the world was made.
    pub list: Option<Vec<Character>>,
    pub work: Option<RightsWork>,
    pub failure: Option<StepFailure>,
    /// The last rights that were given or taken since the launcher was opened.
    pub done: Option<RightsWork>,
    pub locked: Option<RightsLock>,
}

/// The name goes into the command line of the step. The server lets others in too: they are in the list, and that is all.
pub fn is_name(name: &str) -> bool {
    (1..=NAME_LENGTH).contains(&name.len()) && name.bytes().all(|byte| byte.is_ascii_alphanumeric())
}

/// The last answer of step 38 with its time. One that is not understood to the last word is as good as none.
fn answer(root: &Path) -> Option<(SystemTime, Vec<Character>)> {
    let FileText::Text(text) = read_text(&root.join(ANSWER)) else {
        return None;
    };
    let answer: Answer = serde_json::from_str(&text).ok()?;
    (answer.format == FORMAT).then_some((UNIX_EPOCH.checked_add(Duration::from_millis(answer.at))?, answer.characters))
}

/// When the world of now was made, at the latest: the last run of the steps that make one or change it for another.
fn world_begins(root: &Path) -> Option<SystemTime> {
    let time = |step: &StepFile| written(&root.join(step.log));
    time(&STEP_SCHEMA).max(time(&STEP_WORLD))
}

/// When step 05 has given the rights to a name; None - it has not, or its window is still at it.
fn given_by_the_wizard(root: &Path) -> Option<SystemTime> {
    let log = root.join(WIZARD_LOG);
    let time = written(&log).filter(|time| time.elapsed().unwrap_or_default() >= AT_REST)?;
    let is_good = matches!(read_text(&log), FileText::Text(text) if last_log_end(&text) == Some(WIZARD_FINISHED));
    is_good.then_some(time)
}

fn known(root: &Path) -> (KnownAdmin, Option<Vec<Character>>) {
    let begins = world_begins(root);
    // The answer has whole milliseconds, a file finer ones.
    let is_of_now = |time: SystemTime| begins.is_none_or(|begins| time + Duration::from_millis(1) > begins);
    let answer = answer(root).filter(|(at, _)| is_of_now(*at));
    let wizard = given_by_the_wizard(root).filter(|time| is_of_now(*time));
    let said = answer.as_ref().map(|(at, list)| (*at, list.iter().any(|one| one.admin)));
    let known = match (said, wizard) {
        (Some((_, true)), _) => KnownAdmin::Yes,
        // Whoever of the two spoke last is right.
        (Some((at, false)), Some(given)) if given > at => KnownAdmin::Yes,
        (Some((_, false)), _) => KnownAdmin::No,
        (None, Some(_)) => KnownAdmin::Yes,
        (None, None) => KnownAdmin::Unknown,
    };
    (known, answer.map(|(_, list)| list))
}

/// `closed` - a step changes the server, or the world is on its way up or down.
pub fn look(root: &Path, closed: bool, job: &RightsJob) -> AdminView {
    // First: a step that ends right now has still worked for the whole look, and its answer comes with its end.
    let (work, failure, done) = {
        let state = job.lock();
        (state.work.clone(), state.failure.clone(), state.done.clone())
    };
    let (known, list) = known(root);
    // The start file by hand and the steps of the database: step 38 would be refused. It holds this lock itself too.
    let database_is_taken = || work.is_none() && !is_held(&root.join(LOCK)) && local_db::lock_is_held(root);
    let locked = if !root.join(STEP).is_file() {
        Some(RightsLock::NoStep)
    } else {
        (closed || database_is_taken()).then_some(RightsLock::Updating)
    };
    AdminView { known, list, work, failure, done, locked }
}

#[derive(Default)]
struct RightsState {
    work: Option<RightsWork>,
    failure: Option<StepFailure>,
    done: Option<RightsWork>,
}

/// Step 38 on a thread of its own. Begun only under the lock of a check, so there are never two of them.
#[derive(Default)]
pub struct RightsJob(Mutex<RightsState>);

impl RightsJob {
    fn lock(&self) -> MutexGuard<'_, RightsState> {
        self.0.lock().unwrap_or_else(PoisonError::into_inner)
    }

    /// Step 38 works, for this launcher or in a window.
    pub fn works(&self, root: &Path) -> bool {
        self.lock().work.is_some() || is_held(&root.join(LOCK))
    }

    /// It takes the lock of the database of the folder: the world would not get it and would not come up. Seconds, and nothing at all for a
    /// folder whose database is a service of Windows.
    pub fn holds_the_database(&self, root: &Path) -> bool {
        local_db::mark(root).is_some() && self.works(root)
    }

    fn begin(self: &Arc<Self>, work: RightsWork, root: PathBuf, outside: Arc<dyn Outside>) -> Result<(), StepFailure> {
        let mut state = self.lock();
        let (job, its) = (self.clone(), work.clone());
        // The thread waits for this lock before it tells how it has ended.
        std::thread::Builder::new()
            .name("rights".into())
            .spawn(move || {
                let mut end = End { job, work: its, failure: Some(StepFailure::plain(FailureKind::Failed)) };
                end.failure = run(&root, &end.work, &*outside);
            })
            .map_err(|error| StepFailure { kind: FailureKind::NotStarted, details: Some(error.to_string()) })?;
        state.work = Some(work);
        state.failure = None;
        Ok(())
    }
}

/// Whatever happens in the thread, the work must not go on for good.
struct End {
    job: Arc<RightsJob>,
    work: RightsWork,
    failure: Option<StepFailure>,
}

impl Drop for End {
    fn drop(&mut self) {
        let mut state = self.job.lock();
        state.work = None;
        state.failure = self.failure.take();
        if state.failure.is_none() && self.work != RightsWork::List {
            state.done = Some(self.work.clone());
        }
    }
}

fn run(root: &Path, work: &RightsWork, outside: &dyn Outside) -> Option<StepFailure> {
    let words = match work {
        RightsWork::List => vec!["-List"],
        RightsWork::Give { name } => vec!["-Give", name],
        RightsWork::Take { name } => vec!["-Take", name],
    };
    let step = Step { file: STEP, args: words.into_iter().map(str::to_string).collect(), limit: LIMIT };
    let log = root.join(LOG);
    let before = written(&log);
    hidden_step::failure_under_lock(outside.run_step(root, &step), &log, &root.join(LOCK), before, FINISHED)
}

impl Inspector {
    /// Asks the database who there is. Does not wait: the list is in the answers of the checks.
    pub fn list_characters(&self) -> ProjectState {
        self.change_rights(RightsWork::List)
    }

    pub fn give_rights(&self, name: String) -> ProjectState {
        self.change_rights(RightsWork::Give { name })
    }

    pub fn take_rights(&self, name: String) -> ProjectState {
        self.change_rights(RightsWork::Take { name })
    }

    fn change_rights(&self, work: RightsWork) -> ProjectState {
        let mut memo = lock(&self.memo);
        let state = self.check(&mut memo);
        let (ProjectRoot::Found { path }, Some(admins)) = (&state.root, &state.admins) else {
            return state;
        };
        // The second press: the step works already.
        if admins.work.is_some() {
            return state;
        }
        // Nothing the page says gets into a command line but a name the step itself has told.
        let is_told = |name: &str| admins.list.iter().flatten().any(|one| one.name == name);
        let refusal = match &work {
            _ if admins.locked.is_some() => Some(StepFailure::plain(FailureKind::Closed)),
            RightsWork::Give { name } | RightsWork::Take { name } if !is_name(name) => {
                Some(StepFailure { kind: FailureKind::Closed, details: Some(BAD_NAME.into()) })
            }
            RightsWork::Give { name } | RightsWork::Take { name } if !is_told(name) => Some(StepFailure::plain(FailureKind::Closed)),
            _ => None,
        };
        if refusal.is_some() {
            return ProjectState { step_failure: refusal, ..state };
        }
        let step_failure = self.rights.begin(work, path.clone(), self.outside.clone()).err();
        ProjectState { step_failure, ..self.check(&mut memo) }
    }
}
