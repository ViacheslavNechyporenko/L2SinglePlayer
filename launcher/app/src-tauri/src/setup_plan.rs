// What the launcher sets up and updates: the steps of setup\ that make the stages (setup_phases.rs), which stages this folder lacks, and
// what a press of a button comes to. Only data and rules, nothing is run here: that is setup_job.rs.

use std::path::Path;

use serde::{Deserialize, Serialize};

use crate::client_plan::{self, ClientOffer};
use crate::geodata_source::{self, geodata_source, is_cut, Geodata, GEODATA_SOURCE};
use crate::hidden_step::FailureKind;
use crate::local_db;
use crate::population::Waves;
use crate::project_git::Folder;
use crate::repair_plan;
use crate::running::{self, Activity, Java, Observed};
use crate::setup_phases::{disk_bytes, download_bytes, SPARE_BYTES};
pub use crate::setup_phases::{phases, usual_seconds, Growing, PhaseId, StageId};
use crate::state::{is_for_the_wizard, local_database_is_broken, schema, Component, Condition, Log, Schema};
use crate::text::{read_text, FileText};
use crate::video_card::{Build, Choice, Weak};
use crate::voice_plan::{self, VoiceOffer};
use crate::world_part::plain_path;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum JobKind {
    Install,
    Update,
    /// The bot AI model alone; the game and the voice may come after it, when they are left of an installation.
    Llm,
    /// The game alone; the voice may come after it.
    Client,
    /// The voice alone.
    Voice,
    /// The four of "Repair" (repair_plan.rs): new passwords of the database; a new world; the world of the copy; the server and the bots
    /// built anew.
    Access,
    Reset,
    Return,
    Rebuild,
}

impl JobKind {
    /// The mark of step 35 is its own: it is what goes on by it.
    pub fn moves_the_world(self) -> bool {
        matches!(self, Self::Reset | Self::Return)
    }

    /// No server is touched from its beginning on.
    pub fn is_aside(self) -> bool {
        matches!(self, Self::Llm | Self::Client | Self::Voice)
    }
}

/// The screen of a step: step 01 has no other log, so it goes under its name, as its .bat does.
const SCREEN: &str = r"setup\logs\launcher_step.log";

/// A step of setup\.
#[derive(Debug, PartialEq, Eq)]
pub struct StepFile {
    /// As in "SETUP 09 FINISHED".
    pub number: &'static str,
    pub file: &'static str,
    pub log: &'static str,
    pub screen: &'static str,
    /// It refuses while any server works on this computer; the others only touch what no server uses, or look themselves.
    pub needs_rest: bool,
}

const fn step(number: &'static str, file: &'static str, log: &'static str, needs_rest: bool) -> StepFile {
    StepFile { number, file, log, screen: SCREEN, needs_rest }
}

const CORE_LOG: &str = r"setup\logs\01_setup.log";
const STEP_CORE: StepFile = StepFile { screen: CORE_LOG, ..step("01", r"setup\01_setup.ps1", CORE_LOG, false) };
const STEP_DATABASE: StepFile = step("32", r"setup\32_local_db.ps1", r"setup\logs\32_local_db.log", false);
pub const STEP_SCHEMA: StepFile = step("02", r"setup\02_database.ps1", r"setup\logs\02_database.log", false);
pub const STEP_BOTS: StepFile = step("09", r"setup\09_build_bots.ps1", r"setup\logs\09_build_bots.log", true);
const STEP_GEODATA: StepFile = step("06", r"setup\06_geodata.ps1", r"setup\logs\06_geodata.log", false);
pub const STEP_GEODATA_GET: StepFile = step("36", r"setup\36_geodata_get.ps1", r"setup\logs\36_geodata_get.log", false);
const STEP_UPDATE: StepFile = step("23", r"setup\23_update.ps1", r"setup\logs\23_update.log", true);
const STEP_LLM: StepFile = step("08", r"setup\08_llm.ps1", r"setup\logs\08_llm.log", false);
pub const STEP_CLIENT: StepFile = step("37", r"setup\37_client_get.ps1", r"setup\logs\37_client_get.log", false);
pub const STEP_VOICE: StepFile = step("25", r"setup\25_voice.ps1", r"setup\logs\25_voice.log", false);
/// Refuses while a server works, and without it steps 32 and 02 know no other world than the one that is there.
pub const STEP_WORLD: StepFile = step("35", r"setup\35_world_reset.ps1", r"setup\logs\35_world_reset.log", true);
/// It touches no server: an order for the bots is a file the server reads.
pub const STEP_POPULATION: StepFile = step("39", r"setup\39_population.ps1", r"setup\logs\39_population.log", false);
/// A step 08 without this word is older than the launcher: it is told nothing of the build and downloads whatever is the newest.
pub const LLM_STEP_WORD: &str = "[string]$Build";

/// Whoever runs one of these changes the server; step 28 is run by 01 and 23, 02a - by the player who has lost the password of the
/// database.
const FILES: [&str; 10] = [
    STEP_CORE.file,
    STEP_SCHEMA.file,
    STEP_GEODATA.file,
    STEP_GEODATA_GET.file,
    STEP_BOTS.file,
    STEP_UPDATE.file,
    r"setup\28_git.ps1",
    STEP_DATABASE.file,
    STEP_WORLD.file,
    r"setup\02a_reset_root.ps1",
];

/// One run of a step.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Run {
    pub step: &'static StepFile,
    pub args: Vec<String>,
    /// The stages it goes through.
    pub stages: Vec<StageId>,
}

/// The version an update goes to.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct NewVersion {
    pub branch: String,
    /// It has to know the database of this folder.
    pub own_database: bool,
    /// The folder goes to another channel: its version must not be older than the one that is here.
    pub other_channel: bool,
}

/// What a press of the button has come to: the core alone makes it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Order {
    pub kind: JobKind,
    /// The new version is looked at before all else.
    pub look: Option<NewVersion>,
    /// The world is put to sleep before the first step.
    pub asleep: bool,
    /// The numbers of its stage `Population`.
    pub population: Option<Waves>,
    pub runs: Vec<Run>,
}

impl Order {
    pub fn stages(&self) -> Vec<StageId> {
        let before = [self.look.is_some().then_some(StageId::Look), self.asleep.then_some(StageId::Asleep)];
        before.into_iter().flatten().chain(stages_of(&self.runs)).collect()
    }
}

pub fn stages_of<'a>(runs: impl IntoIterator<Item = &'a Run>) -> Vec<StageId> {
    runs.into_iter().flat_map(|run| &run.stages).copied().collect()
}

/// The steps that make these stages of the installation.
pub fn runs_of(stages: &[StageId]) -> Vec<Run> {
    runs_with(stages, None)
}

/// The same with the numbers of the stage `Population`: without them it has no step.
pub fn runs_with(stages: &[StageId], population: Option<Waves>) -> Vec<Run> {
    stages.iter().filter_map(|stage| run_of(*stage, population)).collect()
}

fn run_of(stage: StageId, population: Option<Waves>) -> Option<Run> {
    let build = |word: &str| vec!["-Build".to_string(), word.to_string()];
    let key = |word: &str| vec![word.to_string()];
    let args = match stage {
        StageId::Aside => key("-Reset"),
        StageId::NewDatabase => key("-NewWorld"),
        StageId::Swap => key("-Return"),
        StageId::Seal => key("-Seal"),
        StageId::CoreFresh => key("-Fresh"),
        StageId::LlmCuda => build("cuda"),
        StageId::LlmVulkan => build("vulkan"),
        StageId::LlmCpu => build("cpu"),
        StageId::Population => population?.args(),
        _ => Vec::new(),
    };
    let step = match stage {
        StageId::Core | StageId::CoreFresh => &STEP_CORE,
        StageId::Database | StageId::NewDatabase => &STEP_DATABASE,
        StageId::Aside | StageId::Swap | StageId::Seal => &STEP_WORLD,
        StageId::Schema => &STEP_SCHEMA,
        StageId::Bots => &STEP_BOTS,
        StageId::Geodata => &STEP_GEODATA,
        StageId::GeodataGet => &STEP_GEODATA_GET,
        StageId::Population => &STEP_POPULATION,
        StageId::LlmCuda | StageId::LlmVulkan | StageId::LlmCpu => &STEP_LLM,
        StageId::Client => &STEP_CLIENT,
        StageId::Voice => &STEP_VOICE,
        // Of the update: one step makes them all.
        StageId::Look | StageId::Asleep | StageId::Download | StageId::Replace => return None,
    };
    Some(Run { step, args, stages: vec![stage] })
}

fn update_to(branch: &str) -> Run {
    Run { args: vec!["-Branch".to_string(), branch.to_string()], ..update_under_way() }
}

/// The update that runs already: its branch was told to it at the start.
pub fn update_under_way() -> Run {
    Run { step: &STEP_UPDATE, args: Vec::new(), stages: vec![StageId::Download, StageId::Replace, StageId::Bots] }
}

/// Whether only the bot AI model, the game and the voice are left: nothing of the server is touched from here on.
pub fn only_aside<'a>(runs: impl IntoIterator<Item = &'a Run>) -> bool {
    runs.into_iter().flat_map(|run| &run.stages).all(|stage| stage.is_aside())
}

/// The channel the player has picked: for a folder from a ZIP, which has none, or to go to from the one the folder is on. Only the two
/// that are given out.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Channel {
    Main,
    Stage,
}

impl Channel {
    pub fn of(word: &str) -> Option<Self> {
        match word {
            "main" => Some(Self::Main),
            "stage" => Some(Self::Stage),
            _ => None,
        }
    }

    fn branch(self) -> &'static str {
        match self {
            Self::Main => "main",
            Self::Stage => "stage",
        }
    }
}

/// What the player has pressed.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Wish {
    /// What the server lacks; `population` - and the bots of its world are ordered then, `llm` - and the bot AI model after it, `client` -
    /// and the game after that, `voice` - and the voice after all.
    Install { llm: bool, client: bool, voice: bool, population: Option<Waves> },
    /// The bot AI model, and what else was left of an installation.
    Llm { client: bool, voice: bool },
    Client { voice: bool },
    /// The voice alone.
    Voice,
    /// The channel counts only for a folder from a ZIP: any other has its own.
    Update(Option<Channel>),
    /// The update of a folder on a channel to the version of another one.
    Switch(Channel),
}

impl Wish {
    pub fn kind(self) -> JobKind {
        match self {
            Wish::Install { .. } => JobKind::Install,
            Wish::Llm { .. } => JobKind::Llm,
            Wish::Client { .. } => JobKind::Client,
            Wish::Voice => JobKind::Voice,
            Wish::Update(_) | Wish::Switch(_) => JobKind::Update,
        }
    }
}

/// Why what is missing cannot be made here. The bot AI model, the game and the voice are hindered by none of these, an update only by `HalfWorld`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum InstallClosed {
    /// The core has to be built, and the path of the folder is not one for that.
    Path,
    /// The project is older than the launcher: it has no file of a step.
    NoStep,
    /// The last update broke off with a part of the files replaced: a server made of them would be a mixture of two versions.
    Unfinished,
    /// A new world was begun, or the old one is on its way back: the database is of no world yet (repair_plan.rs).
    HalfWorld,
    /// The database of the folder is set up and its files are gone: step 32 refuses, a new world is made by "Repair".
    NoData,
}

/// Step 23 keeps it from the first replaced file to the last.
const UNFINISHED: &str = r"setup\logs\23_update_pending.txt";

/// The files of the project are those of two versions: only the next update puts them right.
pub fn is_unfinished(root: &Path) -> bool {
    root.join(UNFINISHED).is_file()
}

/// The bot AI model as the page offers it: what will be downloaded for this computer, and what to expect of it.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct LlmOffer {
    /// The name of the video card; None - there is none, or Windows did not tell.
    pub card: Option<String>,
    /// Bytes of its own memory.
    pub memory: Option<u64>,
    pub build: Build,
    /// Why the model will work on the processor; None - it will work on the card.
    pub weak: Option<Weak>,
    /// Of the whole download.
    pub bytes: u64,
    /// What has to be free before it.
    pub needed: u64,
    pub seconds: u64,
}

impl LlmOffer {
    pub fn of(choice: &Choice) -> Self {
        let stage = StageId::of_build(choice.build);
        Self {
            card: choice.card.as_ref().map(|card| card.name.clone()),
            memory: choice.card.as_ref().map(|card| card.memory),
            build: choice.build,
            weak: choice.weak,
            bytes: download_bytes(stage),
            needed: disk_bytes(stage) + SPARE_BYTES,
            seconds: usual_seconds(&[stage]),
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct InstallPlan {
    /// What the server lacks, in the order it is made. Empty - everything of it the launcher makes is in place.
    pub stages: Vec<StageId>,
    pub seconds: u64,
    /// What these stages take of the disk.
    pub needed: u64,
    /// None - the geodata is installed.
    pub geodata: Option<Geodata>,
    pub closed: Option<InstallClosed>,
    /// None - it is installed, or this version of the project has no step for it.
    pub llm: Option<LlmOffer>,
    /// The same of the game; None also while a link leads to the folder of the player, whether there is a game or not.
    pub client: Option<ClientOffer>,
    pub voice: Option<VoiceOffer>,
}

/// The two stages of the database. One of the system is not touched, whether its step 02 has finished or not.
fn database_stages(root: &Path, log: Log) -> Vec<StageId> {
    if is_for_the_wizard(root, log) {
        return Vec::new();
    }
    let unfinished = matches!(schema(root, log), Schema::NoServer | Schema::NotFinished);
    let make = local_db::mark(root).map_or(unfinished, |mark| local_database_is_broken(root, mark));
    // Step 32 may take another port, and only step 02 tells it to the server; the tables it finds there are left alone.
    let fill = make || unfinished;
    [make.then_some(StageId::Database), fill.then_some(StageId::Schema)].into_iter().flatten().collect()
}

/// There is no server, and only the wizard can unpack one: the bots and the geodata have nowhere to go.
fn waits_for_the_wizard(root: &Path, log: Log) -> bool {
    is_for_the_wizard(root, log) && schema(root, log) == Schema::NoServer
}

fn install_closed(root: &Path, stages: &[StageId]) -> Option<InstallClosed> {
    if is_unfinished(root) {
        // The first one: the steps that would end the work on the world are those of two versions too.
        Some(InstallClosed::Unfinished)
    } else if repair_plan::pending(root).is_some() {
        Some(InstallClosed::HalfWorld)
    } else if stages.contains(&StageId::Database) && local_db::data_is_gone(root) {
        Some(InstallClosed::NoData)
    } else if stages.contains(&StageId::Core) && !path_fits(root) {
        Some(InstallClosed::Path)
    } else if !has_steps(root, stages) {
        Some(InstallClosed::NoStep)
    } else {
        None
    }
}

/// This version of the project has the files of the steps that make these stages.
pub fn has_steps(root: &Path, stages: &[StageId]) -> bool {
    runs_of(stages).iter().all(|run| root.join(run.step.file).is_file())
}

pub fn lacks(components: &[Component], id: &str) -> bool {
    components.iter().any(|one| one.id == id && one.state != Condition::Ok)
}

/// What the server lacks, and what lies in geodata_src when the geodata is not installed.
fn server_stages(root: &Path, components: &[Component], log: Log) -> (Vec<StageId>, Option<Geodata>) {
    let core = lacks(components, "core");
    let geodata = lacks(components, "geodata").then(|| match is_cut(root) {
        // Whatever the player has brought meanwhile: only step 36 takes its mark away.
        true => Geodata::Download,
        false => geodata_source(&root.join(GEODATA_SOURCE), geodata_source::downloads(root)),
    });
    let mut stages = Vec::new();
    stages.extend(core.then_some(StageId::Core));
    stages.extend(database_stages(root, log));
    if !waits_for_the_wizard(root, log) {
        stages.extend((core || lacks(components, "bots")).then_some(StageId::Bots));
        stages.extend((geodata == Some(Geodata::Zip)).then_some(StageId::Geodata));
        stages.extend((geodata == Some(Geodata::Download)).then_some(StageId::GeodataGet));
    }
    (stages, geodata)
}

/// Whether the launcher can set the bot AI model up here: the step is there and takes the build.
pub fn installs_the_model(root: &Path) -> bool {
    matches!(read_text(&root.join(STEP_LLM.file)), FileText::Text(text) if text.contains(LLM_STEP_WORD))
}

fn needed(stages: &[StageId]) -> u64 {
    stages.iter().map(|stage| disk_bytes(*stage)).sum()
}

/// `components` - of the same look; `choice` - by the video cards of this computer.
pub fn install_plan(root: &Path, components: &[Component], choice: &Choice, log: Log) -> InstallPlan {
    let (stages, geodata) = server_stages(root, components, log);
    let llm = (lacks(components, "llm") && installs_the_model(root)).then(|| LlmOffer::of(choice));
    InstallPlan {
        seconds: usual_seconds(&stages),
        needed: needed(&stages),
        closed: install_closed(root, &stages),
        stages,
        geodata,
        llm,
        client: client_plan::offer(root),
        voice: voice_plan::offer(root),
    }
}

/// The stages of the server in the order they are made.
const SERVER: [StageId; 6] =
    [StageId::Core, StageId::Database, StageId::Schema, StageId::Bots, StageId::Geodata, StageId::GeodataGet];

impl InstallPlan {
    /// And these stages of a work that broke off, though the folder looks whole without them: the log of a step may say "FINISHED" of the
    /// time before that work.
    pub fn with_left(self, root: &Path, left: &[StageId]) -> Self {
        if left.iter().all(|stage| self.stages.contains(stage)) {
            return self;
        }
        let stages: Vec<StageId> = SERVER.into_iter().filter(|stage| left.contains(stage) || self.stages.contains(stage)).collect();
        Self { seconds: usual_seconds(&stages), needed: needed(&stages), closed: install_closed(root, &stages), stages, ..self }
    }
}

/// What is left to make when the core is made: step 01 may have set the server aside, and all that was in it is missing now. What was
/// `planned` stays: the bots are built anew on a new core whatever their last build was, and the bots of the world, the bot AI model, the game
/// and the voice were asked for by the player.
pub fn rest_after_core(root: &Path, components: &[Component], log: Log, planned: &[StageId]) -> Result<Vec<StageId>, FailureKind> {
    if waits_for_the_wizard(root, log) {
        return Err(FailureKind::WizardDatabase);
    }
    let (missing, _) = server_stages(root, components, log);
    let of_geodata = |stage: &StageId| matches!(stage, StageId::Geodata | StageId::GeodataGet);
    // The player may have brought the archive meanwhile, or taken it away: one way to the geodata is enough, the one of now.
    let is_known = missing.iter().any(of_geodata);
    let mut stages = SERVER[1..].to_vec();
    stages.retain(|stage| missing.contains(stage) || (planned.contains(stage) && !(is_known && of_geodata(stage))));
    stages.extend(planned.iter().filter(|stage| **stage == StageId::Population || stage.is_aside()));
    Ok(stages)
}

/// The server can be built in this folder: the rule of step 01 (a space, a letter that is not English, Program Files).
pub fn path_fits(root: &Path) -> bool {
    let path = root.to_string_lossy();
    path.is_ascii() && !path.contains(char::is_whitespace) && !path.to_lowercase().contains(r"\program files")
}

/// The game server and the login server of any folder.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Servers {
    Down,
    Up,
    /// Windows did not say.
    Unknown,
}

pub fn servers(seen: &Observed) -> Servers {
    let (game, login) = running::servers(seen);
    let is = |activity: Activity| game.activity == activity || login.activity == activity;
    // Another program on the port of a server stands in no step's way, but it may be a server Windows does not show.
    let in_doubt = seen.processes.is_none() || seen.java.values().any(|java| *java == Java::Hidden);
    if is(Activity::Running) || is(Activity::Starting) || is(Activity::Stopping) || is(Activity::Silent) {
        Servers::Up
    } else if is(Activity::Unknown) || (is(Activity::Occupied) && in_doubt) {
        Servers::Unknown
    } else {
        Servers::Down
    }
}

/// Why neither the installation nor the update can be begun.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Closed {
    /// The servers work, and they cannot be put to sleep from here.
    World,
    Unknown,
    /// A step works in this folder.
    Busy,
    /// Step 08 works, and not for this launcher: the wizard has begun it, or a launcher that left no record. The world is open.
    LlmElsewhere,
    /// The same of step 37.
    ClientElsewhere,
    /// The same of step 25.
    VoiceElsewhere,
    /// Step 37 works in the folder of the player for this launcher (project_client.rs). The world is open too.
    OwnFolder,
    /// The project in this folder asks for a newer launcher (launcher_contract.rs). The world is open.
    OldLauncher,
}

impl Closed {
    /// A step works, whosever it is: there is nothing to do but to wait for its end.
    pub fn by_a_step(self) -> bool {
        matches!(self, Self::Busy | Self::LlmElsewhere | Self::ClientElsewhere | Self::VoiceElsewhere | Self::OwnFolder)
    }
}

/// `can_sleep` - the world of this folder can be put to sleep from here; `busy` - a step works; `aside` - only one that touches no server
/// does, and not for this launcher; `is_known` - this launcher knows how to work with this project.
pub fn closed(servers: Servers, can_sleep: bool, busy: bool, aside: Option<Stranger>, is_known: bool) -> Option<Closed> {
    match (busy, aside) {
        (true, _) | (false, Some(Stranger::Server)) => return Some(Closed::Busy),
        (false, Some(Stranger::Client)) => return Some(Closed::ClientElsewhere),
        (false, Some(Stranger::Llm)) => return Some(Closed::LlmElsewhere),
        (false, Some(Stranger::Voice)) => return Some(Closed::VoiceElsewhere),
        (false, None) => {}
    }
    // Before the world: it would be put to sleep in vain.
    if !is_known {
        return Some(Closed::OldLauncher);
    }
    match servers {
        Servers::Unknown => Some(Closed::Unknown),
        Servers::Up if !can_sleep => Some(Closed::World),
        _ => None,
    }
}

/// A press of the button against what the fresh check says. `sleep` - the player has agreed to put the world to sleep; `own_database` -
/// the folder has a database of its own (or a part of one), and a version without step 32 would leave it with a world that does not wake.
/// The bot AI model, the game and the voice touch no server: only another step stands in their way, or a launcher that is too old.
pub fn order(
    wish: Wish,
    sleep: bool,
    closed: Option<Closed>,
    needs_sleep: bool,
    own_database: bool,
    plan: &InstallPlan,
    folder: &Folder,
) -> Result<Order, FailureKind> {
    match closed {
        Some(closed) if closed.by_a_step() => return Err(FailureKind::Busy),
        Some(Closed::OldLauncher) => return Err(FailureKind::Closed),
        _ if wish.kind().is_aside() => {}
        Some(_) => return Err(FailureKind::Closed),
        None if needs_sleep && !sleep => return Err(FailureKind::Closed),
        None => {}
    }
    let (kind, asleep) = (wish.kind(), needs_sleep);
    let llm = plan.llm.as_ref().map(|offer| StageId::of_build(offer.build));
    let client = plan.client.as_ref().map(|_| StageId::Client);
    let voice = plan.voice.as_ref().map(|_| StageId::Voice);
    // The first of these is what the button is about; what else was ticked and is in place already is simply not made.
    let aside = |first: Option<StageId>, after: [Option<StageId>; 2]| {
        let stages: Vec<StageId> = [first.ok_or(FailureKind::Closed)?].into_iter().chain(after.into_iter().flatten()).collect();
        Ok(Order { kind, look: None, asleep: false, population: None, runs: runs_of(&stages) })
    };
    match wish {
        Wish::Install { .. } if plan.closed.is_some() || plan.stages.is_empty() => Err(FailureKind::Closed),
        Wish::Install { population: Some(waves), .. } if !waves.fits() => Err(FailureKind::Closed),
        Wish::Install { llm: with_llm, client: with_client, voice: with_voice, population } => {
            // The last ones: the server is ready by then, and the world is open beside them.
            let after = [llm.filter(|_| with_llm), client.filter(|_| with_client), voice.filter(|_| with_voice)];
            let of_server = plan.stages.iter().copied().chain(population.map(|_| StageId::Population));
            let stages: Vec<StageId> = of_server.chain(after.into_iter().flatten()).collect();
            Ok(Order { kind, look: None, asleep, population, runs: runs_with(&stages, population) })
        }
        Wish::Llm { client: with_client, voice: with_voice } => {
            aside(llm, [client.filter(|_| with_client), voice.filter(|_| with_voice)])
        }
        Wish::Client { voice: with_voice } => aside(client, [voice.filter(|_| with_voice), None]),
        Wish::Voice => aside(voice, [None, None]),
        // Of two versions and in the middle of another world at once: the files come first, or neither could ever go on.
        Wish::Update(_) | Wish::Switch(_) if plan.closed == Some(InstallClosed::HalfWorld) => Err(FailureKind::Closed),
        Wish::Update(_) | Wish::Switch(_) => {
            let branch = match (wish, folder) {
                (Wish::Switch(to), Folder::Git { branch, channel: true, .. }) if branch != to.branch() => to.branch(),
                (Wish::Update(_), Folder::Git { branch, channel: true, .. }) => branch.as_str(),
                (Wish::Update(Some(picked)), Folder::Zip) => picked.branch(),
                _ => return Err(FailureKind::Closed),
            };
            let look = Some(NewVersion { branch: branch.to_string(), own_database, other_channel: matches!(wish, Wish::Switch(_)) });
            Ok(Order { kind, look, asleep, population: None, runs: vec![update_to(branch)] })
        }
    }
}

/// A step of this folder that works, and not for this launcher. Of two at once the greater one matters.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub enum Stranger {
    /// Step 25 alone: the voice is turned on only after it.
    Voice,
    /// Step 08: the game goes on beside it.
    Llm,
    /// Step 37: the world goes on beside it.
    Client,
    /// It changes the server.
    Server,
}

/// Which step of this folder these command lines run: from a window of the wizard, or left by a launcher that was closed. Steps 01 and
/// 06 have no locks, and neither have steps 08 and 25 older than the launcher, so there is no other way to know.
pub fn a_step_runs(lines: &[String], root: &Path) -> Option<Stranger> {
    let runs = |file: &str| runs_file(lines, root, file);
    if FILES.into_iter().any(runs) {
        return Some(Stranger::Server);
    }
    let aside = [(&STEP_CLIENT, Stranger::Client), (&STEP_LLM, Stranger::Llm), (&STEP_VOICE, Stranger::Voice)];
    aside.into_iter().find(|(step, _)| runs(step.file)).map(|(_, step)| step)
}

/// One of these command lines runs this very step of this folder.
pub fn runs_file(lines: &[String], root: &Path, file: &str) -> bool {
    let file = plain_path(&root.join(file).to_string_lossy());
    lines.iter().any(|line| plain_path(line).contains(&file))
}
