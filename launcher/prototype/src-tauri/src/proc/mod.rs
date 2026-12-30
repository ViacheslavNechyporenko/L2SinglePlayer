// Process mechanics of plan 4 and 5.2: start (spawn), Job Objects (job), stop (stop) and the
// handle-level primitives they share.

pub mod job;
pub mod spawn;
pub mod stop;

use std::io;

use windows::core::PWSTR;
use windows::Win32::Foundation::{FILETIME, HANDLE, STILL_ACTIVE, WAIT_OBJECT_0, WAIT_TIMEOUT};
use windows::Win32::System::RemoteDesktop::ProcessIdToSessionId;
use windows::Win32::System::Threading::{
    GetExitCodeProcess, GetProcessTimes, OpenProcess, QueryFullProcessImageNameW, TerminateProcess,
    WaitForSingleObject, PROCESS_NAME_WIN32, PROCESS_QUERY_LIMITED_INFORMATION, PROCESS_SYNCHRONIZE,
    PROCESS_TERMINATE,
};

use crate::win::{filetime_u64, OwnedHandle};

/// What a process handle tells about the process (plan 4.2 fields `createdAt`, `image`, `sessionId`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ProcFacts {
    pub created_at: u64,
    pub image: String,
    pub session_id: u32,
    pub alive: bool,
}

/// Step 1 of plan 4.3: query + synchronize; `terminate` adds PROCESS_TERMINATE (only for our own processes).
pub fn open_process(pid: u32, terminate: bool) -> io::Result<OwnedHandle> {
    let mut access = PROCESS_QUERY_LIMITED_INFORMATION | PROCESS_SYNCHRONIZE;
    if terminate {
        access |= PROCESS_TERMINATE;
    }
    // SAFETY: plain call; the handle is owned by the wrapper.
    let handle = unsafe { OpenProcess(access, false, pid)? };
    Ok(OwnedHandle::new(handle))
}

/// GetProcessTimes creation time (FILETIME, 100 ns).
pub fn creation_time(process: HANDLE) -> io::Result<u64> {
    let mut created = FILETIME::default();
    let mut exited = FILETIME::default();
    let mut kernel = FILETIME::default();
    let mut user = FILETIME::default();
    // SAFETY: all out-pointers are valid locals.
    unsafe { GetProcessTimes(process, &mut created, &mut exited, &mut kernel, &mut user)? };
    Ok(filetime_u64(created))
}

/// QueryFullProcessImageNameW, Win32 path form.
pub fn image_path(process: HANDLE) -> io::Result<String> {
    let mut buffer = vec![0u16; 32_768];
    let mut len = buffer.len() as u32;
    // SAFETY: the buffer holds `len` UTF-16 units.
    unsafe { QueryFullProcessImageNameW(process, PROCESS_NAME_WIN32, PWSTR(buffer.as_mut_ptr()), &mut len)? };
    Ok(String::from_utf16_lossy(&buffer[..len as usize]))
}

pub fn session_of(pid: u32) -> io::Result<u32> {
    let mut session = 0u32;
    // SAFETY: out-pointer is a valid local.
    unsafe { ProcessIdToSessionId(pid, &mut session)? };
    Ok(session)
}

pub fn current_session() -> io::Result<u32> {
    session_of(std::process::id())
}

/// Exit code if the process has exited, None while it runs.
pub fn exit_code(process: HANDLE) -> io::Result<Option<u32>> {
    let mut code = 0u32;
    // SAFETY: out-pointer is a valid local.
    unsafe { GetExitCodeProcess(process, &mut code)? };
    if code == STILL_ACTIVE.0 as u32 {
        // STILL_ACTIVE may also be a real exit code: the wait decides.
        // SAFETY: zero-timeout wait on a valid handle.
        let state = unsafe { WaitForSingleObject(process, 0) };
        if state == WAIT_TIMEOUT {
            return Ok(None);
        }
    }
    Ok(Some(code))
}

pub fn facts(pid: u32, process: HANDLE) -> io::Result<ProcFacts> {
    Ok(ProcFacts {
        created_at: creation_time(process)?,
        image: image_path(process)?,
        session_id: session_of(pid)?,
        alive: exit_code(process)?.is_none(),
    })
}

/// Waits up to `ms` for the process to exit; true if it has exited.
pub fn wait_exit(process: HANDLE, ms: u32) -> bool {
    // SAFETY: valid handle with SYNCHRONIZE access.
    let state = unsafe { WaitForSingleObject(process, ms) };
    state == WAIT_OBJECT_0
}

pub fn terminate(process: HANDLE, code: u32) -> io::Result<()> {
    // SAFETY: valid handle with PROCESS_TERMINATE access; only called for our own processes.
    unsafe { TerminateProcess(process, code)? };
    Ok(())
}
