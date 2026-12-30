// E1 and E2 without the prototype window: the same runners the buttons use, with the window detector of
// watch\windows.rs running in the test process. Long: run one at a time, by exact name (the window counters
// are process-wide, a parallel test would mix its windows in):
//   cargo test -- --ignored --nocapture --exact tests::exp_tests::e1_no_console_windows
//   cargo test -- --ignored --nocapture --exact tests::exp_tests::e2_streams_and_encodings
// L2SP_E1_RUNS sets the number of starts per kind (default 50). visible_console_probe shows a real console
// window for about 2 s: only for the owner, never in an unattended run.

use super::test_core;
use crate::experiments::{run_e1, run_e2};
use crate::watch::windows::WindowWatch;

#[test]
#[ignore = "E1: 5 kinds x 50 starts, several minutes"]
fn e1_no_console_windows() {
    let core = test_core("e1");
    let runs = std::env::var("L2SP_E1_RUNS").ok().and_then(|v| v.parse().ok()).unwrap_or(50);
    let _watch = WindowWatch::start().expect("window detector starts");
    let report = run_e1(&core, runs, false);
    println!("E1 report: {}", serde_json::to_string_pretty(&report).unwrap());
    assert!(report.error.is_none(), "{:?}", report.error);
    for kind in &report.kinds {
        println!(
            "E1 {:<12} runs {:>3}  ok {:>3}  failed {:>3}  avg {:>5} ms",
            kind.kind,
            kind.runs,
            kind.ok,
            kind.failed,
            kind.total_ms / u64::from(kind.runs.max(1))
        );
        assert_eq!(kind.failed, 0, "{}: {:?}", kind.kind, kind.last_error);
    }
    let w = &report.windows;
    println!(
        "E1 windows: created in tree {}, shown in tree {}, console in tree {}, console any {}, vanished {}",
        w.created_in_tree, w.shown_in_tree, w.console_in_tree, w.console_any, w.vanished
    );
    assert_eq!(w.console_in_tree, 0, "console windows of our tree: {:?}", w.samples);
    assert_eq!(w.shown_in_tree, 0, "visible windows of our tree: {:?}", w.samples);
}

/// Detector self-check without anything on screen: a hidden WinForms window created by a PowerShell child of
/// our tree is counted as "created in tree", not as "shown".
#[test]
fn detector_sees_a_hidden_window_of_the_tree() {
    use crate::launch;
    use crate::proc::spawn::{CmdArgs, SpawnSpec};
    let core = test_core("e1_hidden_window");
    let _watch = WindowWatch::start().expect("window detector starts");
    let script = "Add-Type -AssemblyName System.Windows.Forms; $form = New-Object System.Windows.Forms.Form; \
                  $null = $form.Handle; Start-Sleep -Milliseconds 700; $form.Dispose()";
    let spec = SpawnSpec {
        program: core.paths.powershell.clone(),
        args: CmdArgs::List(
            ["-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-Command", script]
                .iter()
                .map(|s| s.to_string())
                .collect(),
        ),
        cwd: core.paths.fixtures.clone(),
        env_set: Vec::new(),
        env_remove: Vec::new(),
        stdout: core.paths.run.join("hidden.out.log"),
        stderr: core.paths.run.join("hidden.err.log"),
        breakaway: false,
    };
    let before = crate::watch::windows::stats();
    let spawned = launch::spawn_tracked(&core, &spec, true).unwrap();
    assert!(crate::proc::wait_exit(spawned.process.raw(), 60_000));
    std::thread::sleep(std::time::Duration::from_millis(1000));
    let after = crate::watch::windows::stats();
    let forms: Vec<_> = after
        .samples
        .iter()
        .filter(|s| s.in_tree && s.class.starts_with("WindowsForms10.Window"))
        .collect();
    println!("detector self-check: created in tree {} -> {}; {forms:?}", before.created_in_tree, after.created_in_tree);
    assert!(!forms.is_empty(), "the hidden form of our tree is seen: {:?}", after.samples);
    assert!(forms.iter().all(|s| !s.visible), "nothing of it was visible");
    assert_eq!(after.shown_in_tree, before.shown_in_tree, "no visible window counted");
}

/// Detector check with a real console window (cmd.exe /c start): for the owner, it flashes a console.
#[test]
#[ignore = "opens and closes a real console window on the desktop"]
fn visible_console_probe() {
    use crate::launch;
    use crate::proc::spawn::{CmdArgs, SpawnSpec};
    let core = test_core("e1_detector");
    let _watch = WindowWatch::start().expect("window detector starts");
    crate::watch::windows::reset_stats();
    // `start` opens a new console window for a child of our tree; it closes after 2 s.
    let spec = SpawnSpec {
        program: core.paths.cmd.clone(),
        args: CmdArgs::Raw("/d /c start \"probe\" /wait cmd.exe /d /c ping -n 3 127.0.0.1".into()),
        cwd: core.paths.fixtures.clone(),
        env_set: Vec::new(),
        env_remove: Vec::new(),
        stdout: core.paths.run.join("probe.out.log"),
        stderr: core.paths.run.join("probe.err.log"),
        breakaway: false,
    };
    let spawned = launch::spawn_tracked(&core, &spec, true).unwrap();
    assert!(crate::proc::wait_exit(spawned.process.raw(), 20_000));
    std::thread::sleep(std::time::Duration::from_millis(1500));
    let w = crate::watch::windows::stats();
    println!("detector check: {w:?}");
    assert!(w.console_in_tree + w.console_any > 0, "a deliberately opened console must be seen");
}

#[test]
#[ignore = "E2: starts echo, step.ps1 and the fake server"]
fn e2_streams_and_encodings() {
    let core = test_core("e2");
    let report = run_e2(&core);
    for c in &report.checks {
        println!("E2 {:<24} {:<5} expected {} | actual {}", c.name, if c.ok { "OK" } else { "FAIL" }, c.expected, c.actual);
    }
    println!("E2 OEM code page {}", report.oem_codepage);
    for c in &report.checks {
        if c.name != "step.cyrillic_reading" {
            assert!(c.ok, "{}: expected {} actual {}", c.name, c.expected, c.actual);
        }
    }
}
