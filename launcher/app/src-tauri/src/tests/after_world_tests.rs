// What becomes of the world after its game server: the rule of world_end.rs on its own clock, then the closing by the launcher itself and
// the button of the language models on the computer of sleeper_tests.rs. Nothing real is seen or ended.

use std::sync::{mpsc, Mutex};
use std::time::{Duration, Instant};

use super::folder_processes_tests::{process, window, world_file};
use super::sleeper_tests::{java, working, Test, GAME, GAME_LINE, LOGIN, MODEL, STOP, STRANGERS, WINDOWS};
use super::start_tests::{inspector, project, FakeWindows, Scene};
use super::step_lock_tests::{hold, BUILD};
use crate::folder_processes::{Own, Process};
use crate::project_models::{forgets_the_press, may_stop, models_left, Around, ModelsLeft};
use crate::sleep::{Outcome, Saved};
use crate::sleep_view::{SleepView, ViewStage};
use crate::sleeper::Place;
use crate::world_end::{Hands, WorldEnd, SURELY_GONE};

const SECOND: Duration = Duration::from_secs(1);

// ---------------------------------------------------------------------------------------------------------------------- the rules

fn one(pid: u32) -> Process {
    process(pid, "llama-server.exe", None, None)
}

fn game() -> Own {
    Own { game: vec![one(GAME)], models: vec![one(MODEL)], ..Own::default() }
}

fn without_game() -> Own {
    Own { models: vec![one(MODEL)], ..Own::default() }
}

/// A Java Windows does not let us read.
fn unread_java() -> Own {
    Own { unread: vec![process(9, "java.exe", None, None)], ..without_game() }
}

/// The rule on a clock of its own, one look a second.
struct Rule {
    state: WorldEnd,
    now: Instant,
}

impl Rule {
    fn new() -> Self {
        Self { state: WorldEnd::default(), now: Instant::now() }
    }

    fn sees(&mut self, own: Option<&Own>, hands: Hands, updating: bool) -> bool {
        self.now += SECOND;
        let (state, closes) = self.state.seen(own, hands, || updating, self.now);
        self.state = state;
        closes
    }

    fn free(&mut self, own: &Own) -> bool {
        self.sees(Some(own), Hands::Free, false)
    }

    /// How many looks until the rest is closed; None - not in a minute.
    fn closes_after(&mut self, own: &Own) -> Option<usize> {
        (1..=60).find(|_| self.free(own))
    }
}

#[test]
fn the_rest_is_closed_once_after_the_game_server() {
    let mut rule = Rule::new();
    assert!(!rule.free(&game()));
    assert_eq!(rule.state, WorldEnd::Armed);
    // The first look finds it gone, and it has to stay so.
    let looks = usize::try_from(SURELY_GONE.as_secs()).unwrap() + 1;
    assert_eq!(rule.closes_after(&without_game()), Some(looks));
    assert_eq!((rule.state, rule.closes_after(&without_game())), (WorldEnd::Unarmed, None));
    // The next world is another story with the same end.
    rule.free(&game());
    assert_eq!(rule.closes_after(&Own::default()), Some(looks), "also when nothing is left");
}

/// The models are there before the servers of a start, or the player has started them alone: no game server was seen.
#[test]
fn models_that_were_there_before_the_world() {
    let mut rule = Rule::new();
    assert_eq!((rule.closes_after(&without_game()), rule.state), (None, WorldEnd::Unarmed));
    for _ in 0..60 {
        assert!(!rule.sees(Some(&without_game()), Hands::Busy, false));
    }
    assert_eq!(rule.state, WorldEnd::Unarmed);
}

/// java.exe has gone, and its start file runs it again, or the player starts the whole world by hand.
#[test]
fn a_restart_is_no_end() {
    for restarts in [Own { game_file_runs: true, ..without_game() }, Own { world_file_runs: true, ..without_game() }] {
        it_may_come_back(&restarts);
    }
}

fn it_may_come_back(restarts: &Own) {
    let mut rule = Rule::new();
    rule.free(&game());
    assert_eq!((rule.closes_after(restarts), rule.state), (None, WorldEnd::Armed));
    // It comes back at the last moment of a gap between two lists.
    rule.free(&without_game());
    rule.free(&without_game());
    assert!(!rule.free(&game()) && rule.state == WorldEnd::Armed);
    // It did not come back this time.
    rule.closes_after(restarts);
    assert!(rule.closes_after(&without_game()).is_some());
}

#[test]
fn what_cannot_be_read_may_be_the_server() {
    let mut rule = Rule::new();
    rule.free(&game());
    assert_eq!((rule.closes_after(&unread_java()), rule.state), (None, WorldEnd::Armed));
    // The time counts from the moment it was surely gone, and a look without a list is no such moment.
    let mut gone = || rule.free(&without_game());
    assert!(!gone() && !gone() && !gone());
    assert!(!rule.sees(None, Hands::Free, false) && rule.state == WorldEnd::Armed);
    // A console nobody can read says nothing of a server.
    let console = Own { unread: vec![process(9, "cmd.exe", None, None)], ..without_game() };
    assert!(rule.closes_after(&console).is_some());
}

#[test]
fn somebody_else_looks_after_the_end() {
    for from in [game(), without_game()] {
        // The launcher puts the world to sleep, or the windows are shown.
        let mut rule = Rule::new();
        rule.free(&game());
        assert!(!rule.sees(Some(&from), Hands::Theirs, false));
        assert_eq!((rule.state, rule.closes_after(&without_game())), (WorldEnd::Unarmed, None));
    }
    // Also in the middle of the seconds after it, and for a step that changes the server.
    for (hands, updating) in [(Hands::Theirs, false), (Hands::Free, true)] {
        let mut rule = Rule::new();
        rule.free(&game());
        rule.free(&without_game());
        assert!(!rule.sees(Some(&without_game()), hands, updating));
        assert_eq!((rule.state, rule.closes_after(&without_game())), (WorldEnd::Unarmed, None));
    }
    // The world is on its way up: not now, and later as usual.
    let mut rule = Rule::new();
    rule.free(&game());
    for _ in 0..60 {
        assert!(!rule.sees(Some(&without_game()), Hands::Busy, false));
    }
    assert!(rule.state == WorldEnd::Armed && rule.closes_after(&without_game()).is_some());
}

/// The locks of the steps are not touched while the game server lives: a step takes its lock with one try.
#[test]
fn the_steps_are_asked_about_only_after_the_end() {
    let asked = |state: WorldEnd, own: Option<&Own>, hands: Hands| {
        let mut asked = false;
        state.seen(
            own,
            hands,
            || {
                asked = true;
                false
            },
            Instant::now(),
        );
        asked
    };
    assert!(!asked(WorldEnd::Armed, Some(&game()), Hands::Free));
    assert!(!asked(WorldEnd::Armed, Some(&without_game()), Hands::Theirs));
    assert!(!asked(WorldEnd::Armed, None, Hands::Free));
    assert!(!asked(WorldEnd::Unarmed, Some(&without_game()), Hands::Free));
    assert!(asked(WorldEnd::Armed, Some(&without_game()), Hands::Free));
}

#[test]
fn when_the_models_may_be_stopped() {
    let quiet = Around::default();
    assert!(may_stop(&without_game(), quiet));
    // The login server alone does not need them.
    assert!(may_stop(&Own { login: vec![one(LOGIN)], login_runs: true, ..without_game() }, quiet));
    let comes = [Own { game_file_runs: true, ..without_game() }, Own { world_file_runs: true, ..without_game() }];
    for own in [game(), Own::default(), unread_java()].into_iter().chain(comes) {
        assert!(!may_stop(&own, quiet), "{own:?}");
    }
    for around in [
        Around { waking: true, ..quiet },
        Around { falling: true, ..quiet },
        Around { updating: true, ..quiet },
        Around { some_game: true, ..quiet },
    ] {
        assert!(!may_stop(&without_game(), around), "{around:?}");
    }
}

#[test]
fn how_long_the_models_may_take_to_go() {
    let quiet = Around::default();
    let pressed = Instant::now();
    let failed = |pressed: Option<Instant>, now: Instant| models_left(&without_game(), quiet, pressed, now).unwrap().failed;
    assert!(!failed(None, pressed + 60 * SECOND));
    assert!(!failed(Some(pressed), pressed) && !failed(Some(pressed), pressed + 10 * SECOND));
    assert!(failed(Some(pressed), pressed + 11 * SECOND));
    // The press is forgotten with the models and with the world that lives again, not by a step, an unread Java or another folder.
    assert!(!forgets_the_press(&without_game(), quiet) && !forgets_the_press(&unread_java(), quiet));
    assert!(!forgets_the_press(&without_game(), Around { updating: true, some_game: true, ..quiet }));
    let comes = [Own { game_file_runs: true, ..without_game() }, Own { world_file_runs: true, ..without_game() }];
    for own in [Own::default(), game()].into_iter().chain(comes) {
        assert!(forgets_the_press(&own, quiet));
    }
    for around in [Around { waking: true, ..quiet }, Around { falling: true, ..quiet }] {
        assert!(forgets_the_press(&without_game(), around));
    }
}

// ------------------------------------------------------------------------------------------------------------------- the launcher

impl Test {
    /// A look of the loop of the windows. `hides` - the windows of the servers are hidden.
    fn follows(&self, hides: bool) {
        self.inspector.follow_the_world(self.inspector.own_processes(), hides);
    }

    /// The loop looks every second for that long.
    fn follows_for(&self, time: Duration, hides: bool) {
        for _ in 0..time.as_secs() {
            self.inspector.wait_after_the_world(SECOND);
            self.follows(hides);
        }
    }

    /// The hidden console of the start file ends right after its server.
    fn world_ends(&self, saved: bool) {
        self.game_ends(saved);
        self.goes(WINDOWS[0]);
    }

    fn goes(&self, pid: u32) {
        self.computer.lock().unwrap().list.retain(|process| process.pid != pid);
    }

    fn comes(&self, process: Process) {
        self.computer.lock().unwrap().list.push(process);
    }

    fn root(&self) -> String {
        self.temp.path().to_string_lossy().into_owned()
    }

    /// Neither the button nor its command does anything, and nothing was ended.
    fn models_stay(&self) {
        assert_eq!((self.models_left(), self.inspector.stop_models().models_left), (None, None));
        assert!(self.ended().is_empty() && !self.is_busy());
    }

    fn models_left(&self) -> Option<ModelsLeft> {
        self.inspector.inspect().models_left
    }

    fn is_busy(&self) -> bool {
        self.inspector.sleeper().busy()
    }
}

fn asleep(saved: Saved) -> Option<Outcome> {
    Some(Outcome::Asleep { saved, left: vec![], unread: vec![] })
}

fn titles(consoles: &[u32], model: bool) -> Vec<String> {
    let model = model.then(|| format!("llama-server.exe ({MODEL})"));
    consoles.iter().map(|pid| format!("cmd.exe ({pid})")).chain(model).collect()
}

/// Without the console of the game server: it has ended itself.
fn the_rest() -> Vec<u32> {
    [&WINDOWS[1..], &[LOGIN, MODEL]].concat()
}

const MODELS: [u32; 3] = [WINDOWS[2], WINDOWS[3], MODEL];
/// The console the player has started the world by.
const BY_HAND: u32 = 305;

#[test]
fn a_world_closed_in_its_own_window() {
    for saved in [true, false] {
        let test = working();
        test.follows(true);
        assert!(!test.view().noticed);
        test.world_ends(saved);
        test.follows_for(3 * SECOND, true);
        assert!(!test.is_busy() && test.ended().is_empty(), "not sure yet");
        test.follows_for(SECOND, true);
        assert!(test.is_busy());
        let view = test.view();
        assert_eq!((view.stage, view.noticed, view.closing), (ViewStage::Rest, true, false));
        let view = test.to_the_end();
        let words = if saved { Saved::Yes } else { Saved::Unknown };
        assert_eq!((view.outcome, view.noticed), (asleep(words), true));
        assert_eq!(test.ended(), the_rest());
        // Once, and the window stays.
        test.follows_for(20 * SECOND, true);
        assert!(!test.is_busy() && !test.inspector.look_after_the_sleep());
        assert_eq!(test.models_left(), None);
        let state = serde_json::to_value(test.inspector.inspect()).unwrap();
        assert_eq!((&state["sleep"]["noticed"], &state["modelsLeft"]), (&serde_json::json!(true), &serde_json::Value::Null));
        // The next start forgets the words.
        test.inspector.sleeper().forget();
        assert!(!test.view().noticed);
    }
}

/// Nobody but the thread of the launcher looks: the page of a hidden window rests.
#[test]
fn a_world_that_ends_behind_a_hidden_window() {
    let test = working();
    test.follows(true);
    test.world_ends(true);
    test.computer.lock().unwrap().immortal = vec![MODEL];
    for _ in 0..30 {
        test.follows_for(SECOND, true);
        test.waits(SECOND);
        assert!(!test.inspector.look_after_the_sleep(), "the window does not close by itself");
    }
    let view = test.view();
    let left = titles(&[], true);
    assert_eq!((view.outcome, view.noticed), (Some(Outcome::Asleep { saved: Saved::Yes, left: left.clone(), unread: vec![] }), true));
    // The one that is left can be told once more.
    assert_eq!(test.models_left(), Some(ModelsLeft { list: left, failed: false }));
}

#[test]
fn a_restart_of_the_server_window_is_left_alone() {
    let test = working();
    test.follows(true);
    test.game_ends(false);
    test.follows_for(60 * SECOND, true);
    assert!(!test.is_busy() && test.models_left().is_none() && test.ended().is_empty());
    let root = test.temp.path().to_string_lossy().into_owned();
    test.computer.lock().unwrap().list.push(java(111, WINDOWS[0], &root, GAME_LINE));
    test.follows_for(5 * SECOND, true);
    assert!(!test.is_busy());
    // Started by hand in a console: it may be the game server, and nothing is closed beside it.
    test.computer.lock().unwrap().list.iter_mut().filter(|process| process.pid == 111).for_each(|process| process.parent = 9);
    test.goes(WINDOWS[0]);
    test.follows_for(60 * SECOND, true);
    assert!(!test.is_busy() && test.models_left().is_none());
    test.goes(111);
    test.follows_for(5 * SECOND, true);
    assert!(test.is_busy());
}

/// Its windows were hidden later: the console of the server stays after its end, for its start file was opened with /K.
#[test]
fn a_world_started_with_its_windows() {
    let test = working();
    test.follows_for(5 * SECOND, false);
    test.follows(true);
    test.game_ends(true);
    test.follows_for(60 * SECOND, true);
    test.models_stay();
    // The player closes that console.
    test.goes(WINDOWS[0]);
    test.follows_for(SURELY_GONE, true);
    assert!(!test.is_busy());
    test.follows_for(SECOND, true);
    assert!(test.is_busy());
    let view = test.to_the_end();
    assert_eq!((view.outcome, view.noticed), (asleep(Saved::Yes), true));
    test.follows_for(20 * SECOND, true);
    assert_eq!((test.is_busy(), test.ended()), (false, the_rest()));
}

/// The start file of the world opens the models first, and its game server seconds later.
#[test]
fn a_world_started_by_hand() {
    let test = working();
    for pid in [GAME, LOGIN, WINDOWS[0], WINDOWS[1]] {
        test.goes(pid);
    }
    test.comes(world_file(BY_HAND, &test.root()));
    // By a list of its own, and by the one of the loop.
    test.models_stay();
    test.follows(true);
    test.models_stay();
    test.goes(BY_HAND);
    test.follows(true);
    assert_eq!(test.models_left().unwrap().list, titles(&WINDOWS[2..], true));

    // Right after the end of the old one.
    let test = working();
    test.follows(true);
    test.world_ends(true);
    test.follows_for(SURELY_GONE, true);
    test.comes(world_file(BY_HAND, &test.root()));
    test.follows_for(60 * SECOND, true);
    test.models_stay();
    test.comes(window(WINDOWS[0], &test.root(), r"run\game.bat"));
    test.comes(java(111, WINDOWS[0], &test.root(), GAME_LINE));
    test.goes(BY_HAND);
    test.follows_for(5 * SECOND, true);
    test.models_stay();
    // And its end is noticed as any other one.
    test.goes(111);
    test.goes(WINDOWS[0]);
    test.follows_for(SURELY_GONE + SECOND, true);
    assert!(test.is_busy());
}

/// The build or the update keeps the world down for its own work: what is left is not of the launcher, also after the step.
#[test]
fn a_step_changes_the_server_after_the_world() {
    let test = working();
    test.follows(true);
    test.world_ends(true);
    test.follows_for(2 * SECOND, true);
    let lock = hold(&test.temp.file(BUILD, ""));
    test.follows_for(60 * SECOND, true);
    test.models_stay();
    drop(lock);
    test.follows_for(60 * SECOND, true);
    assert!(!test.is_busy() && test.ended().is_empty());
    // The button is there again.
    assert!(test.models_left().is_some());
}

/// The models have the same ports for every folder of the game: the world of another one may talk to ours.
#[test]
fn a_game_server_of_another_folder() {
    const OTHER: &str = r"D:\L2Test";
    let test = working();
    test.world_ends(true);
    let there = || assert_eq!(test.models_left().unwrap().list, titles(&WINDOWS[2..], true));
    there();
    test.comes(window(700, OTHER, r"run\game.bat"));
    test.comes(java(701, 700, OTHER, GAME_LINE));
    // The same with a list of the loop and without it.
    test.models_stay();
    test.follows(true);
    test.models_stay();
    test.inspector.wait_after_the_world(4 * SECOND);
    test.models_stay();
    test.goes(701);
    there();
    assert_eq!(test.inspector.stop_models().models_left, None);
    assert_eq!(test.ended(), MODELS);
}

/// The rest is being closed after an end nobody has asked for, and the world comes back.
#[test]
fn a_noticed_end_is_broken_off() {
    let noticed = || {
        let test = working();
        test.follows(true);
        test.world_ends(true);
        test.follows_for(SURELY_GONE + SECOND, true);
        assert!(test.is_busy());
        test
    };
    let comes: [fn(&str) -> Process; 3] = [
        |root| window(WINDOWS[0], root, r"run\game.bat"),
        |root| world_file(BY_HAND, root),
        // Started in a console by hand: it may be the game server.
        |root| java(111, 9, root, GAME_LINE),
    ];
    for back in comes {
        let test = noticed();
        test.comes(back(&test.root()));
        let view = test.view();
        assert_eq!((view.busy, view.stage, view.outcome, view.noticed), (false, ViewStage::Idle, None, false));
        test.follows_for(5 * SECOND, true);
        test.models_stay();
        // Some of it was ended already, and one is still going: it is not told again.
        let test = noticed();
        test.computer.lock().unwrap().immortal = vec![MODEL];
        assert!(test.view().busy);
        assert_eq!(test.ended(), the_rest());
        test.comes(back(&test.root()));
        assert_eq!((test.view().busy, test.view().outcome), (false, None));
        assert_eq!(test.ended(), the_rest());
    }
    // After an order to sleep the console of the server is there as well, and it is ended. That of the start file never is.
    let test = working();
    test.comes(world_file(BY_HAND, &test.root()));
    test.answers(STOP, true, test.world("saving", Some("stop"), Some("console"), 0));
    test.inspector.sleep_world(false);
    test.game_ends(true);
    assert_eq!(test.to_the_end().outcome, asleep(Saved::Yes));
    assert_eq!(test.ended(), [&WINDOWS[..], &[LOGIN, MODEL]].concat());
    assert!(test.computer.lock().unwrap().list.iter().any(|process| process.pid == BY_HAND));
}

#[test]
fn a_world_with_its_windows_is_of_the_player() {
    let test = working();
    test.follows(false);
    test.world_ends(true);
    test.follows_for(60 * SECOND, false);
    // The windows are hidden only now: this end was not seen.
    test.follows_for(60 * SECOND, true);
    assert!(!test.is_busy() && test.ended().is_empty());
    // The button is there all the same.
    assert_eq!(test.models_left().unwrap().list, titles(&WINDOWS[2..], true));
}

#[test]
fn a_world_the_launcher_puts_to_sleep_itself() {
    let test = working();
    test.follows(true);
    test.answers(STOP, true, test.world("saving", Some("stop"), Some("console"), 0));
    test.inspector.sleep_world(false);
    test.follows(true);
    assert_eq!(test.models_left(), None);
    test.world_ends(true);
    let view = test.to_the_end();
    assert_eq!((view.outcome, view.noticed), (asleep(Saved::Yes), false));
    test.follows_for(20 * SECOND, true);
    assert!(!test.is_busy() && !test.view().noticed);
    assert_eq!(test.ended(), the_rest());
}

/// Whatever the launcher begins after it has an end of its own.
#[test]
fn a_new_sleep_is_not_a_noticed_one() {
    let test = working();
    let place = Place { root: test.temp.path(), outside: &test.windows };
    // As if by the loop, with the game server there again: the closing is over, and the words of it are of the noticed end.
    assert!(test.inspector.sleeper().world_ended(place));
    assert!(!test.inspector.sleeper().world_ended(place), "one at a time");
    let view = test.view();
    assert_eq!((view.busy, view.outcome, view.noticed), (false, Some(Outcome::WokeAgain), true));
    test.answers(STOP, true, test.world("saving", Some("stop"), Some("console"), 0));
    let begun: SleepView = test.inspector.sleep_world(false).sleep.unwrap();
    assert!(begun.busy && !begun.noticed);
    // Nor is one that was refused: nothing goes on, nothing is told.
    let test = working();
    let place = Place { root: test.temp.path(), outside: &test.windows };
    assert!(test.inspector.sleeper().world_ended(place));
    test.view();
    test.computer.lock().unwrap().page = None;
    let refused = test.inspector.sleep_world(false).sleep.unwrap();
    assert!(refused.refusal.is_some() && !refused.noticed);
    // The words grow old, and the mark goes with them.
    let test = working();
    let place = Place { root: test.temp.path(), outside: &test.windows };
    test.inspector.sleeper().world_ended(place);
    assert!(test.view().noticed);
    test.waits(61 * SECOND);
    let view = test.view();
    assert_eq!((view.outcome, view.noticed), (None, false));
}

/// The models come first, and minutes may pass until the game server is there.
#[test]
fn the_models_of_a_start_without_windows() {
    const SOON: Duration = Duration::from_secs(20);
    let temp = project();
    let windows = FakeWindows::new(Scene::Nothing);
    let root = temp.path().to_string_lossy().into_owned();
    let model = process(MODEL, "llama-server.exe", Some(&format!(r"{root}\llm\bin\llama-server.exe")), Some("llama-server.exe"));
    let list = vec![window(WINDOWS[3], &root, r"llm\run_4b.bat"), model];
    windows.lists(move || Ok(list.clone()));
    let (go_on, wait) = mpsc::channel::<()>();
    let wait = Mutex::new(wait);
    windows.pause_does(move |_| {
        let _ = wait.lock().unwrap().recv_timeout(SOON);
    });
    let inspector = inspector(&temp, &windows);
    assert_eq!(inspector.inspect().models_left.unwrap().list, titles(&[WINDOWS[3]], true));
    inspector.wake_world(true, false).unwrap();
    let nothing_happens = || {
        for _ in 0..10 {
            inspector.wait_after_the_world(SECOND);
            inspector.follow_the_world(inspector.own_processes(), true);
        }
        // `end_does` of this computer panics: nothing is told to end.
        assert_eq!((inspector.inspect().models_left, inspector.stop_models().models_left), (None, None));
        assert!(!inspector.sleeper().busy());
    };
    nothing_happens();
    go_on.send(()).unwrap();
    assert!(inspector.finish_the_start(SOON));
    // Started, and its game server has no process yet.
    nothing_happens();
}

#[test]
fn the_button_of_the_models() {
    let test = working();
    // Nothing is stopped while the world lives, restarts or falls asleep.
    assert_eq!((test.models_left(), test.inspector.stop_models().models_left), (None, None));
    test.game_ends(true);
    assert_eq!((test.models_left(), test.inspector.stop_models().models_left), (None, None));
    test.goes(WINDOWS[0]);
    let lock = hold(&test.temp.file(BUILD, ""));
    assert_eq!(test.inspector.stop_models().models_left, None);
    assert!(test.ended().is_empty());
    drop(lock);
    let left = ModelsLeft { list: titles(&WINDOWS[2..], true), failed: false };
    assert_eq!(test.models_left(), Some(left.clone()));
    let state = serde_json::to_value(test.inspector.inspect()).unwrap();
    assert_eq!(state["modelsLeft"], serde_json::json!({ "list": left.list, "failed": false }));

    // The consoles go, the model does not; the login server is not of this button.
    test.computer.lock().unwrap().immortal = vec![MODEL];
    let stuck = |failed: bool| Some(ModelsLeft { list: titles(&[], true), failed });
    assert_eq!(test.inspector.stop_models().models_left, stuck(false));
    assert_eq!(test.ended(), MODELS);
    test.inspector.wait_after_the_world(11 * SECOND);
    assert_eq!(test.models_left(), stuck(true));
    // The time counts from the last press.
    assert_eq!(test.inspector.stop_models().models_left, stuck(false));
    test.inspector.wait_after_the_world(11 * SECOND);
    assert_eq!(test.models_left(), stuck(true));
    // They have gone, and new ones are not blamed for the old press.
    let model = test.computer.lock().unwrap().list.iter().find(|process| process.pid == MODEL).unwrap().clone();
    test.goes(MODEL);
    assert_eq!(test.models_left(), None);
    test.computer.lock().unwrap().list.push(model);
    assert_eq!(test.models_left(), stuck(false));
    assert!(test.computer.lock().unwrap().list.iter().any(|process| process.pid == LOGIN));
}

/// The world has lived meanwhile, or is on its way up: the old press is over, and the button is closed.
#[test]
fn a_world_that_is_woken_again() {
    let test = working();
    test.world_ends(true);
    for pid in [LOGIN, WINDOWS[1], STRANGERS[3]] {
        test.goes(pid);
    }
    test.computer.lock().unwrap().immortal = vec![MODEL];
    test.inspector.stop_models();
    test.inspector.wait_after_the_world(11 * SECOND);
    assert!(test.models_left().unwrap().failed);
    let ended = test.ended();
    assert_eq!(test.inspector.wake_world(true, true).unwrap().models_left, None);
    assert_eq!((test.windows.starts().0, test.inspector.stop_models().models_left), (1, None));
    assert_eq!(test.ended(), ended);
}

/// The loop of the windows has the list already: a check takes that one, and asks for its own only when it has grown old.
#[test]
fn a_check_takes_the_list_of_the_loop() {
    let test = working();
    test.world_ends(true);
    let asked = |deed: &dyn Fn()| {
        let before = test.computer.lock().unwrap().listed;
        deed();
        test.computer.lock().unwrap().listed - before
    };
    test.follows(true);
    let look = || assert_eq!(test.models_left().unwrap().list.len(), MODELS.len());
    assert_eq!(asked(&look), 0);
    test.inspector.wait_after_the_world(4 * SECOND);
    assert_eq!(asked(&look), 1);
    // After a press the list of before it is not believed.
    test.follows(true);
    assert_eq!(asked(&|| assert_eq!(test.inspector.stop_models().models_left, None)), 2);
    // Windows gives none: nothing is known, nothing is ended.
    test.windows.lists(|| Err(std::io::Error::other("no list")));
    test.follows(true);
    assert_eq!((test.models_left(), test.inspector.stop_models().models_left), (None, None));
}

#[test]
fn when_the_launcher_leaves_a_guard() {
    let test = working();
    let guards = |hides: bool| {
        test.windows.guards.lock().unwrap().clear();
        test.inspector.leave_a_guard(hides, &test.inspector.own_processes().unwrap());
        test.windows.guards.lock().unwrap().clone()
    };
    assert_eq!(guards(true), [test.temp.path()]);
    // With windows the player closes everything himself.
    assert!(guards(false).is_empty());
    // Between two game servers of a restart.
    test.game_ends(true);
    assert_eq!(guards(true).len(), 1);
    // The login server alone: the page has promised the end of the models after both of them.
    test.goes(WINDOWS[0]);
    assert_eq!(guards(true).len(), 1);
    // The world sleeps: there is nothing to wait for.
    test.goes(LOGIN);
    test.goes(WINDOWS[1]);
    assert!(guards(true).is_empty());
    // Without models there is nothing to do.
    let test = working();
    MODELS.iter().for_each(|pid| test.goes(*pid));
    test.inspector.leave_a_guard(true, &test.inspector.own_processes().unwrap());
    assert!(test.windows.guards.lock().unwrap().is_empty());
}

/// No server is there this very moment, and without a guard the models would stay for ever.
#[test]
fn a_launcher_closed_in_the_middle() {
    // Both servers have ended, the models are there.
    let ended = || {
        let test = working();
        test.follows(true);
        test.world_ends(true);
        test.goes(LOGIN);
        test.goes(WINDOWS[1]);
        test
    };
    let guards = |test: &Test, hides: bool| {
        test.inspector.leave_a_guard(hides, &test.inspector.own_processes().unwrap());
        std::mem::take(&mut *test.windows.guards.lock().unwrap()).len()
    };
    let test = ended();
    // The loop has not looked since the servers have gone: the game server was seen, and that is enough.
    assert_eq!((guards(&test, true), guards(&test, false)), (1, 0));
    // The seconds until the end is sure.
    test.follows_for(2 * SECOND, true);
    assert_eq!((test.is_busy(), guards(&test, true), guards(&test, false)), (false, 1, 0));
    // The rest is being closed.
    test.follows_for(2 * SECOND, true);
    assert_eq!((test.is_busy(), guards(&test, true)), (true, 1));
    // With the windows of the servers shown nobody waits for that end.
    let test = ended();
    test.follows(false);
    assert_eq!(guards(&test, true), 0);
    // A start that was not in time.
    test.goes(STRANGERS[3]);
    test.inspector.wake_world(true, true).unwrap();
    assert_eq!((test.windows.starts().0, guards(&test, true)), (1, 1));
}
