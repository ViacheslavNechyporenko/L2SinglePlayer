// How far the installation or the update has come: the lines of the screen of a step, the clock and the size of a download -> one bar.
// Pure: the reading is in setup_job.rs. The bar is an estimate by the usual times of setup_phases.rs, and the page says so.

use std::time::{Duration, Instant};

use serde::{Deserialize, Serialize};

use crate::hidden_step::StepFailure;
use crate::setup_phases::Phase;
use crate::setup_plan::{phases, Growing, JobKind, PhaseId, StageId};

/// Of a phase that has not ended, however long it goes on.
const PART_LIMIT: f64 = 0.95;
/// Of the whole work until it has ended.
const PERCENT_LIMIT: f64 = 99.0;
/// A phase is slow after this many usual times, but not before SLOW_FROM.
const SLOW_TIMES: u64 = 4;
const SLOW_FROM: Duration = Duration::from_secs(300);

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum StageState {
    Waiting,
    Running,
    Done,
    /// The step went past it: there was nothing to do.
    Skipped,
    Failed,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct StageView {
    pub id: StageId,
    pub state: StageState,
    pub seconds: Option<u64>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct Now {
    pub phase: PhaseId,
    /// Only of a download.
    pub bytes: Option<u64>,
    pub total: Option<u64>,
    pub slow: bool,
}

/// What the page is told about the work that goes on.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Job {
    pub kind: JobKind,
    /// The server is not touched any more: only the bot AI model, the game or the voice is being set up, and the world is open beside it.
    pub background: bool,
    pub percent: f64,
    /// Of the stage in the background that goes on, alone: `percent` counts all the others too.
    pub aside_percent: Option<f64>,
    pub stages: Vec<StageView>,
    pub now: Now,
    /// Since the beginning of the work.
    pub seconds: u64,
    /// A download beside the server goes on, and nothing is spoiled when it is ended right now.
    pub can_stop: bool,
    /// The player has stopped it, and it has not ended yet.
    pub stopping: bool,
    /// He has, and Windows could not end it: the download goes on.
    pub stop_failed: Option<StepFailure>,
}

struct Track {
    stage: usize,
    phase: &'static Phase,
    /// Git was looked for and not found: its download counts from now on.
    counted: bool,
}

impl Track {
    fn weight(&self) -> f64 {
        if self.counted {
            self.phase.seconds as f64
        } else {
            0.0
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Stage {
    pub id: StageId,
    pub state: StageState,
    pub begun: Option<Instant>,
    pub ended: Option<Instant>,
}

pub struct Progress {
    kind: JobKind,
    background: bool,
    begun: Instant,
    /// All the phases of the work, one after another.
    tracks: Vec<Track>,
    stages: Vec<Stage>,
    /// The phase that goes on; those before it are over.
    at: usize,
    since: Instant,
    bytes: Option<u64>,
    /// The phases of the running step end here; None - no step runs.
    until: Option<usize>,
    /// The first phase of the step, before any word of it.
    silent: bool,
    /// The beginning of a line whose end has not come yet.
    line: Vec<u8>,
    /// The bar never goes back.
    shown: f64,
    /// Nor does the one of a stage in the background: which stage it is, and how far it has come.
    aside: (usize, f64),
}

impl Progress {
    pub fn new(kind: JobKind, stages: &[StageId], now: Instant) -> Self {
        let mut progress = Self {
            kind,
            // From the first look on: a world that works must not be closed for a moment.
            background: stages.iter().all(|id| id.is_aside()),
            begun: now,
            tracks: Vec::new(),
            stages: Vec::new(),
            at: 0,
            since: now,
            bytes: None,
            until: None,
            silent: false,
            line: Vec::new(),
            shown: 0.0,
            aside: (0, 0.0),
        };
        progress.add(stages);
        progress
    }

    /// The work of a launcher that was closed, between two of its steps: the next one begins with the first stage that is not over.
    pub fn restore(kind: JobKind, begun: Instant, stages: Vec<Stage>) -> Self {
        let ids: Vec<StageId> = stages.iter().map(|stage| stage.id).collect();
        let mut progress = Self::new(kind, &ids, begun);
        let over = |track: &Track| !matches!(stages[track.stage].state, StageState::Waiting | StageState::Running);
        progress.at = progress.tracks.iter().position(|track| !over(track)).unwrap_or(progress.tracks.len());
        progress.stages = stages;
        progress
    }

    /// When it began and how far its stages are: what `restore` needs.
    pub fn course(&self) -> (Instant, &[Stage]) {
        (self.begun, &self.stages)
    }

    fn add(&mut self, stages: &[StageId]) {
        for id in stages {
            let stage = self.stages.len();
            self.tracks.extend(phases(*id).iter().map(|phase| Track { stage, phase, counted: !phase.optional() }));
            self.stages.push(Stage { id: *id, begun: None, ended: None, state: StageState::Waiting });
        }
    }

    /// Nothing of the server is left to do. There is no way back: a world may have been woken since.
    pub fn go_to_background(&mut self) {
        self.background = true;
    }

    pub fn kind(&self) -> JobKind {
        self.kind
    }

    pub fn in_background(&self) -> bool {
        self.background
    }

    /// A step has ended, and what is left turned out to be this. With more of it than before the bar waits.
    pub fn replan(&mut self, rest: &[StageId]) {
        self.tracks.truncate(self.at);
        self.stages.truncate(self.tracks.last().map_or(0, |track| track.stage + 1));
        self.add(rest);
    }

    /// A step begins, it goes through these stages of the work.
    pub fn begin(&mut self, stages: &[StageId], now: Instant) {
        let of_step = |track: &Track| stages.contains(&self.stages[track.stage].id);
        let Some(first) = self.tracks.iter().position(|track| of_step(track) && track.counted) else {
            return;
        };
        let last = self.tracks.iter().rposition(of_step).unwrap_or(first);
        self.line.clear();
        self.until = Some(last + 1);
        self.enter(first, now);
        self.silent = true;
    }

    /// The next bytes of the screen of the step, cut anywhere.
    pub fn hear(&mut self, bytes: &[u8], now: Instant) {
        for byte in bytes {
            if matches!(byte, b'\n' | b'\r') {
                let line = std::mem::take(&mut self.line);
                self.told(&line, now);
            } else {
                self.line.push(*byte);
            }
        }
    }

    fn told(&mut self, line: &[u8], now: Instant) {
        let Some(until) = self.until else {
            return;
        };
        let line = line.strip_prefix(b"\xEF\xBB\xBF").unwrap_or(line);
        let says = |track: &Track| track.phase.marks.iter().any(|mark| line.starts_with(mark.as_bytes()));
        // Only forward. The one exception: a step that has said nothing yet may turn out to download Git first.
        let git = self.at.checked_sub(1).filter(|before| {
            let before = &self.tracks[*before];
            self.silent && before.phase.optional() && !before.counted && before.stage == self.tracks[self.at].stage
        });
        if let Some(next) = git.into_iter().chain(self.at + 1..until).find(|index| says(&self.tracks[*index])) {
            self.enter(next, now);
        }
    }

    fn enter(&mut self, index: usize, now: Instant) {
        self.silent = false;
        self.at = index;
        self.since = now;
        self.bytes = None;
        self.tracks[index].counted = true;
        let stage = self.tracks[index].stage;
        self.leave_before(stage, now);
        let stage = &mut self.stages[stage];
        stage.begun.get_or_insert(now);
        stage.state = StageState::Running;
    }

    /// The stages before this one are over.
    fn leave_before(&mut self, stage: usize, now: Instant) {
        for one in &mut self.stages[..stage] {
            match one.state {
                StageState::Running => {
                    one.state = StageState::Done;
                    one.ended = Some(now);
                }
                StageState::Waiting => one.state = StageState::Skipped,
                StageState::Done | StageState::Skipped | StageState::Failed => {}
            }
        }
    }

    /// The step has done all it had to.
    pub fn end(&mut self, now: Instant) {
        let Some(until) = self.until.take() else {
            return;
        };
        // The bar of the last phase goes to its end.
        self.at = until;
        self.since = now;
        self.bytes = None;
        self.leave_before(self.tracks[until - 1].stage + 1, now);
    }

    /// The stage that goes on has failed; what is after it will not begin.
    pub fn fail(&mut self, now: Instant) {
        self.until = None;
        if let Some(stage) = self.stage() {
            let stage = &mut self.stages[stage];
            stage.state = StageState::Failed;
            stage.ended = Some(now);
        }
    }

    /// The step broke off, and nobody knows what of the stage is done: it will be made once more.
    pub fn break_off(&mut self) {
        self.until = None;
        if let Some(stage) = self.stage() {
            self.stages[stage] = Stage { state: StageState::Waiting, begun: None, ended: None, ..self.stages[stage] };
        }
    }

    /// Between two steps: the next stage is made by somebody else.
    pub fn pass(&mut self) {
        let Some(stage) = self.stage() else {
            return;
        };
        self.stages[stage].state = StageState::Skipped;
        while self.stage() == Some(stage) {
            self.at += 1;
        }
    }

    fn stage(&self) -> Option<usize> {
        self.tracks.get(self.at).map(|track| track.stage)
    }

    /// The stage that goes on, or has failed.
    pub fn stage_id(&self) -> Option<StageId> {
        self.stage().map(|stage| self.stages[stage].id)
    }

    /// The file whose size `weigh` waits for.
    pub fn grows(&self) -> Option<Growing> {
        self.until?;
        self.tracks[self.at].phase.load.map(|load| load.file)
    }

    /// None - the file is not there (yet, or any more): what was seen of it stays.
    pub fn weigh(&mut self, bytes: Option<u64>) {
        self.bytes = bytes.or(self.bytes);
    }

    /// Of the phase that goes on, 0 - PART_LIMIT.
    fn part(&self, phase: &Phase, now: Instant) -> f64 {
        let part = match phase.load.and_then(|load| load.total) {
            Some(total) => self.bytes.unwrap_or(0) as f64 / total as f64,
            None => now.saturating_duration_since(self.since).as_secs_f64() / phase.seconds as f64,
        };
        part.min(PART_LIMIT)
    }

    /// Of the stage that goes on, or was the last one.
    fn aside_percent(&mut self, now: Instant) -> f64 {
        let at = self.at.min(self.tracks.len() - 1);
        let stage = self.tracks[at].stage;
        let of_stage = |range: std::ops::Range<usize>| -> f64 {
            self.tracks[range].iter().filter(|track| track.stage == stage).map(Track::weight).sum()
        };
        let part = if self.until.is_some() { self.tracks[at].weight() * self.part(self.tracks[at].phase, now) } else { 0.0 };
        let percent = (of_stage(0..self.at) + part) / of_stage(0..self.tracks.len()) * 100.0;
        let before = if self.aside.0 == stage { self.aside.1 } else { 0.0 };
        self.aside = (stage, percent.min(PERCENT_LIMIT).max(before));
        self.aside.1
    }

    pub fn view(&mut self, now: Instant) -> Job {
        let all: f64 = self.tracks.iter().map(Track::weight).sum();
        let over: f64 = self.tracks[..self.at].iter().map(Track::weight).sum();
        let goes_on = self.tracks.get(self.at).filter(|_| self.until.is_some());
        let part = goes_on.map_or(0.0, |track| track.weight() * self.part(track.phase, now));
        let goes_on = goes_on.is_some();
        // Git that turns up makes the work longer: the bar waits then.
        self.shown = ((over + part) / all * 100.0).min(PERCENT_LIMIT).max(self.shown);
        let aside_percent = if self.background { Some(self.aside_percent(now)) } else { None };
        // Between two steps the last word stays.
        let phase = self.tracks[self.at.min(self.tracks.len() - 1)].phase;
        let usual = Duration::from_secs(phase.seconds * SLOW_TIMES).max(SLOW_FROM);
        Job {
            kind: self.kind,
            background: self.background,
            percent: self.shown,
            aside_percent,
            stages: self.stages(now),
            now: Now {
                phase: phase.id,
                bytes: self.bytes,
                // More than the whole has come: it is another archive than the one that was measured.
                total: phase.load.and_then(|load| load.total).filter(|total| self.bytes.is_none_or(|bytes| bytes <= *total)),
                slow: goes_on && now.saturating_duration_since(self.since) > usual,
            },
            seconds: self.seconds(now),
            can_stop: self.stoppable().is_some(),
            // The work itself knows (setup_job.rs).
            stopping: false,
            stop_failed: None,
        }
    }

    /// The phase that goes on, when the step may be ended in it.
    pub fn stoppable(&self) -> Option<PhaseId> {
        let phase = self.tracks.get(self.at).filter(|_| self.background && self.until.is_some())?.phase.id;
        phase.may_be_stopped().then_some(phase)
    }

    pub fn seconds(&self, now: Instant) -> u64 {
        now.saturating_duration_since(self.begun).as_secs()
    }

    pub fn stages(&self, now: Instant) -> Vec<StageView> {
        let time = |stage: &Stage| Some(stage.ended.unwrap_or(now).saturating_duration_since(stage.begun?).as_secs());
        self.stages.iter().map(|stage| StageView { id: stage.id, state: stage.state, seconds: time(stage) }).collect()
    }
}
