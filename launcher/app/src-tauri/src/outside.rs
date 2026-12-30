// Everything outside the project folder. The tests put their own in its place: they must neither see the real servers nor start
// anything.

use std::ffi::OsStr;
use std::io;
use std::path::{Path, PathBuf};
use std::time::Duration;

use crate::client_windows;
use crate::folder_processes::{self, Process};
use crate::guard;
use crate::health::{self, Health};
use crate::hidden_step::{self, End, Going, Identity, Sought, Step};
use crate::launch;
use crate::github;
use crate::local_http::{self, Answer, HttpError, Request};
use crate::memory::Program;
use crate::running::{self, Observed};
use crate::setup_plan::Run;
use crate::state::Places;
use crate::step_tree::{OfWindows, Processes, Tree};
use crate::update_check::{self, ProgramEnd};
use crate::video_card::{self, Card};
use crate::win;
use crate::win_memory::{self, Memory};

const POWERSHELL: &str = "powershell.exe";

pub trait Outside: Send + Sync {
    fn places(&self, root: &Path) -> Places;
    fn observe(&self) -> Observed;
    fn health(&self, port: u16) -> Health;
    /// None - Windows did not tell.
    fn memory(&self) -> Option<Memory>;
    /// None - Windows did not tell.
    fn video_cards(&self) -> Option<Vec<Card>>;
    /// Empty when Windows did not tell.
    fn programs(&self) -> Vec<Program>;
    /// Opens the start file of the world, with a window for every part of it.
    fn wake(&self, root: &Path) -> io::Result<()>;
    /// Starts one .bat of the folder without a window and does not wait for it.
    fn start_hidden(&self, root: &Path, file: &str) -> io::Result<()>;
    /// Between two starts.
    fn pause(&self, time: Duration);
    fn play(&self, root: &Path) -> io::Result<()>;
    /// Waits for the end of the step.
    fn run_step(&self, root: &Path, step: &Step) -> io::Result<End>;
    /// The same with the rights of the administrator: Windows asks the player for them, and his "no" is an error (is_refusal of
    /// client_windows.rs). Nobody can stop such a step: `late` is called when its limit is over, and it is waited for to its end.
    fn run_as_administrator(&self, root: &Path, step: &Step, late: &dyn Fn()) -> io::Result<End>;
    /// Asks the player for a folder and waits for his answer; None - he has shown none.
    fn pick_folder(&self) -> io::Result<Option<PathBuf>>;
    /// On the disk of this folder; None - Windows did not tell.
    fn free_space(&self, folder: &Path) -> Option<u64>;
    /// Starts a step of the installation or of the update with its screen written to this file, and does not wait for it.
    fn start_step(&self, root: &Path, run: &Run, screen: &Path) -> io::Result<Box<dyn Going>>;
    /// What became of a step another launcher has started.
    fn find_step(&self, identity: Identity) -> Sought;
    /// The command lines of the powershell.exe at work; those closed to us are left out: a step runs under the same user.
    fn powershells(&self) -> io::Result<Vec<String>>;
    /// `inside` - about the project folder; else the folder is only where a Git may be.
    fn git(&self, root: &Path, inside: bool, args: &[&str]) -> ProgramEnd;
    /// The curl.exe of Windows itself. The only one who asks the network by it is github.rs.
    fn curl(&self, args: &[&str]) -> ProgramEnd;
    /// An address in the browser or a folder in Explorer.
    fn open(&self, target: &OsStr) -> io::Result<()>;
    /// One request to the web server of the game server on 127.0.0.1 (module_api.rs builds it).
    fn module_api(&self, request: &Request) -> Result<Answer, HttpError>;
    /// The servers, the models and the consoles of this computer, of whatever folder.
    fn folder_processes(&self) -> io::Result<Vec<Process>>;
    /// When it was started, as win::created tells it; None - it has ended, or is closed to us.
    fn process_created(&self, pid: u32) -> Option<u64>;
    /// Ends this very process; Ok also when it is there no more.
    fn end_process(&self, process: &Process) -> io::Result<()>;
    /// One look and one blow at a step of ours the player has stopped (step_tree.rs); true - nothing of it is left.
    fn end_tree(&self, tree: &mut Tree) -> io::Result<bool>;
    /// Opens the window of the voice helper (voice_helper.rs) and does not wait for it. What comes back is the file itself: it asks Windows
    /// for the rights, and with them another process works on.
    fn start_voice(&self, root: &Path) -> io::Result<Box<dyn Going>>;
    /// This launcher itself has the rights of the administrator.
    fn is_administrator(&self) -> bool;
    /// Starts the guard of the language models of this folder (guard.rs) and does not wait for it.
    fn leave_guard(&self, root: &Path) -> io::Result<()>;
}

/// This computer.
pub struct Windows;

impl Outside for Windows {
    fn places(&self, root: &Path) -> Places {
        Places::of_project(root)
    }

    fn observe(&self) -> Observed {
        running::observe()
    }

    fn health(&self, port: u16) -> Health {
        health::ask(port)
    }

    fn memory(&self) -> Option<Memory> {
        win_memory::memory().ok()
    }

    fn video_cards(&self) -> Option<Vec<Card>> {
        video_card::list().ok()
    }

    fn programs(&self) -> Vec<Program> {
        win_memory::programs().unwrap_or_default()
    }

    fn wake(&self, root: &Path) -> io::Result<()> {
        launch::wake(root)
    }

    fn start_hidden(&self, root: &Path, file: &str) -> io::Result<()> {
        launch::start_hidden(root, file)
    }

    fn pause(&self, time: Duration) {
        std::thread::sleep(time);
    }

    fn play(&self, root: &Path) -> io::Result<()> {
        launch::play(root)
    }

    fn run_step(&self, root: &Path, step: &Step) -> io::Result<End> {
        hidden_step::run(root, step)
    }

    fn run_as_administrator(&self, root: &Path, step: &Step, late: &dyn Fn()) -> io::Result<End> {
        client_windows::run_as_administrator(root, step, late)
    }

    fn pick_folder(&self) -> io::Result<Option<PathBuf>> {
        client_windows::pick_folder()
    }

    fn free_space(&self, folder: &Path) -> Option<u64> {
        client_windows::free_space(folder).ok()
    }

    fn start_step(&self, root: &Path, run: &Run, screen: &Path) -> io::Result<Box<dyn Going>> {
        Ok(Box::new(hidden_step::start(root, run.step.file, &run.args, screen)?))
    }

    fn find_step(&self, identity: Identity) -> Sought {
        hidden_step::find(identity)
    }

    fn powershells(&self) -> io::Result<Vec<String>> {
        let list = win::processes()?;
        let ours = list.iter().filter(|process| process.name.eq_ignore_ascii_case(POWERSHELL));
        Ok(ours.filter_map(|process| win::command_line(process.pid).ok().flatten()).collect())
    }

    fn git(&self, root: &Path, inside: bool, args: &[&str]) -> ProgramEnd {
        update_check::git(root, inside, args)
    }

    fn curl(&self, args: &[&str]) -> ProgramEnd {
        github::curl(args)
    }

    fn open(&self, target: &OsStr) -> io::Result<()> {
        launch::open(target, None)
    }

    fn module_api(&self, request: &Request) -> Result<Answer, HttpError> {
        local_http::send(request)
    }

    fn folder_processes(&self) -> io::Result<Vec<Process>> {
        folder_processes::list()
    }

    fn process_created(&self, pid: u32) -> Option<u64> {
        OfWindows.created(pid)
    }

    fn end_process(&self, process: &Process) -> io::Result<()> {
        folder_processes::end(process)
    }

    fn end_tree(&self, tree: &mut Tree) -> io::Result<bool> {
        tree.end(&OfWindows)
    }

    fn start_voice(&self, root: &Path) -> io::Result<Box<dyn Going>> {
        Ok(Box::new(launch::start_voice(root)?))
    }

    fn is_administrator(&self) -> bool {
        client_windows::is_administrator()
    }

    fn leave_guard(&self, root: &Path) -> io::Result<()> {
        guard::start(root)
    }
}
