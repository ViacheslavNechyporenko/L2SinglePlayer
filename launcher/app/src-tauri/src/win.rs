// Read-only Win32 helpers: SHA-256 of a file (BCrypt), process names (ToolHelp), the command line and the program of a process,
// listening TCP ports (IpHelper). Nothing here opens a connection or a file for writing; a process is opened only to ask about it.

use std::collections::HashMap;
use std::io::{self, Read};
use std::path::{Path, PathBuf};

use windows::core::PWSTR;
use windows::Wdk::System::Threading::{NtQueryInformationProcess, ProcessCommandLineInformation};
use windows::Win32::Foundation::{
    CloseHandle, ERROR_BAD_LENGTH, ERROR_INSUFFICIENT_BUFFER, ERROR_INVALID_PARAMETER, ERROR_NOT_SUPPORTED, ERROR_NO_MORE_FILES,
    FILETIME, HANDLE, MAX_PATH, NO_ERROR, NTSTATUS, STATUS_PROCESS_IS_TERMINATING, STILL_ACTIVE, UNICODE_STRING,
};
use windows::Win32::NetworkManagement::IpHelper::{
    GetExtendedTcpTable, MIB_TCP6ROW_OWNER_PID, MIB_TCPROW_OWNER_PID, TCP_TABLE_OWNER_PID_LISTENER,
};
use windows::Win32::Networking::WinSock::{AF_INET, AF_INET6};
use windows::Win32::Security::Cryptography::{
    BCryptCreateHash, BCryptDestroyHash, BCryptFinishHash, BCryptHashData, BCRYPT_HASH_HANDLE, BCRYPT_SHA256_ALG_HANDLE,
};
use windows::Win32::System::Diagnostics::ToolHelp::{
    CreateToolhelp32Snapshot, Process32FirstW, Process32NextW, PROCESSENTRY32W, TH32CS_SNAPPROCESS,
};
use windows::Win32::System::RemoteDesktop::{WTSEnumerateProcessesW, WTSFreeMemory, WTS_PROCESS_INFOW};
use windows::Win32::System::SystemInformation::GetSystemDirectoryW;
use windows::Win32::System::Threading::{
    GetExitCodeProcess, GetProcessTimes, OpenProcess, QueryFullProcessImageNameW, PROCESS_NAME_WIN32, PROCESS_QUERY_LIMITED_INFORMATION,
};

use crate::text::open_shared;

const HASH_BUFFER: usize = 1024 * 1024;
/// The TCP table grows between the size query and the read; this many tries are enough in practice.
const TABLE_TRIES: usize = 8;
/// A command line is a UNICODE_STRING: at most 64 KB after the structure itself.
const COMMAND_LINE_BYTES: usize = std::mem::size_of::<UNICODE_STRING>() + 0x1_0000;

/// The longest path of Windows, in UTF-16 units.
const PATH_UNITS: usize = 32_768;

/// A kernel handle closed exactly once, on drop.
pub struct OwnedHandle(pub HANDLE);

impl Drop for OwnedHandle {
    fn drop(&mut self) {
        if !self.0.is_invalid() {
            // SAFETY: the handle is owned by this wrapper and still open.
            let _ = unsafe { CloseHandle(self.0) };
        }
    }
}

struct OwnedHash(BCRYPT_HASH_HANDLE);

impl Drop for OwnedHash {
    fn drop(&mut self) {
        // SAFETY: the hash object is owned by this wrapper and still open.
        let _ = unsafe { BCryptDestroyHash(self.0) };
    }
}

fn ntstatus(status: NTSTATUS, what: &str) -> io::Result<()> {
    if status.0 < 0 {
        Err(io::Error::other(format!("{what} failed: NTSTATUS 0x{:08X}", status.0 as u32)))
    } else {
        Ok(())
    }
}

/// SHA-256 of a file in upper-case hex, as step 09 writes it. The file is read in parts with shared access.
pub fn sha256_file(path: &Path) -> io::Result<String> {
    let mut file = open_shared(path)?;
    let mut raw = BCRYPT_HASH_HANDLE::default();
    // SAFETY: the pseudo-handle needs no open / close (Windows 10+); BCrypt allocates the hash object itself.
    ntstatus(unsafe { BCryptCreateHash(BCRYPT_SHA256_ALG_HANDLE, &mut raw, None, None, 0) }, "BCryptCreateHash")?;
    let hash = OwnedHash(raw);
    let mut buffer = vec![0u8; HASH_BUFFER];
    loop {
        let read = file.read(&mut buffer)?;
        if read == 0 {
            break;
        }
        // SAFETY: the slice is valid for its length, the hash object is open.
        ntstatus(unsafe { BCryptHashData(hash.0, &buffer[..read], 0) }, "BCryptHashData")?;
    }
    let mut digest = [0u8; 32];
    // SAFETY: the output slice has the size of a SHA-256 digest.
    ntstatus(unsafe { BCryptFinishHash(hash.0, &mut digest, 0) }, "BCryptFinishHash")?;
    Ok(digest.iter().map(|b| format!("{b:02X}")).collect())
}

/// The only error of Process32NextW that means "that was the last process".
pub fn is_end_of_list(error: &windows::core::Error) -> bool {
    error.code() == ERROR_NO_MORE_FILES.to_hresult()
}

/// One process in the list of Windows.
pub struct Entry {
    pub pid: u32,
    pub parent: u32,
    pub name: String,
}

/// Every process right now (ToolHelp snapshot).
pub fn processes() -> io::Result<Vec<Entry>> {
    // SAFETY: the snapshot handle is owned below; the entry has its size set.
    unsafe {
        let snapshot = OwnedHandle(CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0)?);
        let mut entry = PROCESSENTRY32W {
            dwSize: std::mem::size_of::<PROCESSENTRY32W>() as u32,
            ..Default::default()
        };
        let mut list = Vec::new();
        Process32FirstW(snapshot.0, &mut entry)?;
        loop {
            let len = entry.szExeFile.iter().position(|&c| c == 0).unwrap_or(entry.szExeFile.len());
            let name = String::from_utf16_lossy(&entry.szExeFile[..len]);
            list.push(Entry { pid: entry.th32ProcessID, parent: entry.th32ParentProcessID, name });
            if let Err(e) = Process32NextW(snapshot.0, &mut entry) {
                if is_end_of_list(&e) {
                    break;
                }
                // A list cut in the middle would turn "unknown" into "not running".
                return Err(e.into());
            }
        }
        Ok(list)
    }
}

/// pid -> executable name of every process right now.
pub fn process_names() -> io::Result<HashMap<u32, String>> {
    Ok(processes()?.into_iter().map(|entry| (entry.pid, entry.name)).collect())
}

/// Only to ask about the process: the least right there is.
pub fn open_process(pid: u32) -> windows::core::Result<OwnedHandle> {
    // SAFETY: no memory is passed; the handle is owned by the wrapper.
    unsafe { OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid) }.map(OwnedHandle)
}

/// The full path of the program of an open process.
pub fn image_of(process: HANDLE) -> Option<PathBuf> {
    let mut buffer = vec![0u16; PATH_UNITS];
    let mut length = buffer.len() as u32;
    // SAFETY: the buffer is writable for `length` units, the handle is open.
    unsafe { QueryFullProcessImageNameW(process, PROCESS_NAME_WIN32, PWSTR(buffer.as_mut_ptr()), &mut length) }.ok()?;
    Some(PathBuf::from(String::from_utf16_lossy(&buffer[..length as usize])))
}

/// When an open process was created, as Windows counts it: 100 ns since 1601.
pub fn created(process: HANDLE) -> windows::core::Result<u64> {
    let [mut created, mut ended, mut kernel, mut user] = [FILETIME::default(); 4];
    // SAFETY: the four results are writable, the handle is open.
    unsafe { GetProcessTimes(process, &mut created, &mut ended, &mut kernel, &mut user) }?;
    Ok(u64::from(created.dwHighDateTime) << 32 | u64::from(created.dwLowDateTime))
}

/// None - the process has ended or is closed to us.
pub fn program_path(pid: u32) -> Option<PathBuf> {
    image_of(open_process(pid).ok()?.0)
}

/// As Windows compares paths: in any case of the letters.
pub fn lies_in(file: &Path, folder: &Path) -> bool {
    let lower = |path: &Path| PathBuf::from(path.to_string_lossy().to_lowercase());
    lower(file).starts_with(lower(folder))
}

/// System32 of this Windows.
pub fn system_folder() -> io::Result<PathBuf> {
    let mut buffer = [0u16; MAX_PATH as usize];
    // SAFETY: the buffer is writable and its length goes with it.
    let length = unsafe { GetSystemDirectoryW(Some(&mut buffer)) } as usize;
    // Zero - an error; more than the buffer - the size it has to have.
    match buffer.get(..length) {
        Some(path) if length > 0 => Ok(PathBuf::from(String::from_utf16_lossy(path))),
        _ => Err(io::Error::last_os_error()),
    }
}

/// The command line a process was started with. Ok(None) - there is no such process any more.
pub fn command_line(pid: u32) -> io::Result<Option<String>> {
    let process = match open_process(pid) {
        Ok(handle) => handle,
        // The answer of OpenProcess for a pid nobody has.
        Err(e) if e.code() == ERROR_INVALID_PARAMETER.to_hresult() => return Ok(None),
        Err(e) => return Err(e.into()),
    };
    // Made of u64: the structure at its start is aligned.
    let mut buffer = vec![0u64; COMMAND_LINE_BYTES.div_ceil(8)];
    let size = (buffer.len() * 8) as u32;
    // SAFETY: the buffer is writable for `size` bytes; the returned length is not asked.
    let status = unsafe {
        NtQueryInformationProcess(
            process.0,
            ProcessCommandLineInformation,
            buffer.as_mut_ptr().cast(),
            size,
            std::ptr::null_mut(),
        )
    };
    if status.0 < 0 {
        // A process that has ended stays openable while somebody holds it, but has no command line.
        let mut code = 0u32;
        // SAFETY: the handle is open and `code` is writable.
        let asked = unsafe { GetExitCodeProcess(process.0, &mut code) };
        if status == STATUS_PROCESS_IS_TERMINATING || (asked.is_ok() && code != STILL_ACTIVE.0 as u32) {
            return Ok(None);
        }
    }
    ntstatus(status, "NtQueryInformationProcess")?;
    // SAFETY: on success the buffer starts with a UNICODE_STRING whose text lies in the same buffer, Length bytes long.
    let text = unsafe {
        let line = &*buffer.as_ptr().cast::<UNICODE_STRING>();
        if line.Buffer.is_null() {
            return Err(io::Error::other("no command line"));
        }
        std::slice::from_raw_parts(line.Buffer.0, usize::from(line.Length) / 2)
    };
    Ok(Some(String::from_utf16_lossy(text)))
}

/// Asks again while Windows says that the list has changed under it: a program that starts at that very moment is enough.
pub fn while_it_changes<T>(mut ask: impl FnMut() -> windows::core::Result<T>) -> windows::core::Result<T> {
    let mut answer = ask();
    for _ in 1..TABLE_TRIES {
        match &answer {
            Err(error) if error.code() == ERROR_BAD_LENGTH.to_hresult() => answer = ask(),
            _ => break,
        }
    }
    answer
}

/// pid -> session of every process. ProcessIdToSessionId is of no use here: it fails for the very processes that are closed to us.
pub fn sessions() -> io::Result<HashMap<u32, u32>> {
    let mut rows = std::ptr::null_mut::<WTS_PROCESS_INFOW>();
    let mut count = 0u32;
    // SAFETY: both results are writable; on success `rows` holds `count` of them until WTSFreeMemory.
    unsafe {
        while_it_changes(|| WTSEnumerateProcessesW(None, 0, 1, &mut rows, &mut count))?;
        let found = std::slice::from_raw_parts(rows, count as usize).iter().map(|row| (row.ProcessId, row.SessionId)).collect();
        WTSFreeMemory(rows.cast());
        Ok(found)
    }
}

/// The session of a process: 0 - the services of Windows, the others - the people at this computer. None - not known.
pub fn session_of(pid: u32) -> Option<u32> {
    sessions().ok()?.get(&pid).copied()
}

/// The raw listener table of one address family; the buffer is made of u32, so the rows are aligned.
fn tcp_table(family: u32) -> io::Result<Vec<u32>> {
    let mut size = 0u32;
    let mut buffer: Vec<u32> = Vec::new();
    for _ in 0..TABLE_TRIES {
        let target = (!buffer.is_empty()).then_some(buffer.as_mut_ptr().cast());
        // SAFETY: `size` never exceeds the bytes of the buffer (0 with no buffer: only the size is asked).
        let code = unsafe { GetExtendedTcpTable(target, &mut size, false, family, TCP_TABLE_OWNER_PID_LISTENER, 0) };
        if code == NO_ERROR.0 {
            return Ok(buffer);
        }
        if code != ERROR_INSUFFICIENT_BUFFER.0 {
            return Err(io::Error::from_raw_os_error(code as i32));
        }
        // A little more than asked: new listeners may appear before the next call.
        size = size.saturating_add(1024);
        buffer = vec![0u32; (size as usize).div_ceil(4)];
        size = (buffer.len() * 4) as u32;
    }
    Err(io::Error::other("the TCP table keeps growing"))
}

/// The rows after the leading count, never more than the buffer really holds.
fn table_rows<Row: Copy>(table: &[u32]) -> Vec<Row> {
    let Some((&count, rows)) = table.split_first() else {
        return Vec::new();
    };
    let fits = std::mem::size_of_val(rows) / std::mem::size_of::<Row>();
    // SAFETY: both row types are repr(C) with alignment 4 and no invalid bit patterns; the count is limited to the buffer.
    let rows = unsafe { std::slice::from_raw_parts(rows.as_ptr().cast::<Row>(), fits.min(count as usize)) };
    rows.to_vec()
}

/// dwLocalPort keeps the port in network byte order in its low 16 bits.
fn port_of(raw: u32) -> u16 {
    u16::from_be(raw as u16)
}

/// (port, pid) of the IPv4 listeners.
pub fn listeners_v4() -> io::Result<Vec<(u16, u32)>> {
    let table = tcp_table(u32::from(AF_INET.0))?;
    Ok(table_rows::<MIB_TCPROW_OWNER_PID>(&table).iter().map(|r| (port_of(r.dwLocalPort), r.dwOwningPid)).collect())
}

/// (port, pid) of the IPv6 listeners; a Windows without IPv6 has none.
pub fn listeners_v6() -> io::Result<Vec<(u16, u32)>> {
    let table = match tcp_table(u32::from(AF_INET6.0)) {
        Err(e) if e.raw_os_error() == Some(ERROR_NOT_SUPPORTED.0 as i32) => return Ok(Vec::new()),
        other => other?,
    };
    Ok(table_rows::<MIB_TCP6ROW_OWNER_PID>(&table).iter().map(|r| (port_of(r.dwLocalPort), r.dwOwningPid)).collect())
}
