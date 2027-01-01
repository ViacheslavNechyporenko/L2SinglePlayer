// wake_world and play on a complete project in a temporary folder. Windows is a stand-in: it counts the starts and starts nothing.

use std::collections::HashMap;
use std::ffi::OsStr;
use std::fs;
use std::io;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use super::state_tests::{installed, BIG_MODEL_FILE, BIG_SWITCH, NEW_START_LLM, START_LLM};
use super::step_lock_tests::{hold, BUILD, UPDATE};
use super::video_card_tests::{card, NVIDIA};
use super::TempDir;
use windows::Win32::Foundation::ERROR_CANCELLED;

use crate::folder_processes::Process;
use crate::health::Health;
use crate::hidden_step::{End, Going, Identity, Sought, Step};
use crate::launch::{missing_files, START_FILES};
use crate::launcher_contract;
use crate::local_http::{Answer, HttpError, Request};
use crate::memory::{Program, GB};
use crate::outside::Outside;
use crate::project::{Inspector, ProjectState};
use crate::running::{Activity, Java, Observed};
use crate::setup_plan::Run;
use crate::state::Places;
use crate::step_tree::Tree;
use crate::update_check::ProgramEnd;
use crate::verdict::{Action, World};
use crate::video_card::Card;
use crate::win_memory::Memory;

const GAME_LINE: &str = r#""C:\L2\tools\jdk-27+35\bin\java.exe" -Xmx8g -jar ..\libs\GameServer.jar"#;
const LOGIN_LINE: &str = r#""C:\L2\tools\jdk-27+35\bin\java.exe" -Xmx256m -jar ..\libs\LoginServer.jar"#;

/// The java.exe with their command lines and the listeners, both by pid.
type Seen = (&'static [(u32, &'static str)], &'static [(u16, u32)]);
/// What a step of the setup does here.
type StepStub = Box<dyn Fn(&Path, &Step) -> io::Result<End> + Send + Sync>;
/// What the web server of the game server answers here.
type ApiStub = Box<dyn Fn(&Request) -> Result<Answer, HttpError> + Send + Sync>;

/// The servers, the models and the consoles of the computer, and what comes of an order to end one.
type ListStub = Box<dyn Fn() -> io::Result<Vec<Process>> + Send + Sync>;
type EndStub = Box<dyn Fn(&Process) -> io::Result<()> + Send + Sync>;

/// What Windows tells besides the scene.
type MoreStub = Box<dyn Fn(&mut Observed) + Send + Sync>;

/// What a step of the installation does here: the folder, the step and the file of its screen.
type GoStub = Box<dyn Fn(&Path, &Run, &Path) -> io::Result<Box<dyn Going>> + Send + Sync>;
/// A step another launcher has started; None - it works no more.
type FindStub = Box<dyn Fn(Identity) -> Sought + Send + Sync>;
/// What git says to its arguments; true - it is asked about the project folder.
type GitStub = Box<dyn Fn(bool, &[&str]) -> ProgramEnd + Send + Sync>;
type CurlStub = Box<dyn Fn(&[&str]) -> ProgramEnd + Send + Sync>;

/// What Windows says to the start of one file without a window.
type HiddenStub = Box<dyn Fn(&Path, &str) -> io::Result<()> + Send + Sync>;
/// What happens while the launcher waits between the two servers. The time itself is not waited for.
type PauseStub = Box<dyn Fn(Duration) + Send + Sync>;

/// The folder the player shows when he is asked for one; the call lasts as long as the window is open.
type PickStub = Box<dyn Fn() -> Option<PathBuf> + Send + Sync>;

/// What happens in the check right when it asks for the free space.
type SpaceStub = Box<dyn Fn() + Send + Sync>;
/// One blow at the processes of a step the player has stopped.
type TreeStub = Box<dyn Fn(&mut Tree) -> io::Result<bool> + Send + Sync>;
/// The start file of the voice helper.
type VoiceStub = Box<dyn Fn(&Path) -> io::Result<Box<dyn Going>> + Send + Sync>;

/// The port of the pages in the settings of the bots.
pub const MAP_PORT: u16 = 8787;

/// What runs on the computer of the test. The database always does.
#[derive(Clone, Copy, PartialEq)]
pub enum Scene {
    Nothing,
    LoginAlone,
    GameLoads,
    /// Another process of the game server than the one that worked.
    AnotherGameLoads,
    Works,
    WorksWithModels,
    /// The world sleeps, the models do not.
    ModelsAlone,
    /// The pages are on their port: of the game server, of another program, of another java.
    WorksWithPages,
    PagesTaken,
    /// The process of the login server keeps the port of the pages.
    PagesOfTheNeighbour,
    /// Another program on the port of the game.
    GamePortTaken,
    /// Windows did not give the list of processes.
    Dark,
}

pub struct FakeWindows {
    scene: Mutex<Scene>,
    /// What begins right after the next look.
    then: Mutex<Option<Scene>>,
    pub refuse: AtomicBool,
    wakes: AtomicUsize,
    plays: AtomicUsize,
    folder: Mutex<PathBuf>,
    pub computer: Mutex<Option<Memory>>,
    pub programs: Mutex<Vec<Program>>,
    /// How many times the list of programs was asked for.
    pub looks: AtomicUsize,
    pub step: Mutex<Arc<StepStub>>,
    pub steps: Mutex<Vec<Step>>,
    pub opened: Mutex<Vec<String>>,
    /// What the web server of the game server answers; nobody is there unless a test says so.
    pub api: Mutex<Arc<ApiStub>>,
    /// Every request that went to it.
    pub requests: Mutex<Vec<Request>>,
    more: Mutex<Arc<MoreStub>>,
    list: Mutex<Arc<ListStub>>,
    end: Mutex<Arc<EndStub>>,
    /// When the processes were started; Windows does not tell it of the others.
    pub created: Mutex<HashMap<u32, u64>>,
    go: Mutex<Arc<GoStub>>,
    /// The steps of the installation and of the update that were started.
    pub runs: Mutex<Vec<Run>>,
    /// The command lines of the powershell.exe; None - Windows does not tell.
    pub powershells: Mutex<Option<Vec<String>>>,
    /// How many times they were asked for.
    pub powershells_asked: AtomicUsize,
    find: Mutex<Arc<FindStub>>,
    git: Mutex<Arc<GitStub>>,
    curl: Mutex<Arc<CurlStub>>,
    /// None - Windows does not tell.
    pub cards: Mutex<Option<Vec<Card>>>,
    cards_asked: AtomicUsize,
    /// The steps with the rights of the administrator: nobody gives them unless a test says so.
    administrator: Mutex<Arc<StepStub>>,
    pub raised: Mutex<Vec<Step>>,
    /// They take longer than their usual time.
    pub late: AtomicBool,
    pick: Mutex<Arc<PickStub>>,
    pub free: Mutex<Option<u64>>,
    space: Mutex<Arc<SpaceStub>>,
    hide: Mutex<Arc<HiddenStub>>,
    pause: Mutex<Arc<PauseStub>>,
    /// The parts of a start without windows in their order: the files, the pauses and the steps of the setup.
    pub parts: Mutex<Vec<String>>,
    /// The folders a guard was left in.
    pub guards: Mutex<Vec<PathBuf>>,
    tree: Mutex<Arc<TreeStub>>,
    voice: Mutex<Arc<VoiceStub>>,
    /// The launcher has the rights of the administrator.
    pub has_rights: AtomicBool,
}

/// What Windows says when the player answers "no" to its question about the rights.
/// Every update asks GitHub for the number of its launcher first: here the branch has none.
fn no_contract(args: &[&str]) -> ProgramEnd {
    let url = args.last().unwrap();
    assert!(url.starts_with(launcher_contract::OF_BRANCH), "no test asked curl: {url}");
    ProgramEnd::Code { code: 0, out: "\n404".into(), err: String::new() }
}

pub fn no_rights() -> io::Error {
    io::Error::from_raw_os_error(ERROR_CANCELLED.0 as i32)
}

impl FakeWindows {
    pub fn new(scene: Scene) -> Arc<Self> {
        Arc::new(Self {
            scene: Mutex::new(scene),
            then: Mutex::default(),
            refuse: AtomicBool::new(false),
            wakes: AtomicUsize::new(0),
            plays: AtomicUsize::new(0),
            folder: Mutex::default(),
            computer: Mutex::new(Some(Memory { total: 64 * GB, free: 50 * GB })),
            programs: Mutex::default(),
            looks: AtomicUsize::new(0),
            step: Mutex::new(Arc::new(Box::new(|_, _| Ok(End::Code(0))))),
            steps: Mutex::default(),
            opened: Mutex::default(),
            api: Mutex::new(Arc::new(Box::new(|_| Err(HttpError::Refused)))),
            requests: Mutex::default(),
            more: Mutex::new(Arc::new(Box::new(|_| {}))),
            list: Mutex::new(Arc::new(Box::new(|| Ok(Vec::new())))),
            end: Mutex::new(Arc::new(Box::new(|_| panic!("no test asked to end a process")))),
            created: Mutex::default(),
            go: Mutex::new(Arc::new(Box::new(|_, _, _| panic!("no test asked to start a step")))),
            runs: Mutex::default(),
            powershells: Mutex::new(Some(Vec::new())),
            powershells_asked: AtomicUsize::new(0),
            find: Mutex::new(Arc::new(Box::new(|_| Sought::Gone))),
            git: Mutex::new(Arc::new(Box::new(|_, _| panic!("no test asked git")))),
            curl: Mutex::new(Arc::new(Box::new(no_contract))),
            cards: Mutex::new(Some(vec![card("GeForce", NVIDIA, 8 * GB)])),
            cards_asked: AtomicUsize::new(0),
            administrator: Mutex::new(Arc::new(Box::new(|_, _| Err(no_rights())))),
            raised: Mutex::default(),
            late: AtomicBool::new(false),
            pick: Mutex::new(Arc::new(Box::new(|| panic!("no test asked for a folder")))),
            free: Mutex::new(Some(100 * GB)),
            space: Mutex::new(Arc::new(Box::new(|| {}))),
            hide: Mutex::new(Arc::new(Box::new(|_, _| Ok(())))),
            pause: Mutex::new(Arc::new(Box::new(|_| {}))),
            parts: Mutex::default(),
            guards: Mutex::default(),
            tree: Mutex::new(Arc::new(Box::new(|_| panic!("no test asked to end a step")))),
            voice: Mutex::new(Arc::new(Box::new(|_| panic!("no test asked for the voice")))),
            has_rights: AtomicBool::new(false),
        })
    }

    pub fn tree_ends(&self, what: impl Fn(&mut Tree) -> io::Result<bool> + Send + Sync + 'static) {
        *self.tree.lock().unwrap() = Arc::new(Box::new(what));
    }

    pub fn space_is_asked(&self, what: impl Fn() + Send + Sync + 'static) {
        *self.space.lock().unwrap() = Arc::new(Box::new(what));
    }

    pub fn voice_does(&self, what: impl Fn(&Path) -> io::Result<Box<dyn Going>> + Send + Sync + 'static) {
        *self.voice.lock().unwrap() = Arc::new(Box::new(what));
    }

    pub fn hidden_does(&self, what: impl Fn(&Path, &str) -> io::Result<()> + Send + Sync + 'static) {
        *self.hide.lock().unwrap() = Arc::new(Box::new(what));
    }

    pub fn pause_does(&self, what: impl Fn(Duration) + Send + Sync + 'static) {
        *self.pause.lock().unwrap() = Arc::new(Box::new(what));
    }

    pub fn parts(&self) -> Vec<String> {
        self.parts.lock().unwrap().clone()
    }

    pub fn administrator_does(&self, what: impl Fn(&Path, &Step) -> io::Result<End> + Send + Sync + 'static) {
        *self.administrator.lock().unwrap() = Arc::new(Box::new(what));
    }

    pub fn picks(&self, what: impl Fn() -> Option<PathBuf> + Send + Sync + 'static) {
        *self.pick.lock().unwrap() = Arc::new(Box::new(what));
    }

    pub fn goes(&self, what: impl Fn(&Path, &Run, &Path) -> io::Result<Box<dyn Going>> + Send + Sync + 'static) {
        *self.go.lock().unwrap() = Arc::new(Box::new(what));
    }

    pub fn finds(&self, what: impl Fn(Identity) -> Sought + Send + Sync + 'static) {
        *self.find.lock().unwrap() = Arc::new(Box::new(what));
    }

    pub fn git_says(&self, what: impl Fn(bool, &[&str]) -> ProgramEnd + Send + Sync + 'static) {
        *self.git.lock().unwrap() = Arc::new(Box::new(what));
    }

    pub fn curl_says(&self, what: impl Fn(&[&str]) -> ProgramEnd + Send + Sync + 'static) {
        *self.curl.lock().unwrap() = Arc::new(Box::new(what));
    }

    pub fn also_tells(&self, what: impl Fn(&mut Observed) + Send + Sync + 'static) {
        *self.more.lock().unwrap() = Arc::new(Box::new(what));
    }

    pub fn lists(&self, what: impl Fn() -> io::Result<Vec<Process>> + Send + Sync + 'static) {
        *self.list.lock().unwrap() = Arc::new(Box::new(what));
    }

    pub fn end_does(&self, what: impl Fn(&Process) -> io::Result<()> + Send + Sync + 'static) {
        *self.end.lock().unwrap() = Arc::new(Box::new(what));
    }

    pub fn api_does(&self, what: impl Fn(&Request) -> Result<Answer, HttpError> + Send + Sync + 'static) {
        *self.api.lock().unwrap() = Arc::new(Box::new(what));
    }

    pub fn step_does(&self, what: impl Fn(&Path, &Step) -> io::Result<End> + Send + Sync + 'static) {
        *self.step.lock().unwrap() = Arc::new(Box::new(what));
    }

    /// What begins right after the next look at the servers.
    pub fn then(&self, scene: Scene) {
        *self.then.lock().unwrap() = Some(scene);
    }

    pub fn now(&self, scene: Scene) {
        *self.scene.lock().unwrap() = scene;
    }

    /// (the world, the game)
    pub fn starts(&self) -> (usize, usize) {
        (self.wakes.load(Ordering::SeqCst), self.plays.load(Ordering::SeqCst))
    }

    pub fn times_cards_asked(&self) -> usize {
        self.cards_asked.load(Ordering::SeqCst)
    }

    fn start(&self, counter: &AtomicUsize, root: &Path) -> io::Result<()> {
        // Time enough for a second click to come.
        std::thread::sleep(Duration::from_millis(50));
        if self.refuse.load(Ordering::SeqCst) {
            return Err(io::Error::from_raw_os_error(2));
        }
        *self.folder.lock().unwrap() = root.to_path_buf();
        counter.fetch_add(1, Ordering::SeqCst);
        Ok(())
    }
}

impl Outside for Arc<FakeWindows> {
    fn places(&self, root: &Path) -> Places {
        Places { root: root.to_path_buf(), hosts: root.join("hosts") }
    }

    fn observe(&self) -> Observed {
        const DATABASE: u16 = 3306;
        let scene = *self.scene.lock().unwrap();
        if let Some(next) = self.then.lock().unwrap().take() {
            self.now(next);
        }
        let (java, listeners): Seen = match scene {
            Scene::Nothing => (&[], &[(DATABASE, 4)]),
            Scene::LoginAlone => (&[(2, LOGIN_LINE)], &[(DATABASE, 4), (2106, 2)]),
            Scene::GameLoads => (&[(1, GAME_LINE), (2, LOGIN_LINE)], &[(DATABASE, 4), (2106, 2)]),
            Scene::AnotherGameLoads => (&[(7, GAME_LINE), (2, LOGIN_LINE)], &[(DATABASE, 4), (2106, 2)]),
            Scene::Works => (&[(1, GAME_LINE), (2, LOGIN_LINE)], &[(DATABASE, 4), (2106, 2), (7777, 1)]),
            Scene::WorksWithModels => (
                &[(1, GAME_LINE), (2, LOGIN_LINE)],
                &[(DATABASE, 4), (2106, 2), (7777, 1), (8080, 5), (8081, 6)],
            ),
            Scene::ModelsAlone => (&[], &[(DATABASE, 4), (8080, 5), (8081, 6)]),
            Scene::WorksWithPages => {
                (&[(1, GAME_LINE), (2, LOGIN_LINE)], &[(DATABASE, 4), (2106, 2), (7777, 1), (MAP_PORT, 1)])
            }
            Scene::PagesTaken => (&[(1, GAME_LINE), (2, LOGIN_LINE)], &[(DATABASE, 4), (2106, 2), (7777, 1), (MAP_PORT, 9)]),
            Scene::PagesOfTheNeighbour => {
                (&[(1, GAME_LINE), (2, LOGIN_LINE)], &[(DATABASE, 4), (2106, 2), (7777, 1), (MAP_PORT, 2)])
            }
            Scene::GamePortTaken => (&[], &[(DATABASE, 4), (7777, 9)]),
            Scene::Dark => return Observed::default(),
        };
        let others = [(4, "mariadbd.exe"), (5, "llama-server.exe"), (6, "llama-server.exe"), (9, "other.exe")];
        let names = java.iter().map(|(pid, _)| (*pid, "java.exe")).chain(others);
        let mut seen = Observed {
            listeners_v4: Some(listeners.to_vec()),
            listeners_v6: Some(Vec::new()),
            processes: Some(names.map(|(pid, name)| (pid, name.to_string())).collect::<HashMap<_, _>>()),
            java: java.iter().map(|(pid, line)| (*pid, Java::Line(line.to_string()))).collect(),
            ..Observed::default()
        };
        let more = self.more.lock().unwrap().clone();
        more(&mut seen);
        seen
    }

    fn health(&self, port: u16) -> Health {
        if port == 8080 {
            Health::Ready
        } else {
            Health::Loading
        }
    }

    fn wake(&self, root: &Path) -> io::Result<()> {
        self.start(&self.wakes, root)
    }

    fn start_hidden(&self, root: &Path, file: &str) -> io::Result<()> {
        self.parts.lock().unwrap().push(file.to_string());
        let stub = self.hide.lock().unwrap().clone();
        stub(root, file)
    }

    fn pause(&self, time: Duration) {
        self.parts.lock().unwrap().push(format!("{} s", time.as_secs()));
        let stub = self.pause.lock().unwrap().clone();
        stub(time);
    }

    fn play(&self, root: &Path) -> io::Result<()> {
        self.start(&self.plays, root)
    }

    fn memory(&self) -> Option<Memory> {
        *self.computer.lock().unwrap()
    }

    fn video_cards(&self) -> Option<Vec<Card>> {
        self.cards_asked.fetch_add(1, Ordering::SeqCst);
        self.cards.lock().unwrap().clone()
    }

    fn programs(&self) -> Vec<Program> {
        self.looks.fetch_add(1, Ordering::SeqCst);
        self.programs.lock().unwrap().clone()
    }

    fn run_step(&self, root: &Path, step: &Step) -> io::Result<End> {
        self.steps.lock().unwrap().push(step.clone());
        self.parts.lock().unwrap().push(format!("{} {}", step.file, step.args.join(" ")));
        let stub = self.step.lock().unwrap().clone();
        stub(root, step)
    }

    fn run_as_administrator(&self, root: &Path, step: &Step, late: &dyn Fn()) -> io::Result<End> {
        self.raised.lock().unwrap().push(step.clone());
        if self.late.load(Ordering::SeqCst) {
            late();
        }
        let stub = self.administrator.lock().unwrap().clone();
        stub(root, step)
    }

    fn pick_folder(&self) -> io::Result<Option<PathBuf>> {
        let stub = self.pick.lock().unwrap().clone();
        Ok(stub())
    }

    fn free_space(&self, _folder: &Path) -> Option<u64> {
        let stub = self.space.lock().unwrap().clone();
        stub();
        *self.free.lock().unwrap()
    }

    fn start_step(&self, root: &Path, run: &Run, screen: &Path) -> io::Result<Box<dyn Going>> {
        self.runs.lock().unwrap().push(run.clone());
        let stub = self.go.lock().unwrap().clone();
        stub(root, run, screen)
    }

    fn find_step(&self, identity: Identity) -> Sought {
        let stub = self.find.lock().unwrap().clone();
        stub(identity)
    }

    fn powershells(&self) -> io::Result<Vec<String>> {
        self.powershells_asked.fetch_add(1, Ordering::SeqCst);
        self.powershells.lock().unwrap().clone().ok_or_else(|| io::Error::from_raw_os_error(5))
    }

    fn git(&self, _root: &Path, inside: bool, args: &[&str]) -> ProgramEnd {
        let stub = self.git.lock().unwrap().clone();
        stub(inside, args)
    }

    fn curl(&self, args: &[&str]) -> ProgramEnd {
        let stub = self.curl.lock().unwrap().clone();
        stub(args)
    }

    fn open(&self, target: &OsStr) -> io::Result<()> {
        if self.refuse.load(Ordering::SeqCst) {
            return Err(io::Error::from_raw_os_error(2));
        }
        self.opened.lock().unwrap().push(target.to_string_lossy().into_owned());
        Ok(())
    }

    fn module_api(&self, request: &Request) -> Result<Answer, HttpError> {
        self.requests.lock().unwrap().push(request.clone());
        let stub = self.api.lock().unwrap().clone();
        stub(request)
    }

    fn folder_processes(&self) -> io::Result<Vec<Process>> {
        let stub = self.list.lock().unwrap().clone();
        stub()
    }

    fn process_created(&self, pid: u32) -> Option<u64> {
        self.created.lock().unwrap().get(&pid).copied()
    }

    fn end_process(&self, process: &Process) -> io::Result<()> {
        let stub = self.end.lock().unwrap().clone();
        stub(process)
    }

    fn end_tree(&self, tree: &mut Tree) -> io::Result<bool> {
        let stub = self.tree.lock().unwrap().clone();
        stub(tree)
    }

    fn start_voice(&self, root: &Path) -> io::Result<Box<dyn Going>> {
        let stub = self.voice.lock().unwrap().clone();
        stub(root)
    }

    fn is_administrator(&self) -> bool {
        self.has_rights.load(Ordering::SeqCst)
    }

    fn leave_guard(&self, root: &Path) -> io::Result<()> {
        self.guards.lock().unwrap().push(root.to_path_buf());
        Ok(())
    }
}

/// The steps the launcher runs for the installation and for the update. One that is there stays: the build record knows what is in it.
pub fn steps(temp: &TempDir) {
    for step in ["01_setup", "32_local_db", "02_database", "09_build_bots", "06_geodata", "23_update", "08_llm", "35_world_reset"] {
        let file = format!(r"setup\{step}.ps1");
        if !temp.path().join(&file).exists() {
            // The launcher offers the model only where step 08 takes the build.
            temp.file(&file, if step == "08_llm" { "param([string]$Build = 'auto')\r\n" } else { "" });
        }
    }
}

/// Installed, with the files that start the world.
pub fn project() -> TempDir {
    let temp = installed();
    steps(&temp);
    for file in START_FILES {
        temp.file(file, "");
    }
    temp
}

pub fn inspector(temp: &TempDir, windows: &Arc<FakeWindows>) -> Arc<Inspector> {
    Arc::new(Inspector::new("0", Some(temp.path().to_path_buf()), PathBuf::new(), windows.clone()))
}

pub fn brief(state: &ProjectState) -> (World, Option<Action>) {
    (state.verdict.world, state.verdict.action)
}

#[test]
fn two_clicks_start_one_world() {
    let temp = project();
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    assert_eq!(brief(&inspector.inspect()), (World::Ready, Some(Action::Wake)));
    let clicks: Vec<_> = (0..2)
        .map(|_| {
            let inspector = inspector.clone();
            std::thread::spawn(move || inspector.wake_world(false, true).unwrap())
        })
        .collect();
    for click in clicks {
        assert_eq!(brief(&click.join().unwrap()), (World::Starting, None));
    }
    assert_eq!(windows.starts(), (1, 0));
    assert_eq!(*windows.folder.lock().unwrap(), temp.path());
    // Not a process yet, and still the world is on its way: no second start, and the window asks before it closes.
    assert_eq!(brief(&inspector.wake_world(false, true).unwrap()), (World::Starting, None));
    assert!(inspector.world_lives());
    for scene in [Scene::LoginAlone, Scene::GameLoads] {
        windows.now(scene);
        assert_eq!(brief(&inspector.wake_world(false, true).unwrap()), (World::Starting, None));
    }
    windows.now(Scene::Works);
    assert_eq!(brief(&inspector.wake_world(false, true).unwrap()), (World::Running, Some(Action::Play)));
    assert_eq!(windows.starts(), (1, 0));
}

#[test]
fn the_world_did_not_wake() {
    let temp = project();
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    inspector.wake_world(false, true).unwrap();
    windows.now(Scene::GameLoads);
    assert!(!inspector.inspect().verdict.wake_failed);
    // The game server has closed, its neighbour stays.
    windows.now(Scene::LoginAlone);
    let state = inspector.inspect();
    assert_eq!((brief(&state), state.verdict.wake_failed), ((World::GameStopped, None), true));
    windows.now(Scene::Nothing);
    let state = inspector.inspect();
    assert_eq!((brief(&state), state.verdict.wake_failed), ((World::Ready, Some(Action::Wake)), true));
    assert!(!inspector.world_lives());
    // Once more.
    let state = inspector.wake_world(false, true).unwrap();
    assert_eq!((brief(&state), state.verdict.wake_failed), ((World::Starting, None), false));
    assert_eq!(windows.starts(), (2, 0));
}

#[test]
fn nothing_starts_when_the_fresh_check_forbids_it() {
    let windows = FakeWindows::new(Scene::Nothing);
    for (file, world, action) in [
        (r"setup\logs\09_build_bots.log", World::Blocked, Some(Action::Install)),
        (START_FILES[1], World::NoStartFile, None),
        (r"setup\01_setup.ps1", World::NoRoot, None),
    ] {
        let temp = project();
        let inspector = inspector(&temp, &windows);
        assert_eq!(inspector.inspect().verdict.action, Some(Action::Wake));
        // Gone after the page was drawn.
        fs::remove_file(temp.path().join(file)).unwrap();
        assert_eq!(brief(&inspector.wake_world(false, true).unwrap()), (world, action));
        assert_eq!(brief(&inspector.play().unwrap()), (world, action));
    }
    // The other button than the one that is open.
    let temp = project();
    let inspector = inspector(&temp, &windows);
    inspector.play().unwrap();
    windows.now(Scene::Works);
    inspector.wake_world(false, true).unwrap();
    assert_eq!(windows.starts(), (0, 0));
}

/// Without the game or without its line in hosts the world wakes all the same; only "Play" waits for them.
#[test]
fn the_world_wakes_without_the_game() {
    for file in [r"client\system\l2.exe", "hosts"] {
        let temp = project();
        let path = temp.path().join(file);
        let before = fs::read(&path).unwrap();
        fs::remove_file(&path).unwrap();
        let windows = FakeWindows::new(Scene::Nothing);
        let inspector = inspector(&temp, &windows);
        assert_eq!(brief(&inspector.inspect()), (World::Ready, Some(Action::Wake)), "{file}");
        assert_eq!(brief(&inspector.wake_world(false, true).unwrap()), (World::Starting, None), "{file}");
        assert_eq!(windows.starts(), (1, 0), "{file}");
        windows.now(Scene::Works);
        assert_eq!(brief(&inspector.play().unwrap()), (World::Running, None), "{file}");
        assert_eq!(windows.starts(), (1, 0), "{file}");
        // The wizard has set it up while the world works.
        fs::write(&path, before).unwrap();
        assert_eq!(brief(&inspector.play().unwrap()), (World::Running, Some(Action::Play)), "{file}");
        assert_eq!(windows.starts(), (1, 1), "{file}");
    }
}

#[test]
fn windows_refuses() {
    let temp = project();
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    windows.refuse.store(true, Ordering::SeqCst);
    let error = inspector.wake_world(false, true).unwrap_err();
    assert!(error.contains("os error 2"), "{error}");
    // Nothing is remembered of a start that did not happen.
    let state = inspector.inspect();
    assert_eq!((brief(&state), state.verdict.wake_failed), ((World::Ready, Some(Action::Wake)), false));
    windows.now(Scene::Works);
    assert!(inspector.play().is_err());
    assert_eq!(windows.starts(), (0, 0));
}

#[test]
fn the_game_opens_in_a_world_that_works() {
    let temp = project();
    temp.file(r"llm\models\Qwen3-8B-Q4_K_M.gguf", "");
    let windows = FakeWindows::new(Scene::WorksWithModels);
    let state = inspector(&temp, &windows).play().unwrap();
    assert_eq!(brief(&state), (World::Running, Some(Action::Play)));
    assert_eq!(windows.starts(), (0, 1));
    let (chat, memory) = (&state.running.chat_model, &state.running.memory_model);
    assert_eq!((chat.service.activity, chat.installed), (Activity::Running, true));
    assert_eq!((memory.service.activity, memory.installed), (Activity::Starting, true));
}

/// A world started by hand: the window asks before it closes, for the login server alone too.
#[test]
fn the_window_asks_while_a_server_works() {
    let temp = project();
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    for (scene, lives) in [
        (Scene::Nothing, false),
        (Scene::LoginAlone, true),
        (Scene::GameLoads, true),
        (Scene::Works, true),
        (Scene::Nothing, false),
    ] {
        windows.now(scene);
        assert_eq!(inspector.world_lives(), lives);
    }
}

#[test]
fn start_files() {
    let temp = TempDir::new();
    assert_eq!(missing_files(temp.path()), START_FILES);
    temp.file(START_FILES[0], "");
    temp.file(START_FILES[2], "");
    assert_eq!(missing_files(temp.path()), [START_FILES[1]]);
}

/// The server comes up between the check and the start, for example by a double click on the start file.
#[test]
fn the_last_look_before_the_start() {
    let temp = project();
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    for (scene, world) in [(Scene::GameLoads, World::Starting), (Scene::LoginAlone, World::GameStopped)] {
        windows.now(Scene::Nothing);
        *windows.then.lock().unwrap() = Some(scene);
        let state = inspector.wake_world(false, true).unwrap();
        assert_eq!((brief(&state), state.verdict.wake_failed), ((world, None), false));
    }
    // Nothing was remembered as a start of ours.
    windows.now(Scene::Nothing);
    assert_eq!(brief(&inspector.inspect()), (World::Ready, Some(Action::Wake)));
    assert_eq!(windows.starts(), (0, 0));
}

#[test]
fn the_world_falls_asleep() {
    let temp = project();
    let windows = FakeWindows::new(Scene::Works);
    let inspector = inspector(&temp, &windows);
    assert_eq!(brief(&inspector.inspect()), (World::Running, Some(Action::Play)));
    // The port is closed, the same process is still there.
    windows.now(Scene::GameLoads);
    let state = inspector.wake_world(false, true).unwrap();
    assert_eq!((brief(&state), state.running.game_server.activity), ((World::Stopping, None), Activity::Stopping));
    assert!(inspector.world_lives());
    // It restarts itself: another process, a usual start.
    windows.now(Scene::AnotherGameLoads);
    assert_eq!(brief(&inspector.inspect()), (World::Starting, None));
    windows.now(Scene::Nothing);
    let state = inspector.inspect();
    assert_eq!((brief(&state), state.verdict.wake_failed), ((World::Ready, Some(Action::Wake)), false));
    assert_eq!(windows.starts(), (0, 0));
}

/// Opened while the world already falls asleep, the launcher cannot tell it from a start.
#[test]
fn opened_in_the_middle_of_the_stop() {
    let temp = project();
    let windows = FakeWindows::new(Scene::GameLoads);
    assert_eq!(brief(&inspector(&temp, &windows).inspect()), (World::Starting, None));
}

#[test]
fn no_start_during_an_update_or_a_build() {
    let temp = project();
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    for name in [UPDATE, BUILD] {
        let step = hold(&temp.file(name, ""));
        assert_eq!(brief(&inspector.wake_world(false, true).unwrap()), (World::Updating, None));
        // A world that works says so first.
        windows.now(Scene::Works);
        assert_eq!(brief(&inspector.inspect()), (World::Running, Some(Action::Play)));
        windows.now(Scene::Nothing);
        drop(step);
        assert_eq!(brief(&inspector.inspect()), (World::Ready, Some(Action::Wake)));
    }
    assert_eq!(windows.starts(), (0, 0));
}

/// The 8B model that start_llm.bat will not start is "switched off" while it is not seen at work (memory_tests: its memory).
#[test]
fn the_big_model_switched_off() {
    let temp = project();
    temp.file(BIG_MODEL_FILE, "");
    temp.file(START_LLM, NEW_START_LLM);
    let windows = FakeWindows::new(Scene::Nothing);
    let look = || {
        let state = inspector(&temp, &windows).inspect();
        let json = serde_json::to_value(&state).unwrap();
        let memory = &state.running.memory_model;
        assert_eq!(json["running"]["memoryModel"]["switchedOff"], memory.switched_off);
        assert!(!state.running.chat_model.switched_off);
        (memory.service.activity, memory.installed, memory.switched_off)
    };
    assert_eq!(look(), (Activity::Stopped, true, true));
    // Started by hand all the same: it is seen at work.
    windows.now(Scene::ModelsAlone);
    assert_eq!(look(), (Activity::Starting, true, false));
    windows.now(Scene::Nothing);
    temp.file(BIG_SWITCH, "");
    assert_eq!(look(), (Activity::Stopped, true, false));
}
