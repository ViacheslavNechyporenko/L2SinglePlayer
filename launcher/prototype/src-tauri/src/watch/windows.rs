// Window detector for E1 (plan 5.3): SetWinEventHook (out of context) on window creation and show; counts
// top-level windows of processes of our tree and every console / terminal window that appears meanwhile.

use std::collections::HashSet;
use std::io;
use std::sync::mpsc;
use std::sync::{Mutex, MutexGuard, OnceLock};
use std::thread::JoinHandle;

use serde::Serialize;
use windows::Win32::Foundation::{HWND, LPARAM, WPARAM};
use windows::Win32::System::Threading::GetCurrentThreadId;
use windows::Win32::UI::Accessibility::{SetWinEventHook, UnhookWinEvent, HWINEVENTHOOK};
use windows::Win32::UI::WindowsAndMessaging::{
    DispatchMessageW, GetAncestor, GetClassNameW, GetMessageW, GetWindowThreadProcessId, IsWindowVisible,
    PeekMessageW, PostThreadMessageW, TranslateMessage, CHILDID_SELF, EVENT_OBJECT_CREATE, EVENT_OBJECT_SHOW,
    GA_ROOT, MSG, OBJID_WINDOW, PM_NOREMOVE, WINEVENT_OUTOFCONTEXT, WINEVENT_SKIPOWNPROCESS, WM_QUIT,
};

use crate::win::{descends_from, process_parents};

/// Window classes that mean "a console or terminal window appeared" (criterion of E1).
pub const CONSOLE_CLASSES: [&str; 3] = ["ConsoleWindowClass", "CASCADIA_HOSTING_WINDOW_CLASS", "PseudoConsoleWindow"];

const MAX_SAMPLES: usize = 100;

#[derive(Debug, Clone, Serialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WindowSample {
    pub event: &'static str,
    pub pid: u32,
    pub class: String,
    pub visible: bool,
    pub in_tree: bool,
}

#[derive(Debug, Clone, Default, Serialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WindowStats {
    /// Top-level windows created by processes of our tree (hidden ones included).
    pub created_in_tree: u64,
    /// Show events of top-level windows of our tree (a window may be hidden again before the check).
    pub show_events_in_tree: u64,
    /// Top-level windows of our tree that were visible when the detector looked (show event).
    pub shown_in_tree: u64,
    /// Console / terminal windows of our tree (E1 criterion: must stay 0).
    pub console_in_tree: u64,
    /// Console / terminal windows of any process while watching (noise from other programs is possible).
    pub console_any: u64,
    /// Creation events whose window was already gone when the detector looked at it.
    pub vanished: u64,
    pub samples: Vec<WindowSample>,
}

#[derive(Default)]
struct WatchState {
    roots: HashSet<u32>,
    known: HashSet<u32>,
    outside: HashSet<u32>,
    stats: WindowStats,
}

fn state() -> MutexGuard<'static, WatchState> {
    static STATE: OnceLock<Mutex<WatchState>> = OnceLock::new();
    STATE
        .get_or_init(|| Mutex::new(WatchState::default()))
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
}

/// Adds a root of our tree (called before ResumeThread, so no window can come first).
pub fn track(pid: u32) {
    let mut s = state();
    s.roots.insert(pid);
    s.known.insert(pid);
    s.outside.remove(&pid);
}

/// Counters back to zero; the tree is kept.
pub fn reset_stats() {
    let mut s = state();
    s.stats = WindowStats::default();
    s.outside.clear();
}

pub fn stats() -> WindowStats {
    state().stats.clone()
}

fn class_of(hwnd: HWND) -> Option<String> {
    let mut buffer = [0u16; 256];
    // SAFETY: the buffer is valid; a destroyed window gives 0.
    let len = unsafe { GetClassNameW(hwnd, &mut buffer) };
    if len <= 0 {
        None
    } else {
        Some(String::from_utf16_lossy(&buffer[..len as usize]))
    }
}

fn in_tree(s: &mut WatchState, pid: u32) -> bool {
    if s.known.contains(&pid) {
        return true;
    }
    if s.outside.contains(&pid) {
        return false;
    }
    let parents = process_parents().unwrap_or_default();
    let known = s.known.clone();
    let found = descends_from(pid, &|p| known.contains(&p), &parents);
    if found {
        s.known.insert(pid);
    } else {
        s.outside.insert(pid);
    }
    found
}

unsafe extern "system" fn on_event(
    _hook: HWINEVENTHOOK,
    event: u32,
    hwnd: HWND,
    id_object: i32,
    id_child: i32,
    _thread: u32,
    _time: u32,
) {
    if id_object != OBJID_WINDOW.0 || id_child != CHILDID_SELF as i32 || hwnd.is_invalid() {
        return;
    }
    let mut pid = 0u32;
    // SAFETY: plain query; a destroyed window gives thread id 0.
    let thread = unsafe { GetWindowThreadProcessId(hwnd, Some(&mut pid)) };
    if thread == 0 || pid == 0 {
        if event == EVENT_OBJECT_CREATE {
            state().stats.vanished += 1;
        }
        return;
    }
    // SAFETY: plain query.
    if unsafe { GetAncestor(hwnd, GA_ROOT) } != hwnd {
        return;
    }
    let class = class_of(hwnd).unwrap_or_default();
    // SAFETY: plain query.
    let visible = unsafe { IsWindowVisible(hwnd) }.as_bool();
    let console = CONSOLE_CLASSES.contains(&class.as_str());
    let mut s = state();
    let ours = in_tree(&mut s, pid);
    let name = if event == EVENT_OBJECT_CREATE { "create" } else { "show" };
    if ours {
        if event == EVENT_OBJECT_CREATE {
            s.stats.created_in_tree += 1;
        } else {
            s.stats.show_events_in_tree += 1;
            if visible {
                s.stats.shown_in_tree += 1;
            }
        }
        if console {
            s.stats.console_in_tree += 1;
        }
    }
    if console && event == EVENT_OBJECT_CREATE {
        s.stats.console_any += 1;
    }
    if (ours || console) && s.stats.samples.len() < MAX_SAMPLES {
        s.stats.samples.push(WindowSample {
            event: name,
            pid,
            class,
            visible,
            in_tree: ours,
        });
    }
}

/// The hook thread with its message loop; stops on drop.
pub struct WindowWatch {
    thread_id: u32,
    join: Option<JoinHandle<()>>,
}

impl WindowWatch {
    pub fn start() -> io::Result<WindowWatch> {
        let (tx, rx) = mpsc::channel::<Result<u32, String>>();
        let join = std::thread::Builder::new().name("window-watch".into()).spawn(move || {
            // SAFETY: the hook and the message loop live on this thread; the callback is a plain function.
            unsafe {
                let mut msg = MSG::default();
                // Creates the message queue before anyone posts WM_QUIT to it.
                let _ = PeekMessageW(&mut msg, None, 0, 0, PM_NOREMOVE);
                let hook = SetWinEventHook(
                    EVENT_OBJECT_CREATE,
                    EVENT_OBJECT_SHOW,
                    None,
                    Some(on_event),
                    0,
                    0,
                    WINEVENT_OUTOFCONTEXT | WINEVENT_SKIPOWNPROCESS,
                );
                if hook.is_invalid() {
                    let _ = tx.send(Err("SetWinEventHook failed".into()));
                    return;
                }
                let _ = tx.send(Ok(GetCurrentThreadId()));
                // 0 = WM_QUIT, -1 = error: both end the loop.
                while GetMessageW(&mut msg, None, 0, 0).0 > 0 {
                    let _ = TranslateMessage(&msg);
                    DispatchMessageW(&msg);
                }
                let _ = UnhookWinEvent(hook);
            }
        })?;
        match rx.recv() {
            Ok(Ok(thread_id)) => Ok(WindowWatch {
                thread_id,
                join: Some(join),
            }),
            Ok(Err(message)) => Err(io::Error::other(message)),
            Err(_) => Err(io::Error::other("window watch thread ended early")),
        }
    }
}

impl Drop for WindowWatch {
    fn drop(&mut self) {
        // SAFETY: the thread has a message queue (PeekMessageW above).
        let _ = unsafe { PostThreadMessageW(self.thread_id, WM_QUIT, WPARAM(0), LPARAM(0)) };
        if let Some(join) = self.join.take() {
            let _ = join.join();
        }
    }
}
