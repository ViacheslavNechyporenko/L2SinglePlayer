// The record of the work for the next launcher: what is written, what is read back, and what is not taken for a record.

use std::fs;
use std::time::{Duration, Instant, SystemTime};

use serde_json::{json, Value};

use super::TempDir;
use crate::hidden_step::Identity;
use crate::population::Waves;
use crate::setup_plan::StageId::{self, Asleep, Bots, Core, Database, Download, Geodata, LlmCpu, LlmCuda, LlmVulkan, Look, Replace, Schema};
use crate::setup_plan::{runs_of, update_under_way, JobKind, Run};
use crate::setup_progress::{Progress, StageState};
use crate::setup_record::{forget, keep, mark, read, Clock, Record};
use crate::text::open_shared;

const FILE: &str = r"setup\logs\launcher_job.json";
const WAVES: Waves = Waves { bots: 60, first: 0, wave: 4, pause: 7 };
const PROCESS: Identity = Identity { pid: 77, created: 134_111_222_333_444_555 };

fn folder() -> TempDir {
    let temp = TempDir::new();
    temp.folder(r"setup\logs");
    temp
}

fn secs(seconds: u64) -> Duration {
    Duration::from_secs(seconds)
}

/// A work that began 100 seconds ago; everything before `run` took them.
fn record(kind: JobKind, stages: &[StageId], run: Run) -> Record {
    let now = Instant::now();
    let begun = now.checked_sub(secs(100)).unwrap();
    let mut progress = Progress::new(kind, stages, begun);
    for stage in stages.iter().take_while(|stage| !run.stages.contains(stage)) {
        progress.begin(&[*stage], begun);
        progress.end(now);
    }
    progress.begin(&run.stages, now);
    // The last word of the log before the step: Windows counts by 100 ns.
    let before = SystemTime::UNIX_EPOCH + Duration::new(1_800_000_000, 123_456_700);
    Record::of(&progress, &run, PROCESS, Some(before), Some("abc".into()), Some(WAVES))
}

fn run_of(stage: StageId) -> Run {
    runs_of(&[stage]).pop().unwrap()
}

/// To a ms: the file has no more.
fn same(a: Option<SystemTime>, b: Option<SystemTime>) -> bool {
    let apart = |a: SystemTime, b: SystemTime| a.duration_since(b).unwrap_or_else(|error| error.duration());
    match (a, b) {
        (Some(a), Some(b)) => apart(a, b) < Duration::from_millis(2),
        (a, b) => a == b,
    }
}

#[test]
fn what_is_written_is_read_back() {
    let temp = folder();
    let install = |llm: StageId| record(JobKind::Install, &[Asleep, Core, Database, Schema, Bots, Geodata, llm], run_of(Database));
    let update = record(JobKind::Update, &[Look, Asleep, Download, Replace, Bots], update_under_way());
    let alone = record(JobKind::Llm, &[LlmVulkan], run_of(LlmVulkan));
    use StageId::{Aside, CoreFresh, NewDatabase, Seal, Swap};
    let reset = record(JobKind::Reset, &[Aside, NewDatabase, Schema, Seal], run_of(NewDatabase));
    let back = record(JobKind::Return, &[Swap, Schema, Seal], run_of(Seal));
    let access = record(JobKind::Access, &[Database, Schema], run_of(Schema));
    let rebuild = record(JobKind::Rebuild, &[CoreFresh, Bots], run_of(CoreFresh));
    let voice = record(JobKind::Voice, &[StageId::Voice], run_of(StageId::Voice));
    let all = record(JobKind::Llm, &[LlmCpu, StageId::Client, StageId::Voice], run_of(StageId::Client));
    // The three builds of the bot AI model are one word for the page, and three here.
    for written in [install(LlmCuda), install(LlmVulkan), install(LlmCpu), update, alone, reset, back, access, rebuild, voice, all] {
        keep(temp.path(), Some(&written));
        let found = read(temp.path()).unwrap();
        // What a step is run with is not in the file: for those to come it is made anew, the running one needs it no more.
        assert_eq!((found.kind, &found.run, &found.rest), (written.kind, &written.run, &written.rest));
        assert_eq!((found.process, found.log_before, &found.commit), (written.process, written.log_before, &written.commit));
        assert!(same(Some(found.begun), Some(written.begun)));
        assert_eq!(found.stages.len(), written.stages.len());
        for (a, b) in found.stages.iter().zip(&written.stages) {
            assert!((a.id, a.state) == (b.id, b.state) && same(a.begun, b.begun) && same(a.ended, b.ended), "{a:?} {b:?}");
        }
    }
    let text = fs::read_to_string(temp.path().join(FILE)).unwrap();
    for word in ["ps1", "-Build", "-Branch", "powershell", &*temp.path().to_string_lossy()] {
        assert!(!text.contains(word), "{word}: {text}");
    }
    assert_eq!(fs::read_dir(temp.path().join(r"setup\logs")).unwrap().count(), 1, "no draft is left");
    keep(temp.path(), None);
    assert_eq!(read(temp.path()), None);
    forget(temp.path());
}

/// The button of the player outlives the launcher.
#[test]
fn stopped_by_the_player() {
    let temp = folder();
    mark(temp.path(), true);
    assert_eq!(read(temp.path()), None, "there is nothing to mark");
    let written = record(JobKind::Client, &[StageId::Client, StageId::Voice], run_of(StageId::Client));
    keep(temp.path(), Some(&written));
    for stopped in [true, true, false] {
        mark(temp.path(), stopped);
        let found = read(temp.path()).unwrap();
        assert_eq!((found.stopped, found.kind, found.process), (stopped, written.kind, written.process));
        assert_eq!((found.run, found.rest), (written.run.clone(), written.rest.clone()));
    }
}

#[test]
fn the_same_work_after_the_pause() {
    let written = record(JobKind::Install, &[Core, Database, Schema], run_of(Database));
    // Another launcher, an hour later.
    let clock = Clock::now();
    let later = Clock { time: clock.time + secs(3600), ..clock };
    for (clock, passed) in [(clock, 100), (later, 3700)] {
        let mut progress = written.progress(&clock);
        assert!((passed..passed + 5).contains(&progress.seconds(clock.instant)));
        let stages = progress.stages(clock.instant);
        assert_eq!((stages[0].state, stages[0].seconds), (StageState::Done, Some(100)));
        progress.begin(&written.run.stages, clock.instant(written.step_begun()));
        let running = progress.stages(clock.instant)[1].seconds.unwrap();
        assert!((passed - 100..passed - 95).contains(&running), "{running}");
        assert_eq!(progress.stage_id(), Some(Database));
    }
    // The clock of Windows was put back or forward meanwhile: an odd time, and nothing worse.
    for begun in [SystemTime::UNIX_EPOCH, SystemTime::now() + secs(1 << 33)] {
        let mut progress = Record { begun, ..written.clone() }.progress(&clock);
        assert_eq!(progress.seconds(clock.instant) == 0, begun > clock.time);
        assert_eq!(progress.view(clock.instant).stages.len(), 3);
    }
}

#[test]
fn what_is_no_record() {
    let temp = folder();
    assert_eq!(read(temp.path()), None);
    let good = record(JobKind::Install, &[Core, Database, Schema, LlmCuda], run_of(Database));
    keep(temp.path(), Some(&good));
    let good: Value = serde_json::from_slice(&fs::read(temp.path().join(FILE)).unwrap()).unwrap();
    let read_text = |text: &str| {
        temp.file(FILE, text);
        read(temp.path())
    };
    let whole = good.to_string();
    assert!(read_text(&whole).is_some());
    for text in ["", "{", "null", "[]", "{}", "42", &whole[..whole.len() / 2], "\u{0}\u{0}\u{0}"] {
        assert_eq!(read_text(text), None, "{text}");
    }
    type Spoil = fn(&mut Value);
    let spoiled: [(&str, Spoil); 24] = [
        ("format", |record| record["format"] = json!(2)),
        ("no format", |record| drop(record.as_object_mut().unwrap().remove("format"))),
        ("kind", |record| record["kind"] = json!("repair")),
        ("another kind", |record| record["kind"] = json!("update")),
        ("a repair", |record| record["kind"] = json!("rebuild")),
        ("a stage of another work", |record| record["stages"][3]["id"] = json!("seal")),
        ("the model alone", |record| record["kind"] = json!("llm")),
        ("stage", |record| record["stages"][2]["id"] = json!(r"setup\02_database.ps1")),
        ("the word of the page", |record| record["stages"][3]["id"] = json!("llm")),
        ("state", |record| record["stages"][2]["state"] = json!("ready")),
        ("failed", |record| record["stages"][0]["state"] = json!("failed")),
        ("nothing runs", |record| record["running"] = json!([])),
        ("two run", |record| record["running"] = json!(["database", "schema"])),
        ("another runs", |record| record["running"] = json!(["schema"])),
        ("a stranger runs", |record| record["running"] = json!(["bots"])),
        ("step", |record| record["step"] = json!("01")),
        ("out of order", |record| record["stages"][0]["state"] = json!("waiting")),
        ("done ahead", |record| record["stages"][3]["state"] = json!("done")),
        ("twice", |record| record["stages"][3]["id"] = json!("schema")),
        ("twice, the running one", |record| record["stages"][3]["id"] = json!("database")),
        ("a stage without a step", |record| record["stages"][2]["id"] = json!("replace")),
        ("no process", |record| record["process"] = json!(null)),
        ("a time below zero", |record| record["begun"] = json!(-5)),
        ("a time beyond all", |record| record["stages"][0]["begun"] = json!(u64::MAX)),
    ];
    for (name, spoil) in spoiled {
        let mut record = good.clone();
        spoil(&mut record);
        assert_eq!(read_text(&record.to_string()), None, "{name}");
    }
    let mut update = good.clone();
    update["kind"] = json!("update");
    update["step"] = json!("23");
    update["running"] = json!(["download", "replace", "bots"]);
    let stage = |id: &str, state: &str| json!({"id": id, "state": state, "begun": null, "ended": null});
    update["stages"] = json!([stage("download", "running"), stage("replace", "waiting"), stage("bots", "waiting")]);
    assert!(read_text(&update.to_string()).is_some());
    // An update has one step: nothing comes after it.
    update["stages"].as_array_mut().unwrap().push(stage("llmCpu", "waiting"));
    assert_eq!(read_text(&update.to_string()), None);
}

/// As a launcher before "Repair" wrote it.
#[test]
fn a_record_of_an_older_launcher() {
    let temp = folder();
    let stage = |id: &str, state: &str| json!({"id": id, "state": state, "begun": 1_800_000_000_000_u64, "ended": null});
    let old = json!({
        "format": 1, "kind": "install", "begun": 1_800_000_000_000_u64,
        "stages": [stage("core", "done"), stage("database", "running"), stage("schema", "waiting")],
        "step": "32", "running": ["database"], "process": {"pid": 77, "created": 134_111_222_333_444_555_u64},
        "logBefore": null, "commit": null,
    });
    temp.file(FILE, old.to_string());
    let found = read(temp.path()).unwrap();
    assert!(!found.stopped, "it knew no such button");
    assert_eq!((found.kind, found.run.stages, found.stages.len()), (JobKind::Install, vec![Database], 3));
}

#[test]
fn a_new_record_takes_the_place_of_the_last_one() {
    let temp = folder();
    let first = record(JobKind::Install, &[Core, Schema], run_of(Core));
    let second = record(JobKind::Install, &[Core, Schema], run_of(Schema));
    keep(temp.path(), Some(&first));
    keep(temp.path(), Some(&second));
    assert_eq!(read(temp.path()).unwrap().run, second.run);
    // Another launcher has it open at this very moment.
    let reader = open_shared(&temp.path().join(FILE)).unwrap();
    keep(temp.path(), Some(&first));
    drop(reader);
    assert_eq!(read(temp.path()).unwrap().run, first.run);
    // The new one cannot be written: the last one tells of a step that is over, and it goes too.
    temp.folder(r"setup\logs\launcher_job.json.tmp");
    keep(temp.path(), Some(&first));
    assert_eq!(read(temp.path()), None);
}
