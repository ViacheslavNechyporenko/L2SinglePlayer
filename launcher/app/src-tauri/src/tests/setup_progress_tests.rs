// The bar on a clock of the test.

use std::time::{Duration, Instant};

use serde_json::json;

use crate::setup_plan::JobKind::{Install, Update};
use crate::setup_plan::StageId::{self, Asleep, Bots, Core, Database, Download, LlmCpu, LlmCuda, LlmVulkan, Replace, Schema};
use crate::setup_phases::GIT_BYTES;
use crate::setup_plan::{phases, Growing, JobKind, PhaseId};
use crate::setup_progress::{Job, Progress, StageState};

struct Bench {
    progress: Progress,
    now: Instant,
    /// The last percent: every look checks that it does not go back.
    percent: f64,
}

impl Bench {
    fn new(kind: JobKind, stages: &[StageId]) -> Self {
        let now = Instant::now();
        Self { progress: Progress::new(kind, stages, now), now, percent: 0.0 }
    }

    fn view(&mut self) -> Job {
        let job = self.progress.view(self.now);
        assert!(job.percent >= self.percent && job.percent <= 99.0, "{} after {}", job.percent, self.percent);
        self.percent = job.percent;
        job
    }

    fn passes(&mut self, seconds: u64) {
        for _ in 0..seconds {
            self.now += Duration::from_secs(1);
            self.view();
        }
    }

    fn begin(&mut self, stages: &[StageId]) {
        self.progress.begin(stages, self.now);
        self.view();
    }

    fn says(&mut self, text: &str) {
        self.progress.hear(text.as_bytes(), self.now);
        self.view();
    }

    fn ends(&mut self) {
        self.progress.end(self.now);
        self.view();
    }

    fn phase(&mut self) -> PhaseId {
        self.view().now.phase
    }

    fn states(&self) -> Vec<(StageState, Option<u64>)> {
        self.progress.stages(self.now).into_iter().map(|stage| (stage.state, stage.seconds)).collect()
    }
}

/// Every phase of every step by its words, for as long as it usually takes: the bar goes evenly to its end.
#[test]
fn a_usual_installation() {
    let stages = [Core, Database, Schema, Bots, StageId::Geodata];
    let mut bench = Bench::new(Install, &stages);
    let mut gone = 0;
    for stage in stages {
        bench.begin(&[stage]);
        for (at, phase) in phases(stage).iter().filter(|phase| !phase.optional()).enumerate() {
            if at > 0 {
                bench.says(&format!("\r\n{} and more\r\n", phase.marks[0]));
            }
            assert_eq!(bench.phase(), phase.id);
            bench.passes(phase.seconds);
            gone += phase.seconds;
            // Downloads of a known size go by their bytes, and nothing was weighed here.
            if phase.load.is_none_or(|load| load.total.is_none()) {
                let expected = gone as f64 / 529.0 * 100.0;
                assert!((bench.percent - expected).abs() < 2.0, "{:?}: {} for {expected}", phase.id, bench.percent);
            }
        }
        bench.ends();
    }
    assert_eq!((bench.view().percent, bench.view().seconds), (99.0, 529));
    let done: Vec<_> = [167, 70, 155, 122, 15].map(|seconds| (StageState::Done, Some(seconds))).into();
    assert_eq!(bench.states(), done);
}

/// One step goes through three stages; a new version was not there.
#[test]
fn an_update_with_nothing_new() {
    let mut bench = Bench::new(Update, &[StageId::Look, Asleep]);
    bench.begin(&[StageId::Look]);
    assert_eq!(bench.phase(), PhaseId::Look);
    bench.ends();
    bench.begin(&[Asleep]);
    assert_eq!(bench.phase(), PhaseId::Asleep);
    assert_eq!(serde_json::to_value((StageId::Look, PhaseId::Look)).unwrap(), json!(["look", "look"]));

    let mut bench = Bench::new(Update, &[Asleep, Download, Replace, Bots]);
    bench.begin(&[Asleep]);
    assert_eq!(bench.phase(), PhaseId::Asleep);
    bench.passes(30);
    bench.ends();
    bench.begin(&[Download, Replace, Bots]);
    assert_eq!(bench.phase(), PhaseId::Fetch);
    bench.says("Downloading branch dev\n");
    bench.passes(7);
    let waiting = (StageState::Waiting, None);
    assert_eq!(bench.states(), [(StageState::Done, Some(30)), (StageState::Running, Some(7)), waiting, waiting]);
    bench.ends();
    let skipped = (StageState::Skipped, None);
    assert_eq!(bench.states(), [(StageState::Done, Some(30)), (StageState::Done, Some(7)), skipped, skipped]);
}

#[test]
fn an_update() {
    let mut bench = Bench::new(Update, &[Download, Replace, Bots]);
    bench.begin(&[Download, Replace, Bots]);
    for (words, phase) in [
        ("Downloading branch dev ...", PhaseId::Fetch),
        ("== Leftovers of the last update ==", PhaseId::Snapshot),
        // The other word of the same phase comes later: nothing begins anew.
        ("== Snapshot and switch ==", PhaseId::Snapshot),
        ("== Check ==", PhaseId::Check),
        ("== Step 09: rebuild ==", PhaseId::Sources),
        ("== 3. Hooks ==", PhaseId::Hooks),
        // Only forward.
        ("Downloading branch dev ...", PhaseId::Hooks),
        ("== Check ==", PhaseId::Hooks),
        ("the words == 5. Ant build == inside of a line", PhaseId::Hooks),
        // A phase nobody named is over.
        ("== 6. Deploy jars ==", PhaseId::Deploy),
        ("== 8. Server rules (step 10) ==", PhaseId::Rules),
    ] {
        bench.says(&format!("{words}\r\n"));
        assert_eq!(bench.phase(), phase, "{words}");
        bench.passes(2);
    }
    // All but the last five seconds.
    assert!(bench.percent > 95.0, "{}", bench.percent);
}

/// The screen is read in pieces, cut anywhere.
#[test]
fn a_line_in_pieces() {
    let mut bench = Bench::new(Install, &[Bots]);
    bench.begin(&[Bots]);
    for piece in ["\u{FEFF}x\r", "\n== 3. Ho", "oks =", "="] {
        bench.says(piece);
        assert_eq!(bench.phase(), PhaseId::Sources, "{piece}");
    }
    bench.says("\r");
    assert_eq!(bench.phase(), PhaseId::Hooks);
    // Half of a letter, too.
    let words = "Сборка\n== 5. Ant build ==\n".as_bytes();
    bench.progress.hear(&words[..3], bench.now);
    bench.progress.hear(&words[3..], bench.now);
    assert_eq!(bench.phase(), PhaseId::Compile);
}

/// Git is downloaded only where there is none; the bar waits, it does not go back.
#[test]
fn git_turns_up() {
    let mut bench = Bench::new(Install, &[Core]);
    bench.begin(&[Core]);
    bench.passes(2);
    let before = bench.percent;
    bench.says("  Git not found - running step 28 (MinGit)\n");
    let job = bench.view();
    assert_eq!((job.now.phase, job.now.bytes, job.now.total), (PhaseId::Git, None, Some(GIT_BYTES)));
    assert_eq!((job.percent, bench.progress.grows()), (before, Some(Growing::Parts(r"backup\git"))));
    bench.progress.weigh(Some(GIT_BYTES / 2));
    assert!(bench.view().percent > before);
    // The file has got its name: its size stays on the page.
    bench.progress.weigh(None);
    assert_eq!(bench.view().now.bytes, Some(GIT_BYTES / 2));
    bench.says("===== JDK 27 ===== 12:00:00\n");
    assert_eq!(bench.view().now.bytes, None);

    // Before the first word of the update.
    let mut bench = Bench::new(Update, &[Download, Replace, Bots]);
    bench.begin(&[Download, Replace, Bots]);
    bench.passes(3);
    bench.says("Git not found - running step 28\n");
    assert_eq!(bench.phase(), PhaseId::Git);
    bench.passes(10);
    bench.says("Downloading branch main\n");
    assert_eq!(bench.phase(), PhaseId::Fetch);
    // And after it - no more.
    bench.says("Git not found - running step 28\n");
    assert_eq!((bench.phase(), bench.states()[0]), (PhaseId::Fetch, (StageState::Running, Some(13))));
}

#[test]
fn downloads() {
    let mut bench = Bench::new(Install, &[Database]);
    bench.begin(&[Database]);
    // By the bytes, not by the clock.
    bench.passes(20);
    assert_eq!(bench.percent, 0.0);
    bench.progress.weigh(Some(53_311_960));
    let job = bench.view();
    assert!((job.percent - 25.0).abs() < 0.1, "{}", job.percent);
    assert_eq!((job.now.bytes, job.now.total), (Some(53_311_960), Some(106_623_921)));
    // More than it should be: the phase has not ended all the same.
    bench.progress.weigh(Some(200_000_000));
    assert!((bench.view().percent - 47.5).abs() < 0.1);
    bench.says("Archive: backup\\mariadb\\a.zip\n");
    assert_eq!((bench.view().percent, bench.progress.grows()), (50.0, None));

    // The size is not known: the clock counts, the bytes are shown.
    let mut bench = Bench::new(Install, &[Core]);
    bench.begin(&[Core]);
    bench.says("===== JDK 27 =====\n");
    bench.progress.weigh(Some(7));
    bench.passes(10);
    let job = bench.view();
    assert_eq!((job.now.bytes, job.now.total), (Some(7), None));
    assert!((job.percent - 12.0 / 167.0 * 100.0).abs() < 0.1, "{}", job.percent);
}

/// The model by the builds of its engine: every phase by its heading, a download by its bytes.
#[test]
fn the_model() {
    for (stage, seconds) in [(LlmCuda, 467), (LlmVulkan, 380), (LlmCpu, 378)] {
        let mut bench = Bench::new(JobKind::Llm, &[stage]);
        bench.begin(&[stage]);
        let mut gone = 0;
        for phase in phases(stage) {
            bench.says(&format!("\r\n{} and more\r\n", phase.marks[0]));
            assert_eq!(bench.phase(), phase.id);
            match phase.load {
                Some(load) => {
                    let total = load.total.unwrap();
                    bench.progress.weigh(Some(total / 2));
                    let job = bench.view();
                    let expected = (gone as f64 + phase.seconds as f64 / 2.0) / seconds as f64 * 100.0;
                    assert!((job.percent - expected).abs() < 0.1, "{:?}: {} for {expected}", phase.id, job.percent);
                    assert_eq!((job.now.bytes, job.now.total), (Some(total / 2), Some(total)));
                }
                None => bench.passes(phase.seconds),
            }
            gone += phase.seconds;
        }
        assert_eq!(gone, seconds);
        bench.ends();
        assert_eq!(serde_json::to_value(stage).unwrap(), json!("llm"));
    }
    // What is in place is not downloaded: the headings follow one another at once.
    let mut bench = Bench::new(JobKind::Llm, &[LlmCuda]);
    bench.begin(&[LlmCuda]);
    bench.says("== 1. Video card ==\r\n== 2. Engine ==\r\nkept\r\n== 3. Model ==\r\nhere\r\n== 4. Test ==\r\n");
    assert_eq!(bench.phase(), PhaseId::LlmTest);
    let names = phases(LlmCuda).iter().map(|phase| phase.id).collect::<Vec<_>>();
    let words = json!(["llmCard", "llmEngine", "llmLibraries", "llmModel", "llmTest"]);
    assert_eq!(serde_json::to_value(names).unwrap(), words);
}

/// Once, and never back: the page may have woken the world since.
#[test]
fn the_background() {
    let mut bench = Bench::new(Install, &[Bots, LlmCuda]);
    bench.begin(&[Bots]);
    let job = bench.view();
    assert!(!job.background && job.aside_percent.is_none());
    bench.ends();
    bench.progress.go_to_background();
    bench.begin(&[LlmCuda]);
    let job = bench.view();
    assert!(job.background && bench.progress.in_background());
    // The bots are a fifth of the bar, and nothing of the model is here yet.
    assert!(job.percent > 20.0 && job.aside_percent.unwrap() < 0.1, "{} {:?}", job.percent, job.aside_percent);
    let all: u64 = phases(LlmCuda).iter().map(|phase| phase.seconds).sum();
    let test = phases(LlmCuda).last().unwrap().seconds;
    bench.says("== 4. Test ==\n");
    let shown = bench.view().aside_percent.unwrap();
    assert!((shown - (all - test) as f64 / all as f64 * 100.0).abs() < 0.1, "{shown}");
    bench.progress.fail(bench.now);
    assert!(bench.view().background);
}

/// On its own the model is the whole work.
#[test]
fn the_percent_of_the_model() {
    let mut bench = Bench::new(JobKind::Llm, &[LlmCpu]);
    assert!(bench.view().background, "before the thread of the work does anything");
    bench.begin(&[LlmCpu]);
    bench.says("== 3. Model ==\n");
    bench.passes(30);
    let job = bench.view();
    assert!(job.percent > 0.0 && (job.aside_percent.unwrap() - job.percent).abs() < 0.001, "{job:?}");
}

#[test]
fn slow() {
    let mut bench = Bench::new(Install, &[Core, StageId::Geodata]);
    bench.begin(&[Core]);
    bench.passes(300);
    assert!(!bench.view().now.slow);
    bench.passes(1);
    assert!(bench.view().now.slow);
    // A long one has more time.
    bench.says("===== ant build =====\n");
    bench.passes(4 * 95);
    assert!(!bench.view().now.slow);
    bench.passes(1);
    assert!(bench.view().now.slow);
    // Whatever it takes, the phase is not over: 167 of 182 less the twentieth of the build.
    assert!(bench.percent < 89.2, "{}", bench.percent);
    bench.ends();
    assert!(!bench.view().now.slow);
}

/// Step 01 has set the server aside: there is more to do than was planned, or other things.
#[test]
fn a_new_plan_in_the_middle() {
    let ids = |bench: &Bench| -> Vec<StageId> { bench.progress.stages(bench.now).into_iter().map(|stage| stage.id).collect() };
    let mut bench = Bench::new(Install, &[Core, Bots]);
    bench.begin(&[Core]);
    bench.passes(167);
    bench.ends();
    let shown = bench.percent;
    assert!((shown - 167.0 / 289.0 * 100.0).abs() < 1.0, "{shown}");
    bench.progress.replan(&[Schema, Bots]);
    // The bar waits, it does not go back (`view` sees to it), and the stage that is over stays so.
    assert_eq!(bench.view().percent, shown);
    assert_eq!(ids(&bench), [Core, Schema, Bots]);
    assert_eq!(bench.states()[0], (StageState::Done, Some(167)));
    for stage in [Schema, Bots] {
        bench.begin(&[stage]);
        assert_eq!(bench.progress.stage_id(), Some(stage));
        bench.passes(10);
        bench.ends();
    }
    assert_eq!(bench.view().percent, 99.0);
    assert!(bench.states().iter().all(|(state, _)| *state == StageState::Done));

    // The same plan again changes nothing.
    let mut bench = Bench::new(Install, &[Core, Database, Schema, Bots]);
    bench.begin(&[Core]);
    bench.passes(100);
    bench.ends();
    let shown = bench.percent;
    bench.progress.replan(&[Database, Schema, Bots]);
    assert_eq!((bench.view().percent, ids(&bench)), (shown, vec![Core, Database, Schema, Bots]));
}

#[test]
fn a_failure() {
    let mut bench = Bench::new(Install, &[Core, Database, Schema]);
    bench.begin(&[Core]);
    bench.passes(3);
    bench.ends();
    bench.begin(&[Database]);
    bench.passes(4);
    bench.progress.fail(bench.now);
    assert_eq!(bench.progress.stage_id(), Some(Database));
    bench.passes(50);
    assert_eq!(bench.states(), [(StageState::Done, Some(3)), (StageState::Failed, Some(4)), (StageState::Waiting, None)]);
}

#[test]
fn shape() {
    let mut bench = Bench::new(Install, &[Database, Schema]);
    bench.begin(&[Database]);
    let expected = json!({
        "kind": "install", "background": false, "percent": 0.0, "asidePercent": null, "seconds": 0,
        "stages": [{"id": "database", "state": "running", "seconds": 0}, {"id": "schema", "state": "waiting", "seconds": null}],
        "now": {"phase": "dbDownload", "bytes": null, "total": 106_623_921, "slow": false},
        "canStop": false, "stopping": false, "stopFailed": null,
    });
    assert_eq!(serde_json::to_value(bench.view()).unwrap(), expected);
}
