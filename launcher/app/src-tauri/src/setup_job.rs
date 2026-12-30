// The installation and the update at work: looks at the new version, puts the world to sleep when it has to, runs the ready steps of
// setup\ one after another and tells how far they are. On a thread of its own and with a lock of its own: the checks go on meanwhile.
// While a step runs, its own log is not opened: the step opens it anew for every line, and a reader makes it lose that line. All it
// says is on its screen too, and the screen is written to a file of the launcher - that one is read.
// The bot AI model, the game and the voice come last and touch no server: from there on the work goes on in the background, and all but
// another work is open again. When one of these fails, the others are made all the same. Only they can be stopped by the player: what is
// downloaded stays, and nothing goes on by itself after that (step_tree.rs).
// A launcher that is closed leaves the step at work: a step broken off in the middle is worse than one nobody looks at. The next one finds
// it by the record (setup_record.rs, takeover.rs) and goes on; when the step has ended meanwhile, the player decides. Of two launchers
// that are open only one works on a folder (job_lock.rs), and for the other one its steps are those of a stranger.

use std::collections::VecDeque;
use std::fs;
use std::io;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, MutexGuard, PoisonError};
use std::time::{Duration, Instant};

use crate::admin_rights;
use crate::at_work::{size, AtWork};
use crate::hidden_step::{written, FailureKind, StepFailure};
use crate::job_end::{not_come_to, settle};
pub use crate::job_end::{Awake, Fallen, JobEnd, JobResult, Unfit};
use crate::job_lock::{is_taken, JobLock};
use crate::launcher_contract;
use crate::local_db::{self, Mark};
use crate::outside::Outside;
use crate::population::PopulationJob;
use crate::project_client::FolderJob;
use crate::project_git;
use crate::project_version;
use crate::repair_plan;
use crate::server_memory;
use crate::setup_plan::{
    self, a_step_runs, installs_the_model, is_unfinished, only_aside, runs_file, runs_with, servers, stages_of, Closed, JobKind, LlmOffer,
    NewVersion, Order, Run, Servers, StageId, Stranger, STEP_POPULATION,
};
use crate::setup_progress::{Job, Progress};
use crate::setup_record::{self, Record};
use crate::setup_view::{Known, OwnWork, Setup};
use crate::sleep::{Outcome, Saved};
use crate::sleeper::{Place, Sleeper};
use crate::state::build_record::HashMemo;
use crate::state::{check_all, schema, Log, Schema};
use crate::step_lock::{aside_step_runs, step_runs};
use crate::step_tree::Tree;
use crate::step_words::{judge, Said};
use crate::strangers::Strangers;
use crate::takeover::{self, Found};
use crate::update_check::knows_local_database;
use crate::video_card::Choice;
use crate::voice_plan;
use crate::world_part::Kind;

/// Between two looks at a step or at a world that falls asleep.
const LOOK: Duration = Duration::from_millis(if cfg!(test) { 5 } else { 500 });

#[derive(Default)]
struct State {
    work: Option<Progress>,
    /// The project folder of the work that goes on, or of the last one.
    root: PathBuf,
    /// How the last one has ended; None - there was none, or a new one goes on.
    last: Option<JobEnd>,
    /// What the button "log" opens: of the step that runs - its screen.
    log: Option<PathBuf>,
    /// Kept for as long as the work goes on.
    lock: Option<JobLock>,
    /// The record in the folder is of this work.
    recorded: bool,
    /// The player has stopped the downloads of this work.
    stop: Option<Stop>,
    /// Why the last stop did not come out.
    stop_failed: Option<StepFailure>,
    /// The work he has stopped to close the launcher is over.
    closes: bool,
}

#[derive(Debug, Clone, Copy)]
struct Stop {
    /// And the launcher is closed after it.
    close: bool,
}

/// The record of the work that broke off or was stopped and that `State::last` tells of, with its folder: it stays there for the next launcher.
type Told = Option<(PathBuf, Record)>;

/// Only this very record: another launcher may have gone on with the work and written its own.
fn erase(told: &mut Told, _lock: &JobLock) {
    if let Some((root, record)) = told.take() {
        if setup_record::read(&root).as_ref() == Some(&record) {
            setup_record::forget(&root);
        }
    }
}

#[derive(Default)]
pub struct SetupJob {
    /// Held for a moment only.
    state: Mutex<State>,
    /// Taken before `state`, and held while a record is looked at and while a work begins.
    told: Mutex<Told>,
    strangers: Strangers,
    /// The other work with a thread of its own: step 37 in the folder of the player. Never beside a work of `state`.
    pub folder: Arc<FolderJob>,
    /// Step 39 by itself, and how that stage of a work has ended.
    pub population: Arc<PopulationJob>,
}

impl SetupJob {
    fn lock(&self) -> MutexGuard<'_, State> {
        self.state.lock().unwrap_or_else(PoisonError::into_inner)
    }

    fn told(&self) -> MutexGuard<'_, Told> {
        self.told.lock().unwrap_or_else(PoisonError::into_inner)
    }

    /// The work changes the server. Once it does not, it never does again.
    pub fn holds_server(&self) -> bool {
        self.lock().work.as_ref().is_some_and(|progress| !progress.in_background())
    }

    /// A step changes the server, of this launcher or not. The locks of the steps are not even touched while one is known to run: it takes
    /// its lock with one try. The steps of the bot AI model and of the game are none of these (step_lock.rs).
    pub fn changes_server(&self, root: &Path) -> bool {
        self.holds_server() || self.strangers.seen() == Some(Stranger::Server) || step_runs(root)
    }

    /// For every check, before the locks are touched. A step of our own is no stranger: nobody is asked while a work goes on.
    pub fn look_for_strangers(&self, root: &Path, outside: &dyn Outside) {
        if !self.goes() {
            self.strangers.look(root, outside);
        }
    }

    /// A step stood in the way of a press.
    pub fn met_a_stranger(&self) {
        self.strangers.ask_again();
    }

    /// A step of ours works, or is to come.
    pub fn goes(&self) -> bool {
        self.folder.work().is_some() || self.root().is_some()
    }

    /// The project folder of the work that goes on.
    pub fn root(&self) -> Option<PathBuf> {
        let state = self.lock();
        state.work.as_ref().map(|_| state.root.clone())
    }

    /// Before anything else of a check is read, and once for the whole of it: a work may end at any moment.
    pub fn own_work(&self) -> OwnWork {
        let mut state = self.lock();
        let (stopping, stop_failed) = (state.stop.is_some(), state.stop_failed.clone());
        let job = state.work.as_mut().map(|progress| Job { stopping, stop_failed, ..progress.view(Instant::now()) });
        OwnWork { job, folder: self.folder.view() }
    }

    /// How the last work has ended; None also while one goes on. That the bots were not ordered is over with the next order that is.
    pub fn last(&self) -> Option<JobEnd> {
        let mut last = self.lock().last.clone()?;
        last.also.retain(|fallen| fallen.stage != StageId::Population || self.population.is_unsettled());
        Some(last)
    }

    /// The player stops the downloads. The work ends them when it may: a step that ends by itself meanwhile is done, and only those after it
    /// are not begun. `close` - and the launcher is closed then. Err - the server is being changed: such a step is never broken off.
    pub fn stop(&self, close: bool) -> Result<(), StepFailure> {
        let mut state = self.lock();
        match &state.work {
            Some(progress) if progress.in_background() => {
                state.stop = Some(Stop { close: close || state.stop.is_some_and(|stop| stop.close) });
                state.stop_failed = None;
            }
            Some(_) => return Err(StepFailure::plain(FailureKind::Closed)),
            // It has ended a moment ago.
            None => state.closes = close,
        }
        Ok(())
    }

    /// The download he has stopped to close the launcher has gone. Told once.
    pub fn takes_the_close(&self) -> bool {
        std::mem::take(&mut self.lock().closes)
    }

    /// Step 08, 37 or 25 works without this launcher. While a work of ours goes on their locks are not even touched: a step takes its lock with
    /// one try.
    fn aside_elsewhere(&self, root: &Path) -> Option<Stranger> {
        if self.goes() {
            return None;
        }
        let seen = self.strangers.seen().filter(|step| *step != Stranger::Server);
        seen.max(aside_step_runs(root))
    }

    /// The words about a work that broke off are over when nothing of it is left to do. The answer - what is left of it and cannot be seen
    /// in the folder. `at_rest` - no step works.
    fn go_over_the_last(&self, known: &Known, at_rest: bool) -> Vec<StageId> {
        let mut told = self.told();
        let Some((_, record)) = told.as_ref().filter(|(root, _)| *root == known.root) else {
            return Vec::new();
        };
        let Some(last) = self.lock().last.clone() else {
            return Vec::new();
        };
        if at_rest && last.is_done_since(known, record) {
            self.drop_last(&mut told);
            return Vec::new();
        }
        last.left_unseen(known, record)
    }

    /// With the record it was read from.
    fn drop_last(&self, told: &mut Told) {
        self.lock().last = None;
        let lock = told.as_ref().and_then(|(root, _)| JobLock::take(root).ok());
        if let Some(lock) = lock {
            erase(told, &lock);
        }
    }

    /// `busy` - a step that changes the server works in the folder; `choice` - by the video cards of this computer.
    pub fn look(&self, known: &Known, own: &OwnWork, servers: Servers, can_sleep: bool, busy: bool, choice: &Choice) -> Setup {
        let own_folder = own.folder.work.is_some();
        let elsewhere = if own.goes() { None } else { self.aside_elsewhere(&known.root) };
        // While a step works, what is in the folder is not known for sure.
        let left = self.go_over_the_last(known, !busy && !own.goes() && elsewhere.is_none());
        let job = own.job.clone();
        // One that has ended since the beginning of the check: the next one tells of it.
        let last = if job.is_some() { None } else { self.last() };
        let busy = busy || job.is_some();
        let mut install = known.install.clone().with_left(&known.root, &left);
        // Its files may be in place and the test of them has failed: the step is offered again all the same.
        if last.as_ref().is_some_and(JobEnd::failed_at_llm) && installs_the_model(&known.root) {
            install.llm.get_or_insert_with(|| LlmOffer::of(choice));
        }
        Setup {
            job,
            last,
            closed: if own_folder { Some(Closed::OwnFolder) } else { setup_plan::closed(servers, can_sleep, busy, elsewhere, known.fits_launcher) },
            needs_sleep: !busy && can_sleep && servers == Servers::Up,
            install,
            folder: known.folder.clone(),
            unfinished: known.unfinished,
            repair: known.repair.clone(),
        }
    }

    pub fn log(&self) -> Option<PathBuf> {
        self.lock().log.clone()
    }

    /// What Windows does when the launcher dies.
    #[cfg(test)]
    pub fn lose_the_lock(&self) {
        self.lock().lock = None;
    }

    /// The world was started after it: its words are over. Not those of a download the player has stopped, maybe to play meanwhile.
    pub fn forget(&self) {
        let mut told = self.told();
        let is_stopped = |end: &JobEnd| matches!(end.result, JobResult::Stopped { .. });
        if !self.lock().last.as_ref().is_some_and(is_stopped) {
            self.drop_last(&mut told);
        }
    }

    /// Before anything else is done with a folder: a launcher that was closed may have left a step at work here, and one that is open may
    /// be closed at any moment. The locks of the steps are not touched before this is known.
    pub fn take_over(self: &Arc<Self>, root: &Path, outside: &Arc<dyn Outside>, sleeper: &Arc<Sleeper>) {
        let mut told = self.told();
        // Begun while this look waited for its turn.
        if self.root().is_none() {
            let elsewhere = self.look_at_the_record(&mut told, root, outside, sleeper);
            self.strangers.told_by_record(root, elsewhere);
        }
    }

    /// Some - its step works, and not for this launcher: the record is left as it is, and the next look comes back to it.
    fn look_at_the_record(
        self: &Arc<Self>,
        told: &mut Told,
        root: &Path,
        outside: &Arc<dyn Outside>,
        sleeper: &Arc<Sleeper>,
    ) -> Option<Stranger> {
        let record = setup_record::read(root);
        if JobLock::is_held(root) {
            // Before its first step the other launcher has no record, and nobody knows what comes: the server then.
            return Some(record.map_or(Stranger::Server, |record| record.stranger()));
        }
        let is_told = |record: &Record| told.as_ref().is_some_and(|(of, one)| of == root && one == record);
        if record.is_none_or(|record| is_told(&record)) {
            return None;
        }
        // Not given: another launcher was quicker, and the next look will tell of it.
        let lock = JobLock::take(root).ok()?;
        // Whoever had the lock a moment ago may have changed it.
        let record = setup_record::read(root)?;
        let commit = record.commit.clone();
        match takeover::look(root, record, &**outside) {
            Found::Goes { progress, order, step, fallen, stopped, population } => {
                self.population.take_over(population, root, outside);
                let log = Some(step.screen.clone());
                *told = None;
                *self.lock() = State {
                    work: Some(*progress),
                    root: root.to_path_buf(),
                    log,
                    lock: Some(lock),
                    recorded: true,
                    stop: stopped.then_some(Stop { close: false }),
                    ..State::default()
                };
                // Without a thread the next look tries once more.
                let _ = self.spawn(root, order, Some(UnderWay { step, commit, fallen }), outside.clone(), sleeper.clone());
            }
            Found::Over { end, log, record, population } => {
                self.population.take_over(population, root, outside);
                *told = end.is_kept().then(|| (root.to_path_buf(), record));
                if told.is_none() {
                    setup_record::forget(root);
                }
                *self.lock() = State { root: root.to_path_buf(), last: Some(end), log, ..State::default() };
            }
            Found::Elsewhere(step) => return Some(step),
            Found::Unknown => {}
        }
        None
    }

    /// Err - another launcher works here, or Windows gave no lock or no thread. One at a time: with one at work nothing is begun.
    pub fn begin(
        self: &Arc<Self>,
        root: &Path,
        order: Order,
        outside: Arc<dyn Outside>,
        sleeper: Arc<Sleeper>,
    ) -> Result<(), StepFailure> {
        let mut told = self.told();
        if self.root().is_some() {
            return Ok(());
        }
        let lock = JobLock::take_patiently(root)
            .map_err(|error| if is_taken(&error) { StepFailure::plain(FailureKind::Busy) } else { not_started(error) })?;
        if told.as_ref().is_some_and(|(of, _)| of == root) {
            erase(&mut told, &lock);
        }
        *told = None;
        if order.population.is_some() {
            self.population.tell(None);
        }
        let work = Progress::new(order.kind, &order.stages(), Instant::now());
        *self.lock() = State { work: Some(work), root: root.to_path_buf(), lock: Some(lock), ..State::default() };
        self.spawn(root, order, None, outside, sleeper).map_err(not_started)
    }

    /// `under_way` - the first step of the order works already.
    fn spawn(
        self: &Arc<Self>,
        root: &Path,
        order: Order,
        under_way: Option<UnderWay>,
        outside: Arc<dyn Outside>,
        sleeper: Arc<Sleeper>,
    ) -> io::Result<()> {
        let worker = Worker { job: self.clone(), root: root.to_path_buf(), order, outside, sleeper };
        let started = std::thread::Builder::new().name("setup".into()).spawn(move || worker.run(under_way));
        if started.is_err() {
            *self.lock() = State { root: root.to_path_buf(), ..State::default() };
        }
        started.map(drop)
    }
}

fn not_started(error: io::Error) -> StepFailure {
    StepFailure { kind: FailureKind::NotStarted, details: Some(error.to_string()) }
}

/// For a work that goes on: Err - a step works in this folder, or Windows does not tell. Steps 38 and 39 are not asked about: a download
/// that has been begun is not broken off for their seconds.
pub fn no_other_step(root: &Path, outside: &dyn Outside) -> Result<(), StepFailure> {
    nobody_at_work(root, outside, &[])
}

/// The same before any work is begun: steps 38 and 39 stand in its way too, for the seconds they last.
pub fn no_step_at_all(root: &Path, outside: &dyn Outside) -> Result<(), StepFailure> {
    nobody_at_work(root, outside, &[admin_rights::STEP, STEP_POPULATION.file])
}

fn nobody_at_work(root: &Path, outside: &dyn Outside, more: &[&str]) -> Result<(), StepFailure> {
    let lines = outside.powershells();
    let lines = lines.map_err(|error| StepFailure { kind: FailureKind::Closed, details: Some(error.to_string()) })?;
    if a_step_runs(&lines, root).is_some() || more.iter().any(|file| runs_file(&lines, root, file)) {
        return Err(StepFailure::plain(FailureKind::Busy));
    }
    Ok(())
}

/// The work of a launcher that was closed, at the step that works.
struct UnderWay {
    step: AtWork,
    /// Of the folder before the work.
    commit: Option<String>,
    /// What had failed beside the server before the step.
    fallen: Vec<Fallen>,
}

/// Why a step was not followed to its good end.
enum Halt {
    Failed(StepFailure),
    /// By the player.
    Stopped,
}

/// The thread of one work.
struct Worker {
    job: Arc<SetupJob>,
    root: PathBuf,
    order: Order,
    outside: Arc<dyn Outside>,
    sleeper: Arc<Sleeper>,
}

impl Worker {
    fn run(self, under_way: Option<UnderWay>) {
        // Whatever happens here, the page must not be left with a work that never ends.
        let result = catch_unwind(AssertUnwindSafe(|| self.go(under_way)));
        let (result, also) = result.unwrap_or_else(|_| (self.failed(StepFailure::plain(FailureKind::Failed)), Vec::new()));
        let is_busy = |failure: &StepFailure| failure.kind == FailureKind::Busy;
        let met = matches!(&result, JobResult::Failed { failure, .. } if is_busy(failure));
        if met || also.iter().any(|fallen| is_busy(&fallen.failure)) {
            self.job.met_a_stranger();
        }
        let is_stopped = matches!(result, JobResult::Stopped { .. });
        let failed = matches!(result, JobResult::Failed { .. });
        let mut told = self.job.told();
        let mut state = self.job.lock();
        // One this work has not written is of a launcher that died a moment ago, and its step may work.
        if state.recorded && is_stopped {
            // The next launcher tells the same of it, and goes on with nothing by itself.
            *told = setup_record::read(&self.root).map(|record| (self.root.clone(), record));
        } else if state.recorded {
            setup_record::forget(&self.root);
        }
        // A failure is to be seen first.
        state.closes = state.stop.take().is_some_and(|stop| stop.close) && !failed;
        state.stop_failed = None;
        let now = Instant::now();
        state.last = state.work.take().map(|progress| {
            let stages = progress.stages(now);
            let population = not_come_to(&stages, self.order.population);
            JobEnd { kind: self.order.kind, result, also, stages, seconds: progress.seconds(now), population }
        });
        state.lock = None;
    }

    fn progress<T>(&self, deed: impl FnOnce(&mut Progress, Instant) -> T) -> Option<T> {
        self.job.lock().work.as_mut().map(|progress| deed(progress, Instant::now()))
    }

    fn failed(&self, failure: StepFailure) -> JobResult {
        let stage = self.progress(|progress, now| {
            progress.fail(now);
            progress.stage_id()
        });
        let first = || self.order.stages()[0];
        JobResult::Failed { stage: stage.flatten().unwrap_or_else(first), failure }
    }

    /// What comes before the first step; Some - it will not be.
    fn prepare(&self) -> Option<JobResult> {
        // Before the world falls asleep: an update that will not be is no reason to stop the game.
        if let Some(version) = &self.order.look {
            self.progress(|progress, now| progress.begin(&[StageId::Look], now));
            if let Some(why) = self.unfit(version) {
                self.progress(|progress, now| progress.fail(now));
                return Some(JobResult::NotFit { why });
            }
            self.progress(|progress, now| progress.end(now));
        }
        if self.order.asleep {
            self.progress(|progress, now| progress.begin(&[StageId::Asleep], now));
            if let Some(why) = self.put_to_sleep() {
                self.progress(|progress, now| progress.fail(now));
                return Some(JobResult::NotAsleep { why });
            }
            self.progress(|progress, now| progress.end(now));
        }
        None
    }

    /// The launcher first: whatever else a version that asks for a newer one lacks, it may only look so from here.
    fn unfit(&self, NewVersion { branch, own_database, other_channel }: &NewVersion) -> Option<Unfit> {
        if launcher_contract::fits_branch(&*self.outside, branch) == Some(false) {
            return Some(Unfit::OldLauncher);
        }
        if *other_channel {
            match project_version::takes_back(&self.root, branch, &*self.outside) {
                Some(false) => {}
                Some(true) => return Some(Unfit::Older),
                None => return Some(Unfit::Unknown),
            }
        }
        if !own_database {
            return None;
        }
        match knows_local_database(&self.root, branch, &*self.outside) {
            Some(true) => None,
            Some(false) => Some(Unfit::NoLocalDb),
            None => Some(Unfit::Unknown),
        }
    }

    fn go(&self, under_way: Option<UnderWay>) -> (JobResult, Vec<Fallen>) {
        let version = || project_git::look(&self.root).sha().map(str::to_string);
        let (mut at_work, before, mut fallen) = match under_way {
            Some(UnderWay { step, commit, fallen }) => (Some(step), commit, fallen),
            None => {
                if let Some(result) = self.prepare() {
                    return (result, Vec::new());
                }
                (None, version(), Vec::new())
            }
        };
        let mut runs = VecDeque::from(self.order.runs.clone());
        while let Some(run) = runs.pop_front() {
            // Whatever the server needed is done and has ended well: a failure of it does not come this far.
            if only_aside([&run].into_iter().chain(&runs)) {
                self.progress(|progress, _| progress.go_to_background());
            }
            if at_work.is_none() && self.is_stopped() {
                setup_record::mark(&self.root, true);
                return settle(JobResult::Stopped { stage: run.stages[0] }, fallen);
            }
            // The one found by its record is in the progress already.
            let step = at_work.take().map_or_else(|| self.begin(&run, before.as_deref()), Ok);
            match step.map_err(Halt::Failed).and_then(|step| self.follow(&run, step)) {
                Ok(()) => {}
                Err(Halt::Stopped) => {
                    self.progress(|progress, _| progress.break_off());
                    return settle(JobResult::Stopped { stage: run.stages[0] }, fallen);
                }
                Err(Halt::Failed(failure)) => match self.failed(failure) {
                    // The world is whole without it, and it can be ordered at any time.
                    JobResult::Failed { stage: stage @ StageId::Population, failure } => {
                        self.job.population.tell(Some(failure.clone()));
                        fallen.push(Fallen { stage, failure });
                        continue;
                    }
                    // The next one of these does not need this one.
                    JobResult::Failed { stage, failure } if stage.is_aside() && !runs.is_empty() => {
                        fallen.push(Fallen { stage, failure });
                        continue;
                    }
                    result => return settle(result, fallen),
                },
            }
            self.progress(|progress, now| progress.end(now));
            if run.stages.iter().any(|stage| matches!(stage, StageId::Schema | StageId::Bots)) {
                self.give_memory();
            }
            // Step 01 may have set the server aside: what was planned after it is not all that is missing now.
            let (true, Some(next)) = (self.changes_the_plan(&run), runs.front()) else {
                continue;
            };
            match self.rest_after_core(&stages_of(&runs)) {
                Ok(stages) => {
                    self.progress(|progress, _| progress.replan(&stages));
                    runs = runs_with(&stages, self.order.population).into();
                }
                Err(failure) => {
                    self.progress(|progress, now| progress.begin(&next.stages, now));
                    return (self.failed(failure), Vec::new());
                }
            }
        }
        settle(JobResult::Done { changed: self.order.kind == JobKind::Install || version() != before }, fallen)
    }

    /// A new server gets more memory than it comes with where the computer has it. After either of the two stages: the launcher may have
    /// been closed between them. The server works without it, and "Settings" can change it at any time: a failure stops nothing.
    fn give_memory(&self) {
        let total = self.outside.memory().map(|memory| memory.total);
        if let Some(change) = server_memory::for_a_new_server(&self.root, total) {
            drop(self.outside.run_step(&self.root, &change.step()));
        }
    }

    /// A rebuild makes only what it was asked for, unless step 01 has taken the server away.
    fn changes_the_plan(&self, run: &Run) -> bool {
        let is_core = run.stages.iter().any(|stage| matches!(stage, StageId::Core | StageId::CoreFresh));
        is_core && (self.order.kind != JobKind::Rebuild || schema(&self.root, Log::AtRest) == Schema::NoServer)
    }

    /// By the folder as it is now.
    fn rest_after_core(&self, planned: &[StageId]) -> Result<Vec<StageId>, StepFailure> {
        // The logs of the steps are read here: somebody may have started one meanwhile.
        no_other_step(&self.root, &*self.outside)?;
        let components = check_all(&self.outside.places(&self.root), &mut HashMemo::default(), Log::AtRest);
        setup_plan::rest_after_core(&self.root, &components, Log::AtRest, planned).map_err(StepFailure::plain)
    }

    /// None - the world sleeps, and its saving is confirmed. The player may cancel the countdown or answer the question about a server
    /// that does not end meanwhile: that is seen here.
    fn put_to_sleep(&self) -> Option<Awake> {
        let place = Place { root: &self.root, outside: &*self.outside };
        self.sleeper.begin(place, Kind::Stop, false);
        loop {
            let (view, _) = self.sleeper.look(place, &self.outside.observe());
            if !view.busy {
                return awake(view.outcome.as_ref());
            }
            std::thread::sleep(LOOK);
        }
    }

    /// The last look right before a step.
    fn may_begin(&self, run: &Run) -> Result<(), StepFailure> {
        let file = run.step.file;
        // Asked by the rule of the offer: the project may have become an older one since.
        let is_old = run.stages.iter().any(|stage| match stage {
            StageId::Voice => !voice_plan::has_step(&self.root),
            stage => stage.is_llm() && !installs_the_model(&self.root),
        });
        let is_aside = only_aside([run]);
        if !self.root.join(file).is_file() || is_old {
            return Err(StepFailure { kind: FailureKind::NoStep, details: Some(file.to_string()) });
        }
        // An installation taken over from another launcher comes here without a press.
        let makes_server = !is_aside && !run.stages.contains(&StageId::Replace);
        let unfinished = is_unfinished(&self.root);
        // Another world is on its way: only its own work goes on, or an update that first puts the files of the project right.
        let is_own = is_aside || self.order.kind.moves_the_world() || (unfinished && !makes_server);
        if (makes_server && unfinished) || (!is_own && repair_plan::pending(&self.root).is_some()) {
            return Err(StepFailure::plain(FailureKind::Closed));
        }
        // Steps 01 and 06 have no locks: two at once would write over each other.
        no_other_step(&self.root, &*self.outside)?;
        let rests = || servers(&self.outside.observe()) == Servers::Down;
        // Without a whole database of the folder step 02 asks for the password of another one, and there is nobody to answer.
        let has_database = || local_db::mark(&self.root) == Some(Mark::Ready);
        if (run.step.needs_rest && !rests()) || (run.stages.contains(&StageId::Schema) && !has_database()) {
            return Err(StepFailure::plain(FailureKind::Closed));
        }
        Ok(())
    }

    /// `commit` - of the folder before the work.
    fn begin(&self, run: &Run, commit: Option<&str>) -> Result<AtWork, StepFailure> {
        self.progress(|progress, now| progress.begin(&run.stages, now));
        self.may_begin(run)?;
        let (screen, log) = (self.root.join(run.step.screen), self.root.join(run.step.log));
        if let Some(folder) = screen.parent() {
            fs::create_dir_all(folder).map_err(not_started)?;
        }
        let before = written(&log);
        let going = self.outside.start_step(&self.root, run, &screen).map_err(not_started)?;
        // At once: the launcher may be closed at any moment, and without the record the next one knows nothing of the step.
        let record = going.identity().and_then(|process| {
            self.progress(|progress, _| Record::of(progress, run, process, before, commit.map(str::to_string), self.order.population))
        });
        setup_record::keep(&self.root, record.as_ref());
        let mut state = self.job.lock();
        state.recorded = true;
        state.log = Some(screen);
        drop(state);
        Ok(AtWork::new(&self.root, run, going, before))
    }

    fn is_stopped(&self) -> bool {
        self.job.lock().stop.is_some()
    }

    /// The player has stopped the step, and it may be ended right now.
    fn may_stop(&self) -> bool {
        let state = self.job.lock();
        let phase = state.stop.and_then(|_| state.work.as_ref()?.stoppable());
        drop(state);
        phase.is_some_and(|phase| !voice_plan::unpacks(&self.root, phase))
    }

    /// Ends the step with all that has come of it. true - it has gone; false - Windows could not, and the step goes on.
    fn stop(&self, step: &mut AtWork) -> Result<bool, StepFailure> {
        // Before the blow: whatever becomes of this launcher, the next one does not go on by itself.
        setup_record::mark(&self.root, true);
        let mut tree = step.going.identity().map(Tree::of);
        let why = loop {
            let ended = match &mut tree {
                Some(tree) => self.outside.end_tree(tree),
                None => Err(io::Error::other("the process of the step is not known")),
            };
            match ended {
                Ok(true) => return Ok(true),
                ended if tree.as_ref().is_none_or(Tree::is_late) => {
                    break StepFailure { kind: FailureKind::TimedOut, details: ended.err().map(|error| error.to_string()) };
                }
                _ => std::thread::sleep(LOOK),
            }
        };
        // The step itself has gone, and something of it stays: there is nothing to go on with.
        if !matches!(step.going.code(), Ok(None)) {
            // The launcher stays open to tell of it.
            self.job.lock().stop = Some(Stop { close: false });
            return Err(why);
        }
        setup_record::mark(&self.root, false);
        let mut state = self.job.lock();
        state.stop = None;
        state.stop_failed = Some(why);
        Ok(false)
    }

    /// Until the step ends.
    fn follow(&self, run: &Run, mut step: AtWork) -> Result<(), Halt> {
        let code = loop {
            // Asked before the reading: after its end the step says nothing more.
            let code = step.going.code();
            self.look(&step.hear());
            match code {
                Ok(None) if self.may_stop() => {
                    if self.stop(&mut step).map_err(Halt::Failed)? {
                        // It may have come to its end right before the blow: then it is done, and those after it are not begun.
                        let said = Said::by(run.step, step.before, &step.log, &step.screen);
                        return if matches!(said, Said::Finished) { Ok(()) } else { Err(Halt::Stopped) };
                    }
                }
                Ok(None) => std::thread::sleep(LOOK),
                Ok(Some(code)) => break code,
                Err(error) => return Err(Halt::Failed(StepFailure { kind: FailureKind::Failed, details: Some(error.to_string()) })),
            }
        };
        // The step is over: its log may be read.
        if written(&step.log).is_some() {
            self.job.lock().log = Some(step.log.clone());
        }
        judge(run.step, code, step.before, &step.log, &step.screen).map_or(Ok(()), |failure| Err(Halt::Failed(failure)))
    }

    /// `said` - what is new on the screen; and the size of what is being downloaded.
    fn look(&self, said: &[u8]) {
        let grows = self.progress(|progress, now| {
            progress.hear(said, now);
            progress.grows()
        });
        if let Some(file) = grows.flatten() {
            let size = size(&self.root, file);
            self.progress(|progress, _| progress.weigh(size));
        }
    }
}

fn awake(outcome: Option<&Outcome>) -> Option<Awake> {
    match outcome {
        Some(Outcome::Asleep { saved: Saved::Forced, .. }) => Some(Awake::Forced),
        Some(Outcome::Asleep { saved: Saved::Unknown, .. }) => Some(Awake::Unknown),
        Some(Outcome::Asleep { left, unread, .. }) if !left.is_empty() || !unread.is_empty() => Some(Awake::Left),
        Some(Outcome::Asleep { .. }) => None,
        Some(Outcome::Cancelled) => Some(Awake::Cancelled),
        _ => Some(Awake::Refused),
    }
}
