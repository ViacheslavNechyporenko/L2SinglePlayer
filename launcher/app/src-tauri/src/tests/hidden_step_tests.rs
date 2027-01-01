// A step without a window: small scripts of the test, run by the real Windows PowerShell.

use std::collections::HashMap;
use std::fs;
use std::time::{Duration, Instant, SystemTime};

use super::TempDir;
use crate::hidden_step::{find, find_among, run, start, written, End, FailureKind, Going, Identity, Sought, Step, StepFailure};
use crate::outside::Windows;
use crate::setup_job::no_other_step;
use crate::win;

const FILE: &str = r"setup\step.ps1";
const ENOUGH: Duration = Duration::from_secs(60);

fn step(limit: Duration, args: &[&str]) -> Step {
    Step { file: FILE, args: args.iter().map(|one| one.to_string()).collect(), limit }
}

#[test]
fn arguments_the_code_and_a_question() {
    let temp = TempDir::new();
    // Read-Host with a closed input gets an empty answer instead of waiting for one.
    temp.file(
        FILE,
        "param([int]$Gb, [switch]$Undo)\n\
         $name = \"$(Read-Host 'Name')\".Trim()\n\
         [IO.File]::WriteAllText((Join-Path (Split-Path -Parent $PSScriptRoot) 'out.txt'), \"$Gb $Undo [$name]\")\n\
         exit 7\n",
    );
    assert_eq!(run(temp.path(), &step(ENOUGH, &["-Gb", "12"])).unwrap(), End::Code(7));
    assert_eq!(fs::read_to_string(temp.path().join("out.txt")).unwrap(), "12 False []");
    assert_eq!(run(temp.path(), &step(ENOUGH, &["-Undo"])).unwrap(), End::Code(7));
    assert_eq!(fs::read_to_string(temp.path().join("out.txt")).unwrap(), "0 True []");
}

#[test]
fn a_step_that_hangs_is_stopped() {
    let temp = TempDir::new();
    temp.file(FILE, "[IO.File]::WriteAllText(\"$PSScriptRoot\\pid.txt\", \"$PID\")\nStart-Sleep -Seconds 120\n");
    let started = Instant::now();
    assert_eq!(run(temp.path(), &step(Duration::from_secs(5), &[])).unwrap(), End::TimedOut);
    assert!(started.elapsed() < Duration::from_secs(20));
    // It is gone, not left behind.
    let pid: u32 = fs::read_to_string(temp.path().join(r"setup\pid.txt")).unwrap().parse().unwrap();
    assert!(!win::process_names().unwrap().get(&pid).is_some_and(|name| name.eq_ignore_ascii_case("powershell.exe")));
}

/// The way of the steps of the installation: through cmd, with the screen in a file. The folder has the characters cmd reads as its own.
#[test]
fn a_step_that_goes_on_by_itself() {
    let temp = TempDir::named("l2sp & (x) мир ");
    // The mark in front of the text is what Windows PowerShell knows UTF-8 by.
    temp.file(
        r"setup\01_setup.ps1",
        "\u{feff}param([string]$Branch, [int]$Code)\n\
         Write-Host '===== JDK 27 ====='\n\
         Write-Host \"Готово: $Branch\"\n\
         [IO.File]::WriteAllText(\"$PSScriptRoot\\went.txt\", (Get-Location).Path)\n\
         $name = Read-Host 'Name'\n\
         cmd /c echo native; cmd /c \"echo wrong 1>&2\"\n\
         exit $Code\n",
    );
    let screen = temp.file("screen.log", "the words of the last time, and there are many of them: ".repeat(20));
    for code in [0, 1] {
        let args = ["-Branch", "feature/x", "-Code", &code.to_string()].map(str::to_string);
        let mut going = start(temp.path(), r"setup\01_setup.ps1", &args, &screen).unwrap();
        let started = Instant::now();
        let end = loop {
            if let Some(code) = going.code().unwrap() {
                break code;
            }
            assert!(started.elapsed() < ENOUGH);
            std::thread::sleep(Duration::from_millis(20));
        };
        let said = String::from_utf8(fs::read(&screen).unwrap()).expect("UTF-8");
        assert_eq!(end, code, "{said}");
        assert!(said.starts_with("===== JDK 27 ====="), "{said}");
        for words in ["Готово: feature/x", "native", "wrong"] {
            assert!(said.contains(words), "{words}: {said}");
        }
        let went = fs::read_to_string(temp.path().join(r"setup\went.txt")).unwrap();
        assert!(went.ends_with(temp.path().file_name().unwrap().to_str().unwrap()), "{went}");
    }
    // There is no such script: PowerShell itself says so.
    let mut going = start(temp.path(), r"setup\none.ps1", &[], &screen).unwrap();
    let started = Instant::now();
    while going.code().unwrap().is_none() {
        assert!(started.elapsed() < ENOUGH);
        std::thread::sleep(Duration::from_millis(20));
    }
    assert_ne!(going.code().unwrap(), Some(0));
    assert!(String::from_utf8(fs::read(&screen).unwrap()).unwrap().contains("none.ps1"));
}

/// Our own step is seen as a step while it runs, and not a moment after its end: the next one of the same work comes right then.
#[test]
fn a_step_that_has_ended_is_not_seen() {
    let temp = TempDir::named("l2sp & (x) мир ");
    temp.file(
        r"setup\01_setup.ps1",
        "[IO.File]::WriteAllText(\"$PSScriptRoot\\went.txt\", '')\n\
         while (-not (Test-Path -LiteralPath \"$PSScriptRoot\\gate.txt\")) { Start-Sleep -Milliseconds 20 }\n",
    );
    let screen = temp.path().join("screen.log");
    let started = Instant::now();
    let waits = || {
        assert!(started.elapsed() < ENOUGH);
        std::thread::sleep(Duration::from_millis(5));
    };
    assert_eq!(no_other_step(temp.path(), &Windows), Ok(()));
    let mut going = start(temp.path(), r"setup\01_setup.ps1", &[], &screen).unwrap();
    while !temp.path().join(r"setup\went.txt").exists() {
        waits();
    }
    assert_eq!(no_other_step(temp.path(), &Windows), Err(StepFailure::plain(FailureKind::Busy)));
    temp.file(r"setup\gate.txt", "");
    while going.code().unwrap().is_none() {
        waits();
    }
    assert_eq!(no_other_step(temp.path(), &Windows), Ok(()));
}

fn is_gone(identity: Identity) -> bool {
    matches!(find(identity), Sought::Gone)
}

fn still_works(identity: Identity) -> Box<dyn Going> {
    match find(identity) {
        Sought::Works(going) => going,
        Sought::Closed | Sought::Gone => panic!("{identity:?} is not found"),
    }
}

/// A launcher that is closed, and another one that finds its step by the process.
#[test]
fn a_step_found_by_another_launcher() {
    let temp = TempDir::named("l2sp & (x) мир ");
    temp.file(
        r"setup\01_setup.ps1",
        "Write-Host '===== JDK 27 ====='\n\
         [IO.File]::WriteAllText(\"$PSScriptRoot\\went.txt\", '')\n\
         for ($i = 0; $i -lt 1000 -and -not (Test-Path -LiteralPath \"$PSScriptRoot\\gate.txt\"); $i++) { Start-Sleep -Milliseconds 20 }\n\
         exit 7\n",
    );
    let screen = temp.path().join("screen.log");
    let started = Instant::now();
    let waits = |pause| {
        assert!(started.elapsed() < ENOUGH);
        std::thread::sleep(Duration::from_millis(pause));
    };
    let going = start(temp.path(), r"setup\01_setup.ps1", &[], &screen).unwrap();
    let identity = going.identity().unwrap();
    assert_eq!(identity.pid, going.id());
    // The handles of the first launcher are closed, as after its end. The step goes on.
    drop(going);
    while !temp.path().join(r"setup\went.txt").exists() {
        waits(5);
    }
    let mut found = still_works(identity);
    assert_eq!((found.code().unwrap(), found.identity()), (None, Some(identity)));
    // The screen is open for writing all the time, and the time of its last word is known all the same.
    waits(1500);
    let silent = SystemTime::now().duration_since(written(&screen).unwrap()).unwrap();
    assert!((Duration::from_millis(1400)..ENOUGH).contains(&silent), "{silent:?}");

    // The same pid, another process.
    assert!(is_gone(Identity { created: identity.created + 1, ..identity }));
    assert!(is_gone(Identity { pid: std::process::id(), ..identity }));
    // Nobody has these: an odd one, and the one that stands for no process.
    assert!(is_gone(Identity { pid: u32::MAX, ..identity }) && is_gone(Identity { pid: 0, ..identity }));

    temp.file(r"setup\gate.txt", "");
    let code = loop {
        if let Some(code) = found.code().unwrap() {
            break code;
        }
        waits(5);
    };
    assert_eq!((code, found.code().unwrap()), (7, Some(7)), "the code of cmd is that of the step");
    // It has ended, though its pid is still held by the handle.
    assert!(is_gone(identity));
}

/// A step of the administrator is a step all the same; a service that has got the pid of an old one is not.
#[test]
fn a_process_that_is_closed_to_us() {
    // The process "System" is there on every computer, and nobody may wait for it; here it goes under other names.
    let system = Identity { pid: 4, created: 1 };
    let sought = |pid: u32, name: &str| find_among(system, || Some(HashMap::from([(pid, name.to_string())])));
    let is_closed = |sought| matches!(sought, Sought::Closed);
    assert!(is_closed(sought(4, "cmd.exe")) && is_closed(sought(4, "CMD.EXE")));
    assert!(is_closed(find_among(system, || None)), "Windows does not tell");
    assert!(!is_closed(sought(4, "svchost.exe")) && !is_closed(sought(8, "cmd.exe")));
    assert!(is_gone(system));
}

#[test]
fn powershell_is_taken_from_windows() {
    let system = win::system_folder().unwrap();
    assert!(system.is_absolute() && system.join(r"WindowsPowerShell\v1.0\powershell.exe").is_file(), "{system:?}");
}
