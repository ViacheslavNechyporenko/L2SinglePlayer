// Event format of plan 6.3 and the events of fixtures\step.ps1 read the launcher way.

use std::time::Duration;

use serde_json::Value;

use super::{test_core, wait_until};
use crate::events::{parse_line, ErrorCode, EventBody, LauncherEvent, LogLevel, ResultState, EVENT_LINE_PREFIX};
use crate::launch::{self, StepOptions};
use crate::proc::spawn::{CmdArgs, SpawnSpec};

// Both sample lines of plan 6.3 (the second one with a concrete timestamp instead of the ellipsis).
const PHASE_LINE: &str = r#"@@L2EV {"v":1,"ts":"2026-12-01T14:05:12.511+03:00","operationId":"op-7","componentId":"step.09","type":"phase","phase":5,"phases":9,"messageKey":"step09.ant"}"#;
const RESULT_LINE: &str = r#"@@L2EV {"v":1,"ts":"2026-12-01T14:05:40.002+03:00","operationId":"op-7","componentId":"step.09","type":"result","state":"failed","errorCode":"SERVER_RUNNING","messageKey":"err.server_running","args":{"pid":17816}}"#;

fn parse(line: &str) -> LauncherEvent {
    parse_line(line).expect("event line").expect("event parses")
}

fn reserialized_equals_source(line: &str) {
    let event = parse(line);
    let source: Value = serde_json::from_str(line.strip_prefix(EVENT_LINE_PREFIX).unwrap()).unwrap();
    assert_eq!(serde_json::to_value(&event).unwrap(), source, "round trip changed the event");
}

#[test]
fn phase_sample_of_plan_parses() {
    let event = parse(PHASE_LINE);
    assert_eq!(event.v, 1);
    assert_eq!(event.operation_id, "op-7");
    assert_eq!(event.component_id, "step.09");
    assert_eq!(event.body, EventBody::Phase { phase: 5, phases: 9 });
    assert_eq!(event.message_key.as_deref(), Some("step09.ant"));
    assert!(event.args.is_empty());
    reserialized_equals_source(PHASE_LINE);
}

#[test]
fn result_sample_of_plan_parses() {
    let event = parse(RESULT_LINE);
    assert_eq!(
        event.body,
        EventBody::Result {
            state: ResultState::Failed,
            error_code: Some(ErrorCode::ServerRunning),
        }
    );
    assert_eq!(event.args.get("pid"), Some(&Value::from(17816)));
    reserialized_equals_source(RESULT_LINE);
}

#[test]
fn other_event_types_round_trip() {
    for line in [
        r#"@@L2EV {"v":1,"ts":"t","operationId":"op-1","componentId":"step.06","type":"progress","done":0,"total":0,"unit":"bytes"}"#,
        r#"@@L2EV {"v":1,"ts":"t","operationId":"op-1","componentId":"step.06","type":"log","level":"warn","messageKey":"k"}"#,
        r#"@@L2EV {"v":1,"ts":"t","operationId":"op-1","componentId":"step.06","type":"need","messageKey":"k"}"#,
        r#"@@L2EV {"v":1,"ts":"t","operationId":"op-1","componentId":"step.06","type":"result","state":"done"}"#,
    ] {
        reserialized_equals_source(line);
    }
}

#[test]
fn every_error_code_of_plan_is_known() {
    for code in [
        "NO_GIT",
        "BAD_PATH",
        "DB_NOT_FOUND",
        "ROOT_LOGIN_FAILED",
        "SERVER_RUNNING",
        "HOOK_ANCHOR",
        "BUILD_FAILED",
        "DOWNLOAD_FAILED",
        "NO_SOURCE",
        "CHECKSUM_MISMATCH",
        "NEED_ADMIN",
        "PORT_BUSY",
        "NO_DISK_SPACE",
        "GAME_RUNNING",
        "CANCELLED",
    ] {
        let parsed: ErrorCode = serde_json::from_value(Value::from(code)).unwrap();
        assert_eq!(serde_json::to_value(parsed).unwrap(), Value::from(code));
    }
    assert!(serde_json::from_value::<ErrorCode>(Value::from("UNKNOWN")).is_err());
}

#[test]
fn broken_and_plain_lines() {
    assert!(parse_line("step line 1.1: plain text").is_none());
    assert!(parse_line("  @@L2EV {}").is_none(), "the prefix must start the line");
    assert!(parse_line(r#"@@L2EV {"v":1,"ts":"t","operationId":"o","componentId":"c","type":"result"}"#)
        .unwrap()
        .is_err());
    assert!(parse_line("@@L2EV {not json").unwrap().is_err());
    assert!(parse_line(r#"@@L2EV {"v":2,"ts":"t","operationId":"o","componentId":"c","type":"need"}"#)
        .unwrap()
        .is_err());
    assert!(parse_line("@@L2EV {\"v\":1,\"ts\":\"т\",\"operationId\":\"o\",\"componentId\":\"c\",\"type\":\"need\"}")
        .unwrap()
        .is_err());
    // CRLF from PowerShell is accepted.
    assert!(parse_line(&format!("{PHASE_LINE}\r")).unwrap().is_ok());
}

#[test]
fn empty_core_gives_empty_tables() {
    let core = test_core("events_empty");
    let json = serde_json::to_value(core.snapshot()).unwrap();
    assert_eq!(json["v"], Value::from(crate::launcher_core::SNAPSHOT_VERSION));
    assert_eq!(json["processes"], serde_json::json!([]));
    assert_eq!(json["events"], serde_json::json!([]));
    assert_eq!(json["windowMode"], Value::from("visible"));
    assert_eq!(json["worldRunning"], Value::from(false));
    for key in ["takenAtUnixMs", "root", "proto", "job", "windowsNow", "oemCodepage", "quitting"] {
        assert!(json.get(key).is_some(), "snapshot field {key}");
    }
}

/// Runs step.ps1 like the launcher (hidden, -NonInteractive, Job) and returns (exit code, events, stderr).
fn run_step(name: &str, options: StepOptions) -> (Option<u32>, Vec<LauncherEvent>, String) {
    let core = test_core(name);
    let logs = core.paths.run.join("logs");
    let spec = SpawnSpec {
        program: core.paths.powershell.clone(),
        args: CmdArgs::List(launch::step_args(&core, &options)),
        cwd: core.paths.fixtures.clone(),
        env_set: vec![("L2SP_OPERATION_ID".into(), "op-test".into())],
        env_remove: vec![launch::CONTROL_TOKEN_ENV.into()],
        stdout: logs.join("step.out.log"),
        stderr: logs.join("step.err.log"),
        breakaway: false,
    };
    let spawned = launch::spawn_tracked(&core, &spec, true).expect("powershell starts");
    assert!(
        crate::proc::wait_exit(spawned.process.raw(), 60_000),
        "step.ps1 did not finish in 60 s (Read-Host waiting on a hidden console?)"
    );
    let code = crate::proc::exit_code(spawned.process.raw()).unwrap();
    let out = std::fs::read_to_string(&spec.stdout).unwrap_or_default();
    let err = std::fs::read(&spec.stderr).unwrap_or_default();
    let events: Vec<LauncherEvent> = out
        .lines()
        .filter_map(parse_line)
        .map(|r| r.expect("every @@L2EV line of step.ps1 parses"))
        .collect();
    (code, events, String::from_utf8_lossy(&err).into_owned())
}

fn step(phases: u32) -> StepOptions {
    StepOptions {
        phases,
        ask_input: false,
        exit_code: 0,
        fail: false,
        cyrillic: false,
    }
}

#[test]
fn step_ps1_events_done() {
    let (code, events, err) = run_step("events_step_done", step(3));
    assert_eq!(code, Some(0));
    assert_eq!(events.len(), 5, "log + 3 phases + result");
    assert_eq!(events[0].body, EventBody::Log { level: LogLevel::Info });
    for (i, e) in events[1..4].iter().enumerate() {
        assert_eq!(e.body, EventBody::Phase { phase: i as u32 + 1, phases: 3 });
        assert_eq!(e.operation_id, "op-test");
        assert_eq!(e.component_id, "step.99");
    }
    assert_eq!(
        events[4].body,
        EventBody::Result {
            state: ResultState::Done,
            error_code: None
        }
    );
    assert!(err.contains("stderr line"), "stderr goes to its own file");
}

#[test]
fn step_ps1_failed_with_code() {
    let mut o = step(1);
    o.fail = true;
    o.exit_code = 3;
    let (code, events, _) = run_step("events_step_failed", o);
    assert_eq!(code, Some(3));
    let results: Vec<_> = events.iter().filter(|e| matches!(e.body, EventBody::Result { .. })).collect();
    assert_eq!(results.len(), 1);
    assert_eq!(
        results[0].body,
        EventBody::Result {
            state: ResultState::Failed,
            error_code: Some(ErrorCode::BuildFailed)
        }
    );
}

/// Plan 6.1 "requires a check": under -NonInteractive Read-Host does not hang; the step ends with an error.
#[test]
fn step_ps1_read_host_fails_under_noninteractive() {
    let mut o = step(1);
    o.ask_input = true;
    let (code, events, err) = run_step("events_step_input", o);
    assert_eq!(code, Some(1), "uncaught Read-Host error = exit code 1");
    assert!(events.iter().any(|e| e.body == EventBody::Need));
    assert!(
        !events.iter().any(|e| matches!(e.body, EventBody::Result { .. })),
        "no result event: the launcher must treat a missing result as a failure"
    );
    // The message itself is localized and written in the OEM code page; the error id is not.
    assert!(err.contains("ReadHostCommand"), "stderr: {err}");
}

#[test]
fn step_events_reach_the_journal() {
    let core = test_core("events_journal");
    let id = launch::start_step(&core, step(2)).expect("step starts");
    assert!(wait_until(Duration::from_secs(60), || core.with_process(id, |p| !p.alive()) == Some(true)));
    let snapshot = core.snapshot();
    let from_step: Vec<_> = snapshot.events.iter().filter(|e| e.component_id == "step.99").collect();
    assert_eq!(from_step.len(), 4, "log + 2 phases + result in the journal");
    let row = snapshot.processes.iter().find(|p| p.id == id).unwrap();
    assert_eq!(row.exit_code, Some(0));
    assert!(row.stdout_lines >= 8, "events and plain lines are counted: {}", row.stdout_lines);
    assert_eq!(row.stderr_lines, 1);
}
