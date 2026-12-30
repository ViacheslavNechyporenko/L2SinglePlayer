// The way of a folder to another channel: an update of its own, which the core lets go only forward. Whatever is known here is asked anew
// before the world falls asleep, so the page may be wrong and nothing happens. The steps, git and curl are stand-ins.

use std::sync::Arc;

use serde_json::json;

use super::local_db_tests::make_database;
use super::project_git_tests::on_branch;
use super::setup_job_tests::{finishes, numbers, open_gate, setup, states, to_the_end, until, world_at_work, Stub};
use super::sleeper_tests::{Test, STOP};
use super::start_tests::{brief, inspector, project, FakeWindows, Scene};
use super::update_check_tests::{git_of, said};
use super::TempDir;
use crate::hidden_step::FailureKind;
use crate::launcher_contract;
use crate::project_version::{MAIN, STAGE};
use crate::setup_job::{JobResult, Unfit};
use crate::setup_plan::StageId::{Asleep, Bots, Download, Look, Replace};
use crate::setup_plan::{Closed, JobKind};
use crate::setup_progress::StageState::{Done, Failed, Skipped, Waiting};
use crate::update_check::ProgramEnd;

const HERE: &str = "2026.12.24";
const BOTH: &str = "setup/32_local_db.ps1\nsetup/32_local_db_run.ps1\n";

/// "stage" is of this number, and no other question about a number is asked. Its launcher is this one.
fn stage_is(windows: &FakeWindows, answer: ProgramEnd) {
    windows.curl_says(move |args| match *args.last().unwrap() {
        STAGE => answer.clone(),
        url if url.starts_with(launcher_contract::OF_BRANCH) => said(0, "\n404", ""),
        other => panic!("{other}"),
    });
}

fn number(text: &str) -> ProgramEnd {
    said(0, &format!("{text}\n200"), "")
}

/// The world at work in a folder on "main".
fn world_on_main() -> Test {
    let test = world_at_work();
    on_branch(&test.temp, "main", &"a".repeat(40));
    test.temp.file("VERSION", format!("{HERE}\r\n"));
    test
}

#[test]
fn forward() {
    let test = world_on_main();
    make_database(&test.temp);
    test.windows.git_says(git_of("stage", said(0, BOTH, "")));
    stage_is(&test.windows, number("2026.12.25.2"));
    test.answers(STOP, true, test.world("saving", Some("stop"), Some("console"), 30));
    assert_eq!(test.inspector.switch_channel(true, "stage").unwrap().step_failure, None);
    until(&test, |_, sleep| sleep.busy);
    test.game_ends(true);
    let end = to_the_end(&test.inspector);
    assert_eq!((end.kind, &end.result), (JobKind::Update, &JobResult::Done { changed: false }));
    assert_eq!(states(&end), [(Look, Done), (Asleep, Done), (Download, Done), (Replace, Skipped), (Bots, Skipped)]);
    assert_eq!(test.windows.runs.lock().unwrap()[0].args, ["-Branch", "stage"]);
}

/// Not back, not into the unknown, and not to a version that cannot open the database of this folder: the world works on.
#[test]
fn what_is_not_done() {
    let one = BOTH.lines().next().unwrap();
    for (answer, files, why, word) in [
        (number("2026.12.23.9"), None, Unfit::Older, "older"),
        (said(0, "\n404", ""), None, Unfit::Unknown, "unknown"),
        (ProgramEnd::TimedOut, None, Unfit::Unknown, "unknown"),
        (number(HERE), Some(one), Unfit::NoLocalDb, "noLocalDb"),
    ] {
        let test = world_on_main();
        make_database(&test.temp);
        match files {
            Some(files) => test.windows.git_says(git_of("stage", said(0, files, ""))),
            None => test.windows.git_says(|_, args| panic!("the number goes first: {args:?}")),
        }
        stage_is(&test.windows, answer);
        let before = brief(&test.inspector.inspect());
        assert_eq!(test.inspector.switch_channel(true, "stage").unwrap().step_failure, None);
        let end = to_the_end(&test.inspector);
        assert_eq!((end.kind, &end.result), (JobKind::Update, &JobResult::NotFit { why }));
        assert_eq!(serde_json::to_value(&end.result).unwrap(), json!({"kind": "notFit", "why": word}));
        assert_eq!(states(&end), [(Look, Failed), (Asleep, Waiting), (Download, Waiting), (Replace, Waiting), (Bots, Waiting)]);
        assert!(test.posts().is_empty() && numbers(&test.windows).is_empty());
        assert_eq!(brief(&test.inspector.inspect()), before);
    }
}

/// The ordinary update of the same folder asks for no number: it goes the way its channel goes.
#[test]
fn an_update_asks_for_no_number() {
    let temp = on_the_way("stage");
    let windows = steps_go();
    windows.curl_says(|args| {
        assert!(![MAIN, STAGE].contains(args.last().unwrap()), "{args:?}");
        said(0, "\n404", "")
    });
    let inspector = inspector(&temp, &windows);
    inspector.update_project(false, None).unwrap();
    assert_eq!(to_the_end(&inspector).result, JobResult::Done { changed: false });
}

fn on_the_way(branch: &str) -> TempDir {
    let temp = project();
    on_branch(&temp, branch, &"a".repeat(40));
    temp.file("VERSION", HERE);
    temp
}

fn steps_go() -> Arc<FakeWindows> {
    let windows = FakeWindows::new(Scene::Nothing);
    windows.goes(|root, run, screen| {
        finishes(root, run, screen);
        Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
    });
    windows
}

#[test]
fn from_where_and_to_where() {
    // Without a database of its own git is asked nothing.
    let go = |make: &dyn Fn(&TempDir), to: &str| {
        let temp = on_the_way("main");
        make(&temp);
        let windows = steps_go();
        windows.curl_says(|args| if args.last().unwrap().starts_with(launcher_contract::OF_BRANCH) { said(0, "\n404", "") } else { number(HERE) });
        let inspector = inspector(&temp, &windows);
        let refused = inspector.switch_channel(false, to).unwrap().step_failure.map(|failure| failure.kind);
        if refused.is_none() {
            to_the_end(&inspector);
        }
        let args = windows.runs.lock().unwrap().iter().map(|run| run.args.join(" ")).collect::<Vec<_>>();
        (args, refused)
    };
    let to = |branch: &str| (vec![format!("-Branch {branch}")], None);
    let closed = (vec![], Some(FailureKind::Closed));
    assert_eq!(go(&|_| {}, "stage"), to("stage"));
    assert_eq!(go(&|temp| on_branch(temp, "stage", &"a".repeat(40)), "main"), to("main"));
    assert_eq!(go(&|temp| on_branch(temp, "dev", &"a".repeat(40)), "main"), to("main"));
    // To where it is already, from a branch of a developer, from an archive.
    assert_eq!(go(&|_| {}, "main"), closed);
    assert_eq!(go(&|temp| on_branch(temp, "feature/x", &"a".repeat(40)), "main"), closed);
    assert_eq!(go(&|temp| std::fs::remove_dir_all(temp.path().join(".git")).unwrap(), "stage"), closed);

    let temp = on_the_way("main");
    let windows = steps_go();
    for word in ["dev", "", "Main", "stage -Undo"] {
        assert_eq!(inspector(&temp, &windows).switch_channel(true, word).unwrap_err(), "notAChannel", "{word}");
    }
}

/// A version whose server knows no way to be stopped by the launcher, as "main" of December 2026: the player stops it himself first.
#[test]
fn a_world_that_cannot_be_put_to_sleep() {
    let temp = on_the_way("main");
    let windows = steps_go();
    windows.now(Scene::Works);
    windows.curl_says(|args| panic!("{args:?}"));
    let inspector = inspector(&temp, &windows);
    assert_eq!(setup(&inspector).closed, Some(Closed::World));
    let state = inspector.switch_channel(true, "stage").unwrap();
    assert_eq!(state.step_failure.map(|failure| failure.kind), Some(FailureKind::Closed));
    assert!(numbers(&windows).is_empty());
}
