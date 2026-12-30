use std::fs;

use serde_json::json;

use super::local_db_tests::{make_database, MARK};
use super::project_tests::source;
use super::start_tests::{project, steps, FakeWindows, Scene};
use super::state_tests::{all, installed, MODEL};
use super::video_card_tests::{card, AMD, NVIDIA};
use super::TempDir;
use crate::client_plan::{ARCHIVES, FIXES};
use crate::geodata_source::{Geodata, GEODATA_MARK};
use crate::hidden_step::FailureKind;
use crate::outside::Outside;
use crate::project_git::Folder;
use crate::running::Java;
use crate::setup_phases::{
    disk_bytes, download_bytes, CLIENT_BYTES, CLIENT_PART, CLIENT_UNPACKED_BYTES, CPU_UNPACKED_BYTES, CUDA_UNPACKED_BYTES, GEODATA_BYTES,
    GEODATA_UNPACKED_BYTES, GIT_BYTES, MARIADB_BYTES, SPARE_BYTES, VULKAN_UNPACKED_BYTES,
};
use crate::setup_plan::StageId::{Asleep, Bots, Core, Database, Download, LlmCpu, LlmCuda, LlmVulkan, Replace, Schema};
use crate::setup_plan::{
    self, a_step_runs, install_plan, order, path_fits, phases, rest_after_core, servers, usual_seconds, Channel, Closed, Growing,
    InstallClosed, InstallPlan, JobKind, LlmOffer, NewVersion, Order, Servers, StageId, Stranger, Wish, LLM_STEP_WORD,
    STEP_CLIENT, STEP_GEODATA_GET,
};
use crate::state::Log;
use crate::update_check::REPOSITORY;
use crate::video_card::{choose, Build, Choice, Weak, ENOUGH};

const LOG_02: &str = r"setup\logs\02_database.log";

fn plan(temp: &TempDir) -> InstallPlan {
    plan_for(temp, &strong(NVIDIA))
}

/// On a computer with this video card.
fn plan_for(temp: &TempDir, choice: &Choice) -> InstallPlan {
    install_plan(temp.path(), &all(temp), choice, Log::AtRest)
}

fn strong(vendor: u32) -> Choice {
    choose(Some(&[card("the card", vendor, 8 << 30)]))
}

fn stages(temp: &TempDir) -> Vec<StageId> {
    plan(temp).stages
}

#[test]
fn what_a_folder_lacks() {
    // Just unpacked.
    let temp = TempDir::new();
    let new = InstallPlan {
        stages: vec![Core, Database, Schema, Bots],
        seconds: 514,
        needed: 2_100_000_000,
        geodata: Some(Geodata::None),
        closed: Some(InstallClosed::Path),
        llm: None,
        client: None,
        voice: None,
    };
    assert_eq!(plan(&temp), new);
    // After step 01, then after 32.
    temp.folder(r"tools\jdk-27+35");
    temp.folder(r"tools\apache-ant-1.10.15");
    temp.file(r"L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip", "zip");
    assert_eq!(stages(&temp), [Database, Schema, Bots]);
    make_database(&temp);
    // The program of the server is not where the start files look for it: they are made by step 02.
    assert!(stages(&temp).contains(&Schema) && stages(&temp).contains(&Bots));

    // Everything is in place, on the database of the system.
    let temp = project();
    assert_eq!(plan(&temp), InstallPlan { stages: vec![], seconds: 0, needed: 0, geodata: None, closed: None, llm: None, client: None, voice: None });
    // The core is not fit for the bots: the build comes after it anew.
    let unfit = temp.file(r"setup\logs\09_core_unfit.txt", "");
    assert_eq!(stages(&temp), [Core, Bots]);
    fs::remove_file(unfit).unwrap();
    // Only an old build.
    let new = temp.file(r"src\new.java", "");
    assert_eq!(plan(&temp), InstallPlan { stages: vec![Bots], seconds: 122, needed: 100_000_000, geodata: None, closed: None, llm: None, client: None, voice: None });
    fs::remove_file(new).unwrap();
}

/// Only the installation is hindered, and only by what it has to make.
#[test]
fn what_cannot_be_made_here() {
    let closed = |temp: &TempDir| plan(temp).closed;
    let temp = TempDir::plain();
    steps(&temp);
    assert_eq!((stages(&temp), closed(&temp)), (vec![Core, Database, Schema, Bots], None));
    // A project of before step 32: known at once, not after the core was built.
    fs::remove_file(temp.path().join(r"setup\32_local_db.ps1")).unwrap();
    assert_eq!(closed(&temp), Some(InstallClosed::NoStep));
    // The path is named first: another folder needs other files anyway.
    assert_eq!(closed(&TempDir::new()), Some(InstallClosed::Path));

    // The bots alone are built in any path, and nobody needs step 32 for them.
    let temp = project();
    temp.file(r"src\new.java", "");
    fs::remove_file(temp.path().join(r"setup\32_local_db.ps1")).unwrap();
    assert_eq!((stages(&temp), closed(&temp)), (vec![Bots], None));
    // Nothing is needed - nothing is missed.
    fs::remove_file(temp.path().join(r"src\new.java")).unwrap();
    assert_eq!((stages(&temp), closed(&temp)), (vec![], None));
    fs::remove_file(temp.path().join(r"setup\09_build_bots.ps1")).unwrap();
    assert_eq!((stages(&temp), closed(&temp)), (vec![Bots], Some(InstallClosed::NoStep)));
    let word = |closed| serde_json::to_value(closed).unwrap();
    let all = [InstallClosed::Path, InstallClosed::NoStep, InstallClosed::Unfinished];
    assert_eq!(all.map(word), ["path", "noStep", "unfinished"]);
    // The files of two versions come first: the next update brings the missing step as well.
    temp.file(r"setup\logs\23_update_pending.txt", "");
    assert_eq!((stages(&temp), closed(&temp)), (vec![Bots], Some(InstallClosed::Unfinished)));
}

/// (the mark, the server is unpacked, the log of step 02) -> what the plan has of the database, the bots and the geodata, and whether
/// the rest after the core is for the wizard.
#[test]
fn whose_database_it_is() {
    const READY: &str = r#"{"format":1,"state":"ready"}"#;
    const CREATING: &str = r#"{"format":1,"state":"creating"}"#;
    const DONE: Option<&str> = Some("SETUP 02 FINISHED");
    const FAILED: Option<&str> = Some("SETUP 02 FAILED: no password");
    let (whole, nothing) = (vec![Database, Schema, Bots, StageId::Geodata], vec![]);
    let (rest, of_step_02) = (vec![Bots, StageId::Geodata], vec![Schema, Bots, StageId::Geodata]);
    type Case<'a> = (Option<&'a str>, bool, Option<&'a str>, &'a Vec<StageId>, bool);
    let cases: [Case; 13] = [
        // A new folder.
        (None, false, None, &whole, false),
        (None, false, Some(""), &whole, false),
        (None, false, FAILED, &whole, false),
        // The database of the system: step 02 has worked without a mark.
        (None, true, DONE, &rest, false),
        (None, true, FAILED, &rest, false),
        (None, true, None, &rest, false),
        // The same, and step 01 has set the server aside.
        (None, false, DONE, &nothing, true),
        // The database of the folder.
        (Some(READY), true, DONE, &rest, false),
        (Some(READY), true, FAILED, &of_step_02, false),
        (Some(READY), false, DONE, &of_step_02, false),
        (Some(READY), false, None, &of_step_02, false),
        // Broken off: the port may be another one after step 32.
        (Some(CREATING), true, DONE, &whole, false),
        (Some(CREATING), false, None, &whole, false),
    ];
    for (mark, server, log, expected, for_the_wizard) in cases {
        let temp = TempDir::plain();
        temp.folder(r"tools\jdk-27+35");
        temp.folder(r"tools\apache-ant-1.10.15");
        temp.file(r"L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip", "zip");
        temp.file(r"geodata_src\geo.zip", "");
        if let Some(mark) = mark {
            make_database(&temp);
            temp.file(MARK, mark);
        }
        if server {
            temp.folder(r"server\game\config");
        }
        if let Some(log) = log {
            temp.file(LOG_02, log);
        }
        let case = format!("{mark:?} {server} {log:?}");
        assert_eq!(&stages(&temp), expected, "{case}");
        // The same folder with a core to build, and what is left of the work when it is built.
        let unfit = temp.file(r"setup\logs\09_core_unfit.txt", "");
        let with_core: Vec<StageId> = [Core].into_iter().chain(expected.iter().copied()).collect();
        assert_eq!(stages(&temp), with_core, "{case}");
        fs::remove_file(unfit).unwrap();
        let after = rest_after_core(temp.path(), &all(&temp), Log::AtRest, &[Bots]);
        let expected = if for_the_wizard { Err(FailureKind::WizardDatabase) } else { Ok(expected.clone()) };
        assert_eq!(after, expected, "{case}");
    }
}

/// What was planned is not lost: the bots are built on a new core even when their last build was good.
#[test]
fn the_plan_after_the_core() {
    let temp = project();
    let after = |planned: &[StageId]| rest_after_core(temp.path(), &all(&temp), Log::AtRest, planned).unwrap();
    assert_eq!(after(&[Bots]), [Bots]);
    // Step 01 has set the server aside, and the folder has a database of its own.
    make_database(&temp);
    fs::rename(temp.path().join("server"), temp.folder("backup").join("server_other_core")).unwrap();
    assert_eq!(after(&[Bots]), [Schema, Bots]);
    temp.file(r"geodata_src\geo.zip", "");
    assert_eq!(after(&[Bots]), [Schema, Bots, StageId::Geodata]);
    // The model was asked for: it stays, and stays the last one. Nobody adds it.
    assert_eq!(after(&[Bots, LlmVulkan]), [Schema, Bots, StageId::Geodata, LlmVulkan]);
    fs::remove_file(temp.path().join(MODEL)).unwrap();
    assert_eq!(after(&[Bots]), [Schema, Bots, StageId::Geodata]);
}

/// What the page offers beside the server: by the card, only where the model is not installed and there is a step for it.
#[test]
fn the_offer_of_the_model() {
    let temp = project();
    let offer = |choice: &Choice| plan_for(&temp, choice).llm;
    assert_eq!(offer(&strong(NVIDIA)), None);
    fs::remove_file(temp.path().join(MODEL)).unwrap();
    let expected = LlmOffer {
        card: Some("the card".into()),
        memory: Some(8 << 30),
        build: Build::Cuda,
        weak: None,
        bytes: 3_168_488_623,
        needed: 5_022_776_623,
        seconds: 467,
    };
    assert_eq!(offer(&strong(NVIDIA)), Some(expected.clone()));
    let brief = |choice: Choice| offer(&choice).map(|llm| (llm.build, llm.weak, llm.bytes, llm.seconds)).unwrap();
    assert_eq!(brief(strong(AMD)), (Build::Vulkan, None, 2_534_627_562, 380));
    let small = choose(Some(&[card("small", NVIDIA, ENOUGH - 1)]));
    assert_eq!(brief(small.clone()), (Build::Cpu, Some(Weak::Memory), 2_521_689_955, 378));
    assert_eq!(offer(&small).unwrap().card.as_deref(), Some("small"));
    let nobody = offer(&choose(None)).unwrap();
    assert_eq!((nobody.card, nobody.memory, nobody.weak), (None, None, Some(Weak::Unknown)));
    let json = json!({"card": "the card", "memory": 8_u64 << 30, "build": "cuda", "weak": null, "bytes": 3_168_488_623_u64, "needed": 5_022_776_623_u64,
        "seconds": 467});
    assert_eq!(serde_json::to_value(expected).unwrap(), json);

    // The server lacks nothing by it: neither its stages nor its time have the model.
    let InstallPlan { stages, seconds, closed, .. } = plan(&temp);
    assert_eq!((stages, seconds, closed), (vec![], 0, None));
    // A step older than the launcher does not take the build; and there may be no step at all.
    let step = temp.file(r"setup\08_llm.ps1", "# Step 08: local LLM.\r\n");
    assert_eq!(offer(&strong(NVIDIA)), None);
    fs::remove_file(step).unwrap();
    assert_eq!(offer(&strong(NVIDIA)), None);
}

/// (the wish) -> the steps, the stages; the model is the last one, and nobody but another step closes it alone.
#[test]
fn the_model_in_a_press() {
    let offer = |vendor| plan_with_the_model(vendor).llm;
    let full = InstallPlan { llm: offer(NVIDIA), ..lacks(&[Core, Bots, StageId::Geodata]) };
    let press = |wish, plan: &InstallPlan| order(wish, false, None, false, false, plan, &Folder::Zip).map(pressed);
    let build = |word: &str| vec!["-Build".to_string(), word.to_string()];
    let all = vec![Core, Bots, StageId::Geodata, LlmCuda];
    assert_eq!(press(Wish::Install { llm: true, client: false, voice: false, population: None }, &full), Ok((vec!["01", "09", "06", "08"], build("cuda"), all)));
    let server = (vec!["01", "09", "06"], vec![], vec![Core, Bots, StageId::Geodata]);
    assert_eq!(press(Wish::Install { llm: false, client: false, voice: false, population: None }, &full), Ok(server.clone()));
    // Ticked by a page that has not looked for long: there is nothing to add any more.
    assert_eq!(press(Wish::Install { llm: true, client: false, voice: false, population: None }, &lacks(&[Core, Bots, StageId::Geodata])), Ok(server));
    // The server lacks nothing: that is the press for the model alone.
    let alone = InstallPlan { llm: offer(AMD), ..lacks(&[]) };
    assert_eq!(press(Wish::Install { llm: true, client: false, voice: false, population: None }, &alone), Err(FailureKind::Closed));
    assert_eq!(press(Wish::Llm { client: false, voice: false }, &alone), Ok((vec!["08"], build("vulkan"), vec![LlmVulkan])));
    assert_eq!(press(Wish::Llm { client: false, voice: false }, &lacks(&[Core])), Err(FailureKind::Closed));
    let weak = InstallPlan { llm: Some(LlmOffer::of(&choose(None))), ..lacks(&[]) };
    assert_eq!(press(Wish::Llm { client: false, voice: false }, &weak), Ok((vec!["08"], build("cpu"), vec![LlmCpu])));

    // Beside a world at work it asks nobody to sleep, whatever closes the server; a path a core is not built in does not matter.
    let no_path = InstallPlan { closed: Some(InstallClosed::Path), ..full };
    for closed in [None, Some(Closed::World), Some(Closed::Unknown)] {
        let done = order(Wish::Llm { client: false, voice: false }, false, closed, true, true, &no_path, &Folder::Own).unwrap();
        assert_eq!((done.kind, done.asleep, done.look.is_none(), done.stages()), (JobKind::Llm, false, true, vec![LlmCuda]));
    }
    let busy = order(Wish::Llm { client: false, voice: false }, true, Some(Closed::Busy), false, false, &no_path, &Folder::Zip);
    assert_eq!(busy, Err(FailureKind::Busy));
    let too_old = order(Wish::Llm { client: false, voice: false }, true, Some(Closed::OldLauncher), false, false, &no_path, &Folder::Zip);
    assert_eq!(too_old, Err(FailureKind::Closed), "step 08 may be another one by now");
    // With the server it goes after the sleep of the world, as the server does.
    let asleep = order(Wish::Install { llm: true, client: false, voice: false, population: None }, true, None, true, false, &InstallPlan { closed: None, ..no_path }, &Folder::Zip);
    assert_eq!(asleep.unwrap().stages(), [Asleep, Core, Bots, StageId::Geodata, LlmCuda]);
    assert_eq!(serde_json::to_value([JobKind::Install, JobKind::Update, JobKind::Llm]).unwrap(), json!(["install", "update", "llm"]));
    assert_eq!(serde_json::to_value([JobKind::Client]).unwrap(), json!(["client"]));
}

fn plan_with_the_model(vendor: u32) -> InstallPlan {
    InstallPlan { llm: Some(LlmOffer::of(&strong(vendor))), ..lacks(&[]) }
}

#[test]
fn a_database_of_the_folder() {
    let temp = project();
    make_database(&temp);
    assert_eq!(stages(&temp), []);
    // The schema was not finished.
    temp.file(LOG_02, "SETUP 02 FAILED: no tables");
    assert_eq!(stages(&temp), [Schema]);
    // Step 32 broke off: step 02 comes after it even with the tables in place, the port may be another one.
    temp.file(MARK, r#"{"format":1,"state":"creating"}"#);
    assert_eq!(stages(&temp), [Database, Schema]);
    temp.file(LOG_02, "SETUP 02 FINISHED");
    assert_eq!(stages(&temp), [Database, Schema]);
    // Its program is gone.
    make_database(&temp);
    assert_eq!(stages(&temp), []);
    fs::remove_file(temp.path().join(r"tools\mariadb\bin\mariadbd.exe")).unwrap();
    assert_eq!(stages(&temp), [Database, Schema]);
}

/// The log is closed to us: nothing is done to a database one knows nothing of.
#[test]
fn a_log_that_is_not_read() {
    let temp = project();
    make_database(&temp);
    fs::remove_file(temp.path().join(LOG_02)).unwrap();
    assert_eq!(stages(&temp), [Schema]);
    assert_eq!(install_plan(temp.path(), &all(&temp), &strong(NVIDIA), Log::BeingWritten).stages, []);
}

#[test]
fn geodata() {
    let of = |files: &[&str]| {
        let temp = installed();
        fs::remove_dir_all(temp.path().join(r"server\game\data\geodata")).unwrap();
        for file in files {
            temp.file(&format!(r"geodata_src\{file}"), "");
        }
        let InstallPlan { stages, geodata, .. } = plan(&temp);
        assert_eq!(stages.contains(&StageId::Geodata), geodata == Some(Geodata::Zip), "{files:?}");
        geodata.unwrap()
    };
    assert_eq!(of(&[]), Geodata::None);
    assert_eq!(of(&["readme.txt", "1.l2j"]), Geodata::None);
    assert_eq!(of(&["GeoData.ZIP"]), Geodata::Zip);
    assert_eq!(of(&[r"pack\deep\22_18.L2J"]), Geodata::Zip);
    assert_eq!(of(&[r"pack\22_18.l2d", "a.rar"]), Geodata::L2d);
    assert_eq!(of(&["22_18.l2d", "22_18.l2j"]), Geodata::Zip);
    assert_eq!(of(&["geo.7z"]), Geodata::Packed);
    // Step 06 has unpacked the archive already, and there was nothing for it.
    assert_eq!(of(&["geo.zip", r"geo\22_18.l2d"]), Geodata::L2d);
    // It looks for archives in the folder itself only.
    assert_eq!(of(&[r"deep\geo.zip"]), Geodata::None);
}

#[test]
fn paths() {
    for (path, fits) in [
        (r"D:\L2Offline", true),
        (r"C:\Games\L2_(beta)&more", true),
        (r"D:\My games\L2", false),
        (r"D:\Игры\L2", false),
        (r"C:\program files\L2", false),
        (r"C:\Program_Files\L2", true),
    ] {
        assert_eq!(path_fits(path.as_ref()), fits, "{path}");
    }
}

#[test]
fn what_the_servers_do() {
    for (scene, expected) in [
        (Scene::Nothing, Servers::Down),
        (Scene::ModelsAlone, Servers::Down),
        (Scene::GamePortTaken, Servers::Down),
        (Scene::LoginAlone, Servers::Up),
        (Scene::GameLoads, Servers::Up),
        (Scene::Works, Servers::Up),
        (Scene::Dark, Servers::Unknown),
    ] {
        let windows = FakeWindows::new(scene);
        assert_eq!(servers(&windows.observe()), expected);
    }
    // A java closed to us beside a taken port: it may be the server.
    let windows = FakeWindows::new(Scene::GamePortTaken);
    windows.also_tells(|seen| drop(seen.java.insert(77, Java::Hidden)));
    assert_eq!(servers(&windows.observe()), Servers::Unknown);
}

#[test]
fn when_it_is_closed() {
    let closed = |servers, can_sleep, busy, aside| {
        let known = setup_plan::closed(servers, can_sleep, busy, aside, true);
        // A launcher that is too old changes nothing while a step works, and goes before all else.
        let steps = known.filter(|closed| closed.by_a_step());
        assert_eq!(setup_plan::closed(servers, can_sleep, busy, aside, false), steps.or(Some(Closed::OldLauncher)));
        known
    };
    assert_eq!(closed(Servers::Down, false, false, None), None);
    assert_eq!(closed(Servers::Up, true, false, None), None);
    assert_eq!(closed(Servers::Up, false, false, None), Some(Closed::World));
    assert_eq!(closed(Servers::Unknown, true, false, None), Some(Closed::Unknown));
    // Whatever the servers do: the wait is the same, and one step is named, not two.
    assert_eq!(closed(Servers::Up, false, false, Some(Stranger::Llm)), Some(Closed::LlmElsewhere));
    assert_eq!(closed(Servers::Up, false, false, Some(Stranger::Client)), Some(Closed::ClientElsewhere));
    for aside in [None, Some(Stranger::Llm), Some(Stranger::Client)] {
        assert_eq!(closed(Servers::Up, false, true, aside), Some(Closed::Busy));
    }
}

/// (the numbers of the steps, the arguments, the stages) of a press.
type Pressed = (Vec<&'static str>, Vec<String>, Vec<StageId>);

fn pressed(order: Order) -> Pressed {
    let stages = order.stages();
    (order.runs.iter().map(|run| run.step.number).collect(), order.runs.into_iter().flat_map(|run| run.args).collect(), stages)
}

/// The world sleeps first, and step 23 takes this branch.
fn to_branch(branch: &str) -> Result<Pressed, FailureKind> {
    let stages = vec![StageId::Look, Asleep, Download, Replace, Bots];
    Ok((vec!["23"], vec!["-Branch".to_string(), branch.to_string()], stages))
}

#[test]
fn what_a_press_comes_to() {
    let (zip, nothing) = (Folder::Zip, lacks(&[]));
    let full = lacks(&[Core, Database, Schema, Bots, StageId::Geodata]);
    let done = order(Wish::Install { llm: false, client: false, voice: false, population: None }, false, None, false, true, &full, &zip).unwrap();
    assert_eq!(done.kind, JobKind::Install);
    let (steps, args, stages) = pressed(done);
    assert_eq!((steps, args.len(), stages), (vec!["01", "32", "02", "09", "06"], 0, full.stages.clone()));
    let shut = Err(FailureKind::Closed);
    assert_eq!(order(Wish::Install { llm: false, client: false, voice: false, population: None }, true, None, false, false, &nothing, &zip), shut);

    let git = |branch: &str, channel| Folder::Git { branch: branch.into(), sha: "a".repeat(40), channel };
    let update = |picked: Option<&str>, folder: &Folder| {
        order(Wish::Update(picked.and_then(Channel::of)), true, None, true, false, &nothing, folder).map(pressed)
    };
    // The same branch is looked at before the world falls asleep.
    for (picked, folder, branch) in [(None, &git("dev", true), "dev"), (Channel::of("stage"), &zip, "stage")] {
        for own_database in [true, false] {
            let done = order(Wish::Update(picked), true, None, true, own_database, &nothing, folder).unwrap();
            assert_eq!(done.look, Some(NewVersion { branch: branch.into(), own_database, other_channel: false }));
            assert_eq!((&done.runs[0].args[1][..], done.stages()), (branch, vec![StageId::Look, Asleep, Download, Replace, Bots]));
        }
    }
    let to = to_branch;
    assert_eq!(update(None, &git("dev", true)), to("dev"));
    // Its own channel, whatever is picked.
    assert_eq!(update(Some("main"), &git("stage", true)), to("stage"));
    assert_eq!(update(Some("stage"), &zip), to("stage"));
    assert_eq!(update(None, &zip), shut.clone().map(pressed));
    assert_eq!(update(Some("main"), &git("feature/x", false)), shut.clone().map(pressed));
    assert_eq!(update(Some("main"), &Folder::Own), shut.clone().map(pressed));
    assert_eq!((Channel::of("dev"), Channel::of("main; calc")), (None, None));
    // To another channel - only by its own order, and only from one: an archive has none to go from.
    let switch = |to, folder: &Folder| order(Wish::Switch(to), true, None, true, true, &nothing, folder);
    for (from, to, branch) in [("main", Channel::Stage, "stage"), ("stage", Channel::Main, "main"), ("dev", Channel::Main, "main")] {
        let done = switch(to, &git(from, true)).unwrap();
        assert_eq!((done.kind, &done.look), (JobKind::Update, &Some(NewVersion { branch: branch.into(), own_database: true, other_channel: true })));
        assert_eq!(Ok(pressed(done)), to_branch(branch));
    }
    for folder in [git("main", true), git("feature/x", false), Folder::Zip, Folder::Own] {
        assert_eq!(switch(Channel::Main, &folder), shut, "{folder:?}");
    }

    // The world works, and the player was not asked.
    assert_eq!(order(Wish::Install { llm: false, client: false, voice: false, population: None }, false, None, true, false, &full, &zip), shut);
    let dev = git("dev", true);
    for (reason, kind) in [
        (Closed::World, FailureKind::Closed),
        (Closed::Unknown, FailureKind::Closed),
        (Closed::OldLauncher, FailureKind::Closed),
        (Closed::Busy, FailureKind::Busy),
        (Closed::LlmElsewhere, FailureKind::Busy),
    ] {
        let install = Wish::Install { llm: true, client: false, voice: false, population: None };
        for wish in [install, Wish::Update(None), Wish::Switch(Channel::Main)] {
            assert_eq!(order(wish, true, Some(reason), false, false, &full, &dev).unwrap_err(), kind);
        }
    }
    // What closes the installation does not hinder an update.
    for reason in [InstallClosed::Path, InstallClosed::NoStep] {
        let plan = InstallPlan { closed: Some(reason), ..full.clone() };
        assert_eq!(order(Wish::Install { llm: false, client: false, voice: false, population: None }, true, None, false, false, &plan, &dev), shut);
        assert!(order(Wish::Update(None), true, None, false, false, &plan, &dev).is_ok());
    }
    // A world on its way does: its steps are those of the version it was begun with.
    let half = InstallPlan { closed: Some(InstallClosed::HalfWorld), ..full.clone() };
    assert_eq!(order(Wish::Update(None), true, None, false, false, &half, &dev), shut);
    assert_eq!(order(Wish::Update(Some(Channel::Main)), true, None, false, false, &half, &zip), shut);
    assert_eq!(order(Wish::Switch(Channel::Main), true, None, false, false, &half, &dev), shut);
}

fn lacks(stages: &[StageId]) -> InstallPlan {
    InstallPlan { stages: stages.to_vec(), seconds: 1, needed: 0, geodata: None, closed: None, llm: None, client: None, voice: None }
}

#[test]
fn a_step_of_the_wizard() {
    let root = r"D:\Игры (новые)\L2";
    let who = |lines: &[&str]| a_step_runs(&lines.iter().map(|line| line.to_string()).collect::<Vec<_>>(), root.as_ref());
    let runs = |line: &str| who(&["powershell.exe", line]) == Some(Stranger::Server);
    assert!(runs(r#"powershell -NoProfile -ExecutionPolicy Bypass -File "D:\Игры (новые)\L2\setup\01_setup.ps1""#));
    assert!(runs(r"powershell -File d:\игры (новые)\l2\SETUP\28_git.ps1 -Undo"));
    // The bot AI model touches no server, but a step beside it may.
    let llm = r"powershell -File D:\Игры (новые)\L2\setup\08_llm.ps1 -Build cpu";
    assert_eq!(who(&[llm]), Some(Stranger::Llm));
    assert_eq!(who(&[llm, r"powershell -File D:\Игры (новые)\L2\setup\06_geodata.ps1"]), Some(Stranger::Server));
    let game = r"powershell -File D:\Игры (новые)\L2\setup\37_client_get.ps1 -Own D:\L2";
    assert_eq!((who(&[game]), who(&[game, llm])), (Some(Stranger::Client), Some(Stranger::Client)));
    let voice = r"powershell -File D:\Игры (новые)\L2\setup\25_voice.ps1";
    assert_eq!((who(&[voice]), who(&[voice, llm])), (Some(Stranger::Voice), Some(Stranger::Llm)));
    assert_eq!(who(&[r"powershell -File D:\Игры (новые)\L2\setup\36_geodata_get.ps1"]), Some(Stranger::Server));
    // The wizard itself, the keeper of the database, a step of another folder.
    assert_eq!(who(&[r#"powershell -File "D:\Игры (новые)\L2\setup\00_wizard.ps1""#]), None);
    assert_eq!(who(&[r#"powershell -File "D:\Игры (новые)\L2\setup\32_local_db_run.ps1" -Keep"#]), None);
    assert_eq!(who(&[r"powershell -File D:\L2Test\setup\01_setup.ps1"]), None);
}

/// A step of this copy of the project.
fn setup(file: &str) -> String {
    source(&format!(r"..\..\..\setup\{file}"))
}

/// The bar lives by the words of the steps: whoever changes a word there has to change it here.
#[test]
fn the_words_of_the_steps() {
    let files = [
        (Core, vec!["01_setup.ps1"]),
        (Database, vec!["32_local_db.ps1"]),
        (Schema, vec!["02_database.ps1"]),
        (Bots, vec!["09_build_bots.ps1", "23_update.ps1", "23_update_tree.ps1"]),
        (Download, vec!["23_update.ps1", "23_update_tree.ps1"]),
        (Replace, vec!["23_update.ps1", "23_update_tree.ps1"]),
        (StageId::GeodataGet, vec!["36_geodata_get.ps1"]),
        (StageId::Client, vec!["37_client_get.ps1"]),
        (StageId::Voice, vec!["25_voice.ps1"]),
        (LlmCuda, vec!["08_llm.ps1"]),
        (LlmVulkan, vec!["08_llm.ps1"]),
        (LlmCpu, vec!["08_llm.ps1"]),
        (StageId::CoreFresh, vec!["01_setup.ps1"]),
        (StageId::NewDatabase, vec!["32_local_db.ps1"]),
        (StageId::Aside, vec!["35_world_reset.ps1"]),
        (StageId::Swap, vec!["35_world_reset.ps1"]),
        (StageId::Seal, vec!["35_world_reset.ps1"]),
    ];
    let mut seen = 0;
    for (stage, files) in files {
        let text: String = files.into_iter().map(setup).collect();
        for mark in phases(stage).iter().flat_map(|phase| phase.marks) {
            // Step 01 puts its headings together: Step "JDK 27" -> "===== JDK 27 ===== 12:00:00". Step 08 - the names of its downloads.
            let made = match mark.strip_prefix("===== ") {
                _ if *mark == "Downloading cudart-" => text.contains("\"Downloading $shownName (") && text.contains("Name = 'cudart-"),
                Some(title) => text.contains(r#"function Step($t) { "`n===== $t ====="#) && text.contains(&format!("Step \"{title}")),
                // At the beginning of a line of the screen.
                None => ["\"", "'", "`n"].iter().any(|before| text.contains(&format!("{before}{mark}"))),
            };
            assert!(made, "{stage:?}: {mark}");
            seen += 1;
        }
    }
    assert_eq!(seen, 5 + 2 + 2 + 5 + 2 + 3 + 4 + 5 + 5 + 4 + 4 + 5 + 1 + 5 + 5 + 2 + 3);
}

#[test]
fn the_steps_are_the_ones_we_know() {
    let full = lacks(&[Core, Database, Schema, Bots, StageId::Geodata]);
    let install = order(Wish::Install { llm: false, client: false, voice: false, population: None }, false, None, false, false, &full, &Folder::Zip).unwrap();
    let update = order(Wish::Update(Some(Channel::Main)), false, None, false, false, &full, &Folder::Zip).unwrap();
    for run in install.runs.iter().chain(&update.runs) {
        let step = run.step;
        let text = setup(step.file.strip_prefix(r"setup\").unwrap());
        assert!(text.contains(&format!("SETUP {} FINISHED", step.number)) || step.number == "23", "{}", step.file);
        assert!(text.contains(&format!("SETUP {} FAILED: ", step.number)), "{}", step.file);
        if step.number == "01" {
            // Its .bat writes the screen under this name.
            assert_eq!(step.log, step.screen);
            assert!(setup("01_setup.bat").contains(r"logs\01_setup.log"));
        } else {
            let name = step.log.rsplit('\\').next().unwrap();
            assert!(text.contains(name) && step.log != step.screen, "{name}");
        }
    }
    assert_eq!(update.runs[0].args, ["-Branch", "main"]);
    assert!(setup("23_update.ps1").contains("param([string]$Branch"));
    assert!(setup("23_update.ps1").contains(&format!("[string]$RepoUrl = '{REPOSITORY}'")));
    assert!(setup("23_update.ps1").contains("23_update_pending.txt"));

    let bytes = |file: &str| {
        let text = setup(file);
        let (_, rest) = text.split_once("[long]$ArchiveBytes = ").unwrap();
        rest.split(',').next().unwrap().trim().parse::<u64>().unwrap()
    };
    assert_eq!((bytes("28_git.ps1"), bytes("32_local_db.ps1")), (GIT_BYTES, MARIADB_BYTES));
    for (stage, file) in [(Core, "01_setup.ps1"), (Database, "32_local_db.ps1"), (Download, "28_git.ps1")] {
        for load in phases(stage).iter().filter_map(|phase| phase.load) {
            let text = setup(file) + &setup("28_git.ps1");
            match load.file {
                Growing::File(part) => {
                    let name = part.strip_prefix(r"backup\download\").and_then(|part| part.strip_suffix(".part")).unwrap();
                    let pin = text.split_once(&format!("Name = '{name}'")).unwrap().1.split('}').next().unwrap();
                    let size = pin.split_once("Size = ").map(|(_, rest)| rest.lines().next().unwrap().trim().parse::<u64>().unwrap());
                    assert_eq!(load.total, size, "{name}");
                }
                Growing::Parts(folder) => assert!(text.contains(&format!("'{folder}'")) && text.contains("+ '.part'"), "{folder}"),
                Growing::Named { .. } | Growing::Whole(_) => panic!("not of these steps"),
            }
        }
    }
}

/// Steps 36 and 37: the archives, what comes out of them, where they grow, and the lines of the log the launcher reads.
#[test]
fn the_steps_of_the_archives_are_the_ones_we_know() {
    let number = |text: &str, before: &str| {
        let (_, rest) = text.split_once(before).unwrap();
        rest.trim_start_matches([' ', '=']).split(|c: char| !c.is_ascii_digit()).next().unwrap().parse::<u64>().unwrap()
    };
    let (geodata, client, both) = (setup("36_geodata_get.ps1"), setup("37_client_get.ps1"), setup("36_download_lib.ps1"));
    let sizes = |text: &str| (number(text, "\n  Size "), number(text, "\n$UnpackedBytes "));
    assert_eq!(sizes(&geodata), (GEODATA_BYTES, GEODATA_UNPACKED_BYTES));
    assert_eq!(sizes(&client), (CLIENT_BYTES, CLIENT_UNPACKED_BYTES));
    assert_eq!(number(&both, "\n$ReserveBytes "), SPARE_BYTES);
    assert_eq!((download_bytes(StageId::GeodataGet), download_bytes(StageId::Client)), (GEODATA_BYTES, CLIENT_BYTES));

    assert!(both.contains(r"$DownloadDir   = Join-Path $Root 'backup\download'") && both.contains("$part = $target + '.part'"));
    let name = |text: &str| text.split_once("Name    = '").unwrap().1.split('\'').next().unwrap().to_string();
    let growing = |stage| phases(stage).iter().find_map(|phase| phase.load).unwrap().file;
    assert_eq!((growing(StageId::Client), CLIENT_PART), (Growing::File(CLIENT_PART), format!(r"backup\download\{}.part", name(&client)).as_str()));
    let Growing::Named { folder, start } = growing(StageId::GeodataGet) else {
        panic!("another archive would stop the bar");
    };
    assert!(folder == r"backup\download" && name(&geodata).starts_with(start), "{start}");
    // The mark of the maps that were cut: put down before the first of them, taken away after the last one.
    assert!(geodata.contains(&format!("$MarkFile  = Join-Path $PSScriptRoot '{}'", GEODATA_MARK.strip_prefix(r"setup\").unwrap())));
    let place = |words: &str| geodata.find(words).unwrap();
    assert!(place("Write-SafeText $MarkFile ") < place("foreach ($map in $maps)") && place("foreach ($map in $maps)") < place("[IO.File]::Delete($MarkFile)"));
    assert_eq!(ARCHIVES, [name(&client), format!(r"backup\download\{}", name(&client))]);

    for (number, text, step) in [("36", &geodata, &STEP_GEODATA_GET), ("37", &client, &STEP_CLIENT)] {
        let file = step.log.strip_prefix(r"setup\").unwrap();
        for words in [file.to_string(), file.replace(".log", ".lock"), format!("\"`nSETUP {number} FINISHED\""), format!("\"`nSETUP {number} FAILED: ")] {
            assert!(text.contains(&words), "{words}");
        }
    }
    assert!(client.contains("param([string]$Own, [switch]$Forget)"));
    // "Fix 22: done", and the numbers are those of the list of the fixes.
    for state in ["already", "done", "skipped"] {
        assert!(client.contains(&format!("Log \"Fix $($fix.No): {state}\"")), "{state}");
    }
    for (mark, id) in FIXES {
        let number = mark.strip_prefix("Fix ").and_then(|mark| mark.strip_suffix(": ")).unwrap();
        assert!(client.contains(&format!("@{{ No = '{number}'; Script = ")), "{id:?}");
    }
    assert!(both.contains("throw \"Google Drive did not give the file $($pin.Name)"));
}

/// Step 08: what it is asked for, the bytes it downloads and the files that grow meanwhile.
#[test]
fn the_step_of_the_model_is_the_one_we_know() {
    let text = setup("08_llm.ps1");
    assert!(text.contains(LLM_STEP_WORD) && text.contains("param([string]$Build = 'auto')") && text.contains("@('auto', 'cuda', 'vulkan', 'cpu')"));
    assert!(text.contains(&format!("$MinCardBytes  = {ENOUGH} ")), "the same card is enough");
    // The archives and the model, by their sizes.
    let sizes = |set: &str| -> Vec<u64> {
        let (_, rest) = text.split_once(&format!("\n  {set}")).unwrap();
        let (files, _) = rest.split_once(") }").unwrap();
        files.split("Size = ").skip(1).map(|size| size.split(';').next().unwrap().parse().unwrap()).collect()
    };
    let (_, model) = text.split_once("$ModelSize = ").unwrap();
    let model: u64 = model.lines().next().unwrap().trim().parse().unwrap();
    for (stage, word) in [(LlmCuda, "cuda"), (LlmVulkan, "vulkan"), (LlmCpu, "cpu")] {
        let loads: Vec<_> = phases(stage).iter().filter_map(|phase| phase.load).collect();
        let totals: Vec<u64> = loads.iter().map(|load| load.total.unwrap()).collect();
        assert_eq!(totals, [sizes(word), vec![model]].concat(), "{word}");
        let (last, archives) = loads.split_last().unwrap();
        assert!(archives.iter().all(|load| load.file == Growing::Parts(r"backup\llm")));
        assert_eq!(last.file, Growing::File(r"llm\models\Qwen3-4B-Q4_K_M.gguf.part"));
    }
    for (word, unpacked) in [("cuda  ", CUDA_UNPACKED_BYTES), ("vulkan", VULKAN_UNPACKED_BYTES), ("cpu   ", CPU_UNPACKED_BYTES)] {
        let (_, set) = text.split_once(&format!("\n  {word} = @{{ Title")).unwrap();
        assert!(set.split_once("Unpacked = ").unwrap().1.starts_with(&format!("{unpacked};")), "{word}");
    }
    assert!(text.contains(&format!("$ReserveBytes  = {SPARE_BYTES} ")));
    assert_eq!(disk_bytes(LlmCuda), download_bytes(LlmCuda) + CUDA_UNPACKED_BYTES);
    for words in ["'backup\\llm'", "$target + '.part'", "$ModelFile = 'Qwen3-4B-Q4_K_M.gguf'", "$ModelPath + '.part'", "`nSETUP 08 FINISHED", r"logs\08_llm.log"] {
        assert!(text.contains(words), "{words}");
    }
    assert!(text.contains("`nSETUP 08 FAILED: "));
}

/// The table of the design (26.12): the usual seconds of the stages.
#[test]
fn usual_times() {
    let of = |stage| usual_seconds(&[stage]);
    assert_eq!([Core, Database, Schema, Bots].map(of), [167, 70, 155, 122]);
    assert_eq!([StageId::Geodata, StageId::Look, Asleep, Download, Replace].map(of), [15, 3, 45, 25, 15]);
    assert_eq!([LlmCuda, LlmVulkan, LlmCpu].map(of), [467, 380, 378]);
}

/// What an update looks for in a new version is what this one has.
#[test]
fn the_files_of_the_local_database() {
    for file in ["32_local_db.ps1", "32_local_db_run.ps1"] {
        assert!(!setup(file).is_empty());
    }
    // The start file of the server is made by step 02.
    assert!(setup("02_database.ps1").contains("32_local_db_run.ps1"));
}
