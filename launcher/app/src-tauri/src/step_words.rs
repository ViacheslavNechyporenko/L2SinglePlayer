// How a step of setup\ has ended: by its exit code and by what it has written of itself this time, in its log and on its screen.

use std::path::Path;
use std::time::SystemTime;

use crate::hidden_step::{written, FailureKind, StepFailure};
use crate::setup_plan::StepFile;
use crate::text::{last_log_end, read_text, FileText};

fn text(file: &Path) -> String {
    match read_text(file) {
        FileText::Text(text) => text,
        FileText::Absent | FileText::Unreadable => String::new(),
    }
}

/// What a step has written of its own end.
pub enum Said {
    Finished,
    /// Why, in its own words.
    Failed(String),
    Nothing,
}

impl Said {
    /// `before` - when its log was written last before it: an old "FINISHED" says nothing of this run.
    pub fn by(step: &StepFile, before: Option<SystemTime>, log: &Path, screen: &Path) -> Self {
        let log = if written(log) == before { String::new() } else { text(log) };
        if last_log_end(&log) == Some(format!("SETUP {} FINISHED", step.number).as_str()) {
            return Self::Finished;
        }
        // The steps say more after it: a stack, "the database is stopped again".
        let failed = format!("SETUP {} FAILED", step.number);
        let reason = |text: &str| text.lines().map(str::trim).rfind(|line| line.starts_with(&failed)).map(str::to_string);
        // A refusal is said on the screen only.
        reason(&log).or_else(|| reason(&text(screen))).map_or(Self::Nothing, Self::Failed)
    }

    /// None - the words do not say that it failed.
    pub fn failure(self) -> Option<StepFailure> {
        match self {
            Self::Failed(reason) => Some(StepFailure { kind: FailureKind::Failed, details: Some(reason) }),
            Self::Finished | Self::Nothing => None,
        }
    }
}

/// How a step has ended; None - well.
pub fn judge(step: &StepFile, code: i32, before: Option<SystemTime>, log: &Path, screen: &Path) -> Option<StepFailure> {
    let said = Said::by(step, before, log, screen);
    if code == 0 && matches!(said, Said::Finished) {
        return None;
    }
    said.failure().or_else(|| {
        // Not one line of the script ran.
        let not_started = written(log) == before && code != 0;
        let last = text(screen).lines().map(str::trim).rfind(|line| !line.is_empty()).map(str::to_string);
        Some(StepFailure {
            kind: if not_started { FailureKind::NotStarted } else { FailureKind::Failed },
            details: Some(last.unwrap_or_else(|| format!("exit code {code}"))),
        })
    })
}
