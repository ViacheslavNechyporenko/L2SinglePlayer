// The work of a launcher that was closed in the middle of it, by its record (setup_record.rs): the step still works, and the work goes on
// from where it is; or it has ended meanwhile, and its log says how; or the step works for somebody else, and its log is not opened.
// Here is only what is found, setup_job.rs does the rest.

use std::io::Read;
use std::path::{Path, PathBuf};
use std::time::{Duration, SystemTime};

use crate::at_work::AtWork;
use crate::hidden_step::{written, FailureKind, Going, Sought, StepFailure};
use crate::job_end::{not_come_to, settle};
use crate::outside::Outside;
use crate::population::{Left, ORDER};
use crate::project_git;
use crate::setup_job::{Fallen, JobEnd, JobResult};
use crate::setup_plan::{only_aside, runs_file, runs_of, JobKind, Order, Run, StageId, StepFile, Stranger, STEP_POPULATION};
use crate::setup_progress::{Progress, StageState};
use crate::setup_record::{Clock, Past, Record};
use crate::step_lock::is_held;
use crate::step_words::Said;
use crate::text::open_shared;

pub enum Found {
    /// `fallen` - what had failed beside the server before this step; `stopped` - the player had stopped it, and it did not end in time;
    /// `population` - how the order for the bots stands.
    Goes { progress: Box<Progress>, order: Order, step: AtWork, fallen: Vec<Fallen>, stopped: bool, population: Left },
    /// `log` - of the last step.
    Over { end: JobEnd, log: Option<PathBuf>, record: Record, population: Left },
    /// The step works, and not for this launcher: how the work of the record ended cannot be read yet.
    Elsewhere(Stranger),
    /// The step of the record has ended, and Windows does not tell whether somebody else runs the same one.
    Unknown,
}

pub fn look(root: &Path, record: Record, outside: &dyn Outside) -> Found {
    match outside.find_step(record.process) {
        Sought::Works(going) => goes(root, record, going),
        Sought::Closed => Found::Elsewhere(record.stranger()),
        Sought::Gone => match runs_elsewhere(root, record.run.step, outside) {
            Some(true) => Found::Elsewhere(record.stranger()),
            Some(false) => {
                let log = Some(root.join(record.run.step.log)).filter(|log| log.is_file());
                let (end, population) = over(root, &record);
                Found::Over { end, log, record, population }
            }
            None => Found::Unknown,
        },
    }
}

/// The wizard may have begun the same step anew: it writes the log of the record, and a reader would make it lose a line. None - Windows
/// does not tell. The lock is for a step of the administrator, whose command line is closed to us; a step without one has no such file.
fn runs_elsewhere(root: &Path, step: &StepFile, outside: &dyn Outside) -> Option<bool> {
    let lines = outside.powershells().ok()?;
    Some(runs_file(&lines, root, step.file) || is_held(&root.join(step.log).with_extension("lock")))
}

/// The record has only the names of the stages that failed beside the server and were not waited for. `population` - how the order for the
/// bots stands: of the one before them it alone knows whether it is still of any interest.
fn fallen(root: &Path, record: &Record, population: &Left) -> Vec<Fallen> {
    let bots = match population {
        Left::Failed(failure) => Some(Fallen { stage: StageId::Population, failure: failure.clone() }),
        Left::Nothing | Left::ToPlace(_) => None,
    };
    let aside = record.stages.iter().filter(|past| past.state == StageState::Failed && past.id.is_aside());
    bots.into_iter().chain(aside.filter_map(|past| fell(root, past))).collect()
}

/// Why it did, its log tells, unless somebody has run that step since.
fn fell(root: &Path, past: &Past) -> Option<Fallen> {
    Some(Fallen { stage: past.id, failure: why(root, past, runs_of(&[past.id]).pop()?.step) })
}

fn why(root: &Path, past: &Past, step: &StepFile) -> StepFailure {
    // The record keeps whole milliseconds: the end may have been a part of one later.
    let ended = past.ended.map(|ended| ended + Duration::from_millis(1));
    let is_its_own = |time: SystemTime| past.begun.is_none_or(|begun| time >= begun) && ended.is_none_or(|ended| time <= ended);
    let log = Some(root.join(step.log)).filter(|log| written(log).is_some_and(is_its_own));
    let told = log.and_then(|log| Said::by(step, None, &log, &log).failure());
    told.unwrap_or_else(|| StepFailure::plain(FailureKind::Failed))
}

fn is_population(run: &Run) -> bool {
    run.stages == [StageId::Population]
}

/// Step 39 has run after this moment, or an order was placed.
fn is_placed_since(root: &Path, time: SystemTime) -> bool {
    [STEP_POPULATION.log, ORDER].into_iter().any(|file| written(&root.join(file)).is_some_and(|written| written > time))
}

/// It had failed before the step of the record, and the work went on. Not a word of it when the player has ordered anew since: the record
/// may stay for what comes after it.
fn failed_population(root: &Path, record: &Record) -> Left {
    let failed = record.stages.iter().find(|past| past.id == StageId::Population && past.state == StageState::Failed);
    let is_last = |past: &&Past| past.ended.is_none_or(|ended| !is_placed_since(root, ended + Duration::from_millis(1)));
    failed.filter(is_last).map_or(Left::Nothing, |past| Left::Failed(why(root, past, &STEP_POPULATION)))
}

/// The work has come to it. Once: the record may stay for what comes after it, and the next launcher reads it anew.
fn population_to_place(root: &Path, record: &Record) -> Left {
    let waves = record.population.filter(|_| !is_placed_since(root, record.begun));
    waves.map_or(Left::Nothing, Left::ToPlace)
}

fn goes(root: &Path, record: Record, going: Box<dyn Going>) -> Found {
    let clock = Clock::now();
    let begun = clock.instant(record.step_begun()).min(clock.instant);
    let mut progress = record.progress(&clock);
    progress.begin(&record.run.stages, begun);
    let mut step = AtWork::new(root, &record.run, going, record.log_before);
    // Its words are not of this moment: a phase told of long ago has come far already.
    let said = written(&step.screen).map_or(begun, |time| clock.instant(time)).clamp(begun, clock.instant);
    progress.hear(&step.hear(), said);
    if only_aside([&record.run].into_iter().chain(&record.rest)) {
        progress.go_to_background();
    }
    let population = failed_population(root, &record);
    let (fallen, stopped) = (fallen(root, &record, &population), record.stopped);
    let ordered = record.population;
    let runs = [record.run].into_iter().chain(record.rest).collect();
    let order = Order { kind: record.kind, look: None, asleep: false, population: ordered, runs };
    Found::Goes { progress: Box::new(progress), order, step, fallen, stopped, population }
}

/// The step works no more: how the work ended. Whether it goes on is for the player to say; only the order for the bots is placed without
/// him, when the work had come to it: it takes a second, and the world is whole.
fn over(root: &Path, record: &Record) -> (JobEnd, Left) {
    let step = record.run.step;
    let (screen, log) = (root.join(step.screen), root.join(step.log));
    // The last sign of life; its own end was seen by nobody.
    let signs = [written(&log).filter(|time| Some(*time) != record.log_before), written(&screen)];
    let last = signs.into_iter().flatten().max().unwrap_or(SystemTime::UNIX_EPOCH);
    // Only the spans count here, and an Instant of long ago may not be possible: the clock begins with the work.
    let clock = Clock { time: record.begun, ..Clock::now() };
    let begun = clock.instant(record.step_begun());
    let ended = clock.instant(last).max(begun);
    let mut progress = record.progress(&clock);
    progress.begin(&record.run.stages, begun);
    let mut words = Vec::new();
    if let Ok(mut screen) = open_shared(&screen) {
        // What was read before an error is kept.
        let _ = screen.read_to_end(&mut words);
    }
    progress.hear(&words, ended);
    let unfinished = |stage| if record.stopped { JobResult::Stopped { stage } } else { JobResult::Broken { stage } };
    let mut population = failed_population(root, record);
    let result = match Said::by(step, record.log_before, &log, &screen) {
        // The world is whole without the order.
        said if matches!(said, Said::Finished) || is_population(&record.run) => {
            if matches!(said, Said::Finished) {
                progress.end(ended);
            } else {
                progress.fail(ended);
                population = Left::Failed(said.failure().unwrap_or_else(|| StepFailure::plain(FailureKind::Failed)));
            }
            let mut rest = record.rest.iter().peekable();
            if rest.next_if(|run| is_population(run)).is_some() {
                progress.pass();
                population = population_to_place(root, record);
            }
            match rest.next() {
                Some(next) => unfinished(next.stages[0]),
                None => {
                    let changed = || project_git::look(root).sha().map(str::to_string) != record.commit;
                    JobResult::Done { changed: record.kind == JobKind::Install || changed() }
                }
            }
        }
        said => {
            let stage = progress.stage_id().unwrap_or(record.run.stages[0]);
            // A step that is stopped may still say that its curl has died: that is no failure of it.
            match said.failure().filter(|_| !record.stopped) {
                Some(failure) => {
                    progress.fail(ended);
                    JobResult::Failed { stage, failure }
                }
                None => {
                    progress.break_off();
                    unfinished(stage)
                }
            }
        }
    };
    let (result, also) = settle(result, fallen(root, record, &population));
    let stages = progress.stages(ended);
    let left = not_come_to(&stages, record.population);
    (JobEnd { kind: record.kind, result, also, stages, seconds: progress.seconds(ended), population: left }, population)
}
