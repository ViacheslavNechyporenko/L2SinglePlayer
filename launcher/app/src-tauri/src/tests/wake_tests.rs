// The memory of the start, on a clock of its own, and the question before the window closes.

use std::time::{Duration, Instant};

use crate::closing::{Question, SAME_CLICK};
use crate::running::Activity::{self, Occupied, Running, Starting, Stopped, Unknown};
use crate::running::Game;
use crate::wake::{Wake, NO_PROCESS};

const SECOND: Duration = Duration::from_secs(1);
/// The pid of the game server.
const PID: u32 = 4242;

/// The game server with this pid, or none of it.
fn with_pid(activity: Activity, pid: u32) -> Game {
    let pids = if matches!(activity, Running | Starting) { vec![pid] } else { Vec::new() };
    Game { activity, pids }
}

fn game(activity: Activity) -> Game {
    with_pid(activity, PID)
}

#[test]
fn the_usual_way_up() {
    let start = Instant::now();
    let mut wake = Wake::Asked(start);
    for (second, activity, expected) in [
        (1, Stopped, Wake::Asked(start)),
        (59, Stopped, Wake::Asked(start)),
        (60, Starting, Wake::Loading),
        // Minutes without the port are usual.
        (400, Starting, Wake::Loading),
        (401, Running, Wake::Works(PID)),
        // Stopped by hand later: nothing has failed.
        (9000, Stopped, Wake::Idle),
    ] {
        wake = wake.seen(&game(activity), start + second * SECOND);
        assert_eq!(wake, expected, "second {second}");
    }
}

#[test]
fn no_process_for_a_minute() {
    let start = Instant::now();
    let wake = Wake::Asked(start);
    for activity in [Stopped, Occupied] {
        assert_eq!(wake.seen(&game(activity), start + NO_PROCESS), wake);
        assert_eq!(wake.seen(&game(activity), start + NO_PROCESS + Duration::from_millis(1)), Wake::Failed);
    }
}

#[test]
fn the_process_has_gone_before_the_port_opened() {
    let now = Instant::now();
    assert_eq!(Wake::Loading.seen(&game(Stopped), now), Wake::Failed);
    // The server came by itself: the usual way again.
    assert_eq!(Wake::Failed.seen(&game(Stopped), now), Wake::Failed);
    assert_eq!(Wake::Failed.seen(&game(Starting), now), Wake::Loading);
    assert_eq!(Wake::Failed.seen(&game(Running), now), Wake::Works(PID));
}

#[test]
fn started_by_hand() {
    for activity in [Starting, Stopped, Occupied] {
        assert_eq!(Wake::Idle.seen(&game(activity), Instant::now()), Wake::Idle, "{activity:?}");
    }
    assert_eq!(Wake::Idle.seen(&game(Running), Instant::now()), Wake::Works(PID));
}

#[test]
fn unknown_changes_nothing() {
    let start = Instant::now();
    for wake in [Wake::Idle, Wake::Asked(start), Wake::Loading, Wake::Failed, Wake::Works(PID), Wake::Stopping(PID)] {
        assert_eq!(wake.seen(&game(Unknown), start + 100 * NO_PROCESS), wake);
    }
}

#[test]
fn falling_asleep() {
    let now = Instant::now();
    let (works, stopping) = (Wake::Works(PID), Wake::Stopping(PID));
    // The port is closed, the same process saves the world, then it is gone: nothing has failed.
    assert_eq!(works.seen(&game(Starting), now), stopping);
    assert_eq!(stopping.seen(&game(Starting), now + 600 * SECOND), stopping);
    for activity in [Stopped, Occupied] {
        assert_eq!(stopping.seen(&game(activity), now), Wake::Idle, "{activity:?}");
        assert_eq!(works.seen(&game(activity), now), Wake::Idle, "{activity:?}");
    }
    assert_eq!(stopping.seen(&game(Running), now), works);
}

#[test]
fn another_process_is_a_usual_start() {
    let now = Instant::now();
    for wake in [Wake::Works(PID), Wake::Stopping(PID)] {
        assert_eq!(wake.seen(&with_pid(Starting, 99), now), Wake::Idle);
        assert_eq!(wake.seen(&with_pid(Running, 99), now), Wake::Works(99));
        // The old one still saves while the new one loads.
        assert_eq!(wake.seen(&Game { activity: Starting, pids: vec![99, PID] }, now), Wake::Stopping(PID));
    }
}

#[test]
fn the_question_is_asked_once() {
    let start = Instant::now();
    let question = Question::default();
    assert!(question.may_close(start, || false));
    assert!(!question.may_close(start, || true));
    // The same click, then a page that hangs: the window closes, and the servers are not looked at again.
    assert!(!question.may_close(start + SAME_CLICK, || panic!("looked again")));
    assert!(question.may_close(start + SAME_CLICK + Duration::from_millis(1), || panic!("looked again")));
    // "Stay" forgets the question.
    question.stay();
    assert!(!question.may_close(start + 60 * SECOND, || true));
    question.stay();
    assert!(question.may_close(start + 61 * SECOND, || false));
}
