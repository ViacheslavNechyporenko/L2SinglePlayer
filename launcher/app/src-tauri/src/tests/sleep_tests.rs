// The memory of a world that is put to sleep or restarted, on a clock of its own.

use std::time::{Duration, Instant};

use super::folder_processes_tests::process;
use crate::folder_processes::{Own, Process};
use crate::sleep::{
    plan, Act, Falling, Look, Outcome, Plan, Saved, Sleep, Stage, Why, AWAY, FORCE_LIMIT, REST_LIMIT, RESTART_MORE, STOP_LIMIT,
};
use crate::sleep_view::{power, view, Closed, Power, Question, Reach, RestartClosed, SleepView, ViewStage};
use crate::wake::NO_PROCESS;
use crate::world_part::{By, Kind, Phase, WorldPart};

const PID: u32 = 10;
const NEW_PID: u32 = 20;

fn part(phase: Phase, kind: Option<Kind>, by: Option<By>, left: u32) -> WorldPart {
    WorldPart { home: String::new(), phase, kind, by, left }
}

fn up() -> WorldPart {
    part(Phase::Up, None, None, 0)
}

fn counts(kind: Kind, by: By, left: u32) -> WorldPart {
    part(Phase::Countdown, Some(kind), Some(by), left)
}

fn saves(kind: Kind) -> WorldPart {
    part(Phase::Saving, Some(kind), Some(By::Console), 0)
}

/// The world as the next look sees it.
struct Test {
    start: Instant,
    /// Seconds since the start.
    at: u64,
    alive: Option<bool>,
    others: bool,
    page: u32,
    logged: bool,
    sleep: Sleep,
    /// What the last look saw: (alive, others, the page).
    last: (Option<bool>, bool, Option<(u32, WorldPart)>),
}

impl Test {
    /// Asked, and the server answered so.
    fn begun(goal: Kind, part: Option<&WorldPart>) -> Self {
        let start = Instant::now();
        let sleep = Sleep::Falling(Falling::begin(goal, PID, part, start));
        Self { start, at: 0, alive: Some(true), others: false, page: PID, logged: true, sleep, last: (Some(true), false, None) }
    }

    fn now(&self) -> Instant {
        self.start + Duration::from_secs(self.at)
    }

    /// A look that many seconds after the start. The launcher looked all the time before it, and saw what it had seen last.
    fn look(&mut self, at: u64, part: Option<&WorldPart>) -> Act {
        while self.at + 5 < at {
            self.step(self.at + 5);
        }
        self.look_after_a_gap(at, part)
    }

    /// Nobody looked since the last time: the computer slept.
    fn look_after_a_gap(&mut self, at: u64, part: Option<&WorldPart>) -> Act {
        self.last = (self.alive, self.others, part.map(|part| (self.page, part.clone())));
        self.step(at)
    }

    fn step(&mut self, at: u64) -> Act {
        self.at = at;
        let (alive, others, part) = &self.last;
        let look = Look {
            now: self.now(),
            alive: *alive,
            others: *others,
            part: part.as_ref().map(|(pid, part)| (*pid, part)),
            shut_down: &|| self.logged,
        };
        let (sleep, act) = self.sleep.clone().step(&look);
        // The order of the whole thing: nothing but the game server is ended while a game server is there.
        assert!(act != Act::CloseRest || (*alive != Some(true) && !others), "{sleep:?}");
        self.sleep = sleep;
        act
    }

    fn answer(&mut self, force: bool) -> Act {
        let (sleep, act) = self.sleep.clone().answered(force, self.now());
        self.sleep = sleep;
        act
    }

    fn gone(&mut self) {
        self.alive = Some(false);
    }

    fn falling(&self) -> &Falling {
        match &self.sleep {
            Sleep::Falling(falling) => falling,
            other => panic!("{other:?}"),
        }
    }

    fn outcome(&self) -> &Outcome {
        match &self.sleep {
            Sleep::Done(outcome, _) => outcome,
            other => panic!("{other:?}"),
        }
    }

    fn saved(&self) -> Saved {
        match &self.sleep {
            Sleep::Rest { saved, .. } => *saved,
            other => panic!("{other:?}"),
        }
    }

    fn view(&self, reach: &Reach) -> SleepView {
        view(&self.sleep, false, None, reach, None, self.now())
    }
}

/// The limits the owner and the author named, in one place.
#[test]
fn the_limits() {
    assert_eq!((STOP_LIMIT.as_secs(), RESTART_MORE.as_secs()), (300, 180));
}

#[test]
fn a_countdown_of_thirty_seconds() {
    let mut test = Test::begun(Kind::Stop, Some(&counts(Kind::Stop, By::Console, 30)));
    assert_eq!(test.look(1, Some(&counts(Kind::Stop, By::Console, 29))), Act::Nothing);
    assert_eq!((test.falling().stage, test.falling().left(test.now())), (Stage::Countdown { by: Some(By::Console) }, Some(29)));
    // The page is silent for a moment: the countdown goes on by our clock, and nothing is cancelled by it.
    test.look(5, None);
    assert_eq!(test.falling().left(test.now()), Some(25));
    test.look(29, Some(&counts(Kind::Stop, By::Console, 1)));
    test.look(31, Some(&saves(Kind::Stop)));
    assert_eq!(test.falling().stage, Stage::Saving);
    // It saves for long, and it is not hurried.
    test.look(200, None);
    test.look(329, Some(&saves(Kind::Stop)));
    assert_eq!(test.falling().asks, None);
    test.gone();
    assert_eq!(test.look(329, None), Act::CloseRest);
    assert_eq!(test.saved(), Saved::Yes);
}

/// Nobody plays: one second, and the countdown itself is not seen.
#[test]
fn a_countdown_of_one_second() {
    let mut test = Test::begun(Kind::Stop, Some(&counts(Kind::Stop, By::Console, 1)));
    test.look(1, Some(&saves(Kind::Stop)));
    assert_eq!(test.falling().stage, Stage::Saving);
    test.gone();
    assert_eq!(test.look(40, None), Act::CloseRest);
    let mut silent = Test::begun(Kind::Stop, Some(&counts(Kind::Stop, By::Console, 1)));
    silent.look(3, None);
    assert_eq!(silent.falling().stage, Stage::Saving);
}

#[test]
fn a_cancel() {
    let mut test = Test::begun(Kind::Stop, Some(&counts(Kind::Stop, By::Console, 30)));
    test.look(3, Some(&part(Phase::Cancelling, None, Some(By::Console), 27)));
    assert_eq!(test.falling().stage, Stage::Cancelling);
    test.look(4, Some(&up()));
    assert_eq!(test.outcome(), &Outcome::Cancelled);
}

/// The request went and no answer came.
#[test]
fn a_request_that_was_lost() {
    let mut test = Test::begun(Kind::Stop, None);
    test.look(1, None);
    test.look(2, Some(&up()));
    assert_eq!(test.outcome(), &Outcome::NotStarted);
    let mut heard = Test::begun(Kind::Stop, None);
    heard.look(1, Some(&counts(Kind::Stop, By::Console, 29)));
    heard.gone();
    assert_eq!(heard.look(60, None), Act::CloseRest);
}

#[test]
fn what_a_press_comes_to() {
    let (own, other) = (By::Console, By::Other);
    let table = [
        (up(), Plan::Send, Plan::Send),
        (part(Phase::Cancelling, None, Some(own), 3), Plan::Send, Plan::Send),
        (counts(Kind::Stop, own, 20), Plan::Join, Plan::Refuse),
        (counts(Kind::Stop, other, 20), Plan::Join, Plan::Refuse),
        (counts(Kind::Restart, own, 20), Plan::Refuse, Plan::Join),
        (counts(Kind::Restart, other, 20), Plan::Refuse, Plan::Refuse),
        (saves(Kind::Stop), Plan::Join, Plan::Refuse),
        (saves(Kind::Restart), Plan::Refuse, Plan::Join),
        (part(Phase::Broken, None, None, 0), Plan::Join, Plan::Refuse),
    ];
    for (part, stop, restart) in table {
        assert_eq!((plan(Kind::Stop, &part), plan(Kind::Restart, &part)), (stop, restart), "{part:?}");
    }
}

/// Joined to a countdown of the server window: followed to the end, and the rest is ended after it.
#[test]
fn a_countdown_of_another_one() {
    let foreign = counts(Kind::Stop, By::Other, 60);
    let mut test = Test::begun(Kind::Stop, Some(&foreign));
    test.look(1, Some(&foreign));
    let seen = test.view(&Reach::Open(foreign));
    assert_eq!((seen.stage, seen.by, seen.can_cancel, seen.busy), (ViewStage::Countdown, Some(By::Other), false, true));
    test.look(61, Some(&saves(Kind::Stop)));
    test.gone();
    assert_eq!(test.look(90, None), Act::CloseRest);
}

/// Another one restarts the world: the neighbours of the new server stay.
#[test]
fn a_stop_that_became_a_restart_and_the_other_way() {
    let mut test = Test::begun(Kind::Stop, Some(&counts(Kind::Stop, By::Console, 30)));
    test.look(5, Some(&counts(Kind::Restart, By::Other, 60)));
    assert_eq!(test.outcome(), &Outcome::RestartGoes);
    let mut test = Test::begun(Kind::Restart, Some(&counts(Kind::Restart, By::Console, 30)));
    // The window of the server was closed: the JVM goes out.
    test.look(5, Some(&part(Phase::Saving, Some(Kind::Stop), Some(By::Other), 0)));
    assert_eq!(test.outcome(), &Outcome::StopGoes);
}

/// The invariant of the order on every way to the end: while a game server of this folder is there, no step says CloseRest
/// (Test::look checks each of them; here are the moments it could be tempted).
#[test]
fn the_rest_waits_for_the_game_server() {
    // Long after every limit, the page silent.
    let mut test = Test::begun(Kind::Stop, Some(&counts(Kind::Stop, By::Console, 1)));
    for at in [2, 301, 302, 5000] {
        assert_eq!(test.look(at, None), Act::Nothing);
    }
    // Windows gives no answer: this is not "it has gone".
    test.alive = None;
    assert_eq!(test.look(5001, None), Act::Nothing);
    // Ended by force, and still there: told again and again, then the player is asked once more. Nothing else is touched.
    test.alive = Some(true);
    assert_eq!(test.answer(true), Act::EndGame);
    for at in 5001..5001 + FORCE_LIMIT.as_secs() {
        assert_eq!(test.look(at, None), Act::EndGame);
    }
    assert_eq!(test.look(5001 + FORCE_LIMIT.as_secs(), None), Act::Nothing);
    assert!(test.falling().force_failed && test.falling().asks == Some(Why::Slow));
    // The one we followed has gone, a second game server of this folder has not.
    assert_eq!(test.answer(true), Act::EndGame);
    test.gone();
    test.others = true;
    assert_eq!(test.look(5012, None), Act::EndGame);
    test.others = false;
    assert_eq!(test.look(5013, None), Act::CloseRest);
    // A game server is started by hand while the rest is being ended.
    test.others = true;
    assert_eq!(test.look(5014, None), Act::Nothing);
    assert_eq!(test.outcome(), &Outcome::WokeAgain);
    // It came right after the end of the old one.
    let mut test = Test::begun(Kind::Stop, Some(&saves(Kind::Stop)));
    test.gone();
    test.others = true;
    assert_eq!(test.look(10, None), Act::Nothing);
    assert_eq!(test.outcome(), &Outcome::WokeAgain);
    // Joined to a countdown of another one.
    let mut test = Test::begun(Kind::Stop, Some(&counts(Kind::Stop, By::Other, 5)));
    for at in 1..400 {
        assert_eq!(test.look(at, None), Act::Nothing);
    }
    // A restart ends nothing at all.
    let mut test = Test::begun(Kind::Restart, Some(&saves(Kind::Restart)));
    test.gone();
    for at in 1..=NO_PROCESS.as_secs() + 2 {
        assert_eq!(test.look(at, None), Act::Nothing);
    }
    assert_eq!(test.outcome(), &Outcome::RestartFailed);
}

#[test]
fn the_question_after_the_limit() {
    let mut test = Test::begun(Kind::Stop, Some(&counts(Kind::Stop, By::Console, 30)));
    test.look(329, None);
    assert_eq!(test.falling().asks, None);
    test.look(330, None);
    assert_eq!(test.falling().asks, Some(Why::Slow));
    // Wait more: the same time once more.
    assert_eq!(test.answer(false), Act::Nothing);
    test.look(629, Some(&saves(Kind::Stop)));
    assert_eq!(test.falling().asks, None);
    test.look(630, Some(&saves(Kind::Stop)));
    assert_eq!(test.falling().asks, Some(Why::Slow));
    // It has gone while the question is open: the question goes too, and an answer that comes late ends nothing.
    test.gone();
    assert_eq!(test.look(640, None), Act::CloseRest);
    assert_eq!(test.saved(), Saved::Yes);
    assert_eq!(test.answer(true), Act::Nothing);
    assert_eq!(test.saved(), Saved::Yes);
    // Nothing was asked: an answer changes nothing.
    let mut test = Test::begun(Kind::Stop, Some(&counts(Kind::Stop, By::Console, 30)));
    assert_eq!(test.answer(true), Act::Nothing);
    assert_eq!(test.falling().forcing, None);
}

/// The time in which the computer slept is nobody's fault: neither the question nor "the restart failed" comes of it.
#[test]
fn a_time_nobody_looked() {
    let slept = 600;
    for goal in [Kind::Stop, Kind::Restart] {
        let limit = if goal == Kind::Stop { 300 } else { 480 };
        let mut test = Test::begun(goal, Some(&saves(goal)));
        test.look(100, Some(&saves(goal)));
        test.look_after_a_gap(100 + slept, None);
        assert_eq!(test.falling().asks, None);
        // What is left of the time is left whole.
        test.look(limit + slept - 1, None);
        assert_eq!(test.falling().asks, None);
        test.look(limit + slept, None);
        assert_eq!(test.falling().asks, Some(Why::Slow));
        // The same with the patience of "wait more", asked a moment after the sleep.
        test.at += slept;
        test.answer(false);
        let answered = test.at;
        test.look(answered + 299, None);
        assert_eq!(test.falling().asks, None);
        test.look(answered + 300, None);
        assert_eq!(test.falling().asks, Some(Why::Slow));
    }
    // A broken server the player waits for.
    let broken = part(Phase::Broken, None, None, 0);
    let mut test = Test::begun(Kind::Stop, Some(&broken));
    test.answer(false);
    test.look(100, Some(&broken));
    test.look_after_a_gap(100 + slept, Some(&broken));
    assert_eq!(test.falling().asks, None);
    test.look(300 + slept, Some(&broken));
    assert_eq!(test.falling().asks, Some(Why::Broken));
    // Between the old server and the new one.
    let mut test = Test::begun(Kind::Restart, Some(&saves(Kind::Restart)));
    test.gone();
    test.look(10, None);
    test.look_after_a_gap(10 + slept, None);
    assert_eq!(test.falling().stage, Stage::Loading);
    test.look(10 + slept + NO_PROCESS.as_secs(), None);
    assert_eq!(test.falling().stage, Stage::Loading);
    test.look(11 + slept + NO_PROCESS.as_secs(), None);
    assert_eq!(test.outcome(), &Outcome::RestartFailed);
    // The seconds of the countdown go on: the page says them, and without it the clock does.
    let mut test = Test::begun(Kind::Stop, Some(&counts(Kind::Stop, By::Console, 30)));
    test.look_after_a_gap(20, None);
    assert_eq!(test.falling().left(test.now()), Some(10));
    // A slow look is not a gap.
    let mut test = Test::begun(Kind::Stop, Some(&saves(Kind::Stop)));
    for at in (1..=30).map(|look| look * AWAY.as_secs()) {
        test.look_after_a_gap(at, None);
    }
    assert_eq!(test.falling().asks, Some(Why::Slow));
}

#[test]
fn a_forced_end() {
    let mut test = Test::begun(Kind::Stop, Some(&saves(Kind::Stop)));
    test.look(300, None);
    assert_eq!(test.answer(true), Act::EndGame);
    assert_eq!(test.view(&Reach::Nobody).stage, ViewStage::Forcing);
    test.gone();
    test.logged = false;
    assert_eq!(test.look(301, None), Act::CloseRest);
    assert_eq!(test.saved(), Saved::Forced);
}

/// The process has gone, and nobody said that the world was saved: the window was closed, or the server fell.
#[test]
fn an_end_without_the_words_in_the_log() {
    let mut test = Test::begun(Kind::Stop, Some(&counts(Kind::Stop, By::Console, 30)));
    test.logged = false;
    test.gone();
    assert_eq!(test.look(4, None), Act::CloseRest);
    assert_eq!(test.saved(), Saved::Unknown);
}

#[test]
fn a_saving_that_broke_off() {
    let broken = part(Phase::Broken, None, None, 0);
    let mut test = Test::begun(Kind::Stop, Some(&saves(Kind::Stop)));
    test.look(20, Some(&broken));
    assert_eq!((test.falling().stage, test.falling().asks), (Stage::Broken, Some(Why::Broken)));
    // The player waits: not asked on every look, but asked again in time.
    test.answer(false);
    test.look(21, Some(&broken));
    test.look(319, Some(&broken));
    assert_eq!(test.falling().asks, None);
    test.look(320, Some(&broken));
    assert_eq!(test.falling().asks, Some(Why::Broken));
    assert_eq!(test.answer(true), Act::EndGame);
    // The launcher came to it already broken.
    assert_eq!(Test::begun(Kind::Stop, Some(&broken)).falling().asks, Some(Why::Broken));
}

#[test]
fn a_restart() {
    let mut test = Test::begun(Kind::Restart, Some(&counts(Kind::Restart, By::Console, 30)));
    test.look(31, Some(&saves(Kind::Restart)));
    test.gone();
    test.look(70, None);
    assert_eq!(test.falling().stage, Stage::Loading);
    test.others = true;
    test.look(86, None);
    assert_eq!(test.falling().stage, Stage::Loading);
    test.page = NEW_PID;
    assert_eq!(test.look(87, Some(&up())), Act::Nothing);
    assert_eq!(test.outcome(), &Outcome::Restarted);
}

#[test]
fn a_restart_that_does_not_come_up() {
    let mut test = Test::begun(Kind::Restart, Some(&counts(Kind::Restart, By::Console, 0)));
    // The old server: the time of a stop and that of a start together.
    test.look(479, None);
    assert_eq!(test.falling().asks, None);
    test.look(480, None);
    assert_eq!(test.falling().asks, Some(Why::Slow));
    test.answer(false);
    test.gone();
    test.others = true;
    test.look(500, None);
    test.look(780, None);
    assert_eq!(test.falling().asks, Some(Why::SlowStart));
    // By force: the new server goes, and the world sleeps. The words of the old one in the log are not about it.
    assert_eq!(test.answer(true), Act::EndGame);
    assert_eq!(test.look(781, None), Act::EndGame);
    test.others = false;
    assert_eq!(test.look(782, None), Act::CloseRest);
    assert_eq!(test.saved(), Saved::Forced);
}

fn login() -> Process {
    process(2, "java.exe", None, None)
}

fn model() -> Process {
    process(5, "llama-server.exe", None, None)
}

fn resting(start: Instant) -> Sleep {
    Sleep::Rest { saved: Saved::Yes, until: start + REST_LIMIT, list: None }
}

fn own(rest: &[Process], unread: &[Process]) -> Own {
    Own { rest: rest.to_vec(), unread: unread.to_vec(), all: [rest, unread].concat(), ..Own::default() }
}

#[test]
fn the_rest_goes() {
    let start = Instant::now();
    let (sleep, to_end) = resting(start).rest(Some(&own(&[login(), model()], &[])), start);
    assert_eq!(to_end, [login(), model()]);
    // One has gone, and a window was opened that was not there: it is not ours to close.
    let later = process(99, "cmd.exe", None, None);
    let (sleep, to_end) = sleep.rest(Some(&own(&[model(), later.clone()], &[])), start + Duration::from_secs(1));
    assert_eq!(to_end, [model()]);
    let (sleep, to_end) = sleep.rest(Some(&own(&[later], &[])), start + Duration::from_secs(2));
    assert!(to_end.is_empty());
    let asleep = Outcome::Asleep { saved: Saved::Yes, left: vec![], unread: vec![] };
    assert_eq!(sleep, Sleep::Done(asleep, start + Duration::from_secs(2)));
}

#[test]
fn what_stays_of_the_rest_is_named() {
    let start = Instant::now();
    let unread = process(7, "cmd.exe", None, None);
    let (sleep, _) = resting(start).rest(Some(&own(&[login(), model()], std::slice::from_ref(&unread))), start);
    // The window of the login server has gone first: now nobody would know it for ours, but it was. It is told to end again, and it is
    // named once.
    let orphan = own(&[model()], &[unread, login()]);
    let (sleep, to_end) = sleep.rest(Some(&orphan), start + Duration::from_secs(1));
    assert_eq!(to_end, [login(), model()]);
    let (sleep, to_end) = sleep.rest(Some(&orphan), start + REST_LIMIT);
    assert!(to_end.is_empty());
    let named = |saved, left: &[&str], unread: &[&str]| {
        let titles = |list: &[&str]| list.iter().map(|title| title.to_string()).collect();
        Outcome::Asleep { saved, left: titles(left), unread: titles(unread) }
    };
    assert_eq!(sleep, Sleep::Done(named(Saved::Yes, &["java.exe (2)", "llama-server.exe (5)"], &["cmd.exe (7)"]), start + REST_LIMIT));
    // Windows gives no list: tried until the limit, then said.
    let (sleep, to_end) = resting(start).rest(None, start);
    assert!(sleep.busy() && to_end.is_empty());
    let (sleep, _) = sleep.rest(None, start + REST_LIMIT);
    let Sleep::Done(Outcome::Asleep { left, unread, .. }, _) = sleep else { panic!() };
    assert_eq!((left.len(), unread.len()), (0, 3));
}

/// What the page sees when the launcher follows nothing.
#[test]
fn the_picture_without_a_press() {
    let now = Instant::now();
    let look = |reach: &Reach, closed| view(&Sleep::Idle, false, None, reach, closed, now);
    let open = |part: WorldPart| look(&Reach::Open(part), None);
    let brief = |seen: &SleepView| (seen.stage, seen.can_sleep, seen.can_restart, seen.can_cancel);
    assert_eq!(brief(&open(up())), (ViewStage::Idle, true, true, false));
    assert_eq!(brief(&open(counts(Kind::Stop, By::Console, 20))), (ViewStage::Countdown, true, false, true));
    assert_eq!(brief(&open(counts(Kind::Stop, By::Console, 1))), (ViewStage::Countdown, true, false, false));
    assert_eq!(brief(&open(counts(Kind::Stop, By::Other, 20))), (ViewStage::Countdown, true, false, false));
    assert_eq!(brief(&open(counts(Kind::Restart, By::Other, 20))), (ViewStage::Countdown, false, false, false));
    assert_eq!(brief(&open(counts(Kind::Restart, By::Console, 20))), (ViewStage::Countdown, false, false, true));
    assert_eq!(brief(&open(saves(Kind::Stop))), (ViewStage::Saving, true, false, false));
    assert_eq!(open(counts(Kind::Stop, By::Other, 20)).left, Some(20));
    // A restart is closed, the sleep is not.
    let seen = look(&Reach::Open(up()), Some(RestartClosed::NoLogin));
    assert_eq!((seen.can_sleep, seen.can_restart, seen.restart_closed), (true, false, Some(RestartClosed::NoLogin)));
    let nothing = (ViewStage::Idle, false, false, false);
    let why = Some("no countdown".to_string());
    for (reach, closed) in [
        (Reach::Nobody, None),
        (Reach::NotServed, Some(Closed::NotServed)),
        (Reach::NoAnswer, Some(Closed::NoAnswer)),
        (Reach::Blind(why.clone()), Some(Closed::Blind { why })),
        (Reach::Foreign("X".to_string()), Some(Closed::Foreign { home: "X".to_string() })),
    ] {
        let seen = look(&reach, None);
        assert_eq!((brief(&seen), seen.closed), (nothing, closed));
        assert_eq!(power(&Sleep::Idle, &reach), None);
    }
    // A countdown nobody follows closes nothing; a saving does.
    assert_eq!(power(&Sleep::Idle, &Reach::Open(counts(Kind::Stop, By::Other, 20))), None);
    assert_eq!(power(&Sleep::Idle, &Reach::Open(saves(Kind::Stop))), Some(Power::Stopping));
    assert_eq!(power(&Sleep::Idle, &Reach::Open(saves(Kind::Restart))), Some(Power::Restarting));
}

/// While something goes on no second press is open, whatever the page of the server says.
#[test]
fn the_picture_of_a_sleep_under_way() {
    let mut test = Test::begun(Kind::Stop, Some(&counts(Kind::Stop, By::Console, 30)));
    for reach in [Reach::Open(up()), Reach::Nobody, Reach::NotServed, Reach::Open(counts(Kind::Stop, By::Console, 30))] {
        let seen = test.view(&reach);
        assert_eq!((seen.busy, seen.can_sleep, seen.can_restart, seen.closed), (true, false, false, None));
        assert_eq!((seen.kind, seen.left), (Some(Kind::Stop), Some(30)));
        assert_eq!(power(&test.sleep, &reach), Some(Power::Stopping));
    }
    test.look(330, None);
    let question = Some(Question { why: Why::Slow, force_failed: false });
    assert_eq!(test.view(&Reach::Nobody).question, question);
    // Being ended by force: not asked meanwhile.
    test.answer(true);
    assert_eq!(test.view(&Reach::Nobody).question, None);
    let restart = Test::begun(Kind::Restart, Some(&saves(Kind::Restart)));
    assert_eq!(power(&restart.sleep, &Reach::Nobody), Some(Power::Restarting));
}
