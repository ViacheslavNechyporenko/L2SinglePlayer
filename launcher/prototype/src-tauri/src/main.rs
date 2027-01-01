// L2SinglePlayer launcher prototype: window, tray (E3), window modes (E4), commands of the experiments E1-E6.
// Plan: launcher\docs\LAUNCHER_FOUNDATION_PLAN.md, section 5 (files 5.2, experiments 5.3), events 6.3.

// No console window behind the release build.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod launcher_core;
mod events;
mod experiments;
mod launch;
mod proc;
mod registry;
mod watch;
mod win;

#[cfg(test)]
mod tests;

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};

use serde_json::Value;
use tauri::menu::{Menu, MenuItem, PredefinedMenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{App, AppHandle, Manager, RunEvent, State, WebviewWindowBuilder, Window, WindowEvent, Wry};
use windows::core::PCWSTR;
use windows::Win32::Foundation::HWND;
use windows::Win32::UI::Shell::{Shell_NotifyIconW, NIF_ICON, NIF_INFO, NIF_TIP, NIIF_INFO, NIM_ADD, NIM_DELETE, NOTIFYICONDATAW};
use windows::Win32::UI::WindowsAndMessaging::{LoadIconW, IDI_INFORMATION};

use crate::launcher_core::{Core, Paths, Snapshot, WindowMode};
use crate::events::{args, LogLevel};
use crate::launch::{EchoOptions, FakeServerOptions, StepOptions};
use crate::registry::Ownership;
use crate::watch::windows::WindowWatch;

/// Label of the main window in tauri.conf.json.
const MAIN_WINDOW: &str = "main";
const TRAY_ID: &str = "main-tray";
const MENU_OPEN: &str = "open-launcher";
const MENU_GAME: &str = "open-game";
const MENU_STATUS: &str = "components";
const MENU_STOP_WORLD: &str = "stop-world";
const MENU_QUIT: &str = "quit";
/// uID of the short-lived notification icon (the tray icon itself belongs to Tauri).
const NOTE_ICON_ID: u32 = 0x4C32;

type CoreRef = Arc<Core>;

/// Keeps the window detector thread alive for the whole run.
struct WatchHolder(#[allow(dead_code)] Mutex<Option<WindowWatch>>);

static CREATING_WINDOW: AtomicBool = AtomicBool::new(false);

#[tauri::command]
fn snapshot(core: State<'_, CoreRef>) -> Snapshot {
    core.snapshot()
}

#[tauri::command]
fn start_echo(core: State<'_, CoreRef>, options: EchoOptions) -> Result<u64, String> {
    launch::start_echo(&core, options, "echo")
}

#[tauri::command]
fn start_fake_server(core: State<'_, CoreRef>, options: FakeServerOptions) -> Result<u64, String> {
    launch::start_fake_server(&core, options)
}

#[tauri::command]
fn start_step(core: State<'_, CoreRef>, options: StepOptions) -> Result<u64, String> {
    launch::start_step(&core, options)
}

#[tauri::command]
fn stop_process(core: State<'_, CoreRef>, id: u64) -> Result<(), String> {
    launch::stop_process(&core, id)
}

#[tauri::command]
fn answer_stop(core: State<'_, CoreRef>, id: u64, force: bool) -> Result<(), String> {
    launch::answer_stop(&core, id, force)
}

#[tauri::command]
fn run_e1(core: State<'_, CoreRef>, runs: u32, fake_server_gui: bool) -> Result<(), String> {
    if !(1..=200).contains(&runs) {
        return Err("runs must be 1..200".into());
    }
    if core.lock().e1.as_ref().is_some_and(|r| r.running) {
        return Err("E1 is already running".into());
    }
    let core = core.inner().clone();
    std::thread::spawn(move || {
        experiments::run_e1(&core, runs, fake_server_gui);
    });
    Ok(())
}

#[tauri::command]
fn run_e2(core: State<'_, CoreRef>) -> Result<(), String> {
    if core.lock().e2.as_ref().is_some_and(|r| r.running) {
        return Err("E2 is already running".into());
    }
    let core = core.inner().clone();
    std::thread::spawn(move || {
        experiments::run_e2(&core);
    });
    Ok(())
}

fn begin_quit(app: &AppHandle<Wry>) {
    let core = app.state::<CoreRef>().inner().clone();
    let handle = app.clone();
    std::thread::spawn(move || {
        launch::quit(&core, Box::new(move || handle.exit(0)));
    });
}

#[tauri::command]
fn quit_launcher(app: AppHandle<Wry>) {
    begin_quit(&app);
}

/// E4: hide the window, or hide it with the WebView destroyed (the window is created again on "open").
#[tauri::command]
async fn hide_window(app: AppHandle<Wry>, destroy: bool) -> Result<(), String> {
    let core = app.state::<CoreRef>().inner().clone();
    let window = app.get_webview_window(MAIN_WINDOW).ok_or("no main window")?;
    core.lock().window_mode = if destroy { WindowMode::Destroyed } else { WindowMode::Hidden };
    core.log(
        LogLevel::Info,
        "window",
        if destroy { "window.destroyed_webview" } else { "window.hidden" },
        args([]),
    );
    if destroy {
        window.destroy().map_err(|e| e.to_string())
    } else {
        window.hide().map_err(|e| e.to_string())
    }
}

/// Shows the main window; if the WebView was destroyed, builds it again from tauri.conf.json in a separate
/// thread (WebviewWindowBuilder deadlocks in event handlers on Windows: tauri webview_window.rs:113-116).
fn show_main_window(app: &AppHandle<Wry>) {
    let core = app.state::<CoreRef>().inner().clone();
    if let Some(window) = app.get_webview_window(MAIN_WINDOW) {
        let _ = window.unminimize();
        let _ = window.show();
        let _ = window.set_focus();
        core.lock().window_mode = WindowMode::Visible;
        return;
    }
    if CREATING_WINDOW.swap(true, Ordering::SeqCst) {
        return;
    }
    let app = app.clone();
    std::thread::spawn(move || {
        let config = app.config().app.windows.iter().find(|w| w.label == MAIN_WINDOW).cloned();
        let built = config
            .ok_or_else(|| "no main window in tauri.conf.json".to_string())
            .and_then(|c| WebviewWindowBuilder::from_config(&app, &c).map_err(|e| e.to_string()))
            .and_then(|b| b.build().map_err(|e| e.to_string()));
        match built {
            Ok(window) => {
                let _ = window.set_focus();
                core.lock().window_mode = WindowMode::Visible;
                core.log(LogLevel::Info, "window", "window.recreated", args([]));
            }
            Err(e) => core.log(LogLevel::Error, "window", "window.recreate_failed", args([("error", Value::from(e))])),
        }
        CREATING_WINDOW.store(false, Ordering::SeqCst);
    });
}

fn copy_wide(target: &mut [u16], text: &str) {
    let units: Vec<u16> = text.encode_utf16().take(target.len() - 1).collect();
    target[..units.len()].copy_from_slice(&units);
    target[units.len()] = 0;
}

/// First hide into the tray: a balloon (a toast on Windows 10 / 11) from a short-lived extra notify icon,
/// because the Tauri tray icon has no balloon API (tray-icon 0.27 has no NIF_INFO).
fn notify_hidden(hwnd: HWND) {
    let raw = hwnd.0 as isize;
    std::thread::spawn(move || {
        let hwnd = HWND(raw as *mut core::ffi::c_void);
        let mut data = NOTIFYICONDATAW {
            cbSize: std::mem::size_of::<NOTIFYICONDATAW>() as u32,
            hWnd: hwnd,
            uID: NOTE_ICON_ID,
            uFlags: NIF_ICON | NIF_TIP | NIF_INFO,
            dwInfoFlags: NIIF_INFO,
            ..Default::default()
        };
        // SAFETY: a shared system icon; no instance handle.
        if let Ok(icon) = unsafe { LoadIconW(None, PCWSTR(IDI_INFORMATION.0)) } {
            data.hIcon = icon;
        }
        copy_wide(&mut data.szTip, "L2SinglePlayer");
        copy_wide(&mut data.szInfoTitle, "Лаунчер работает в трее");
        copy_wide(&mut data.szInfo, "Мир запущен, поэтому окно скрыто, а не закрыто. Щёлкните значок в трее, чтобы открыть его.");
        // SAFETY: the structure is fully initialized and sized.
        unsafe {
            let _ = Shell_NotifyIconW(NIM_ADD, &data);
            std::thread::sleep(std::time::Duration::from_secs(10));
            let _ = Shell_NotifyIconW(NIM_DELETE, &data);
        }
    });
}

/// E4: the cross hides the window into the tray while the world (owned fake server) runs; otherwise it closes.
fn on_window_event(window: &Window<Wry>, event: &WindowEvent) {
    let WindowEvent::CloseRequested { api, .. } = event else {
        return;
    };
    let core = window.state::<CoreRef>().inner().clone();
    if core.lock().quitting || !core.world_running() {
        return;
    }
    api.prevent_close();
    let _ = window.hide();
    let first = {
        let mut s = core.lock();
        s.window_mode = WindowMode::Hidden;
        let first = !s.tray_notified;
        s.tray_notified = true;
        first
    };
    core.log(LogLevel::Info, "window", "window.hidden_to_tray", args([("firstTime", Value::from(first))]));
    if first {
        if let Ok(hwnd) = window.hwnd() {
            notify_hidden(hwnd);
        }
    }
}

fn stop_world(app: &AppHandle<Wry>) {
    let core = app.state::<CoreRef>().inner().clone();
    let servers: Vec<u64> = core
        .lock()
        .processes
        .iter()
        .filter(|p| p.component == "game_server" && p.ownership == Ownership::Owned && p.alive())
        .map(|p| p.id)
        .collect();
    if servers.is_empty() {
        core.log(LogLevel::Info, "tray", "world.not_running", args([]));
    }
    for id in servers {
        let _ = launch::stop_process(&core, id);
    }
}

fn show_components(app: &AppHandle<Wry>) {
    let core = app.state::<CoreRef>().inner().clone();
    let (alive, total) = {
        let s = core.lock();
        (s.processes.iter().filter(|p| p.alive()).count(), s.processes.len())
    };
    if let Some(tray) = app.tray_by_id(TRAY_ID) {
        let _ = tray.set_tooltip(Some(format!("L2SinglePlayer — процессов: {alive} живых из {total}")));
    }
    show_main_window(app);
}

fn build_tray(app: &App<Wry>) -> tauri::Result<()> {
    let open = MenuItem::with_id(app, MENU_OPEN, "Открыть лаунчер", true, None::<&str>)?;
    let game = MenuItem::with_id(app, MENU_GAME, "Открыть игру (заглушка)", true, None::<&str>)?;
    let status = MenuItem::with_id(app, MENU_STATUS, "Состояние компонентов", true, None::<&str>)?;
    let stop = MenuItem::with_id(app, MENU_STOP_WORLD, "Остановить мир", true, None::<&str>)?;
    let separator = PredefinedMenuItem::separator(app)?;
    let quit = MenuItem::with_id(app, MENU_QUIT, "Завершить и выйти", true, None::<&str>)?;
    let menu = Menu::with_items(app, &[&open, &game, &status, &stop, &separator, &quit])?;
    let icon = app
        .default_window_icon()
        .cloned()
        .ok_or_else(|| tauri::Error::AssetNotFound("default window icon".into()))?;
    TrayIconBuilder::with_id(TRAY_ID)
        .icon(icon)
        .tooltip("L2SinglePlayer — прототип лаунчера")
        .menu(&menu)
        .show_menu_on_left_click(false)
        .on_tray_icon_event(|tray, event| {
            if let TrayIconEvent::Click {
                button: MouseButton::Left,
                button_state: MouseButtonState::Up,
                ..
            } = event
            {
                show_main_window(tray.app_handle());
            }
        })
        .on_menu_event(|app, event| {
            let id = event.id().as_ref();
            let core = app.state::<CoreRef>().inner().clone();
            core.log(LogLevel::Info, "tray", "tray.menu", args([("item", Value::from(id))]));
            match id {
                MENU_OPEN => show_main_window(app),
                MENU_GAME => {
                    let options = EchoOptions {
                        lines: 3,
                        child: false,
                        hang: false,
                    };
                    let _ = launch::start_echo(&core, options, "client");
                }
                MENU_STATUS => show_components(app),
                MENU_STOP_WORLD => stop_world(app),
                MENU_QUIT => begin_quit(app),
                _ => {}
            }
        })
        .build(app)?;
    Ok(())
}

fn make_core() -> Result<CoreRef, String> {
    let exe = std::env::current_exe().map_err(|e| e.to_string())?;
    let folder = exe.parent().ok_or("exe has no folder")?.to_path_buf();
    let paths = Paths::discover(&folder)
        .or_else(|_| Paths::with_run(folder.clone(), folder.join("run").join("launcher")))
        .map_err(|e| e.to_string())?;
    Core::new(paths).map_err(|e| e.to_string())
}

fn main() {
    let core = make_core().expect("launcher prototype: core did not start");
    let watch = match WindowWatch::start() {
        Ok(watch) => Some(watch),
        Err(e) => {
            core.lock().watch_error = Some(e.to_string());
            None
        }
    };
    let app = tauri::Builder::default()
        // Must be the first plugin (plugin README): a second start hands over to the first one and exits.
        .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| {
            show_main_window(app);
        }))
        .manage(core.clone())
        .manage(WatchHolder(Mutex::new(watch)))
        .setup(|app| {
            build_tray(app)?;
            let core = app.state::<CoreRef>().inner().clone();
            let handle = app.handle().clone();
            core.set_attention(Box::new(move || show_main_window(&handle)));
            std::thread::spawn(move || launch::adopt(&core));
            Ok(())
        })
        .on_window_event(on_window_event)
        .invoke_handler(tauri::generate_handler![
            snapshot,
            start_echo,
            start_fake_server,
            start_step,
            stop_process,
            answer_stop,
            run_e1,
            run_e2,
            quit_launcher,
            hide_window
        ])
        .build(tauri::generate_context!())
        .expect("launcher prototype failed to build");
    app.run(|handle, event| {
        // Exit by user interaction (last window closed) is refused while the WebView was destroyed on purpose
        // (E4) or the world runs; quit_launcher exits with a code and passes.
        if let RunEvent::ExitRequested { code: None, api, .. } = &event {
            let core = handle.state::<CoreRef>().inner().clone();
            if core.lock().window_mode == WindowMode::Destroyed || core.world_running() {
                api.prevent_exit();
            }
        }
    });
}
