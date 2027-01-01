// The rules for the windows of the servers on lists made here; then the calls of Windows, tried by hand on a window of the test itself.

use std::collections::BTreeSet;
use std::os::windows::process::CommandExt;
use std::process::{Child, Command, Stdio};
use std::time::{Duration, Instant};

use windows::Win32::System::Threading::CREATE_NO_WINDOW;

use super::folder_processes_tests::process;

use crate::folder_processes::Own;
use crate::server_windows::{carry_out, kind_of, windows_of, Deed, Keeper, Kind, Seen, Server, Servers, Shown};
use crate::win;

const GAME: u32 = 10;
const LOGIN: u32 = 11;
/// A Java of somebody else.
const STRANGER: u32 = 99;
const GAME_TITLE: &str = "Mobius - GameServer";
const LOGIN_TITLE: &str = "Mobius - LoginServer";

fn servers() -> Servers {
    Servers { game: vec![GAME], login: vec![LOGIN] }
}

fn window(window: isize, pid: u32, class: &str, title: &str, visible: bool) -> Seen {
    Seen { window, pid, kind: kind_of(class), title: title.to_string(), visible, minimized: false }
}

fn game(number: isize, visible: bool) -> Seen {
    window(number, GAME, "SunAwtFrame", GAME_TITLE, visible)
}

fn login(number: isize, visible: bool) -> Seen {
    window(number, LOGIN, "SunAwtFrame", LOGIN_TITLE, visible)
}

fn bare(number: isize, pid: u32) -> Seen {
    window(number, pid, "SunAwtWindow", "", true)
}

fn hiding() -> Keeper {
    let mut keeper = Keeper::default();
    keeper.set_mode(false);
    keeper
}

fn look(keeper: &mut Keeper, seen: &[Seen]) -> Vec<Deed> {
    keeper.look(&servers(), seen).0
}

#[test]
fn the_classes_of_java() {
    assert_eq!(kind_of("SunAwtFrame"), Kind::Frame);
    assert_eq!(kind_of("SunAwtWindow"), Kind::Bare);
    for class in ["SunAwtDialog", "ConsoleWindowClass", "Lineage II", "sunawtframe", ""] {
        assert_eq!(kind_of(class), Kind::Other, "{class}");
    }
}

#[test]
fn the_processes_of_the_servers() {
    let own = Own {
        game: vec![process(1, "java.exe", None, None)],
        login: vec![process(2, "java.exe", None, None), process(3, "java.exe", None, None)],
        rest: vec![process(4, "cmd.exe", None, None)],
        unread: vec![process(5, "java.exe", None, None)],
        ..Own::default()
    };
    assert_eq!(Servers::of(&own), Servers { game: vec![1], login: vec![2, 3] });
}

#[test]
fn nothing_is_touched_until_the_page_has_told() {
    let mut keeper = Keeper::default();
    let (deeds, shown) = keeper.look(&servers(), &[game(1, true), bare(2, LOGIN), login(3, false)]);
    assert!(deeds.is_empty());
    assert_eq!(shown, Shown { game: Some(true), login: Some(false) });
    // Seen meanwhile: the splash screen of this server is over.
    keeper.set_mode(false);
    assert_eq!(look(&mut keeper, &[game(1, true), bare(4, GAME)]), [Deed::Hide(1)]);
}

#[test]
fn the_splash_screen_goes_and_the_menu_stays() {
    let mut keeper = hiding();
    // The main window is there from the beginning, but not on the screen.
    let splash = [bare(2, GAME), game(1, false)];
    assert_eq!(look(&mut keeper, &splash), [Deed::Hide(2)]);
    // Not hidden yet: the order waits in the queue of the server.
    assert_eq!(look(&mut keeper, &splash), [Deed::Hide(2)]);
    assert_eq!(look(&mut keeper, &[game(1, true)]), [Deed::Hide(1)]);
    // From now on it is a menu, whatever the main window does.
    for visible in [false, true] {
        let deeds = look(&mut keeper, &[game(1, visible), bare(3, GAME)]);
        assert!(!deeds.contains(&Deed::Hide(3)), "{deeds:?}");
    }
    // Both at once: the main window has come, so this is a menu already.
    assert_eq!(look(&mut hiding(), &[bare(5, GAME), game(6, true)]), [Deed::Hide(6)]);
    // The other server has a splash screen of its own.
    assert_eq!(look(&mut keeper, &[game(1, false), bare(3, GAME), bare(4, LOGIN)]), [Deed::Hide(4)]);
}

#[test]
fn other_windows_are_not_touched() {
    let others = [
        window(1, GAME, "SunAwtDialog", "Select an option", true),
        window(2, GAME, "ConsoleWindowClass", "L2 Game", true),
        // Of another Java, also with the same title.
        window(3, STRANGER, "SunAwtFrame", GAME_TITLE, true),
        bare(4, STRANGER),
        // The frame Java keeps for windows without an owner.
        window(5, GAME, "SunAwtFrame", "", false),
    ];
    let mut keeper = hiding();
    assert_eq!(keeper.look(&servers(), &others), (Vec::new(), Shown::default()));
    for server in [Server::Game, Server::Login] {
        assert!(keeper.toggle(server, &servers(), &others).is_empty());
    }
    assert!(keeper.leave(&servers(), &others).is_empty());
    // No folder of the game, no servers: nobody's windows at all.
    assert_eq!(hiding().look(&Servers::default(), &[game(1, true)]), (Vec::new(), Shown::default()));
}

/// The log viewer and "About" are frames as the main window is, and the player has opened them himself.
#[test]
fn of_the_frames_only_the_main_one_is_hidden() {
    let more = |main: bool| {
        [
            window(5, GAME, "SunAwtFrame", "", false),
            window(3, GAME, "SunAwtFrame", "Mobius - Log Viewer", true),
            window(4, GAME, "SunAwtFrame", "About", true),
            game(1, main),
        ]
    };
    let mut keeper = hiding();
    assert_eq!(keeper.look(&servers(), &more(true)), (vec![Deed::Hide(1)], Shown { game: Some(true), login: None }));
    assert_eq!(keeper.look(&servers(), &more(false)), (Vec::new(), Shown { game: Some(false), login: None }));
    assert_eq!(keeper.leave(&servers(), &more(false)), [Deed::Lay(1)]);
    // A core that names its window in another way: the first frame that comes, and it stays the main one.
    let renamed = |number, title: &str| window(number, GAME, "SunAwtFrame", title, true);
    let mut keeper = hiding();
    assert_eq!(look(&mut keeper, &[renamed(7, "L2")]), [Deed::Hide(7)]);
    assert_eq!(look(&mut keeper, &[renamed(8, "About"), Seen { visible: false, ..renamed(7, "L2") }]), []);
}

#[test]
fn what_the_player_has_shown_stays() {
    let mut keeper = hiding();
    assert_eq!(look(&mut keeper, &[game(1, true), login(2, true)]), [Deed::Hide(1), Deed::Hide(2)]);
    let hidden = [game(1, false), login(2, false)];
    assert!(look(&mut keeper, &hidden).is_empty());
    assert_eq!(keeper.toggle(Server::Game, &servers(), &hidden), [Deed::Bring { window: 1, minimized: false }]);
    for _ in 0..3 {
        let (deeds, shown) = keeper.look(&servers(), &[game(1, true), login(2, false)]);
        assert_eq!((deeds, shown), (Vec::new(), Shown { game: Some(true), login: Some(false) }));
    }
    // Minimized is on the screen too: the second click hides it, and it is hidden again whoever shows it.
    let minimized = Seen { minimized: true, ..game(1, true) };
    assert_eq!(keeper.toggle(Server::Game, &servers(), &[minimized]), [Deed::Hide(1)]);
    assert_eq!(look(&mut keeper, &[game(1, true)]), [Deed::Hide(1)]);
    // Hidden while it was minimized: comes back whole.
    let folded = Seen { minimized: true, ..game(1, false) };
    assert_eq!(keeper.toggle(Server::Game, &servers(), &[folded]), [Deed::Bring { window: 1, minimized: true }]);
}

#[test]
fn a_restarted_server_is_hidden_anew() {
    let mut keeper = hiding();
    look(&mut keeper, &[game(1, true)]);
    keeper.toggle(Server::Game, &servers(), &[game(1, false)]);
    assert!(look(&mut keeper, &[game(1, true)]).is_empty());
    // Another window of the same process.
    assert_eq!(look(&mut keeper, &[game(2, true)]), [Deed::Hide(2)]);
    // Another process, even with the number of the old window: its splash screen, then its main window.
    let next = Servers { game: vec![20], login: vec![] };
    let of_next = |mut seen: Seen| {
        seen.pid = 20;
        seen
    };
    keeper.toggle(Server::Game, &servers(), &[game(2, false)]);
    assert_eq!(keeper.look(&next, &[]), (Vec::new(), Shown::default()));
    assert_eq!(keeper.look(&next, &[of_next(bare(7, 0)), of_next(game(2, false))]).0, [Deed::Hide(7)]);
    assert_eq!(keeper.look(&next, &[of_next(game(2, true))]).0, [Deed::Hide(2)]);
}

#[test]
fn the_switch_between_the_two_ways() {
    let mut keeper = hiding();
    look(&mut keeper, &[game(1, true), login(2, false)]);
    // Said again by every change of the language: nothing changes.
    keeper.set_mode(false);
    assert!(look(&mut keeper, &[game(1, false), login(2, false)]).is_empty());
    // Only what the launcher has hidden comes back: the other one waits for its splash screen.
    keeper.set_mode(true);
    assert_eq!(look(&mut keeper, &[game(1, false), login(2, false)]), [Deed::Return(1)]);
    // Once: a server may hide its window by itself.
    assert!(look(&mut keeper, &[game(1, false), login(2, true), bare(3, LOGIN)]).is_empty());
    // The order to hide has not been carried out yet: the new one goes after it.
    let mut hasty = hiding();
    look(&mut hasty, &[game(1, true)]);
    hasty.set_mode(true);
    assert_eq!(look(&mut hasty, &[game(1, true)]), [Deed::Return(1)]);
    // With the windows on the menu of the icon works too, and what it has hidden stays hidden.
    assert_eq!(keeper.toggle(Server::Game, &servers(), &[game(1, true)]), [Deed::Hide(1)]);
    assert!(look(&mut keeper, &[game(1, false)]).is_empty());
    assert_eq!(keeper.toggle(Server::Game, &servers(), &[game(1, false)]), [Deed::Bring { window: 1, minimized: false }]);
    // Back: also those the player has shown himself.
    keeper.set_mode(false);
    assert_eq!(look(&mut keeper, &[game(1, true), login(2, true)]), [Deed::Hide(1), Deed::Hide(2)]);
}

#[test]
fn a_closing_launcher_leaves_no_server_without_a_window() {
    let seen = [game(1, false), login(2, true), bare(3, GAME), window(4, STRANGER, "SunAwtFrame", GAME_TITLE, false)];
    let mut keeper = Keeper::default();
    keeper.set_mode(true);
    assert_eq!(keeper.leave(&servers(), &seen), [Deed::Lay(1)]);
    // The other one was told to hide a moment ago.
    let mut keeper = hiding();
    assert_eq!(look(&mut keeper, &seen), [Deed::Hide(2), Deed::Hide(3)]);
    assert_eq!(keeper.leave(&servers(), &seen), [Deed::Lay(1), Deed::Lay(2)]);
    // The thread that hides may still have its turn.
    assert!(look(&mut keeper, &[game(1, true), login(2, true), bare(3, GAME)]).is_empty());
}

// ------------------------------------------------------------------------------------------------------------------- the windows

struct Program(Child);

impl Drop for Program {
    fn drop(&mut self) {
        let _ = self.0.kill();
        let _ = self.0.wait();
    }
}

/// By hand: `cargo test --offline real_window_hides_and_returns -- --ignored`. A small window comes up for a few seconds.
#[test]
#[ignore = "shows a real window"]
fn real_window_hides_and_returns() {
    const TITLE: &str = "l2sp test window Server";
    let script = format!(
        "Add-Type -AssemblyName System.Windows.Forms; $f = New-Object System.Windows.Forms.Form; $f.Text = '{TITLE}'; \
         [System.Windows.Forms.Application]::Run($f)"
    );
    let shell = win::system_folder().unwrap().join(r"WindowsPowerShell\v1.0\powershell.exe");
    let child = Command::new(shell)
        .args(["-NoProfile", "-Command", &script])
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .creation_flags(CREATE_NO_WINDOW.0)
        .spawn()
        .unwrap();
    let program = Program(child);
    let pid = program.0.id();
    // Windows Forms has a class of its own; hidden windows of the same process are none.
    let kind = |class: &str| if class.starts_with("WindowsForms10.Window.8") { Kind::Frame } else { Kind::Other };
    let find = || {
        let seen = windows_of(&BTreeSet::from([pid]), kind).unwrap();
        assert!(seen.iter().all(|one| one.pid == pid));
        seen.into_iter().find(|one| one.kind == Kind::Frame && one.title == TITLE)
    };
    let until = |what: &str, is: &dyn Fn(&Seen) -> bool| {
        let begun = Instant::now();
        loop {
            if let Some(seen) = find().filter(|seen| is(seen)) {
                return seen;
            }
            assert!(begun.elapsed() < Duration::from_secs(30), "{what}: {:?}", find());
            std::thread::sleep(Duration::from_millis(50));
        }
    };
    let servers = Servers { game: vec![pid], login: vec![] };
    let window = until("it did not come up", &|seen| seen.visible).window;
    let mut keeper = hiding();
    let mut turn = |mode: bool| {
        keeper.set_mode(mode);
        let deeds = keeper.look(&servers, &[find().unwrap()]).0;
        carry_out(&deeds);
        deeds
    };
    assert_eq!(turn(false), [Deed::Hide(window)]);
    assert_eq!(until("it did not hide", &|seen| !seen.visible).window, window);
    assert_eq!(turn(true), [Deed::Return(window)]);
    until("it did not return", &|seen| seen.visible && !seen.minimized);
    // As a launcher that closes leaves it, and as the menu of the icon brings it back.
    assert_eq!(turn(false), [Deed::Hide(window)]);
    let hidden = until("it did not hide again", &|seen| !seen.visible);
    let deeds = keeper.leave(&servers, &[hidden]);
    assert_eq!(deeds, [Deed::Lay(window)]);
    carry_out(&deeds);
    until("it is not in the taskbar", &|seen| seen.visible && seen.minimized);
    carry_out(&[Deed::Bring { window, minimized: true }]);
    until("it did not come forward", &|seen| seen.visible && !seen.minimized);
}
