// Ending a download the player has stopped: the step (cmd), its powershell and whatever that one has started - curl, tar. Windows keeps no
// tree of processes, only the pid of the parent, and gives the pid of an ended process to somebody else. So a process is known here by its
// pid together with the time it was created, a child is one that was created after its parent, and nobody is ended by a pid alone.

use std::io;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use windows::Win32::Foundation::{ERROR_ACCESS_DENIED, ERROR_INVALID_PARAMETER, WAIT_OBJECT_0, WAIT_TIMEOUT};
use windows::Win32::System::Threading::{
    OpenProcess, TerminateProcess, WaitForSingleObject, PROCESS_QUERY_LIMITED_INFORMATION, PROCESS_SYNCHRONIZE, PROCESS_TERMINATE,
};

use crate::hidden_step::Identity;
use crate::win::{self, Entry, OwnedHandle};

/// A process that is told to end goes at once; one that is still here after this will not go at all.
const LIMIT: Duration = Duration::from_millis(if cfg!(test) { 1_500 } else { 10_000 });
/// Not the code of a step that has failed by itself.
const EXIT_CODE: u32 = 0x5354;
/// For a process that is on its way out by itself.
const ENDING_MS: u32 = 500;
/// From 1601, where Windows begins, to 1970, in units of 100 ns.
const EPOCH: u64 = 116_444_736_000_000_000;

/// A time as Windows tells it of a process, in ms since 1970.
pub fn unix_ms(created: u64) -> u64 {
    created.saturating_sub(EPOCH) / 10_000
}

/// The processes of the computer; the tests put their own in their place.
pub trait Processes {
    fn list(&self) -> io::Result<Vec<Entry>>;
    /// None - it has ended, or is closed to us.
    fn created(&self, pid: u32) -> Option<u64>;
    /// This very process and no other; Ok also when it is there no more.
    fn end(&self, process: Identity) -> io::Result<()>;
    /// As the times of the processes are counted.
    fn now(&self) -> u64;
}

pub struct OfWindows;

impl Processes for OfWindows {
    fn list(&self) -> io::Result<Vec<Entry>> {
        win::processes()
    }

    fn created(&self, pid: u32) -> Option<u64> {
        // SAFETY: no memory is passed; the handle is owned by the wrapper.
        let opened = unsafe { OpenProcess(PROCESS_SYNCHRONIZE | PROCESS_QUERY_LIMITED_INFORMATION, false, pid) };
        let process = opened.map(OwnedHandle).ok()?;
        // SAFETY: the handle is open; a wait of 0 ms only looks. One that has ended stays openable while somebody holds it.
        let works = unsafe { WaitForSingleObject(process.0, 0) } == WAIT_TIMEOUT;
        works.then(|| win::created(process.0).ok()).flatten()
    }

    fn end(&self, process: Identity) -> io::Result<()> {
        // SAFETY: no memory is passed; the handle is owned by the wrapper.
        let opened = unsafe { OpenProcess(PROCESS_TERMINATE | PROCESS_SYNCHRONIZE | PROCESS_QUERY_LIMITED_INFORMATION, false, process.pid) };
        let handle = match opened.map(OwnedHandle) {
            Ok(handle) => handle,
            // Nobody has this pid any more.
            Err(error) if error.code() == ERROR_INVALID_PARAMETER.to_hresult() => return Ok(()),
            Err(error) => return Err(error.into()),
        };
        // While it is held its pid cannot change its owner.
        if win::created(handle.0)? != process.created {
            return Ok(());
        }
        // SAFETY: the handle is open and has the right to end the process.
        match unsafe { TerminateProcess(handle.0, EXIT_CODE) } {
            // So Windows answers for a process that is ending already; its end takes a moment.
            // SAFETY: the handle is open and has the right to wait.
            Err(error) if error.code() == ERROR_ACCESS_DENIED.to_hresult() => match unsafe { WaitForSingleObject(handle.0, ENDING_MS) } {
                WAIT_OBJECT_0 => Ok(()),
                _ => Err(error.into()),
            },
            ended => Ok(ended?),
        }
    }

    fn now(&self) -> u64 {
        let since = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default();
        u64::try_from(since.as_nanos() / 100).unwrap_or(u64::MAX - EPOCH) + EPOCH
    }
}

/// The step and all that has come of it, as far as it has been seen. What has ended is remembered: its children are still ours.
pub struct Tree {
    /// The parents first.
    known: Vec<Identity>,
    begun: Instant,
}

impl Tree {
    pub fn of(step: Identity) -> Self {
        Self { known: vec![step], begun: Instant::now() }
    }

    /// It should have gone long ago.
    pub fn is_late(&self) -> bool {
        self.begun.elapsed() >= LIMIT
    }

    /// One look and one blow. true - nothing of it is left.
    pub fn end(&mut self, processes: &dyn Processes) -> io::Result<bool> {
        self.find_children(processes)?;
        let mut trouble = None;
        // The parents first: a step whose curl has died would try the next address.
        for one in self.known.iter().filter(|one| processes.created(one.pid) == Some(one.created)) {
            trouble = processes.end(*one).err().or(trouble);
        }
        // What was started right before the blow is only seen now.
        self.find_children(processes)?;
        let is_left = self.known.iter().any(|one| processes.created(one.pid) == Some(one.created));
        match trouble {
            Some(error) if is_left => Err(error),
            _ => Ok(!is_left),
        }
    }

    fn find_children(&mut self, processes: &dyn Processes) -> io::Result<()> {
        // Before the list: a pid of the list may have a new owner by the time it is asked about, and that one is younger than the list.
        let looked = processes.now();
        let list = processes.list()?;
        let mut at = 0;
        while let Some(parent) = self.known.get(at).copied() {
            at += 1;
            // When somebody else has the pid of our process now, whoever is younger than he is may be his child.
            let next_owner = processes.created(parent.pid).filter(|created| *created != parent.created);
            for entry in list.iter().filter(|entry| entry.parent == parent.pid && entry.pid != parent.pid) {
                let Some(created) = processes.created(entry.pid) else {
                    continue;
                };
                let child = Identity { pid: entry.pid, created };
                let is_ours = (parent.created..=looked).contains(&created) && next_owner.is_none_or(|owner| created < owner);
                if is_ours && !self.known.contains(&child) {
                    self.known.push(child);
                }
            }
        }
        Ok(())
    }
}
