// The icon of the launcher by the clock and its menu. The core knows no language: the page sends the words (set_tray), and until it has
// done so there are a few English ones. What the menu says is counted out of plain values (`face`), and only what has changed is
// written to it: every such write goes through the thread of the window.
// That thread never waits for a lock of this file: what the menu does is done on threads of its own.

use std::collections::BTreeMap;
use std::sync::{Arc, Mutex, MutexGuard, OnceLock, PoisonError};
use std::time::Duration;

use serde::Deserialize;
use tauri::menu::{CheckMenuItem, Menu, MenuEvent, MenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIcon, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Manager, Wry};
use windows::core::PCWSTR;
use windows::Win32::Foundation::HWND;
use windows::Win32::UI::Shell::{
    Shell_NotifyIconW, NIF_ICON, NIF_INFO, NIF_TIP, NIIF_INFO, NIM_ADD, NIM_DELETE, NOTIFYICONDATAW,
};
use windows::Win32::UI::WindowsAndMessaging::{LoadIconW, IDI_INFORMATION};

use crate::project::{Inspector, ProjectState};
use crate::server_windows::{Server, ServerWindows, Servers, Shown};
use crate::verdict::{Action, World};
use crate::{show_main_window, MAIN_WINDOW};

const ICON_ID: &str = "launcher";
const OPEN: &str = "open";
const STATE: &str = "state";
const PLAY: &str = "play";
const GAME_WINDOW: &str = "game-window";
const LOGIN_WINDOW: &str = "login-window";
const STOP_MODELS: &str = "stop-models";
const CLOSE: &str = "close";
/// uID of the short-lived icon of the hint; the icon of the launcher itself belongs to Tauri.
const HINT_ID: u32 = 0x4C32;
/// The hint goes away with its icon.
const HINT_TIME: Duration = Duration::from_secs(10);

#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TrayWords {
    pub open: String,
    pub play: String,
    pub game_window: String,
    pub login_window: String,
    pub stop_models: String,
    pub close: String,
    pub tooltip: String,
    /// For a state that is not in `states`, and until the first check.
    pub unknown_state: String,
    /// By verdict.world as the page gets it.
    pub states: BTreeMap<String, String>,
}

impl Default for TrayWords {
    fn default() -> Self {
        Self {
            open: "Open the launcher".to_string(),
            play: "Play".to_string(),
            game_window: "Game server window".to_string(),
            login_window: "Login server window".to_string(),
            stop_models: "Stop the language models".to_string(),
            close: "Close the launcher".to_string(),
            tooltip: "L2 Single Player".to_string(),
            unknown_state: "The state of the world is not known yet".to_string(),
            states: BTreeMap::new(),
        }
    }
}

/// What the page says once, when the window goes to the icon for the first time.
#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
pub struct TrayHint {
    pub title: String,
    pub text: String,
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Line {
    pub text: String,
    pub enabled: bool,
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Tick {
    pub text: String,
    pub enabled: bool,
    pub ticked: bool,
}

/// Everything the icon and its menu say.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Face {
    pub tooltip: String,
    pub open: String,
    /// Never enabled: it is only read.
    pub state: String,
    pub play: Line,
    pub game: Tick,
    pub login: Tick,
    pub models: Line,
    pub close: String,
}

/// The name of a state as the page gets it.
pub fn key_of(world: World) -> Option<String> {
    serde_json::to_value(world).ok()?.as_str().map(str::to_string)
}

fn state_line<'a>(words: &'a TrayWords, world: Option<&str>) -> &'a str {
    world.and_then(|world| words.states.get(world)).unwrap_or(&words.unknown_state)
}

/// `world` - by `key_of`; None - nothing has been checked yet. `models_left` - the language models work without a world.
pub fn face(words: &TrayWords, world: Option<&str>, can_play: bool, models_left: bool, shown: Shown) -> Face {
    let tick = |text: &str, window: Option<bool>| Tick {
        text: text.to_string(),
        enabled: window.is_some(),
        ticked: window == Some(true),
    };
    Face {
        tooltip: words.tooltip.clone(),
        open: words.open.clone(),
        state: state_line(words, world).to_string(),
        play: Line { text: words.play.clone(), enabled: can_play },
        game: tick(&words.game_window, shown.game),
        login: tick(&words.login_window, shown.login),
        models: Line { text: words.stop_models.clone(), enabled: models_left },
        close: words.close.clone(),
    }
}

// ---------------------------------------------------------------------------------------------------------------------- the icon

struct Items {
    icon: TrayIcon<Wry>,
    open: MenuItem<Wry>,
    state: MenuItem<Wry>,
    play: MenuItem<Wry>,
    game: CheckMenuItem<Wry>,
    login: CheckMenuItem<Wry>,
    models: MenuItem<Wry>,
    close: MenuItem<Wry>,
}

impl Items {
    /// `old` - what the menu says now; None - not known, everything is written.
    fn paint(&self, old: Option<&Face>, new: &Face) -> tauri::Result<()> {
        let text = |item: &MenuItem<Wry>, was: Option<&String>, is: &String| match was == Some(is) {
            true => Ok(()),
            false => item.set_text(is),
        };
        let tick = |item: &CheckMenuItem<Wry>, was: Option<&Tick>, is: &Tick| {
            if was != Some(is) {
                item.set_text(&is.text)?;
                item.set_enabled(is.enabled)?;
                item.set_checked(is.ticked)?;
            }
            tauri::Result::Ok(())
        };
        if old.map(|old| &old.tooltip) != Some(&new.tooltip) {
            self.icon.set_tooltip(Some(&new.tooltip))?;
        }
        text(&self.open, old.map(|old| &old.open), &new.open)?;
        text(&self.state, old.map(|old| &old.state), &new.state)?;
        text(&self.close, old.map(|old| &old.close), &new.close)?;
        let line = |item: &MenuItem<Wry>, was: Option<&Line>, is: &Line| {
            if was != Some(is) {
                item.set_text(&is.text)?;
                item.set_enabled(is.enabled)?;
            }
            tauri::Result::Ok(())
        };
        line(&self.play, old.map(|old| &old.play), &new.play)?;
        line(&self.models, old.map(|old| &old.models), &new.models)?;
        tick(&self.game, old.map(|old| &old.game), &new.game)?;
        tick(&self.login, old.map(|old| &old.login), &new.login)
    }
}

/// What the menu is counted out of.
#[derive(Default)]
struct Known {
    words: TrayWords,
    world: Option<String>,
    can_play: bool,
    models_left: bool,
    shown: Shown,
}

#[derive(Default)]
pub struct Tray {
    /// Empty - Windows gave no icon.
    items: OnceLock<Items>,
    /// Held for a moment.
    known: Mutex<Known>,
    /// What the menu says now. Held while it is written, so never taken on the thread of the window.
    painted: Mutex<Option<Face>>,
    /// The HWND the icon of the hint hangs on; None - there is no hint. Held for one call of Windows, which waits for no thread of ours.
    hinted: Mutex<Option<isize>>,
}

fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}

impl Tray {
    pub fn is_there(&self) -> bool {
        self.items.get().is_some()
    }

    /// Not on the thread of the window.
    fn tell(&self, change: impl FnOnce(&mut Known)) {
        change(&mut lock(&self.known));
        self.paint(false);
    }

    /// `anew` - a click has changed the tick by itself: what was written last is not what is seen.
    fn paint(&self, anew: bool) {
        let Some(items) = self.items.get() else {
            return;
        };
        let mut painted = lock(&self.painted);
        let new = {
            let known = lock(&self.known);
            face(&known.words, known.world.as_deref(), known.can_play, known.models_left, known.shown)
        };
        let old = painted.take().filter(|_| !anew);
        if old.as_ref() != Some(&new) && items.paint(old.as_ref(), &new).is_err() {
            // Half written: the next time everything is written.
            return;
        }
        *painted = Some(new);
    }

    /// Every command below may wait for the thread of the window.
    pub fn say(&self, words: TrayWords) {
        self.tell(|known| known.words = words);
    }

    pub fn show_state(&self, state: &ProjectState) {
        self.tell(|known| {
            known.world = key_of(state.verdict.world);
            known.can_play = state.verdict.action == Some(Action::Play);
            known.models_left = state.models_left.is_some();
        });
    }

    pub fn show_windows(&self, shown: Shown) {
        self.tell(|known| known.shown = shown);
    }

    /// On the thread of the window, when the launcher closes: a dead icon stays by the clock until the mouse comes over it.
    pub fn take_away(&self) {
        if let Some(items) = self.items.get() {
            let _ = items.icon.set_visible(false);
        }
        self.take_hint();
    }

    fn take_hint(&self) {
        if let Some(window) = lock(&self.hinted).take() {
            // SAFETY: the structure names the icon and knows its size. The window itself may be gone already.
            let _ = unsafe { Shell_NotifyIconW(NIM_DELETE, &hint_icon(window)) };
        }
    }
}

/// "Play" of the menu. The page is not there to say why nothing has begun, so the window comes instead.
fn play(app: AppHandle<Wry>) {
    std::thread::spawn(move || {
        let answer = app.state::<Arc<Inspector>>().play();
        let begun = answer.as_ref().is_ok_and(|state| state.verdict.action == Some(Action::Play));
        if let Ok(state) = &answer {
            app.state::<Tray>().show_state(state);
        }
        if !begun {
            show_main_window(&app);
        }
    });
}

fn stop_models(app: AppHandle<Wry>) {
    std::thread::spawn(move || {
        let state = app.state::<Arc<Inspector>>().stop_models();
        app.state::<Tray>().show_state(&state);
    });
}

fn toggle(app: AppHandle<Wry>, server: Server) {
    std::thread::spawn(move || {
        if let Some(own) = app.state::<Arc<Inspector>>().own_processes() {
            app.state::<ServerWindows>().toggle(server, &Servers::of(&own));
        }
        // How the window stands is told by the next look at the windows, a moment later.
        app.state::<Tray>().paint(true);
    });
}

fn on_menu(app: &AppHandle<Wry>, event: MenuEvent) {
    match event.id().as_ref() {
        OPEN => show_main_window(app),
        PLAY => play(app.clone()),
        GAME_WINDOW => toggle(app.clone(), Server::Game),
        LOGIN_WINDOW => toggle(app.clone(), Server::Login),
        STOP_MODELS => stop_models(app.clone()),
        // As the cross: with a living world the page asks first.
        CLOSE => {
            if let Some(window) = app.get_webview_window(MAIN_WINDOW) {
                let _ = window.close();
            }
        }
        _ => {}
    }
}

/// Puts the icon by the clock. Without it the launcher works as well, only its window is minimized and not hidden.
pub fn build(app: &AppHandle<Wry>) -> tauri::Result<()> {
    let first = face(&TrayWords::default(), None, false, false, Shown::default());
    let item = |id: &str, text: &str, enabled: bool| MenuItem::with_id(app, id, text, enabled, None::<&str>);
    let tick = |id: &str, tick: &Tick| CheckMenuItem::with_id(app, id, &tick.text, tick.enabled, tick.ticked, None::<&str>);
    let open = item(OPEN, &first.open, true)?;
    let state = item(STATE, &first.state, false)?;
    let play = item(PLAY, &first.play.text, first.play.enabled)?;
    let game = tick(GAME_WINDOW, &first.game)?;
    let login = tick(LOGIN_WINDOW, &first.login)?;
    let models = item(STOP_MODELS, &first.models.text, first.models.enabled)?;
    let close = item(CLOSE, &first.close, true)?;
    let menu = Menu::with_items(app, &[&open, &state, &play, &game, &login, &models, &close])?;
    let picture = app.default_window_icon().cloned().ok_or_else(|| tauri::Error::AssetNotFound("the window icon".to_string()))?;
    let icon = TrayIconBuilder::with_id(ICON_ID)
        .icon(picture)
        .tooltip(&first.tooltip)
        .menu(&menu)
        .show_menu_on_left_click(false)
        .on_tray_icon_event(|icon, event| {
            if let TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } = event {
                show_main_window(icon.app_handle());
            }
        })
        .on_menu_event(on_menu)
        .build(app)?;
    // `painted` stays empty: the first word of anybody writes everything.
    let _ = app.state::<Tray>().items.set(Items { icon, open, state, play, game, login, models, close });
    Ok(())
}

// ---------------------------------------------------------------------------------------------------------------------- the hint

/// Cut to the place there is, with the zero at the end.
pub fn copy_wide(target: &mut [u16], text: &str) {
    let mut used = 0;
    for letter in text.chars() {
        // A letter of two units is not cut in the middle.
        if used + letter.len_utf16() >= target.len() {
            break;
        }
        used += letter.encode_utf16(&mut target[used..]).len();
    }
    target[used] = 0;
}

/// By what Windows knows the icon of the hint. `window` - the HWND of the launcher.
fn hint_icon(window: isize) -> NOTIFYICONDATAW {
    NOTIFYICONDATAW {
        cbSize: size_of::<NOTIFYICONDATAW>() as u32,
        hWnd: HWND(window as *mut core::ffi::c_void),
        uID: HINT_ID,
        ..Default::default()
    }
}

/// The icon of Tauri cannot speak, so the hint has an icon of its own for its few seconds.
fn hint(app: AppHandle<Wry>, window: isize, words: TrayHint) {
    std::thread::spawn(move || {
        let mut data = hint_icon(window);
        data.uFlags = NIF_ICON | NIF_TIP | NIF_INFO;
        data.dwInfoFlags = NIIF_INFO;
        // SAFETY: a shared picture of Windows itself: no module, nothing to free.
        if let Ok(icon) = unsafe { LoadIconW(None, PCWSTR(IDI_INFORMATION.0)) } {
            data.hIcon = icon;
        }
        copy_wide(&mut data.szTip, &words.title);
        copy_wide(&mut data.szInfoTitle, &words.title);
        copy_wide(&mut data.szInfo, &words.text);
        let tray = app.state::<Tray>();
        {
            let mut hinted = lock(&tray.hinted);
            // SAFETY: the structure is filled in and knows its size; Windows copies it.
            if !unsafe { Shell_NotifyIconW(NIM_ADD, &data) }.as_bool() {
                return;
            }
            *hinted = Some(window);
        }
        std::thread::sleep(HINT_TIME);
        tray.take_hint();
    });
}

/// Hides the window of the launcher; `words` - and says where it has gone. False - there is no icon: the window is only minimized.
pub fn hide_window(app: &AppHandle<Wry>, words: Option<TrayHint>) -> tauri::Result<bool> {
    let window = app.get_webview_window(MAIN_WINDOW).ok_or(tauri::Error::WindowNotFound)?;
    if !app.state::<Tray>().is_there() {
        // There would be nothing to bring it back by.
        window.minimize()?;
        return Ok(false);
    }
    window.hide()?;
    // The window has gone already: a hint that cannot be shown is no failure of that.
    if let (Some(words), Ok(handle)) = (words, window.hwnd()) {
        hint(app.clone(), handle.0 as isize, words);
    }
    Ok(true)
}
