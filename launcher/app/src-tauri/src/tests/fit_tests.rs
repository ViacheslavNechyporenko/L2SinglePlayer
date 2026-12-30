use crate::fit::{fit, Axis, Fit, BASE_HEIGHT, BASE_WIDTH, TWO_COLUMNS};

/// A 1920 x 1080 monitor with a taskbar of 48 pixels.
const AREA_HEIGHT: u32 = 1032;

fn axis(start: i32, length: u32, area_start: i32, area_length: u32) -> Axis {
    Axis { start, length, area_start, area_length }
}

fn down(start: i32, length: u32) -> Axis {
    axis(start, length, 0, AREA_HEIGHT)
}

#[test]
fn the_need_is_the_minimum() {
    assert_eq!(fit(down(100, 800), 781.0, BASE_HEIGHT, 1.0), Fit { minimum: 781, length: 800, shift: 0 });
    assert_eq!(fit(axis(0, 1280, 0, 1920), TWO_COLUMNS, BASE_WIDTH, 1.0), Fit { minimum: 1160, length: 1280, shift: 0 });
}

#[test]
fn never_below_the_base() {
    assert_eq!(fit(down(100, 800), 300.0, BASE_HEIGHT, 1.0).minimum, 640);
}

#[test]
fn a_need_as_high_as_the_work_area_still_fits() {
    assert_eq!(fit(down(0, 1032), 1032.0, BASE_HEIGHT, 1.0).minimum, 1032);
    assert_eq!(fit(down(0, 1032), 1033.0, BASE_HEIGHT, 1.0).minimum, 640);
}

#[test]
fn a_low_screen_keeps_the_base_and_the_window() {
    // 1366 x 768 without the taskbar.
    assert_eq!(fit(axis(0, 720, 0, 720), 781.0, BASE_HEIGHT, 1.0), Fit { minimum: 640, length: 720, shift: 0 });
}

#[test]
fn a_screen_below_the_base_is_the_minimum() {
    assert_eq!(fit(axis(0, 600, 0, 600), 781.0, BASE_HEIGHT, 1.0), Fit { minimum: 600, length: 600, shift: 0 });
    assert_eq!(fit(axis(0, 800, 0, 800), TWO_COLUMNS, BASE_WIDTH, 1.0), Fit { minimum: 800, length: 800, shift: 0 });
}

#[test]
fn a_narrow_work_area_keeps_the_base_width() {
    assert_eq!(fit(axis(0, 1024, 0, 1024), TWO_COLUMNS, BASE_WIDTH, 1.0), Fit { minimum: 960, length: 1024, shift: 0 });
}

#[test]
fn scaled_screens() {
    // 125 %: 781 x 1.25 = 976.25, rounded up - half a pixel less would bring the scroll bar back.
    assert_eq!(fit(down(0, 1000), 781.0, BASE_HEIGHT, 1.25), Fit { minimum: 977, length: 1000, shift: 0 });
    // 150 %: 1171.5 does not fit into 1032, the base 640 does.
    assert_eq!(fit(down(0, 1000), 781.0, BASE_HEIGHT, 1.5), Fit { minimum: 960, length: 1000, shift: 0 });
    assert_eq!(fit(axis(0, 1900, 0, 1920), TWO_COLUMNS, BASE_WIDTH, 1.5).minimum, 1740);
    // 175 %: even the base is higher than the screen.
    assert_eq!(fit(down(0, 1000), 781.0, BASE_HEIGHT, 1.75).minimum, AREA_HEIGHT);
}

#[test]
fn growth_with_room_below_does_not_move() {
    assert_eq!(fit(down(100, 700), 781.0, BASE_HEIGHT, 1.0), Fit { minimum: 781, length: 781, shift: 0 });
}

#[test]
fn growth_over_the_edge_moves_the_window_back() {
    // 300 + 781 = 1081, 49 more than the work area.
    assert_eq!(fit(down(300, 700), 781.0, BASE_HEIGHT, 1.0), Fit { minimum: 781, length: 781, shift: -49 });
    // As high as the work area: up to its top and no further.
    assert_eq!(fit(down(300, 700), 1032.0, BASE_HEIGHT, 1.0), Fit { minimum: 1032, length: 1032, shift: -300 });
}

#[test]
fn without_growth_the_window_stays_over_the_edge() {
    assert_eq!(fit(down(600, 800), 781.0, BASE_HEIGHT, 1.0), Fit { minimum: 781, length: 800, shift: 0 });
}

#[test]
fn a_monitor_with_negative_coordinates() {
    // Above the main one: -1080 .. -48.
    assert_eq!(fit(axis(-700, 700, -1080, 1032), 781.0, BASE_HEIGHT, 1.0), Fit { minimum: 781, length: 781, shift: -129 });
    assert_eq!(fit(axis(-1000, 700, -1080, 1032), 781.0, BASE_HEIGHT, 1.0), Fit { minimum: 781, length: 781, shift: 0 });
    // To the left of it: -1920 .. 0.
    assert_eq!(
        fit(axis(-1000, 960, -1920, 1920), TWO_COLUMNS, BASE_WIDTH, 1.0),
        Fit { minimum: 1160, length: 1160, shift: -160 }
    );
}

#[test]
fn the_same_numbers_stand_in_the_other_files() {
    let config: serde_json::Value = serde_json::from_str(include_str!("../../tauri.conf.json")).unwrap();
    let window = &config["app"]["windows"][0];
    assert_eq!((window["minWidth"].as_f64(), window["minHeight"].as_f64()), (Some(BASE_WIDTH), Some(BASE_HEIGHT)));
    assert!(include_str!("../../../src/styles.css").contains(&format!("@media (min-width: {TWO_COLUMNS}px)")));
}
