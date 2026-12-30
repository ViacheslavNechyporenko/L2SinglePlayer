// Runs a step of the setup folder without a window, as its .bat would: the same script, only nobody has to press a key after it.
// The input is closed, so a question of the step gets an empty answer at once.
// A step outlives the launcher that has started it; the next launcher finds it again by the identity of its process.

use std::collections::HashMap;
use std::fs::{self, File};
use std::io;
use std::os::windows::io::{AsRawHandle, FromRawHandle, OwnedHandle};
use std::os::windows::process::CommandExt;
use std::path::Path;
use std::process::{Child, Command, Stdio};
use std::time::{Duration, Instant, SystemTime};

use serde::{Deserialize, Serialize};
use windows::Win32::Foundation::{ERROR_ACCESS_DENIED, HANDLE, WAIT_OBJECT_0, WAIT_TIMEOUT};
use windows::Win32::System::Threading::{
    GetExitCodeProcess, OpenProcess, WaitForSingleObject, CREATE_NO_WINDOW, PROCESS_QUERY_LIMITED_INFORMATION, PROCESS_SYNCHRONIZE,
};

use crate::step_lock::is_held;
use crate::text::{last_log_end, read_text, FileText};
use crate::win;

/// In the folder of Windows itself: a search by PATH could find another program with this name.
pub const POWERSHELL: &str = r"WindowsPowerShell\v1.0\powershell.exe";
/// What a step is started through (`start`): the process of a record is one of these.
const SHELL: &str = "cmd.exe";
/// Between two looks whether the step is over.
const LOOK: Duration = Duration::from_millis(50);

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Step {
    /// From the project folder.
    pub file: &'static str,
    /// Made by the core alone: nothing of the page gets here.
    pub args: Vec<String>,
    /// A step that takes longer is stopped.
    pub limit: Duration,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum End {
    /// The exit code.
    Code(i32),
    TimedOut,
}

/// The thread of the call waits for the end of the step.
pub fn run(root: &Path, step: &Step) -> io::Result<End> {
    let mut child = Command::new(win::system_folder()?.join(POWERSHELL))
        .args(["-NoProfile", "-ExecutionPolicy", "Bypass", "-File"])
        .arg(root.join(step.file))
        .args(&step.args)
        .current_dir(root)
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .creation_flags(CREATE_NO_WINDOW.0)
        .spawn()?;
    let started = Instant::now();
    loop {
        if let Some(status) = child.try_wait()? {
            return Ok(End::Code(status.code().unwrap_or(-1)));
        }
        if started.elapsed() >= step.limit {
            // Refused only when it has just ended by itself; the wait is short either way.
            let _ = child.kill();
            child.wait()?;
            return Ok(End::TimedOut);
        }
        std::thread::sleep(LOOK);
    }
}

/// One process and no other: Windows gives the pid of an ended one to somebody else.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct Identity {
    pub pid: u32,
    /// As win::created tells it.
    pub created: u64,
}

/// A step that goes on by itself. To forget it is not to stop it: nobody may break a step off in the middle.
pub trait Going: Send {
    /// None - it has not ended yet.
    fn code(&mut self) -> io::Result<Option<i32>>;
    /// None - Windows did not tell.
    fn identity(&self) -> Option<Identity>;
}

impl Going for Child {
    fn code(&mut self) -> io::Result<Option<i32>> {
        Ok(self.try_wait()?.map(|status| status.code().unwrap_or(-1)))
    }

    fn identity(&self) -> Option<Identity> {
        Some(Identity { pid: self.id(), created: win::created(HANDLE(self.as_raw_handle())).ok()? })
    }
}

/// A step started by another launcher. Nobody gets its pid while this handle is open, and the handle has no right to end it.
struct Found {
    process: OwnedHandle,
    identity: Identity,
}

impl Going for Found {
    fn code(&mut self) -> io::Result<Option<i32>> {
        let process = HANDLE(self.process.as_raw_handle());
        // SAFETY: the handle is open; a wait of 0 ms only looks.
        match unsafe { WaitForSingleObject(process, 0) } {
            WAIT_TIMEOUT => return Ok(None),
            WAIT_OBJECT_0 => {}
            _ => return Err(io::Error::last_os_error()),
        }
        let mut code = 0u32;
        // SAFETY: the handle is open and `code` is writable.
        unsafe { GetExitCodeProcess(process, &mut code) }?;
        Ok(Some(code as i32))
    }

    fn identity(&self) -> Option<Identity> {
        Some(self.identity)
    }
}

/// What became of a step another launcher has started.
pub enum Sought {
    Works(Box<dyn Going>),
    /// It works, and Windows does not let this launcher near it: it is of the administrator or of another user.
    Closed,
    /// It has ended, or its pid is of another process now.
    Gone,
}

/// Windows has refused to open this process. The pid of a step that ended long ago may be that of a service now, and those are closed to
/// us for good: only the program a step is started through can be the step. `names` - None: Windows does not tell.
fn refused(pid: u32, names: Option<&HashMap<u32, String>>) -> Sought {
    let is_shell = |names: &HashMap<u32, String>| names.get(&pid).is_some_and(|name| name.eq_ignore_ascii_case(SHELL));
    if names.is_none_or(is_shell) {
        Sought::Closed
    } else {
        Sought::Gone
    }
}

/// The very process of the record.
pub fn find(identity: Identity) -> Sought {
    find_among(identity, || win::process_names().ok())
}

/// `names` - of every process by its pid; asked for only when this one is closed.
pub fn find_among(identity: Identity, names: impl FnOnce() -> Option<HashMap<u32, String>>) -> Sought {
    // SAFETY: no memory is passed; the handle is owned right below.
    let process = match unsafe { OpenProcess(PROCESS_SYNCHRONIZE | PROCESS_QUERY_LIMITED_INFORMATION, false, identity.pid) } {
        Ok(process) => process,
        Err(error) if error.code() == ERROR_ACCESS_DENIED.to_hresult() => {
            return refused(identity.pid, names().as_ref());
        }
        Err(_) => return Sought::Gone,
    };
    // SAFETY: the handle has just been opened, and nobody else closes it.
    let process = unsafe { OwnedHandle::from_raw_handle(process.0) };
    if win::created(HANDLE(process.as_raw_handle())).ok() != Some(identity.created) {
        return Sought::Gone;
    }
    let mut found = Found { process, identity };
    // One that has ended stays openable while somebody holds it.
    match found.code() {
        Ok(None) => Sought::Works(Box::new(found)),
        _ => Sought::Gone,
    }
}

/// Starts a step with its screen written to a file, begun anew, and does not wait for it. A file and not a pipe: when the launcher is
/// closed the step goes on, and a broken pipe would fail its next word. Through cmd, as its .bat does: "chcp 65001" is what makes the
/// words of Windows on that screen UTF-8.
pub fn start(root: &Path, file: &str, args: &[String], screen: &Path) -> io::Result<Child> {
    let system = win::system_folder()?;
    let screen = File::create(screen)?;
    let mut line = format!(
        r#"/d /s /c "chcp 65001 >nul & "{}" -NoProfile -ExecutionPolicy Bypass -File "{}""#,
        system.join(POWERSHELL).display(),
        root.join(file).display(),
    );
    // Made by the core alone: the name of a branch or of a build.
    for arg in args {
        line.push(' ');
        line.push_str(arg);
    }
    line.push('"');
    Command::new(system.join(SHELL))
        .raw_arg(line)
        .current_dir(root)
        .stdin(Stdio::null())
        .stdout(screen.try_clone()?)
        .stderr(screen)
        .creation_flags(CREATE_NO_WINDOW.0)
        .spawn()
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum FailureKind {
    /// Windows did not start it, or PowerShell refused to run the script.
    NotStarted,
    TimedOut,
    Failed,
    /// The same step runs already.
    Busy,
    /// Something stands in its way; the fresh state says what.
    Closed,
    /// The folder has no file of the step; `details` - its path from the project folder.
    NoStep,
    /// The database of this folder is one of the system, and its step has not finished: only the wizard goes on with it.
    WizardDatabase,
    /// The game of the folder the player has shown is open: its files are held.
    GameOpen,
    /// The name of the folder the player has shown is not one a command line can carry.
    StrangePath,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct StepFailure {
    pub kind: FailureKind,
    /// The words of Windows or the last line of the log, as they are.
    pub details: Option<String>,
}

impl StepFailure {
    pub fn plain(kind: FailureKind) -> Self {
        Self { kind, details: None }
    }
}

/// When a file was written last; None - there is no file.
pub fn written(file: &Path) -> Option<SystemTime> {
    fs::metadata(file).and_then(|meta| meta.modified()).ok()
}

/// The exit code of a step that has ended by itself.
pub fn exit_code(end: io::Result<End>) -> Result<i32, StepFailure> {
    match end {
        Err(error) => Err(StepFailure { kind: FailureKind::NotStarted, details: Some(error.to_string()) }),
        Ok(End::TimedOut) => Err(StepFailure::plain(FailureKind::TimedOut)),
        Ok(End::Code(code)) => Ok(code),
    }
}

/// How a step with a log has ended; None - well. `before` - when the log was written last before the step: every step begins it
/// anew, so an old log says nothing of this run, least of all "FINISHED".
pub fn failure(end: io::Result<End>, log: &Path, before: Option<SystemTime>, finished: &str) -> Option<StepFailure> {
    let code = match exit_code(end) {
        Ok(code) => code,
        Err(failure) => return Some(failure),
    };
    let silent = written(log) == before;
    let text = match read_text(log) {
        FileText::Text(text) if !silent => text,
        _ => String::new(),
    };
    if code == 0 && last_log_end(&text) == Some(finished) {
        return None;
    }
    let last = text.lines().map(str::trim).rfind(|line| !line.is_empty());
    Some(StepFailure {
        // An error before the first line of the log: not one line of the script ran.
        kind: if silent && code != 0 { FailureKind::NotStarted } else { FailureKind::Failed },
        details: Some(last.map_or_else(|| format!("exit code {code}"), str::to_string)),
    })
}

/// The same of a step that is refused while another run of it holds `lock`. It says so on its screen alone, which nobody sees, and ends
/// with the code of any other failure; the log meanwhile is of the other run, and its last line is not about ours. Our process has ended:
/// a lock that is held now is not its own. Nor is a good end in the log of a step that has ended badly: the other run has just come to it.
pub fn failure_under_lock(
    end: io::Result<End>,
    log: &Path,
    lock: &Path,
    before: Option<SystemTime>,
    finished: &str,
) -> Option<StepFailure> {
    let is_refusal = matches!(end, Ok(End::Code(code)) if code != 0);
    let failure = failure(end, log, before, finished)?;
    let is_of_another = || failure.kind == FailureKind::Failed && failure.details.as_deref().and_then(last_log_end) == Some(finished);
    Some(if is_refusal && (is_held(lock) || is_of_another()) { StepFailure::plain(FailureKind::Busy) } else { failure })
}
