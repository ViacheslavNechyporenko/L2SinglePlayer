// What the game needs of Windows and no crate of its own does: the window that asks for a folder, a step with the rights of the
// administrator, the free space of a disk.

use std::ffi::OsStr;
use std::io;
use std::os::windows::ffi::OsStrExt;
use std::os::windows::io::{AsRawHandle, FromRawHandle, OwnedHandle};
use std::path::{Path, PathBuf};

use windows::core::{w, PCWSTR};
use windows::Win32::Foundation::{ERROR_CANCELLED, HANDLE, HWND, WAIT_OBJECT_0, WAIT_TIMEOUT};
use windows::Win32::Storage::FileSystem::GetDiskFreeSpaceExW;
use windows::Win32::System::Com::{CoCreateInstance, CoTaskMemFree, CLSCTX_INPROC_SERVER};
use windows::Win32::System::Threading::{GetExitCodeProcess, WaitForSingleObject, INFINITE};
use windows::Win32::UI::Shell::{
    FileOpenDialog, IFileOpenDialog, IsUserAnAdmin, ShellExecuteExW, FOS_FORCEFILESYSTEM, FOS_NOCHANGEDIR, FOS_PATHMUSTEXIST, FOS_PICKFOLDERS,
    SEE_MASK_FLAG_NO_UI, SEE_MASK_NOASYNC, SEE_MASK_NOCLOSEPROCESS, SHELLEXECUTEINFOW, SIGDN_FILESYSPATH,
};
use windows::Win32::UI::WindowsAndMessaging::{GetForegroundWindow, GetWindowThreadProcessId, SW_HIDE};

use crate::hidden_step::{End, Step, POWERSHELL};
use crate::launch::Com;
use crate::win;

fn wide(text: &OsStr) -> Vec<u16> {
    text.encode_wide().chain([0]).collect()
}

/// The window of the launcher, while the player looks at it: the questions of Windows come over it. None - he looks at something else.
fn our_window() -> Option<HWND> {
    // SAFETY: an ordinary call.
    let window = unsafe { GetForegroundWindow() };
    let mut pid = 0u32;
    // SAFETY: `pid` is writable; a window that is there no more gives no pid.
    unsafe { GetWindowThreadProcessId(window, Some(&mut pid)) };
    (!window.is_invalid() && pid == std::process::id()).then_some(window)
}

/// This program works with the rights of the administrator already: what it starts has them too, and nobody is asked.
pub fn is_administrator() -> bool {
    // SAFETY: an ordinary call.
    unsafe { IsUserAnAdmin() }.as_bool()
}

/// The window of Windows itself that asks for a folder. None - the player has changed his mind.
pub fn pick_folder() -> io::Result<Option<PathBuf>> {
    let _com = Com::start();
    // SAFETY: COM is started in this thread, and every pointer is of the object that has just been made.
    unsafe {
        let dialog: IFileOpenDialog = CoCreateInstance(&FileOpenDialog, None, CLSCTX_INPROC_SERVER)?;
        dialog.SetOptions(dialog.GetOptions()? | FOS_PICKFOLDERS | FOS_FORCEFILESYSTEM | FOS_NOCHANGEDIR | FOS_PATHMUSTEXIST)?;
        match dialog.Show(our_window()) {
            Err(error) if error.code() == ERROR_CANCELLED.to_hresult() => return Ok(None),
            other => other?,
        }
        let name = dialog.GetResult()?.GetDisplayName(SIGDN_FILESYSPATH)?;
        let path = name.to_string();
        CoTaskMemFree(Some(name.as_ptr().cast()));
        path.map(|path| Some(path.into())).map_err(|error| io::Error::new(io::ErrorKind::InvalidData, error))
    }
}

/// Runs a step without a window and with the rights of the administrator: Windows asks the player for them. Err that `is_refusal` - he
/// said no. The step takes no arguments. One that takes longer than its limit goes on, for only the administrator could stop it: `late` is
/// told, and the wait goes on too.
pub fn run_as_administrator(root: &Path, step: &Step, late: &dyn Fn()) -> io::Result<End> {
    let program = wide(win::system_folder()?.join(POWERSHELL).as_os_str());
    let line = format!(r#"-NoProfile -ExecutionPolicy Bypass -File "{}""#, root.join(step.file).display());
    let (line, folder) = (wide(line.as_ref()), wide(root.as_os_str()));
    let mut info = SHELLEXECUTEINFOW {
        cbSize: size_of::<SHELLEXECUTEINFOW>() as u32,
        fMask: SEE_MASK_NOCLOSEPROCESS | SEE_MASK_NOASYNC | SEE_MASK_FLAG_NO_UI,
        hwnd: our_window().unwrap_or_default(),
        lpVerb: w!("runas"),
        lpFile: PCWSTR(program.as_ptr()),
        lpParameters: PCWSTR(line.as_ptr()),
        lpDirectory: PCWSTR(folder.as_ptr()),
        nShow: SW_HIDE.0,
        ..Default::default()
    };
    let _com = Com::start();
    // SAFETY: the strings end with a zero and live until the call returns, and the size of the structure is told in it.
    unsafe { ShellExecuteExW(&mut info) }.map_err(|error| of_windows(&error))?;
    if info.hProcess.is_invalid() {
        return Err(io::Error::other("no process"));
    }
    // SAFETY: the call has given the handle to us, and nobody else closes it.
    let process = unsafe { OwnedHandle::from_raw_handle(info.hProcess.0) };
    let process = HANDLE(process.as_raw_handle());
    if !is_gone(process, u32::try_from(step.limit.as_millis()).unwrap_or(INFINITE - 1))? {
        late();
        is_gone(process, INFINITE)?;
    }
    let mut code = 0u32;
    // SAFETY: the handle is open while its owner lives, and `code` is writable.
    unsafe { GetExitCodeProcess(process, &mut code) }?;
    Ok(End::Code(code as i32))
}

/// The number of Windows itself inside of an error of COM.
fn of_windows(error: &windows::core::Error) -> io::Error {
    /// The upper half of the codes that carry one.
    const WINDOWS: u32 = 0x8007;
    let code = error.code().0 as u32;
    if code >> 16 == WINDOWS {
        io::Error::from_raw_os_error((code & 0xFFFF) as i32)
    } else {
        io::Error::other(error.to_string())
    }
}

/// Waits for the end of the process, but no longer than this.
fn is_gone(process: HANDLE, milliseconds: u32) -> io::Result<bool> {
    // SAFETY: the handle is open while its owner lives, in the caller.
    match unsafe { WaitForSingleObject(process, milliseconds) } {
        WAIT_OBJECT_0 => Ok(true),
        WAIT_TIMEOUT => Ok(false),
        _ => Err(io::Error::last_os_error()),
    }
}

/// Free for this user on the disk of the folder.
pub fn free_space(folder: &Path) -> io::Result<u64> {
    let folder = wide(folder.as_os_str());
    let mut free = 0u64;
    // SAFETY: the path ends with a zero, and `free` is writable.
    unsafe { GetDiskFreeSpaceExW(PCWSTR(folder.as_ptr()), Some(&mut free), None, None) }?;
    Ok(free)
}

/// The player said no to the question of Windows.
pub fn is_refusal(error: &io::Error) -> bool {
    error.raw_os_error() == Some(ERROR_CANCELLED.0 as i32)
}
