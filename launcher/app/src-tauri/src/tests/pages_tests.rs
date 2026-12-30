// The pages of the game server in the browser: the port, when they are open, and what is opened.

use std::sync::atomic::Ordering;

use super::start_tests::{inspector, project, FakeWindows, Scene, MAP_PORT};
use super::TempDir;
use crate::pages::{judge, parse_port, read_port, MapPort, Page, Pages, PagesState};
use crate::running::{Activity, PortService};

const SETTINGS: &str = r"server\game\data\aibots\life.ini";

#[test]
fn the_port_in_the_settings() {
    for (text, port) in [
        ("MapPort = 8787", MapPort::Port(8787)),
        ("# MapPort = 1\r\n  mapport=9000 \r\n", MapPort::Port(9000)),
        // The server takes the last one.
        ("MapPort = 1\nMapPort = 2", MapPort::Port(2)),
        ("MapPort = 0", MapPort::Off),
        ("MapPort = -5", MapPort::Off),
        ("MapPort = 70000", MapPort::Port(65535)),
        ("MapPort =", MapPort::Unknown),
        ("MapPort = many", MapPort::Unknown),
        ("MapPorts = 8787\nMapPort", MapPort::Unknown),
        ("", MapPort::Unknown),
    ] {
        assert_eq!(parse_port(text), port, "{text:?}");
    }
    let temp = TempDir::new();
    assert_eq!(read_port(temp.path()), MapPort::NeverStarted);
    // There, and cannot be read: the usual port is not guessed.
    temp.folder(SETTINGS);
    assert_eq!(read_port(temp.path()), MapPort::Unknown);
}

#[test]
fn addresses() {
    assert_eq!(Page::Map.address(8787), "http://127.0.0.1:8787/");
    assert_eq!(Page::Ai.address(9000), "http://127.0.0.1:9000/ai.html");
    assert_eq!(Page::Settings.address(8787), "http://127.0.0.1:8787/settings.html");
    assert_eq!(Page::Crystals.address(8787), "http://127.0.0.1:8787/crystals.html");
    // The page of the launcher names one of these, and nothing else gets through.
    let parse = serde_json::from_str::<Page>;
    assert_eq!((parse(r#""map""#).unwrap(), parse(r#""ai""#).unwrap()), (Page::Map, Page::Ai));
    assert_eq!((parse(r#""settings""#).unwrap(), parse(r#""crystals""#).unwrap()), (Page::Settings, Page::Crystals));
    for (name, page, file) in [
        ("gmShop", Page::GmShop, "gmshop.html"),
        ("buffer", Page::Buffer, "buffer.html"),
        ("textbook", Page::Textbook, "textbook.html"),
        ("rank", Page::Rank, "rank.html"),
        ("quests", Page::Quests, "quests.html"),
        ("dungeonLab", Page::DungeonLab, "dlab.html"),
        ("raidLab", Page::RaidLab, "rlab.html"),
    ] {
        assert_eq!(serde_json::from_value::<Page>(name.into()).unwrap(), page);
        assert_eq!(page.address(8787), format!("http://127.0.0.1:8787/{file}"));
    }
    for other in [r#""dlab""#, r#""rank.html""#, r#""http://example.org""#, r#""../ai.html""#, r#""Map""#, "1"] {
        assert!(parse(other).is_err(), "{other}");
    }
}

#[test]
fn when_they_are_open() {
    let on = |activity: Activity| move |port| PortService { activity, port, occupied_by: None };
    let state = |port, game, under_way, listener| judge(port, game, under_way, on(listener)).state;
    let port = MapPort::Port(MAP_PORT);
    for (listener, expected) in [
        (Activity::Running, PagesState::Open),
        (Activity::Occupied, PagesState::Occupied),
        (Activity::Stopped, PagesState::Silent),
        (Activity::Unknown, PagesState::Unknown),
    ] {
        assert_eq!(state(port, Activity::Running, false, listener), expected);
    }
    // Whoever is on the port, without the game server there are no pages.
    for (game, under_way, expected) in [
        (Activity::Stopped, false, PagesState::Asleep),
        (Activity::Stopped, true, PagesState::Waking),
        (Activity::Starting, false, PagesState::Waking),
        (Activity::Stopping, false, PagesState::Asleep),
        (Activity::Occupied, false, PagesState::Asleep),
        (Activity::Unknown, false, PagesState::Unknown),
    ] {
        assert_eq!(state(port, game, under_way, Activity::Running), expected, "{game:?}");
    }
    for game in [Activity::Running, Activity::Stopped] {
        assert_eq!(state(MapPort::Off, game, false, Activity::Running), PagesState::Off);
        assert_eq!(state(MapPort::Unknown, game, false, Activity::Running), PagesState::Unknown);
    }
    assert_eq!(state(MapPort::NeverStarted, Activity::Stopped, false, Activity::Running), PagesState::NeverStarted);
    assert_eq!(state(MapPort::NeverStarted, Activity::Running, false, Activity::Running), PagesState::Unknown);
}

#[test]
fn only_the_pages_of_the_game_server_are_opened() {
    let temp = project();
    temp.file(SETTINGS, "MapPort = 8787\r\n");
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    for (scene, state, occupied_by) in [
        (Scene::Nothing, PagesState::Asleep, None),
        (Scene::GameLoads, PagesState::Waking, None),
        (Scene::Works, PagesState::Silent, None),
        (Scene::PagesTaken, PagesState::Occupied, Some("other.exe")),
        // Another java of the same project is not the game server.
        (Scene::PagesOfTheNeighbour, PagesState::Occupied, Some("java.exe")),
        (Scene::Dark, PagesState::Unknown, None),
    ] {
        windows.now(scene);
        for page in [Page::Map, Page::Ai] {
            let pages = inspector.open_page(page).unwrap().pages.unwrap();
            assert_eq!(pages, Pages { state, port: Some(MAP_PORT), occupied_by: occupied_by.map(str::to_string) });
        }
    }
    assert!(windows.opened.lock().unwrap().is_empty());
    windows.now(Scene::WorksWithPages);
    inspector.open_page(Page::Map).unwrap();
    inspector.open_page(Page::Ai).unwrap();
    assert_eq!(*windows.opened.lock().unwrap(), ["http://127.0.0.1:8787/", "http://127.0.0.1:8787/ai.html"]);
    windows.refuse.store(true, Ordering::SeqCst);
    assert!(inspector.open_page(Page::Map).unwrap_err().contains("os error 2"));
    // Switched off while the server works.
    temp.file(SETTINGS, "MapPort = 0");
    assert_eq!(inspector.open_page(Page::Map).unwrap().pages.unwrap().state, PagesState::Off);
}

/// The server writes its settings with this key and shows both pages.
#[test]
fn the_module_is_the_one_we_know() {
    assert!(include_str!("../../../../../src/aibots/AiLife.java").contains("\"MapPort = 8787\""));
    let map = include_str!("../../../../../src/aibots/AiMap.java");
    assert!(map.contains("InetAddress.getLoopbackAddress(), port)"));
    assert!(!include_str!("../../../../../src/aibots/web/ai.html").is_empty());
}
