// Registry (plan 4.2, 4.3, 4.7): the checks in their order on made-up facts and on real processes, atomic
// writes under a concurrent reader, field names, and adoption after a "launcher crash" (E6 b).

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::Duration;

use super::{have_echo, have_java, test_core, wait_until};
use crate::launch::{self, EchoOptions, FakeServerOptions};
use crate::proc::ProcFacts;
use crate::registry::{
    classify, is_under, probe_pid, IdentityCheck, JobMode, LauncherInfo, Ownership, Probe, RegEntry, Registry,
    RegistryFile,
};

const ROOT: &str = r"D:\L2Offline";
const IMAGE: &str = r"D:\L2Offline\tools\jdk-27.0.1.1+4\bin\java.exe";

fn entry(component: &str) -> RegEntry {
    RegEntry {
        component: component.into(),
        pid: 17816,
        created_at: 133_780_001_234_567_890,
        image: IMAGE.into(),
        cmd_sha256: "9f2c".into(),
        cwd: r"D:\L2Offline\server\game".into(),
        session_id: 1,
        instance_id: Some("4b0d6f0e-6a7e-4f43-9b1d-2f7c0a2d8e11".into()),
        ports: vec![7777],
        job: JobMode::None,
        stdout: "out.log".into(),
        stderr: "err.log".into(),
        started_at: "2026-12-01T14:05:12+03:00".into(),
        state: "ready".into(),
        token_dpapi: None,
        marker: None,
    }
}

fn facts() -> ProcFacts {
    ProcFacts {
        created_at: 133_780_001_234_567_890,
        image: IMAGE.to_lowercase(),
        session_id: 1,
        alive: true,
    }
}

fn verdict(e: &RegEntry, probe: Probe, identity: IdentityCheck) -> (Ownership, bool) {
    let mut called = false;
    let ownership = classify(e, &probe, 1, ROOT, &mut || {
        called = true;
        identity
    });
    (ownership, called)
}

#[test]
fn checks_run_in_plan_order() {
    let e = entry("game_server");
    // 1. not opened
    assert_eq!(verdict(&e, Probe::NotOpened, IdentityCheck::Matched), (Ownership::Gone, false));
    // 2. PID reused: another creation time -> stale, nothing else asked
    let mut f = facts();
    f.created_at += 1;
    assert_eq!(verdict(&e, Probe::Opened(f), IdentityCheck::Matched), (Ownership::Stale, false));
    // exited but still openable (someone holds a handle)
    let mut f = facts();
    f.alive = false;
    assert_eq!(verdict(&e, Probe::Opened(f), IdentityCheck::Matched), (Ownership::Gone, false));
    // 3. another image (same name, other folder)
    let mut f = facts();
    f.image = r"C:\Program Files\Java\jdk-27\bin\java.exe".into();
    assert_eq!(verdict(&e, Probe::Opened(f), IdentityCheck::Matched), (Ownership::Foreign, false));
    // 3. image outside the root even if recorded so
    let mut outside = e.clone();
    outside.image = r"C:\Tools\java.exe".into();
    let mut f = facts();
    f.image = outside.image.clone();
    assert_eq!(verdict(&outside, Probe::Opened(f), IdentityCheck::Matched), (Ownership::Foreign, false));
    // 4. other session
    let mut f = facts();
    f.session_id = 2;
    assert_eq!(verdict(&e, Probe::Opened(f), IdentityCheck::Matched), (Ownership::Foreign, false));
    // 5. server identity
    assert_eq!(verdict(&e, Probe::Opened(facts()), IdentityCheck::Matched), (Ownership::Owned, true));
    assert_eq!(verdict(&e, Probe::Opened(facts()), IdentityCheck::Mismatch), (Ownership::Unmanaged, true));
    assert_eq!(verdict(&e, Probe::Opened(facts()), IdentityCheck::NoApi), (Ownership::Unmanaged, true));
    // expendables need no API
    assert_eq!(verdict(&entry("setup_step"), Probe::Opened(facts()), IdentityCheck::NoApi), (Ownership::Owned, false));
}

#[test]
fn root_boundary() {
    assert!(is_under(r"D:\L2Offline\tools\x.exe", ROOT));
    assert!(is_under(r"d:\l2offline\TOOLS\x.exe", r"D:\L2Offline\"));
    assert!(!is_under(r"D:\L2Offline2\tools\x.exe", ROOT));
    assert!(!is_under(r"D:\L2Offline", ROOT));
    assert!(!is_under(r"C:\L2Offline\x.exe", ROOT));
}

#[test]
fn real_processes() {
    let core = test_core("registry_real");
    let me = crate::proc::open_process(std::process::id(), false).unwrap();
    let image = crate::proc::image_path(me.raw()).unwrap();
    let mut e = entry("echo");
    e.pid = std::process::id();
    e.created_at = crate::proc::creation_time(me.raw()).unwrap();
    e.image = image.clone();
    e.session_id = core.session;
    let mut never = || -> IdentityCheck { panic!("identity is only for game_server") };
    assert_eq!(classify(&e, &probe_pid(e.pid), core.session, &core.root, &mut never), Ownership::Owned);
    let mut reused = e.clone();
    reused.created_at -= 10_000_000;
    assert_eq!(classify(&reused, &probe_pid(e.pid), core.session, &core.root, &mut never), Ownership::Stale);
    let mut other_image = e.clone();
    other_image.image = format!("{image}.other");
    assert_eq!(
        classify(&other_image, &probe_pid(e.pid), core.session, &core.root, &mut never),
        Ownership::Foreign
    );
    // a PID that does not exist (multiples of 4 only exist; this one is not)
    assert_eq!(probe_pid(0xFFFF_FFF1), Probe::NotOpened);
    // System (pid 4) cannot be opened for query by a normal user, or is another image: never "owned"
    let mut system = e.clone();
    system.pid = 4;
    assert_ne!(classify(&system, &probe_pid(4), core.session, &core.root, &mut never), Ownership::Owned);
}

#[test]
fn field_names_of_plan_4_2() {
    let json = serde_json::to_value(entry("game_server")).unwrap();
    for key in [
        "component",
        "pid",
        "createdAt",
        "image",
        "cmdSha256",
        "cwd",
        "sessionId",
        "instanceId",
        "ports",
        "job",
        "stdout",
        "stderr",
        "startedAt",
        "state",
    ] {
        assert!(json.get(key).is_some(), "field {key}");
    }
    assert_eq!(json["job"], "none");
    let back: RegEntry = serde_json::from_value(json).unwrap();
    assert_eq!(back, entry("game_server"));
}

fn sample_registry(n: usize) -> Registry {
    Registry {
        v: 1,
        root: ROOT.into(),
        launcher: LauncherInfo {
            pid: 1,
            created_at: 2,
            started_at: "t".into(),
        },
        processes: (0..n).map(|_| entry("game_server")).collect(),
    }
}

/// Plan 4.7 "atomicity": a reader never sees a half-written file (writer replaces 300 times).
#[test]
fn atomic_replace_under_a_reader() {
    let core = test_core("registry_atomic");
    let file = Arc::new(RegistryFile::new(core.paths.run.join("registry.json")));
    file.save(&sample_registry(1)).unwrap();
    let stop = Arc::new(AtomicBool::new(false));
    let reader = {
        let file = file.clone();
        let stop = stop.clone();
        std::thread::spawn(move || {
            let mut reads = 0u32;
            let mut sharing_errors = 0u32;
            while !stop.load(Ordering::Relaxed) {
                match file.load() {
                    Ok(Some(r)) => {
                        assert!(r.processes.len() == 1 || r.processes.len() == 40, "torn registry");
                        reads += 1;
                    }
                    Ok(None) => panic!("registry vanished during a replace"),
                    // A reader may meet the rename itself (sharing violation): retry, never a parse error.
                    Err(e) if e.kind() != std::io::ErrorKind::InvalidData => sharing_errors += 1,
                    Err(e) => panic!("broken registry read: {e}"),
                }
            }
            (reads, sharing_errors)
        })
    };
    for i in 0..300 {
        file.save(&sample_registry(if i % 2 == 0 { 40 } else { 1 })).unwrap();
    }
    stop.store(true, Ordering::Relaxed);
    let (reads, sharing_errors) = reader.join().unwrap();
    let retries = crate::registry::REPLACE_RETRIES.load(Ordering::Relaxed);
    println!("atomic: 300 writes, {reads} good reads, {sharing_errors} reads refused, {retries} replace retries");
    assert!(reads > 0);
    let leftovers = std::fs::read_dir(&core.paths.run)
        .unwrap()
        .filter(|e| e.as_ref().unwrap().file_name().to_string_lossy().ends_with(".tmp"))
        .count();
    assert_eq!(leftovers, 0, "temporary files left");
}

/// E6 b and plan 4.7 "adoption after a crash": the fake server outlives the first core and is found `owned`
/// by the second; the echo of the first core died with its Job and is `gone`.
#[test]
fn adoption_after_launcher_crash() {
    let first = test_core("registry_adopt");
    if !have_echo(&first) || !have_java(&first) {
        return;
    }
    let server = launch::start_fake_server(
        &first,
        FakeServerOptions {
            gui: false,
            hang_save: false,
            save_ms: 300,
        },
    )
    .expect("fake server starts");
    let echo = launch::start_echo(
        &first,
        EchoOptions {
            lines: 1,
            child: true,
            hang: true,
        },
        "echo",
    )
    .expect("echo starts");
    assert!(
        wait_until(Duration::from_secs(40), || first.with_process(server, |p| p.state == "ready") == Some(true)),
        "fake server ready"
    );
    let echo_pid = first.with_process(echo, |p| p.pid).unwrap();
    let server_pid = first.with_process(server, |p| p.pid).unwrap();
    let saved_registry = std::fs::read(first.registry_file().path.clone()).unwrap();
    let before: Registry = serde_json::from_slice(&saved_registry).unwrap();
    assert_eq!(before.processes.len(), 2, "server and echo are recorded");

    // "Crash": the Job dies (as when the launcher process is killed); the registry stays as it was.
    first.job.as_ref().unwrap().terminate(1).unwrap();
    assert!(wait_until(Duration::from_secs(5), || first.with_process(echo, |p| !p.alive()) == Some(true)));
    // The first core's watcher rewrites the registry right after the exit; restore the crash-time copy after it.
    std::thread::sleep(Duration::from_millis(800));
    std::fs::write(first.registry_file().path.clone(), &saved_registry).unwrap();

    // Second launcher on the same run folder.
    let paths = crate::launcher_core::Paths::with_run(super::proto_dir(), first.paths.run.clone()).unwrap();
    let second = crate::launcher_core::Core::new(paths).unwrap();
    launch::adopt(&second);
    let snap = second.snapshot();
    let adopted: Vec<_> = snap.processes.iter().collect();
    assert_eq!(adopted.len(), 1, "only the server is adopted: {adopted:?}");
    assert_eq!(adopted[0].pid, server_pid);
    assert_eq!(adopted[0].ownership, Ownership::Owned);
    assert!(adopted[0].can_stop);
    let verdicts: Vec<(u64, String)> = snap
        .events
        .iter()
        .filter(|e| e.message_key.as_deref() == Some("adopt.checked"))
        .map(|e| (e.args["pid"].as_u64().unwrap(), e.args["ownership"].as_str().unwrap().to_string()))
        .collect();
    assert!(verdicts.contains(&(u64::from(echo_pid), "gone".to_string())), "{verdicts:?}");
    assert!(verdicts.contains(&(u64::from(server_pid), "owned".to_string())), "{verdicts:?}");

    // The adopted server stops through the API and leaves its save marker.
    let id = adopted[0].id;
    let result = launch::stop_server_with(&second, id, Duration::from_secs(20));
    assert_eq!(result, Some(crate::proc::stop::WaitResult::Exited { asked: false }));
    assert!(wait_until(Duration::from_secs(5), || second.with_process(id, |p| p.saved) == Some(Some(true))));
    assert!(
        wait_until(Duration::from_secs(5), || second
            .registry_file()
            .load()
            .ok()
            .flatten()
            .is_some_and(|r| r.processes.is_empty())),
        "registry is empty after the stop"
    );
}
