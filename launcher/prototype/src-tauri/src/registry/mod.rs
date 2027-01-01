// Process registry (plan 4.2, 4.3, 4.5): the record of every process the launcher started, written atomically,
// the "is this our process" checks, and the adoption of owned processes after a launcher restart (E6 b).

use std::fs;
use std::io;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};

use serde::{Deserialize, Serialize};
use windows::core::PCWSTR;
use windows::Win32::Storage::FileSystem::{MoveFileExW, MOVEFILE_REPLACE_EXISTING, MOVEFILE_WRITE_THROUGH};

use crate::win::{hex, sha256, wide};

pub const REGISTRY_VERSION: u32 = 1;

static TEMP_SERIAL: AtomicU64 = AtomicU64::new(0);
/// Replace attempts of one save (10 ms apart).
const REPLACE_ATTEMPTS: u32 = 100;
/// Failed replace attempts that a later attempt fixed (diagnostics of the atomicity test).
pub static REPLACE_RETRIES: AtomicU64 = AtomicU64::new(0);

/// Verdict of the "is this our process" check (plan 4.3).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Ownership {
    Owned,
    Unmanaged,
    Foreign,
    Stale,
    Gone,
}

/// Who dies with the launcher (plan 4.2, 4.4).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum JobMode {
    KillOnClose,
    None,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LauncherInfo {
    pub pid: u32,
    pub created_at: u64,
    pub started_at: String,
}

/// One process (plan 4.2). `tokenDpapi` and `marker` are prototype additions: the control token protected by
/// DPAPI (plan 3.5) so a restarted launcher can call /identity, and the save marker file of the fake server.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RegEntry {
    pub component: String,
    pub pid: u32,
    pub created_at: u64,
    pub image: String,
    pub cmd_sha256: String,
    pub cwd: String,
    pub session_id: u32,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub instance_id: Option<String>,
    #[serde(default)]
    pub ports: Vec<u16>,
    pub job: JobMode,
    pub stdout: String,
    pub stderr: String,
    pub started_at: String,
    pub state: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub token_dpapi: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub marker: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Registry {
    pub v: u32,
    pub root: String,
    pub launcher: LauncherInfo,
    pub processes: Vec<RegEntry>,
}

pub fn cmd_sha256(command_line: &str) -> io::Result<String> {
    Ok(hex(&sha256(command_line.as_bytes())?))
}

/// Absolute path after GetFinalPathNameByHandleW (std canonicalize), without `\\?\`, no trailing `\`.
pub fn normalize(path: &Path) -> io::Result<String> {
    let full = fs::canonicalize(path)?;
    let text = full.to_string_lossy();
    let text = text.strip_prefix(r"\\?\UNC\").map(|t| format!(r"\\{t}")).unwrap_or_else(|| {
        text.strip_prefix(r"\\?\").unwrap_or(&text).to_string()
    });
    Ok(text.trim_end_matches('\\').to_string())
}

/// Case-insensitive "path is inside root" with a separator boundary.
pub fn is_under(path: &str, root: &str) -> bool {
    let path = path.to_lowercase();
    let root = root.trim_end_matches('\\').to_lowercase();
    path.len() > root.len() && path.starts_with(&root) && path.as_bytes()[root.len()] == b'\\'
}

/// Result of step 1 (OpenProcess) and the facts for steps 2-4.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Probe {
    NotOpened,
    Opened(crate::proc::ProcFacts),
}

/// Step 5 for the server: the API answered with our instanceId, another one, or did not answer.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum IdentityCheck {
    Matched,
    Mismatch,
    NoApi,
}

/// Checks of plan 4.3 in their order; `identity` runs only for `game_server` that passed steps 1-4.
pub fn classify(
    entry: &RegEntry,
    probe: &Probe,
    current_session: u32,
    root: &str,
    identity: &mut dyn FnMut() -> IdentityCheck,
) -> Ownership {
    let facts = match probe {
        Probe::NotOpened => return Ownership::Gone,
        Probe::Opened(facts) => facts,
    };
    if facts.created_at != entry.created_at {
        return Ownership::Stale;
    }
    if !facts.alive {
        return Ownership::Gone;
    }
    if !facts.image.eq_ignore_ascii_case(&entry.image) || !is_under(&facts.image, root) {
        return Ownership::Foreign;
    }
    if facts.session_id != current_session {
        return Ownership::Foreign;
    }
    if entry.component == "game_server" {
        return match identity() {
            IdentityCheck::Matched => Ownership::Owned,
            IdentityCheck::Mismatch | IdentityCheck::NoApi => Ownership::Unmanaged,
        };
    }
    Ownership::Owned
}

/// Real step 1 and the facts of steps 2-4.
pub fn probe_pid(pid: u32) -> Probe {
    let Ok(handle) = crate::proc::open_process(pid, false) else {
        return Probe::NotOpened;
    };
    match crate::proc::facts(pid, handle.raw()) {
        Ok(facts) => Probe::Opened(facts),
        Err(_) => Probe::NotOpened,
    }
}

/// `<run>\registry.json` with atomic replace (plan 4.2).
#[derive(Debug, Clone)]
pub struct RegistryFile {
    pub path: PathBuf,
}

impl RegistryFile {
    pub fn new(path: PathBuf) -> Self {
        Self { path }
    }

    pub fn load(&self) -> io::Result<Option<Registry>> {
        match fs::read(&self.path) {
            Ok(bytes) => serde_json::from_slice(&bytes)
                .map(Some)
                .map_err(|e| io::Error::new(io::ErrorKind::InvalidData, e)),
            Err(e) if e.kind() == io::ErrorKind::NotFound => Ok(None),
            Err(e) => Err(e),
        }
    }

    /// Temporary file in the same folder, FlushFileBuffers (sync_all), MoveFileExW(REPLACE_EXISTING | WRITE_THROUGH).
    pub fn save(&self, registry: &Registry) -> io::Result<()> {
        let folder = self.path.parent().ok_or_else(|| io::Error::other("registry path has no folder"))?;
        fs::create_dir_all(folder)?;
        let serial = TEMP_SERIAL.fetch_add(1, Ordering::Relaxed);
        let temp = folder.join(format!("registry.{}.{serial}.tmp", std::process::id()));
        let json = serde_json::to_vec_pretty(registry).map_err(io::Error::other)?;
        {
            let mut file = fs::File::create(&temp)?;
            io::Write::write_all(&mut file, &json)?;
            file.sync_all()?;
        }
        let from = wide(temp.as_os_str());
        let to = wide(self.path.as_os_str());
        // A reader holding registry.json open makes the replace fail with access denied (no POSIX rename
        // semantics in MoveFileExW): retry for up to ~1 s, then give up and keep the old file.
        let mut last = None;
        for attempt in 0..REPLACE_ATTEMPTS {
            // SAFETY: both names are NUL-terminated UTF-16.
            let moved = unsafe {
                MoveFileExW(
                    PCWSTR(from.as_ptr()),
                    PCWSTR(to.as_ptr()),
                    MOVEFILE_REPLACE_EXISTING | MOVEFILE_WRITE_THROUGH,
                )
            };
            match moved {
                Ok(()) => {
                    REPLACE_RETRIES.fetch_add(u64::from(attempt), Ordering::Relaxed);
                    return Ok(());
                }
                Err(e) => last = Some(e),
            }
            std::thread::sleep(std::time::Duration::from_millis(10));
        }
        let _ = fs::remove_file(&temp);
        Err(last.map(io::Error::from).unwrap_or_else(|| io::Error::other("replace failed")))
    }
}
