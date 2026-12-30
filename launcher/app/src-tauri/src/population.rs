// The bots of the world by the order of the player: what is ordered and how far it is, and step 39 that places an order. Two files beside
// the bots, each with one writer: the order is written by the step alone, the state by the module of the server alone. Here both are only
// read, and one that is not understood is never taken for "there are no bots". The numbers are the same in the step and in the module
// (setup\39_population.ps1, src\aibots\AiPopulation.java): if they change, look here too.

use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, MutexGuard, PoisonError};
use std::time::Duration;

use serde::de::DeserializeOwned;
use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::folder_processes;
use crate::hidden_step::{self, written, FailureKind, Step, StepFailure};
use crate::memory::{Limit, GB};
use crate::outside::Outside;
use crate::project::{lock, Inspector, ProjectState};
use crate::root::ProjectRoot;
use crate::running::{self, Activity, Observed};
use crate::server_memory;
use crate::setup_plan::STEP_POPULATION;
use crate::step_lock::is_held;
use crate::step_tree::unix_ms;
use crate::text::{is_absent, read_bytes_patiently};

const BOTS: &str = r"server\game\data\aibots";
pub const ORDER: &str = r"server\game\data\aibots\population_order.json";
pub const STATE: &str = r"server\game\data\aibots\population.json";
/// The bots of the world by their names: the module of any version writes it.
pub const ACTIVE: &str = r"server\game\data\aibots\active.txt";
pub const SERVER_JAR: &str = r"server\libs\GameServer.jar";
const GAME: &str = r"server\game";
const LOCK: &str = r"setup\logs\39_population.lock";
const FINISHED: &str = "SETUP 39 FINISHED";
const FORMAT: u32 = 1;
/// The step reads one archive and writes one line.
const LIMIT: Duration = Duration::from_secs(60);
/// Ms. The server tells its own start by another clock than Windows does.
const CLOCKS_APART: u64 = 2000;

/// So many bots of the world in all; of those that are not there yet `first` at once, the others in waves of 1 to `wave`, about `pause`
/// minutes apart.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct Waves {
    pub bots: u32,
    pub first: u32,
    pub wave: u32,
    pub pause: u32,
}

impl Waves {
    pub fn fits(&self) -> bool {
        let Self { bots, first, wave, pause } = self;
        (1..=500).contains(bots) && (0..=50).contains(first) && (1..=20).contains(wave) && (1..=60).contains(pause)
    }

    /// For step 39.
    pub fn args(&self) -> Vec<String> {
        let args = [("-Bots", self.bots), ("-First", self.first), ("-Wave", self.wave), ("-Pause", self.pause)];
        args.into_iter().flat_map(|(key, number)| [key.to_string(), number.to_string()]).collect()
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "kind", rename_all = "camelCase")]
pub enum Population {
    /// No bots: the order can be made. The world may never have worked yet.
    Empty,
    /// Nobody has counted its bots, or what is told of them is not understood. The world has to work once.
    Unknown,
    /// The world works, but its server is of an older build and does not read the orders.
    OldBuild,
    /// The server has not read it yet. `goes` - the bots of an order before it still come: a cancel would stop them.
    Ordered { order: Waves, goes: bool },
    /// Read; waits for the first live player.
    Waiting { order: Waves },
    /// `created` of `all`, with the bots that were there before the order; `end` - unix ms; `ours` - by an order, and not by the
    /// administrator in the game.
    Goes { created: u32, all: u32, end: u64, ours: bool },
    /// The stop or the cancel is placed and not read yet.
    Stopping,
    Settled { bots: u32 },
}

/// Why the server did not take an order.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Refusal {
    Format,
    Numbers,
    /// So many are there already.
    Bots,
    /// Said only by a module that cannot add to the bots of a world.
    Late,
    Gm,
}

impl Refusal {
    fn of(word: &str) -> Option<Self> {
        match word {
            "format" => Some(Self::Format),
            "numbers" => Some(Self::Numbers),
            "bots" => Some(Self::Bots),
            "late" => Some(Self::Late),
            "gm" => Some(Self::Gm),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum PopulationWork {
    Order,
    Cancel,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum PopulationLock {
    /// The project is older than the launcher.
    NoStep,
    /// There is no server, or it has no bots yet.
    NotInstalled,
    /// A step changes the server.
    Updating,
}

/// The part of the answer about the bots of the world.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct PopulationView {
    pub state: Population,
    /// The server takes orders over the bots that are there, too.
    pub adds: bool,
    /// The bots of the world, as last counted.
    pub there: u32,
    /// An order is for more bots than this: than there are, or than the order that is being carried out brings.
    pub above: u32,
    /// Of the last order alone.
    pub refused: Option<Refusal>,
    /// About how many bots the memory of the server carries; None - not known.
    pub most: Option<u32>,
    pub work: Option<PopulationWork>,
    pub failure: Option<StepFailure>,
    pub locked: Option<PopulationLock>,
}

/// The file of the step. The numbers of a cancel mean nothing.
#[derive(Deserialize)]
struct Placed {
    format: u32,
    id: String,
    bots: u32,
    #[serde(default)]
    first: u32,
    #[serde(default)]
    wave: u32,
    #[serde(default)]
    pause: u32,
}

impl Placed {
    fn waves(&self) -> Option<Waves> {
        let waves = Waves { bots: self.bots, first: self.first, wave: self.wave, pause: self.pause };
        Some(waves).filter(Waves::fits)
    }
}

/// The file of the module.
#[derive(Deserialize)]
struct Told {
    format: u32,
    /// The start of the server that has written it, unix ms.
    started: u64,
    seen: Option<String>,
    waiting: Option<Waves>,
    refused: Option<Refused>,
    bots: u32,
    plan: Option<Plan>,
    /// Of the plan that an order has begun.
    #[serde(default)]
    ours: Option<Ours>,
    #[serde(default)]
    adds: bool,
}

impl Told {
    /// The bots that were there before the plan that goes on by an order; None - no such plan goes on.
    fn before(&self) -> Option<u32> {
        self.plan.as_ref().filter(|plan| plan.is_ours()).map(|_| self.ours.as_ref().map_or(0, |ours| ours.there))
    }

    fn above(&self) -> u32 {
        let planned = self.before().zip(self.plan.as_ref()).map_or(0, |(before, plan)| before.saturating_add(plan.all));
        planned.max(self.bots)
    }
}

#[derive(Deserialize)]
struct Refused {
    /// Empty - the module could not read it.
    id: String,
    why: String,
}

#[derive(Deserialize)]
struct Plan {
    by: String,
    created: u32,
    all: u32,
    end: u64,
}

impl Plan {
    fn is_ours(&self) -> bool {
        self.by == "order"
    }
}

#[derive(Deserialize)]
struct Ours {
    #[serde(default)]
    there: u32,
}

enum Read<T> {
    Whole(T),
    Absent,
    /// Broken, of another format, or closed to us.
    Strange,
}

fn bytes(file: &Path) -> Read<Vec<u8>> {
    match read_bytes_patiently(file) {
        Ok(bytes) => Read::Whole(bytes),
        Err(error) if is_absent(&error) => Read::Absent,
        Err(_) => Read::Strange,
    }
}

fn parse<T: DeserializeOwned>(bytes: &Read<Vec<u8>>, is_known: impl Fn(&T) -> bool) -> Read<T> {
    match bytes {
        Read::Whole(bytes) => match serde_json::from_slice(bytes) {
            Ok(whole) if is_known(&whole) => Read::Whole(whole),
            _ => Read::Strange,
        },
        Read::Absent => Read::Absent,
        Read::Strange => Read::Strange,
    }
}

/// The id of an order as the module takes it, whatever else is wrong with the order.
fn id_of(order: &[u8]) -> Option<String> {
    let id = serde_json::from_slice::<Value>(order).ok()?.get("id")?.as_str()?.to_string();
    let is_good = (1..=40).contains(&id.len()) && id.bytes().all(|byte| byte.is_ascii_alphanumeric() || b"_-".contains(&byte));
    is_good.then_some(id)
}

/// Why the server has not taken the order that lies there. `refused.id` is empty when it could not make out the id: a file whose id is
/// whole is a newer order then, and nobody has read it yet.
fn refusal(told: &Read<Told>, order: &Read<Vec<u8>>) -> Option<Refusal> {
    let (Read::Whole(Told { refused: Some(refused), .. }), Read::Whole(order)) = (told, order) else {
        return None;
    };
    (refused.id == id_of(order).unwrap_or_default()).then(|| Refusal::of(&refused.why))?
}

/// The game server of this folder works, and it is not the one that has told of the bots: it is of a build that tells nothing.
fn is_old_build(root: &Path, told: Option<&Told>, seen: &Observed, outside: &dyn Outside) -> bool {
    let game = running::game(seen);
    let (Activity::Running, Some(pid)) = (game.activity, game.pids.first()) else {
        return false;
    };
    // Whatever Windows does not tell is no ground for such words.
    let Some(created) = outside.process_created(*pid) else {
        return false;
    };
    if told.is_some_and(|told| told.started.saturating_add(CLOCKS_APART) >= unix_ms(created)) {
        return false;
    }
    let list = outside.folder_processes().unwrap_or_default();
    folder_processes::sort(root, &list).game.iter().any(|process| process.pid == *pid)
}

fn population(root: &Path, told: &Read<Told>, order: &Read<Placed>, seen: &Observed, outside: &dyn Outside) -> Population {
    let told = match told {
        Read::Whole(told) => Some(told),
        Read::Absent => None,
        Read::Strange => return Population::Unknown,
    };
    if is_old_build(root, told, seen, outside) {
        return Population::OldBuild;
    }
    let is_read = |id: &str| {
        let of = |told: &Told| told.seen.as_deref() == Some(id) || told.refused.as_ref().is_some_and(|refused| refused.id == id);
        told.is_some_and(of)
    };
    let unread = match order {
        Read::Whole(order) if !is_read(&order.id) => Some(order),
        _ => None,
    };
    let is_under_way = told.is_some_and(|told| told.waiting.is_some() || told.plan.is_some());
    match unread {
        // Nothing to stop: it only takes back an order nobody has read.
        Some(order) if order.bots == 0 && is_under_way => return Population::Stopping,
        Some(order) => {
            if let Some(order) = order.waves() {
                return Population::Ordered { order, goes: told.is_some_and(|told| told.before().is_some()) };
            }
        }
        None => {}
    }
    match told {
        Some(Told { waiting: Some(order), .. }) => Population::Waiting { order: *order },
        Some(Told { plan: Some(plan), .. }) => {
            let before = told.and_then(Told::before).unwrap_or(0);
            let (created, all) = (before.saturating_add(plan.created), before.saturating_add(plan.all));
            Population::Goes { created, all, end: plan.end, ours: plan.is_ours() }
        }
        Some(told) if told.bots > 0 => Population::Settled { bots: told.bots },
        Some(_) => Population::Empty,
        // The bots of a world of before this version, or an order that cannot be read: of neither is "no bots" true.
        None if root.join(ACTIVE).exists() || matches!(order, Read::Strange) => Population::Unknown,
        None => Population::Empty,
    }
}

fn most(root: &Path, outside: &dyn Outside) -> Option<u32> {
    if !root.join(GAME).is_dir() {
        let gb = server_memory::of_a_new_server(outside.memory().map(|memory| memory.total));
        return Some(server_memory::bots(u64::from(gb) * GB));
    }
    match server_memory::read_limit(root) {
        Limit::Set { bytes } => Some(server_memory::bots(bytes)),
        Limit::Absent | Limit::Unknown => None,
    }
}

/// `updating` - a step changes the server.
pub fn look(root: &Path, seen: &Observed, updating: bool, job: &PopulationJob, outside: &dyn Outside) -> PopulationView {
    // First: a step that ends right now has still worked for the whole look, and its order comes with its end.
    let (work, failure) = {
        let state = job.lock();
        (state.work, state.failure.clone())
    };
    // The order before the state: one the server takes between the two is told as taken.
    let order = bytes(&root.join(ORDER));
    let told = parse(&bytes(&root.join(STATE)), |told: &Told| told.format == FORMAT);
    let refused = refusal(&told, &order);
    let order = parse(&order, |order: &Placed| order.format == FORMAT);
    let locked = if !root.join(STEP_POPULATION.file).is_file() {
        Some(PopulationLock::NoStep)
    } else if updating {
        Some(PopulationLock::Updating)
    } else {
        let is_made = root.join(BOTS).is_dir() && root.join(SERVER_JAR).is_file();
        (!is_made).then_some(PopulationLock::NotInstalled)
    };
    let (adds, there, above) = match &told {
        Read::Whole(told) => (told.adds, told.bots, told.above()),
        Read::Absent | Read::Strange => (false, 0, 0),
    };
    PopulationView { state: population(root, &told, &order, seen, outside), adds, there, above, refused, most: most(root, outside), work, failure, locked }
}

/// The order of an installation whose launcher was closed (takeover.rs).
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Left {
    /// It was placed, or the work has not come to it, or there was none.
    Nothing,
    /// Everything before it is done.
    ToPlace(Waves),
    Failed(StepFailure),
}

#[derive(Default)]
struct JobState {
    work: Option<PopulationWork>,
    failure: Option<StepFailure>,
    /// A step has ended well since the order of the installation: that one is over, however the next ones end.
    settled: bool,
}

/// Step 39 on a thread of its own, and how the last order of the installation has ended too.
#[derive(Default)]
pub struct PopulationJob(Mutex<JobState>);

impl PopulationJob {
    fn lock(&self) -> MutexGuard<'_, JobState> {
        self.0.lock().unwrap_or_else(PoisonError::into_inner)
    }

    /// How the order of the installation has ended; None - well, or a new one is on its way.
    pub fn tell(&self, failure: Option<StepFailure>) {
        let mut state = self.lock();
        state.failure = failure;
        state.settled = false;
    }

    /// That the installation has not ordered the bots is still true.
    pub fn is_unsettled(&self) -> bool {
        let state = self.lock();
        state.failure.is_some() && !state.settled
    }

    /// Step 39 works, for this launcher or in a window.
    pub fn works(&self, root: &Path) -> bool {
        self.lock().work.is_some() || is_held(&root.join(LOCK))
    }

    pub fn take_over(self: &Arc<Self>, left: Left, root: &Path, outside: &Arc<dyn Outside>) {
        match left {
            Left::Nothing => {}
            Left::Failed(failure) => self.tell(Some(failure)),
            Left::ToPlace(waves) => {
                if let Err(failure) = self.begin(Some(waves), root.to_path_buf(), outside.clone()) {
                    self.tell(Some(failure));
                }
            }
        }
    }

    /// None - no new bots. One at a time: with one at work nothing is begun.
    fn begin(self: &Arc<Self>, waves: Option<Waves>, root: PathBuf, outside: Arc<dyn Outside>) -> Result<(), StepFailure> {
        let mut state = self.lock();
        if state.work.is_some() {
            return Ok(());
        }
        let job = self.clone();
        // The thread waits for this lock before it tells how it has ended.
        std::thread::Builder::new()
            .name("population".into())
            .spawn(move || {
                let mut end = End { job, failure: Some(StepFailure::plain(FailureKind::Failed)) };
                end.failure = run(&root, waves, &*outside);
            })
            .map_err(|error| StepFailure { kind: FailureKind::NotStarted, details: Some(error.to_string()) })?;
        state.work = Some(if waves.is_some() { PopulationWork::Order } else { PopulationWork::Cancel });
        state.failure = None;
        Ok(())
    }
}

/// Whatever happens in the thread, the work must not go on for good.
struct End {
    job: Arc<PopulationJob>,
    failure: Option<StepFailure>,
}

impl Drop for End {
    fn drop(&mut self) {
        let mut state = self.job.lock();
        state.work = None;
        state.failure = self.failure.take();
        state.settled |= state.failure.is_none();
    }
}

fn run(root: &Path, waves: Option<Waves>, outside: &dyn Outside) -> Option<StepFailure> {
    let args = waves.map_or_else(|| vec!["-Cancel".to_string()], |waves| waves.args());
    let log = root.join(STEP_POPULATION.log);
    let before = written(&log);
    let step = Step { file: STEP_POPULATION.file, args, limit: LIMIT };
    hidden_step::failure_under_lock(outside.run_step(root, &step), &log, &root.join(LOCK), before, FINISHED)
}

impl Inspector {
    /// Orders the bots of the world. Does not wait: how it went is in the answers of the checks. Whether it is time for them the server
    /// alone decides; here only the numbers are looked at.
    pub fn order_population(&self, waves: Waves) -> ProjectState {
        self.change_population(Some(waves))
    }

    /// No new bots: an order that waits is cancelled, a population that goes on is stopped.
    pub fn cancel_population(&self) -> ProjectState {
        self.change_population(None)
    }

    fn change_population(&self, waves: Option<Waves>) -> ProjectState {
        let mut memo = lock(&self.memo);
        let state = self.check(&mut memo);
        let (ProjectRoot::Found { path }, Some(population)) = (&state.root, &state.population) else {
            return state;
        };
        // The second press: the step works already.
        if population.work.is_some() {
            return state;
        }
        if population.locked.is_some() || waves.is_some_and(|waves| !waves.fits()) {
            return ProjectState { step_failure: Some(StepFailure::plain(FailureKind::Closed)), ..state };
        }
        let step_failure = self.setup.population.begin(waves, path.clone(), self.outside.clone()).err();
        ProjectState { step_failure, ..self.check(&mut memo) }
    }
}
