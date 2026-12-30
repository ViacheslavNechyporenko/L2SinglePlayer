// The guard: this same program without a window, left behind by a launcher that closes while the world lives with its windows hidden.
// The language models have no window to be closed by, and their player may stop the server hours later. So the guard waits for the end of
// the servers of its folder, ends the language models of that folder and goes. It ends nothing else - the login server neither, writes no
// file and speaks to nobody. A launcher that is opened again takes the matter over, and the guard goes at once.
// The first part of the file is the rules, without Windows; the last one looks and does what the rules say.

use std::ffi::OsString;
use std::io;
use std::os::windows::process::CommandExt;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::time::{Duration, Instant};

use windows::core::HSTRING;
use windows::Win32::Foundation::{GetLastError, ERROR_ALREADY_EXISTS};
use windows::Win32::System::Threading::{CreateMutexW, CREATE_NO_WINDOW};

use crate::folder_processes::{self, Own};
use crate::win::{self, OwnedHandle};
use crate::world_part::plain_path;

const FLAG: &str = "--models-guard";
const LOOK: Duration = Duration::from_secs(2);
/// A restart, or the player who has thought better of it: the world may come back within this time.
pub const QUIET: Duration = Duration::from_secs(15);
/// Models that do not go within this time are left alone.
pub const ENDING: Duration = Duration::from_secs(15);
/// The guard before this one goes by its own look, and may not have looked since its launcher was opened again and closed.
const HANDOVER: Duration = Duration::from_secs(5);
const HANDOVER_LOOK: Duration = Duration::from_millis(500);

/// The program was started to be the guard, not the launcher.
pub fn is_asked(args: impl IntoIterator<Item = OsString>) -> bool {
    args.into_iter().any(|arg| arg == FLAG)
}

/// Whether a launcher that closes leaves a guard. `hides` - the windows of the servers were hidden: with their windows the player closes
/// the models himself, and before the page has said it nothing is promised. The page promises that the models close by themselves when
/// both servers have ended, and that has to come true also after a start that was not in time and after a launcher closed in the middle
/// of closing the rest: so any server counts, not the game server alone, and `between` - the launcher is on the way from one state of
/// the world to another. A Java that only may be a server is no reason: nothing says that there was a world at all.
pub fn is_needed(hides: bool, own: &Own, between: bool) -> bool {
    hides && !own.models.is_empty() && (between || own.surely_has_servers())
}

/// What a look came to.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Sight {
    /// A launcher with a window works.
    pub launcher: bool,
    /// Surely the models of this folder are there.
    pub models: bool,
    /// A server of this folder is there, or its start file, or a Java that may be one.
    pub servers: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Guard {
    /// Since when there are no servers.
    Watching(Option<Instant>),
    /// The models are told to end since that moment.
    Ending(Instant),
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Act {
    Wait,
    /// End the models of this very look.
    End,
    Leave,
}

impl Guard {
    /// `sight` - None: Windows gave no list.
    pub fn step(self, sight: Option<Sight>, now: Instant) -> (Self, Act) {
        let over = |since: Instant, limit: Duration| now.saturating_duration_since(since) >= limit;
        match (self, sight) {
            (_, Some(Sight { launcher: true, .. } | Sight { models: false, .. })) => (self, Act::Leave),
            (_, Some(Sight { servers: true, .. })) => (Guard::Watching(None), Act::Wait),
            (Guard::Ending(since), _) if over(since, ENDING) => (self, Act::Leave),
            (Guard::Ending(_), Some(_)) => (self, Act::End),
            (Guard::Ending(_), None) => (self, Act::Wait),
            // The quiet has to be seen all along.
            (Guard::Watching(_), None) => (Guard::Watching(None), Act::Wait),
            (Guard::Watching(Some(since)), Some(_)) if over(since, QUIET) => (Guard::Ending(now), Act::End),
            (Guard::Watching(since), Some(_)) => (Guard::Watching(since.or(Some(now))), Act::Wait),
        }
    }
}

/// A process with the name of this program.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Twin {
    pub pid: u32,
    /// None - closed to us.
    pub program: Option<PathBuf>,
    /// None - closed to us.
    pub line: Option<String>,
}

/// `me` - the pid of the guard, `program` - what it runs, `left_by` - the launcher that has left it here: that one is still closing.
/// Whatever cannot be read may be a launcher: then the guard goes, and nothing is ended.
pub fn is_launcher(twin: &Twin, me: u32, program: &Path, left_by: Option<u32>) -> bool {
    let same = |other: &PathBuf| plain_path(&other.to_string_lossy()) == plain_path(&program.to_string_lossy());
    twin.pid != me
        && Some(twin.pid) != left_by
        && twin.program.as_ref().is_none_or(same)
        && !twin.line.as_ref().is_some_and(|line| line.split_whitespace().any(|word| word.trim_matches('"') == FLAG))
}

/// The name of the lock of the guards of one folder. The number is the FNV-1a hash of the path: it is the same in every version of the
/// launcher, and a path itself may not stand in such a name.
pub fn lock_name(root: &Path) -> String {
    let path = plain_path(&root.to_string_lossy());
    let hash = path.bytes().fold(0xcbf2_9ce4_8422_2325_u64, |hash, byte| (hash ^ u64::from(byte)).wrapping_mul(0x0100_0000_01b3));
    format!(r"Local\L2SinglePlayer.models-guard.{hash:016x}")
}

// ------------------------------------------------------------------------------------------------------------------- the guard itself

/// Starts the guard of this folder and does not wait for it. It lives on without the launcher.
pub fn start(root: &Path) -> io::Result<()> {
    Command::new(std::env::current_exe()?)
        .arg(FLAG)
        .arg(crate::root::ROOT_ARGUMENT)
        .arg(std::path::absolute(root)?)
        // Not a folder of the game: it could not be renamed while the guard lives.
        .current_dir(win::system_folder()?)
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .creation_flags(CREATE_NO_WINDOW.0)
        .spawn()
        .map(|_| ())
}

/// None - this folder has a guard already, or Windows gave no lock. The lock goes with the program.
pub fn take_the_folder(root: &Path) -> Option<OwnedHandle> {
    let name = HSTRING::from(lock_name(root));
    // SAFETY: the name lives through both calls, and nothing of Windows is called between them; the handle is owned by the wrapper.
    let (handle, existed) = unsafe { (CreateMutexW(None, false, &name).map(OwnedHandle), GetLastError() == ERROR_ALREADY_EXISTS) };
    handle.ok().filter(|_| !existed)
}

/// The same, but a guard that is just going has this long to go.
pub fn take_over_the_folder(root: &Path, within: Duration) -> Option<OwnedHandle> {
    let begun = Instant::now();
    loop {
        let taken = take_the_folder(root);
        if taken.is_some() || begun.elapsed() >= within {
            return taken;
        }
        std::thread::sleep(HANDOVER_LOOK);
    }
}

/// The other processes of this program, and whether the one that has started the guard is still there.
struct Others {
    me: u32,
    program: PathBuf,
    left_by: Option<u32>,
}

impl Others {
    fn new() -> io::Result<Self> {
        let me = std::process::id();
        let left_by = win::processes()?.into_iter().find(|process| process.pid == me).map(|process| process.parent);
        Ok(Self { me, program: std::env::current_exe()?, left_by })
    }

    fn launcher_works(&mut self) -> io::Result<bool> {
        let list = win::processes()?;
        // Windows gives the pid of an ended process to another one: it is let off only until it has gone.
        self.left_by = self.left_by.filter(|pid| list.iter().any(|process| process.pid == *pid));
        let name = self.program.file_name().map(|name| name.to_string_lossy().into_owned()).unwrap_or_default();
        let twins = list.iter().filter(|process| process.name.eq_ignore_ascii_case(&name)).filter_map(|process| {
            let line = match win::command_line(process.pid) {
                // It has ended meanwhile.
                Ok(None) => return None,
                line => line.ok().flatten(),
            };
            Some(Twin { pid: process.pid, program: win::program_path(process.pid), line })
        });
        let (me, program, left_by) = (self.me, &self.program, self.left_by);
        Ok(twins.into_iter().any(|twin| is_launcher(&twin, me, program, left_by)))
    }
}

fn look(root: &Path, others: &mut Others) -> io::Result<(Sight, Own)> {
    let launcher = others.launcher_works()?;
    let own = folder_processes::sort(root, &folder_processes::list()?);
    Ok((Sight { launcher, models: !own.models.is_empty(), servers: own.has_servers() }, own))
}

/// The whole life of the guard.
pub fn run(root: &Path) {
    let Some(_alone) = take_over_the_folder(root, HANDOVER) else {
        return;
    };
    let Ok(mut others) = Others::new() else {
        return;
    };
    let mut guard = Guard::Watching(None);
    loop {
        std::thread::sleep(LOOK);
        let seen = look(root, &mut others).ok();
        let (next, act) = guard.step(seen.as_ref().map(|(sight, _)| *sight), Instant::now());
        guard = next;
        match act {
            Act::Wait => {}
            Act::End => {
                for process in seen.iter().flat_map(|(_, own)| &own.models) {
                    // Whether it went is seen by the next look.
                    let _ = folder_processes::end(process);
                }
            }
            Act::Leave => return,
        }
    }
}
