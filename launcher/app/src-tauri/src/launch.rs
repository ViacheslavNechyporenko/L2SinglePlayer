// Starts the world and the game, opens folders and addresses. Nothing here ties them to the launcher: no job object, no pipes - they live on when it closes.

use std::ffi::OsStr;
use std::io;
use std::os::windows::ffi::OsStrExt;
use std::os::windows::process::CommandExt;
use std::path::Path;
use std::process::{Child, Command, Stdio};

use windows::core::{w, PCWSTR};
use windows::Win32::Foundation::{ERROR_CANCELLED, ERROR_ELEVATION_REQUIRED};
use windows::Win32::System::Com::{CoInitializeEx, CoUninitialize, COINIT_APARTMENTTHREADED, COINIT_DISABLE_OLE1DDE};
use windows::Win32::System::Threading::{CREATE_NEW_CONSOLE, CREATE_NO_WINDOW};
use windows::Win32::UI::Shell::ShellExecuteW;
use windows::Win32::UI::WindowsAndMessaging::SW_SHOWNORMAL;

use crate::client_plan::GAME;
use crate::voice_plan;
use crate::win;

/// Opens the windows of the language models, the login server and the game server.
const START_FILE: &str = "start_server.bat";
/// Written by step 02 of the setup wizard; the first one calls the other two.
pub const START_FILES: [&str; 3] = [START_FILE, r"run\login.bat", r"run\game.bat"];
/// ShellExecuteW returns more than this when it succeeds.
const SHELL_ERRORS: isize = 32;

/// The files without which the world cannot be started.
pub fn missing_files(root: &Path) -> Vec<&'static str> {
    START_FILES.into_iter().filter(|file| !root.join(file).is_file()).collect()
}

/// COM for the thread of the call, as ShellExecuteW asks for it.
pub struct Com(bool);

impl Com {
    pub fn start() -> Self {
        // SAFETY: an ordinary call; undone on drop in the same thread, and only when it succeeded.
        Self(unsafe { CoInitializeEx(None, COINIT_APARTMENTTHREADED | COINIT_DISABLE_OLE1DDE) }.is_ok())
    }
}

impl Drop for Com {
    fn drop(&mut self) {
        if self.0 {
            // SAFETY: pairs with the successful call in start().
            unsafe { CoUninitialize() };
        }
    }
}

/// The same as a double click in Explorer: a file starts in `folder`, a folder opens there, an address - in the browser.
pub fn open(target: &OsStr, folder: Option<&Path>) -> io::Result<()> {
    let wide = |text: &OsStr| text.encode_wide().chain([0]).collect::<Vec<u16>>();
    let (target, folder) = (wide(target), folder.map(|folder| wide(folder.as_os_str())));
    let folder = folder.as_ref().map_or(PCWSTR::null(), |folder| PCWSTR(folder.as_ptr()));
    let _com = Com::start();
    // SAFETY: both strings end with a zero and live until the call returns; no folder is a null.
    let code = unsafe { ShellExecuteW(None, w!("open"), PCWSTR(target.as_ptr()), PCWSTR::null(), folder, SW_SHOWNORMAL) };
    // Before the drop of `_com`: it may change the last error.
    let error = io::Error::last_os_error();
    let code = code.0 as isize;
    if code > SHELL_ERRORS {
        Ok(())
    } else if error.raw_os_error() == Some(0) {
        // The small codes of ShellExecuteW (2, 3, 5...) are those of Windows.
        Err(io::Error::from_raw_os_error(code as i32))
    } else {
        Err(error)
    }
}

/// Starts a program that asks for the administrator in its manifest without that question; only if Windows still insists, with it.
/// A player who then says no has changed his mind: this is no error.
pub fn run_as_invoker(program: &Path, folder: &Path) -> io::Result<()> {
    let is = |error: &io::Error, code: u32| error.raw_os_error() == Some(code as i32);
    match Command::new(program).current_dir(folder).env("__COMPAT_LAYER", "RunAsInvoker").spawn() {
        Ok(_) => Ok(()),
        Err(error) if is(&error, ERROR_ELEVATION_REQUIRED.0) => match open(program.as_os_str(), Some(folder)) {
            Err(error) if is(&error, ERROR_CANCELLED.0) => Ok(()),
            other => other,
        },
        Err(error) => Err(error),
    }
}

pub fn wake(root: &Path) -> io::Result<()> {
    open(root.join(START_FILE).as_os_str(), Some(root))
}

/// Starts one .bat of the folder without a window and does not wait for it. It lives on without the launcher, and its input is empty: a
/// `pause` at its end does not hold it. The quotes around the quotes are for cmd: it takes off the outer pair, and the path in the
/// inner one may have spaces and brackets.
pub fn start_hidden(root: &Path, file: &str) -> io::Result<()> {
    let path = root.join(file);
    // cmd itself starts well without the file, and nobody would hear that it found nothing.
    if !path.is_file() {
        return Err(io::ErrorKind::NotFound.into());
    }
    Command::new(win::system_folder()?.join("cmd.exe"))
        .raw_arg(format!(r#"/c ""{}"""#, path.display()))
        .current_dir(root)
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .creation_flags(CREATE_NO_WINDOW.0)
        .spawn()
        .map(|_| ())
}

/// Opens the start file of the voice helper in a window of its own, as a double click would, and tells how the file has ended. Its output is
/// that of the window; only its input is empty, so a `pause` does not hold it: the file waits so after a "no" to Windows, and the launcher
/// tells of that itself.
pub fn start_voice(root: &Path) -> io::Result<Child> {
    let path = root.join(voice_plan::START);
    if !path.is_file() {
        return Err(io::ErrorKind::NotFound.into());
    }
    Command::new(win::system_folder()?.join("cmd.exe"))
        .raw_arg(format!(r#"/c ""{}" <nul""#, path.display()))
        .current_dir(root)
        .creation_flags(CREATE_NEW_CONSOLE.0)
        .spawn()
}

pub fn play(root: &Path) -> io::Result<()> {
    let program = root.join(GAME);
    let folder = program.parent().unwrap_or(root);
    run_as_invoker(&program, folder)
}
