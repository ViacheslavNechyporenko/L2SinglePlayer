// Automatic parts of the experiments (plan 5.3): E1 "no windows" (N starts of every kind with the window
// detector) and E2 "stdout / stderr" (line counts and encodings). Both write their report into the core.

use std::path::Path;
use std::sync::Arc;
use std::time::{Duration, Instant};

use serde::Serialize;
use serde_json::Value;

use crate::launcher_core::Core;
use crate::events::{self, args, EventBody, LogLevel};
use crate::launch::{self, EchoOptions, FakeServerOptions, StepOptions};
use crate::proc::spawn::{self, CmdArgs, SpawnSpec};
use crate::proc::stop::{self, API_PREFIX};
use crate::proc::{self as process};
use crate::watch::windows::{self as window_watch, WindowStats};
use crate::win;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct E1Kind {
    pub kind: String,
    pub command: String,
    pub runs: u32,
    pub ok: u32,
    pub failed: u32,
    pub total_ms: u64,
    pub last_error: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct E1Report {
    pub running: bool,
    pub runs_per_kind: u32,
    pub done: u32,
    pub total: u32,
    pub fake_server_gui: bool,
    pub started_at: String,
    pub finished_at: Option<String>,
    pub kinds: Vec<E1Kind>,
    pub windows: WindowStats,
    pub error: Option<String>,
}

pub const E1_KINDS: [&str; 5] = ["echo", "echo_child", "fake_server", "step_ps1", "cmd_c"];

/// Spec of one E1 run; the fake server comes with its API access.
fn e1_spec(core: &Core, kind: &str, gui: bool) -> Result<(SpawnSpec, bool, Option<crate::launcher_core::ApiAccess>), String> {
    let logs = core.paths.run.join("e1");
    let base = |program: &Path, args: CmdArgs| SpawnSpec {
        program: program.to_path_buf(),
        args,
        cwd: core.paths.fixtures.clone(),
        env_set: Vec::new(),
        env_remove: vec![launch::CONTROL_TOKEN_ENV.into()],
        stdout: logs.join(format!("{kind}.out.log")),
        stderr: logs.join(format!("{kind}.err.log")),
        breakaway: false,
    };
    let echo = core.paths.echo.clone();
    match kind {
        "echo" => Ok((base(&echo, CmdArgs::List(vec!["--lines".into(), "3".into()])), true, None)),
        "echo_child" => Ok((
            base(&echo, CmdArgs::List(vec!["--lines".into(), "3".into(), "--child".into()])),
            true,
            None,
        )),
        "step_ps1" => {
            let o = StepOptions {
                phases: 2,
                ask_input: false,
                exit_code: 0,
                fail: false,
                cyrillic: false,
            };
            Ok((base(&core.paths.powershell, CmdArgs::List(launch::step_args(core, &o))), true, None))
        }
        "cmd_c" => {
            // cmd.exe /d /c as the worst case of plan 5.3 E1; the outer quotes are removed by cmd itself.
            let raw = format!("/d /c \"\"{}\" --lines 3\"", echo.display());
            Ok((base(&core.paths.cmd, CmdArgs::Raw(raw)), true, None))
        }
        "fake_server" => {
            let o = FakeServerOptions {
                gui,
                hang_save: false,
                save_ms: 200,
            };
            let (mut spec, api, _marker) = launch::fake_server_spec(core, &o)?;
            spec.stdout = logs.join("fake_server.out.log");
            spec.stderr = logs.join("fake_server.err.log");
            Ok((spec, false, Some(api)))
        }
        other => Err(format!("unknown E1 kind {other}")),
    }
}

fn wait_api(port: u16, token: &str, limit: Duration) -> bool {
    let start = Instant::now();
    while start.elapsed() < limit {
        if stop::identity(port, token).is_ok() {
            return true;
        }
        std::thread::sleep(Duration::from_millis(150));
    }
    false
}

fn e1_run_one(core: &Core, kind: &str, gui: bool) -> Result<(), String> {
    let (spec, in_job, api) = e1_spec(core, kind, gui)?;
    let spawned = launch::spawn_tracked(core, &spec, in_job).map_err(|e| e.to_string())?;
    let handle = spawned.process;
    if let Some(api) = api {
        if !wait_api(api.port, &api.token, Duration::from_secs(40)) {
            let _ = process::terminate(handle.raw(), 1);
            return Err("fake server API did not answer in 40 s".into());
        }
        let reply = stop::request(
            api.port,
            "POST",
            &format!("{API_PREFIX}/shutdown"),
            Some(&api.token),
            Some(r#"{"seconds":1}"#),
            Duration::from_secs(3),
        )
        .map_err(|e| e.to_string())?;
        if reply.status != 202 {
            let _ = process::terminate(handle.raw(), 1);
            return Err(format!("shutdown: HTTP {}", reply.status));
        }
    }
    if !process::wait_exit(handle.raw(), 40_000) {
        let _ = process::terminate(handle.raw(), 1);
        return Err("no exit in 40 s".into());
    }
    match process::exit_code(handle.raw()).map_err(|e| e.to_string())? {
        Some(0) => Ok(()),
        Some(code) => Err(format!("exit code {code}")),
        None => Err("still running".into()),
    }
}

/// E1: `runs` starts of every kind, one after another, with the window counters reset at the start.
/// The window detector must be running (WindowWatch::start). Progress goes into `core.e1`.
pub fn run_e1(core: &Arc<Core>, runs: u32, gui: bool) -> E1Report {
    let mut report = E1Report {
        running: true,
        runs_per_kind: runs,
        done: 0,
        total: runs * E1_KINDS.len() as u32,
        fake_server_gui: gui,
        started_at: win::iso_now(),
        finished_at: None,
        kinds: E1_KINDS
            .iter()
            .map(|k| E1Kind {
                kind: k.to_string(),
                command: e1_spec(core, k, gui)
                    .map(|(s, _, _)| spawn::command_line(&s.program, &s.args))
                    .unwrap_or_else(|e| e),
                runs: 0,
                ok: 0,
                failed: 0,
                total_ms: 0,
                last_error: None,
            })
            .collect(),
        windows: WindowStats::default(),
        error: None,
    };
    let missing: Vec<String> = [
        (&core.paths.echo, "fixtures\\echo (cargo build --release)"),
        (&core.paths.step, "fixtures\\step.ps1"),
        (&core.paths.fake_server, "fixtures\\FakeServer.java"),
    ]
    .iter()
    .filter(|(p, _)| !p.is_file())
    .map(|(_, what)| what.to_string())
    .collect();
    if core.paths.java.is_none() || !missing.is_empty() {
        report.running = false;
        report.error = Some(format!("missing: {} {}", missing.join(", "), if core.paths.java.is_none() { "JDK 27" } else { "" }));
        core.lock().e1 = Some(report.clone());
        return report;
    }
    window_watch::reset_stats();
    core.lock().e1 = Some(report.clone());
    core.log(LogLevel::Info, "e1", "e1.started", args([("runs", Value::from(runs))]));
    for (index, kind) in E1_KINDS.iter().enumerate() {
        for _ in 0..runs {
            let start = Instant::now();
            let result = e1_run_one(core, kind, gui);
            let k = &mut report.kinds[index];
            k.runs += 1;
            k.total_ms += start.elapsed().as_millis() as u64;
            match result {
                Ok(()) => k.ok += 1,
                Err(e) => {
                    k.failed += 1;
                    k.last_error = Some(e);
                }
            }
            report.done += 1;
            report.windows = window_watch::stats();
            core.lock().e1 = Some(report.clone());
        }
    }
    // Out-of-context events arrive through the hook thread's queue: give it time to drain.
    std::thread::sleep(Duration::from_millis(1500));
    report.windows = window_watch::stats();
    report.running = false;
    report.finished_at = Some(win::iso_now());
    core.lock().e1 = Some(report.clone());
    core.log(
        LogLevel::Info,
        "e1",
        "e1.finished",
        args([
            ("runs", Value::from(report.done)),
            ("consoleInTree", Value::from(report.windows.console_in_tree)),
            ("shownInTree", Value::from(report.windows.shown_in_tree)),
            ("createdInTree", Value::from(report.windows.created_in_tree)),
        ]),
    );
    report
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Check {
    pub name: String,
    pub expected: String,
    pub actual: String,
    pub ok: bool,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct E2Report {
    pub running: bool,
    pub oem_codepage: u32,
    pub checks: Vec<Check>,
    pub finished_at: Option<String>,
}

fn check(checks: &mut Vec<Check>, name: &str, expected: impl ToString, actual: impl ToString, ok: bool) {
    checks.push(Check {
        name: name.to_string(),
        expected: expected.to_string(),
        actual: actual.to_string(),
        ok,
    });
}

fn line_count(bytes: &[u8]) -> usize {
    bytes.split(|&b| b == b'\n').filter(|l| !l.is_empty()).count()
}

fn spawn_wait(core: &Core, spec: &SpawnSpec, in_job: bool, ms: u32) -> Result<Option<u32>, String> {
    let spawned = launch::spawn_tracked(core, spec, in_job).map_err(|e| e.to_string())?;
    if !process::wait_exit(spawned.process.raw(), ms) {
        let _ = process::terminate(spawned.process.raw(), 1);
        return Err("timeout".into());
    }
    process::exit_code(spawned.process.raw()).map_err(|e| e.to_string())
}

/// The text step.ps1 -Cyrillic builds from code points (the script itself stays ASCII).
pub const STEP_CYRILLIC: &str = "Привет, ёЁ";

/// E2: echo line counts and UTF-8, the fake server's Cyrillic through -Dstdout.encoding, PowerShell 5.1 output
/// in the OEM code page (which reading gives the original text).
pub fn run_e2(core: &Arc<Core>) -> E2Report {
    let mut checks = Vec::new();
    let oem = win::oem_codepage();
    core.lock().e2 = Some(E2Report {
        running: true,
        oem_codepage: oem,
        checks: Vec::new(),
        finished_at: None,
    });
    let logs = core.paths.run.join("e2");
    let spec = |program: &Path, a: Vec<String>, name: &str| SpawnSpec {
        program: program.to_path_buf(),
        args: CmdArgs::List(a),
        cwd: core.paths.fixtures.clone(),
        env_set: vec![("L2SP_OPERATION_ID".into(), "op-e2".into()), ("L2SP_EVENTS".into(), "jsonl".into())],
        env_remove: vec![launch::CONTROL_TOKEN_ENV.into()],
        stdout: logs.join(format!("{name}.out.log")),
        stderr: logs.join(format!("{name}.err.log")),
        breakaway: false,
    };

    // 1. echo with a child: 2 x N lines per stream, valid UTF-8 with Cyrillic.
    let n = 200u32;
    let o = EchoOptions {
        lines: n,
        child: true,
        hang: false,
    };
    let s = spec(&core.paths.echo, launch::echo_args(&o), "echo");
    match spawn_wait(core, &s, true, 30_000) {
        Ok(code) => {
            let out = std::fs::read(&s.stdout).unwrap_or_default();
            let err = std::fs::read(&s.stderr).unwrap_or_default();
            check(&mut checks, "echo.exit", "0", format!("{code:?}"), code == Some(0));
            check(&mut checks, "echo.stdout_lines", 2 * n, line_count(&out), line_count(&out) == 2 * n as usize);
            check(&mut checks, "echo.stderr_lines", 2 * n, line_count(&err), line_count(&err) == 2 * n as usize);
            let text = String::from_utf8(out);
            let cyr = text.as_ref().map(|t| t.contains("Привет")).unwrap_or(false);
            check(&mut checks, "echo.utf8_cyrillic", "UTF-8 with «Привет»", if cyr { "yes" } else { "no" }, cyr);
        }
        Err(e) => check(&mut checks, "echo.run", "exit", e, false),
    }

    // 2. step.ps1 -Cyrillic: events are ASCII JSON; the Cyrillic line shows the PowerShell 5.1 encoding.
    let so = StepOptions {
        phases: 3,
        ask_input: false,
        exit_code: 0,
        fail: false,
        cyrillic: true,
    };
    let s = spec(&core.paths.powershell, launch::step_args(core, &so), "step");
    match spawn_wait(core, &s, true, 60_000) {
        Ok(code) => {
            check(&mut checks, "step.exit", "0", format!("{code:?}"), code == Some(0));
            let out = std::fs::read(&s.stdout).unwrap_or_default();
            let lines: Vec<&[u8]> = out.split(|&b| b == b'\n').collect();
            let mut parsed = 0usize;
            let mut results = 0usize;
            for line in &lines {
                if let Some(Ok(event)) = events::parse_line(&String::from_utf8_lossy(line)) {
                    parsed += 1;
                    if matches!(event.body, EventBody::Result { .. }) {
                        results += 1;
                    }
                }
            }
            // start log + one phase per phase + result
            let expected = so.phases as usize + 2;
            check(&mut checks, "step.events", expected, parsed, parsed == expected);
            check(&mut checks, "step.one_result", 1, results, results == 1);
            let cyr = lines
                .iter()
                .find(|l| l.starts_with(b"CYR: "))
                .map(|l| l.strip_suffix(b"\r").unwrap_or(l)[5..].to_vec());
            match cyr {
                Some(raw) => {
                    let as_oem = win::decode_codepage(oem, &raw).unwrap_or_default();
                    let as_utf8 = String::from_utf8(raw.clone()).unwrap_or_default();
                    let mut readings = Vec::new();
                    if as_oem == STEP_CYRILLIC {
                        readings.push(format!("OEM {oem}"));
                    }
                    if as_utf8 == STEP_CYRILLIC {
                        readings.push("UTF-8".to_string());
                    }
                    let actual = format!(
                        "bytes {} -> OEM {oem}: «{as_oem}»; readable as: {}",
                        win::hex(&raw),
                        if readings.is_empty() { "none (text lost by PowerShell)".to_string() } else { readings.join(", ") }
                    );
                    check(&mut checks, "step.cyrillic_reading", format!("«{STEP_CYRILLIC}» via OEM {oem}"), actual, as_oem == STEP_CYRILLIC);
                }
                None => check(&mut checks, "step.cyrillic_reading", "line CYR:", "not found", false),
            }
        }
        Err(e) => check(&mut checks, "step.run", "exit", e, false),
    }

    // 3. Fake server: UTF-8 Cyrillic through -Dstdout.encoding=UTF-8, both streams, clean stop with the marker.
    if core.paths.java.is_some() {
        let o = FakeServerOptions {
            gui: false,
            hang_save: false,
            save_ms: 1000,
        };
        match launch::fake_server_spec(core, &o) {
            Ok((mut s, api, marker)) => {
                s.stdout = logs.join("fake_server.out.log");
                s.stderr = logs.join("fake_server.err.log");
                match launch::spawn_tracked(core, &s, false) {
                    Ok(spawned) => {
                        let up = wait_api(api.port, &api.token, Duration::from_secs(40));
                        check(&mut checks, "fake.api_up", "identity answers", up, up);
                        let _ = stop::request(
                            api.port,
                            "POST",
                            &format!("{API_PREFIX}/shutdown"),
                            Some(&api.token),
                            Some(r#"{"seconds":1}"#),
                            Duration::from_secs(3),
                        );
                        let exited = process::wait_exit(spawned.process.raw(), 30_000);
                        if !exited {
                            let _ = process::terminate(spawned.process.raw(), 1);
                        }
                        let code = process::exit_code(spawned.process.raw()).ok().flatten();
                        check(&mut checks, "fake.exit", "0", format!("{code:?}"), code == Some(0));
                        check(&mut checks, "fake.marker", "present", marker.is_file(), marker.is_file());
                        let out = std::fs::read(&s.stdout).unwrap_or_default();
                        let err = std::fs::read(&s.stderr).unwrap_or_default();
                        let out_ok = String::from_utf8(out).map(|t| t.contains("мир живёт")).unwrap_or(false);
                        let err_ok = String::from_utf8(err).map(|t| t.contains("ошибка")).unwrap_or(false);
                        check(&mut checks, "fake.stdout_utf8", "UTF-8 «мир живёт»", out_ok, out_ok);
                        check(&mut checks, "fake.stderr_utf8", "UTF-8 «ошибка»", err_ok, err_ok);
                    }
                    Err(e) => check(&mut checks, "fake.run", "start", e, false),
                }
            }
            Err(e) => check(&mut checks, "fake.run", "spec", e, false),
        }
    } else {
        check(&mut checks, "fake.run", "JDK 27", "not found", false);
    }

    let report = E2Report {
        running: false,
        oem_codepage: oem,
        checks,
        finished_at: Some(win::iso_now()),
    };
    let passed = report.checks.iter().filter(|c| c.ok).count();
    core.lock().e2 = Some(report.clone());
    core.log(
        LogLevel::Info,
        "e2",
        "e2.finished",
        args([("passed", Value::from(passed)), ("checks", Value::from(report.checks.len()))]),
    );
    report
}
