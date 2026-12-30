// A work that ends in the middle of a check: the answer is whole, of the time before its end, and the next one is of the time after it.
// The end is put exactly between two readings of the check: by the stand-in for Windows, not by the clock.

use std::fs;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Weak};
use std::time::{Duration, Instant};

use super::client_tests::{game_of_the_player, make_link, without_the_game};
use super::setup_job_tests::Stub;
use super::start_tests::{brief, FakeWindows, Scene};
use crate::client_plan::{ClientLock, GAME};
use crate::hidden_step::End;
use crate::project::{Inspector, ProjectState};
use crate::project_client::FolderWork;
use crate::setup_job::JobResult;
use crate::setup_plan::{Closed, STEP_CLIENT};
use crate::state::Condition;
use crate::verdict::{Action, World};

/// Where in the check the work ends: when the servers are looked at - after the files of the folder; when the free space is asked for -
/// after the part about the installation, before the one about the game.
#[derive(Debug, Clone, Copy)]
enum At {
    Servers,
    Space,
}

/// At the next look the gate opens, and the check goes on only when nothing of ours works any more.
fn ends_in_a_check(windows: &FakeWindows, inspector: &Arc<Inspector>, gate: &Arc<AtomicBool>, at: At, brings: impl Fn() + Send + Sync + 'static) {
    let (gate, inspector): (_, Weak<Inspector>) = (gate.clone(), Arc::downgrade(inspector));
    let is_armed = AtomicBool::new(true);
    let end = move || {
        if !is_armed.swap(false, Ordering::SeqCst) {
            return;
        }
        brings();
        gate.store(true, Ordering::SeqCst);
        let begun = Instant::now();
        while inspector.upgrade().unwrap().setup().goes() {
            assert!(begun.elapsed() < Duration::from_secs(20), "it does not end");
            std::thread::sleep(Duration::from_millis(1));
        }
    };
    match at {
        At::Servers => windows.also_tells(move |_| end()),
        At::Space => windows.space_is_asked(end),
    }
}

fn client_state(state: &ProjectState) -> Condition {
    state.components.iter().find(|one| one.id == "client").unwrap().state
}

#[test]
fn the_folder_of_the_player() {
    for at in [At::Servers, At::Space] {
        let (temp, windows, inspector) = without_the_game();
        windows.now(Scene::Works);
        let theirs = game_of_the_player();
        let path = theirs.path().to_path_buf();
        windows.picks(move || Some(path.clone()));
        let gate = Arc::new(AtomicBool::new(false));
        let opens = gate.clone();
        windows.step_does(move |root, _| {
            while !opens.load(Ordering::SeqCst) {
                std::thread::sleep(Duration::from_millis(1));
            }
            fs::write(root.join(STEP_CLIENT.log), "SETUP 37 FINISHED\r\n").unwrap();
            Ok(End::Code(0))
        });
        assert_eq!(inspector.use_own_client().unwrap().step_failure, None);
        let (link, folder) = (temp.path().join("client"), theirs.path().to_path_buf());
        ends_in_a_check(&windows, &inspector, &gate, at, move || make_link(&link, &folder));

        let before = inspector.inspect();
        let client = before.client.as_ref().unwrap();
        assert_eq!((client.work, client.locked), (Some(FolderWork::Taking), Some(ClientLock::Loading)), "{at:?}");
        assert_eq!((before.setup.as_ref().unwrap().closed, client_state(&before)), (Some(Closed::OwnFolder), Condition::Installing));
        let after = inspector.inspect();
        let client = after.client.as_ref().unwrap();
        assert_eq!((client.work, client.locked, client.failure.is_none()), (None, None, true), "{at:?}");
        assert_eq!((after.setup.as_ref().unwrap().closed, client_state(&after)), (Some(Closed::World), Condition::Ok));
        assert_eq!(brief(&after), (World::Running, Some(Action::Play)));
        drop((temp, theirs));
    }
}

#[test]
fn a_work_of_the_setup() {
    for at in [At::Servers, At::Space] {
        let (temp, windows, inspector) = without_the_game();
        windows.now(Scene::Works);
        let gate = Arc::new(AtomicBool::new(false));
        let opens = gate.clone();
        windows.goes(move |root, run, screen| {
            fs::write(screen, "== 5. Game files ==\r\n").unwrap();
            drop(fs::remove_file(root.join(run.step.log)));
            Ok(Box::new(Stub { gate: opens.clone(), code: 0 }))
        });
        assert_eq!(inspector.install_client(false).step_failure, None);
        let root = temp.path().to_path_buf();
        ends_in_a_check(&windows, &inspector, &gate, at, move || {
            fs::create_dir_all(root.join(r"client\system")).unwrap();
            fs::write(root.join(GAME), "").unwrap();
            fs::write(root.join(STEP_CLIENT.log), "SETUP 37 FINISHED\r\n").unwrap();
        });

        let before = inspector.inspect();
        let setup = before.setup.as_ref().unwrap();
        assert!(setup.job.is_some() && setup.last.is_none(), "{at:?}: {setup:?}");
        assert_eq!((setup.closed, before.client.as_ref().unwrap().locked), (Some(Closed::Busy), Some(ClientLock::Loading)));
        assert_eq!(client_state(&before), Condition::Installing);
        let after = inspector.inspect();
        let setup = after.setup.as_ref().unwrap();
        assert_eq!((setup.job.is_none(), setup.closed), (true, Some(Closed::World)));
        assert_eq!(setup.last.as_ref().unwrap().result, JobResult::Done { changed: false });
        assert_eq!((client_state(&after), brief(&after).1), (Condition::Ok, Some(Action::Play)));
    }
}
