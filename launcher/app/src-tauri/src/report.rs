// The report on the bots (step 17 of the setup, setup\17_report.ps1) and the folder of the logs. The step reads the logs, writes
// report_<time>.txt beside them and opens it in the Notepad; here is only for how many hours to ask and whether it was made.

use std::fs::{self, File};
use std::path::{Path, PathBuf};
use std::time::{Duration, SystemTime};

use serde::Serialize;

use crate::hidden_step::{End, FailureKind, Step, StepFailure};

const STEP: &str = r"setup\17_report.ps1";
const BOT_LOGS: &str = r"server\game\log\aibots";
const SERVER_LOGS: &str = r"server\game\log";
/// The last hours of the world to look at.
const HOURS: u64 = 3;
const SECONDS_OF_HOUR: u64 = 3600;
/// The logs of three busy hours are more than a gigabyte, and the step reads them line by line. Longer than this it hangs.
const STEP_LIMIT: Duration = Duration::from_secs(30 * 60);

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum ReportState {
    Ready,
    /// The bots have written nothing yet.
    NoLogs,
    /// This version of the project has no such step.
    NoStep,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Report {
    pub state: ReportState,
    /// There is a folder of logs to open.
    pub logs: bool,
}

/// The newest file `<start>*<end>` of a folder and when it was written.
fn newest(folder: &Path, start: &str, end: &str) -> Option<(SystemTime, PathBuf)> {
    let named = |name: &str| name.starts_with(start) && name.ends_with(end);
    let files = fs::read_dir(folder).ok()?.flatten().filter(|entry| named(&entry.file_name().to_string_lossy().to_lowercase()));
    let written = |entry: &fs::DirEntry| entry.metadata().ok().filter(|meta| meta.is_file())?.modified().ok();
    files.filter_map(|entry| Some((written(&entry)?, entry.path()))).max()
}

/// The last record of the bots: their log is debug.log, the older parts debug.1.log and so on.
pub fn last_record(root: &Path) -> Option<SystemTime> {
    newest(&root.join(BOT_LOGS), "debug", ".log").map(|(time, _)| time)
}

/// While the server keeps its log open, the folder shows an old time and size of it; opened and closed by anyone, it shows the
/// true ones. The step chooses the logs by the same list. File::open shares everything, so the server can still rename its log.
pub fn refresh(root: &Path) {
    let folder = root.join(BOT_LOGS);
    for log in [Some(folder.join("debug.log")), newest(&folder, "debug", ".log").map(|(_, log)| log)].into_iter().flatten() {
        // Not opened: the time stays as the folder shows it.
        let _ = File::open(log);
    }
}

/// The report itself; that of one bot is report_bot_*.txt, and the launcher never asks for it.
pub fn last_report(root: &Path) -> Option<SystemTime> {
    newest(&root.join(BOT_LOGS), "report_", ".txt").map(|(time, _)| time)
}

pub fn look(root: &Path) -> Report {
    let state = if !root.join(STEP).is_file() {
        ReportState::NoStep
    } else if last_record(root).is_none() {
        ReportState::NoLogs
    } else {
        ReportState::Ready
    };
    Report { state, logs: logs_folder(root).is_some() }
}

pub fn logs_folder(root: &Path) -> Option<PathBuf> {
    [BOT_LOGS, SERVER_LOGS].into_iter().map(|folder| root.join(folder)).find(|folder| folder.is_dir())
}

/// The step counts the hours back from now: a world stopped yesterday would give an empty report. A record of the future (the
/// clock was moved) counts as of now.
pub fn hours(now: SystemTime, last: SystemTime) -> u64 {
    let passed = now.duration_since(last).unwrap_or_default();
    let whole = passed.as_secs() + u64::from(passed.subsec_nanos() > 0);
    whole.div_ceil(SECONDS_OF_HOUR) + HOURS
}

pub fn step(hours: u64) -> Step {
    Step { file: STEP, args: vec!["-Hours".to_string(), hours.to_string()], limit: STEP_LIMIT }
}

/// The step says nothing of success: it is the new file. `before`, `after` - last_report around the step.
pub fn failure(end: std::io::Result<End>, before: Option<SystemTime>, after: Option<SystemTime>) -> Option<StepFailure> {
    match end {
        Err(error) => Some(StepFailure { kind: FailureKind::NotStarted, details: Some(error.to_string()) }),
        Ok(End::TimedOut) => Some(StepFailure::plain(FailureKind::TimedOut)),
        Ok(End::Code(0)) if after.is_some() && after != before => None,
        Ok(End::Code(code)) => Some(StepFailure { kind: FailureKind::Failed, details: Some(format!("exit code {code}")) }),
    }
}
