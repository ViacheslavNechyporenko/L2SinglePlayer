// Starting the fixtures as launcher components, the per-process watcher (exit, output tail, events, readiness),
// stopping (E5), adoption after a restart (E6 b) and "quit the launcher" (E5).

use std::net::{Ipv4Addr, TcpListener};
use std::path::PathBuf;
use std::sync::Arc;
use std::time::Duration;

use serde::Deserialize;
use serde_json::Value;

use crate::launcher_core::{ApiAccess, Core, Managed};
use crate::events::{self, args, LogLevel};
use crate::proc::job::{self, ServerJobPlan};
use crate::proc::spawn::{self, CmdArgs, Encoding, SpawnSpec, Spawned, TailReader};
use crate::proc::stop::{self, StopMethod, TimeoutAnswer, WaitResult, API_PREFIX};
use crate::proc::{self as process};
use crate::registry::{self, IdentityCheck, JobMode, Ownership, Probe};
use crate::watch::windows as window_watch;
use crate::win::{self, OwnedHandle};

/// Ports the fixtures must never take (task 04.12: MariaDB, LLM, map editor, Vite, login, game).
pub const RESERVED_PORTS: [u16; 8] = [3306, 3307, 8080, 8081, 8787, 1420, 2106, 7777];
/// How long a stop may take before the user is asked "wait / force" (seconds).
pub const STOP_TIMEOUT_SECS: u64 = 20;
pub const CONTROL_TOKEN_ENV: &str = "L2SP_CONTROL_TOKEN";
pub const INSTANCE_ID_ENV: &str = "L2SP_INSTANCE_ID";

/// A free loopback port outside the reserved list (the OS picks from the ephemeral range).
pub fn free_port() -> std::io::Result<u16> {
    for _ in 0..20 {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0))?;
        let port = listener.local_addr()?.port();
        if !RESERVED_PORTS.contains(&port) {
            return Ok(port);
        }
    }
    Err(std::io::Error::other("no free port outside the reserved list"))
}

fn log_name(component: &str, id: u64) -> (String, String) {
    let stamp = win::unix_ms_now();
    (
        format!("{component}.{id}.{stamp}.out.log"),
        format!("{component}.{id}.{stamp}.err.log"),
    )
}

#[derive(Debug, Clone, Copy, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EchoOptions {
    pub lines: u32,
    pub child: bool,
    pub hang: bool,
}

#[derive(Debug, Clone, Copy, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FakeServerOptions {
    pub gui: bool,
    pub hang_save: bool,
    /// Pause of the fake save in the shutdown hook, ms (the real server: 5000, Shutdown.java:538).
    pub save_ms: u32,
}

#[derive(Debug, Clone, Copy, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StepOptions {
    pub phases: u32,
    pub ask_input: bool,
    pub exit_code: i32,
    pub fail: bool,
    pub cyrillic: bool,
}

pub fn echo_args(o: &EchoOptions) -> Vec<String> {
    let mut a = vec!["--lines".to_string(), o.lines.to_string()];
    if o.child {
        a.push("--child".into());
    }
    if o.hang {
        a.push("--hang".into());
    }
    a
}

pub fn step_args(core: &Core, o: &StepOptions) -> Vec<String> {
    let mut a: Vec<String> = ["-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File"]
        .iter()
        .map(|s| s.to_string())
        .collect();
    a.push(core.paths.step.to_string_lossy().into_owned());
    a.extend(["-Phases".to_string(), o.phases.to_string(), "-ExitCode".to_string(), o.exit_code.to_string()]);
    if o.ask_input {
        a.push("-AskInput".into());
    }
    if o.fail {
        a.push("-Fail".into());
    }
    if o.cyrillic {
        a.push("-Cyrillic".into());
    }
    a
}

/// Java arguments of the fake server: source launch from the project JDK, UTF-8 output (plan 5.3 E2), no
/// hsperfdata in %TEMP%.
pub fn fake_server_args(core: &Core, port: u16, marker: &std::path::Path, o: &FakeServerOptions) -> Vec<String> {
    let mut a: Vec<String> = ["-XX:-UsePerfData", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8"]
        .iter()
        .map(|s| s.to_string())
        .collect();
    a.push(core.paths.fake_server.to_string_lossy().into_owned());
    a.extend([
        "--port".to_string(),
        port.to_string(),
        "--marker".to_string(),
        marker.to_string_lossy().into_owned(),
        "--save-ms".to_string(),
        o.save_ms.to_string(),
    ]);
    if o.gui {
        a.push("--gui".into());
    }
    if o.hang_save {
        a.push("--hang-save".into());
    }
    a
}

/// What a component start needs besides the spawn itself.
pub struct Launch {
    pub component: &'static str,
    pub label: String,
    pub spec: SpawnSpec,
    pub in_job: bool,
    pub encoding: Encoding,
    pub api: Option<ApiAccess>,
    pub marker: Option<PathBuf>,
}

/// Spawns the process the launcher way (job before resume, window detector knows the root first).
pub fn spawn_tracked(core: &Core, spec: &SpawnSpec, in_job: bool) -> std::io::Result<Spawned> {
    let job = if in_job {
        Some(core.job.as_ref().map_err(|e| std::io::Error::other(e.clone()))?)
    } else {
        None
    };
    spawn::spawn(spec, job, &mut |pid| window_watch::track(pid))
}

pub fn launch(core: &Arc<Core>, l: Launch) -> Result<u64, String> {
    let id = core.next_id();
    let spawned = spawn_tracked(core, &l.spec, l.in_job).map_err(|e| {
        core.log(
            LogLevel::Error,
            l.component,
            "proc.spawn_failed",
            args([("label", Value::from(l.label.clone())), ("error", Value::from(e.to_string()))]),
        );
        e.to_string()
    })?;
    let token_dpapi = match &l.api {
        Some(api) => Some(win::base64url(&win::dpapi_protect(api.token.as_bytes()).map_err(|e| e.to_string())?)),
        None => None,
    };
    let in_our_job = match (&core.job, l.in_job) {
        (Ok(job), true) => job.contains(spawned.process.raw()).unwrap_or(false),
        _ => false,
    };
    let handle = Arc::new(spawned.process);
    core.add_process(Managed {
        id,
        component: l.component.to_string(),
        label: l.label.clone(),
        pid: spawned.pid,
        created_at: spawned.created_at,
        image: spawned.image.clone(),
        cmd_sha256: registry::cmd_sha256(&spawned.command_line).unwrap_or_default(),
        cwd: l.spec.cwd.to_string_lossy().into_owned(),
        session_id: process::session_of(spawned.pid).unwrap_or(core.session),
        job: if l.in_job { JobMode::KillOnClose } else { JobMode::None },
        ownership: Ownership::Owned,
        state: if l.api.is_some() { "starting".into() } else { "running".into() },
        exit_code: None,
        started_at: win::iso_now(),
        stdout: l.spec.stdout.clone(),
        stderr: l.spec.stderr.clone(),
        encoding: l.encoding,
        api: l.api.clone(),
        token_dpapi,
        marker: l.marker.clone(),
        saved: None,
        handle: Some(handle.clone()),
        tail: Default::default(),
        question: false,
        answer: None,
        note: None,
    });
    core.log(
        LogLevel::Info,
        l.component,
        "proc.started",
        args([
            ("id", Value::from(id)),
            ("pid", Value::from(spawned.pid)),
            ("label", Value::from(l.label)),
            ("inJob", Value::from(in_our_job)),
        ]),
    );
    core.save_registry_logged();
    start_watcher(core, id, handle, l.spec.stdout, l.spec.stderr, l.encoding);
    Ok(id)
}

pub fn start_echo(core: &Arc<Core>, o: EchoOptions, component: &'static str) -> Result<u64, String> {
    if !core.paths.echo.is_file() {
        return Err(format!("{} not built (cargo build --release in fixtures\\echo)", core.paths.echo.display()));
    }
    let id_hint = core.next_id();
    let (out, err) = log_name(component, id_hint);
    let a = echo_args(&o);
    launch(
        core,
        Launch {
            component,
            label: format!("fixture-echo {}", a.join(" ")),
            spec: SpawnSpec {
                program: core.paths.echo.clone(),
                args: CmdArgs::List(a),
                cwd: core.paths.fixtures.clone(),
                env_set: Vec::new(),
                env_remove: vec![CONTROL_TOKEN_ENV.into()],
                stdout: core.paths.logs().join(out),
                stderr: core.paths.logs().join(err),
                breakaway: false,
            },
            // "client" is a user process (plan 4.4): no Job.
            in_job: component != "client",
            encoding: Encoding::Utf8,
            api: None,
            marker: None,
        },
    )
}

pub fn start_step(core: &Arc<Core>, o: StepOptions) -> Result<u64, String> {
    let id_hint = core.next_id();
    let (out, err) = log_name("setup_step", id_hint);
    let a = step_args(core, &o);
    let op = core.next_operation();
    launch(
        core,
        Launch {
            component: "setup_step",
            label: format!("step.ps1 {}", a[6..].join(" ")),
            spec: SpawnSpec {
                program: core.paths.powershell.clone(),
                args: CmdArgs::List(a),
                cwd: core.paths.fixtures.clone(),
                env_set: vec![("L2SP_OPERATION_ID".into(), op), ("L2SP_EVENTS".into(), "jsonl".into())],
                env_remove: vec![CONTROL_TOKEN_ENV.into()],
                stdout: core.paths.logs().join(out),
                stderr: core.paths.logs().join(err),
                breakaway: false,
            },
            in_job: true,
            encoding: Encoding::Oem,
            api: None,
            marker: None,
        },
    )
}

/// Server start: outside our Job; out of an outer Job if it allows (plan 4.4). Returns (spec, api, marker).
pub fn fake_server_spec(core: &Core, o: &FakeServerOptions) -> Result<(SpawnSpec, ApiAccess, PathBuf), String> {
    let java = core.paths.java.clone().ok_or("no tools\\jdk-27* above the prototype folder")?;
    let port = free_port().map_err(|e| e.to_string())?;
    let token = win::base64url(&win::random_bytes(32).map_err(|e| e.to_string())?);
    let instance_id = win::new_uuid_v4().map_err(|e| e.to_string())?;
    let marker = core.paths.markers().join(format!("{instance_id}.saved"));
    std::fs::create_dir_all(core.paths.markers()).map_err(|e| e.to_string())?;
    let plan = core.self_job.as_ref().map(job::server_job_plan).unwrap_or(ServerJobPlan::Plain);
    let id_hint = core.next_id();
    let (out, err) = log_name("game_server", id_hint);
    let spec = SpawnSpec {
        program: java,
        args: CmdArgs::List(fake_server_args(core, port, &marker, o)),
        cwd: core.paths.fixtures.clone(),
        env_set: vec![(CONTROL_TOKEN_ENV.into(), token.clone()), (INSTANCE_ID_ENV.into(), instance_id.clone())],
        env_remove: Vec::new(),
        stdout: core.paths.logs().join(out),
        stderr: core.paths.logs().join(err),
        breakaway: job::needs_breakaway_flag(plan),
    };
    Ok((
        spec,
        ApiAccess {
            port,
            token,
            instance_id,
        },
        marker,
    ))
}

pub fn start_fake_server(core: &Arc<Core>, o: FakeServerOptions) -> Result<u64, String> {
    let (spec, api, marker) = fake_server_spec(core, &o)?;
    if let Ok(me) = &core.self_job {
        let plan = job::server_job_plan(me);
        if plan == ServerJobPlan::Inherits {
            core.log(LogLevel::Warn, "game_server", "job.server_inherits_outer_job", args([]));
        }
    }
    let label = format!("FakeServer :{}{}{}", api.port, if o.gui { " --gui" } else { "" }, if o.hang_save { " --hang-save" } else { "" });
    launch(
        core,
        Launch {
            component: "game_server",
            label,
            spec,
            in_job: false,
            encoding: Encoding::Utf8,
            api: Some(api),
            marker: Some(marker),
        },
    )
}

/// `GET /status` -> state for the table (plan 3.4: starting · running · stopping · saving, `ready`).
fn api_state(api: &ApiAccess) -> Option<String> {
    let reply = stop::request(
        api.port,
        "GET",
        &format!("{API_PREFIX}/status"),
        Some(&api.token),
        None,
        Duration::from_secs(2),
    )
    .ok()?;
    if reply.status != 200 {
        return None;
    }
    let v: Value = serde_json::from_str(&reply.body).ok()?;
    let state = v.get("state")?.as_str()?;
    if state == "running" && v.get("ready").and_then(Value::as_bool) == Some(true) {
        Some("ready".into())
    } else {
        Some(state.to_string())
    }
}

/// One thread per process: output tail and events every 250 ms, server state every second, exit code, marker.
pub fn start_watcher(
    core: &Arc<Core>,
    id: u64,
    handle: Arc<OwnedHandle>,
    stdout: PathBuf,
    stderr: PathBuf,
    encoding: Encoding,
) {
    let core = core.clone();
    let _ = std::thread::Builder::new().name(format!("proc-{id}")).spawn(move || {
        let mut out = TailReader::new(stdout, encoding);
        let mut err = TailReader::new(stderr, encoding);
        let mut tick = 0u64;
        loop {
            let exited = process::wait_exit(handle.raw(), 250);
            let (out_lines, err_lines) = if exited {
                (out.finish().unwrap_or_default(), err.finish().unwrap_or_default())
            } else {
                (out.poll().unwrap_or_default(), err.poll().unwrap_or_default())
            };
            for line in &out_lines {
                if let Some(parsed) = events::parse_line(line) {
                    match parsed {
                        Ok(event) => core.push_event(event),
                        Err(e) => core.log(
                            LogLevel::Warn,
                            "events",
                            "events.bad_line",
                            args([("id", Value::from(id)), ("error", Value::from(e))]),
                        ),
                    }
                }
            }
            let api = core.with_process(id, |p| {
                for line in out_lines {
                    p.tail.push("out", line);
                }
                for line in err_lines {
                    p.tail.push("err", line);
                }
                p.tail.stdout_lines = out.lines;
                p.tail.stderr_lines = err.lines;
                p.api.clone().filter(|_| matches!(p.state.as_str(), "starting" | "running" | "ready" | "stopping"))
            });
            if !exited {
                if let Some(Some(api)) = api {
                    if tick.is_multiple_of(4) {
                        if let Some(state) = api_state(&api) {
                            core.with_process(id, |p| {
                                if p.alive() && p.state != "killed" {
                                    p.state = state;
                                }
                            });
                        }
                    }
                }
                tick += 1;
                continue;
            }
            let code = process::exit_code(handle.raw()).ok().flatten();
            let saved = core.with_process(id, |p| {
                p.exit_code = code;
                if p.state != "killed" {
                    p.state = "exited".into();
                }
                p.question = false;
                p.saved = p.marker.as_ref().map(|m| m.is_file());
                (p.component.clone(), p.saved, p.state.clone())
            });
            if let Some((component, saved, state)) = saved {
                let mut a = args([("id", Value::from(id)), ("state", Value::from(state))]);
                a.insert("exitCode".into(), code.map(Value::from).unwrap_or(Value::Null));
                if let Some(saved) = saved {
                    a.insert("saveMarker".into(), Value::from(saved));
                }
                core.log(LogLevel::Info, &component, "proc.exited", a);
            }
            core.save_registry_logged();
            break;
        }
    });
}

/// Terminates an expendable process and its descendants that are in our Job (never anything outside it).
fn terminate_tree(core: &Core, pid: u32, handle: &OwnedHandle) -> Result<(), String> {
    if let Ok(job) = &core.job {
        if let (Ok(ids), Ok(parents)) = (job.process_ids(), win::process_parents()) {
            for child in ids.into_iter().filter(|&c| c != pid) {
                if win::descends_from(child, &|p| p == pid, &parents) {
                    if let Ok(h) = process::open_process(child, true) {
                        if job.contains(h.raw()).unwrap_or(false) {
                            let _ = process::terminate(h.raw(), 1);
                        }
                    }
                }
            }
        }
    }
    process::terminate(handle.raw(), 1).map_err(|e| e.to_string())
}

/// Stop button: API for the server (in a thread), terminate for expendables, refusal for the rest.
pub fn stop_process(core: &Arc<Core>, id: u64) -> Result<(), String> {
    let (component, ownership, pid, handle, alive) = core
        .with_process(id, |p| (p.component.clone(), p.ownership, p.pid, p.handle.clone(), p.alive()))
        .ok_or("no such process")?;
    if !alive {
        return Err("process has already exited".into());
    }
    match stop::stop_method(&component, ownership) {
        Err(refusal) => {
            core.log(
                LogLevel::Warn,
                &component,
                "stop.refused",
                args([("id", Value::from(id)), ("reason", serde_json::to_value(refusal).unwrap_or(Value::Null))]),
            );
            Err(format!("refused: {refusal:?}"))
        }
        Ok(StopMethod::Terminate) => {
            let handle = handle.ok_or("no handle")?;
            terminate_tree(core, pid, &handle)?;
            core.with_process(id, |p| p.state = "killed".into());
            core.log(LogLevel::Info, &component, "stop.terminated", args([("id", Value::from(id))]));
            Ok(())
        }
        Ok(StopMethod::Api) => {
            let core = core.clone();
            std::thread::spawn(move || {
                stop_server(&core, id);
            });
            Ok(())
        }
    }
}

/// E5 stop of the server with the standard timeout.
pub fn stop_server(core: &Arc<Core>, id: u64) -> Option<WaitResult> {
    stop_server_with(core, id, Duration::from_secs(STOP_TIMEOUT_SECS))
}

/// E5 stop of the server: POST /shutdown, wait, timeout question (default wait), force = TerminateProcess.
pub fn stop_server_with(core: &Arc<Core>, id: u64, timeout: Duration) -> Option<WaitResult> {
    let (api, handle, component) = core.with_process(id, |p| (p.api.clone(), p.handle.clone(), p.component.clone()))?;
    let (api, handle) = (api?, handle?);
    core.with_process(id, |p| p.state = "stopping".into());
    let reply = stop::request(
        api.port,
        "POST",
        &format!("{API_PREFIX}/shutdown"),
        Some(&api.token),
        Some("{}"),
        Duration::from_secs(3),
    );
    let classified = match reply {
        Ok(reply) => stop::classify_shutdown(&reply),
        Err(e) => {
            core.log(
                LogLevel::Error,
                &component,
                "stop.api_unreachable",
                args([("id", Value::from(id)), ("error", Value::from(e.to_string()))]),
            );
            return None;
        }
    };
    core.log(
        LogLevel::Info,
        &component,
        "stop.shutdown_sent",
        args([("id", Value::from(id)), ("reply", serde_json::to_value(&classified).unwrap_or(Value::Null))]),
    );
    if !stop::shutdown_in_progress(&classified) {
        return None;
    }
    let raw = handle.raw();
    let core_ask = core.clone();
    let comp = component.clone();
    let result = stop::wait_loop(
        timeout,
        Duration::from_millis(250),
        &mut |d| process::wait_exit(raw, d.as_millis() as u32),
        &mut || core.with_process(id, |p| p.answer.take()).flatten(),
        &mut |open| {
            core_ask.with_process(id, |p| p.question = open);
            if open {
                core_ask.need(
                    &comp,
                    "stop.timeout_question",
                    args([("id", Value::from(id)), ("seconds", Value::from(timeout.as_secs()))]),
                );
            }
        },
    );
    if result == WaitResult::Forced {
        let _ = process::terminate(raw, 1);
        core.with_process(id, |p| p.state = "killed".into());
        core.log(LogLevel::Warn, &component, "stop.forced_no_save_guarantee", args([("id", Value::from(id))]));
    }
    // Let the watcher record exit code and marker.
    for _ in 0..40 {
        if core.with_process(id, |p| p.saved.is_some() || (p.marker.is_none() && !p.alive())) == Some(true) {
            break;
        }
        std::thread::sleep(Duration::from_millis(100));
    }
    Some(result)
}

pub fn answer_stop(core: &Core, id: u64, force: bool) -> Result<(), String> {
    core.with_process(id, |p| {
        if p.question {
            p.answer = Some(if force { TimeoutAnswer::Force } else { TimeoutAnswer::Wait });
            Ok(())
        } else {
            Err("no open question".to_string())
        }
    })
    .ok_or("no such process")?
}

/// E6 b: read the registry left by a previous launcher and check every entry (plan 4.3, 4.5).
pub fn adopt(core: &Arc<Core>) {
    let loaded = match core.registry_file().load() {
        Ok(loaded) => loaded,
        Err(e) => {
            core.log(LogLevel::Error, "registry", "registry.unreadable", args([("error", Value::from(e.to_string()))]));
            None
        }
    };
    if let Some(old) = loaded {
        for entry in old.processes {
            let probe = registry::probe_pid(entry.pid);
            let mut identity = || -> IdentityCheck {
                let (Some(port), Some(token)) = (entry.ports.first().copied(), entry.token_dpapi.as_deref()) else {
                    return IdentityCheck::NoApi;
                };
                let token = win::base64url_decode(token)
                    .and_then(|b| win::dpapi_unprotect(&b).ok())
                    .and_then(|b| String::from_utf8(b).ok());
                let Some(token) = token else {
                    return IdentityCheck::NoApi;
                };
                match stop::identity(port, &token) {
                    Ok(id) if Some(&id.instance_id) == entry.instance_id.as_ref() => IdentityCheck::Matched,
                    Ok(_) => IdentityCheck::Mismatch,
                    Err(_) => IdentityCheck::NoApi,
                }
            };
            let ownership = registry::classify(&entry, &probe, core.session, &core.root, &mut identity);
            core.log(
                LogLevel::Info,
                &entry.component,
                "adopt.checked",
                args([
                    ("pid", Value::from(entry.pid)),
                    ("ownership", serde_json::to_value(ownership).unwrap_or(Value::Null)),
                ]),
            );
            if !matches!(ownership, Ownership::Owned | Ownership::Unmanaged) {
                continue;
            }
            adopt_entry(core, entry, ownership, &probe);
        }
    }
    core.save_registry_logged();
}

fn adopt_entry(core: &Arc<Core>, entry: registry::RegEntry, ownership: Ownership, probe: &Probe) {
    let id = core.next_id();
    let handle = if ownership == Ownership::Owned {
        process::open_process(entry.pid, true)
            .or_else(|_| process::open_process(entry.pid, false))
            .ok()
            .map(Arc::new)
    } else {
        None
    };
    let api = match (ownership, entry.ports.first(), entry.token_dpapi.as_deref(), &entry.instance_id) {
        (Ownership::Owned, Some(&port), Some(token), Some(instance)) => win::base64url_decode(token)
            .and_then(|b| win::dpapi_unprotect(&b).ok())
            .and_then(|b| String::from_utf8(b).ok())
            .map(|token| ApiAccess {
                port,
                token,
                instance_id: instance.clone(),
            }),
        _ => None,
    };
    let encoding = if entry.component == "setup_step" { Encoding::Oem } else { Encoding::Utf8 };
    let image = match probe {
        Probe::Opened(f) => f.image.clone(),
        Probe::NotOpened => entry.image.clone(),
    };
    core.add_process(Managed {
        id,
        component: entry.component.clone(),
        label: format!("{} (adopted)", entry.component),
        pid: entry.pid,
        created_at: entry.created_at,
        image,
        cmd_sha256: entry.cmd_sha256.clone(),
        cwd: entry.cwd.clone(),
        session_id: entry.session_id,
        job: entry.job,
        ownership,
        state: "running".into(),
        exit_code: None,
        started_at: entry.started_at.clone(),
        stdout: PathBuf::from(&entry.stdout),
        stderr: PathBuf::from(&entry.stderr),
        encoding,
        api,
        token_dpapi: entry.token_dpapi.clone(),
        marker: entry.marker.as_ref().map(PathBuf::from),
        saved: None,
        handle: handle.clone(),
        tail: Default::default(),
        question: false,
        answer: None,
        note: (ownership == Ownership::Unmanaged).then(|| "adopt.unmanaged_no_stop".to_string()),
    });
    if let Some(handle) = handle {
        start_watcher(core, id, handle, PathBuf::from(entry.stdout), PathBuf::from(entry.stderr), encoding);
    }
}

/// E5 "quit": stop owned servers through the API (with the timeout question), then end the Job of
/// expendables, then `exit()`. Unmanaged servers and the client are left running.
pub fn quit(core: &Arc<Core>, exit: Box<dyn FnOnce() + Send>) {
    {
        let mut s = core.lock();
        if s.quitting {
            return;
        }
        s.quitting = true;
    }
    core.log(LogLevel::Info, "launcher", "quit.started", args([]));
    let servers: Vec<u64> = core
        .lock()
        .processes
        .iter()
        .filter(|p| p.component == "game_server" && p.ownership == Ownership::Owned && p.alive())
        .map(|p| p.id)
        .collect();
    for id in servers {
        match stop_server(core, id) {
            Some(WaitResult::Exited { .. }) => {
                let saved = core.with_process(id, |p| p.saved).flatten();
                core.log(
                    LogLevel::Info,
                    "game_server",
                    "quit.server_stopped",
                    args([("id", Value::from(id)), ("saveMarker", saved.map(Value::from).unwrap_or(Value::Null))]),
                );
            }
            Some(WaitResult::Forced) => {}
            None => core.log(LogLevel::Error, "game_server", "quit.server_not_stopped", args([("id", Value::from(id))])),
        }
    }
    let expendables = core
        .lock()
        .processes
        .iter()
        .filter(|p| p.job == JobMode::KillOnClose && p.alive())
        .count();
    if let Ok(job) = &core.job {
        if expendables > 0 {
            let _ = job.terminate(1);
            core.log(
                LogLevel::Info,
                "launcher",
                "quit.job_terminated",
                args([("processes", Value::from(expendables))]),
            );
            std::thread::sleep(Duration::from_millis(600));
        }
    }
    core.save_registry_logged();
    exit();
}
