// How much memory this computer has, and which programs take it. A process is opened only to ask about it.

use std::io;
use std::path::Path;

use windows::Win32::Foundation::HANDLE;
use windows::Win32::System::ProcessStatus::{K32GetProcessMemoryInfo, PROCESS_MEMORY_COUNTERS, PROCESS_MEMORY_COUNTERS_EX2};
use windows::Win32::System::SystemInformation::{GlobalMemoryStatusEx, MEMORYSTATUSEX};

use crate::memory::Program;
use crate::running::SERVICES_SESSION;
use crate::win;

/// In bytes.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Memory {
    pub total: u64,
    /// "Available" of the Task Manager: free, or taken by a cache that gives way.
    pub free: u64,
}

pub fn memory() -> io::Result<Memory> {
    let mut status = MEMORYSTATUSEX { dwLength: size_of::<MEMORYSTATUSEX>() as u32, ..Default::default() };
    // SAFETY: the structure is writable and has its size set.
    unsafe { GlobalMemoryStatusEx(&mut status) }?;
    Ok(Memory { total: status.ullTotalPhys, free: status.ullAvailPhys })
}

fn counters<T: Default>(process: HANDLE) -> Option<T> {
    let mut counters = T::default();
    let size = size_of::<T>() as u32;
    // SAFETY: the handle is open; every structure of this call is plain numbers, writable for `size` bytes. The size goes as an
    // argument, the field `cb` is only filled.
    unsafe { K32GetProcessMemoryInfo(process, (&raw mut counters).cast::<PROCESS_MEMORY_COUNTERS>(), size) }
        .as_bool()
        .then_some(counters)
}

/// The memory of a process without the parts it shares with others, as the Task Manager shows it: a browser is twenty processes,
/// and their shared parts would be counted twenty times. A Windows older than 10 22H2 does not tell it - then with them.
fn bytes_of(process: HANDLE) -> Option<u64> {
    let own =
        counters::<PROCESS_MEMORY_COUNTERS_EX2>(process).map(|counters| counters.PrivateWorkingSetSize).filter(|own| *own > 0);
    own.or_else(|| counters::<PROCESS_MEMORY_COUNTERS>(process).map(|counters| counters.WorkingSetSize)).map(|bytes| bytes as u64)
}

/// The programs whose memory can be asked: those of this player. A process closed to us is of Windows or of another user.
pub fn programs() -> io::Result<Vec<Program>> {
    let windows = win::system_folder()?.parent().map(Path::to_path_buf).unwrap_or_default();
    // Without them a service of Windows would be named among the programs the player could close: better no names at all.
    let sessions = win::sessions()?;
    let look = |entry: win::Entry| {
        let process = win::open_process(entry.pid).ok()?;
        let in_windows = win::image_of(process.0).is_none_or(|image| win::lies_in(&image, &windows));
        let service = sessions.get(&entry.pid) == Some(&SERVICES_SESSION);
        let bytes = bytes_of(process.0)?;
        Some(Program { pid: entry.pid, parent: entry.parent, name: entry.name, bytes, of_windows: in_windows || service })
    };
    Ok(win::processes()?.into_iter().filter_map(look).collect())
}
