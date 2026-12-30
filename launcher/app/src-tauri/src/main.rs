// L2 Single Player launcher: the window, what is installed and what runs, the start of the world and of the game.
// The only files it writes itself are in setup\logs: the screens of the steps of the installation and of the update, 01_setup.log and
// launcher_step.log (setup_job.rs), and the record of that work for the next launcher, launcher_job.json (setup_record.rs). Its
// connections are to 127.0.0.1: to the language models (health.rs) and to the web server of the
// game server of this folder for the settings of the bots, the state of the world and the actions on it (local_http.rs, module_api.rs,
// world_action.rs). Four questions leave this computer, all to the main repository on GitHub. Two by git (update_check.rs): the last
// commit of the branch of this folder, when the page asks for it, and the names of the files of that branch, before an update of a folder
// with a database of its own; the latter keeps a repository in setup\tmp\launcher_look for its few seconds. And two by the curl.exe of
// Windows (github.rs): the list of the releases, for a new version of the launcher itself (launcher_release.rs; it never downloads one), and
// the file VERSION of the channels "main" and "stage", for a folder from an archive, which knows no commit, and for a folder that is to go
// to another channel (project_version.rs).
// It starts the world in one of two ways: the start file of the server with its windows (launch.rs), or the parts of that file one by one
// without any window (hidden_start.rs) - the database of the game folder, the start files of the language models, of the login server and
// of the game server; they do not depend on the launcher and live on without it.
// It starts the game, opens folders and addresses (launch.rs), and runs steps of the setup without a
// window (hidden_step.rs): the memory of the game server, the rates, the slots of the bot AI model, the start and the stop of the database
// of the game folder, the report on the bots, the switch of the bot AI models - 34; for the installation - 01, 32, 02, 09, 06 or 36, 08,
// 37 and 25, for the update - 23 (setup_plan.rs); for the repairs - 35, 32, 02, 01 and 09 (repair_plan.rs); for the folder of the game the player
// has already - 37 (client_plan.rs); for the rights of the administrator of the world - 38, by a press alone (admin_rights.rs). These steps
// download what they need themselves.
// One step runs with the rights of the administrator, and Windows asks the player for them: 03, the line in the file hosts that lets the
// game into the server of this computer (client_entry.rs).
// It opens the start file of the voice helper in a window of its own (voice_helper.rs): that file asks for the rights of the administrator
// itself, and the launcher neither sees nor ends what works with them.
// For a database that is a service of Windows it opens the windows of steps 02 and 02a: they ask for its password, the launcher never.
// It ends processes, and only of this folder of the game (folder_processes.rs, sleep.rs): when the player puts the world to sleep and
// the game server has ended by itself - the login server, the language models and the windows of their start files; the same when the game
// server has ended without the launcher and the windows are hidden (world_end.rs); the game server itself - only when it did not end and
// the player answered so; the language models alone - by a button, when the world sleeps (project_models.rs). The database and its
// watchman are never among them. And a download beside the server that the player has stopped: the step this launcher or the one before it
// has started, with all that has come of it, and no other (step_tree.rs).
// When it closes while the world lives with hidden windows, it leaves a guard: this program once more, without a window. It waits for the
// end of the servers of this folder, ends the language models of the folder and goes (guard.rs).
// Of the windows of other programs it touches only the main windows and the splash screens of the servers of this folder: it hides them,
// shows them again and brings them forward (server_windows.rs); no window is closed and nothing is pressed in it. When the launcher
// closes, the hidden ones go to the taskbar.
// It has an icon by the clock with a menu (tray.rs); its own window can be hidden there.

// No console window behind the release build.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod admin_rights;
mod at_work;
mod author_settings;
mod client_entry;
mod client_plan;
mod client_windows;
mod closing;
mod fit;
mod folder_processes;
mod geodata_source;
mod github;
mod guard;
mod health;
mod hidden_start;
mod hidden_step;
mod job_end;
mod job_lock;
mod launch;
mod launcher_contract;
mod launcher_release;
mod links;
mod llm_slots;
mod llm_switch;
mod local_db;
mod local_http;
mod memory;
mod module_api;
mod outside;
mod pages;
mod population;
mod project;
mod project_client;
mod project_git;
mod project_models;
mod project_settings;
mod project_setup;
mod project_version;
mod repair_plan;
mod report;
mod root;
mod running;
mod server_memory;
mod server_rates;
mod server_windows;
mod setup_job;
mod setup_phases;
mod setup_plan;
mod setup_progress;
mod setup_record;
mod setup_view;
mod sleep;
mod sleep_view;
mod sleeper;
mod state;
mod step_lock;
mod step_tree;
mod step_words;
mod strangers;
mod takeover;
mod text;
mod tray;
mod update_check;
mod verdict;
mod video_card;
mod voice_helper;
mod voice_plan;
mod wake;
mod win;
mod win_memory;
mod world_action;
mod world_end;
mod world_part;

#[cfg(test)]
mod tests;

use std::collections::BTreeMap;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::{Duration, Instant};

use tauri::{AppHandle, Emitter, Manager, RunEvent, State, WindowEvent, Wry};

use crate::author_settings::{AuthorSettings, SettingAnswer};
use crate::closing::{Question, QUESTION_EVENT};
use crate::hidden_step::StepFailure;
use crate::launcher_release::LauncherAnswer;
use crate::outside::Windows;
use crate::pages::Page;
use crate::population::Waves;
use crate::project::{Inspector, ProjectState};
use crate::repair_plan::{DatabaseWindow, Work};
use crate::server_windows::{ServerWindows, Servers, Shown};
use crate::tray::{Tray, TrayHint, TrayWords};
use crate::update_check::UpdateAnswer;
use crate::world_action::ActionAnswer;

/// Label of the main window in tauri.conf.json.
const MAIN_WINDOW: &str = "main";
/// How often a world that falls asleep is looked after without the page.
const LOOK_AFTER: Duration = Duration::from_secs(1);
/// How often the windows of the servers are looked at, and how often the list of processes is asked whose they are.
const WINDOWS_LOOK: Duration = Duration::from_millis(250);
const SERVERS_LOOK: Duration = Duration::from_secs(1);
/// How often the menu by the clock learns the state of the world while the page rests.
const TRAY_LOOK: Duration = Duration::from_secs(10);
/// A launcher that closes in the middle of a start without windows waits no longer than this for the rest of the start.
const START_ENDS: Duration = Duration::from_secs(60);

/// Away from the thread of the window: a check may read many files, a step may take minutes.
async fn aside<T: Send + 'static>(
    inspector: State<'_, Arc<Inspector>>,
    work: impl FnOnce(&Inspector) -> T + Send + 'static,
) -> Result<T, String> {
    let inspector = inspector.inner().clone();
    tauri::async_runtime::spawn_blocking(move || work(&inspector)).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn project_state(app: AppHandle<Wry>, inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    let look = move |inspector: &Inspector| {
        let state = inspector.inspect();
        app.state::<Tray>().show_state(&state);
        state
    };
    aside(inspector, look).await
}

/// `show_windows` - the servers and the models open their windows, as by a double click on the start file. Without them the answer comes
/// before everything is started; what did not start is in `startTrouble` of the next checks.
#[tauri::command]
async fn wake_world(
    inspector: State<'_, Arc<Inspector>>,
    anyway: bool,
    show_windows: bool,
) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.wake_world(anyway, show_windows)).await?
}

/// The words of the menu by the clock, and whether the player wants to see the windows of the servers.
#[tauri::command]
async fn set_tray(
    app: AppHandle<Wry>,
    inspector: State<'_, Arc<Inspector>>,
    words: TrayWords,
    show_server_windows: bool,
) -> Result<(), String> {
    let tell = move |_: &Inspector| {
        app.state::<ServerWindows>().set_mode(show_server_windows);
        app.state::<Tray>().say(words);
    };
    aside(inspector, tell).await
}

/// The window goes to the icon by the clock. `hint` - said there. The answer: true - it is there; false - there is no icon, so the window
/// was minimized as usual and nothing was said.
#[tauri::command]
async fn hide_to_tray(
    app: AppHandle<Wry>,
    inspector: State<'_, Arc<Inspector>>,
    hint: Option<TrayHint>,
) -> Result<bool, String> {
    aside(inspector, move |_| tray::hide_window(&app, hint)).await?.map_err(|error| error.to_string())
}

#[tauri::command]
async fn play(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::play).await?
}

#[tauri::command]
async fn set_server_memory(inspector: State<'_, Arc<Inspector>>, variant: usize) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.set_server_memory(variant)).await?
}

#[tauri::command]
async fn undo_server_memory(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::undo_server_memory).await?
}

/// The numbers for the file of rates by their keys. Err - one of them is not a key of the list or not a plain number.
#[tauri::command]
async fn set_server_rates(
    inspector: State<'_, Arc<Inspector>>,
    values: BTreeMap<String, String>,
) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.set_server_rates(&values)).await?
}

#[tauri::command]
async fn undo_server_rates(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::undo_server_rates).await?
}

#[tauri::command]
async fn set_llm_slots(inspector: State<'_, Arc<Inspector>>, slots: u32) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.set_llm_slots(slots)).await?
}

#[tauri::command]
async fn stop_database(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::stop_database).await?
}

#[tauri::command]
async fn open_page(inspector: State<'_, Arc<Inspector>>, page: Page) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.open_page(page)).await?
}

#[tauri::command]
async fn open_logs(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::open_logs).await?
}

#[tauri::command]
async fn make_report(inspector: State<'_, Arc<Inspector>>) -> Result<Option<StepFailure>, String> {
    aside(inspector, Inspector::make_report).await
}

/// The settings of the bots: from the server of the world, or read from life.ini when the world sleeps.
#[tauri::command]
async fn author_settings(inspector: State<'_, Arc<Inspector>>) -> Result<AuthorSettings, String> {
    aside(inspector, Inspector::author_settings).await
}

/// One key on a live world. Err - the key is not one of the list or the value is not one line (the code of the reason, the page
/// has the words): nothing was sent.
#[tauri::command]
async fn set_author_setting(
    inspector: State<'_, Arc<Inspector>>,
    key: String,
    value: String,
) -> Result<SettingAnswer, String> {
    aside(inspector, move |inspector| inspector.set_author_setting(&key, &value)).await?
}

/// One action of the closed list on a live world (world_action.rs). It comes as plain JSON: what is not understood must not be told
/// in an error, it may hold the key of the cloud. Err - the code of the reason, nothing was sent.
#[tauri::command]
async fn world_action(inspector: State<'_, Arc<Inspector>>, action: serde_json::Value) -> Result<ActionAnswer, String> {
    aside(inspector, move |inspector| inspector.world_action(action)).await?
}

/// "Put the world to sleep"; `close` - and close the launcher when it sleeps. What stood in the way is in the answer (`sleep.refusal`),
/// as with the four below.
#[tauri::command]
async fn sleep_world(inspector: State<'_, Arc<Inspector>>, close: bool) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.sleep_world(close)).await
}

#[tauri::command]
async fn restart_world(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::restart_world).await
}

#[tauri::command]
async fn cancel_world_stop(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::cancel_world_stop).await
}

#[tauri::command]
async fn answer_stuck(inspector: State<'_, Arc<Inspector>>, force: bool) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.answer_stuck(force)).await
}

#[tauri::command]
async fn keep_launcher_open(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::keep_launcher_open).await
}

/// Ends the language models that work though the world sleeps (`modelsLeft`). While the world needs them nothing is ended.
#[tauri::command]
async fn stop_models(app: AppHandle<Wry>, inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    let stop = move |inspector: &Inspector| {
        let state = inspector.stop_models();
        app.state::<Tray>().show_state(&state);
        state
    };
    aside(inspector, stop).await
}

/// Whether the bot AI models start with the world, from its next start on.
#[tauri::command]
async fn use_llm(inspector: State<'_, Arc<Inspector>>, on: bool) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.use_llm(on)).await
}

/// Sets up what is missing. The answer comes at once: the work goes on by itself and is seen in `setup.job` of every check. `sleep` -
/// the player agrees to put the world to sleep first; `llm`, `client`, `voice` - and the bot AI model, the game and the voice after it. Not
/// begun - `stepFailure` says why.
#[tauri::command]
async fn install_server(
    inspector: State<'_, Arc<Inspector>>,
    sleep: bool,
    llm: bool,
    client: bool,
    voice: bool,
    population: Option<Waves>,
) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.install_server(sleep, llm, client, voice, population)).await
}

/// The bot AI model, and what else was asked for after it, in the same way.
#[tauri::command]
async fn install_llm(inspector: State<'_, Arc<Inspector>>, client: bool, voice: bool) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.install_llm(client, voice)).await
}

/// The game, and the voice after it when both were asked for, in the same way.
#[tauri::command]
async fn install_client(inspector: State<'_, Arc<Inspector>>, voice: bool) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.install_client(voice)).await
}

/// The voice alone, in the same way.
#[tauri::command]
async fn install_voice(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::install_voice).await
}

/// Stops the download that goes on beside the server. The answer comes at once: `setup.job.stopping` until it has gone, then `setup.last`
/// says that it was stopped. `close` - and the launcher closes itself then.
#[tauri::command]
async fn stop_loading(inspector: State<'_, Arc<Inspector>>, close: bool) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.stop_loading(close)).await
}

/// Opens the window of the voice helper; Windows asks the player for the rights. What came of it is in `voice.helper` of every check.
#[tauri::command]
async fn start_voice(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::start_voice).await
}

#[tauri::command]
async fn open_companion_guide(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::open_companion_guide).await?
}

/// Asks the database for the characters of the player. The answer of these three comes at once: how it goes is in `admins` of every check.
#[tauri::command]
async fn list_characters(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::list_characters).await
}

/// The bots of the world by an order: `first` of them at once, the others in waves of 1 to `wave`, about `pause` minutes apart.
#[tauri::command]
async fn order_population(
    inspector: State<'_, Arc<Inspector>>,
    bots: u32,
    first: u32,
    wave: u32,
    pause: u32,
) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.order_population(Waves { bots, first, wave, pause })).await
}

/// No new bots: the order is cancelled, or the bots that are still to come do not.
#[tauri::command]
async fn cancel_population(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, |inspector| inspector.cancel_population()).await
}

/// `name` - one of the last list.
#[tauri::command]
async fn give_rights(inspector: State<'_, Arc<Inspector>>, name: String) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.give_rights(name)).await
}

#[tauri::command]
async fn take_rights(inspector: State<'_, Arc<Inspector>>, name: String) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.take_rights(name)).await
}

/// Asks the player for the folder of the game he has and makes the project use it. Nothing of the page is told where it is.
#[tauri::command]
async fn use_own_client(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::use_own_client).await?
}

/// The files of the game of the player become his own again, and the project does not use it any more.
#[tauri::command]
async fn forget_client(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::forget_client).await
}

/// Windows asks the player for the rights to let the game in. The answer comes at once, and what he has said is seen in `client.entry`.
#[tauri::command]
async fn allow_entry(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::allow_entry).await
}

/// The same for the update. `channel` - "main" or "stage", only for a folder from a ZIP. Err "notAChannel" - any other word.
#[tauri::command]
async fn update_project(
    inspector: State<'_, Arc<Inspector>>,
    sleep: bool,
    channel: Option<String>,
) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.update_project(sleep, channel.as_deref())).await?
}

/// The same for the way to another channel, "main" or "stage", of a folder that is on one. Err "notAChannel" - any other word.
#[tauri::command]
async fn switch_channel(inspector: State<'_, Arc<Inspector>>, sleep: bool, channel: String) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.switch_channel(sleep, &channel)).await?
}

/// "Repair": one work of the closed list, in the same way as the installation. The world has to sleep already.
#[tauri::command]
async fn repair_server(inspector: State<'_, Arc<Inspector>>, work: Work) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.repair_server(work)).await
}

/// One of the two windows for a database that is a service of Windows.
#[tauri::command]
async fn open_database_window(inspector: State<'_, Arc<Inspector>>, window: DatabaseWindow) -> Result<ProjectState, String> {
    aside(inspector, move |inspector| inspector.open_database_window(window)).await?
}

#[tauri::command]
async fn check_update(inspector: State<'_, Arc<Inspector>>) -> Result<UpdateAnswer, String> {
    aside(inspector, Inspector::check_update).await
}

/// The numbers of the channels, before the player goes to another one.
#[tauri::command]
async fn check_channels(inspector: State<'_, Arc<Inspector>>) -> Result<UpdateAnswer, String> {
    aside(inspector, Inspector::check_channels).await
}

/// Whether the launcher itself has a newer version (launcher_release.rs).
#[tauri::command]
async fn check_launcher(inspector: State<'_, Arc<Inspector>>) -> Result<LauncherAnswer, String> {
    aside(inspector, Inspector::check_launcher).await
}

/// Its page on GitHub, in the browser. Err "notAVersion" - any word that is not the number of a version.
#[tauri::command]
async fn open_launcher_page(inspector: State<'_, Arc<Inspector>>, version: String) -> Result<(), String> {
    aside(inspector, move |inspector| inspector.open_launcher_page(&version)).await?
}

/// A page of the web from about.json, in the browser. Err "notALink" - no such id.
#[tauri::command]
async fn open_link(inspector: State<'_, Arc<Inspector>>, id: String) -> Result<(), String> {
    aside(inspector, move |inspector| inspector.open_link(&id)).await?
}

#[tauri::command]
async fn open_setup_log(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::open_setup_log).await?
}

#[tauri::command]
async fn open_geodata_folder(inspector: State<'_, Arc<Inspector>>) -> Result<ProjectState, String> {
    aside(inspector, Inspector::open_geodata_folder).await?
}

/// Lives as long as the launcher. A world that falls asleep must reach its end also when the page of a hidden window rests.
fn look_after_the_sleep(app: AppHandle<Wry>) {
    std::thread::spawn(move || loop {
        std::thread::sleep(LOOK_AFTER);
        if app.state::<Arc<Inspector>>().look_after_the_sleep() {
            if let Some(window) = app.get_webview_window(MAIN_WINDOW) {
                let _ = window.destroy();
            }
        }
    });
}

/// Hides the windows of the servers or gives them back, and tells the menu by the clock how they stand. The same list of processes shows
/// the end of a world nobody has put to sleep here. Lives as long as the launcher.
fn look_after_the_windows(app: AppHandle<Wry>) {
    std::thread::spawn(move || {
        let mut servers: Option<Servers> = None;
        let mut asked: Option<Instant> = None;
        loop {
            std::thread::sleep(WINDOWS_LOOK);
            if asked.is_none_or(|asked| asked.elapsed() >= SERVERS_LOOK) {
                let inspector = app.state::<Arc<Inspector>>();
                let own = inspector.own_processes();
                servers = own.as_ref().map(Servers::of);
                asked = Some(Instant::now());
                inspector.follow_the_world(own, app.state::<ServerWindows>().hides());
            }
            let shown = match &servers {
                Some(servers) => app.state::<ServerWindows>().look(servers),
                None => Some(Shown::default()),
            };
            if let Some(shown) = shown {
                app.state::<Tray>().show_windows(shown);
            }
        }
    });
}

/// The page of a hidden window rests, and the menu by the clock would keep an old state. Apart from the windows: a check may be slow.
fn look_after_the_tray(app: AppHandle<Wry>) {
    std::thread::spawn(move || loop {
        std::thread::sleep(TRAY_LOOK);
        let rests = app.get_webview_window(MAIN_WINDOW).is_some_and(|window| {
            window.is_visible().is_ok_and(|visible| !visible) || window.is_minimized().unwrap_or(false)
        });
        if rests {
            let state = app.state::<Arc<Inspector>>().inspect();
            app.state::<Tray>().show_state(&state);
        }
    });
}

/// The last thing the launcher does, whatever has closed it: the world lives on, whole and with windows it can be stopped by. The models
/// have none, so the guard stays for them.
fn leave(app: &AppHandle<Wry>) {
    app.state::<Tray>().take_away();
    let inspector = app.state::<Arc<Inspector>>();
    inspector.finish_the_start(START_ENDS);
    if let Some(own) = inspector.own_processes() {
        let windows = app.state::<ServerWindows>();
        let hides = windows.hides();
        windows.leave(&Servers::of(&own));
        inspector.leave_a_guard(hides, &own);
    }
}

/// Brings the window back also from the icon by the clock.
fn show_main_window(app: &AppHandle<Wry>) {
    if let Some(window) = app.get_webview_window(MAIN_WINDOW) {
        let _ = window.unminimize();
        let _ = window.show();
        let _ = window.set_focus();
    }
}

fn exe_folder() -> PathBuf {
    std::env::current_exe().ok().and_then(|exe| exe.parent().map(Path::to_path_buf)).unwrap_or_default()
}

fn main() {
    let given_root = root::root_argument(std::env::args_os().skip(1));
    // Before anything of the window: a second launcher hands over to the first one, and the guard is not a launcher.
    if guard::is_asked(std::env::args_os().skip(1)) {
        if let Some(root) = given_root {
            guard::run(&root);
        }
        return;
    }
    tauri::Builder::default()
        // Must be the first plugin (plugin README): a second start hands over to the first one and exits.
        .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| show_main_window(app)))
        .manage(Arc::new(Inspector::new(env!("CARGO_PKG_VERSION"), given_root, exe_folder(), Windows)))
        .manage(fit::Asked::default())
        .manage(Question::default())
        .manage(ServerWindows::default())
        .manage(Tray::default())
        .setup(|app| {
            look_after_the_sleep(app.handle().clone());
            // Without the icon the launcher is as good as before it had one.
            let _ = tray::build(app.handle());
            look_after_the_windows(app.handle().clone());
            look_after_the_tray(app.handle().clone());
            Ok(())
        })
        .on_window_event(|window, event| match event {
            WindowEvent::Resized(_) | WindowEvent::Moved(_) => {
                let _ = fit::refit(window);
            }
            // The cross, Alt + F4 and the taskbar alike.
            WindowEvent::CloseRequested { api, .. } => {
                let app = window.app_handle();
                let world_lives = || app.state::<Arc<Inspector>>().world_lives();
                if !app.state::<Question>().may_close(Instant::now(), world_lives) {
                    api.prevent_close();
                    show_main_window(app);
                    let _ = app.emit(QUESTION_EVENT, ());
                }
            }
            _ => {}
        })
        .invoke_handler(tauri::generate_handler![
            project_state,
            wake_world,
            set_tray,
            hide_to_tray,
            play,
            set_server_memory,
            undo_server_memory,
            set_server_rates,
            undo_server_rates,
            set_llm_slots,
            use_llm,
            stop_database,
            open_page,
            open_logs,
            make_report,
            author_settings,
            set_author_setting,
            world_action,
            sleep_world,
            restart_world,
            cancel_world_stop,
            answer_stuck,
            keep_launcher_open,
            stop_models,
            install_server,
            install_llm,
            install_client,
            install_voice,
            stop_loading,
            order_population,
            cancel_population,
            start_voice,
            open_companion_guide,
            list_characters,
            give_rights,
            take_rights,
            use_own_client,
            forget_client,
            allow_entry,
            update_project,
            switch_channel,
            repair_server,
            open_database_window,
            check_update,
            check_channels,
            check_launcher,
            open_launcher_page,
            open_link,
            open_setup_log,
            open_geodata_folder,
            closing::stay,
            closing::close_launcher,
            fit::fit_window
        ])
        .build(tauri::generate_context!())
        .expect("the launcher window did not start")
        .run(|app, event| {
            if let RunEvent::Exit = event {
                leave(app);
            }
        });
}
