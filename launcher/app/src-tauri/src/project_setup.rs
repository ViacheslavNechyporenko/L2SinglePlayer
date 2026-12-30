// The commands of the page about the installation, the update, the repair and the downloads: a press against the fresh check, and the work
// is begun (setup_job.rs). What of the game is no download - project_client.rs.

use std::path::Path;

use crate::geodata_source::GEODATA_SOURCE;
use crate::hidden_step::{FailureKind, StepFailure};
use crate::local_db;
use crate::population::Waves;
use crate::project::{lock, Inspector, ProjectState};
use crate::repair_plan::{self, DatabaseWindow, RepairClosed, Work};
use crate::root::ProjectRoot;
use crate::setup_job;
use crate::setup_plan::{self, Channel, JobKind, Order, Servers, StageId, Wish};
use crate::setup_view::Setup;

/// The logs of the steps.
const SETUP_LOGS: &str = r"setup\logs";

impl Inspector {
    /// Sets up what the server lacks. `sleep` - the player agrees to put the world to sleep first; `population`, `llm`, `client`, `voice` -
    /// and the bots of its world, the bot AI model, the game and the voice after it, in this order. Does not wait for the end of it.
    pub fn install_server(&self, sleep: bool, llm: bool, client: bool, voice: bool, population: Option<Waves>) -> ProjectState {
        self.set_up(Wish::Install { llm, client, voice, population }, sleep)
    }

    /// Sets up the bot AI model, and after it what else is asked for: the world may live meanwhile.
    pub fn install_llm(&self, client: bool, voice: bool) -> ProjectState {
        self.set_up(Wish::Llm { client, voice }, false)
    }

    /// Downloads the game in the same way, and the voice after it when both are asked for.
    pub fn install_client(&self, voice: bool) -> ProjectState {
        self.set_up(Wish::Client { voice }, false)
    }

    /// Downloads the voice alone.
    pub fn install_voice(&self) -> ProjectState {
        self.set_up(Wish::Voice, false)
    }

    /// Ends the download that goes on and begins none of those after it. `close` - and the window closes itself when it has gone.
    pub fn stop_loading(&self, close: bool) -> ProjectState {
        let step_failure = self.setup.stop(close).err();
        ProjectState { step_failure, ..self.inspect() }
    }

    /// `channel` - only for a folder from a ZIP, which has none of its own.
    pub fn update_project(&self, sleep: bool, channel: Option<&str>) -> Result<ProjectState, String> {
        let channel = channel.map(|word| Channel::of(word).ok_or("notAChannel")).transpose()?;
        Ok(self.set_up(Wish::Update(channel), sleep))
    }

    /// The folder goes to the version of another channel, unless that one is older.
    pub fn switch_channel(&self, sleep: bool, channel: &str) -> Result<ProjectState, String> {
        let channel = Channel::of(channel).ok_or("notAChannel")?;
        Ok(self.set_up(Wish::Switch(channel), sleep))
    }

    fn set_up(&self, wish: Wish, sleep: bool) -> ProjectState {
        self.set_to_work(wish.kind(), |root, setup| {
            let Setup { closed, needs_sleep, install, folder, .. } = setup;
            setup_plan::order(wish, sleep, *closed, *needs_sleep, local_db::mark(root).is_some(), install, folder)
        })
    }

    /// One of the works of "Repair", by the rules of the installation; the world has to sleep already.
    pub fn repair_server(&self, work: Work) -> ProjectState {
        self.set_to_work(work.kind(), |_, setup| repair_plan::order(work, setup.closed, setup.needs_sleep, &setup.repair))
    }

    /// Opens the window of a step for a database that is a service of Windows: it asks for a password, and the launcher never does.
    pub fn open_database_window(&self, window: DatabaseWindow) -> Result<ProjectState, String> {
        let mut state = self.check(&mut lock(&self.memo));
        let (ProjectRoot::Found { path }, Some(setup)) = (&state.root, &state.setup) else {
            return Ok(state);
        };
        if setup.closed.is_none() && !setup.needs_sleep && setup.repair.access.closed == Some(RepairClosed::System) {
            self.outside.open(path.join(window.file()).as_os_str()).map_err(|error| error.to_string())?;
            // From now on a step works here, and not for this launcher.
            self.setup.met_a_stranger();
        } else {
            state.step_failure = Some(StepFailure::plain(FailureKind::Closed));
        }
        Ok(state)
    }

    fn set_to_work(&self, kind: JobKind, order: impl FnOnce(&Path, &Setup) -> Result<Order, FailureKind>) -> ProjectState {
        let mut memo = lock(&self.memo);
        let state = self.check(&mut memo);
        let (ProjectRoot::Found { path }, Some(setup)) = (&state.root, &state.setup) else {
            return state;
        };
        // The second press of the same button: the work of the first one is what it has asked for.
        if setup.job.as_ref().is_some_and(|job| job.kind == kind) {
            return state;
        }
        let step_failure = order(path, setup).map_err(StepFailure::plain).and_then(|order| self.begin_job(path, order)).err();
        if step_failure.as_ref().is_some_and(|failure| failure.kind == FailureKind::Busy) {
            self.setup.met_a_stranger();
        }
        ProjectState { step_failure, ..self.check(&mut memo) }
    }

    fn begin_job(&self, root: &Path, order: Order) -> Result<(), StepFailure> {
        // With every check it would be too much (strangers.rs). Steps 38 and 39 are in the way of a download too, though they would do it no
        // harm: they last for seconds, and one rule for every work is the one the page has already told of (Closed::Busy).
        setup_job::no_step_at_all(root, &*self.outside)?;
        // The same last look as before a start. The bot AI model, the game and the voice do not care for the servers.
        let (seen, wake) = self.look_at_servers();
        if !order.kind.is_aside() && !order.asleep && (wake.under_way() || setup_plan::servers(&seen) != Servers::Down) {
            return Err(StepFailure::plain(FailureKind::Closed));
        }
        let with_client = order.stages().contains(&StageId::Client);
        self.setup.begin(root, order, self.outside.clone(), self.sleeper.clone())?;
        // Now, while the player is here: the download ends long after he has gone.
        if with_client {
            self.setup.folder.forget();
            self.ask_for_entry(root);
        }
        Ok(())
    }

    /// Opens the log of the step that runs or ran last, or the folder of the logs.
    pub fn open_setup_log(&self) -> Result<ProjectState, String> {
        self.open_of_project(|root| {
            let log = self.setup.log().filter(|log| log.is_file());
            // No step has run here yet: there is no folder of the logs either.
            log.or_else(|| Some(root.join(SETUP_LOGS)).filter(|folder| folder.is_dir())).unwrap_or_else(|| root.join("setup"))
        })
    }

    /// Where the player puts the archive with the geodata.
    pub fn open_geodata_folder(&self) -> Result<ProjectState, String> {
        self.open_of_project(|root| {
            let folder = Some(root.join(GEODATA_SOURCE)).filter(|folder| folder.is_dir());
            folder.unwrap_or_else(|| root.to_path_buf())
        })
    }
}
