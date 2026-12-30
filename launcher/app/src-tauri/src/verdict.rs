// What the Home page says about the world and what its button does: one state out of "what is installed", "what runs" and "did we
// start it ourselves". A second server on the same database spoils the world, so the button opens only when both servers are
// surely down and no step of the setup changes them.

use serde::Serialize;

use crate::running::{Activity, PortService, Running};
use crate::setup_plan::JobKind;
use crate::sleep_view::Power;
use crate::state::{Component, Condition};
use crate::wake::Wake;

/// The component of the game itself: the world lives without it, but there is nothing to play with.
const CLIENT: &str = "client";

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum World {
    NoRoot,
    /// The launcher sets up the server (setup_job.rs).
    Installing,
    /// The world of this folder works without the database of the folder: what is played now will not be saved.
    DatabaseLost,
    Running,
    /// The game server runs, the login server does not: nobody can enter.
    LoginStopped,
    /// On its way up: a process of the game server is there, or the launcher has just started it.
    Starting,
    /// The game server has closed its port and saves the world, or the launcher puts the world to sleep.
    Stopping,
    /// The game server ends and starts again by itself.
    Restarting,
    /// Another program holds a port of the server.
    Occupied,
    /// Windows did not say whether the server runs.
    Unknown,
    /// The login server runs, the game server does not.
    GameStopped,
    /// The update or the build of the project runs (step_lock.rs), or the launcher updates it: the files of the server change.
    Updating,
    /// The database of the game folder is being started, stopped or set up (local_db.rs).
    DatabaseBusy,
    /// A part of the server without which the world does not start is not ready.
    Blocked,
    /// The launcher repairs something of the server (repair_plan.rs).
    Repairing,
    /// A new world was begun and is not finished, or the old one is on its way back: the database is of no whole world.
    #[serde(rename = "halfWorld")]
    Half,
    NoStartFile,
    /// Another program holds the port of the database of the game folder: it will not start.
    DatabaseOccupied,
    DatabaseStopped,
    DatabaseUnknown,
    /// The world can be started, but something is worth repairing.
    Playable,
    Ready,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Tone {
    Ok,
    /// Nothing is wrong, there is just nothing to boast of: the world sleeps, wakes or falls asleep.
    Quiet,
    Attention,
    Error,
}

/// What the button of the Home page does.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Action {
    Wake,
    Play,
    /// Opens the page of the installation.
    Install,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Verdict {
    pub world: World,
    pub tone: Tone,
    /// None - the button is locked.
    pub action: Option<Action>,
    /// The launcher started the world, and the game server closed or never came.
    pub wake_failed: bool,
    /// Nothing that is installed (or not) closes the start of the world.
    pub ready: bool,
    /// The game itself is ready; only "Play" asks for it.
    pub client_ready: bool,
    /// Ids of the components that close the launch.
    pub blocking: Vec<&'static str>,
    /// Keys of state::keys::REMARKS.
    pub remarks: Vec<&'static str>,
    /// The components that can close the launch: how many do not, and how many there are.
    pub parts_ready: usize,
    pub parts_total: usize,
    /// A port of the server held by another program.
    pub occupied: Option<PortService>,
    /// The files that start the world and are not there.
    pub missing_files: Vec<&'static str>,
}

pub struct Facts<'a> {
    pub root_found: bool,
    pub components: &'a [Component],
    pub running: &'a Running,
    pub wake: Wake,
    /// The world is being put to sleep or restarted (sleep_view.rs).
    pub power: Option<Power>,
    /// The launcher itself sets up or updates the server. Not told of the bot AI model and of the game: the world does not care for
    /// them.
    pub job: Option<JobKind>,
    /// The launcher can set up what is missing.
    pub can_install: bool,
    pub updating: bool,
    /// The mark of step 35 lies in the folder.
    pub half_world: bool,
    /// Both are false for a folder without a database of its own.
    pub database_busy: bool,
    pub database_lost: bool,
    pub missing_files: Vec<&'static str>,
}

fn world(facts: &Facts, blocked: bool, remarks: bool) -> World {
    let game = facts.running.game_server.activity;
    let login = facts.running.login_server.activity;
    let either = |activity: Activity| game == activity || login == activity;
    if !facts.root_found {
        World::NoRoot
    } else if let Some(job) = facts.job {
        // It puts the world to sleep itself, so that is a part of it.
        match job {
            JobKind::Install | JobKind::Llm | JobKind::Client | JobKind::Voice => World::Installing,
            JobKind::Update => World::Updating,
            JobKind::Access | JobKind::Reset | JobKind::Return | JobKind::Rebuild => World::Repairing,
        }
    } else if let Some(power) = facts.power {
        // Before all else: the servers come and go one by one meanwhile, and none of that is a trouble.
        match power {
            Power::Stopping => World::Stopping,
            Power::Restarting => World::Restarting,
        }
    } else if game == Activity::Running && facts.database_lost {
        World::DatabaseLost
    } else if game == Activity::Running {
        match login {
            Activity::Stopped | Activity::Occupied => World::LoginStopped,
            Activity::Starting => World::Starting,
            _ => World::Running,
        }
    } else if game == Activity::Stopping {
        World::Stopping
    } else if game == Activity::Starting || facts.wake.under_way() {
        World::Starting
    } else if either(Activity::Occupied) {
        World::Occupied
    } else if either(Activity::Unknown) {
        World::Unknown
    } else if login != Activity::Stopped {
        World::GameStopped
    } else if facts.updating {
        World::Updating
    } else if facts.database_busy {
        World::DatabaseBusy
    } else if facts.half_world {
        World::Half
    } else if blocked {
        World::Blocked
    } else if !facts.missing_files.is_empty() {
        World::NoStartFile
    } else {
        let database = &facts.running.database;
        // The database of the game folder starts together with the world: its sleep is no trouble.
        let may_start = database.local.is_some() && database.activity != Activity::Occupied;
        match if may_start { Activity::Running } else { database.activity } {
            Activity::Occupied => World::DatabaseOccupied,
            Activity::Running if remarks => World::Playable,
            Activity::Running => World::Ready,
            Activity::Stopped => World::DatabaseStopped,
            _ => World::DatabaseUnknown,
        }
    }
}

pub fn judge(facts: Facts) -> Verdict {
    let components = facts.components;
    let blocking: Vec<&'static str> = components.iter().filter(|c| c.blocks_launch).map(|c| c.id).collect();
    let remarks: Vec<&'static str> = components.iter().filter(|c| !c.blocks_launch).filter_map(|c| c.remark).collect();
    let parts_total = components.iter().filter(|c| c.launch_part).count();
    let client_ready = components.iter().any(|c| c.id == CLIENT && c.state == Condition::Ok);
    let world = world(&facts, !blocking.is_empty(), !remarks.is_empty());
    let tone = match world {
        World::NoRoot | World::DatabaseLost => Tone::Error,
        World::Running => Tone::Ok,
        World::Updating if facts.job.is_some() => Tone::Quiet,
        World::Installing
        | World::Repairing
        | World::Ready
        | World::Playable
        | World::Starting
        | World::Stopping
        | World::Restarting
        | World::DatabaseBusy => Tone::Quiet,
        _ => Tone::Attention,
    };
    let action = match world {
        World::Ready | World::Playable => Some(Action::Wake),
        World::Running if client_ready => Some(Action::Play),
        World::Blocked if facts.can_install => Some(Action::Install),
        _ => None,
    };
    let servers = [&facts.running.game_server, &facts.running.login_server];
    let occupied = servers.into_iter().find(|service| service.activity == Activity::Occupied);
    Verdict {
        world,
        tone,
        action,
        wake_failed: facts.wake == Wake::Failed,
        ready: facts.root_found && blocking.is_empty(),
        client_ready,
        parts_ready: parts_total - blocking.len(),
        parts_total,
        blocking,
        remarks,
        occupied: occupied.cloned(),
        missing_files: facts.missing_files,
    }
}
