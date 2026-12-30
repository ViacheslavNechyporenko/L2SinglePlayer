// The report on the bots and the folder of the logs. The step is a stand-in.

use std::fs::{self, File};
use std::io::Write;
use std::path::Path;
use std::sync::mpsc;
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime};

use super::start_tests::{brief, inspector, project, FakeWindows, Scene};
use super::TempDir;
use crate::hidden_step::{End, FailureKind, StepFailure};
use crate::report::{hours, last_record, look, refresh, Report, ReportState};
use crate::verdict::World;

const STEP: &str = r"setup\17_report.ps1";
const LOGS: &str = r"server\game\log\aibots";
const HOUR: Duration = Duration::from_secs(3600);

#[test]
fn the_hours() {
    let last = SystemTime::UNIX_EPOCH + 1000 * HOUR;
    let second = Duration::from_secs(1);
    for (passed, expected) in
        [(Duration::ZERO, 3), (second, 4), (HOUR, 4), (HOUR + second, 5), (HOUR + Duration::from_nanos(100), 5), (30 * HOUR, 33)]
    {
        assert_eq!(hours(last + passed, last), expected, "{passed:?}");
    }
    // The clock was moved back.
    assert_eq!(hours(last, last + 5 * HOUR), 3);
}

fn written_ago(temp: &TempDir, name: &str, ago: Duration) {
    let file = temp.file(&format!(r"{LOGS}\{name}"), "x");
    File::options().write(true).open(file).unwrap().set_modified(SystemTime::now() - ago).unwrap();
}

fn scene() -> (TempDir, Arc<FakeWindows>) {
    let temp = project();
    temp.file(STEP, "");
    written_ago(&temp, "debug.3.log", 50 * HOUR);
    written_ago(&temp, "debug.1.log", 20 * HOUR - Duration::from_secs(60));
    // Newer, and not the log of the bots.
    written_ago(&temp, "craftlab.log", HOUR);
    (temp, FakeWindows::new(Scene::Nothing))
}

/// The server keeps its log open, and the folder shows the time from before the last records. The newest log is looked at under
/// any name: the server may have just renamed it.
#[test]
fn a_log_that_is_open() {
    for name in ["debug.log", "debug.2.log"] {
        let (temp, windows) = scene();
        written_ago(&temp, name, 10 * HOUR);
        let mut server = File::options().append(true).open(temp.path().join(LOGS).join(name)).unwrap();
        server.write_all(b"a new record").unwrap();
        windows.step_does(|_, _| Ok(End::Code(1)));
        inspector(&temp, &windows).make_report();
        assert_eq!(windows.steps.lock().unwrap()[0].args, ["-Hours", "4"], "{name}");
        assert!(last_record(temp.path()).unwrap().elapsed().unwrap_or_default() < HOUR, "{name}");
    }
    // The log of the bots is older than its parts for the folder, and the last record is in it.
    let (temp, _) = scene();
    written_ago(&temp, "debug.log", 30 * HOUR);
    let mut server = File::options().append(true).open(temp.path().join(LOGS).join("debug.log")).unwrap();
    server.write_all(b"a new record").unwrap();
    refresh(temp.path());
    assert!(last_record(temp.path()).unwrap().elapsed().unwrap_or_default() < HOUR);
    // No logs at all is not an error.
    refresh(TempDir::new().path());
}

fn write_report(root: &Path) {
    fs::write(root.join(LOGS).join("report_20261215_1200.txt"), "x").unwrap();
}

#[test]
fn it_is_made_of_the_last_hours_of_the_world() {
    let (temp, windows) = scene();
    windows.step_does(|root, _| {
        write_report(root);
        Ok(End::Code(0))
    });
    assert_eq!(inspector(&temp, &windows).make_report(), None);
    let steps = windows.steps.lock().unwrap();
    // Nothing but the hours: without a name the report is on all the bots.
    assert_eq!((steps.len(), steps[0].file, steps[0].args.join(" ")), (1, STEP, "-Hours 23".to_string()));
}

#[test]
fn it_was_not_made() {
    let (temp, windows) = scene();
    write_report(temp.path());
    let inspector = inspector(&temp, &windows);
    let failed = |details: &str| Some(StepFailure { kind: FailureKind::Failed, details: Some(details.to_string()) });
    // Code 0 and no new file: the old one says nothing.
    assert_eq!(inspector.make_report(), failed("exit code 0"));
    windows.step_does(|_, _| Ok(End::Code(1)));
    assert_eq!(inspector.make_report(), failed("exit code 1"));
    windows.step_does(|_, _| Ok(End::TimedOut));
    assert_eq!(inspector.make_report(), Some(StepFailure::plain(FailureKind::TimedOut)));
    windows.step_does(|_, _| Err(std::io::Error::other("no")));
    assert_eq!(inspector.make_report().unwrap().kind, FailureKind::NotStarted);
}

#[test]
fn nothing_to_report() {
    let temp = project();
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    let now = || look(temp.path());
    assert_eq!(now(), Report { state: ReportState::NoStep, logs: false });
    temp.file(STEP, "");
    assert_eq!(now(), Report { state: ReportState::NoLogs, logs: false });
    inspector.open_logs().unwrap();
    assert!(windows.opened.lock().unwrap().is_empty());
    let server = temp.folder(r"server\game\log");
    assert_eq!(now(), Report { state: ReportState::NoLogs, logs: true });
    inspector.open_logs().unwrap();
    let bots = temp.folder(LOGS);
    assert_eq!(inspector.make_report(), Some(StepFailure::plain(FailureKind::Closed)));
    assert!(windows.steps.lock().unwrap().is_empty());
    written_ago(&temp, "debug.log", HOUR);
    assert_eq!(inspector.open_logs().unwrap().report, Some(Report { state: ReportState::Ready, logs: true }));
    assert_eq!(*windows.opened.lock().unwrap(), [server, bots].map(|folder| folder.to_string_lossy().into_owned()));
}

/// Minutes long: one at a time, and neither the checks nor the start of the world wait for it.
#[test]
fn the_world_does_not_wait_for_the_report() {
    let (temp, windows) = scene();
    let inspector = inspector(&temp, &windows);
    let (entered, inside) = mpsc::channel();
    let (go_on, wait) = mpsc::channel::<()>();
    let (entered, wait) = (Mutex::new(entered), Mutex::new(wait));
    windows.step_does(move |root, _| {
        entered.lock().unwrap().send(()).unwrap();
        wait.lock().unwrap().recv().unwrap();
        write_report(root);
        Ok(End::Code(0))
    });
    let report = std::thread::spawn({
        let inspector = inspector.clone();
        move || inspector.make_report()
    });
    inside.recv().unwrap();
    assert_eq!(inspector.make_report(), Some(StepFailure::plain(FailureKind::Busy)));
    assert_eq!(brief(&inspector.wake_world(false, true).unwrap()).0, World::Starting);
    assert!(!report.is_finished());
    go_on.send(()).unwrap();
    assert_eq!(report.join().unwrap(), None);
    assert_eq!((windows.starts(), windows.steps.lock().unwrap().len()), ((1, 0), 1));
}

#[test]
fn a_panic_inside_the_report() {
    let (temp, windows) = scene();
    let inspector = inspector(&temp, &windows);
    windows.step_does(|_, _| panic!("a panic of the test"));
    let report = std::thread::spawn({
        let inspector = inspector.clone();
        move || inspector.make_report()
    });
    assert!(report.join().is_err());
    windows.step_does(|root, _| {
        write_report(root);
        Ok(End::Code(0))
    });
    assert_eq!(inspector.make_report(), None);
}

/// The lines of the real step this module relies on.
#[test]
fn the_step_is_the_one_we_know() {
    let step = include_str!("../../../../../setup/17_report.ps1");
    for line in
        ["param([double]$Hours = 0, [string]$Bot = $null)", r"server\game\log\aibots", "'debug*.log'", "\"report_$stamp.txt\""]
    {
        assert!(step.contains(line), "{line}");
    }
}
