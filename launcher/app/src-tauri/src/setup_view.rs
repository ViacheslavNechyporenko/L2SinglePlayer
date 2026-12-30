// What a check finds of the installation: the files the steps write, the works of this launcher, and the part of the answer that is made of
// them. The works are read first and once: one that ends in the middle of a check has still worked for the whole of it, and what it has
// left in the folder is told together with its end, by the next check.

use std::path::PathBuf;

use serde::Serialize;

use crate::job_end::JobEnd;
use crate::launcher_contract;
use crate::project_client::FolderView;
use crate::project_git::{self, Folder};
use crate::project_version;
use crate::repair_plan::{self, Repairs};
use crate::setup_plan::{install_plan, is_unfinished, Closed, InstallPlan, JobKind, StageId};
use crate::setup_progress::{Job, StageState};
use crate::state::build_record::HashMemo;
use crate::state::{check_all, models, Component, Log, Models, Places};
use crate::video_card::Choice;

/// The works of this launcher at the beginning of a check. There are never two of them.
#[derive(Debug, Clone)]
pub struct OwnWork {
    pub job: Option<Job>,
    /// Step 37 in the folder of the player.
    pub folder: FolderView,
}

impl OwnWork {
    pub fn goes(&self) -> bool {
        self.job.is_some() || self.folder.work.is_some()
    }
}

/// What a check has found in the folder by the files the steps write or replace. While a step runs none of them is opened: the checks go
/// on with what was found before it.
#[derive(Debug, Clone)]
pub struct Known {
    pub root: PathBuf,
    /// The first line of the file VERSION.
    pub version: Option<String>,
    pub components: Vec<Component>,
    pub models: Models,
    pub install: InstallPlan,
    pub folder: Folder,
    /// The last update broke off: the next one brings the files back first.
    pub unfinished: bool,
    pub repair: Repairs,
    /// This launcher knows how to work with this project.
    pub fits_launcher: bool,
}

impl Known {
    pub fn look(places: &Places, hashes: &mut HashMemo, choice: &Choice, log: Log) -> Self {
        let root = &places.root;
        let components = check_all(places, hashes, log);
        Self {
            root: root.clone(),
            version: project_version::of_folder(root),
            models: models(places),
            install: install_plan(root, &components, choice, log),
            repair: repair_plan::look(root, &components, log),
            components,
            folder: project_git::look(root),
            unfinished: is_unfinished(root),
            fits_launcher: launcher_contract::fits_folder(root),
        }
    }
}

/// The part of the answer about the installation and the update.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Setup {
    pub job: Option<Job>,
    pub last: Option<JobEnd>,
    pub install: InstallPlan,
    pub folder: Folder,
    pub unfinished: bool,
    /// The world works, and it can be put to sleep from here: the player is asked first.
    pub needs_sleep: bool,
    /// Why neither can be begun; what closes the installation alone is in `install`.
    pub closed: Option<Closed>,
    /// What "Repair" can do here, and why not.
    pub repair: Repairs,
}

impl Setup {
    pub fn can_install(&self) -> bool {
        self.closed.is_none() && self.install.closed.is_none() && !self.install.stages.is_empty()
    }

    /// The work that changes the server; None also when only the bot AI model or the game is being set up.
    pub fn server_job(&self) -> Option<JobKind> {
        self.job.as_ref().filter(|job| !job.background).map(|job| job.kind)
    }

    /// Our work has a stage like this, and it is not over.
    pub fn goes_to(&self, is: impl Fn(StageId) -> bool) -> bool {
        let is_ahead = |state: StageState| matches!(state, StageState::Waiting | StageState::Running);
        self.job.iter().flat_map(|job| &job.stages).any(|stage| is(stage.id) && is_ahead(stage.state))
    }

    /// Step 25 works or is to come, whoever has begun it.
    pub fn loads_the_voice(&self) -> bool {
        self.closed == Some(Closed::VoiceElsewhere) || self.goes_to(|stage| stage == StageId::Voice)
    }

    /// Step 37 works or is to come, whoever has begun it.
    pub fn loads_the_game(&self) -> bool {
        matches!(self.closed, Some(Closed::ClientElsewhere | Closed::OwnFolder)) || self.goes_to(|stage| stage == StageId::Client)
    }

    /// The tables of the database are still to be made, though the log of step 02 says that they are there.
    pub fn lacks_tables(&self) -> bool {
        self.job.is_none() && self.install.stages.contains(&StageId::Schema)
    }
}
