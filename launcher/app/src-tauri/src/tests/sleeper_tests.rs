// The commands of the sleep on a computer made here: its processes, its ports and the pages of its game server. Nothing real is seen or
// ended. The computer itself keeps the invariant of the order: it refuses to be told to end anything else while a game server of the
// folder is there.

use std::fs;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use serde_json::{json, Value};

use super::folder_processes_tests::{process, window};
use super::start_tests::{inspector, project, FakeWindows, Scene, MAP_PORT};
use super::TempDir;
use crate::folder_processes::Process;
use crate::hidden_step::End;
use crate::local_http::{Answer, HttpError, Request};
use crate::pages::LIFE_INI;
use crate::project::{Inspector, ProjectState};
use crate::running::{Java, Observed};
use crate::setup_plan::STEP_CLIENT;
use crate::sleep::{Outcome, Saved, Why, FORCE_LIMIT, REST_LIMIT, STOP_LIMIT};
use crate::sleep_view::{Closed, Refusal, RestartClosed, SleepView, ViewStage};
use crate::verdict::{Action, World};
use crate::world_part::By;

const LOG: &str = r"server\game\log\java0.log";
const LOOP: &str = ":start\r\nif %ERRORLEVEL%==2 goto start\r\n";
pub const GAME: u32 = 100;
pub const LOGIN: u32 = 200;
/// Of this folder, besides the two servers.
pub const WINDOWS: [u32; 4] = [301, 302, 303, 304];
pub const MODEL: u32 = 400;
/// Of nobody here: the database, its watchman, the game, another folder of the game. So is every number from here on.
pub const STRANGERS: [u32; 6] = [500, 501, 502, 600, 601, 602];

/// What the game server of the computer does.
pub struct Computer {
    pub list: Vec<Process>,
    /// The pages answer from this process.
    pub page: Option<u32>,
    world: Value,
    /// What a POST changes: (path, ok, error, the world after it).
    posts: Vec<(&'static str, bool, Option<&'static str>, Value)>,
    /// Told to end, in this order.
    ended: Vec<u32>,
    /// Does not end when told to.
    pub immortal: Vec<u32>,
    status: u16,
    /// How many times it was asked for its processes.
    pub listed: usize,
}

impl Computer {
    /// The game servers in the window of this folder.
    fn games(&self) -> usize {
        self.list.iter().filter(|process| process.parent == WINDOWS[0] && is_game(process)).count()
    }
}

fn is_game(process: &Process) -> bool {
    process.line.as_ref().is_some_and(|line| line.contains("GameServer.jar"))
}

pub const GAME_LINE: &str = r"java -Xmx8g -jar ..\libs\GameServer.jar";
const LOGIN_LINE: &str = r"java -Xmx256m -jar ..\libs\LoginServer.jar";

pub fn java(pid: u32, parent: u32, folder: &str, line: &str) -> Process {
    process(pid, "java.exe", Some(&format!(r"{folder}\tools\jdk-27+35\bin\java.exe")), Some(line)).child_of(parent)
}

pub struct Test {
    pub temp: TempDir,
    pub windows: Arc<FakeWindows>,
    pub inspector: Arc<Inspector>,
    pub computer: Arc<Mutex<Computer>>,
}

fn world(home: &str, phase: &str, kind: Option<&str>, by: Option<&str>, left: u32) -> Value {
    json!({ "stop": true, "why": null, "home": home, "phase": phase, "kind": kind, "by": by, "left": left, "players": 0 })
}

fn answer(status: u16, body: &Value) -> Result<Answer, HttpError> {
    Ok(Answer { status, body: body.to_string().into_bytes() })
}

/// A world of this folder that works, started by its start file, and another folder of the game that works beside it.
pub fn working() -> Test {
    let temp = project();
    temp.file(LIFE_INI, format!("MapPort = {MAP_PORT}\r\n"));
    temp.file(r"run\game.bat", LOOP);
    let root = temp.path().to_string_lossy().into_owned();
    let other = r"D:\L2Test";
    let list = vec![
        java(GAME, WINDOWS[0], &root, GAME_LINE),
        java(LOGIN, WINDOWS[1], &root, LOGIN_LINE),
        window(WINDOWS[0], &root, r"run\game.bat"),
        window(WINDOWS[1], &root, r"run\login.bat"),
        window(WINDOWS[2], &root, r"llm\start_llm.bat"),
        window(WINDOWS[3], &root, r"llm\run_4b.bat"),
        process(MODEL, "llama-server.exe", Some(&format!(r"{root}\llm\bin\llama-server.exe")), Some("llama-server.exe")),
        process(STRANGERS[0], "mariadbd.exe", Some(&format!(r"{root}\tools\mariadb\bin\mariadbd.exe")), Some("mariadbd.exe")),
        process(STRANGERS[1], "powershell.exe", Some(r"C:\powershell.exe"), Some(r"powershell -File 32_local_db_run.ps1 -Keep")),
        process(STRANGERS[2], "l2.exe", Some(&format!(r"{root}\client\system\l2.exe")), Some("l2.exe")),
        java(STRANGERS[3], STRANGERS[4], other, LOGIN_LINE),
        window(STRANGERS[4], other, r"run\login.bat"),
        process(STRANGERS[5], "llama-server.exe", Some(&format!(r"{other}\llm\bin\llama-server.exe")), Some("llama-server.exe")),
    ];
    let home = format!(r"{root}\server\game");
    let world = world(&home, "up", None, None, 0);
    let computer = Computer { list, page: Some(GAME), world, posts: vec![], ended: vec![], immortal: vec![], status: 200, listed: 0 };
    let computer = Arc::new(Mutex::new(computer));

    let windows = FakeWindows::new(Scene::Nothing);
    let of = computer.clone();
    windows.also_tells(move |seen: &mut Observed| {
        let computer = of.lock().unwrap();
        let mut listeners = vec![(3306, STRANGERS[0])];
        let lives = |pid: u32| computer.list.iter().any(|process| process.pid == pid);
        listeners.extend(computer.page.filter(|pid| lives(*pid)).into_iter().flat_map(|pid| [(7777, pid), (MAP_PORT, pid)]));
        listeners.extend(lives(LOGIN).then_some((2106, LOGIN)));
        seen.listeners_v4 = Some(listeners);
        seen.processes = Some(computer.list.iter().map(|process| (process.pid, process.name.clone())).collect());
        let java = || computer.list.iter().filter(|process| process.name == "java.exe");
        seen.java = java().map(|process| (process.pid, Java::Line(process.line.clone().unwrap()))).collect();
        seen.programs = java().map(|process| (process.pid, process.program.clone().unwrap())).collect();
    });
    let of = computer.clone();
    windows.lists(move || {
        let mut computer = of.lock().unwrap();
        computer.listed += 1;
        Ok(computer.list.clone())
    });
    let of = computer.clone();
    windows.end_does(move |process| {
        let mut computer = of.lock().unwrap();
        let games = computer.games();
        assert!(is_game(process) || games == 0, "{process:?} was told to end while {games} game server(s) of its folder live");
        assert!(process.pid < STRANGERS[0], "{process:?} is not of this folder");
        computer.ended.push(process.pid);
        if !computer.immortal.contains(&process.pid) {
            computer.list.retain(|one| one.pid != process.pid);
        }
        Ok(())
    });
    let of = computer.clone();
    windows.api_does(move |request: &Request| {
        let mut computer = of.lock().unwrap();
        if !request.post {
            return answer(computer.status, &json!({ "settings": [], "world": computer.world }));
        }
        assert_eq!(request.body.as_deref(), Some("{}"));
        let at = computer.posts.iter().position(|(path, ..)| *path == request.path).expect("nobody waits for this request");
        let (_, ok, error, world) = computer.posts.remove(at);
        computer.world = world.clone();
        answer(200, &json!({ "ok": ok, "error": error, "world": world }))
    });
    let inspector = inspector(&temp, &windows);
    Test { temp, windows, inspector, computer }
}

pub const STOP: &str = "/api/ai/world/stop";
pub const RESTART: &str = "/api/ai/world/restart";
pub const CANCEL: &str = "/api/ai/world/cancel";

impl Test {
    fn home(&self) -> String {
        self.temp.path().join(r"server\game").to_string_lossy().into_owned()
    }

    pub fn world(&self, phase: &str, kind: Option<&str>, by: Option<&str>, left: u32) -> Value {
        world(&self.home(), phase, kind, by, left)
    }

    fn says(&self, phase: &str, kind: Option<&str>, by: Option<&str>, left: u32) {
        self.computer.lock().unwrap().world = self.world(phase, kind, by, left);
    }

    /// The next POST to this path is answered so.
    pub fn answers(&self, path: &'static str, ok: bool, world: Value) {
        self.computer.lock().unwrap().posts.push((path, ok, (!ok).then_some("слова сервера"), world));
    }

    pub fn view(&self) -> SleepView {
        self.inspector.inspect().sleep.unwrap()
    }

    pub fn game_ends(&self, saved: bool) {
        if saved {
            self.temp.file(LOG, "INFO: x\r\nThe server has been successfully shut down in 37 seconds.\r\n");
        }
        self.computer.lock().unwrap().list.retain(|process| process.pid != GAME);
    }

    pub fn ended(&self) -> Vec<u32> {
        self.computer.lock().unwrap().ended.clone()
    }

    pub fn posts(&self) -> Vec<&'static str> {
        self.windows.requests.lock().unwrap().iter().filter(|request| request.post).map(|request| request.path).collect()
    }

    /// Nobody looks meanwhile.
    pub fn waits(&self, time: Duration) {
        self.inspector.sleeper().wait(time);
    }

    /// The page looks all the time.
    pub fn passes(&self, time: Duration) {
        for _ in 0..time.as_secs().div_ceil(5) {
            self.waits(Duration::from_secs(5));
            self.view();
        }
    }

    /// Looks until the end of the sleep; only a few looks are needed for it.
    pub fn to_the_end(&self) -> SleepView {
        for _ in 0..5 {
            let view = self.view();
            if !view.busy {
                return view;
            }
        }
        panic!("{:?}", self.view());
    }
}

fn asleep(saved: Saved) -> Option<Outcome> {
    Some(Outcome::Asleep { saved, left: vec![], unread: vec![] })
}

fn brief(state: &ProjectState) -> (World, Option<Action>) {
    (state.verdict.world, state.verdict.action)
}

fn the_rest() -> Vec<u32> {
    [&WINDOWS[..], &[LOGIN, MODEL]].concat()
}

#[test]
fn the_world_is_put_to_sleep() {
    let test = working();
    let state = test.inspector.inspect();
    assert_eq!(brief(&state), (World::Running, Some(Action::Play)));
    let view = state.sleep.unwrap();
    assert_eq!((view.stage, view.can_sleep, view.can_restart, view.can_cancel), (ViewStage::Idle, true, true, false));

    test.answers(STOP, true, test.world("countdown", Some("stop"), Some("console"), 30));
    let state = test.inspector.sleep_world(false);
    assert_eq!(brief(&state), (World::Stopping, None));
    let view = state.sleep.unwrap();
    assert_eq!((view.stage, view.by, view.left, view.can_cancel), (ViewStage::Countdown, Some(By::Console), Some(30), true));
    // A second press sends nothing, and neither the world nor its restart can be started meanwhile.
    test.inspector.sleep_world(false);
    test.inspector.restart_world();
    assert_eq!(brief(&test.inspector.wake_world(true, true).unwrap()), (World::Stopping, None));
    assert_eq!((test.posts(), test.windows.starts()), (vec![STOP], (0, 0)));
    assert!(test.inspector.world_lives());

    test.says("saving", Some("stop"), Some("console"), 0);
    assert_eq!(test.view().stage, ViewStage::Saving);
    // The page has gone, the process has not: nothing is ended.
    test.computer.lock().unwrap().page = None;
    assert_eq!((test.view().stage, test.ended()), (ViewStage::Saving, vec![]));
    test.game_ends(true);
    let view = test.to_the_end();
    assert_eq!((view.stage, view.outcome, view.refusal), (ViewStage::Idle, asleep(Saved::Yes), None));
    assert_eq!(test.ended(), the_rest());
    let left: Vec<u32> = test.computer.lock().unwrap().list.iter().map(|process| process.pid).collect();
    assert_eq!(left, STRANGERS);
    // The login server of the other folder still counts for the start (running.rs knows the servers by their jar only).
    test.computer.lock().unwrap().list.retain(|process| process.pid != STRANGERS[3]);
    assert!(!test.inspector.world_lives() && !test.inspector.look_after_the_sleep());
    // It can be woken again, and then the words are over.
    assert_eq!(brief(&test.inspector.inspect()), (World::Ready, Some(Action::Wake)));
    assert_eq!(test.inspector.wake_world(true, true).unwrap().sleep.unwrap().outcome, None);
}

/// Step 08 is at the test of the model: the world falls asleep, and the step goes on with its own one.
#[test]
fn the_model_on_trial_is_left_alone() {
    const ON_TRIAL: u32 = MODEL + 1;
    let test = working();
    {
        let mut computer = test.computer.lock().unwrap();
        let line = |port: u16| Some(format!("llama-server.exe -m x --host 127.0.0.1 --port {port} -c 8192"));
        let of_the_world = computer.list.iter_mut().find(|process| process.pid == MODEL).unwrap();
        of_the_world.line = line(8080);
        let on_trial = Process { pid: ON_TRIAL, line: line(51234), ..of_the_world.clone() };
        computer.list.push(on_trial);
    }
    test.answers(STOP, true, test.world("saving", Some("stop"), Some("console"), 0));
    test.inspector.sleep_world(false);
    test.game_ends(true);
    assert_eq!((test.to_the_end().outcome, test.ended()), (asleep(Saved::Yes), the_rest()));
    assert!(test.computer.lock().unwrap().list.iter().any(|process| process.pid == ON_TRIAL));
}

#[test]
fn the_launcher_closes_when_the_world_sleeps() {
    let test = working();
    test.answers(STOP, true, test.world("saving", Some("stop"), Some("console"), 0));
    assert!(test.inspector.sleep_world(true).sleep.unwrap().closing);
    assert!(!test.inspector.look_after_the_sleep());
    test.game_ends(true);
    // Nobody but the thread of the launcher looks: the page rests.
    let closes = (0..5).any(|_| {
        test.waits(Duration::from_secs(2));
        test.inspector.look_after_the_sleep()
    });
    assert!(closes);
    assert_eq!(test.ended(), the_rest());
    assert!(!test.inspector.look_after_the_sleep(), "only once");
}

/// There is something to say: the window stays.
#[test]
fn the_launcher_stays_open_with_something_to_say() {
    let begun = || {
        let test = working();
        test.answers(STOP, true, test.world("saving", Some("stop"), Some("console"), 0));
        test.inspector.sleep_world(true);
        test
    };
    // No word of the saving in the log.
    let test = begun();
    test.game_ends(false);
    let view = test.to_the_end();
    assert_eq!((view.outcome, view.closing), (asleep(Saved::Unknown), true));
    assert!(!test.inspector.look_after_the_sleep() && !test.view().closing);
    // A model that does not end.
    let test = begun();
    test.computer.lock().unwrap().immortal = vec![MODEL];
    test.game_ends(true);
    test.view();
    test.waits(REST_LIMIT);
    let left = vec![format!("llama-server.exe ({MODEL})")];
    assert_eq!(test.view().outcome, Some(Outcome::Asleep { saved: Saved::Yes, left, unread: vec![] }));
    assert!(!test.inspector.look_after_the_sleep());
    // Nor does the login server: with its window ended nobody would know it for ours, and it is still named.
    let test = begun();
    test.computer.lock().unwrap().immortal = vec![LOGIN];
    test.game_ends(true);
    test.passes(REST_LIMIT + Duration::from_secs(5));
    let left = vec![format!("java.exe ({LOGIN})")];
    assert_eq!(test.view().outcome, Some(Outcome::Asleep { saved: Saved::Yes, left, unread: vec![] }));
    // The question is open.
    let test = begun();
    test.passes(STOP_LIMIT);
    assert_eq!(test.view().question.unwrap().why, Why::Slow);
    assert!(!test.inspector.look_after_the_sleep() && test.view().closing);
    // The player has changed his mind about the window only.
    let test = begun();
    test.inspector.keep_launcher_open();
    test.game_ends(true);
    assert_eq!(test.to_the_end().outcome, asleep(Saved::Yes));
    assert!(!test.inspector.look_after_the_sleep());
    // A cancel.
    let test = working();
    test.answers(STOP, true, test.world("countdown", Some("stop"), Some("console"), 30));
    test.inspector.sleep_world(true);
    test.answers(CANCEL, true, test.world("up", None, None, 0));
    let view = test.inspector.cancel_world_stop().sleep.unwrap();
    assert_eq!((view.outcome, view.closing, view.can_sleep), (Some(Outcome::Cancelled), false, true));
    assert!(test.ended().is_empty() && !test.inspector.look_after_the_sleep());
}

/// The invariant of the order on every way: Computer itself refuses a wrong one (end_does), here every way is gone.
#[test]
fn nothing_is_ended_before_the_game_server() {
    let asked = |close: bool| {
        let test = working();
        test.answers(STOP, true, test.world("saving", Some("stop"), Some("console"), 0));
        test.inspector.sleep_world(close);
        test.computer.lock().unwrap().page = None;
        test
    };
    for close in [false, true] {
        let test = asked(close);
        test.passes(2 * STOP_LIMIT);
        assert!(test.view().question.is_some() && test.ended().is_empty());
        test.game_ends(true);
        test.to_the_end();
        assert_eq!(test.ended(), the_rest());
    }
    // By force: the game server first, the rest only when it is there no more.
    let test = asked(false);
    test.passes(STOP_LIMIT);
    let view = test.inspector.answer_stuck(true).sleep.unwrap();
    assert_eq!(test.ended()[0], GAME);
    let view = if view.busy { test.to_the_end() } else { view };
    assert_eq!(view.outcome, asleep(Saved::Forced));
    assert_eq!(test.ended(), [&[GAME][..], &the_rest()].concat());
    // By force, and it is still there: the rest is not touched, and the player is told.
    let test = asked(true);
    test.computer.lock().unwrap().immortal = vec![GAME];
    test.passes(STOP_LIMIT);
    assert_eq!(test.inspector.answer_stuck(true).sleep.unwrap().stage, ViewStage::Forcing);
    test.waits(FORCE_LIMIT);
    let question = test.view().question.unwrap();
    assert!(question.force_failed && test.ended().iter().all(|pid| *pid == GAME));
    // Joined to a countdown of the server window.
    let test = working();
    test.says("countdown", Some("stop"), Some("other"), 60);
    let view = test.inspector.sleep_world(false).sleep.unwrap();
    assert_eq!((view.stage, view.by, view.can_cancel), (ViewStage::Countdown, Some(By::Other), false));
    test.view();
    assert!(test.posts().is_empty() && test.ended().is_empty());
    test.game_ends(true);
    assert_eq!(test.to_the_end().outcome, asleep(Saved::Yes));
    assert_eq!(test.ended(), the_rest());
}

/// A folder of the game inside of this one, with a world of its own at work: it is nobody's here, whatever is done with ours.
#[test]
fn a_world_inside_of_this_folder() {
    let working_inside = || {
        let test = working();
        let inside = format!(r"{}\_worktrees\X", test.temp.path().display());
        let of = |file: &str, pid: u32, line: &str| [window(pid, &inside, file), java(pid + 1, pid, &inside, line)];
        let list = [of(r"run\game.bat", 700, GAME_LINE), of(r"run\login.bat", 702, LOGIN_LINE)].concat();
        test.computer.lock().unwrap().list.extend(list);
        test
    };
    let is_there = |test: &Test| test.computer.lock().unwrap().list.iter().filter(|process| process.pid >= 700).count() == 4;
    // It is no "other game server" that would keep the rest awake.
    let test = working_inside();
    test.answers(STOP, true, test.world("saving", Some("stop"), Some("console"), 0));
    test.inspector.sleep_world(false);
    test.game_ends(true);
    let view = test.to_the_end();
    assert_eq!((view.outcome, test.ended()), (asleep(Saved::Yes), the_rest()));
    assert!(is_there(&test) && test.view().outcome.is_some());
    // By force.
    let test = working_inside();
    test.answers(STOP, true, test.world("saving", Some("stop"), Some("console"), 0));
    test.inspector.sleep_world(false);
    test.passes(STOP_LIMIT);
    test.inspector.answer_stuck(true);
    assert_eq!(test.to_the_end().outcome, asleep(Saved::Forced));
    assert_eq!(test.ended(), [&[GAME][..], &the_rest()].concat());
    assert!(is_there(&test));
    // Its login server opens no restart of ours.
    let test = working_inside();
    test.computer.lock().unwrap().list.retain(|process| process.pid != LOGIN);
    assert_eq!(test.view().restart_closed, Some(RestartClosed::NoLogin));
}

/// Started in a console by hand: the launcher follows it by its page, and has no right to end it.
#[test]
fn a_server_started_by_hand() {
    let test = working();
    test.computer.lock().unwrap().list.iter_mut().filter(|process| [GAME, LOGIN].contains(&process.pid)).for_each(|process| process.parent = 9);
    assert_eq!(test.view().restart_closed, Some(RestartClosed::NoLogin));
    test.answers(STOP, true, test.world("saving", Some("stop"), Some("console"), 0));
    test.inspector.sleep_world(false);
    test.passes(STOP_LIMIT);
    test.inspector.answer_stuck(true);
    test.passes(FORCE_LIMIT + Duration::from_secs(5));
    assert!(test.view().question.unwrap().force_failed && test.ended().is_empty());
    test.game_ends(true);
    let unread = vec![format!("java.exe ({LOGIN})")];
    assert_eq!(test.to_the_end().outcome, Some(Outcome::Asleep { saved: Saved::Yes, left: vec![], unread }));
    assert_eq!(test.ended(), [&WINDOWS[..], &[MODEL]].concat());
}

/// The processes of the computer are asked for once in a look, and not at all when there is nothing to know by them.
#[test]
fn one_list_for_a_look() {
    let test = working();
    let asked = |deed: &dyn Fn()| {
        let before = test.computer.lock().unwrap().listed;
        deed();
        test.computer.lock().unwrap().listed - before
    };
    let look = || drop(test.view());
    assert_eq!(asked(&look), 1);
    test.answers(STOP, true, test.world("saving", Some("stop"), Some("console"), 0));
    test.inspector.sleep_world(false);
    assert_eq!(asked(&look), 1);
    test.game_ends(true);
    // It is decided and done by the same list.
    assert_eq!((asked(&look), test.ended()), (1, the_rest()));
    test.to_the_end();
    // The world sleeps, and there is no game server at all: whether the models are left is asked for once, and the loop of the windows,
    // which does not run here, spares that one too (after_world_tests.rs).
    assert_eq!(asked(&look), 1);
    let test = working();
    test.computer.lock().unwrap().page = None;
    test.view();
    assert_eq!(test.computer.lock().unwrap().listed, 0);
}

/// Windows gives no list: nothing is ended, and a restart is closed.
#[test]
fn a_look_without_the_list() {
    let test = working();
    test.windows.lists(|| Err(std::io::Error::other("no list")));
    let view = test.view();
    assert_eq!((view.can_sleep, view.can_restart, view.restart_closed), (true, false, Some(RestartClosed::NoLogin)));
    test.answers(STOP, true, test.world("saving", Some("stop"), Some("console"), 0));
    test.inspector.sleep_world(false);
    test.game_ends(true);
    test.passes(REST_LIMIT + Duration::from_secs(5));
    let Some(Outcome::Asleep { unread, .. }) = test.view().outcome else { panic!() };
    assert_eq!((unread.len(), test.ended()), (3, vec![]));
}

/// The server is started by hand the moment the old one has gone.
#[test]
fn a_new_server_keeps_its_neighbours() {
    let test = working();
    test.answers(STOP, true, test.world("saving", Some("stop"), Some("console"), 0));
    test.inspector.sleep_world(false);
    {
        let mut computer = test.computer.lock().unwrap();
        computer.list.iter_mut().filter(|process| process.pid == GAME).for_each(|process| process.pid = 111);
        computer.page = None;
    }
    assert_eq!(test.view().outcome, Some(Outcome::WokeAgain));
    assert!(test.ended().is_empty());
}

/// Step 37 in the folder of the player takes minutes, and the world is put to sleep and kept awake meanwhile.
#[test]
fn the_folder_of_the_game_does_not_hold_the_sleep() {
    let test = working();
    test.computer.lock().unwrap().list.retain(|process| process.name != "l2.exe");
    fs::remove_dir_all(test.temp.path().join("client")).unwrap();
    test.temp.file(STEP_CLIENT.file, "");
    test.windows.picks(|| Some(r"D:\Game".into()));
    let gate = Arc::new(AtomicBool::new(false));
    let keeps = gate.clone();
    test.windows.step_does(move |_, _| {
        let begun = Instant::now();
        while !keeps.load(Ordering::SeqCst) && begun.elapsed() < Duration::from_secs(10) {
            std::thread::sleep(Duration::from_millis(3));
        }
        Ok(End::Code(1))
    });
    let works = |state: &ProjectState| state.client.as_ref().unwrap().work.is_some();
    let state = test.inspector.use_own_client().unwrap();
    assert!(works(&state) && state.sleep.unwrap().can_sleep);
    test.answers(STOP, true, test.world("countdown", Some("stop"), Some("console"), 30));
    let state = test.inspector.sleep_world(false);
    assert!(works(&state) && state.sleep.unwrap().can_cancel);
    test.answers(CANCEL, true, test.world("up", None, None, 0));
    let state = test.inspector.cancel_world_stop();
    assert!(works(&state), "nobody has waited for the step");
    assert_eq!(state.sleep.unwrap().outcome, Some(Outcome::Cancelled));
    gate.store(true, Ordering::SeqCst);
}

#[test]
fn a_countdown_nobody_follows_is_only_shown() {
    let test = working();
    test.says("countdown", Some("restart"), Some("other"), 60);
    let state = test.inspector.inspect();
    assert_eq!(brief(&state), (World::Running, Some(Action::Play)));
    let view = state.sleep.unwrap();
    assert_eq!((view.stage, view.busy, view.can_sleep, view.can_restart), (ViewStage::Countdown, false, false, false));
    assert_eq!(test.inspector.sleep_world(false).sleep.unwrap().refusal, Some(Refusal::Underway));
    assert_eq!(test.inspector.cancel_world_stop().sleep.unwrap().refusal, Some(Refusal::Underway));
    // Its own, from before the launcher was opened: it can be cancelled.
    test.says("countdown", Some("stop"), Some("console"), 20);
    assert!(test.view().can_cancel);
    test.answers(CANCEL, false, test.world("saving", Some("stop"), Some("console"), 0));
    let view = test.inspector.cancel_world_stop().sleep.unwrap();
    assert_eq!((view.stage, view.refusal), (ViewStage::Saving, Some(Refusal::Server { text: "слова сервера".to_string() })));
    test.says("countdown", Some("stop"), Some("console"), 20);
    test.answers(CANCEL, true, test.world("up", None, None, 0));
    assert_eq!(test.inspector.cancel_world_stop().sleep.unwrap().outcome, Some(Outcome::Cancelled));
    // Nobody asked to sleep: the world ends, and nothing is ended after it.
    test.says("saving", Some("stop"), Some("other"), 0);
    assert_eq!(brief(&test.inspector.inspect()), (World::Stopping, None));
    test.game_ends(true);
    test.view();
    assert!(test.ended().is_empty());
}

/// "ok" is not what counts: another countdown was there first.
#[test]
fn a_refusal_with_a_countdown_is_joined() {
    let test = working();
    test.answers(STOP, false, test.world("countdown", Some("stop"), Some("other"), 60));
    let view = test.inspector.sleep_world(false).sleep.unwrap();
    assert_eq!((view.busy, view.stage, view.refusal), (true, ViewStage::Countdown, None));
    let test = working();
    test.answers(STOP, false, test.world("up", None, None, 0));
    let view = test.inspector.sleep_world(true).sleep.unwrap();
    assert_eq!((view.busy, view.closing), (false, false));
    assert_eq!(view.refusal, Some(Refusal::Server { text: "слова сервера".to_string() }));
}

#[test]
fn a_restart_touches_nothing() {
    let test = working();
    test.answers(RESTART, true, test.world("saving", Some("restart"), Some("console"), 0));
    let state = test.inspector.restart_world();
    assert_eq!(brief(&state), (World::Restarting, None));
    test.game_ends(true);
    assert_eq!(test.view().stage, ViewStage::Loading);
    {
        let mut computer = test.computer.lock().unwrap();
        // Under the same window: the start file runs it again.
        computer.list.push(java(111, WINDOWS[0], &test.temp.path().to_string_lossy(), GAME_LINE));
        computer.page = Some(111);
    }
    test.says("up", None, None, 0);
    let state = test.inspector.inspect();
    assert_eq!(brief(&state), (World::Running, Some(Action::Play)));
    assert_eq!(state.sleep.unwrap().outcome, Some(Outcome::Restarted));
    assert!(test.ended().is_empty());
    assert_eq!(test.posts(), [RESTART]);
}

#[test]
fn when_a_restart_is_closed() {
    let test = working();
    test.temp.file(r"run\game.bat", "pause\r\n");
    let view = test.inspector.restart_world().sleep.unwrap();
    assert_eq!((view.can_restart, view.restart_closed, view.refusal), (false, Some(RestartClosed::NoLoop), Some(Refusal::Closed)));
    let test = working();
    test.computer.lock().unwrap().list.retain(|process| process.pid != LOGIN);
    let view = test.inspector.restart_world().sleep.unwrap();
    assert_eq!((view.can_sleep, view.restart_closed), (true, Some(RestartClosed::NoLogin)));
    assert!(test.posts().is_empty());
}

/// No handles, a strange folder, no answer: not one request but the look, and no way to end anything.
#[test]
fn a_world_that_cannot_be_put_to_sleep() {
    let foreign = r"D:\L2Test\server\game";
    let blind = json!({ "stop": false, "why": "нет отсчёта", "home": "?", "phase": null, "kind": null, "by": null, "left": 0, "players": 0 });
    type Change = Box<dyn Fn(&mut Computer, &str)>;
    let cases: Vec<(Change, Option<Closed>, Refusal)> = vec![
        (
            Box::new(|computer, _| computer.world = world(foreign, "up", None, None, 0)),
            Some(Closed::Foreign { home: foreign.to_string() }),
            Refusal::Closed,
        ),
        (
            Box::new(move |computer, home| {
                computer.world = blind.clone();
                computer.world["home"] = home.into();
            }),
            Some(Closed::Blind { why: Some("нет отсчёта".to_string()) }),
            Refusal::Closed,
        ),
        (Box::new(|computer, _| computer.status = 404), Some(Closed::NotServed), Refusal::Closed),
        (Box::new(|computer, _| computer.status = 500), Some(Closed::NoAnswer), Refusal::NoAnswer),
        (Box::new(|computer, _| computer.world = Value::Null), Some(Closed::NoAnswer), Refusal::NoAnswer),
        // Another program is on the port of the pages: it is not asked at all.
        (Box::new(|computer, _| computer.page = None), None, Refusal::Closed),
    ];
    for (change, closed, refusal) in cases {
        let test = working();
        change(&mut test.computer.lock().unwrap(), &test.home());
        let view = test.view();
        assert_eq!((view.can_sleep, view.can_restart, &view.closed), (false, false, &closed));
        assert_eq!(test.inspector.sleep_world(true).sleep.unwrap().refusal, Some(refusal.clone()));
        assert_eq!(test.inspector.restart_world().sleep.unwrap().refusal, Some(refusal));
        test.inspector.cancel_world_stop();
        test.inspector.answer_stuck(true);
        assert!(test.posts().is_empty() && test.ended().is_empty(), "{closed:?}");
        assert!(!test.inspector.look_after_the_sleep());
    }
}

/// The answer was lost on its way: whether the world falls asleep is seen by itself.
#[test]
fn a_lost_answer() {
    let test = working();
    let of = test.computer.clone();
    test.windows.api_does(move |request| {
        if request.post {
            return Err(HttpError::TimedOut);
        }
        answer(200, &json!({ "settings": [], "world": of.lock().unwrap().world }))
    });
    assert_eq!(test.inspector.sleep_world(false).sleep.unwrap().outcome, Some(Outcome::NotStarted));
    // A connection that was refused: surely nothing went.
    let of = test.computer.clone();
    test.windows.api_does(move |request| {
        if request.post {
            return Err(HttpError::Refused);
        }
        answer(200, &json!({ "settings": [], "world": of.lock().unwrap().world }))
    });
    let view = test.inspector.sleep_world(false).sleep.unwrap();
    assert_eq!((view.busy, view.outcome, view.refusal), (false, None, Some(Refusal::NoAnswer)));
}
