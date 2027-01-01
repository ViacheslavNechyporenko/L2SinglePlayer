// The downloads of ADR-2012 as works of the launcher: the geodata as a stage of the server, and the game beside it, after the bot AI
// model or alone. The steps are stand-ins (setup_job_tests.rs); the files of steps 36 and 37 are put here by the tests that need them.

use std::fs;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};

use super::llm_job_tests::{without_the_model, Scenery};
use super::local_db_tests::make_database;
use super::record_tests::built_project;
use super::setup_job_tests::{failed, finishes, makes, new_folder, numbers, open_gate, setup, states, to_the_end, Stub};
use super::start_tests::{brief, FakeWindows, Scene};
use super::state_tests::{installed, sparse, MODEL};
use super::step_lock_tests::hold;
use super::takeover_tests::{over, Desk};
use super::TempDir;
use crate::client_plan::{self, ClientLock, GAME};
use crate::geodata_source::GEODATA_MARK;
use crate::hidden_step::{FailureKind, StepFailure};
use crate::project::ProjectState;
use crate::setup_job::{Fallen, JobResult};
use crate::setup_phases::{disk_bytes, CLIENT_BYTES, CLIENT_PART, SPARE_BYTES};
use crate::setup_plan::StageId::{Bots, Client, Core, Database, GeodataGet, LlmCuda, Schema};
use crate::setup_plan::{install_plan, rest_after_core, Closed, JobKind, PhaseId, StageId, STEP_CLIENT, STEP_GEODATA_GET};
use crate::setup_progress::StageState::{Done, Failed, Running, Waiting};
use crate::state::{check_all, Condition, Fix, Log, Places};
use crate::verdict::{Action, World};
use crate::video_card::choose;

const NEW_SOURCE: &str = r"src\new.java";
const LOG_02: &str = r"setup\logs\02_database.log";
const LOG_08: &str = r"setup\logs\08_llm.log";
const CLIENT_LOCK: &str = r"setup\logs\37_client_get.lock";
const NO_INTERNET: &str = "SETUP 08 FAILED: no internet";

/// Steps 36 and 37 are in the project.
fn with_the_downloads(temp: &TempDir) {
    temp.file(STEP_GEODATA_GET.file, "");
    temp.file(STEP_CLIENT.file, "");
}

/// Everything is in place but the bot AI model and the game.
fn without_both() -> Scenery {
    let (temp, windows, inspector) = without_the_model();
    with_the_downloads(&temp);
    fs::remove_file(temp.path().join(GAME)).unwrap();
    (temp, windows, inspector)
}

/// The steps end at once, and these of them badly.
fn all_but(windows: &FakeWindows, fail: &'static [&'static str]) {
    windows.goes(move |root, run, screen| {
        let number = run.step.number;
        if fail.contains(&number) {
            let words = format!("x\r\nSETUP {number} FAILED: no internet\r\n");
            fs::write(screen, &words).unwrap();
            fs::write(root.join(run.step.log), words).unwrap();
            return Ok(Box::new(Stub { gate: open_gate(), code: 1 }));
        }
        finishes(root, run, screen);
        makes(root, run);
        if number == "08" {
            sparse(root, MODEL, 2_000_000_001);
        }
        if number == "09" {
            drop(fs::remove_file(root.join(NEW_SOURCE)));
        }
        Ok(Box::new(Stub { gate: open_gate(), code: 0 }))
    });
}

fn client_part(state: &ProjectState) -> (Condition, bool) {
    let client = state.components.iter().find(|one| one.id == "client").unwrap();
    (client.state, client.blocks_launch)
}

fn refused(state: ProjectState) -> Option<FailureKind> {
    state.step_failure.map(|failure| failure.kind)
}

/// Step 36 takes the place of step 06 where the player has brought nothing.
#[test]
fn where_the_geodata_comes_from() {
    let temp = installed();
    fs::remove_dir_all(temp.path().join(r"server\game\data\geodata")).unwrap();
    let plan = || {
        let places = Places { root: temp.path().to_path_buf(), hosts: temp.path().join("hosts") };
        let parts = check_all(&places, &mut Default::default(), Log::AtRest);
        let rest = |planned: &[StageId]| rest_after_core(temp.path(), &parts, Log::AtRest, planned).unwrap();
        let plan = install_plan(temp.path(), &parts, &choose(None), Log::AtRest);
        let geodata = serde_json::to_value(plan.geodata).unwrap();
        (geodata.as_str().unwrap().to_string(), plan.stages, plan.needed, [rest(&[StageId::Geodata]), rest(&[GeodataGet])])
    };
    // A project of before the step: the player is asked for an archive.
    assert_eq!(plan(), ("none".into(), vec![], 0, [vec![StageId::Geodata], vec![GeodataGet]]));
    temp.file(STEP_GEODATA_GET.file, "");
    let download = || ("download".to_string(), vec![GeodataGet], 278_218_177 + 554_682_654, [vec![GeodataGet], vec![GeodataGet]]);
    assert_eq!(plan(), download());
    // Its own archive, brought from a browser: the step finds it, and nothing is downloaded.
    for file in ["geodata_src.rar", "22_18.l2d"] {
        let brought = temp.file(&format!(r"geodata_src\{file}"), "");
        assert_eq!(plan(), download(), "{file}");
        fs::remove_file(brought).unwrap();
    }
    temp.file(r"geodata_src\geo.zip", "");
    assert_eq!(plan(), ("zip".into(), vec![StageId::Geodata], 554_682_654, [vec![StageId::Geodata], vec![StageId::Geodata]]));
}

/// Step 36 was stopped while it put the maps in their place: some are there, and the look of the folder alone calls them a small set.
#[test]
fn the_maps_that_were_cut_are_put_again() {
    let (temp, _windows, inspector) = without_both();
    fs::remove_dir_all(temp.path().join(r"server\game\data\geodata")).unwrap();
    temp.file(r"server\game\data\geodata\20_20.l2j", "");
    let of_the_maps = || {
        let state = inspector.inspect();
        let part = state.components.into_iter().find(|one| one.id == "geodata").unwrap();
        assert!(part.state == Condition::Ok || part.fix == Fix::Setup, "the wizard knows nothing of it");
        (part.state, part.messages[0].key, part.remark, state.setup.unwrap().install.stages)
    };
    // A set of the player: how many maps are in it is his own business.
    assert_eq!(of_the_maps(), (Condition::Ok, "geodata.few", None, vec![]));
    let mark = temp.file(GEODATA_MARK, "");
    assert_eq!(of_the_maps(), (Condition::Missing, "geodata.cut", Some("geodataCut"), vec![GeodataGet]));
    assert_eq!(inspector.inspect().components.iter().find(|one| one.id == "geodata").unwrap().messages[0].args["count"], 1);
    // An archive of the player does not take the mark away.
    temp.file(r"geodata_src\geo.zip", "");
    assert_eq!(of_the_maps().3, [GeodataGet]);
    let places = Places { root: temp.path().to_path_buf(), hosts: temp.path().join("hosts") };
    let parts = check_all(&places, &mut Default::default(), Log::AtRest);
    assert_eq!(rest_after_core(temp.path(), &parts, Log::AtRest, &[Core, StageId::Geodata]).unwrap(), [GeodataGet]);
    // The end of the step: its mark is gone.
    fs::remove_file(&mark).unwrap();
    assert_eq!(of_the_maps(), (Condition::Ok, "geodata.few", None, vec![]));
    // An older version of the project has nothing to finish them with.
    temp.file(GEODATA_MARK, "");
    fs::remove_file(temp.path().join(STEP_GEODATA_GET.file)).unwrap();
    assert_eq!(of_the_maps(), (Condition::Ok, "geodata.few", None, vec![]));
}

/// A new folder with all of it: the server first, then the two beside it.
#[test]
fn a_whole_installation_with_the_downloads() {
    let (temp, windows, inspector) = new_folder();
    with_the_downloads(&temp);
    all_but(&windows, &[]);
    let install = setup(&inspector).install;
    let server = [Core, Database, Schema, Bots, GeodataGet];
    assert_eq!((install.stages.as_slice(), install.closed), (&server[..], None));
    // Core, the database, its tables, the bots; and the archive with what comes out of it.
    assert_eq!(install.needed, 2_100_000_000 + 278_218_177 + 554_682_654);
    inspector.install_server(false, true, true, false, None);
    let end = to_the_end(&inspector);
    assert_eq!((end.kind, &end.result, &end.also), (JobKind::Install, &JobResult::Done { changed: true }, &vec![]));
    let all = server.into_iter().chain([LlmCuda, Client]);
    assert_eq!(states(&end), all.map(|stage| (stage, Done)).collect::<Vec<_>>());
    assert_eq!(numbers(&windows), ["01", "32", "02", "09", "36", "08", "37"]);
    assert!(windows.runs.lock().unwrap().last().unwrap().args.is_empty());
    // The server lacks nothing of it any more, and the game is not offered.
    let install = setup(&inspector).install;
    assert!(!install.stages.contains(&GeodataGet) && install.client.is_none(), "{install:?}");
}

/// Nobody asked for it: it stays an offer.
#[test]
fn the_game_was_not_asked_for() {
    let (temp, windows, inspector) = without_both();
    fs::remove_file(temp.path().join("hosts")).unwrap();
    temp.file(NEW_SOURCE, "");
    all_but(&windows, &[]);
    inspector.install_server(false, true, false, false, None);
    assert_eq!(states(&to_the_end(&inspector)), [(Bots, Done), (LlmCuda, Done)]);
    assert!(setup(&inspector).install.client.is_some());
    assert!(windows.raised.lock().unwrap().is_empty(), "nobody is asked for the rights either");
}

/// The world is open beside the download; what belongs to the game itself is closed.
#[test]
fn the_world_goes_on_beside_the_game() {
    let (temp, windows, inspector) = without_both();
    let gate = Arc::new(AtomicBool::new(false));
    let keeps = gate.clone();
    windows.goes(move |root, run, screen| {
        fs::write(screen, "37_client_get\r\n== 1. Checks ==\r\n").unwrap();
        fs::write(root.join(run.step.log), "Fix 22: done\r\nSETUP 37 FINISHED\r\n").unwrap();
        Ok(Box::new(Stub { gate: keeps.clone(), code: 0 }))
    });
    windows.now(Scene::Works);
    let state = inspector.install_client(false);
    assert_eq!((brief(&state), state.step_failure.clone()), ((World::Running, None), None));
    let job = state.setup.as_ref().unwrap().job.clone().unwrap();
    assert_eq!((job.kind, job.background, job.stages.len()), (JobKind::Client, true, 1));
    assert_eq!(client_part(&state), (Condition::Installing, false));
    assert_eq!(state.client.as_ref().unwrap().locked, Some(ClientLock::Loading));
    // The files come one by one: there may be a game for a moment, and it is not one to be played yet.
    temp.file(GAME, "");
    let state = inspector.play().unwrap();
    assert_eq!((windows.starts(), brief(&state)), ((0, 0), (World::Running, None)));
    assert_eq!((client_part(&state).0, state.client.as_ref().unwrap().fixes.len()), (Condition::Installing, 0));
    // The switch of the bot AI model and the memory of the server are of other works.
    assert_ne!(state.llm.as_ref().unwrap().locked, Some(crate::llm_switch::Lock::Updating));
    assert_ne!(state.server_memory.as_ref().unwrap().locked, Some(crate::server_memory::Lock::Updating));
    assert!(inspector.world_lives(), "the window asks before it closes");
    assert_eq!(refused(inspector.install_llm(false, false)), Some(FailureKind::Busy));
    assert_eq!(refused(inspector.forget_client()), Some(FailureKind::Closed));
    assert_eq!(refused(inspector.use_own_client().unwrap()), Some(FailureKind::Closed));
    assert_eq!(refused(inspector.install_client(false)), None, "the second press");

    gate.store(true, Ordering::SeqCst);
    let end = to_the_end(&inspector);
    assert_eq!((end.kind, &end.result), (JobKind::Client, &JobResult::Done { changed: false }));
    let state = inspector.inspect();
    assert_eq!((brief(&state), client_part(&state).0), ((World::Running, Some(Action::Play)), Condition::Ok));
    assert_eq!((state.client.as_ref().unwrap().fixes.len(), state.setup.unwrap().install.client), (1, None));
    // There is nothing to download any more.
    assert_eq!(refused(inspector.install_client(false)), Some(FailureKind::Closed));
    assert_eq!(numbers(&windows), ["37"]);
}

/// One of the two does not wait for the good end of the other, and nobody says that all went well.
#[test]
fn a_failure_of_one_of_the_two() {
    let of_client = StepFailure { kind: FailureKind::Failed, details: Some("SETUP 37 FAILED: no internet".into()) };
    let llm = || failed(LlmCuda, FailureKind::Failed, Some(NO_INTERNET));
    let client = failed(Client, FailureKind::Failed, Some("SETUP 37 FAILED: no internet"));
    for (server, fail, result, also, ends) in [
        (true, &["08"][..], llm(), vec![], [Failed, Done]),
        (false, &["08"][..], llm(), vec![], [Failed, Done]),
        (true, &["37"][..], client, vec![], [Done, Failed]),
        (true, &["08", "37"][..], llm(), vec![Fallen { stage: Client, failure: of_client }], [Failed, Failed]),
    ] {
        let (temp, windows, inspector) = without_both();
        all_but(&windows, fail);
        if server {
            temp.file(NEW_SOURCE, "");
            inspector.install_server(false, true, true, false, None);
        } else {
            inspector.install_llm(true, false);
        }
        let end = to_the_end(&inspector);
        assert_eq!((&end.result, &end.also), (&result, &also), "{fail:?}");
        let expected: Vec<_> = server.then_some((Bots, Done)).into_iter().chain([(LlmCuda, ends[0]), (Client, ends[1])]).collect();
        assert_eq!(states(&end), expected);
        let install = setup(&inspector).install;
        assert_eq!((install.llm.is_some(), install.client.is_some()), (fail.contains(&"08"), fail.contains(&"37")));
        assert_eq!(brief(&inspector.inspect()).1, Some(Action::Wake), "the server is ready all the same");
    }
}

/// The model did not come out and the game goes on: the page is told of the state of both meanwhile.
#[test]
fn the_failed_one_is_seen_at_once() {
    let (temp, windows, first) = without_both();
    let mut desk = Desk::new(temp, windows, "08", "== 1. Video card ==\r\n");
    first.install_llm(true, false);
    desk.waits_for("08");
    desk.says(LOG_08, "SETUP 08 FAILED: no internet\r\n");
    desk.ends_and_goes_to(1, "37", "== 1. Checks ==\r\n== 2. Download ==\r\n");
    desk.waits_for("37");
    let job = setup(&first).job.unwrap();
    assert_eq!(job.stages.iter().map(|stage| (stage.id, stage.state)).collect::<Vec<_>>(), [(LlmCuda, Failed), (Client, Running)]);
    // The bar of the page is that of the game alone.
    assert!(job.background && job.aside_percent.unwrap() < 5.0, "{job:?}");
    // The one that has failed is over: its switch is open again.
    assert_ne!(first.inspect().llm.unwrap().locked, Some(crate::llm_switch::Lock::Updating));

    // Closed and opened again: the next launcher knows of the failure, and why, and tells of it in the end.
    desk.close(&first, Duration::ZERO);
    let second = desk.open("");
    let view = setup(&second);
    assert_eq!(view.closed, Some(Closed::Busy));
    let job = view.job.unwrap();
    assert_eq!((job.kind, job.now.phase, job.background), (JobKind::Llm, PhaseId::ClientDownload, true));
    assert_eq!(client_part(&second.inspect()).0, Condition::Installing);
    desk.ends();
    let end = to_the_end(&second);
    assert_eq!((end.result, end.also), (failed(LlmCuda, FailureKind::Failed, Some(NO_INTERNET)), vec![]));
    assert_eq!(numbers(&desk.windows), ["08", "37"]);
}

/// The same when the step has ended before the next launcher was opened, and when the log of the first one is not of this work any more.
#[test]
fn both_ended_without_us() {
    for (log_is_later, code) in [(false, 0), (true, 0), (false, 1)] {
        let (temp, windows, first) = without_both();
        let mut desk = Desk::new(temp, windows, "08", "x\r\n");
        first.install_llm(true, false);
        desk.waits_for("08");
        desk.says(LOG_08, "SETUP 08 FAILED: no internet\r\n");
        desk.ends_and_goes_to(1, "37", "== 1. Checks ==\r\n");
        desk.waits_for("37");
        desk.close(&first, Duration::ZERO);
        if code == 0 {
            desk.ends();
        } else {
            desk.says(STEP_CLIENT.log, "SETUP 37 FAILED: no internet\r\n");
            desk.end_with(code);
        }
        if log_is_later {
            // The wizard has run step 08 since.
            std::thread::sleep(Duration::from_millis(20));
            desk.says(LOG_08, "SETUP 08 FAILED: something else\r\n");
        }
        let (_, end) = over(&mut desk);
        let details = if log_is_later { None } else { Some(NO_INTERNET) };
        assert_eq!(end.result, failed(LlmCuda, FailureKind::Failed, details));
        assert_eq!(end.also.first().map(|fallen| fallen.stage), (code != 0).then_some(Client));
    }
}

/// The step before the game ended well, and nobody was there to begin the next one.
#[test]
fn the_game_waits_for_a_press() {
    let (temp, windows, first) = without_both();
    let mut desk = Desk::new(temp, windows, "08", "x\r\n");
    first.install_llm(true, false);
    desk.waits_for("08");
    desk.close(&first, Duration::ZERO);
    sparse(desk.temp.path(), MODEL, 2_000_000_001);
    desk.ends();
    let (second, end) = over(&mut desk);
    assert_eq!((end.result, end.stages[1].state), (JobResult::Broken { stage: Client }, Waiting));
    let install = setup(&second).install;
    assert!(install.llm.is_none() && install.client.is_some());
    assert_eq!(second.install_client(false).step_failure, None);
    let end = to_the_end(&second);
    assert_eq!((end.kind, end.result), (JobKind::Client, JobResult::Done { changed: false }));
    assert_eq!(numbers(&desk.windows), ["08", "37"]);
}

/// The wizard has brought the game meanwhile: there is nothing left to tell of.
#[test]
fn what_broke_off_was_done_since() {
    let (temp, windows, first) = without_both();
    let mut desk = Desk::new(temp, windows, "37", "== 2. Download ==\r\n");
    first.install_client(false);
    desk.waits_for("37");
    desk.close(&first, Duration::from_secs(60));
    desk.end_with(1);
    let (second, end) = over(&mut desk);
    assert_eq!(end.result, JobResult::Broken { stage: Client });
    desk.temp.file(GAME, "");
    assert_eq!(setup(&second).last, None);
    assert!(!desk.record().exists());
}

/// Step 37 from a window of the wizard: the world is open, only what is about the game is closed.
#[test]
fn step_37_of_somebody_else() {
    let (temp, windows, inspector) = without_both();
    let step = hold(&temp.file(CLIENT_LOCK, ""));
    let state = inspector.inspect();
    let view = state.setup.as_ref().unwrap();
    assert_eq!((view.job.is_none(), view.closed), (true, Some(Closed::ClientElsewhere)));
    assert_eq!(serde_json::to_value(view.closed).unwrap(), "clientElsewhere");
    assert_eq!((brief(&state), client_part(&state).0), ((World::Playable, Some(Action::Wake)), Condition::Installing));
    assert_eq!((state.client.as_ref().unwrap().locked, inspector.world_lives()), (Some(ClientLock::Loading), false));
    // The model is not touched by it.
    assert_ne!(state.llm.unwrap().locked, Some(crate::llm_switch::Lock::LlmElsewhere));
    let nothing = |state: ProjectState| {
        assert_eq!((state.step_failure, state.setup.unwrap().job), (Some(StepFailure::plain(FailureKind::Busy)), None));
    };
    nothing(inspector.install_client(false));
    nothing(inspector.install_llm(true, false));
    nothing(inspector.install_server(true, true, true, false, None));
    assert!(numbers(&windows).is_empty());
    drop(step);
    // Without the lock, by its command line.
    let line = format!("powershell -NoProfile -File \"{}\"", temp.path().join(STEP_CLIENT.file).display());
    *windows.powershells.lock().unwrap() = Some(vec![line]);
    nothing(inspector.install_client(false));
    *windows.powershells.lock().unwrap() = Some(vec![]);
    fs::remove_file(temp.path().join(STEP_CLIENT.file)).unwrap();
    assert_eq!(refused(inspector.install_client(false)), Some(FailureKind::Closed), "an older project");
}

/// The bar of the download by the file that grows, and what is here already does not count for the room it takes.
#[test]
fn the_page_sees_the_download_of_the_game() {
    let (temp, windows, inspector) = without_both();
    let offer = || client_plan::offer(temp.path()).unwrap();
    let whole = disk_bytes(Client) + SPARE_BYTES;
    assert_eq!((offer().bytes, offer().disk, offer().needed, whole), (3_949_922_537, 6_584_551_188, whole, 11_058_761_725));
    assert_eq!(offer().seconds, 667);
    sparse(temp.path(), CLIENT_PART, 1_000_000_000);
    assert_eq!(offer().needed, whole - 1_000_000_000);
    // Longer than the whole: the step throws it away.
    sparse(temp.path(), CLIENT_PART, CLIENT_BYTES + 1);
    assert_eq!(offer().needed, whole);
    for archive in client_plan::ARCHIVES {
        sparse(temp.path(), archive, CLIENT_BYTES);
        assert_eq!(offer().needed, whole - CLIENT_BYTES, "{archive}");
        // Not this one: it is not used.
        sparse(temp.path(), archive, CLIENT_BYTES - 1);
        assert_eq!(offer().needed, whole, "{archive}");
    }

    sparse(temp.path(), CLIENT_PART, 1_000_000_000);
    let gate = Arc::new(AtomicBool::new(false));
    let keeps = gate.clone();
    windows.goes(move |_, _, screen| {
        fs::write(screen, "== 1. Checks ==\r\n== 2. Download ==\r\n").unwrap();
        Ok(Box::new(Stub { gate: keeps.clone(), code: 1 }))
    });
    inspector.install_client(false);
    let started = Instant::now();
    let job = loop {
        let job = setup(&inspector).job.unwrap();
        if job.now.bytes == Some(1_000_000_000) {
            break job;
        }
        assert!(started.elapsed() < Duration::from_secs(30), "{job:?}");
        std::thread::sleep(Duration::from_millis(3));
    };
    assert_eq!((job.now.phase, job.now.total), (PhaseId::ClientDownload, Some(CLIENT_BYTES)));
    // A quarter of 490 of the usual 667 seconds; the stage is the whole work.
    let percent = job.aside_percent.unwrap();
    assert!((18.0..20.0).contains(&percent) && (percent - job.percent).abs() < 0.001, "{job:?}");
    gate.store(true, Ordering::SeqCst);
    to_the_end(&inspector);
}

/// Whatever the free space is, it is only told: the page takes the tick away, and the step refuses itself.
#[test]
fn the_room_on_the_disk() {
    let (_temp, windows, inspector) = without_both();
    for free in [None, Some(5)] {
        *windows.free.lock().unwrap() = free;
        assert_eq!(inspector.inspect().client.unwrap().free, free);
    }
}

/// Step 32 has ended without a launcher, step 02 was not begun, and its log says "FINISHED" of an installation of long ago.
#[test]
fn an_old_log_makes_no_tables() {
    let (temp, windows, first) = new_folder();
    // The program of the database is gone, and with it goes all the rest of it but the log.
    make_database(&temp);
    fs::remove_file(temp.path().join(r"tools\mariadb\bin\mariadbd.exe")).unwrap();
    temp.folder(r"server\game\config");
    temp.folder(r"server\game\data\aibots\kb");
    let mut desk = Desk::new(temp, windows, "32", "Port: 3316\r\n");
    desk.says(LOG_02, "SETUP 02 FINISHED\r\n");
    std::thread::sleep(Duration::from_millis(20));
    first.install_server(false, false, false, false, None);
    desk.waits_for("32");
    desk.close(&first, Duration::ZERO);
    desk.ends();
    let (second, end) = over(&mut desk);
    assert_eq!(end.result, JobResult::Broken { stage: Schema });
    let state = second.inspect();
    let install = &state.setup.as_ref().unwrap().install;
    assert_eq!(install.stages, [Schema, Bots]);
    assert_eq!((install.seconds, install.needed), (155 + 122, 300_000_000));
    let database = state.components.iter().find(|one| one.id == "database").unwrap();
    assert!(database.state == Condition::Missing && database.blocks_launch);
    assert_eq!(brief(&state), (World::Blocked, Some(Action::Install)), "it does not wake with an empty database");

    // Step 02 of the wizard, of this very moment: now there is only the build left.
    std::thread::sleep(Duration::from_millis(20));
    desk.says(LOG_02, "SETUP 02 FINISHED\r\n");
    assert_eq!(setup(&second).install.stages, [Bots]);
    // And the build: nothing is left to tell of.
    desk.says(r"setup\logs\09_build_bots.log", "SETUP 09 FINISHED\r\n");
    built_project(&desk.temp);
    assert_eq!(setup(&second).last, None);
}

/// A bots' build of long ago is no build of this work either.
#[test]
fn an_old_log_builds_no_bots() {
    let (temp, windows, first) = new_folder();
    make_database(&temp);
    temp.file(LOG_02, "SETUP 02 FINISHED\r\n");
    temp.folder(r"server\game\config");
    temp.folder(r"server\game\data\aibots\kb");
    temp.file(r"setup\logs\09_build_bots.log", "SETUP 09 FINISHED\r\n");
    built_project(&temp);
    let plain = setup(&first).install;
    assert_eq!(plain.stages, [Core, Bots], "{plain:?}");
    std::thread::sleep(Duration::from_millis(20));
    let mut desk = Desk::new(temp, windows, "01", "x\r\n");
    first.install_server(false, false, false, false, None);
    desk.waits_for("01");
    desk.close(&first, Duration::ZERO);
    desk.ends();
    let (second, end) = over(&mut desk);
    assert_eq!((end.result, setup(&second).install.stages), (JobResult::Broken { stage: Bots }, vec![Bots]));
}

/// Whose folder it is stands nowhere in the file the launcher keeps for the next one.
#[test]
fn no_path_in_the_record() {
    let (temp, windows, first) = without_both();
    let desk = Desk::new(temp, windows, "37", "x\r\n");
    first.install_client(false);
    desk.waits_for("37");
    let text = fs::read_to_string(desk.record()).unwrap();
    let folder = desk.temp.path().file_name().unwrap().to_string_lossy().into_owned();
    assert!(text.contains("\"client\"") && !text.contains(&folder) && !text.contains('\\'), "{text}");
}
