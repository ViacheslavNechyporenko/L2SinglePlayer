// The way into the game: one line in the file hosts of Windows sends the client to the server of this computer. Step 03 writes it, and
// only with the rights of the administrator, so Windows asks the player. His answer may take long: the question has a thread of its own,
// and neither a check nor an installation waits for it. A "no" is no trouble: only "Play" stays closed until he allows it.

use std::fs;
use std::io;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, MutexGuard, PoisonError};
use std::time::Duration;

use serde::Serialize;

use crate::client_windows::is_refusal;
use crate::hidden_step::{exit_code, written, FailureKind, Step, StepFailure};
use crate::outside::Outside;
use crate::text::{hosts_has_login, read_text, FileText};

const FILE: &str = r"setup\03_client.ps1";
const LOG: &str = r"setup\logs\03_client.log";
const FAILED: &str = "SETUP 03 FAILED";
/// From the "yes" of the player on. After it the page speaks of a step that is late, and nobody stops that one.
const LIMIT: Duration = Duration::from_secs(120);

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "kind", rename_all = "camelCase")]
pub enum Entry {
    Open,
    /// The line is not there, and nobody was asked about it.
    Closed,
    /// Windows asks the player right now, or the step writes the line.
    Asking,
    /// The step still works after its usual time.
    Slow,
    /// The player said no.
    Refused,
    Failed { failure: StepFailure },
}

#[derive(Default)]
struct State {
    /// Until the process is gone: two of them must not write the same file.
    asking: bool,
    late: bool,
    /// How the last question has ended; None - well, or there was none.
    end: Option<Entry>,
}

#[derive(Default)]
pub struct EntryQuestion(Mutex<State>);

pub fn is_open(hosts: &Path) -> bool {
    matches!(read_text(hosts), FileText::Text(text) if hosts_has_login(&text))
}

impl EntryQuestion {
    fn lock(&self) -> MutexGuard<'_, State> {
        self.0.lock().unwrap_or_else(PoisonError::into_inner)
    }

    pub fn view(&self, hosts: &Path) -> Entry {
        let state = self.lock();
        if state.asking && !state.late {
            Entry::Asking
        } else if is_open(hosts) {
            Entry::Open
        } else if state.asking {
            Entry::Slow
        } else {
            state.end.clone().unwrap_or(Entry::Closed)
        }
    }

    /// Asks, unless the line is there or the question is open already.
    pub fn ask(self: &Arc<Self>, root: &Path, hosts: PathBuf, outside: Arc<dyn Outside>) {
        let mut state = self.lock();
        if state.asking || is_open(&hosts) {
            return;
        }
        let (question, root) = (self.clone(), root.to_path_buf());
        let started = std::thread::Builder::new().name("entry".into()).spawn(move || {
            let mut answer = Answer { question: question.clone(), end: Some(failed(FailureKind::Failed, None)) };
            answer.end = run(&root, &hosts, &*outside, &|| question.lock().late = true);
        });
        // The thread waits for this lock before it tells how it has ended.
        state.asking = started.is_ok();
        state.end = started.err().map(|error| failed(FailureKind::NotStarted, Some(error.to_string())));
    }
}

/// Whatever happens in the thread, the question must not stay open for good.
struct Answer {
    question: Arc<EntryQuestion>,
    end: Option<Entry>,
}

impl Drop for Answer {
    fn drop(&mut self) {
        *self.question.lock() = State { end: self.end.take(), ..State::default() };
    }
}

fn failed(kind: FailureKind, details: Option<String>) -> Entry {
    Entry::Failed { failure: StepFailure { kind, details } }
}

/// None - the line is there now. `late` is called when the step does not come to its end in its usual time.
fn run(root: &Path, hosts: &Path, outside: &dyn Outside, late: &dyn Fn()) -> Option<Entry> {
    if !root.join(FILE).is_file() {
        return Some(failed(FailureKind::NoStep, Some(FILE.to_string())));
    }
    let log = root.join(LOG);
    // The step does not make the folder of its log.
    if let Some(folder) = log.parent() {
        if let Err(error) = fs::create_dir_all(folder) {
            return Some(failed(FailureKind::NotStarted, Some(error.to_string())));
        }
    }
    let before = written(&log);
    let end = outside.run_as_administrator(root, &Step { file: FILE, args: Vec::new(), limit: LIMIT }, late);
    judge(end, &log, before, hosts)
}

fn judge(end: io::Result<crate::hidden_step::End>, log: &Path, before: Option<std::time::SystemTime>, hosts: &Path) -> Option<Entry> {
    if end.as_ref().is_err_and(is_refusal) {
        return Some(Entry::Refused);
    }
    // The line itself is what counts, whatever the step has said of its end.
    if is_open(hosts) {
        return None;
    }
    let code = match exit_code(end) {
        Ok(code) => code,
        Err(failure) => return Some(Entry::Failed { failure }),
    };
    let text = match read_text(log) {
        FileText::Text(text) if written(log) != before => text,
        _ => String::new(),
    };
    // It gives advice after this line.
    let reason = text.lines().map(str::trim).rfind(|line| line.starts_with(FAILED)).map(str::to_string);
    Some(failed(FailureKind::Failed, Some(reason.unwrap_or_else(|| format!("exit code {code}")))))
}
