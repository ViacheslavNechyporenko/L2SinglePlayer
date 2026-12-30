// Process start without a window (plan 4.4, 5.2): CreateProcessW with CREATE_SUSPENDED | CREATE_NO_WINDOW,
// working folder, own environment block, stdout / stderr into files opened by the launcher, only the three
// standard handles inherited (PROC_THREAD_ATTRIBUTE_HANDLE_LIST), Job assignment before ResumeThread.
// Also the output tail: files are re-read from the launcher side, so the output survives a launcher crash (E2).

use std::collections::VecDeque;
use std::ffi::OsStr;
use std::fs::File;
use std::io::{self, Read, Seek, SeekFrom};
use std::path::{Path, PathBuf};

use serde::Serialize;
use windows::core::{BOOL, PCWSTR, PWSTR};
use windows::Win32::Foundation::{GENERIC_READ, GENERIC_WRITE, HANDLE};
use windows::Win32::Security::SECURITY_ATTRIBUTES;
use windows::Win32::Storage::FileSystem::{
    CreateFileW, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, FILE_SHARE_DELETE, FILE_SHARE_READ, FILE_SHARE_WRITE,
    OPEN_EXISTING,
};
use windows::Win32::System::Threading::{
    CreateProcessW, DeleteProcThreadAttributeList, InitializeProcThreadAttributeList, ResumeThread,
    UpdateProcThreadAttribute, CREATE_BREAKAWAY_FROM_JOB, CREATE_NO_WINDOW, CREATE_SUSPENDED,
    CREATE_UNICODE_ENVIRONMENT, EXTENDED_STARTUPINFO_PRESENT, LPPROC_THREAD_ATTRIBUTE_LIST,
    PROCESS_INFORMATION, PROC_THREAD_ATTRIBUTE_HANDLE_LIST, STARTF_USESTDHANDLES, STARTUPINFOEXW,
};

use super::job::Job;
use crate::win::{decode_codepage, oem_codepage, wide, OwnedHandle};

/// Arguments: a list quoted by the MSVCRT rules, or a raw tail (cmd.exe has its own quoting).
#[derive(Debug, Clone)]
pub enum CmdArgs {
    List(Vec<String>),
    Raw(String),
}

#[derive(Debug, Clone)]
pub struct SpawnSpec {
    /// Absolute path of the executable (lpApplicationName: no search in PATH).
    pub program: PathBuf,
    pub args: CmdArgs,
    pub cwd: PathBuf,
    /// Added or replaced variables.
    pub env_set: Vec<(String, String)>,
    /// Removed variables (case-insensitive), e.g. the control token for everyone but the server.
    pub env_remove: Vec<String>,
    pub stdout: PathBuf,
    pub stderr: PathBuf,
    /// CREATE_BREAKAWAY_FROM_JOB (only if the outer Job allows it, see job::server_job_plan).
    pub breakaway: bool,
}

#[derive(Debug)]
pub struct Spawned {
    pub pid: u32,
    pub process: OwnedHandle,
    pub created_at: u64,
    pub image: String,
    pub command_line: String,
}

/// One argument by the MSVCRT / CommandLineToArgvW rules.
pub fn quote_arg(arg: &str, out: &mut String) {
    let plain = !arg.is_empty() && !arg.chars().any(|c| matches!(c, ' ' | '\t' | '\n' | '\x0b' | '"'));
    if plain {
        out.push_str(arg);
        return;
    }
    out.push('"');
    let mut backslashes = 0usize;
    for c in arg.chars() {
        match c {
            '\\' => backslashes += 1,
            '"' => {
                out.extend(std::iter::repeat_n('\\', backslashes * 2 + 1));
                out.push('"');
                backslashes = 0;
            }
            _ => {
                out.extend(std::iter::repeat_n('\\', backslashes));
                backslashes = 0;
                out.push(c);
            }
        }
    }
    out.extend(std::iter::repeat_n('\\', backslashes * 2));
    out.push('"');
}

pub fn command_line(program: &Path, args: &CmdArgs) -> String {
    let mut line = String::new();
    quote_arg(&program.to_string_lossy(), &mut line);
    match args {
        CmdArgs::List(list) => {
            for arg in list {
                line.push(' ');
                quote_arg(arg, &mut line);
            }
        }
        CmdArgs::Raw(raw) => {
            if !raw.is_empty() {
                line.push(' ');
                line.push_str(raw);
            }
        }
    }
    line
}

/// Environment of the launcher with changes, sorted case-insensitively, as a UTF-16 block.
pub fn env_block(set: &[(String, String)], remove: &[String]) -> Vec<u16> {
    let dropped = |key: &str| {
        remove.iter().any(|r| r.eq_ignore_ascii_case(key)) || set.iter().any(|(k, _)| k.eq_ignore_ascii_case(key))
    };
    let mut vars: Vec<(String, String)> = std::env::vars_os()
        .filter_map(|(k, v)| Some((k.into_string().ok()?, v.into_string().ok()?)))
        .filter(|(k, _)| !dropped(k))
        .collect();
    vars.extend(set.iter().cloned());
    vars.sort_by_key(|(k, _)| k.to_uppercase());
    let mut block = Vec::new();
    for (k, v) in vars {
        block.extend(OsStr::new(&format!("{k}={v}")).to_string_lossy().encode_utf16());
        block.push(0);
    }
    block.push(0);
    block
}

fn inheritable() -> SECURITY_ATTRIBUTES {
    SECURITY_ATTRIBUTES {
        nLength: std::mem::size_of::<SECURITY_ATTRIBUTES>() as u32,
        lpSecurityDescriptor: std::ptr::null_mut(),
        bInheritHandle: BOOL(1),
    }
}

/// Output file shared for reading and writing, so the tail reader and the child can both use it.
fn open_output(path: &Path) -> io::Result<OwnedHandle> {
    if let Some(parent) = path.parent() {
        std::fs::create_dir_all(parent)?;
    }
    let name = wide(path.as_os_str());
    let sa = inheritable();
    // SAFETY: NUL-terminated name, valid security attributes.
    let handle = unsafe {
        CreateFileW(
            PCWSTR(name.as_ptr()),
            GENERIC_WRITE.0,
            FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE,
            Some(&sa),
            CREATE_ALWAYS,
            FILE_ATTRIBUTE_NORMAL,
            None,
        )?
    };
    Ok(OwnedHandle::new(handle))
}

/// stdin = NUL: a step that asks for input reads end-of-file instead of waiting on a hidden console.
fn open_null_input() -> io::Result<OwnedHandle> {
    let name = wide(OsStr::new("NUL"));
    let sa = inheritable();
    // SAFETY: as in open_output.
    let handle = unsafe {
        CreateFileW(
            PCWSTR(name.as_ptr()),
            GENERIC_READ.0,
            FILE_SHARE_READ | FILE_SHARE_WRITE,
            Some(&sa),
            OPEN_EXISTING,
            FILE_ATTRIBUTE_NORMAL,
            None,
        )?
    };
    Ok(OwnedHandle::new(handle))
}

/// Attribute list with PROC_THREAD_ATTRIBUTE_HANDLE_LIST; keeps the buffer and the handle array alive.
struct AttributeList {
    buffer: Vec<u64>,
    _handles: Box<[HANDLE]>,
}

impl AttributeList {
    fn with_handles(handles: Vec<HANDLE>) -> io::Result<AttributeList> {
        let handles = handles.into_boxed_slice();
        let mut size = 0usize;
        // SAFETY: the size query is expected to fail with ERROR_INSUFFICIENT_BUFFER and set `size`.
        let _ = unsafe { InitializeProcThreadAttributeList(None, 1, None, &mut size) };
        if size == 0 {
            return Err(io::Error::other("InitializeProcThreadAttributeList returned no size"));
        }
        let mut buffer = vec![0u64; size.div_ceil(8)];
        let list = LPPROC_THREAD_ATTRIBUTE_LIST(buffer.as_mut_ptr() as *mut core::ffi::c_void);
        // SAFETY: the buffer is at least `size` bytes and 8-byte aligned.
        unsafe {
            InitializeProcThreadAttributeList(Some(list), 1, None, &mut size)?;
            if let Err(e) = UpdateProcThreadAttribute(
                list,
                0,
                PROC_THREAD_ATTRIBUTE_HANDLE_LIST as usize,
                Some(handles.as_ptr() as *const core::ffi::c_void),
                std::mem::size_of_val(&*handles),
                None,
                None,
            ) {
                DeleteProcThreadAttributeList(list);
                return Err(e.into());
            }
        }
        Ok(AttributeList {
            buffer,
            _handles: handles,
        })
    }

    fn as_list(&mut self) -> LPPROC_THREAD_ATTRIBUTE_LIST {
        LPPROC_THREAD_ATTRIBUTE_LIST(self.buffer.as_mut_ptr() as *mut core::ffi::c_void)
    }
}

impl Drop for AttributeList {
    fn drop(&mut self) {
        let list = self.as_list();
        // SAFETY: the list was initialized in with_handles.
        unsafe { DeleteProcThreadAttributeList(list) };
    }
}

/// Starts the process suspended, assigns it to `job` (if any), calls `before_resume(pid)` (the window
/// detector learns the root before the first instruction runs), then resumes it.
pub fn spawn(spec: &SpawnSpec, job: Option<&Job>, before_resume: &mut dyn FnMut(u32)) -> io::Result<Spawned> {
    let stdin = open_null_input()?;
    let stdout = open_output(&spec.stdout)?;
    let stderr = open_output(&spec.stderr)?;
    let mut attributes = AttributeList::with_handles(vec![stdin.raw(), stdout.raw(), stderr.raw()])?;

    let mut startup = STARTUPINFOEXW::default();
    startup.StartupInfo.cb = std::mem::size_of::<STARTUPINFOEXW>() as u32;
    startup.StartupInfo.dwFlags = STARTF_USESTDHANDLES;
    startup.StartupInfo.hStdInput = stdin.raw();
    startup.StartupInfo.hStdOutput = stdout.raw();
    startup.StartupInfo.hStdError = stderr.raw();
    startup.lpAttributeList = attributes.as_list();

    let mut flags = CREATE_SUSPENDED | CREATE_NO_WINDOW | CREATE_UNICODE_ENVIRONMENT | EXTENDED_STARTUPINFO_PRESENT;
    if spec.breakaway {
        flags |= CREATE_BREAKAWAY_FROM_JOB;
    }
    let line = command_line(&spec.program, &spec.args);
    let mut line_w: Vec<u16> = line.encode_utf16().chain(std::iter::once(0)).collect();
    let program_w = wide(spec.program.as_os_str());
    let cwd_w = wide(spec.cwd.as_os_str());
    let env = env_block(&spec.env_set, &spec.env_remove);
    let mut info = PROCESS_INFORMATION::default();

    // SAFETY: every pointer refers to a live local buffer; the command line buffer is writable as required.
    unsafe {
        CreateProcessW(
            PCWSTR(program_w.as_ptr()),
            Some(PWSTR(line_w.as_mut_ptr())),
            None,
            None,
            true,
            flags,
            Some(env.as_ptr() as *const core::ffi::c_void),
            PCWSTR(cwd_w.as_ptr()),
            &startup.StartupInfo,
            &mut info,
        )?;
    }
    let process = OwnedHandle::new(info.hProcess);
    let thread = OwnedHandle::new(info.hThread);
    // The child has its own copies now; ours close at the end of this function.
    drop(attributes);

    let abort = |e: io::Error| -> io::Error {
        let _ = super::terminate(process.raw(), 1);
        e
    };
    if let Some(job) = job {
        job.assign(process.raw()).map_err(abort)?;
    }
    let created_at = super::creation_time(process.raw()).map_err(abort)?;
    let image = super::image_path(process.raw()).map_err(abort)?;
    before_resume(info.dwProcessId);
    // SAFETY: the primary thread handle from CreateProcessW.
    let resumed = unsafe { ResumeThread(thread.raw()) };
    if resumed == u32::MAX {
        return Err(abort(io::Error::last_os_error()));
    }
    Ok(Spawned {
        pid: info.dwProcessId,
        process,
        created_at,
        image,
        command_line: line,
    })
}

/// How output bytes become text: UTF-8 (Rust, Java with -Dstdout.encoding=UTF-8) or the OEM code page of the
/// hidden console (PowerShell 5.1 writes redirected output in [Console]::OutputEncoding).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "lowercase")]
pub enum Encoding {
    Utf8,
    Oem,
}

pub fn decode_line(bytes: &[u8], encoding: Encoding) -> String {
    let bytes = bytes.strip_suffix(b"\r").unwrap_or(bytes);
    match encoding {
        Encoding::Utf8 => String::from_utf8_lossy(bytes).into_owned(),
        Encoding::Oem => decode_codepage(oem_codepage(), bytes).unwrap_or_else(|| String::from_utf8_lossy(bytes).into_owned()),
    }
}

/// Reads new complete lines of a growing file.
#[derive(Debug)]
pub struct TailReader {
    path: PathBuf,
    offset: u64,
    partial: Vec<u8>,
    encoding: Encoding,
    pub lines: u64,
}

impl TailReader {
    pub fn new(path: PathBuf, encoding: Encoding) -> TailReader {
        TailReader {
            path,
            offset: 0,
            partial: Vec::new(),
            encoding,
            lines: 0,
        }
    }

    /// New complete lines since the last call (a missing file is not an error yet).
    pub fn poll(&mut self) -> io::Result<Vec<String>> {
        let mut file = match File::open(&self.path) {
            Ok(file) => file,
            Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(Vec::new()),
            Err(e) => return Err(e),
        };
        file.seek(SeekFrom::Start(self.offset))?;
        let mut fresh = Vec::new();
        file.read_to_end(&mut fresh)?;
        self.offset += fresh.len() as u64;
        self.partial.extend_from_slice(&fresh);
        let mut out = Vec::new();
        while let Some(pos) = self.partial.iter().position(|&b| b == b'\n') {
            let line: Vec<u8> = self.partial.drain(..=pos).collect();
            out.push(decode_line(&line[..line.len() - 1], self.encoding));
        }
        self.lines += out.len() as u64;
        Ok(out)
    }

    /// After the process exited: the rest, including a last line without a line break.
    pub fn finish(&mut self) -> io::Result<Vec<String>> {
        let mut out = self.poll()?;
        if !self.partial.is_empty() {
            let rest = std::mem::take(&mut self.partial);
            out.push(decode_line(&rest, self.encoding));
            self.lines += 1;
        }
        Ok(out)
    }
}

/// Last lines of a process for the window (both streams, marked).
#[derive(Debug, Default, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Tail {
    pub stdout_lines: u64,
    pub stderr_lines: u64,
    pub last: VecDeque<String>,
}

pub const TAIL_KEEP: usize = 40;

impl Tail {
    pub fn push(&mut self, stream: &str, line: String) {
        if self.last.len() == TAIL_KEEP {
            self.last.pop_front();
        }
        self.last.push_back(format!("{stream}| {line}"));
    }
}
