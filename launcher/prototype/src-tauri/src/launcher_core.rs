// Launcher core state: paths, the process table, the event journal, experiment reports, registry sync and the
// snapshot the page rebuilds itself from (plan 5.3 E4: the UI state comes from the core, not from page memory).

use std::collections::VecDeque;
use std::io;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, MutexGuard};

use serde::Serialize;
use serde_json::{Map, Value};

use crate::events::{EventBody, LauncherEvent, LogLevel};
use crate::experiments::{E1Report, E2Report};
use crate::proc::job::{self, Job, SelfJob, ServerJobPlan};
use crate::proc::spawn::{Encoding, Tail};
use crate::proc::stop::TimeoutAnswer;
use crate::registry::{self, JobMode, LauncherInfo, Ownership, RegEntry, Registry, RegistryFile};
use crate::watch::windows::{self as window_watch, WindowStats};
use crate::win::{self, OwnedHandle};

/// Version of the snapshot (src/events.ts SNAPSHOT_VERSION).
pub const SNAPSHOT_VERSION: u32 = 2;
const JOURNAL_KEEP: usize = 400;
const TABLE_KEEP: usize = 40;

/// Where everything is. The prototype root (`proto`) holds fixtures and `run\launcher`; `root` is the project
/// folder whose `tools\jdk-27*` is used read-only and inside which every image must lie (plan 4.3 step 3).
#[derive(Debug, Clone)]
pub struct Paths {
    pub proto: PathBuf,
    pub root: PathBuf,
    pub java: Option<PathBuf>,
    pub fixtures: PathBuf,
    pub echo: PathBuf,
    pub fake_server: PathBuf,
    pub step: PathBuf,
    pub run: PathBuf,
    pub powershell: PathBuf,
    pub cmd: PathBuf,
}

fn find_jdk(from: &Path) -> Option<(PathBuf, PathBuf)> {
    for folder in from.ancestors() {
        let Ok(entries) = std::fs::read_dir(folder.join("tools")) else {
            continue;
        };
        let mut jdks: Vec<PathBuf> = entries
            .filter_map(|e| e.ok())
            .filter(|e| e.file_name().to_string_lossy().to_lowercase().starts_with("jdk-27"))
            .map(|e| e.path().join("bin").join("java.exe"))
            .filter(|java| java.is_file())
            .collect();
        jdks.sort();
        if let Some(java) = jdks.into_iter().next() {
            return Some((folder.to_path_buf(), java));
        }
    }
    None
}

impl Paths {
    /// Prototype folder = the first ancestor of `start` with `fixtures\FakeServer.java`.
    pub fn discover(start: &Path) -> io::Result<Paths> {
        let proto = start
            .ancestors()
            .find(|a| a.join("fixtures").join("FakeServer.java").is_file())
            .ok_or_else(|| io::Error::other(format!("no fixtures\\FakeServer.java above {}", start.display())))?;
        Paths::with_run(proto.to_path_buf(), proto.join("run").join("launcher"))
    }

    pub fn with_run(proto: PathBuf, run: PathBuf) -> io::Result<Paths> {
        let system_root = std::env::var_os("SystemRoot").map(PathBuf::from).unwrap_or_else(|| PathBuf::from(r"C:\Windows"));
        let (root, java) = match find_jdk(&proto) {
            Some((root, java)) => (root, Some(java)),
            None => (proto.clone(), None),
        };
        let fixtures = proto.join("fixtures");
        std::fs::create_dir_all(&run)?;
        Ok(Paths {
            echo: fixtures.join("echo").join("target").join("release").join("fixture-echo.exe"),
            fake_server: fixtures.join("FakeServer.java"),
            step: fixtures.join("step.ps1"),
            fixtures,
            proto,
            root,
            java,
            run,
            powershell: system_root.join("System32").join("WindowsPowerShell").join("v1.0").join("powershell.exe"),
            cmd: system_root.join("System32").join("cmd.exe"),
        })
    }

    pub fn logs(&self) -> PathBuf {
        self.run.join("logs")
    }

    pub fn markers(&self) -> PathBuf {
        self.run.join("markers")
    }
}

/// Control API access of a started fake server (plan 3.2: token in the environment, instanceId).
#[derive(Debug, Clone)]
pub struct ApiAccess {
    pub port: u16,
    pub token: String,
    pub instance_id: String,
}

/// A process in the table.
#[derive(Debug)]
pub struct Managed {
    pub id: u64,
    pub component: String,
    pub label: String,
    pub pid: u32,
    pub created_at: u64,
    pub image: String,
    pub cmd_sha256: String,
    pub cwd: String,
    pub session_id: u32,
    pub job: JobMode,
    pub ownership: Ownership,
    /// starting · running · ready · stopping · saving · exited · killed · gone
    pub state: String,
    pub exit_code: Option<u32>,
    pub started_at: String,
    pub stdout: PathBuf,
    pub stderr: PathBuf,
    pub encoding: Encoding,
    pub api: Option<ApiAccess>,
    pub token_dpapi: Option<String>,
    pub marker: Option<PathBuf>,
    /// After the exit of a server: was the save marker there?
    pub saved: Option<bool>,
    pub handle: Option<Arc<OwnedHandle>>,
    pub tail: Tail,
    /// The timeout question of E5 is open.
    pub question: bool,
    pub answer: Option<TimeoutAnswer>,
    pub note: Option<String>,
}

impl Managed {
    pub fn alive(&self) -> bool {
        !matches!(self.state.as_str(), "exited" | "killed" | "gone")
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "lowercase")]
pub enum WindowMode {
    Visible,
    Hidden,
    /// Hidden with the WebView destroyed (E4); the window is created again from the config.
    Destroyed,
}

#[derive(Debug)]
pub struct CoreState {
    pub processes: Vec<Managed>,
    pub events: VecDeque<LauncherEvent>,
    pub e1: Option<E1Report>,
    pub e2: Option<E2Report>,
    pub quitting: bool,
    pub window_mode: WindowMode,
    pub tray_notified: bool,
    pub watch_error: Option<String>,
}

impl Default for CoreState {
    fn default() -> Self {
        Self {
            processes: Vec::new(),
            events: VecDeque::new(),
            e1: None,
            e2: None,
            quitting: false,
            window_mode: WindowMode::Visible,
            tray_notified: false,
            watch_error: None,
        }
    }
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ProcessView {
    pub id: u64,
    pub component: String,
    pub label: String,
    pub pid: u32,
    pub image: String,
    pub job: JobMode,
    pub ownership: Ownership,
    pub state: String,
    pub started_at: String,
    pub exit_code: Option<u32>,
    pub stdout_lines: u64,
    pub stderr_lines: u64,
    pub can_stop: bool,
    pub stop_question: bool,
    pub saved: Option<bool>,
    pub note: Option<String>,
    pub port: Option<u16>,
    pub encoding: Encoding,
    pub tail: Vec<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct JobInfo {
    pub launcher_in_job: Option<bool>,
    pub outer_limit_flags: Option<u32>,
    pub server_plan: Option<ServerJobPlan>,
    pub expendable_job: bool,
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Snapshot {
    pub v: u32,
    pub taken_at_unix_ms: u64,
    pub root: String,
    pub proto: String,
    pub launcher_pid: u32,
    pub processes: Vec<ProcessView>,
    pub events: Vec<LauncherEvent>,
    pub e1: Option<E1Report>,
    pub e2: Option<E2Report>,
    pub job: JobInfo,
    pub windows_now: WindowStats,
    pub watch_error: Option<String>,
    pub quitting: bool,
    pub window_mode: WindowMode,
    pub world_running: bool,
    pub oem_codepage: u32,
}

pub struct Core {
    pub paths: Paths,
    pub root: String,
    pub session: u32,
    pub launcher: LauncherInfo,
    pub self_job: Result<SelfJob, String>,
    pub job: Result<Job, String>,
    state: Mutex<CoreState>,
    registry: RegistryFile,
    registry_lock: Mutex<()>,
    next_id: AtomicU64,
    next_op: AtomicU64,
    attention: Mutex<Option<AttentionHook>>,
}

type AttentionHook = Box<dyn Fn() + Send + Sync>;

impl Core {
    pub fn new(paths: Paths) -> io::Result<Arc<Core>> {
        let root = registry::normalize(&paths.root)?;
        let session = crate::proc::current_session()?;
        let me = crate::proc::open_process(std::process::id(), false)?;
        let launcher = LauncherInfo {
            pid: std::process::id(),
            created_at: crate::proc::creation_time(me.raw())?,
            started_at: win::iso_now(),
        };
        let registry = RegistryFile::new(paths.run.join("registry.json"));
        Ok(Arc::new(Core {
            root,
            session,
            launcher,
            self_job: job::self_job().map_err(|e| e.to_string()),
            job: Job::kill_on_close().map_err(|e| e.to_string()),
            state: Mutex::new(CoreState::default()),
            registry,
            registry_lock: Mutex::new(()),
            next_id: AtomicU64::new(1),
            next_op: AtomicU64::new(1),
            attention: Mutex::new(None),
            paths,
        }))
    }

    pub fn lock(&self) -> MutexGuard<'_, CoreState> {
        self.state.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    pub fn next_id(&self) -> u64 {
        self.next_id.fetch_add(1, Ordering::Relaxed)
    }

    pub fn next_operation(&self) -> String {
        format!("op-{}", self.next_op.fetch_add(1, Ordering::Relaxed))
    }

    pub fn registry_file(&self) -> &RegistryFile {
        &self.registry
    }

    pub fn push_event(&self, event: LauncherEvent) {
        let mut s = self.lock();
        if s.events.len() == JOURNAL_KEEP {
            s.events.pop_front();
        }
        s.events.push_back(event);
    }

    /// A journal line of the launcher itself: dictionary key and arguments, no human text (plan 6.3).
    pub fn log(&self, level: LogLevel, component: &str, key: &str, args: Map<String, Value>) {
        self.push_event(LauncherEvent::new("launcher", component, EventBody::Log { level }, key, args));
    }

    /// The user has to act (E5 timeout question): journal line, then the attention hook (shows the window).
    pub fn need(&self, component: &str, key: &str, args: Map<String, Value>) {
        self.push_event(LauncherEvent::new("launcher", component, EventBody::Need, key, args));
        let hook = self.attention.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
        if let Some(hook) = hook.as_ref() {
            hook();
        }
    }

    pub fn set_attention(&self, hook: AttentionHook) {
        *self.attention.lock().unwrap_or_else(|poisoned| poisoned.into_inner()) = Some(hook);
    }

    pub fn add_process(&self, managed: Managed) {
        let mut s = self.lock();
        s.processes.push(managed);
        // Keep live rows and the newest finished ones.
        while s.processes.len() > TABLE_KEEP {
            match s.processes.iter().position(|p| !p.alive()) {
                Some(index) => {
                    s.processes.remove(index);
                }
                None => break,
            }
        }
    }

    pub fn with_process<T>(&self, id: u64, f: impl FnOnce(&mut Managed) -> T) -> Option<T> {
        let mut s = self.lock();
        s.processes.iter_mut().find(|p| p.id == id).map(f)
    }

    /// A launcher-owned server is alive: closing the window hides it into the tray (E4).
    pub fn world_running(&self) -> bool {
        self.lock()
            .processes
            .iter()
            .any(|p| p.component == "game_server" && p.ownership == Ownership::Owned && p.alive())
    }

    fn entry_of(&self, p: &Managed) -> RegEntry {
        RegEntry {
            component: p.component.clone(),
            pid: p.pid,
            created_at: p.created_at,
            image: p.image.clone(),
            cmd_sha256: p.cmd_sha256.clone(),
            cwd: p.cwd.clone(),
            session_id: p.session_id,
            instance_id: p.api.as_ref().map(|a| a.instance_id.clone()),
            ports: p.api.as_ref().map(|a| vec![a.port]).unwrap_or_default(),
            job: p.job,
            stdout: p.stdout.to_string_lossy().into_owned(),
            stderr: p.stderr.to_string_lossy().into_owned(),
            started_at: p.started_at.clone(),
            state: p.state.clone(),
            token_dpapi: p.token_dpapi.clone(),
            marker: p.marker.as_ref().map(|m| m.to_string_lossy().into_owned()),
        }
    }

    /// Writes the live owned and unmanaged processes (plan 4.2); serialized so a newer table is never overwritten
    /// by an older one.
    pub fn save_registry(&self) -> io::Result<()> {
        let _guard = self.registry_lock.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
        let processes = {
            let s = self.lock();
            s.processes
                .iter()
                .filter(|p| p.alive() && matches!(p.ownership, Ownership::Owned | Ownership::Unmanaged))
                .map(|p| self.entry_of(p))
                .collect()
        };
        self.registry.save(&Registry {
            v: registry::REGISTRY_VERSION,
            root: self.root.clone(),
            launcher: self.launcher.clone(),
            processes,
        })
    }

    pub fn save_registry_logged(&self) {
        if let Err(e) = self.save_registry() {
            self.log(
                LogLevel::Error,
                "registry",
                "registry.save_failed",
                crate::events::args([("error", Value::from(e.to_string()))]),
            );
        }
    }

    pub fn job_info(&self) -> JobInfo {
        let (in_job, flags, plan, mut error) = match &self.self_job {
            Ok(me) => (Some(me.in_job), me.limit_flags, Some(job::server_job_plan(me)), None),
            Err(e) => (None, None, None, Some(e.clone())),
        };
        if let Err(e) = &self.job {
            error = Some(e.clone());
        }
        JobInfo {
            launcher_in_job: in_job,
            outer_limit_flags: flags,
            server_plan: plan,
            expendable_job: self.job.is_ok(),
            error,
        }
    }

    pub fn snapshot(&self) -> Snapshot {
        let job = self.job_info();
        let s = self.lock();
        let processes = s
            .processes
            .iter()
            .map(|p| ProcessView {
                id: p.id,
                component: p.component.clone(),
                label: p.label.clone(),
                pid: p.pid,
                image: p.image.clone(),
                job: p.job,
                ownership: p.ownership,
                state: p.state.clone(),
                started_at: p.started_at.clone(),
                exit_code: p.exit_code,
                stdout_lines: p.tail.stdout_lines,
                stderr_lines: p.tail.stderr_lines,
                can_stop: p.alive() && crate::proc::stop::stop_method(&p.component, p.ownership).is_ok(),
                stop_question: p.question,
                saved: p.saved,
                note: p.note.clone(),
                port: p.api.as_ref().map(|a| a.port),
                encoding: p.encoding,
                tail: p.tail.last.iter().cloned().collect(),
            })
            .collect();
        let world_running = s
            .processes
            .iter()
            .any(|p| p.component == "game_server" && p.ownership == Ownership::Owned && p.alive());
        Snapshot {
            v: SNAPSHOT_VERSION,
            taken_at_unix_ms: win::unix_ms_now(),
            root: self.root.clone(),
            proto: self.paths.proto.to_string_lossy().into_owned(),
            launcher_pid: self.launcher.pid,
            processes,
            events: s.events.iter().cloned().collect(),
            e1: s.e1.clone(),
            e2: s.e2.clone(),
            job,
            windows_now: window_watch::stats(),
            watch_error: s.watch_error.clone(),
            quitting: s.quitting,
            window_mode: s.window_mode,
            world_running,
            oem_codepage: win::oem_codepage(),
        }
    }
}
