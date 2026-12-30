// How a work of the launcher has ended, as the page is told of it, and whether what broke off has been done since.

use serde::Serialize;

use crate::hidden_step::{written, StepFailure};
use crate::population::Waves;
use crate::repair_plan;
use crate::setup_view::Known;
use crate::setup_plan::{JobKind, StageId, StepFile, STEP_BOTS, STEP_SCHEMA};
use crate::setup_progress::{StageState, StageView};
use crate::setup_record::Record;

/// Why the world did not fall asleep as it should: with its saving confirmed and nothing of the folder left at work.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Awake {
    /// It has gone, and its log does not say that it was saved.
    Unknown,
    Forced,
    /// Something of the folder is still at work, or it is not known whether it is.
    Left,
    Cancelled,
    /// The server has not begun to stop, or it works again.
    Refused,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "kind", rename_all = "camelCase")]
pub enum JobResult {
    /// `changed` - the version of the project is another one now; always so after an installation.
    Done { changed: bool },
    Failed { stage: StageId, failure: StepFailure },
    /// It ended without a launcher and is not done: `stage` - the first one that is left.
    Broken { stage: StageId },
    /// The player has stopped the download: `stage` - the first one that is left. Nothing has gone wrong, and it goes on from here by a press.
    Stopped { stage: StageId },
    /// No step was begun.
    NotAsleep { why: Awake },
    /// No step was begun, and the world was not touched.
    NotFit { why: Unfit },
}

/// Why the new version was not taken.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Unfit {
    /// It does not know a database in the game folder, and this folder has one: the world would not wake with it.
    NoLocalDb,
    /// It asks for a newer launcher (launcher_contract.rs).
    OldLauncher,
    /// It is of another channel and older than the one that is here: the bots of a newer version may not fit it.
    Older,
    /// There was nobody to ask or no answer.
    Unknown,
}

/// A stage beside the server that has failed while the work went on.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct Fallen {
    pub stage: StageId,
    pub failure: StepFailure,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct JobEnd {
    pub kind: JobKind,
    pub result: JobResult,
    /// The bot AI model, the game and the voice do not wait for the good end of each other: what became of those `result` does not tell of,
    /// in the order they came. Before them the order for the bots: `result` never tells of it, the world is whole without it.
    pub also: Vec<Fallen>,
    pub stages: Vec<StageView>,
    pub seconds: u64,
    /// The bots the player has ordered with an installation that has not come to them: he is asked about them again.
    pub population: Option<Waves>,
}

/// `ordered` - with the whole work.
pub fn not_come_to(stages: &[StageView], ordered: Option<Waves>) -> Option<Waves> {
    let waits = stages.iter().any(|stage| stage.id == StageId::Population && stage.state == StageState::Waiting);
    ordered.filter(|_| waits)
}

/// `result` - of the last step that was run; `fallen` - what has failed before it and was not waited for.
pub fn settle(result: JobResult, fallen: Vec<Fallen>) -> (JobResult, Vec<Fallen>) {
    let (mut also, mut fallen): (Vec<_>, Vec<_>) = fallen.into_iter().partition(|one| one.stage == StageId::Population);
    let result = match result {
        JobResult::Failed { stage, failure } => {
            fallen.push(Fallen { stage, failure });
            None
        }
        JobResult::Done { .. } if !fallen.is_empty() => None,
        other => Some(other),
    };
    let result = result.unwrap_or_else(|| {
        let Fallen { stage, failure } = fallen.remove(0);
        JobResult::Failed { stage, failure }
    });
    also.append(&mut fallen);
    (result, also)
}

/// These two alone are known only by the last line of a log, and it may be of a time before the work.
const BY_LOG: [(StageId, &StepFile); 2] = [(StageId::Schema, &STEP_SCHEMA), (StageId::Bots, &STEP_BOTS)];

impl JobEnd {
    /// The server is in place, only the bot AI model did not come out.
    pub fn failed_at_llm(&self) -> bool {
        let of_result = matches!(&self.result, JobResult::Failed { stage, .. } if stage.is_llm());
        of_result || self.also.iter().any(|fallen| fallen.stage.is_llm())
    }

    /// Of such an end is told until nothing of the work is left, also by the next launcher.
    pub fn is_kept(&self) -> bool {
        matches!(self.result, JobResult::Broken { .. } | JobResult::Stopped { .. })
    }

    /// What has not begun, or was broken off.
    fn left(&self) -> impl Iterator<Item = StageId> + '_ {
        self.stages.iter().filter(|stage| stage.state == StageState::Waiting).map(|stage| stage.id)
    }

    /// The stages of the server an installation that broke off has not come to, and the folder looks whole without them.
    pub fn left_unseen(&self, known: &Known, record: &Record) -> Vec<StageId> {
        if self.kind != JobKind::Install || !matches!(self.result, JobResult::Broken { .. }) {
            return Vec::new();
        }
        let is_old = |step: &StepFile| written(&known.root.join(step.log)).is_none_or(|time| time <= record.begun);
        let by_log = |stage: &StageId| BY_LOG.iter().any(|(one, step)| one == stage && is_old(step));
        self.left().filter(by_log).collect()
    }

    /// `known` - of a look at a folder where nothing works; `record` - of this work. What broke off may have been done since, by the
    /// wizard for one.
    pub fn is_done_since(&self, known: &Known, record: &Record) -> bool {
        let (JobResult::Broken { stage } | JobResult::Stopped { stage }) = &self.result else {
            return false;
        };
        let aside_left = self.left().any(|stage| {
            (stage.is_llm() && known.install.llm.is_some())
                || (stage == StageId::Client && known.install.client.is_some())
                || (stage == StageId::Voice && known.install.voice.is_some())
        });
        if stage.is_aside() {
            return !aside_left;
        }
        match self.kind {
            JobKind::Install => !aside_left && known.install.stages.is_empty() && self.left_unseen(known, record).is_empty(),
            // The new version is here to the last file, and the bots are built of it.
            JobKind::Update => {
                let is_new = known.folder.sha().is_some_and(|now| Some(now) != record.commit.as_deref());
                is_new && !known.unfinished && !known.install.stages.contains(&StageId::Bots)
            }
            kind => repair_plan::is_over(kind, *stage, known, record.begun),
        }
    }
}
