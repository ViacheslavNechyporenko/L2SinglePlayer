// The windows of the servers of this folder: hidden while the player does not want them, and shown again when he asks. A server draws
// its window itself, also when it was started without a console, so it is hidden from outside; the server does not bring it back.
// Only windows of processes folder_processes.rs knows surely for the servers of this folder are ever touched, and of those only two: the
// main window, and the splash screen before it. A menu of the server that reaches out of its window is of the same class as the splash
// screen, and its log viewer and "About" are of the same class as the main window: they are left alone.
// The first part of the file is the rules, without Windows; the last one looks at the windows and does what the rules say.

use std::collections::{BTreeMap, BTreeSet};
use std::io;
use std::sync::{Mutex, MutexGuard, PoisonError};
use std::time::Duration;

use windows::core::BOOL;
use windows::Win32::Foundation::{HWND, LPARAM};
use windows::Win32::UI::WindowsAndMessaging::{
    EnumWindows, GetClassNameW, GetWindowTextW, GetWindowThreadProcessId, IsIconic, IsWindowVisible, SetForegroundWindow,
    ShowWindowAsync, SHOW_WINDOW_CMD, SW_HIDE, SW_RESTORE, SW_SHOW, SW_SHOWMINNOACTIVE, SW_SHOWNA,
};

use crate::folder_processes::Own;

/// What a window of Java is by its class.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Kind {
    /// SunAwtFrame: the main window of a server, its log viewer, its "About".
    Frame,
    /// SunAwtWindow: the splash screen, and a menu that does not fit into its window.
    Bare,
    /// A question of the server and everything else.
    Other,
}

pub fn kind_of(class: &str) -> Kind {
    match class {
        "SunAwtFrame" => Kind::Frame,
        "SunAwtWindow" => Kind::Bare,
        _ => Kind::Other,
    }
}

/// The core calls its windows "Mobius - GameServer" and "Mobius - LoginServer", the log viewer - "Mobius - Log Viewer".
const MAIN_TITLE_ENDS: &str = "Server";

/// A top-level window right now. `window` is its HWND.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Seen {
    pub window: isize,
    pub pid: u32,
    pub kind: Kind,
    pub title: String,
    pub visible: bool,
    pub minimized: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Server {
    Game,
    Login,
}

/// The processes of the servers of this folder.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Servers {
    pub game: Vec<u32>,
    pub login: Vec<u32>,
}

impl Servers {
    pub fn of(own: &Own) -> Self {
        let pids = |list: &[crate::folder_processes::Process]| list.iter().map(|process| process.pid).collect();
        Self { game: pids(&own.game), login: pids(&own.login) }
    }

    fn all(&self) -> BTreeSet<u32> {
        self.game.iter().chain(&self.login).copied().collect()
    }

    fn pids(&self, server: Server) -> &[u32] {
        match server {
            Server::Game => &self.game,
            Server::Login => &self.login,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Deed {
    Hide(isize),
    /// Back as it was, without taking the player away from what he does.
    Return(isize),
    /// The player has asked for it: in front of the others. `minimized` - and out of the taskbar.
    Bring { window: isize, minimized: bool },
    /// Into the taskbar, without taking the player away from what he does.
    Lay(isize),
}

/// The main windows of the servers for the menu of the icon; None - there is no window.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct Shown {
    pub game: Option<bool>,
    pub login: Option<bool>,
}

/// What is remembered between two looks.
#[derive(Debug, Default)]
pub struct Keeper {
    /// Whether the player wants the windows of the servers; None - the page has not told yet, and nothing is hidden.
    shows: Option<bool>,
    /// The main window of a server by its pid.
    mains: BTreeMap<u32, isize>,
    /// The servers whose main window was seen on the screen: their splash screen is over.
    opened: BTreeSet<u32>,
    /// Hidden by us.
    hidden: BTreeSet<isize>,
    /// Shown by the player from the menu of the icon: they stay.
    wanted: BTreeSet<isize>,
}

impl Keeper {
    pub fn set_mode(&mut self, shows: bool) {
        if self.shows != Some(shows) {
            self.wanted.clear();
        }
        self.shows = Some(shows);
    }

    pub fn hides(&self) -> bool {
        self.shows == Some(false)
    }

    /// The main window of every server; for the first look at a server it is chosen among its windows, then it stays the same.
    fn find_mains<'a>(&mut self, servers: &Servers, seen: &'a [Seen]) -> Vec<&'a Seen> {
        let mut mains = Vec::new();
        for pid in servers.all() {
            // Java keeps an invisible frame without a title as the owner of windows that have none: it is nobody's window.
            let is_frame = |one: &&Seen| one.pid == pid && one.kind == Kind::Frame && (one.visible || !one.title.is_empty());
            let known = self.mains.get(&pid).and_then(|main| seen.iter().filter(is_frame).find(|one| one.window == *main));
            let by_title = || seen.iter().filter(is_frame).find(|one| one.title.ends_with(MAIN_TITLE_ENDS));
            mains.extend(known.or_else(by_title).or_else(|| seen.iter().find(is_frame)));
        }
        self.mains = mains.iter().map(|main| (main.pid, main.window)).collect();
        mains
    }

    /// What is there no more is forgotten: Windows gives its numbers to others.
    fn forget_the_gone(&mut self, servers: &Servers, mains: &[&Seen]) {
        let (pids, there) = (servers.all(), |window: &isize| mains.iter().any(|main| main.window == *window));
        self.opened.retain(|pid| pids.contains(pid));
        self.hidden.retain(there);
        self.wanted.retain(there);
    }

    /// A look at the windows: what has to be done with them now, and how the main ones stand.
    pub fn look(&mut self, servers: &Servers, seen: &[Seen]) -> (Vec<Deed>, Shown) {
        let mains = self.find_mains(servers, seen);
        self.forget_the_gone(servers, &mains);
        self.opened.extend(mains.iter().filter(|main| main.visible).map(|main| main.pid));
        let mut deeds = Vec::new();
        match self.shows {
            None => {}
            Some(true) => {
                // One that is still on the screen may have the order to hide in its queue: the new order comes after it.
                deeds.extend(std::mem::take(&mut self.hidden).into_iter().map(Deed::Return));
            }
            Some(false) => {
                for main in mains.iter().filter(|main| main.visible && !self.wanted.contains(&main.window)) {
                    self.hidden.insert(main.window);
                    deeds.push(Deed::Hide(main.window));
                }
                let pids = servers.all();
                let is_splash =
                    |one: &&Seen| one.kind == Kind::Bare && one.visible && pids.contains(&one.pid) && !self.opened.contains(&one.pid);
                deeds.extend(seen.iter().filter(is_splash).map(|one| Deed::Hide(one.window)));
            }
        }
        (deeds, shown(servers, &mains))
    }

    /// The player has clicked the window of a server in the menu of the icon.
    pub fn toggle(&mut self, server: Server, servers: &Servers, seen: &[Seen]) -> Vec<Deed> {
        let mut mains = self.find_mains(servers, seen);
        mains.retain(|main| servers.pids(server).contains(&main.pid));
        let on_screen: Vec<isize> = mains.iter().filter(|main| main.visible).map(|main| main.window).collect();
        if on_screen.is_empty() {
            let bring = |main: &&Seen| {
                self.hidden.remove(&main.window);
                self.wanted.insert(main.window);
                Deed::Bring { window: main.window, minimized: main.minimized }
            };
            return mains.iter().map(bring).collect();
        }
        for window in &on_screen {
            self.wanted.remove(window);
            // With the windows on, only the player has hidden it: it does not come back by itself.
            if self.shows == Some(false) {
                self.hidden.insert(*window);
            }
        }
        on_screen.into_iter().map(Deed::Hide).collect()
    }

    /// The launcher closes: no server stays without a window it can be stopped by. Nothing is hidden after it.
    pub fn leave(&mut self, servers: &Servers, seen: &[Seen]) -> Vec<Deed> {
        self.shows = None;
        let mains = self.find_mains(servers, seen);
        // One hidden a moment ago may still be on the screen.
        let unseen = mains.iter().filter(|main| !main.visible || self.hidden.contains(&main.window));
        unseen.map(|main| Deed::Lay(main.window)).collect()
    }
}

fn shown(servers: &Servers, mains: &[&Seen]) -> Shown {
    let of = |server: Server| {
        let mut own = mains.iter().filter(|main| servers.pids(server).contains(&main.pid)).peekable();
        own.peek().is_some().then(|| own.any(|main| main.visible))
    };
    Shown { game: of(Server::Game), login: of(Server::Login) }
}

// ------------------------------------------------------------------------------------------------------------------- the windows

/// A window the player has asked for comes to the front only when it is on the screen, and the server draws it itself.
const APPEARS: Duration = Duration::from_millis(500);
const APPEARS_LOOK: Duration = Duration::from_millis(25);
/// Characters of a class and of a title that are looked at.
const NAME_LIMIT: usize = 256;

fn handle(window: isize) -> HWND {
    HWND(window as *mut core::ffi::c_void)
}

/// `read` - one of the calls of Windows that write a name and tell its length.
fn name(read: impl FnOnce(&mut [u16]) -> i32) -> String {
    let mut buffer = [0u16; NAME_LIMIT];
    let length = usize::try_from(read(&mut buffer)).unwrap_or(0);
    String::from_utf16_lossy(&buffer[..length.min(NAME_LIMIT)])
}

unsafe extern "system" fn collect(window: HWND, list: LPARAM) -> BOOL {
    // SAFETY: `list` is the vector of `all_windows`, which waits for the end of the call that calls us.
    unsafe { &mut *(list.0 as *mut Vec<HWND>) }.push(window);
    true.into()
}

fn all_windows() -> io::Result<Vec<HWND>> {
    let mut list: Vec<HWND> = Vec::new();
    // SAFETY: the vector outlives the call, and only `collect` touches it meanwhile, in this same thread.
    unsafe { EnumWindows(Some(collect), LPARAM(&raw mut list as isize)) }?;
    Ok(list)
}

/// The top-level windows of these processes, `kind` by the class of the window. A window that ends meanwhile gives empty names.
pub fn windows_of(pids: &BTreeSet<u32>, kind: impl Fn(&str) -> Kind) -> io::Result<Vec<Seen>> {
    if pids.is_empty() {
        return Ok(Vec::new());
    }
    let mut seen = Vec::new();
    for window in all_windows()? {
        let mut pid = 0u32;
        // SAFETY: `pid` is writable; a window that is there no more gives none.
        unsafe { GetWindowThreadProcessId(window, Some(&mut pid)) };
        if !pids.contains(&pid) {
            continue;
        }
        // SAFETY: Windows writes no more than the buffers hold. The title of another program is read without asking that program.
        let (class, title) =
            unsafe { (name(|buffer| GetClassNameW(window, buffer)), name(|buffer| GetWindowTextW(window, buffer))) };
        // SAFETY: ordinary calls; false for a window that is there no more.
        let (visible, minimized) = unsafe { (IsWindowVisible(window).as_bool(), IsIconic(window).as_bool()) };
        seen.push(Seen { window: window.0 as isize, pid, kind: kind(&class), title, visible, minimized });
    }
    Ok(seen)
}

fn show(window: isize, how: SHOW_WINDOW_CMD) {
    // SAFETY: an ordinary call: the order waits in the queue of the other program, nobody waits for it. A window that is there no
    // more ignores it.
    let _ = unsafe { ShowWindowAsync(handle(window), how) };
}

/// Does what the rules said. Waits only for a window that comes to the front.
pub fn carry_out(deeds: &[Deed]) {
    for deed in deeds {
        match *deed {
            Deed::Hide(window) => show(window, SW_HIDE),
            Deed::Return(window) => show(window, SW_SHOWNA),
            Deed::Lay(window) => show(window, SW_SHOWMINNOACTIVE),
            Deed::Bring { window, minimized } => {
                show(window, if minimized { SW_RESTORE } else { SW_SHOW });
                let mut waited = Duration::ZERO;
                // SAFETY: ordinary calls; Windows may refuse to change the foremost window, then it only blinks in the taskbar.
                while !unsafe { IsWindowVisible(handle(window)) }.as_bool() && waited < APPEARS {
                    std::thread::sleep(APPEARS_LOOK);
                    waited += APPEARS_LOOK;
                }
                // SAFETY: as above.
                let _ = unsafe { SetForegroundWindow(handle(window)) };
            }
        }
    }
}

/// The windows of the servers of this folder, for the whole life of the launcher.
#[derive(Default)]
pub struct ServerWindows {
    /// Held for one look: the thread of the launcher's window takes it only when the launcher closes.
    keeper: Mutex<Keeper>,
}

impl ServerWindows {
    fn keeper(&self) -> MutexGuard<'_, Keeper> {
        self.keeper.lock().unwrap_or_else(PoisonError::into_inner)
    }

    pub fn set_mode(&self, shows: bool) {
        self.keeper().set_mode(shows);
    }

    /// The page has said that the player does not want the windows. False also before it has said anything and after `leave`.
    pub fn hides(&self) -> bool {
        self.keeper().hides()
    }

    /// None - Windows did not tell: nothing is known, and nothing is done.
    pub fn look(&self, servers: &Servers) -> Option<Shown> {
        let mut keeper = self.keeper();
        let seen = windows_of(&servers.all(), kind_of).ok()?;
        let (deeds, shown) = keeper.look(servers, &seen);
        // Under the lock: after `leave` nothing is hidden any more.
        carry_out(&deeds);
        Some(shown)
    }

    /// Waits until the window is there.
    pub fn toggle(&self, server: Server, servers: &Servers) {
        let deeds = {
            let mut keeper = self.keeper();
            windows_of(&servers.all(), kind_of).map(|seen| keeper.toggle(server, servers, &seen)).unwrap_or_default()
        };
        carry_out(&deeds);
    }

    pub fn leave(&self, servers: &Servers) {
        let mut keeper = self.keeper();
        if let Ok(seen) = windows_of(&servers.all(), kind_of) {
            carry_out(&keeper.leave(servers, &seen));
        }
    }
}
