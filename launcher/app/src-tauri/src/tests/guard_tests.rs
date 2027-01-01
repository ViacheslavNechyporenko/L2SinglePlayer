// The guard of the language models: its rules on a clock of their own. No guard is started here, and nothing is ended.

use std::ffi::OsString;
use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

use super::folder_processes_tests::process;
use super::TempDir;
use crate::folder_processes::Own;
use crate::guard::{
    is_asked, is_launcher, is_needed, lock_name, take_over_the_folder, take_the_folder, Act, Guard, Sight, Twin, ENDING, QUIET,
};
use crate::root::root_argument;

/// How often the guard looks.
const LOOK: Duration = Duration::from_secs(2);
const LIVES: Option<Sight> = Some(Sight { launcher: false, models: true, servers: true });
const SLEEPS: Option<Sight> = Some(Sight { launcher: false, models: true, servers: false });

struct Watch {
    guard: Guard,
    now: Instant,
}

impl Watch {
    fn new() -> Self {
        Self { guard: Guard::Watching(None), now: Instant::now() }
    }

    fn sees(&mut self, sight: Option<Sight>) -> Act {
        self.now += LOOK;
        let (guard, act) = self.guard.step(sight, self.now);
        self.guard = guard;
        act
    }

    /// The seconds until the first act that is not a wait, counted from the first of these looks; None - not in five minutes.
    fn waits(&mut self, sight: Option<Sight>) -> Option<(Act, Duration)> {
        let first = self.now + LOOK;
        (0..150).find_map(|_| Some(self.sees(sight)).filter(|act| *act != Act::Wait)).map(|act| (act, self.now - first))
    }
}

#[test]
fn the_models_are_ended_after_a_quiet_time() {
    let mut watch = Watch::new();
    assert_eq!(watch.waits(LIVES), None);
    let (act, quiet) = watch.waits(SLEEPS).unwrap();
    assert!(act == Act::End && quiet >= QUIET && quiet < QUIET + LOOK, "{quiet:?}");
    // They are told again while they are there, and then left alone.
    let mut told = 1;
    while watch.sees(SLEEPS) == Act::End {
        told += 1;
    }
    assert_eq!(told, ENDING.as_secs().div_ceil(LOOK.as_secs()));
    // Usually the next look finds nothing to do any more.
    let mut watch = Watch::new();
    watch.waits(SLEEPS);
    assert_eq!(watch.sees(Some(Sight { models: false, ..SLEEPS.unwrap() })), Act::Leave);
}

#[test]
fn a_world_that_comes_back_begins_the_count_anew() {
    let mut watch = Watch::new();
    for _ in 0..5 {
        // Fourteen seconds without a server, then a server; the same with a look that saw nothing.
        for between in [LIVES, None] {
            for _ in 0..8 {
                assert_eq!(watch.sees(SLEEPS), Act::Wait);
            }
            assert_eq!(watch.sees(between), Act::Wait);
        }
    }
    // Also when the models are being ended already.
    watch.waits(SLEEPS);
    assert_eq!((watch.sees(LIVES), watch.guard), (Act::Wait, Guard::Watching(None)));
    let (act, quiet) = watch.waits(SLEEPS).unwrap();
    assert!(act == Act::End && quiet >= QUIET);
    // Without a list nothing is ended, and it does not go on for ever.
    assert_eq!(watch.sees(None), Act::Wait);
    assert_eq!(watch.waits(None).unwrap().0, Act::Leave);
}

#[test]
fn the_guard_goes_when_it_is_not_needed() {
    for servers in [true, false] {
        for guard in [Guard::Watching(None), Guard::Watching(Some(Instant::now())), Guard::Ending(Instant::now())] {
            for (launcher, models) in [(true, true), (true, false), (false, false)] {
                let sight = Some(Sight { launcher, models, servers });
                assert_eq!(guard.step(sight, Instant::now() + 2 * QUIET).1, Act::Leave, "{guard:?} {sight:?}");
            }
        }
    }
}

#[test]
fn whether_a_guard_is_needed() {
    let model = process(1, "llama-server.exe", None, None);
    let java = process(2, "java.exe", None, None);
    let console = process(3, "cmd.exe", None, None);
    let models = Own { models: vec![model.clone()], rest: vec![model.clone()], ..Own::default() };
    let alive = Own { game: vec![java.clone()], ..models.clone() };
    let restarts = Own { game_file_runs: true, rest: vec![console, model.clone()], ..models.clone() };
    // The game server has gone or did not come yet, and the login server is there; the world is being started by hand.
    let login = Own { login: vec![java.clone()], login_runs: true, rest: vec![java.clone(), model], ..models.clone() };
    let by_hand = Own { world_file_runs: true, ..models.clone() };
    for own in [&alive, &restarts, &login, &by_hand] {
        for between in [false, true] {
            assert!(is_needed(true, own, between), "{own:?}");
            // The windows are shown, or the page has not said it.
            assert!(!is_needed(false, own, between), "{own:?}");
        }
    }
    // No server this very moment: only when the launcher is in the middle of something.
    let unread = Own { unread: vec![java], ..models.clone() };
    for own in [&models, &unread] {
        assert!(!is_needed(true, own, false) && is_needed(true, own, true) && !is_needed(false, own, true), "{own:?}");
    }
    // Without models there is nothing to do.
    assert!(!is_needed(true, &Own { models: vec![], ..alive }, true));
}

#[test]
fn which_process_is_a_launcher() {
    let exe = Path::new(r"D:\Игра L2\launcher\L2Launcher.exe");
    let twin = |pid: u32, program: Option<&str>, line: Option<&str>| Twin { pid, program: program.map(PathBuf::from), line: line.map(str::to_string) };
    let is = |twin: Twin| is_launcher(&twin, 10, exe, Some(20));
    let same = Some(r"d:\игра l2\LAUNCHER\l2launcher.exe");
    let guard = r#""D:\Игра L2\launcher\L2Launcher.exe" --models-guard --root "D:\Игра L2""#;
    assert!(is(twin(30, same, Some(r#""D:\Игра L2\launcher\L2Launcher.exe""#))));
    assert!(is(twin(30, same, Some(r#""D:\Игра L2\launcher\L2Launcher.exe" --root "D:\--models-guard x""#))));
    // What cannot be read may be one.
    assert!(is(twin(30, same, None)) && is(twin(30, None, None)));
    // The guard itself, another guard, the launcher that is still closing, another program of the same name.
    assert!(!is(twin(10, same, Some(guard))) && !is(twin(30, same, Some(guard))));
    assert!(!is(twin(20, same, Some("x"))));
    assert!(!is(twin(30, Some(r"E:\L2Launcher.exe"), Some("x"))));
    assert!(is_launcher(&twin(20, same, Some("x")), 10, exe, None), "it has gone, and its number is of another one now");
}

#[test]
fn how_the_guard_is_asked_for() {
    let args = |list: &[&str]| list.iter().map(OsString::from).collect::<Vec<_>>();
    let line = args(&["--models-guard", "--root", r"D:\Игра L2"]);
    assert!(is_asked(line.clone()));
    assert_eq!(root_argument(line), Some(PathBuf::from(r"D:\Игра L2")));
    assert!(!is_asked(args(&["--root", r"D:\Игра L2"])) && !is_asked(args(&[])));
}

#[test]
fn one_guard_for_a_folder() {
    let name = |root: &str| lock_name(Path::new(root));
    assert_eq!(name(r"D:\Игра L2"), name(r"d:/ИГРА l2\"));
    assert_ne!(name(r"D:\Игра L2"), name(r"D:\Игра L2Test"));
    let own = name(r"D:\Game");
    assert!(own.is_ascii() && own.strip_prefix(r"Local\").is_some_and(|rest| !rest.contains('\\')), "{own}");
    // The lock itself, on folders nobody has.
    let (temp, other) = (TempDir::new(), TempDir::new());
    let first = take_the_folder(temp.path());
    assert!(first.is_some() && take_the_folder(temp.path()).is_none());
    assert!(take_the_folder(other.path()).is_some());
    drop(first);
    assert!(take_the_folder(temp.path()).is_some());
}

/// The guard before this one has seen the launcher that was opened again, and is still going.
#[test]
fn a_guard_takes_the_folder_over() {
    let temp = TempDir::new();
    let first = take_the_folder(temp.path());
    assert!(first.is_some());
    std::thread::scope(|scope| {
        let second = scope.spawn(|| take_over_the_folder(temp.path(), Duration::from_millis(1500)).is_some());
        std::thread::sleep(Duration::from_millis(200));
        assert!(!second.is_finished());
        drop(first);
        assert!(second.join().unwrap());
    });
    // One that stays keeps the folder, and the other goes without it.
    let stays = take_the_folder(temp.path());
    assert!(stays.is_some() && take_over_the_folder(temp.path(), Duration::from_millis(100)).is_none());
}
