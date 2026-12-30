// The answer of the commands of the page. A check, a start or a step of the setup (all but the report) runs alone: a second call
// waits for the first one. So two clicks start one world - the second sees the first - and the world never starts while its
// settings change or its database stops.

use std::collections::BTreeMap;
use std::ffi::OsStr;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, MutexGuard, OnceLock, PoisonError, TryLockError};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use serde::Serialize;

use crate::admin_rights::{self, AdminView, RightsJob};
use crate::author_settings::ApiMemo;
use crate::client_entry::EntryQuestion;
use crate::client_plan::{self, ClientView, Meanwhile};
use crate::folder_processes::{self, Own};
use crate::hidden_start::{HiddenStart, StartTrouble};
use crate::hidden_step::{self, FailureKind, Step, StepFailure};
use crate::launch;
use crate::launcher_release::LauncherAnswer;
use crate::llm_slots::{self, LlmSlots, LogMemo};
use crate::llm_switch::{self, LlmSwitch, Lock};
use crate::local_db;
use crate::memory::{self, Limit, MemoryQuestion, Parts, WorldMemory};
use crate::outside::Outside;
use crate::pages::{self, Page, Pages, PagesState};
use crate::population::{self, PopulationView};
use crate::project_git;
use crate::project_models::{AfterWorld, ModelsLeft};
use crate::project_version;
use crate::repair_plan;
use crate::report::{self, Report, ReportState};
use crate::root::{find_root, ProjectRoot};
use crate::running::{self, Activity, Answers, ModelService, Observed, Running, CHAT_MODEL_PORT, MEMORY_MODEL_PORT};
use crate::server_memory::{self, Change, ErrorMemo, ServerMemory, VARIANTS};
use crate::server_rates::{self, ServerRates};
use crate::setup_job::SetupJob;
use crate::setup_plan::{self, Closed, Servers, StageId};
use crate::setup_view::{Known, Setup};
use crate::sleep_view::{RestartClosed, SleepView};
use crate::sleeper::{Place, Sleeper};
use crate::state::build_record::HashMemo;
use crate::state::{self, memory_model_bytes, Component, Log, Places};
use crate::update_check::{self, UpdateAnswer};
use crate::verdict::{judge, Action, Facts, Verdict};
use crate::video_card::{self, Choice};
use crate::voice_helper::VoiceStart;
use crate::voice_plan::{self, VoiceView};
use crate::wake::Wake;
use crate::world_part::Kind;

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ProjectState {
    /// The version of the launcher.
    pub version: String,
    /// The first line of the file VERSION of the project.
    pub project_version: Option<String>,
    /// Unix time in milliseconds.
    pub checked_at: u64,
    pub root: ProjectRoot,
    /// What the Home page says.
    pub verdict: Verdict,
    /// Empty when the project folder is not found.
    pub components: Vec<Component>,
    pub running: Running,
    /// Whether the memory is enough for the world; only while the world can be woken. None - not known.
    pub memory: Option<WorldMemory>,
    /// How the world is put to sleep or restarted, and whether it can be; None without a project folder.
    pub sleep: Option<SleepView>,
    /// The language models that work without a world; None - there are none, or the button that stops them is closed now.
    pub models_left: Option<ModelsLeft>,
    /// The four below are None without a project folder.
    pub server_memory: Option<ServerMemory>,
    pub server_rates: Option<ServerRates>,
    pub pages: Option<Pages>,
    pub report: Option<Report>,
    /// The slots of the bot AI model; None without a project folder or without the model.
    pub llm_slots: Option<LlmSlots>,
    /// Whether the bot AI models start with the world; None without a project folder.
    pub llm: Option<LlmSwitch>,
    /// Only in the answer of wake_world: nothing was started, the player is asked first.
    pub memory_question: Option<MemoryQuestion>,
    /// Only in the answer of a command that ran a step of the setup: the step did not go well.
    /// So is an installation or an update that was not begun.
    pub step_failure: Option<StepFailure>,
    /// What stopped the last start without windows; until the next start or until the world works.
    pub start_trouble: Option<StartTrouble>,
    /// The installation and the update; None without a project folder.
    pub setup: Option<Setup>,
    /// The game and the way into it; None without a project folder.
    pub client: Option<ClientView>,
    /// The voice of the bots and its helper; None without a project folder.
    pub voice: Option<VoiceView>,
    /// Who may make bots in the world; None without a project folder or without a world.
    pub admins: Option<AdminView>,
    /// The bots of the world by the order of the player; None without a project folder.
    pub population: Option<PopulationView>,
}

/// The page looks once a second while the world falls asleep; without a look for longer than this the launcher looks itself.
const NEGLECTED: Duration = Duration::from_millis(1500);

/// What the checks remember between them.
#[derive(Default)]
pub(crate) struct Memo {
    hashes: HashMemo,
    errors: ErrorMemo,
    model_log: LogMemo,
    database: local_db::Alone,
    /// The last look at the files the steps write: while a step runs they are not opened (setup_job.rs).
    known: Option<Known>,
}

pub struct Inspector {
    version: String,
    given_root: Option<PathBuf>,
    start: PathBuf,
    pub(crate) outside: Arc<dyn Outside>,
    /// The build of the bot AI model for this computer: the video cards are asked about once in the life of the launcher.
    video: OnceLock<Choice>,
    /// Held for a whole check, start or change of the server memory.
    pub(crate) memo: Mutex<Memo>,
    /// Held only while the servers are looked at: the window asks too, and it cannot wait for a check or for a start.
    pub(crate) wake: Arc<Mutex<Wake>>,
    /// The start of the world without windows, on a thread of its own.
    pub(crate) hidden: Arc<HiddenStart>,
    /// Held while a report is made: minutes, so it is apart from the rest.
    report: Mutex<()>,
    /// Held while the settings of the bots are read or written: never inside a check, so a start never waits for the web server.
    pub(crate) api: Mutex<ApiMemo>,
    /// Held while an action of the world is under way: a test of the cloud takes up to two minutes, so it is apart from `api`.
    pub(crate) action: Mutex<()>,
    /// Puts the world to sleep and restarts it. It has locks of its own, and the thread of the window only asks whether it is busy.
    pub(crate) sleeper: Arc<Sleeper>,
    /// The end of the world nobody has ordered here, and the models that are left after it (project_models.rs).
    pub(crate) after_world: Mutex<AfterWorld>,
    /// The installation and the update: on a thread and with a lock of their own.
    pub(crate) setup: Arc<SetupJob>,
    /// Whether the player lets the game in: on a thread and with a lock of its own.
    pub(crate) entry: Arc<EntryQuestion>,
    /// Whether the voice helper comes up after a press, and step 38: each on a thread and with a lock of its own.
    pub(crate) voice: Arc<VoiceStart>,
    pub(crate) rights: Arc<RightsJob>,
    /// Held while the player looks for the folder of his game.
    pub(crate) picking: Mutex<()>,
    /// About a new version of the project.
    update: LastAnswer<UpdateAnswer>,
    channels: LastAnswer<UpdateAnswer>,
    /// And of the launcher itself (launcher_release.rs).
    pub(crate) launcher: LastAnswer<LauncherAnswer>,
}

/// Held while GitHub is asked; when it answered last, and what.
type LastAnswer<T> = Mutex<Option<(Instant, T)>>;

/// A second question at the same time is not sent: it gets the answer of the first one.
pub(crate) fn one_question<T: Clone>(last: &LastAnswer<T>, ask: impl FnOnce() -> T) -> T {
    let asked = Instant::now();
    let mut last = lock(last);
    if let Some((_, answer)) = last.as_ref().filter(|(at, _)| *at > asked) {
        return answer.clone();
    }
    let answer = ask();
    *last = Some((Instant::now(), answer.clone()));
    answer
}

/// What both locks keep stays usable after a panic: it is changed in one go.
pub(crate) fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}

impl Inspector {
    /// `start` - the folder of the exe: the project is looked for from it upwards unless a root is given.
    pub fn new(version: &str, given_root: Option<PathBuf>, start: PathBuf, outside: impl Outside + 'static) -> Self {
        Self {
            version: version.to_string(),
            given_root,
            start,
            outside: Arc::new(outside),
            video: OnceLock::new(),
            memo: Mutex::default(),
            wake: Arc::default(),
            hidden: Arc::default(),
            report: Mutex::default(),
            api: Mutex::default(),
            action: Mutex::default(),
            sleeper: Arc::default(),
            after_world: Mutex::default(),
            setup: Arc::default(),
            entry: Arc::default(),
            voice: Arc::default(),
            rights: Arc::default(),
            picking: Mutex::default(),
            update: Mutex::default(),
            channels: Mutex::default(),
            launcher: Mutex::default(),
        }
    }

    /// While a step replaces the files of the folder, the mark it is known by may be missing for a moment. The folder is asked at once for
    /// the work of another launcher: whatever comes next depends on it.
    pub(crate) fn root(&self) -> ProjectRoot {
        if let Some(path) = self.setup.root() {
            return ProjectRoot::Found { path };
        }
        let root = find_root(self.given_root.as_deref(), &self.start);
        if let ProjectRoot::Found { path } = &root {
            self.setup.take_over(path, &self.outside, &self.sleeper);
        }
        root
    }

    /// The folder alone, without the look for the work of another launcher: for those who ask every second.
    pub(crate) fn folder(&self) -> Option<PathBuf> {
        self.setup.root().or_else(|| match find_root(self.given_root.as_deref(), &self.start) {
            ProjectRoot::Found { path } => Some(path),
            ProjectRoot::NotFound { .. } => None,
        })
    }

    /// What of this folder runs; None - there is no folder, or Windows gave no list.
    pub fn own_processes(&self) -> Option<Own> {
        let root = self.folder()?;
        self.outside.folder_processes().ok().map(|list| folder_processes::sort(&root, &list))
    }

    /// The launcher closes: the parts of the world that are still to be started are started first. Whether it was in time.
    pub fn finish_the_start(&self, limit: Duration) -> bool {
        self.hidden.wait(limit)
    }

    fn updating(&self, root: &Path) -> bool {
        self.setup.changes_server(root)
    }

    fn choice(&self) -> &Choice {
        self.video.get_or_init(|| video_card::choose(self.outside.video_cards().as_deref()))
    }

    pub fn inspect(&self) -> ProjectState {
        self.check(&mut lock(&self.memo))
    }

    /// Starts the world if the fresh check allows it. Otherwise nothing is started, and the answer says why.
    /// `anyway` - the player knows that the memory may be not enough. It answers this one question and opens nothing else.
    /// `show_windows` - by the start file of the folder, with its windows; otherwise its parts are started without any.
    pub fn wake_world(&self, anyway: bool, show_windows: bool) -> Result<ProjectState, String> {
        let mut memo = lock(&self.memo);
        let mut state = self.check(&mut memo);
        let (ProjectRoot::Found { path }, Some(Action::Wake)) = (&state.root, state.verdict.action) else {
            return Ok(state);
        };
        if let Some(memory) = state.memory.filter(|memory| memory.short && !anyway) {
            let programs = memory::heaviest(&self.outside.programs(), std::process::id());
            state.memory_question = Some(MemoryQuestion { memory, programs });
            return Ok(state);
        }
        // The check may have waited half a second for a silent model: one more look right before the start.
        let Some(before) = self.take_the_start(path) else {
            return Ok(self.check(&mut memo));
        };
        self.hidden.forget_trouble();
        let started = if show_windows {
            self.outside.wake(path)
        } else {
            self.hidden.begin(path, self.outside.clone(), self.wake.clone())
        };
        match &started {
            Err(_) => *lock(&self.wake) = before,
            // The minute for the server counts from here: the question may have taken long.
            Ok(()) if show_windows => *lock(&self.wake) = Wake::Asked(Instant::now()),
            // The thread of the start tells how it went, and it may have done so already.
            Ok(()) => {}
        }
        started.map_err(|error| error.to_string())?;
        self.sleeper.forget();
        self.setup.forget();
        // "Waking" already, by what was remembered.
        Ok(self.check(&mut memo))
    }

    /// Nothing of the server runs this very moment, and no step of the setup changes it.
    fn server_rests(&self, root: &Path) -> bool {
        let (game, login) = running::servers(&self.outside.observe());
        game.activity == Activity::Stopped && login.activity == Activity::Stopped && !self.updating(root)
    }

    /// Remembers the start if nothing stands in its way this very moment, and tells what was remembered before. Before the start
    /// itself: Windows may ask the player something first, and the window may be closed meanwhile.
    fn take_the_start(&self, root: &Path) -> Option<Wake> {
        let mut wake = lock(&self.wake);
        let is_whole = repair_plan::pending(root).is_none();
        let database_is_free = || !local_db::busy(root) && !self.rights.holds_the_database(root);
        let free = is_whole && !self.hidden.goes() && !self.sleeper.busy() && self.server_rests(root) && database_is_free();
        free.then(|| std::mem::replace(&mut *wake, Wake::Asked(Instant::now())))
    }

    /// Opens the game if the fresh check allows it.
    pub fn play(&self) -> Result<ProjectState, String> {
        let mut memo = lock(&self.memo);
        let state = self.check(&mut memo);
        if let (ProjectRoot::Found { path }, Some(Action::Play)) = (&state.root, state.verdict.action) {
            self.outside.play(path).map_err(|error| error.to_string())?;
        }
        Ok(state)
    }

    /// `variant` - its number in VARIANTS: nothing else of the page gets into the step.
    pub fn set_server_memory(&self, variant: usize) -> Result<ProjectState, String> {
        let gb = VARIANTS.get(variant).ok_or_else(|| format!("no variant {variant} of the server memory"))?;
        self.change_server_memory(Change::Set(*gb))
    }

    pub fn undo_server_memory(&self) -> Result<ProjectState, String> {
        self.change_server_memory(Change::Undo)
    }

    /// Runs the step if the fresh check allows it; the answer is what the file says after it, not what was asked for.
    fn change_server_memory(&self, change: Change) -> Result<ProjectState, String> {
        let mut memo = lock(&self.memo);
        let mut state = self.check(&mut memo);
        let ProjectRoot::Found { path } = &state.root else {
            return Ok(state);
        };
        let allowed = state.server_memory.as_ref().is_some_and(|memory| memory.allows(change));
        // The same last look as before a start.
        if !allowed || !self.server_rests(path) {
            state = self.check(&mut memo);
            state.step_failure = Some(StepFailure::plain(FailureKind::Closed));
            return Ok(state);
        }
        Ok(self.after_step(&mut memo, path, &change.step(), server_memory::LOG, change.finished()))
    }

    /// Runs a step that writes a log and checks again: the answer is what the files say after it, not what was asked for.
    fn after_step(&self, memo: &mut Memo, path: &Path, step: &Step, log: &str, finished: &str) -> ProjectState {
        let step_failure = self.run_step(path, step, log, finished);
        ProjectState { step_failure, ..self.check(memo) }
    }

    /// Waits for the end of the step; None - it went well.
    pub(crate) fn run_step(&self, path: &Path, step: &Step, log: &str, finished: &str) -> Option<StepFailure> {
        let log = path.join(log);
        let before = hidden_step::written(&log);
        hidden_step::failure(self.outside.run_step(path, step), &log, before, finished)
    }

    /// `values` - the numbers for the file by their keys: server_rates::Change::of lets only plain numbers into the step.
    pub fn set_server_rates(&self, values: &BTreeMap<String, String>) -> Result<ProjectState, String> {
        self.change_server_rates(&server_rates::Change::of(values)?)
    }

    pub fn undo_server_rates(&self) -> Result<ProjectState, String> {
        self.change_server_rates(&server_rates::Change::Undo)
    }

    /// Runs step 33 if the fresh check allows it. The world may live: the server reads the file only at its start.
    fn change_server_rates(&self, change: &server_rates::Change) -> Result<ProjectState, String> {
        let mut memo = lock(&self.memo);
        let mut state = self.check(&mut memo);
        let ProjectRoot::Found { path } = &state.root else {
            return Ok(state);
        };
        if !state.server_rates.as_ref().is_some_and(|rates| rates.allows(change)) {
            state.step_failure = Some(StepFailure::plain(FailureKind::Closed));
            return Ok(state);
        }
        Ok(self.after_step(&mut memo, path, &change.step(), server_rates::LOG, server_rates::FINISHED))
    }

    /// Runs step 30 if the fresh check allows it. `slots` - only one of llm_slots::VARIANTS gets into the step; the answer is what
    /// the file says after it, not what was asked for. The world may live: the model reads the file only at its start.
    pub fn set_llm_slots(&self, slots: u32) -> Result<ProjectState, String> {
        let change = llm_slots::Change::of(slots).ok_or_else(|| format!("no variant {slots} of the slots"))?;
        let mut memo = lock(&self.memo);
        let mut state = self.check(&mut memo);
        let ProjectRoot::Found { path } = &state.root else {
            return Ok(state);
        };
        if !state.llm_slots.as_ref().is_some_and(|slots| slots.locked.is_none()) {
            state.step_failure = Some(StepFailure::plain(FailureKind::Closed));
            return Ok(state);
        }
        Ok(self.after_step(&mut memo, path, &change.step(), llm_slots::LOG, llm_slots::FINISHED))
    }

    /// Runs step 34 if the fresh check allows it: whether the bot AI models start with the world from its next start on. The world may
    /// live, and a model at work goes on.
    pub fn use_llm(&self, on: bool) -> ProjectState {
        let change = llm_switch::Change::of(on);
        let mut memo = lock(&self.memo);
        let mut state = self.check(&mut memo);
        let ProjectRoot::Found { path } = &state.root else {
            return state;
        };
        if !state.llm.as_ref().is_some_and(|switch| switch.locked.is_none()) {
            state.step_failure = Some(StepFailure::plain(FailureKind::Closed));
            return state;
        }
        self.after_step(&mut memo, path, &change.step(), llm_switch::LOG, change.finished())
    }

    /// Stops the database of this folder if the fresh check says that it stayed at work without the world.
    pub fn stop_database(&self) -> Result<ProjectState, String> {
        let mut memo = lock(&self.memo);
        let mut state = self.check(&mut memo);
        let ProjectRoot::Found { path } = &state.root else {
            return Ok(state);
        };
        let stuck = state.running.database.local.as_ref().is_some_and(|local| local.stuck);
        let look = || {
            let (seen, wake) = self.look_at_servers();
            local_db::look(path, &seen, wake.under_way(), self.updating(path))
        };
        // The same last look as before a start: the world may have been woken by hand meanwhile.
        let Some(pid) = look().and_then(|look| look.alone).filter(|_| stuck) else {
            state = self.check(&mut memo);
            state.step_failure = Some(StepFailure::plain(FailureKind::Closed));
            return Ok(state);
        };
        let before = local_db::log_length(path);
        let end = self.outside.run_step(path, &local_db::stop_step());
        let still_works = look().is_some_and(|look| look.pid == Some(pid));
        let failure = local_db::stop_failure(end, path, before, still_works);
        state = self.check(&mut memo);
        state.step_failure = failure;
        Ok(state)
    }

    /// Asks GitHub whether there is a new version. Seconds, so no check waits for it.
    pub fn check_update(&self) -> UpdateAnswer {
        one_question(&self.update, || match self.root() {
            ProjectRoot::Found { path } if !self.updating(&path) && !local_db::lock_is_held(&path) => {
                update_check::check(&path, &project_git::look(&path), &*self.outside)
            }
            _ => UpdateAnswer::closed(),
        })
    }

    /// The numbers of the channels, whatever the folder is: the player looks where he may go. Seconds too.
    pub fn check_channels(&self) -> UpdateAnswer {
        one_question(&self.channels, || match self.root() {
            ProjectRoot::Found { .. } => project_version::check(&*self.outside),
            _ => UpdateAnswer::closed(),
        })
    }

    pub(crate) fn open_of_project(&self, target: impl FnOnce(&Path) -> PathBuf) -> Result<ProjectState, String> {
        let state = self.check(&mut lock(&self.memo));
        if let ProjectRoot::Found { path } = &state.root {
            self.outside.open(target(path).as_os_str()).map_err(|error| error.to_string())?;
        }
        Ok(state)
    }

    /// Opens a page of the game server in the browser if the fresh check finds it there.
    pub fn open_page(&self, page: Page) -> Result<ProjectState, String> {
        let state = self.check(&mut lock(&self.memo));
        if let Some(Pages { state: PagesState::Open, port: Some(port), .. }) = &state.pages {
            self.outside.open(OsStr::new(&page.address(*port))).map_err(|error| error.to_string())?;
        }
        Ok(state)
    }

    pub fn open_logs(&self) -> Result<ProjectState, String> {
        let state = self.check(&mut lock(&self.memo));
        if let ProjectRoot::Found { path } = &state.root {
            if let Some(folder) = report::logs_folder(path) {
                self.outside.open(folder.as_os_str()).map_err(|error| error.to_string())?;
            }
        }
        Ok(state)
    }

    /// Makes and opens the report; None - it went well. The checks and the start of the world go on meanwhile.
    pub fn make_report(&self) -> Option<StepFailure> {
        let _alone = match self.report.try_lock() {
            Ok(alone) => alone,
            Err(TryLockError::Poisoned(left)) => left.into_inner(),
            Err(TryLockError::WouldBlock) => return Some(StepFailure::plain(FailureKind::Busy)),
        };
        let closed = Some(StepFailure::plain(FailureKind::Closed));
        let ProjectRoot::Found { path } = self.root() else {
            return closed;
        };
        report::refresh(&path);
        let Some(last) = report::last_record(&path).filter(|_| report::look(&path).state == ReportState::Ready) else {
            return closed;
        };
        let before = report::last_report(&path);
        let end = self.outside.run_step(&path, &report::step(report::hours(SystemTime::now(), last)));
        report::failure(end, before, report::last_report(&path))
    }

    /// A deed of the sleeper between two checks: the page sees what the world came to at once.
    fn with_sleeper(&self, deed: impl FnOnce(&Sleeper, Place)) -> ProjectState {
        let mut memo = lock(&self.memo);
        if let ProjectRoot::Found { path } = self.root() {
            deed(&self.sleeper, Place { root: &path, outside: &*self.outside });
        }
        self.check(&mut memo)
    }

    /// Asks the server to stop the world and follows it: when the game server has gone, the rest of this folder is ended.
    /// `close` - the window closes itself then. What stands in its way is in the answer.
    pub fn sleep_world(&self, close: bool) -> ProjectState {
        self.begin_sleep(Kind::Stop, close)
    }

    /// Asks the server to restart itself; nothing else is touched.
    pub fn restart_world(&self) -> ProjectState {
        self.begin_sleep(Kind::Restart, false)
    }

    /// Not while the server is set up or updated, by this launcher or by the wizard: the one waits for the world to sleep itself, and a
    /// restart beside the other would start a server in the middle of being replaced. The bot AI model is downloaded on meanwhile. Nor is a
    /// world restarted under step 38: it asks the same database.
    fn begin_sleep(&self, goal: Kind, close: bool) -> ProjectState {
        self.with_sleeper(|sleeper, place| {
            let is_asked = goal == Kind::Restart && self.rights.holds_the_database(place.root);
            if !self.updating(place.root) && !is_asked {
                sleeper.begin(place, goal, close);
            }
        })
    }

    pub fn cancel_world_stop(&self) -> ProjectState {
        self.with_sleeper(|sleeper, place| sleeper.cancel(place))
    }

    /// The answer to the question about a server that does not end. `force` - it is ended, and what it has not written is lost.
    pub fn answer_stuck(&self, force: bool) -> ProjectState {
        self.with_sleeper(|sleeper, place| sleeper.answer(place, force))
    }

    /// The world goes on falling asleep, the window stays.
    pub fn keep_launcher_open(&self) -> ProjectState {
        self.with_sleeper(|sleeper, _| sleeper.keep_open())
    }

    /// From a thread of its own every second: the page of a hidden window may be asleep itself. Whether the window has to close now.
    pub fn look_after_the_sleep(&self) -> bool {
        if self.sleeper.is_neglected(NEGLECTED) {
            if let ProjectRoot::Found { path } = self.root() {
                self.sleeper.look(Place { root: &path, outside: &*self.outside }, &self.look_at_servers().0);
            }
        }
        // Each is told once, so both are asked.
        let has_stopped = self.setup.takes_the_close();
        self.sleeper.takes_the_close() || has_stopped
    }

    /// Whether the window asks before it closes: a server works or is on its way up, or something is being set up, the bot AI model in the
    /// background too. Only the servers are looked at: quick enough for the thread of the window.
    pub fn world_lives(&self) -> bool {
        if self.sleeper.busy() || self.setup.goes() {
            return true;
        }
        let (seen, wake) = self.look_at_servers();
        let (game, login) = running::servers(&seen);
        let lives = |activity: Activity| matches!(activity, Activity::Running | Activity::Starting);
        lives(game.activity) || lives(login.activity) || wake.under_way()
    }

    /// One lock for the look and for what is remembered after it: an older look must not overwrite a newer one.
    pub(crate) fn look_at_servers(&self) -> (Observed, Wake) {
        let mut wake = lock(&self.wake);
        let seen = self.outside.observe();
        let now = Instant::now();
        // The database alone may take longer than a game server has to appear, and the turn of that one has not come yet.
        if self.hidden.goes() && matches!(*wake, Wake::Asked(_)) {
            *wake = Wake::Asked(now);
        }
        *wake = wake.seen(&running::game(&seen), now);
        if matches!(*wake, Wake::Works(_)) {
            self.hidden.forget_trouble();
        }
        (seen, *wake)
    }

    /// Both at once: each may take half a second to say nothing.
    fn ask_models(&self, seen: &Observed) -> Answers {
        let ask = |port: u16| seen.model_listens(port).then(|| self.outside.health(port));
        std::thread::scope(|scope| {
            let memory = scope.spawn(|| ask(MEMORY_MODEL_PORT));
            Answers { chat: ask(CHAT_MODEL_PORT), memory: memory.join().unwrap_or(None) }
        })
    }

    /// What is in the folder; `writes` - a step may be writing there right now.
    fn know(&self, memo: &mut Memo, places: &Places, writes: bool) -> Known {
        if !writes {
            let known = Known::look(places, &mut memo.hashes, self.choice(), Log::AtRest);
            memo.known = Some(known.clone());
            return known;
        }
        let before = memo.known.as_ref().filter(|known| known.root == places.root).cloned();
        // The launcher was opened in the middle of a step: the logs stay closed, and what is found without them is not remembered.
        before.unwrap_or_else(|| Known::look(places, &mut memo.hashes, self.choice(), Log::BeingWritten))
    }

    pub(crate) fn check(&self, memo: &mut Memo) -> ProjectState {
        let root = self.root();
        let path = match &root {
            ProjectRoot::Found { path } => Some(path.as_path()),
            ProjectRoot::NotFound { .. } => None,
        };
        let own = self.setup.own_work();
        // Before anything is read: whose logs may be opened depends on it.
        if let Some(path) = path {
            self.setup.look_for_strangers(path, &*self.outside);
        }
        let written = path.is_some_and(|path| self.updating(path));
        // Step 02 keeps this lock too, but only in a folder with a database of its own. Step 32 alone writes none of what is read here.
        let database_step = path.is_some_and(local_db::busy);
        let places = path.map(|path| self.outside.places(path));
        let known = places.as_ref().map(|places| self.know(memo, places, written || database_step));
        let mut components = known.as_ref().map(|known| known.components.clone()).unwrap_or_default();
        let installed = known.as_ref().map(|known| known.models).unwrap_or_default();
        let missing_files = path.map(launch::missing_files).unwrap_or_default();
        let project_version = known.as_ref().and_then(|known| known.version.clone());
        // After the long part: what runs is as fresh as it can be.
        let (seen, wake) = self.look_at_servers();
        let slept = path.map(|root| self.sleeper.look(Place { root, outside: &*self.outside }, &seen));
        let (sleep, power) = slept.map_or((None, None), |(view, power)| (Some(view), power));
        let updating = written || path.is_some_and(|path| self.updating(path));
        let models_left = path.and_then(|root| self.models_left(root, &seen, updating));
        let setup = known.as_ref().map(|known| {
            let up = wake.under_way() || sleep.as_ref().is_some_and(|sleep| sleep.busy);
            let can_sleep = sleep.as_ref().is_some_and(|sleep| sleep.can_sleep);
            let servers = if up { Servers::Up } else { setup_plan::servers(&seen) };
            // Steps 38 and 39 change nothing of the server, and the world lives on beside them: they are not among the locks of `updating`.
            // But one holds the database and the other writes among the files of the bots: nothing is begun over them.
            let short_step = self.rights.works(&known.root) || self.setup.population.works(&known.root);
            let busy = updating || short_step || local_db::lock_is_held(&known.root);
            self.setup.look(known, &own, servers, can_sleep, busy, self.choice())
        });
        let loads_the_game = setup.as_ref().is_some_and(Setup::loads_the_game);
        let loads_the_voice = setup.as_ref().is_some_and(Setup::loads_the_voice);
        state::correct(&mut components, loads_the_game, loads_the_voice, setup.as_ref().is_some_and(Setup::lacks_tables));
        // Only a step that changes the server closes the world, whoever has begun it: the bot AI model, the game and the voice are set up
        // beside it.
        let job = setup.as_ref().and_then(Setup::server_job);
        let free = job.is_none() && !updating;
        let goes = wake.under_way() || sleep.as_ref().is_some_and(|sleep| sleep.busy);
        let is_asked = path.is_some_and(|path| self.rights.holds_the_database(path));
        let sleep = sleep.map(|sleep| {
            let can_restart = sleep.can_restart && free;
            let restart_closed = if can_restart && is_asked { Some(RestartClosed::Rights) } else { sleep.restart_closed };
            SleepView { can_sleep: sleep.can_sleep && free, can_restart: can_restart && !is_asked, restart_closed, ..sleep }
        });
        let mut running = running::decide(&seen, installed, self.ask_models(&seen));
        if matches!(wake, Wake::Stopping(_)) && running.game_server.activity == Activity::Starting {
            running.game_server.activity = Activity::Stopping;
        }
        let database = path.and_then(|path| local_db::look(path, &seen, wake.under_way(), updating));
        memo.database = memo.database.seen(database.as_ref().and_then(|look| look.alone), Instant::now());
        if let Some(look) = &database {
            running.database = look.service(memo.database.stuck());
        }
        let verdict = judge(Facts {
            root_found: path.is_some(),
            components: &components,
            running: &running,
            wake,
            power,
            job,
            can_install: setup.as_ref().is_some_and(Setup::can_install),
            updating,
            half_world: known.as_ref().is_some_and(|known| known.repair.pending.is_some()),
            database_busy: is_asked || database.as_ref().is_some_and(|look| look.busy),
            database_lost: database.as_ref().is_some_and(|look| look.lost),
            missing_files,
        });
        let computer = self.outside.memory();
        let total = computer.map(|computer| computer.total);
        let world = Parts {
            limit: path.map_or(Limit::Unknown, server_memory::read_limit),
            // Only a model that will start with the world takes its memory.
            memory_model: places.as_ref().and_then(memory_model_bytes).filter(|_| installed.memory_starts),
            chat_model: installed.chat_starts,
            game: true,
        };
        let memory = computer.filter(|_| verdict.action == Some(Action::Wake)).and_then(|computer| {
            // What runs already has its memory, and a model whose port is taken will not start.
            let to_come = |model: &ModelService| matches!(model.service.activity, Activity::Stopped | Activity::Unknown);
            let to_come = Parts {
                memory_model: world.memory_model.filter(|_| to_come(&running.memory_model)),
                chat_model: world.chat_model && to_come(&running.chat_model),
                game: !seen.game_is_open(),
                ..world
            };
            memory::compare(to_come, computer)
        });
        let server_memory = path.map(|root| ServerMemory {
            limit: world.limit,
            total,
            variants: server_memory::variants(total, world),
            can_undo: server_memory::can_undo(root),
            out_of_memory: memo.errors.out_of_memory(root, running.game_server.activity == Activity::Stopped),
            locked: server_memory::lock(&running, wake.under_way(), updating, server_memory::has_step(root), world.limit),
        });
        let pages = path.map(|root| {
            let game_server = running::game(&seen).pids;
            let listener = |port| seen.listener(port, &game_server);
            pages::judge(pages::read_port(root), running.game_server.activity, wake.under_way(), listener)
        });
        let report = path.map(report::look);
        let server_rates = path.map(|root| server_rates::look(root, updating));
        let llm_slots = path
            .filter(|_| installed.chat)
            .map(|root| llm_slots::look(root, llm_slots::model_pid(&seen), &mut memo.model_log, updating));
        // The model in the background closes the switch too: it sets up what the switch is about.
        let sets_up = |setup: &Setup| setup.server_job().is_some() || setup.goes_to(StageId::is_llm);
        let at_work = updating || setup.as_ref().is_some_and(sets_up);
        let elsewhere = setup.as_ref().is_some_and(|setup| setup.closed == Some(Closed::LlmElsewhere));
        let busy = if at_work { Some(Lock::Updating) } else { elsewhere.then_some(Lock::LlmElsewhere) };
        let llm = path.map(|root| llm_switch::look(root, installed.chat, busy));
        let client = places.as_ref().map(|Places { root, hosts }| {
            let now = Meanwhile { updating: updating || job.is_some(), loading: loads_the_game };
            client_plan::look(root, &seen, now, self.entry.view(hosts), self.outside.free_space(root), own.folder.clone())
        });
        let changes = updating || job.is_some();
        let voice = path.map(|root| voice_plan::look(root, changes, loads_the_voice, self.voice.view(root)));
        // Without its tables there is nobody to ask about.
        let has_world = setup.as_ref().is_some_and(|setup| !setup.install.stages.contains(&StageId::Schema));
        let admins = path
            .filter(|root| has_world && root.join(r"server\game\config").is_dir())
            .map(|root| admin_rights::look(root, changes || goes, &self.rights));
        let population = path.map(|root| population::look(root, &seen, changes, &self.setup.population, &*self.outside));
        ProjectState {
            version: self.version.clone(),
            project_version,
            checked_at: SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64),
            verdict,
            root,
            components,
            running,
            memory,
            sleep,
            models_left,
            server_memory,
            server_rates,
            pages,
            report,
            llm_slots,
            llm,
            memory_question: None,
            step_failure: None,
            // With `wake` of this very check: a start that has failed after it is told by the next one.
            start_trouble: self.hidden.trouble().filter(|_| !wake.under_way()),
            setup,
            client,
            voice,
            admins,
            population,
        }
    }

    #[cfg(test)]
    pub fn sleeper(&self) -> &Sleeper {
        &self.sleeper
    }

    #[cfg(test)]
    pub fn setup(&self) -> &SetupJob {
        &self.setup
    }

    /// As if the database had been left alone that much earlier.
    #[cfg(test)]
    pub fn age_the_database(&self, by: std::time::Duration) {
        let mut memo = lock(&self.memo);
        memo.database = memo.database.older(by);
    }

    #[cfg(test)]
    pub fn hashes_computed(&self) -> usize {
        lock(&self.memo).hashes.computed
    }

    #[cfg(test)]
    pub fn error_logs_read(&self) -> usize {
        lock(&self.memo).errors.read
    }

    #[cfg(test)]
    pub fn model_logs_read(&self) -> usize {
        lock(&self.memo).model_log.read
    }
}
