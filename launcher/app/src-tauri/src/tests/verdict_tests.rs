use std::fs;
use std::time::Instant;

use super::state_tests::{all, installed};
use super::TempDir;
use crate::local_db::LocalDatabase;
use crate::running::Activity::{self, Occupied, Running as Up, Starting, Stopped, Stopping, Unknown};
use crate::running::{DatabaseService, ModelService, PortService, Running};
use crate::setup_plan::JobKind;
use crate::sleep_view::Power;
use crate::state::Component;
use crate::verdict::{judge, Action, Facts, Tone, Verdict, World};
use crate::wake::Wake;

const WAKE: Option<Action> = Some(Action::Wake);
const PLAY: Option<Action> = Some(Action::Play);

fn port(activity: Activity, port: u16) -> PortService {
    PortService { activity, port, occupied_by: (activity == Occupied).then(|| "other.exe".to_string()) }
}

pub fn runs(game: Activity, login: Activity, database: Activity) -> Running {
    let model = |number: u16| ModelService { service: port(Stopped, number), installed: true, switched_off: false };
    Running {
        game_server: port(game, 7777),
        login_server: port(login, 2106),
        chat_model: model(8080),
        memory_model: model(8081),
        database: DatabaseService { activity: database, processes: Vec::new(), ports: None, local: None },
    }
}

/// A complete folder without a database of its own.
fn facts<'a>(components: &'a [Component], running: &'a Running, wake: Wake) -> Facts<'a> {
    Facts {
        root_found: true,
        components,
        running,
        wake,
        power: None,
        job: None,
        can_install: false,
        updating: false,
        half_world: false,
        database_busy: false,
        database_lost: false,
        missing_files: Vec::new(),
    }
}

fn with_wake(components: &[Component], running: &Running, wake: Wake) -> Verdict {
    judge(facts(components, running, wake))
}

fn verdict(temp: &TempDir, game: Activity, login: Activity, database: Activity) -> Verdict {
    with_wake(&all(temp), &runs(game, login, database), Wake::Idle)
}

/// Nothing runs but the database: what the installation alone says.
fn idle(temp: &TempDir) -> Verdict {
    verdict(temp, Stopped, Stopped, Up)
}

#[test]
fn ready_to_start() {
    let temp = installed();
    let seen = idle(&temp);
    assert_eq!((seen.world, seen.tone, seen.ready, seen.action), (World::Ready, Tone::Quiet, true, WAKE));
    assert!(seen.client_ready);
    assert_eq!((seen.parts_ready, seen.parts_total), (3, 3));
    // The voice is missing here, and it is no remark.
    assert!(seen.remarks.is_empty() && seen.blocking.is_empty());
}

/// The database of the game folder itself: it starts with the world, so its sleep closes nothing.
#[test]
fn a_database_of_the_folder() {
    use World::{DatabaseBusy, DatabaseLost, DatabaseOccupied, Ready};
    let (complete, empty) = (all(&installed()), all(&TempDir::new()));
    let own = |game: Activity, login: Activity, database: Activity| {
        let mut running = runs(game, login, database);
        running.database.local = Some(LocalDatabase { port: Some(3316), occupied_by: None, ready: true, stuck: false });
        running
    };
    let judged = |running: &Running, busy: bool, lost: bool| {
        let seen = judge(Facts { database_busy: busy, database_lost: lost, ..facts(&complete, running, Wake::Idle) });
        (seen.world, seen.tone, seen.action)
    };
    for database in [Up, Starting, Stopped, Unknown] {
        let asleep = own(Stopped, Stopped, database);
        assert_eq!(judged(&asleep, false, false), (Ready, Tone::Quiet, WAKE), "{database:?}");
        assert_eq!(judged(&asleep, true, false), (DatabaseBusy, Tone::Quiet, None), "{database:?}");
        assert_eq!(judged(&own(Up, Up, database), false, false), (World::Running, Tone::Ok, PLAY), "{database:?}");
        assert_eq!(judged(&own(Up, Up, database), true, false), (World::Running, Tone::Ok, PLAY), "{database:?}");
    }
    // Whatever the login server does, the progress is not saved.
    for login in [Up, Starting, Stopped, Occupied, Unknown] {
        assert_eq!(judged(&own(Up, login, Stopped), false, true), (DatabaseLost, Tone::Error, None), "{login:?}");
    }
    // Its port is taken: the start file would refuse. It is judged where the database is, after all that comes before it.
    let taken = own(Stopped, Stopped, Occupied);
    assert_eq!(judged(&taken, false, false), (DatabaseOccupied, Tone::Attention, None));
    assert_eq!(judged(&taken, true, false), (DatabaseBusy, Tone::Quiet, None));
    assert_eq!(judged(&own(Up, Up, Occupied), false, false), (World::Running, Tone::Ok, PLAY));
    assert_eq!(with_wake(&empty, &taken, Wake::Idle).world, World::Blocked);
    let no_files = judge(Facts { missing_files: vec!["run/game"], ..facts(&complete, &taken, Wake::Idle) });
    assert_eq!(no_files.world, World::NoStartFile);
    let asleep = own(Stopped, Stopped, Stopped);
    let busy = |components, wake, updating| {
        judge(Facts { database_busy: true, updating, ..facts(components, &asleep, wake) }).world
    };
    // Its start is a part of the start of the world, and the update of the project tells more.
    assert_eq!(busy(&complete, Wake::Asked(Instant::now()), false), World::Starting);
    assert_eq!(busy(&complete, Wake::Idle, true), World::Updating);
    assert_eq!(busy(&empty, Wake::Idle, false), DatabaseBusy);
    // Something worth repairing is still named.
    let temp = installed();
    temp.file(r"src\new.java", "");
    assert_eq!(with_wake(&all(&temp), &asleep, Wake::Idle).world, World::Playable);
}

/// Every pair of the two servers with every memory of the start, with a step of the setup and without, on a complete and on an
/// empty project.
#[test]
fn the_whole_table() {
    use World::{
        GameStopped as Alone, LoginStopped as NoLogin, Occupied as Busy, Running as Works, Starting as Wakes, Stopping as Sleeps,
        Unknown as Dark,
    };
    let games = [Up, Starting, Stopping, Stopped, Occupied, Unknown];
    let logins = [Up, Starting, Stopped, Occupied, Unknown];
    // A row - the game server, a column - the login server, in the order of `games` and `logins`. None - the project decides.
    let table = [
        [Some(Works), Some(Wakes), Some(NoLogin), Some(NoLogin), Some(Works)],
        [Some(Wakes), Some(Wakes), Some(Wakes), Some(Wakes), Some(Wakes)],
        [Some(Sleeps), Some(Sleeps), Some(Sleeps), Some(Sleeps), Some(Sleeps)],
        [Some(Alone), Some(Alone), None, Some(Busy), Some(Dark)],
        [Some(Busy), Some(Busy), Some(Busy), Some(Busy), Some(Busy)],
        [Some(Dark), Some(Dark), Some(Dark), Some(Busy), Some(Dark)],
    ];
    let wakes = [Wake::Idle, Wake::Asked(Instant::now()), Wake::Loading, Wake::Failed, Wake::Works(1), Wake::Stopping(1)];
    let (complete, empty) = (all(&installed()), all(&TempDir::new()));
    let judged = |components: &[Component], running: &Running, wake: Wake, updating: bool| {
        judge(Facts { updating, ..facts(components, running, wake) })
    };
    let mut seen = 0;
    for (game, row) in games.into_iter().zip(table) {
        for (login, of_servers) in logins.into_iter().zip(row) {
            for (wake, updating) in wakes.into_iter().flat_map(|wake| [(wake, false), (wake, true)]) {
                for database in [Up, Stopped, Unknown] {
                    let case = format!("{game:?} {login:?} {wake:?} {updating} {database:?}");
                    let servers = if wake.under_way() && game != Up && game != Stopping { Some(Wakes) } else { of_servers };
                    let world = servers.or(updating.then_some(World::Updating));
                    let running = runs(game, login, database);

                    let on_empty = judged(&empty, &running, wake, updating);
                    assert_eq!(on_empty.world, world.unwrap_or(World::Blocked), "{case}");
                    assert_eq!(on_empty.action, None, "{case}");

                    let on_complete = judged(&complete, &running, wake, updating);
                    let idle = match database {
                        Up => World::Ready,
                        Stopped => World::DatabaseStopped,
                        _ => World::DatabaseUnknown,
                    };
                    assert_eq!(on_complete.world, world.unwrap_or(idle), "{case}");
                    assert_eq!(on_complete.wake_failed, wake == Wake::Failed, "{case}");
                    // A second server spoils the world: only when both are surely down, none is on its way and the files stand still.
                    let free = game == Stopped && login == Stopped && !wake.under_way() && !updating;
                    assert_eq!(on_complete.action == WAKE, free && database == Up, "{case}");
                    assert_eq!(on_complete.action == PLAY, game == Up && (login == Up || login == Unknown), "{case}");
                    seen += 1;
                }
            }
        }
    }
    assert_eq!(seen, 6 * 5 * 6 * 2 * 3);
}

#[test]
fn tones() {
    let temp = installed();
    for (game, login, tone) in [
        (Up, Up, Tone::Ok),
        (Stopped, Stopped, Tone::Quiet),
        (Starting, Up, Tone::Quiet),
        (Stopping, Up, Tone::Quiet),
        (Up, Stopped, Tone::Attention),
        (Stopped, Up, Tone::Attention),
        (Occupied, Stopped, Tone::Attention),
        (Unknown, Stopped, Tone::Attention),
    ] {
        assert_eq!(verdict(&temp, game, login, Up).tone, tone, "{game:?} {login:?}");
    }
}

#[test]
fn no_start_files() {
    let temp = installed();
    let missing_files = vec!["run/game"];
    let judged = |temp: &TempDir, game: Activity, database: Activity| {
        let (components, running) = (all(temp), runs(game, Stopped, database));
        let missing_files = missing_files.clone();
        judge(Facts { missing_files, ..facts(&components, &running, Wake::Idle) })
    };
    let seen = judged(&temp, Stopped, Up);
    assert_eq!((seen.world, seen.action, &seen.missing_files), (World::NoStartFile, None, &missing_files));
    // The wizard makes them after the database: that is not the first thing to do here.
    assert_eq!(judged(&temp, Stopped, Stopped).world, World::NoStartFile);
    assert_eq!(judged(&TempDir::new(), Stopped, Up).world, World::Blocked);
    assert_eq!(judged(&temp, Up, Up).world, World::LoginStopped);
}

#[test]
fn unknown_servers() {
    let temp = installed();
    for (game, login) in [(Unknown, Stopped), (Stopped, Unknown)] {
        let seen = verdict(&temp, game, login, Up);
        assert_eq!((seen.world, seen.tone, seen.action), (World::Unknown, Tone::Attention, None));
    }
}

#[test]
fn occupied_port_is_named() {
    let temp = installed();
    assert_eq!(verdict(&temp, Occupied, Stopped, Up).occupied, Some(port(Occupied, 7777)));
    let seen = verdict(&temp, Stopped, Occupied, Up);
    assert_eq!((seen.world, seen.occupied), (World::Occupied, Some(port(Occupied, 2106))));
}

#[test]
fn database_does_not_run() {
    let temp = installed();
    let seen = verdict(&temp, Stopped, Stopped, Stopped);
    assert_eq!((seen.world, seen.tone, seen.action), (World::DatabaseStopped, Tone::Attention, None));
    let seen = verdict(&temp, Stopped, Stopped, Unknown);
    assert_eq!((seen.world, seen.tone, seen.action), (World::DatabaseUnknown, Tone::Attention, None));
    // Not installed yet: first the installation.
    fs::remove_file(temp.path().join(r"setup\logs\09_build_bots.log")).unwrap();
    assert_eq!(verdict(&temp, Stopped, Stopped, Stopped).world, World::Blocked);
}

#[test]
fn stale_build_and_no_model_are_remarks() {
    let temp = installed();
    temp.file(r"src\new.java", "");
    let seen = idle(&temp);
    assert_eq!((seen.world, seen.tone, seen.ready, seen.action), (World::Playable, Tone::Quiet, true, WAKE));
    assert_eq!(seen.remarks, ["botsStale"]);
    assert_eq!((seen.parts_ready, seen.parts_total), (3, 3));
    fs::remove_file(temp.path().join(r"llm\bin\llama-server.exe")).unwrap();
    fs::remove_dir_all(temp.path().join(r"server\game\data\geodata")).unwrap();
    let seen = idle(&temp);
    assert_eq!((seen.world, seen.remarks), (World::Playable, vec!["geodataNone", "botsStale", "llm"]));
    // The remarks stay while the world works.
    let seen = verdict(&temp, Up, Up, Up);
    assert_eq!((seen.world, seen.tone, seen.action, seen.remarks.len()), (World::Running, Tone::Ok, PLAY, 3));
}

/// The world wakes without the game itself: only "Play" is closed, whatever is wrong with it.
#[test]
fn no_client() {
    let no_game = installed();
    fs::remove_file(no_game.path().join(r"client\system\l2.exe")).unwrap();
    let no_hosts = installed();
    no_hosts.file("hosts", "127.0.0.1 localhost\r\n");
    for temp in [no_game, no_hosts] {
        let seen = idle(&temp);
        assert_eq!((seen.world, seen.tone, seen.ready, seen.action), (World::Ready, Tone::Quiet, true, WAKE));
        assert!(!seen.client_ready && seen.blocking.is_empty() && seen.remarks.is_empty());
        assert_eq!((seen.parts_ready, seen.parts_total), (3, 3));
        // The world works, and there is nothing to enter it with.
        let seen = verdict(&temp, Up, Up, Up);
        assert_eq!((seen.world, seen.tone, seen.action, seen.client_ready), (World::Running, Tone::Ok, None, false));
    }
}

#[test]
fn failed_build_of_the_bots() {
    let temp = installed();
    temp.file(r"setup\logs\09_build_bots.log", "SETUP 09 FINISHED\r\nSETUP 09 FAILED");
    let seen = idle(&temp);
    assert_eq!((seen.world, seen.action), (World::Blocked, None));
    assert_eq!(seen.blocking, ["bots"]);
    // The server works with the bots of an older build: the game is open.
    assert_eq!(verdict(&temp, Up, Up, Up).action, PLAY);
    assert!(seen.remarks.is_empty());
}

#[test]
fn runs_though_not_installed() {
    let temp = TempDir::new();
    let seen = verdict(&temp, Up, Up, Up);
    assert_eq!((seen.world, seen.tone, seen.ready, seen.action), (World::Running, Tone::Ok, false, None));
    assert_eq!(seen.blocking, ["core", "database", "bots"]);
    assert!(!seen.client_ready);
    assert_eq!((seen.parts_ready, seen.parts_total), (0, 3));
}

#[test]
fn no_project_folder() {
    let running = runs(Stopped, Stopped, Up);
    let wake = Wake::Asked(Instant::now());
    let seen = judge(Facts { root_found: false, updating: true, ..facts(&[], &running, wake) });
    assert_eq!((seen.world, seen.tone, seen.ready, seen.action), (World::NoRoot, Tone::Error, false, None));
    // Nobody has looked at the game.
    assert!(!seen.client_ready);
}

/// The launcher itself sets up or updates the server: whatever the servers and the parts do meanwhile, no button is open.
#[test]
fn the_launcher_sets_up_the_server() {
    let (complete, empty) = (all(&installed()), all(&TempDir::new()));
    for (job, world) in [(JobKind::Install, World::Installing), (JobKind::Update, World::Updating)] {
        for components in [&complete, &empty] {
            for game in [Up, Starting, Stopping, Stopped, Occupied, Unknown] {
                let running = runs(game, Stopped, Stopped);
                let of_job = Facts {
                    job: Some(job),
                    can_install: true,
                    updating: true,
                    power: Some(Power::Stopping),
                    ..facts(components, &running, Wake::Idle)
                };
                let seen = judge(of_job);
                assert_eq!((seen.world, seen.tone, seen.action), (world, Tone::Quiet, None), "{game:?}");
            }
        }
    }
    let running = runs(Stopped, Stopped, Up);
    // An update from the wizard: what the launcher does not follow it only names.
    let foreign = judge(Facts { updating: true, ..facts(&complete, &running, Wake::Idle) });
    assert_eq!((foreign.world, foreign.tone), (World::Updating, Tone::Attention));
}

#[test]
fn the_button_install() {
    let running = runs(Stopped, Stopped, Up);
    let can = |components: &[Component]| judge(Facts { can_install: true, ..facts(components, &running, Wake::Idle) });
    let seen = can(&all(&TempDir::new()));
    assert_eq!((seen.world, seen.action), (World::Blocked, Some(Action::Install)));
    assert_eq!(serde_json::to_value(seen.action).unwrap(), "install");
    // Something stands in its way.
    assert_eq!(judge(facts(&all(&TempDir::new()), &running, Wake::Idle)).action, None);
    // Only the game itself is missing: that is for the wizard, and the world can be woken meanwhile.
    let temp = installed();
    fs::remove_file(temp.path().join(r"client\system\l2.exe")).unwrap();
    let seen = can(&all(&temp));
    assert_eq!((seen.world, seen.action), (World::Ready, WAKE));
    // An old build closes nothing: the world can be woken.
    let temp = installed();
    temp.file(r"src\new.java", "");
    assert_eq!(can(&all(&temp)).action, WAKE);
}

/// While the launcher puts the world to sleep the servers go one by one: whatever they do, no button is open and nothing is wrong.
#[test]
fn a_world_put_to_sleep_or_restarted() {
    let complete = all(&installed());
    for (power, world) in [(Power::Stopping, World::Stopping), (Power::Restarting, World::Restarting)] {
        for game in [Up, Starting, Stopping, Stopped, Occupied, Unknown] {
            for login in [Up, Starting, Stopped, Occupied, Unknown] {
                let running = runs(game, login, Stopped);
                let judged = |facts: Facts| judge(Facts { power: Some(power), database_lost: true, updating: true, ..facts });
                let seen = judged(facts(&complete, &running, Wake::Idle));
                assert_eq!((seen.world, seen.tone, seen.action), (world, Tone::Quiet, None), "{game:?} {login:?}");
                assert_eq!(judge(Facts { root_found: false, power: Some(power), ..facts(&[], &running, Wake::Idle) }).world, World::NoRoot);
            }
        }
    }
}
