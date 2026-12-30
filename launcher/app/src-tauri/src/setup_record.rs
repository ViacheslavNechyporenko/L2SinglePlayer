// What a launcher that is opened anew has to know of the work of the one before it: setup\logs\launcher_job.json, written anew after the
// start of every step. The stages with their times, which of them the running step makes, and the process of that step. No command and no
// path is in it, and of the arguments only the four numbers of the population, looked at by their bounds: the steps are made anew by the
// names of the stages, so whatever somebody writes there, nothing but a step of setup_plan.rs is ever run. A record that is not
// understood to the last word is no record.

use std::fs;
use std::io;
use std::path::Path;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use serde::{Deserialize, Serialize};

use crate::hidden_step::Identity;
use crate::population::Waves;
use crate::setup_plan::{runs_with, stages_of, update_under_way, JobKind, Run, StageId, Stranger};
use crate::setup_progress::{Progress, Stage, StageState};
use crate::text::read_bytes_patiently;

const FILE: &str = r"setup\logs\launcher_job.json";
/// A file cut in the middle must never get the name of the whole one.
const DRAFT: &str = r"setup\logs\launcher_job.json.tmp";
const FORMAT: u32 = 1;

const STAGES: [StageId; 21] = [
    StageId::Look,
    StageId::Asleep,
    StageId::Download,
    StageId::Replace,
    StageId::Core,
    StageId::Database,
    StageId::Schema,
    StageId::Bots,
    StageId::Geodata,
    StageId::GeodataGet,
    StageId::Population,
    StageId::Aside,
    StageId::NewDatabase,
    StageId::Swap,
    StageId::Seal,
    StageId::CoreFresh,
    StageId::LlmCuda,
    StageId::LlmVulkan,
    StageId::LlmCpu,
    StageId::Client,
    StageId::Voice,
];

/// Not the words of the page: for it the three builds of the bot AI model are one stage.
const fn word(stage: StageId) -> &'static str {
    match stage {
        StageId::Look => "look",
        StageId::Asleep => "asleep",
        StageId::Download => "download",
        StageId::Replace => "replace",
        StageId::Core => "core",
        StageId::Database => "database",
        StageId::Schema => "schema",
        StageId::Bots => "bots",
        StageId::Geodata => "geodata",
        StageId::GeodataGet => "geodataGet",
        StageId::Population => "population",
        StageId::Aside => "aside",
        StageId::NewDatabase => "newDatabase",
        StageId::Swap => "swap",
        StageId::Seal => "seal",
        StageId::CoreFresh => "coreFresh",
        StageId::LlmCuda => "llmCuda",
        StageId::LlmVulkan => "llmVulkan",
        StageId::LlmCpu => "llmCpu",
        StageId::Client => "client",
        StageId::Voice => "voice",
    }
}

fn stage_of(name: &str) -> Option<StageId> {
    STAGES.into_iter().find(|stage| word(*stage) == name)
}

/// Whether a work of this kind ever has this stage: a record that says otherwise is not one of ours.
fn has(kind: JobKind, stage: StageId) -> bool {
    use StageId::{
        Aside, Asleep, Bots, Core, CoreFresh, Database, Download, Geodata, GeodataGet, Look, NewDatabase, Population, Replace, Schema, Seal, Swap,
    };
    match kind {
        JobKind::Install => {
            stage.is_aside() || matches!(stage, Asleep | Core | Database | Schema | Bots | Geodata | GeodataGet | Population)
        },
        JobKind::Update => matches!(stage, Look | Asleep | Download | Replace | Bots),
        JobKind::Llm => stage.is_aside(),
        JobKind::Client => matches!(stage, StageId::Client | StageId::Voice),
        JobKind::Voice => stage == StageId::Voice,
        JobKind::Access => matches!(stage, Database | Schema),
        JobKind::Reset => matches!(stage, Aside | NewDatabase | Schema | Seal),
        JobKind::Return => matches!(stage, Swap | Schema | Seal),
        // Step 01 may set the server aside, and then more than the bots is missing.
        JobKind::Rebuild => matches!(stage, Core | CoreFresh | Database | Schema | Bots | Geodata | GeodataGet),
    }
}

/// The clock of the launcher against the clock of Windows: only the second one goes on when the launcher is closed.
#[derive(Debug, Clone, Copy)]
pub struct Clock {
    pub instant: Instant,
    pub time: SystemTime,
}

impl Clock {
    pub fn now() -> Self {
        Self { instant: Instant::now(), time: SystemTime::now() }
    }

    /// A time beyond all counting is taken for the one of the clock itself.
    pub fn instant(&self, time: SystemTime) -> Instant {
        let moved = match time.duration_since(self.time) {
            Ok(later) => self.instant.checked_add(later),
            Err(earlier) => self.instant.checked_sub(earlier.duration()),
        };
        moved.unwrap_or(self.instant)
    }

    fn time(&self, instant: Instant) -> SystemTime {
        let moved = match instant.checked_duration_since(self.instant) {
            Some(later) => self.time.checked_add(later),
            None => self.time.checked_sub(self.instant.saturating_duration_since(instant)),
        };
        moved.unwrap_or(self.time)
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Past {
    pub id: StageId,
    pub state: StageState,
    pub begun: Option<SystemTime>,
    pub ended: Option<SystemTime>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Record {
    pub kind: JobKind,
    /// The beginning of the whole work.
    pub begun: SystemTime,
    pub stages: Vec<Past>,
    /// The step that was started last, and those after it.
    pub run: Run,
    pub rest: Vec<Run>,
    pub process: Identity,
    /// When the log of that step was written last before it.
    pub log_before: Option<SystemTime>,
    /// Of the folder before the work: whether an update has changed the version.
    pub commit: Option<String>,
    /// The numbers of the stage `Population`.
    pub population: Option<Waves>,
    /// The player has stopped the work here: the next launcher does not go on by itself, and it ends the step if that one still works.
    pub stopped: bool,
}

impl Record {
    /// `run` has just begun, and `progress` knows it.
    pub fn of(
        progress: &Progress,
        run: &Run,
        process: Identity,
        log_before: Option<SystemTime>,
        commit: Option<String>,
        population: Option<Waves>,
    ) -> Self {
        let clock = Clock::now();
        let (begun, stages) = progress.course();
        let time = |instant: Option<Instant>| instant.map(|instant| clock.time(instant));
        let ids: Vec<StageId> = stages.iter().map(|stage| stage.id).collect();
        let after = ids.iter().rposition(|id| run.stages.contains(id)).map_or(ids.len(), |last| last + 1);
        Self {
            kind: progress.kind(),
            begun: clock.time(begun),
            stages: stages.iter().map(|one| Past { id: one.id, state: one.state, begun: time(one.begun), ended: time(one.ended) }).collect(),
            run: run.clone(),
            rest: runs_with(&ids[after..], population),
            process,
            log_before,
            commit,
            population,
            stopped: false,
        }
    }

    /// When the step was started.
    pub fn step_begun(&self) -> SystemTime {
        let first = self.stages.iter().find(|stage| self.run.stages.contains(&stage.id));
        first.and_then(|stage| stage.begun).unwrap_or(self.begun)
    }

    /// What its step is to a launcher it does not work for.
    pub fn stranger(&self) -> Stranger {
        if self.run.stages.iter().any(|stage| stage.is_llm()) {
            Stranger::Llm
        } else if self.run.stages.contains(&StageId::Client) {
            Stranger::Client
        } else if self.run.stages.contains(&StageId::Voice) {
            Stranger::Voice
        } else {
            Stranger::Server
        }
    }

    /// The work as it was right before the step.
    pub fn progress(&self, clock: &Clock) -> Progress {
        let instant = |time: Option<SystemTime>| time.map(|time| clock.instant(time));
        let stage = |past: &Past| Stage { id: past.id, state: past.state, begun: instant(past.begun), ended: instant(past.ended) };
        Progress::restore(self.kind, clock.instant(self.begun), self.stages.iter().map(stage).collect())
    }
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct WrittenStage {
    id: String,
    state: StageState,
    begun: Option<u64>,
    ended: Option<u64>,
}

/// The file itself. The times are ms since 1970, only `log_before` is in units of 100 ns: it is compared to the last one of them.
#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Written {
    format: u32,
    kind: JobKind,
    begun: u64,
    stages: Vec<WrittenStage>,
    /// Those of the running step.
    running: Vec<String>,
    step: String,
    process: Identity,
    log_before: Option<u64>,
    commit: Option<String>,
    /// A launcher that knew nothing of these two has not written them.
    #[serde(default)]
    population: Option<Waves>,
    #[serde(default)]
    stopped: bool,
}

const UNIT: u64 = 100;

fn since_1970(time: SystemTime) -> Duration {
    time.duration_since(UNIX_EPOCH).unwrap_or_default()
}

fn to_ms(time: SystemTime) -> u64 {
    u64::try_from(since_1970(time).as_millis()).unwrap_or(u64::MAX)
}

fn of_ms(ms: u64) -> Option<SystemTime> {
    UNIX_EPOCH.checked_add(Duration::from_millis(ms))
}

fn to_units(time: SystemTime) -> u64 {
    u64::try_from(since_1970(time).as_nanos() / u128::from(UNIT)).unwrap_or(u64::MAX)
}

fn of_units(units: u64) -> Option<SystemTime> {
    UNIX_EPOCH.checked_add(Duration::new(units / (1_000_000_000 / UNIT), (units % (1_000_000_000 / UNIT) * UNIT) as u32))
}

impl Written {
    fn of(record: &Record) -> Self {
        let words = |stages: &[StageId]| stages.iter().map(|stage| word(*stage).to_string()).collect();
        let stage = |past: &Past| WrittenStage {
            id: word(past.id).to_string(),
            state: past.state,
            begun: past.begun.map(to_ms),
            ended: past.ended.map(to_ms),
        };
        Self {
            format: FORMAT,
            kind: record.kind,
            begun: to_ms(record.begun),
            stages: record.stages.iter().map(stage).collect(),
            running: words(&record.run.stages),
            step: record.run.step.number.to_string(),
            process: record.process,
            log_before: record.log_before.map(to_units),
            commit: record.commit.clone(),
            population: record.population,
            stopped: record.stopped,
        }
    }

    fn understood(self) -> Option<Record> {
        if self.format != FORMAT {
            return None;
        }
        // None inside of Some - a time that is not one.
        let time = |ms: Option<u64>| ms.map_or(Some(None), |ms| of_ms(ms).map(Some));
        let stage = |one: &WrittenStage| {
            Some(Past { id: stage_of(&one.id)?, state: one.state, begun: time(one.begun)?, ended: time(one.ended)? })
        };
        let stages: Vec<Past> = self.stages.iter().map(stage).collect::<Option<_>>()?;
        // Without them its stage has no step, and the record is none.
        let population = self.population.filter(Waves::fits);
        let running: Vec<StageId> = self.running.iter().map(|name| stage_of(name)).collect::<Option<_>>()?;
        let ids: Vec<StageId> = stages.iter().map(|stage| stage.id).collect();
        let run = match self.kind {
            JobKind::Update => update_under_way(),
            _ => runs_with(&running, population).pop()?,
        };
        let from = ids.iter().position(|id| Some(id) == running.first())?;
        let until = from + running.len();
        let rest = runs_with(&ids[until.min(ids.len())..], population);
        let is_whole = run.stages == running
            && run.step.number == self.step
            && ids.get(from..until) == Some(&running[..])
            // Every stage after the step has a step of its own, and no stage comes twice.
            && stages_of(&rest) == ids[until..]
            && ids.iter().enumerate().all(|(at, id)| !ids[..at].contains(id))
            && ids.iter().all(|id| has(self.kind, *id));
        let are_in_order = stages.iter().enumerate().all(|(at, stage)| match stage.state {
            StageState::Done | StageState::Skipped => at < from,
            StageState::Running => at == from,
            StageState::Waiting => at > from,
            // The next one does not wait for the good end of these.
            StageState::Failed => at < from && (stage.id.is_aside() || stage.id == StageId::Population),
        });
        (is_whole && are_in_order).then_some(Record {
            kind: self.kind,
            begun: of_ms(self.begun)?,
            stages,
            run,
            rest,
            process: self.process,
            log_before: match self.log_before {
                Some(units) => Some(of_units(units)?),
                None => None,
            },
            commit: self.commit,
            population,
            stopped: self.stopped,
        })
    }
}

/// None - there is none, or it is not one of this launcher.
pub fn read(root: &Path) -> Option<Record> {
    let bytes = read_bytes_patiently(&root.join(FILE)).ok()?;
    serde_json::from_slice::<Written>(&bytes).ok()?.understood()
}

/// The folder of the logs is there: the step writes its screen into it.
fn save(root: &Path, record: &Record) -> io::Result<()> {
    let draft = root.join(DRAFT);
    fs::write(&draft, serde_json::to_vec_pretty(&Written::of(record))?)?;
    fs::rename(&draft, root.join(FILE))
}

/// None - there is nothing to know the step by. The work goes on without a record, but not with one of the step before: that would
/// tell another launcher that nothing works here.
pub fn keep(root: &Path, record: Option<&Record>) {
    if !record.is_some_and(|record| save(root, record).is_ok()) {
        forget(root);
    }
}

/// The player has stopped the work of the record, or `stopped` - false: it could not be stopped and goes on.
pub fn mark(root: &Path, stopped: bool) {
    if let Some(record) = read(root).filter(|record| record.stopped != stopped) {
        keep(root, Some(&Record { stopped, ..record }));
    }
}

/// The work is over, and somebody was here to see it.
pub fn forget(root: &Path) {
    for file in [FILE, DRAFT] {
        // Mostly there is none.
        let _ = fs::remove_file(root.join(file));
    }
}
