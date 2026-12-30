// What the icon by the clock says, without the icon itself.

use crate::server_windows::Shown;
use crate::tray::{copy_wide, face, key_of, Face, TrayHint, TrayWords};
use crate::verdict::World;

/// As the page sends them (src\windows.ts).
fn words() -> TrayWords {
    serde_json::from_value(serde_json::json!({
        "open": "Открыть", "play": "Играть", "gameWindow": "Окно игрового", "loginWindow": "Окно входа",
        "stopModels": "Остановить нейросети", "close": "Закрыть", "tooltip": "L2",
        "unknownState": "Неизвестно", "states": { "running": "Мир работает", "halfWorld": "Половина мира" }
    }))
    .unwrap()
}

#[test]
fn the_line_of_the_state() {
    let line = |world: Option<World>| face(&words(), world.and_then(key_of).as_deref(), false, false, Shown::default()).state;
    assert_eq!(line(Some(World::Running)), "Мир работает");
    // The page has a name of its own for this one, and the words are by the names of the page.
    assert_eq!(line(Some(World::Half)), "Половина мира");
    assert_eq!(line(Some(World::Starting)), "Неизвестно");
    assert_eq!(line(None), "Неизвестно");
}

#[test]
fn the_items_of_the_menu() {
    let words = words();
    let running = key_of(World::Running);
    let shown = Shown { game: Some(true), login: Some(false) };
    let full = face(&words, running.as_deref(), true, true, shown);
    assert_eq!((full.open.as_str(), full.close.as_str(), full.tooltip.as_str()), ("Открыть", "Закрыть", "L2"));
    assert_eq!((full.play.text.as_str(), full.play.enabled), ("Играть", true));
    assert_eq!((full.game.text.as_str(), full.game.enabled, full.game.ticked), ("Окно игрового", true, true));
    assert_eq!((full.login.text.as_str(), full.login.enabled, full.login.ticked), ("Окно входа", true, false));
    // Nothing to play in, no windows.
    let empty = face(&words, running.as_deref(), false, false, Shown { game: None, login: None });
    assert!(!empty.play.enabled);
    // The models: the word of the page, and the line is open only while they are left without a world.
    let line = |face: &Face| (face.models.text.clone(), face.models.enabled);
    let word = "Остановить нейросети".to_string();
    assert_eq!((line(&full), line(&empty)), ((word.clone(), true), (word, false)));
    for tick in [empty.game, empty.login] {
        assert_eq!((tick.enabled, tick.ticked), (false, false), "{}", tick.text);
    }
}

#[test]
fn before_the_page_has_told_there_are_words_too() {
    let face = face(&TrayWords::default(), key_of(World::Ready).as_deref(), false, false, Shown::default());
    for text in [face.tooltip, face.open, face.state, face.play.text, face.game.text, face.login.text, face.models.text, face.close] {
        assert!(!text.is_empty() && text.is_ascii(), "{text}");
    }
}

#[test]
fn the_hint_fits_into_its_place() {
    let hint: TrayHint = serde_json::from_value(serde_json::json!({ "title": "L2", "text": "у часов" })).unwrap();
    assert_eq!((hint.title.as_str(), hint.text.as_str()), ("L2", "у часов"));
    let cut = |text: &str| {
        let mut place = [7u16; 5];
        copy_wide(&mut place, text);
        let end = place.iter().position(|unit| *unit == 0).unwrap();
        String::from_utf16(&place[..end]).unwrap()
    };
    assert_eq!(cut(""), "");
    assert_eq!(cut("часы"), "часы");
    assert_eq!(cut("у часов"), "у ча");
    // The last letter takes two places and has only one.
    assert_eq!(cut("abc\u{1F552}"), "abc");
}
