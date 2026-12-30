// "Repair" (ADR-2011): what each work is made of, when it is closed, what is left of one that broke off, and the works themselves on a
// temporary folder. The steps are stand-ins (setup_job_tests.rs).

use std::fs;
use std::sync::Arc;
use std::time::Duration;

use serde_json::json;

use super::local_db_tests::{make_database, DATA, LOCK, MARK};
use super::project_tests::source;
use super::setup_job_tests::{failed, finishes, makes, numbers, open_gate, setup, states, to_the_end, Stub};
use super::sleeper_tests::working;
use super::start_tests::{brief, inspector, project, steps, FakeWindows, Scene};
use super::state_tests::all;
use super::step_lock_tests::hold;
use super::takeover_tests::{over, Desk, NEW_SOURCE};
use super::TempDir;
use crate::hidden_step::{FailureKind, StepFailure};
use crate::project_git;
use crate::repair_plan::{self, copy_time, order, pending, DatabaseWindow, HalfWork, Moves, Pending, RepairClosed, Repairs, Work, WorldCopy};
use crate::setup_job::JobResult;
use crate::setup_plan::StageId::{Aside, Bots, Core, CoreFresh, NewDatabase, Schema, Seal, Swap};
use crate::setup_plan::{a_step_runs, phases, runs_of, usual_seconds, Closed, InstallClosed, JobKind, Stranger};
use crate::setup_progress::StageState::{Done, Failed, Waiting};
use crate::state::{Condition, Fix, Log};
use crate::verdict::World;

const WORLD_MARK: &str = r"setup\logs\35_world_reset_pending.txt";
const LOG_02: &str = r"setup\logs\02_database.log";
const LOG_09: &str = r"setup\logs\09_build_bots.log";
const HALF_UPDATE: &str = r"setup\logs\23_update_pending.txt";
const COPY: &str = r"backup\reset_20261228_101500";
const SHA: &str = "a4c31517a4c31517a4c31517a4c31517a4c31517";
const OTHER: &str = "1111111111111111111111111111111111111111";
const WORKS: [Work; 5] = [Work::Access, Work::Reset, Work::Return, Work::Rebuild, Work::RebuildFresh];

fn look(temp: &TempDir) -> Repairs {
    repair_plan::look(temp.path(), &all(temp), Log::AtRest)
}

/// The source files of the core, whole.
fn core_files(temp: &TempDir) {
    const FILES: &str = r"L2J_Mobius\L2J_Mobius_CT_0_Interlude";
    temp.file(r"L2J_Mobius\.git\HEAD", format!("{SHA}\n"));
    temp.file(&format!(r"{FILES}\build.xml"), "");
    temp.folder(&format!(r"{FILES}\java"));
    temp.folder(&format!(r"{FILES}\dist"));
}

/// Everything is in place, the database lies in the folder.
fn own() -> TempDir {
    let temp = project();
    make_database(&temp);
    core_files(&temp);
    temp.file(r"setup\world_format.txt", "1\r\n");
    temp
}

/// The same in a place where the core can be built, as far as it matters here.
fn plain() -> TempDir {
    let temp = TempDir::plain();
    steps(&temp);
    make_database(&temp);
    core_files(&temp);
    temp.folder(r"tools\jdk-27+35");
    temp.folder(r"tools\apache-ant-1.10.15");
    temp.file(r"L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip", "zip");
    temp.folder(r"server\game\config");
    temp.file(LOG_02, "SETUP 02 FINISHED\r\n");
    temp.file(r"setup\world_format.txt", "1\r\n");
    temp
}

fn world_mark(temp: &TempDir, op: &str, state: &str) {
    temp.file(WORLD_MARK, format!("format=1\r\nop={op}\r\ncopy={COPY}\r\nstate={state}\r\n"));
}

const RECORD: [(&str, &str); 9] = [
    ("format", "1"),
    ("kind", "reset"),
    ("time", "20261228_101500"),
    ("state", "whole"),
    ("version", "2026.12.20"),
    ("core_sha", SHA),
    ("world_format", "1"),
    ("mariadb", "12.3.4"),
    ("db_bytes", "1000"),
];

/// `changes` - other values of its record, or more of them.
fn copy_in(temp: &TempDir, folder: &str, changes: &[(&str, &str)]) {
    let changed = |key: &str| changes.iter().find(|(name, _)| *name == key).map(|(_, value)| *value);
    let kept = RECORD.iter().map(|(key, value)| (*key, changed(key).unwrap_or(value)));
    let more = changes.iter().filter(|(name, _)| RECORD.iter().all(|(key, _)| key != name)).copied();
    let text: String = kept.chain(more).map(|(key, value)| format!("{key}={value}\r\n")).collect();
    temp.file(&format!(r"{folder}\copy.txt"), text);
    temp.folder(&format!(r"{folder}\db_data\mysql"));
}

fn remove(temp: &TempDir, folder: &str) {
    fs::remove_dir_all(temp.path().join(folder)).unwrap();
}

/// Of the five works, in their order; None - it is open, or there is nothing to offer.
fn closed(repairs: &Repairs) -> [Option<RepairClosed>; 5] {
    WORKS.map(|work| repairs.of(work).and_then(|offer| offer.closed))
}

#[test]
fn what_each_work_is_made_of() {
    let temp = plain();
    let repairs = look(&temp);
    assert_eq!(closed(&repairs), [None; 5]);
    assert_eq!(repairs.access.stages, [Schema]);
    assert_eq!(repairs.reset.stages, [Aside, NewDatabase, Schema, Seal]);
    assert_eq!(repairs.rebuild.stages, [Bots]);
    assert_eq!(repairs.rebuild_fresh.stages, [CoreFresh, Bots]);
    assert_eq!((repairs.back, repairs.copy, repairs.pending), (None, None, None));
    copy_in(&temp, COPY, &[("bots_bytes", "24")]);
    let repairs = look(&temp);
    assert_eq!(repairs.back.as_ref().unwrap().stages, [Swap, Schema, Seal]);
    let copy = WorldCopy { time: Some(1_798_452_900_000), bytes: Some(1024), version: Some("2026.12.20".into()) };
    assert_eq!(repairs.copy, Some(copy));
    for work in WORKS {
        let offer = repairs.of(work).unwrap();
        assert_eq!(offer.seconds, usual_seconds(&offer.stages));
        let runs = order(work, None, false, &repairs).unwrap();
        assert_eq!((runs.kind, runs.asleep, runs.look), (work.kind(), false, None));
        assert_eq!(runs.runs, runs_of(&offer.stages));
    }
    // With what each step is run.
    let args: Vec<(&str, String)> = runs_of(&[Aside, NewDatabase, Schema, Swap, Seal, CoreFresh]).into_iter().map(|run| (run.step.number, run.args.join(" "))).collect();
    let expected = [("35", "-Reset"), ("32", "-NewWorld"), ("02", ""), ("35", "-Return"), ("35", "-Seal"), ("01", "-Fresh")].map(|(step, args)| (step, args.to_string()));
    assert_eq!(args, expected);
}

/// The rule of the closing: a state of the folder, and what it means for "access", "reset", "return", "rebuild", "rebuild anew".
#[test]
fn why_it_is_closed() {
    use RepairClosed::{AccessFirst, HalfWorld, NoData, NotInstalled, Path, Strange, System, Unfinished};
    type Spoil = fn(&TempDir);
    let all_five = |why| [Some(why); 5];
    let cases: [(&str, Spoil, [Option<RepairClosed>; 5]); 11] = [
        ("whole", |_| {}, [None; 5]),
        ("an update broke off", |temp| drop(temp.file(HALF_UPDATE, "")), all_five(Unfinished)),
        ("the mark is spoiled", |temp| drop(temp.file(WORLD_MARK, "x")), all_five(Strange)),
        ("reset, going", |temp| world_mark(temp, "reset", "out"), [Some(HalfWorld), None, None, Some(HalfWorld), Some(HalfWorld)]),
        ("reset, made", |temp| world_mark(temp, "reset", "database"), [Some(HalfWorld), None, None, Some(HalfWorld), Some(HalfWorld)]),
        ("return, going", |temp| world_mark(temp, "return", "in"), [Some(HalfWorld), Some(HalfWorld), None, Some(HalfWorld), Some(HalfWorld)]),
        (
            "both: the files of the project come first",
            |temp| {
                temp.file(HALF_UPDATE, "");
                world_mark(temp, "reset", "database");
            },
            all_five(Unfinished),
        ),
        ("no server", |temp| remove(temp, r"server\game\config"), all_five(NotInstalled)),
        ("a service of Windows", |temp| fs::remove_file(temp.path().join(MARK)).unwrap(), [Some(System), Some(System), Some(System), None, None]),
        ("the world is gone", |temp| remove(temp, r"database\data"), [Some(NoData), Some(NoData), None, None, None]),
        ("the database is not whole", |temp| fs::remove_file(temp.path().join(r"database\my.ini")).unwrap(), [None, Some(AccessFirst), Some(AccessFirst), None, None]),
    ];
    for (name, spoil, expected) in cases {
        let temp = plain();
        copy_in(&temp, COPY, &[]);
        spoil(&temp);
        let repairs = look(&temp);
        assert_eq!(closed(&repairs), expected, "{name}");
        for (work, closed) in WORKS.into_iter().zip(expected) {
            assert_eq!(order(work, None, false, &repairs).err(), closed.map(|_| FailureKind::Closed), "{name} {work:?}");
        }
    }
    // The path matters to the build of the core alone, and so does the step that is not there.
    let temp = own();
    copy_in(&temp, COPY, &[]);
    assert_eq!(closed(&look(&temp)), [None, None, None, None, Some(Path)]);
    let temp = plain();
    copy_in(&temp, COPY, &[]);
    fs::remove_file(temp.path().join(r"setup\35_world_reset.ps1")).unwrap();
    let no_step = Some(RepairClosed::NoStep);
    assert_eq!(closed(&look(&temp)), [None, no_step, no_step, None, no_step]);
}

/// What closes every work alike, whatever the folder says.
#[test]
fn nothing_beside_a_world_or_another_step() {
    let temp = plain();
    copy_in(&temp, COPY, &[]);
    let repairs = look(&temp);
    for work in WORKS {
        assert!(order(work, None, false, &repairs).is_ok());
        assert_eq!(order(work, None, true, &repairs).err(), Some(FailureKind::Closed), "it is not put to sleep from here");
        for (closed, failure) in [
            (Closed::Busy, FailureKind::Busy),
            (Closed::LlmElsewhere, FailureKind::Busy),
            (Closed::World, FailureKind::Closed),
            (Closed::Unknown, FailureKind::Closed),
            (Closed::OldLauncher, FailureKind::Closed),
        ] {
            assert_eq!(order(work, Some(closed), false, &repairs).err(), Some(failure), "{work:?} {closed:?}");
        }
    }
    remove(&temp, "backup");
    assert_eq!(order(Work::Return, None, false, &look(&temp)).err(), Some(FailureKind::Closed), "there is no copy");
}

#[test]
fn a_mark_and_what_it_is_not() {
    let temp = TempDir::new();
    assert_eq!(pending(temp.path()), None);
    let copy = COPY.to_string();
    for (op, state, expected) in [
        ("reset", "out", Pending::Reset { moves: Moves::Going, copy: copy.clone() }),
        ("reset", "database", Pending::Reset { moves: Moves::Made, copy: copy.clone() }),
        ("return", "out", Pending::Return { moves: Moves::Going, copy: copy.clone() }),
        ("return", "in", Pending::Return { moves: Moves::Going, copy: copy.clone() }),
        ("return", "database", Pending::Return { moves: Moves::Made, copy }),
        ("reset", "in", Pending::Strange),
        ("reset", "", Pending::Strange),
        ("swap", "out", Pending::Strange),
    ] {
        world_mark(&temp, op, state);
        assert_eq!(pending(temp.path()), Some(expected), "{op} {state}");
    }
    for text in ["", "op=reset\nstate=out\n", "format=2\nop=reset\nstate=out\n", "\u{0}\u{0}"] {
        temp.file(WORLD_MARK, text);
        assert_eq!(pending(temp.path()), Some(Pending::Strange), "{text:?}");
    }
}

/// What is left is read from the mark and the folder, not from the record of the work.
#[test]
fn what_is_left_of_a_work_that_broke_off() {
    let temp = plain();
    let left = |op: &str, state: &str, work: Work| {
        world_mark(&temp, op, state);
        let repairs = look(&temp);
        assert_eq!(repairs.pending, Some(if op == "reset" { HalfWork::Reset } else { HalfWork::Return }));
        repairs.of(work).unwrap().stages.clone()
    };
    assert_eq!(left("reset", "out", Work::Reset), [Aside, NewDatabase, Schema, Seal]);
    // The new database is made: only the rest. It is not: neither without its files nor without the last word of the step.
    assert_eq!(left("reset", "database", Work::Reset), [Schema, Seal]);
    let mark = fs::read(temp.path().join(MARK)).unwrap();
    temp.file(MARK, r#"{"format":1,"state":"creating"}"#);
    assert_eq!(left("reset", "database", Work::Reset), [NewDatabase, Schema, Seal]);
    temp.file(MARK, mark);
    remove(&temp, r"database\data");
    assert_eq!(left("reset", "database", Work::Reset), [NewDatabase, Schema, Seal]);
    assert_eq!(left("reset", "out", Work::Return), [Swap, Schema, Seal]);
    assert_eq!(left("reset", "database", Work::Return), [Swap, Schema, Seal]);
    for state in ["out", "in"] {
        assert_eq!(left("return", state, Work::Return), [Swap, Schema, Seal]);
    }
    assert_eq!(left("return", "database", Work::Return), [Schema, Seal]);
    // The copy the mark names, while it is still being filled and after that; no other folder is looked into.
    for folder in [format!("{COPY}.part"), COPY.to_string()] {
        copy_in(&temp, &folder, &[("state", "moving")]);
        world_mark(&temp, "reset", "out");
        assert_eq!(look(&temp).copy.unwrap().bytes, Some(1000), "{folder}");
        remove(&temp, &folder);
    }
    copy_in(&temp, r"elsewhere\reset_20261228_101500", &[]);
    for copy in [r"elsewhere\reset_20261228_101500", r"backup\..\elsewhere\reset_20261228_101500", r"C:\reset_1", ""] {
        temp.file(WORLD_MARK, format!("format=1\nop=reset\nstate=out\ncopy={copy}\n"));
        assert_eq!(look(&temp).copy, None, "{copy}");
    }
}

#[test]
fn which_copy_and_whether_it_fits() {
    use RepairClosed::{CopyBroken, CopyCore, CopyHalf, CopyMariadb, CopyNewer};
    for (changes, expected) in [
        (vec![], None),
        (vec![("state", "moving")], Some(CopyBroken)),
        (vec![("format", "2")], Some(CopyBroken)),
        (vec![("kind", "leave")], Some(CopyBroken)),
        (vec![("mariadb", "11.4.0")], Some(CopyMariadb)),
        // The program itself was asked then, and the step asks the one of now; it did not answer - by the record, as before.
        (vec![("mariadb", "11.4.0"), ("mariadb_program", "11.4.0")], None),
        (vec![("mariadb", "11.4.0"), ("mariadb_program", "")], Some(CopyMariadb)),
        (vec![("schema_mark", "no")], None),
        (vec![("schema_mark", "yes")], Some(CopyHalf)),
        (vec![("schema_mark", "yes"), ("mariadb", "11.4.0")], Some(CopyHalf)),
        (vec![("schema_mark", "yes"), ("state", "moving")], Some(CopyBroken)),
        (vec![("core_sha", OTHER)], Some(CopyCore)),
        // Nothing is known of its core: the step warns and goes on.
        (vec![("core_sha", "unknown")], None),
        (vec![("core_sha", "none")], None),
        (vec![("world_format", "2")], Some(CopyNewer)),
        (vec![("world_format", "0")], None),
    ] {
        let temp = own();
        copy_in(&temp, COPY, &changes);
        assert_eq!(look(&temp).back.unwrap().closed, expected, "{changes:?}");
    }
    let temp = own();
    copy_in(&temp, COPY, &[]);
    assert_eq!(look(&temp).copy_folder.as_deref(), Some(COPY));
    // The step looks for the mark itself.
    let mark = temp.file(&format!(r"{COPY}\setup_state\db_schema_incomplete.txt"), "");
    assert_eq!(look(&temp).back.unwrap().closed, Some(CopyHalf));
    fs::remove_file(mark).unwrap();
    remove(&temp, &format!(r"{COPY}\db_data"));
    assert_eq!(look(&temp).back.unwrap().closed, Some(CopyBroken));

    // The newest whole one, as step 35 takes it. One that is being made or was never finished is offered to nobody.
    let temp = own();
    let version = |temp: &TempDir| look(temp).copy.map(|copy| copy.version.unwrap());
    copy_in(&temp, r"backup\reset_20270101_000000.part", &[]);
    copy_in(&temp, r"backup\reset_20270101_000000.del", &[]);
    copy_in(&temp, r"backup\world_20270101_000000", &[]);
    copy_in(&temp, r"backup\reset_20270102_000000", &[("state", "unfinished")]);
    assert_eq!(version(&temp), None);
    copy_in(&temp, r"backup\reset_20261201_000000", &[("version", "first")]);
    copy_in(&temp, r"backup\reset_20261202_000000", &[("version", "second")]);
    copy_in(&temp, r"backup\reset_20261203_000000", &[("version", "spoiled"), ("state", "moving")]);
    assert_eq!((version(&temp), look(&temp).back.unwrap().closed), (Some("second".into()), None));
    // A newer one that cannot come back itself does not hide it: by its record or by the mark in it.
    copy_in(&temp, r"backup\reset_20261204_000000", &[("version", "half"), ("schema_mark", "yes")]);
    copy_in(&temp, r"backup\reset_20261205_000000", &[("version", "marked")]);
    temp.file(r"backup\reset_20261205_000000\setup_state\db_schema_incomplete.txt", "");
    assert_eq!((version(&temp), look(&temp).back.unwrap().closed), (Some("second".into()), None));
    // Only such ones: the newest of them is shown, closed.
    remove(&temp, r"backup\reset_20261201_000000");
    remove(&temp, r"backup\reset_20261202_000000");
    assert_eq!((version(&temp), look(&temp).back.unwrap().closed), (Some("marked".into()), Some(CopyHalf)));
}

/// Step 01 brings the core to the pinned commit, and the world of the copy is of the core of now.
#[test]
fn a_rebuild_that_changes_the_server() {
    const UNFIT: &str = r"setup\logs\09_core_unfit.txt";
    const BUILD: &str = r"L2J_Mobius\build";
    let pinned = |temp: &TempDir, sha: &str| drop(temp.file(r"setup\01_core_pin.ps1", format!("# $L2CoreCommit\r\n$L2CoreCommit = '{sha}'\r\n")));
    let unfit = |temp: &TempDir, head: &str| drop(temp.file(UNFIT, format!("core_unfit\r\ndate\t2026-12-28 10:00:00\r\nhead\t{head}\r\npinned\t{OTHER}\r\nreason\tant\r\n")));
    let loses = |temp: &TempDir| [look(temp).rebuild_loses_copy, look(temp).fresh_loses_copy];
    let temp = plain();
    copy_in(&temp, COPY, &[]);
    assert_eq!(loses(&temp), [false, false], "the file of the step is not there");
    pinned(&temp, "not a commit");
    assert_eq!(loses(&temp), [false, false]);
    pinned(&temp, SHA);
    assert_eq!(loses(&temp), [false, false], "the same version");
    pinned(&temp, OTHER);
    // Only the bots are built: the core stays.
    assert_eq!(loses(&temp), [false, true]);
    remove(&temp, BUILD);
    assert_eq!((look(&temp).rebuild.stages, loses(&temp)), (vec![Core, Bots], [false, true]));
    unfit(&temp, SHA);
    assert_eq!(loses(&temp), [true, true]);
    // The mark of another core: step 01 takes it away and leaves the core.
    unfit(&temp, OTHER);
    assert_eq!(loses(&temp), [false, false]);
    fs::remove_file(temp.path().join(UNFIT)).unwrap();
    remove(&temp, r"L2J_Mobius\L2J_Mobius_CT_0_Interlude\dist");
    assert_eq!((look(&temp).rebuild.stages, loses(&temp)), (vec![CoreFresh, Bots], [true, true]));
    // Nothing is lost: nobody knows of what core the copy is, it cannot come back anyway, or there is none.
    for changes in [("core_sha", "unknown"), ("state", "moving"), ("schema_mark", "yes")] {
        copy_in(&temp, COPY, &[changes]);
        assert_eq!(loses(&temp), [false, false], "{changes:?}");
    }
    remove(&temp, COPY);
    assert_eq!(loses(&temp), [false, false]);
    // The file of the step itself is read.
    temp.file(r"setup\01_core_pin.ps1", include_str!(r"..\..\..\..\..\setup\01_core_pin.ps1"));
    temp.file(r"L2J_Mobius\.git\HEAD", format!("{OTHER}\n"));
    copy_in(&temp, COPY, &[("core_sha", OTHER)]);
    assert_eq!(loses(&temp), [true, true]);
}

/// The database of the world that was set aside was itself not filled to the end: step 02 would ask, and there is nobody to answer it.
/// The new world is made to the end instead; a return that has begun goes on.
#[test]
fn a_copy_that_was_not_filled_to_the_end() {
    const HALF: Option<RepairClosed> = Some(RepairClosed::CopyHalf);
    let temp = plain();
    let of = |op: &str, state: &str| {
        world_mark(&temp, op, state);
        let repairs = look(&temp);
        let may = |work| order(work, None, false, &repairs).is_ok();
        let closed = repairs.back.as_ref().unwrap().closed;
        assert_eq!(may(Work::Return), closed.is_none(), "{op} {state}");
        assert_eq!((may(Work::Reset), repairs.reset.closed.is_none()), (op == "reset", op == "reset"), "{op} {state}");
        (closed, repairs.copy_folder.unwrap())
    };
    // Its database is filled; nothing has left its place yet.
    assert_eq!(of("reset", "out"), (None, r"database\data".to_string()));
    let part = format!("{COPY}.part");
    for folder in [part.as_str(), COPY] {
        copy_in(&temp, folder, &[("state", "moving"), ("schema_mark", "yes")]);
        for (op, state, closed) in [("reset", "out", HALF), ("reset", "database", HALF), ("return", "out", None), ("return", "in", None), ("return", "database", None)] {
            assert_eq!(of(op, state), (closed, folder.to_string()), "{op} {state}");
        }
        remove(&temp, folder);
    }
    // The mark that has not moved is of the old world; after the moves it is of the new one, and step 02 fills that again.
    copy_in(&temp, COPY, &[]);
    assert!(!look(&temp).now_half);
    temp.file(r"server\setup_state\db_schema_incomplete.txt", "");
    assert_eq!([of("reset", "out").0, of("reset", "database").0, of("return", "out").0], [HALF, None, None]);
    // The page does not promise to bring it back.
    assert!(look(&temp).now_half);
}

/// The names both sides read, and the copy both sides choose.
#[test]
fn the_step_marks_the_copy_the_same_way() {
    let step = include_str!(r"..\..\..\..\..\setup\35_world_reset.ps1");
    for words in [r"'server\setup_state\db_schema_incomplete.txt'", r"'setup_state\db_schema_incomplete.txt'", "'schema_mark' $(if ([IO.File]::Exists($ResetSchema)) { 'yes' } else { 'no' })", "\"mariadb_program=$(", "if ($keys.mariadb_program -and $programNow) {"] {
        assert!(step.contains(words), "{words}");
    }
    for rule in [
        r"$filled = @($marked | Where-Object { -not (Test-L2ResetHalf (Join-Path $ResetBackup $_)) })",
        r#"return "backup\$(@($filled + $marked)[0])""#,
        "if ($keepHalf -and ($otherState -eq 'whole') -and (-not (Test-L2ResetHalf $otherDir)))",
    ] {
        assert!(step.contains(rule), "{rule}");
    }
}

#[test]
fn the_time_of_a_copy() {
    assert_eq!(copy_time("19700101_000000"), Some(0));
    assert_eq!(copy_time("20261228_101500"), Some(1_798_452_900_000));
    assert_eq!(copy_time("20240229_235959"), Some(1_709_251_199_000));
    assert_eq!(copy_time("20240301_000000"), Some(1_709_251_200_000));
    for text in ["", "20261228", "20261228-101500", "20261328_101500", "20261200_101500", "20261228_241500", "2026122８_10150", "+0261228_101500", "19691231_235959"] {
        assert_eq!(copy_time(text), None, "{text}");
    }
}

/// The source files of the core: whole, spoiled, and a download anew that broke off.
#[test]
fn what_the_build_begins_with() {
    const BUILD: &str = r"L2J_Mobius\L2J_Mobius_CT_0_Interlude\build.xml";
    let stages = |spoil: fn(&TempDir)| {
        let temp = plain();
        spoil(&temp);
        look(&temp).rebuild.stages
    };
    assert_eq!(stages(|_| {}), [Bots]);
    assert_eq!(stages(|temp| fs::remove_file(temp.path().join(BUILD)).unwrap()), [CoreFresh, Bots]);
    assert_eq!(stages(|temp| remove(temp, r"L2J_Mobius\L2J_Mobius_CT_0_Interlude\dist")), [CoreFresh, Bots]);
    assert_eq!(stages(|temp| remove(temp, r"L2J_Mobius\.git")), [Core, Bots]);
    assert_eq!(stages(|temp| remove(temp, r"L2J_Mobius\build")), [Core, Bots]);
    let broke_off = |temp: &TempDir| {
        temp.folder("L2J_Mobius.old");
        remove(temp, "L2J_Mobius");
    };
    assert_eq!(stages(broke_off), [CoreFresh, Bots]);
    // The old files could not be deleted after the new ones were built, or the download came to its end.
    assert_eq!(stages(|temp| drop(temp.folder("L2J_Mobius.old"))), [Bots]);
    let replaced = |temp: &TempDir| {
        temp.file(r"L2J_Mobius.old\.l2_replaced", "");
        remove(temp, r"L2J_Mobius\.git");
    };
    assert_eq!(stages(replaced), [Core, Bots]);

    let temp = plain();
    assert!(!look(&temp).build_failed);
    temp.file(LOG_09, "SETUP 09 FAILED: javac");
    assert!(look(&temp).build_failed);
}

#[test]
fn the_commit_of_a_core() {
    let temp = TempDir::new();
    assert_eq!(project_git::head(temp.path()), None);
    for (head, expected) in [(SHA, Some(SHA)), ("ref: refs/heads/none", None), ("x", None), ("", None)] {
        temp.file(r".git\HEAD", format!("{head}\n"));
        assert_eq!(project_git::head(temp.path()).as_deref(), expected, "{head}");
    }
    super::project_git_tests::on_branch(&temp, "main", OTHER);
    assert_eq!(project_git::head(temp.path()).as_deref(), Some(OTHER));
}

/// Between the moves the launcher has no world to wake and nothing to set up. The mark alone says so.
#[test]
fn a_world_that_is_not_whole_is_closed() {
    let temp = own();
    temp.file(NEW_SOURCE, "");
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    assert_eq!(inspector.inspect().verdict.world, World::Playable);
    for (op, state) in [("reset", "out"), ("reset", "database"), ("return", "in"), ("x", "x")] {
        world_mark(&temp, op, state);
        let state = inspector.inspect();
        assert_eq!(brief(&state), (World::Half, None), "{op}");
        let view = state.setup.unwrap();
        assert_eq!(view.install.closed, Some(InstallClosed::HalfWorld));
        assert_eq!(serde_json::to_value(World::Half).unwrap(), "halfWorld");
        inspector.wake_world(true, true).unwrap();
        assert_eq!(windows.starts(), (0, 0));
        assert_eq!(inspector.install_server(false, false, false, false, None).step_failure, Some(StepFailure::plain(FailureKind::Closed)));
        assert_eq!(inspector.update_project(false, None).unwrap().step_failure, Some(StepFailure::plain(FailureKind::Closed)));
        assert_eq!(inspector.repair_server(Work::Rebuild).step_failure, Some(StepFailure::plain(FailureKind::Closed)));
        assert!(numbers(&windows).is_empty());
    }
    fs::remove_file(temp.path().join(WORLD_MARK)).unwrap();
    assert_eq!(inspector.inspect().verdict.world, World::Playable);
}

/// The database was made, and its files are gone: neither "ready" nor a plan that ends in a refusal.
#[test]
fn a_database_without_its_files() {
    let temp = own();
    remove(&temp, r"database\data");
    let database = all(&temp).into_iter().find(|part| part.id == "database").unwrap();
    assert_eq!((database.state, database.messages[0].key, database.fix), (Condition::Missing, "database.localNoData", Fix::Repair));
    assert!(database.blocks_launch);
    assert_eq!(serde_json::to_value(database.fix).unwrap(), json!({"kind": "repair"}));
    let inspector = inspector(&temp, &FakeWindows::new(Scene::Nothing));
    let state = inspector.inspect();
    assert_eq!(brief(&state).0, World::Blocked);
    assert_eq!(state.setup.unwrap().install.closed, Some(InstallClosed::NoData));
    // Nothing is looked at deeper than the folder itself.
    temp.folder(r"database\data\mysql");
    assert_eq!(all(&temp).into_iter().find(|part| part.id == "database").unwrap().state, Condition::Ok);
}

fn works() -> (TempDir, Arc<FakeWindows>) {
    let temp = own();
    let windows = FakeWindows::new(Scene::Nothing);
    windows.goes(|root, run, screen| {
        finishes(root, run, screen);
        makes(root, run);
        Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
    });
    (temp, windows)
}

#[test]
fn the_works_from_end_to_end() {
    for (work, stages, steps) in [
        (Work::Access, vec![Schema], vec!["02"]),
        (Work::Reset, vec![Aside, NewDatabase, Schema, Seal], vec!["35", "32", "02", "35"]),
        (Work::Return, vec![Swap, Schema, Seal], vec!["35", "02", "35"]),
        (Work::Rebuild, vec![Bots], vec!["09"]),
    ] {
        let (temp, windows) = works();
        copy_in(&temp, COPY, &[]);
        let inspector = inspector(&temp, &windows);
        let state = inspector.repair_server(work);
        assert_eq!(state.step_failure, None, "{work:?}");
        let end = to_the_end(&inspector);
        assert_eq!((end.kind, &end.result), (work.kind(), &JobResult::Done { changed: false }));
        assert_eq!(states(&end), stages.iter().map(|stage| (*stage, Done)).collect::<Vec<_>>());
        assert_eq!(numbers(&windows), steps);
        assert!(!temp.path().join(WORLD_MARK).exists());
        assert_eq!(brief(&inspector.inspect()).0, World::Ready, "{work:?}");
    }
}

/// It fails after the world was moved: "Continue" does only the rest.
#[test]
fn a_reset_that_fails_goes_on() {
    let (temp, windows) = works();
    windows.goes(|root, run, screen| {
        finishes(root, run, screen);
        if run.step.number == "32" {
            fs::write(screen, "SETUP 32 FAILED: the port is taken\r\n").unwrap();
            fs::write(root.join(run.step.log), "SETUP 32 FAILED: the port is taken\r\n").unwrap();
            return Ok(Box::new(Stub { gate: open_gate(), code: 1 }));
        }
        makes(root, run);
        Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
    });
    let inspector = inspector(&temp, &windows);
    inspector.repair_server(Work::Reset);
    let end = to_the_end(&inspector);
    assert_eq!(end.result, failed(NewDatabase, FailureKind::Failed, Some("SETUP 32 FAILED: the port is taken")));
    assert_eq!(states(&end), [(Aside, Done), (NewDatabase, Failed), (Schema, Waiting), (Seal, Waiting)]);
    let view = setup(&inspector);
    assert_eq!((view.repair.pending, view.repair.reset.stages), (Some(HalfWork::Reset), vec![NewDatabase, Schema, Seal]));
    windows.goes(|root, run, screen| {
        finishes(root, run, screen);
        makes(root, run);
        Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
    });
    inspector.repair_server(Work::Reset);
    assert_eq!(to_the_end(&inspector).result, JobResult::Done { changed: false });
    assert_eq!(numbers(&windows), ["35", "32", "32", "02", "35"]);
}

/// The launcher is closed in the middle of a work. The next one takes it over, tells how it broke off, or finds it done by hand.
#[test]
fn a_repair_and_the_next_launcher() {
    let begun = |work: Work, waits: &'static str| {
        let (temp, windows) = works();
        temp.file(LOG_02, "SETUP 02 FINISHED\r\n");
        copy_in(&temp, COPY, &[]);
        let first = inspector(&temp, &windows);
        let desk = Desk::new(temp, windows, waits, "");
        first.repair_server(work);
        desk.waits_for(waits);
        // While it goes on nothing is read of what the steps change: the page says what was true before it.
        assert_eq!(setup(&first).repair.pending, None);
        assert_eq!(brief(&first.inspect()), (World::Repairing, None));
        assert!(first.world_lives(), "the window asks before it closes");
        // The world of the last minute: the old words of the logs are older than the work.
        desk.close(&first, Duration::ZERO);
        desk
    };
    let mut desk = begun(Work::Reset, "32");
    let second = desk.open("");
    assert_eq!(brief(&second.inspect()), (World::Repairing, None));
    desk.ends();
    assert_eq!(to_the_end(&second).result, JobResult::Done { changed: false });
    assert_eq!(numbers(&desk.windows), ["35", "32", "02", "35"]);

    for (work, waits, stage) in [(Work::Reset, "02", Schema), (Work::Return, "02", Schema), (Work::Access, "02", Schema), (Work::Rebuild, "09", Bots)] {
        let mut desk = begun(work, waits);
        desk.end_with(1);
        let (second, end) = over(&mut desk);
        assert_eq!((end.kind, &end.result), (work.kind(), &JobResult::Broken { stage }), "{work:?}");
        // By hand, without the launcher.
        let log = if waits == "09" { LOG_09 } else { LOG_02 };
        std::thread::sleep(Duration::from_millis(20));
        desk.says(log, &format!("SETUP {waits} FINISHED\r\n"));
        if work.kind().moves_the_world() {
            assert!(setup(&second).last.is_some(), "the mark is there still");
            fs::remove_file(desk.temp.path().join(WORLD_MARK)).unwrap();
        }
        assert_eq!((setup(&second).last, desk.record().exists()), (None, false), "{work:?}");
    }
}

/// Before the first move nothing was done: the words about it stay.
#[test]
fn a_reset_that_has_not_moved_anything() {
    let (temp, windows) = works();
    let first = inspector(&temp, &windows);
    let mut desk = Desk::new(temp, windows, "35", "");
    first.repair_server(Work::Reset);
    desk.waits_for("35");
    desk.close(&first, Duration::from_secs(5));
    desk.end_with(1);
    let (second, end) = over(&mut desk);
    assert_eq!((end.result, setup(&second).last.is_some()), (JobResult::Broken { stage: Aside }, true));
}

#[test]
fn the_window_for_a_database_of_windows() {
    let temp = project();
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    assert_eq!(setup(&inspector).repair.access.closed, Some(RepairClosed::System));
    for (window, file) in [(DatabaseWindow::Access, "02_database.bat"), (DatabaseWindow::Password, "02a_reset_root.bat")] {
        assert_eq!(inspector.open_database_window(window).unwrap().step_failure, None);
        assert_eq!(windows.opened.lock().unwrap().pop(), Some(temp.path().join("setup").join(file).to_string_lossy().into_owned()));
    }
    assert_eq!(inspector.repair_server(Work::Access).step_failure, Some(StepFailure::plain(FailureKind::Closed)));
    // Not beside a world, not for a database of the folder, not in the middle of another work.
    windows.now(Scene::Works);
    assert_eq!(inspector.open_database_window(DatabaseWindow::Access).unwrap().step_failure, Some(StepFailure::plain(FailureKind::Closed)));
    windows.now(Scene::Nothing);
    make_database(&temp);
    assert_eq!(inspector.open_database_window(DatabaseWindow::Access).unwrap().step_failure, Some(StepFailure::plain(FailureKind::Closed)));
    assert!(windows.opened.lock().unwrap().is_empty());
    assert!(numbers(&windows).is_empty());
}

/// The world sleeps before a repair is begun: the page offers that first.
#[test]
fn not_while_the_world_works() {
    let test = working();
    let state = test.inspector.repair_server(Work::Rebuild);
    assert_eq!(state.step_failure, Some(StepFailure::plain(FailureKind::Closed)));
    assert!(state.setup.unwrap().job.is_none() && numbers(&test.windows).is_empty());
}

#[test]
fn the_steps_of_somebody_else() {
    let temp = own();
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    let held = hold(&temp.file(r"setup\logs\35_world_reset.lock", ""));
    assert_eq!(inspector.repair_server(Work::Rebuild).step_failure, Some(StepFailure::plain(FailureKind::Busy)));
    drop(held);
    for file in ["35_world_reset.ps1", "02a_reset_root.ps1", "32_local_db.ps1"] {
        let line = format!("powershell -NoProfile -File \"{}\"", temp.path().join("setup").join(file).display());
        assert_eq!(a_step_runs(std::slice::from_ref(&line), temp.path()), Some(Stranger::Server), "{file}");
        *windows.powershells.lock().unwrap() = Some(vec![line]);
        assert_eq!(inspector.repair_server(Work::Rebuild).step_failure.unwrap().kind, FailureKind::Busy, "{file}");
        *windows.powershells.lock().unwrap() = Some(vec![]);
        assert_eq!(setup(&inspector).closed, None, "{file}");
    }
    // What the database writes in its log now is no trouble of the folder.
    let held = hold(&temp.file(LOCK, ""));
    assert_ne!(inspector.inspect().verdict.world, World::Blocked);
    drop(held);
}

/// The step and the bar speak of the same: the headings are those of the contract, and each of them has its own words.
#[test]
fn the_headings_are_those_of_the_contract() {
    let contract = source(r"..\..\..\docs\adr\ADR-2011-launcher-repair.md");
    let step = source(r"..\..\..\setup\35_world_reset.ps1");
    for (stage, function) in [(Aside, "function Invoke-L2ResetAside"), (Swap, "function Invoke-L2ResetReturn"), (Seal, "function Invoke-L2ResetSeal")] {
        let (_, body) = step.split_once(function).unwrap();
        let body = body.split("\nfunction ").next().unwrap();
        let headings: Vec<&str> = body.match_indices("Log \"`n== ").map(|(at, _)| body[at + 7..].split('"').next().unwrap()).collect();
        let marks: Vec<&str> = phases(stage).iter().flat_map(|phase| phase.marks).copied().collect();
        assert_eq!(marks, headings, "{stage:?}");
        for mark in marks {
            assert!(contract.contains(mark), "{mark}");
        }
    }
    assert!(step.contains("SETUP 35 FINISHED") && step.contains("SETUP 35 FAILED: "));
    for word in ["param([switch]$Reset, [switch]$Return, [switch]$Seal)", r"logs\35_world_reset_pending.txt", r"logs\35_world_reset.lock"] {
        assert!(step.contains(word), "{word}");
    }
    assert!(source(r"..\..\..\setup\32_local_db.ps1").contains("[switch]$NewWorld"));
    let core = source(r"..\..\..\setup\01_setup.ps1");
    assert!(core.contains("[switch]$Fresh") && core.contains("'.l2_replaced'"));
    for window in [DatabaseWindow::Access, DatabaseWindow::Password] {
        assert!(!source(&format!(r"..\..\..\{}", window.file())).is_empty());
    }
}

#[test]
fn as_the_page_sees_it() {
    let temp = plain();
    copy_in(&temp, COPY, &[]);
    world_mark(&temp, "reset", "database");
    let json = serde_json::to_value(look(&temp)).unwrap();
    let keys: Vec<_> = json.as_object().unwrap().keys().map(String::as_str).collect();
    let mut expected = ["access", "reset", "return", "rebuild", "rebuildFresh", "buildFailed", "copy", "copyFolder", "nowHalf", "rebuildLosesCopy", "freshLosesCopy", "pending"];
    expected.sort_unstable();
    assert_eq!(keys.iter().copied().collect::<std::collections::BTreeSet<_>>().into_iter().collect::<Vec<_>>(), expected);
    assert_eq!(json["pending"], "reset");
    assert_eq!(json["copy"], json!({"time": 1_798_452_900_000_u64, "bytes": 1000, "version": "2026.12.20"}));
    assert_eq!((&json["copyFolder"], serde_json::to_value(RepairClosed::CopyHalf).unwrap()), (&json!(COPY), json!("copyHalf")));
    assert_eq!(json["access"], json!({"stages": ["schema"], "seconds": 155, "closed": "halfWorld"}));
    for (text, work) in [("access", Work::Access), ("reset", Work::Reset), ("return", Work::Return), ("rebuild", Work::Rebuild), ("rebuildFresh", Work::RebuildFresh)] {
        assert_eq!(serde_json::from_value::<Work>(json!(text)).unwrap(), work);
    }
    assert!(serde_json::from_value::<DatabaseWindow>(json!(r"setup\x.bat")).is_err());
    for (stage, word) in [(Aside, "aside"), (NewDatabase, "newDatabase"), (Swap, "swap"), (Seal, "seal"), (CoreFresh, "coreFresh")] {
        assert_eq!(serde_json::to_value(stage).unwrap(), word);
        assert_ne!(phases(stage).len(), 0);
    }
    assert_eq!(serde_json::to_value(JobKind::Return).unwrap(), "return");
    assert!(temp.path().join(DATA).parent().unwrap().is_dir());
}
