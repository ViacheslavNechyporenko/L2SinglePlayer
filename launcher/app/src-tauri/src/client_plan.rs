// The game itself (ADR-2012): whether it is in the folder of the project, or the folder `client` is a link to the one of the player; what
// its download takes; when step 37 may touch it and with which words. Only looks and rules: the step alone changes the folder of the
// game, and project_client.rs runs it.

use std::fs;
use std::path::{Path, PathBuf};
use std::time::Duration;

use serde::Serialize;

use crate::client_entry::Entry;
use crate::hidden_step::{Step, StepFailure};
use crate::project_client::{FolderView, FolderWork};
use crate::running::Observed;
use crate::setup_phases::{disk_bytes, usual_seconds, StageId, CLIENT_BYTES, CLIENT_PART, CLIENT_UNPACKED_BYTES, SPARE_BYTES};
use crate::setup_plan::STEP_CLIENT;
use crate::text::{read_text, FileText};

const CLIENT: &str = "client";
pub const GAME: &str = r"client\system\l2.exe";
/// Where a whole archive may lie: brought by the player from a browser, or left by a step that broke off after the download.
pub const ARCHIVES: [&str; 2] = ["client.zip", r"backup\download\client.zip"];

pub const FINISHED: &str = "SETUP 37 FINISHED";
/// The fixes of the game are three steps of their own, each with a limit of 300 s inside of step 37; the files are copied besides.
const LIMIT: Duration = Duration::from_secs(1800);

/// Where the game is.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "place", rename_all = "camelCase")]
pub enum Game {
    None,
    /// In the folder of the project.
    Here,
    /// In the folder of the player, and `client` is a link to it.
    Own { path: String },
    /// The link leads nowhere: the disk is not connected, or there is no game in that folder any more.
    Lost { path: String },
}

impl Game {
    pub fn is_link(&self) -> bool {
        matches!(self, Self::Own { .. } | Self::Lost { .. })
    }
}

/// Without the "\\?\" of Windows: nobody writes a path so.
fn plain(path: &Path) -> PathBuf {
    path.to_str().and_then(|text| text.strip_prefix(r"\\?\")).map_or_else(|| path.to_path_buf(), PathBuf::from)
}

/// Where the link of the folder leads; None - it is an ordinary folder, or there is none.
fn link(root: &Path) -> Option<PathBuf> {
    let folder = root.join(CLIENT);
    let is_link = fs::symlink_metadata(&folder).is_ok_and(|meta| meta.file_type().is_symlink());
    is_link.then(|| fs::read_link(&folder).map_or_else(|_| folder.clone(), |path| plain(&path)))
}

pub fn game(root: &Path) -> Game {
    let there = root.join(GAME).is_file();
    let words = |path: PathBuf| path.to_string_lossy().into_owned();
    match (link(root), there) {
        (Some(path), true) => Game::Own { path: words(path) },
        (Some(path), false) => Game::Lost { path: words(path) },
        (None, true) => Game::Here,
        (None, false) => Game::None,
    }
}

fn opened(folder: &Path) -> Option<PathBuf> {
    fs::canonicalize(folder).ok().map(|path| plain(&path))
}

/// The folders the game of this project may be started from: Windows tells the path of its program through the link or without it.
pub fn folders(root: &Path) -> Vec<PathBuf> {
    let folder = root.join(CLIENT);
    let real = opened(&folder);
    [Some(folder), link(root), real].into_iter().flatten().collect()
}

/// The folder the player has shown, as it is and with every link opened. He may have shown `system`: step 37 takes the one above it.
pub fn shown(folder: &Path) -> Vec<PathBuf> {
    let above = |path: PathBuf| match path.parent() {
        Some(parent) if path.file_name().is_some_and(|name| name.eq_ignore_ascii_case("system")) => parent.to_path_buf(),
        _ => path,
    };
    [Some(folder.to_path_buf()), opened(folder)].into_iter().flatten().map(above).collect()
}

/// The game as the page offers to download it.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ClientOffer {
    pub bytes: u64,
    /// What it takes when it is in its place.
    pub disk: u64,
    /// What has to be free before it: the archive, what comes out of it and a little more. What is downloaded already is not counted.
    pub needed: u64,
    pub seconds: u64,
}

/// None - the game is here, a link leads to the one of the player, or this version of the project has no step for it.
pub fn offer(root: &Path) -> Option<ClientOffer> {
    if game(root) != Game::None || !has_step(root) {
        return None;
    }
    let size = |file: &str| fs::metadata(root.join(file)).map_or(0, |meta| meta.len());
    let is_whole = ARCHIVES.into_iter().any(|file| size(file) == CLIENT_BYTES);
    // A part longer than the whole is thrown away by the step.
    let here = if is_whole { CLIENT_BYTES } else { Some(size(CLIENT_PART)).filter(|part| *part <= CLIENT_BYTES).unwrap_or(0) };
    Some(ClientOffer {
        bytes: CLIENT_BYTES,
        disk: CLIENT_UNPACKED_BYTES,
        needed: disk_bytes(StageId::Client) - here + SPARE_BYTES,
        seconds: usual_seconds(&[StageId::Client]),
    })
}

pub fn has_step(root: &Path) -> bool {
    root.join(STEP_CLIENT.file).is_file()
}

/// Something step 37 changes in the game so that it runs as it should.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum FixId {
    Temple,
    Board,
    Chat,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub struct GameFix {
    pub id: FixId,
    /// It is in the game now, whoever has put it there; false - the step could not.
    pub put: bool,
}

/// The lines of the log of step 37, by the numbers of the steps of the fixes.
pub const FIXES: [(&str, FixId); 3] = [("Fix 22: ", FixId::Temple), ("Fix 13: ", FixId::Board), ("Fix 26: ", FixId::Chat)];

pub fn fixes(log: &str) -> Vec<GameFix> {
    let fix = |line: &str| {
        let (words, id) = FIXES.into_iter().find_map(|(mark, id)| Some((line.strip_prefix(mark)?, id)))?;
        match words {
            "done" | "already" => Some(GameFix { id, put: true }),
            "skipped" => Some(GameFix { id, put: false }),
            _ => None,
        }
    };
    log.lines().map(str::trim).filter_map(fix).collect()
}

/// Not while the step writes its log.
fn fixes_of(root: &Path) -> Vec<GameFix> {
    match read_text(&root.join(STEP_CLIENT.log)) {
        FileText::Text(log) => fixes(&log),
        FileText::Absent | FileText::Unreadable => Vec::new(),
    }
}

/// Why the folder of the player can be neither shown nor let go now.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum ClientLock {
    /// The project is older than the launcher.
    NoStep,
    /// The server is being set up or updated, and the files of the steps with it.
    Updating,
    /// Step 37 works or is to come.
    Loading,
    GameOpen,
}

/// The part of the answer about the game.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ClientView {
    #[serde(flatten)]
    pub game: Game,
    pub entry: Entry,
    pub locked: Option<ClientLock>,
    /// On the disk of the project; None - Windows did not tell.
    pub free: Option<u64>,
    /// By the last run of step 37; empty - it has not run, or runs right now.
    pub fixes: Vec<GameFix>,
    /// Step 37 works in the folder of the player for this launcher.
    pub work: Option<FolderWork>,
    /// Why the last such work did not come out: nobody waits for its end, so the answer of every check tells it.
    pub failure: Option<StepFailure>,
}

/// What keeps step 37 from the game.
#[derive(Debug, Clone, Copy)]
pub struct Meanwhile {
    /// A step changes the server.
    pub updating: bool,
    /// Step 37 works or is to come, for this launcher or not.
    pub loading: bool,
}

pub fn look(root: &Path, seen: &Observed, now: Meanwhile, entry: Entry, free: Option<u64>, folder: FolderView) -> ClientView {
    let game = game(root);
    let is_here = matches!(game, Game::Here | Game::Own { .. });
    ClientView {
        locked: locked(root, seen, now),
        fixes: if is_here && !now.loading { fixes_of(root) } else { Vec::new() },
        game,
        entry,
        free,
        work: folder.work,
        failure: folder.failure,
    }
}

fn locked(root: &Path, seen: &Observed, now: Meanwhile) -> Option<ClientLock> {
    if !has_step(root) {
        Some(ClientLock::NoStep)
    } else if now.updating {
        Some(ClientLock::Updating)
    } else if now.loading {
        Some(ClientLock::Loading)
    } else {
        seen.game_is_open_in(&folders(root)).then_some(ClientLock::GameOpen)
    }
}

/// `client` becomes a link to this folder. None - its name is not one a command line can carry.
pub fn own_step(folder: &Path) -> Option<Step> {
    Some(Step { file: STEP_CLIENT.file, args: vec!["-Own".to_string(), folder.to_str()?.to_string()], limit: LIMIT })
}

/// The files of the player come back, and the link goes.
pub fn forget_step() -> Step {
    Step { file: STEP_CLIENT.file, args: vec!["-Forget".to_string()], limit: LIMIT }
}
