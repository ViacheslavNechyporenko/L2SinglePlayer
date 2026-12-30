// Ending a step with all that has come of it, and nobody else: on a list of the test, and with real processes this test starts itself.

use std::cell::RefCell;
use std::collections::BTreeMap;
use std::io;
use std::os::windows::process::CommandExt;
use std::process::{Child, Command, Stdio};
use std::time::{Duration, Instant};

use windows::Win32::System::Threading::CREATE_NO_WINDOW;

use crate::hidden_step::{Going, Identity};
use crate::step_tree::{OfWindows, Processes, Tree};
use crate::win::{self, Entry};

/// pid -> parent, created.
#[derive(Default)]
struct Table {
    works: RefCell<BTreeMap<u32, (u32, u64)>>,
    ended: RefCell<Vec<u32>>,
    /// Windows does not end these.
    stubborn: Vec<u32>,
    /// Starts another process when it is told to end: pid, the new pid, its time.
    heirs: Vec<(u32, u32, u64)>,
    now: u64,
}

impl Table {
    fn of(works: &[(u32, u32, u64)]) -> Self {
        let works = works.iter().map(|(pid, parent, created)| (*pid, (*parent, *created))).collect();
        Self { works: RefCell::new(works), now: 1_000, ..Self::default() }
    }

    fn left(&self) -> Vec<u32> {
        self.works.borrow().keys().copied().collect()
    }
}

impl Processes for Table {
    fn list(&self) -> io::Result<Vec<Entry>> {
        let entry = |(pid, (parent, _)): (&u32, &(u32, u64))| Entry { pid: *pid, parent: *parent, name: "curl.exe".into() };
        Ok(self.works.borrow().iter().map(entry).collect())
    }

    fn created(&self, pid: u32) -> Option<u64> {
        self.works.borrow().get(&pid).map(|(_, created)| *created)
    }

    fn end(&self, process: Identity) -> io::Result<()> {
        assert_eq!(self.created(process.pid), Some(process.created), "somebody else");
        if self.stubborn.contains(&process.pid) {
            return Err(io::Error::from_raw_os_error(5));
        }
        self.ended.borrow_mut().push(process.pid);
        self.works.borrow_mut().remove(&process.pid);
        for (_, pid, created) in self.heirs.iter().filter(|(of, ..)| *of == process.pid) {
            self.works.borrow_mut().insert(*pid, (process.pid, *created));
        }
        Ok(())
    }

    fn now(&self) -> u64 {
        self.now
    }
}

const STEP: Identity = Identity { pid: 10, created: 100 };

#[test]
fn the_step_goes_with_its_children() {
    // cmd -> powershell -> curl, the console of cmd; and strangers: the explorer, a curl of another program.
    let table = Table::of(&[(1, 0, 1), (10, 1, 100), (20, 10, 110), (21, 10, 100), (30, 20, 120), (50, 1, 120), (51, 50, 130)]);
    assert!(Tree::of(STEP).end(&table).unwrap());
    assert_eq!(table.left(), [1, 50, 51]);
    assert_eq!(table.ended.borrow()[0], 10, "the parent first: a powershell whose curl has died tries the next address");
    assert!(table.ended.borrow().iter().position(|pid| *pid == 20) < table.ended.borrow().iter().position(|pid| *pid == 30));
}

/// Windows gives the pid of an ended process to somebody else.
#[test]
fn a_pid_with_another_owner() {
    // The step has ended, and its pid is of a program with children of its own; one child of the step itself is still here.
    let table = Table::of(&[(10, 1, 500), (20, 10, 510), (21, 10, 200)]);
    assert!(Tree::of(STEP).end(&table).unwrap());
    assert_eq!(table.left(), [10, 20]);
    // A process older than the one its parent pid belongs to is a child of a former owner of that pid.
    let table = Table::of(&[(10, 1, 100), (20, 10, 50)]);
    assert!(Tree::of(STEP).end(&table).unwrap());
    assert_eq!(table.left(), [20]);
    // One that was created after the list was asked for has only got the pid of a child.
    let table = Table { now: 105, ..Table::of(&[(10, 1, 100), (20, 10, 110)]) };
    assert!(Tree::of(STEP).end(&table).unwrap());
    assert_eq!(table.left(), [20]);
}

#[test]
fn until_nothing_is_left() {
    // powershell has started one more curl right before its end.
    let table = Table { heirs: vec![(20, 31, 130)], ..Table::of(&[(10, 1, 100), (20, 10, 110), (30, 20, 120)]) };
    let mut tree = Tree::of(STEP);
    assert!(!tree.end(&table).unwrap());
    assert_eq!(table.left(), [31]);
    assert!(tree.end(&table).unwrap());
    assert!(table.left().is_empty());
    // Windows refuses: the others are ended all the same.
    let table = Table { stubborn: vec![20], ..Table::of(&[(10, 1, 100), (20, 10, 110), (30, 20, 120)]) };
    assert_eq!(Tree::of(STEP).end(&table).unwrap_err().raw_os_error(), Some(5));
    assert_eq!(table.left(), [20]);
}

fn started(args: &str) -> Child {
    let cmd = win::system_folder().unwrap().join("cmd.exe");
    let mut command = Command::new(cmd);
    command.raw_arg(args).stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::null());
    command.creation_flags(CREATE_NO_WINDOW.0).spawn().unwrap()
}

/// The ping that this process has started; None - not yet.
fn ping_of(parent: u32) -> Option<Identity> {
    let list = win::processes().unwrap();
    let entry = list.into_iter().find(|entry| entry.parent == parent && entry.name.eq_ignore_ascii_case("ping.exe"))?;
    Some(Identity { pid: entry.pid, created: OfWindows.created(entry.pid)? })
}

fn wait_for<T>(mut look: impl FnMut() -> Option<T>) -> T {
    let begun = Instant::now();
    loop {
        if let Some(found) = look() {
            return found;
        }
        assert!(begun.elapsed() < Duration::from_secs(20), "it does not come");
        std::thread::sleep(Duration::from_millis(20));
    }
}

/// cmd -> cmd -> ping, and the same beside it: only the first ones go. Everything here is started by this test.
#[test]
fn real_processes() {
    let ping = win::system_folder().unwrap().join("ping.exe");
    let line = format!(r#"/d /c "{} -n 60 127.0.0.1""#, ping.display());
    let mut ours = started(&format!(r#"/d /s /c "cmd.exe {line} & rem""#));
    let mut other = started(&line);
    let step = ours.identity().unwrap();
    let inner = wait_for(|| win::processes().unwrap().into_iter().find(|one| one.parent == ours.id() && one.name.eq_ignore_ascii_case("cmd.exe")));
    let our_ping = wait_for(|| ping_of(inner.pid));
    let other_ping = wait_for(|| ping_of(other.id()));
    // The time is a part of the name: the same pid with another one is nobody of ours.
    let strange = Identity { created: step.created - 1, ..step };
    OfWindows.end(strange).unwrap();
    assert_eq!(ours.code().unwrap(), None);

    let mut tree = Tree::of(step);
    wait_for(|| tree.end(&OfWindows).unwrap().then_some(()));
    assert!(matches!(ours.code(), Ok(Some(_))));
    assert_eq!((OfWindows.created(inner.pid), OfWindows.created(our_ping.pid)), (None, None));
    assert_eq!(OfWindows.created(other_ping.pid), Some(other_ping.created), "the ping of somebody else works on");
    assert_eq!(other.code().unwrap(), None);
    // What is there no more is ended already.
    OfWindows.end(our_ping).unwrap();

    let mut tree = Tree::of(other.identity().unwrap());
    wait_for(|| tree.end(&OfWindows).unwrap().then_some(()));
    assert!(matches!(other.code(), Ok(Some(_))));
}
