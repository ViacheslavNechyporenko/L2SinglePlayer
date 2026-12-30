// The window is never smaller than its pages need: its edge stops at the end of the panels instead of cutting them off.
// The page measures the height (src\App.tsx), here the minimum is counted for the monitor of the window and applied. The page
// knows nothing of monitors and of the way back from the maximized window, so every move and resize of the window is looked at too.

use std::sync::Mutex;

use tauri::{LogicalSize, Manager, PhysicalPosition, PhysicalSize, Window};

/// Below this width "Diagnostics" is one long column: the same number stands in the media query of src\styles.css.
pub const TWO_COLUMNS: f64 = 1160.0;
/// minWidth and minHeight of tauri.conf.json: the minimum on a screen that is too small for the pages.
pub const BASE_WIDTH: f64 = 960.0;
pub const BASE_HEIGHT: f64 = 640.0;

/// One axis of the window and of the work area of its monitor, in physical pixels. The window here is its client area: around it
/// are invisible borders that may hang over the edge of the work area.
#[derive(Clone, Copy)]
pub struct Axis {
    pub start: i32,
    pub length: u32,
    pub area_start: i32,
    pub area_length: u32,
}

#[derive(Debug, PartialEq)]
pub struct Fit {
    pub minimum: u32,
    pub length: u32,
    /// Zero or less: up or to the left.
    pub shift: i32,
}

/// `need` and `base` are in logical pixels. The minimum is never larger than the work area.
pub fn fit(axis: Axis, need: f64, base: f64, scale: f64) -> Fit {
    let pixels = |logical: f64| (logical * scale).ceil() as u32;
    let wanted = pixels(need.max(base));
    let minimum = if wanted <= axis.area_length { wanted } else { pixels(base).min(axis.area_length) };
    let length = axis.length.max(minimum);
    let over = axis.start + length as i32 - (axis.area_start + axis.area_length as i32);
    // Only a window that grew is moved: otherwise the player has put it there. What grew is as long as the minimum, so it fits
    // into the work area and does not leave it at the other side.
    let shift = if length > axis.length { -over.max(0) } else { 0 };
    Fit { minimum, length, shift }
}

/// What the page has asked for and what the window has already.
#[derive(Default)]
pub struct Asked {
    height: Mutex<Option<f64>>,
    minimum: Mutex<Option<LogicalSize<f64>>>,
}

/// The page needs this height of the window, in logical pixels.
#[tauri::command(async)]
pub fn fit_window(window: Window, height: f64) -> tauri::Result<()> {
    *window.state::<Asked>().height.lock().unwrap() = Some(height);
    let same = window.clone();
    // In one go in the thread of the window: nothing changes between the questions and the answer.
    window.run_on_main_thread(move || {
        let _ = refit(&same);
    })
}

/// Called in the thread of the window.
pub fn refit(window: &Window) -> tauri::Result<()> {
    let asked = window.state::<Asked>();
    let Some(height) = *asked.height.lock().unwrap() else {
        return Ok(());
    };
    // A new minimum would bring a maximized window back to its usual size: in tao 0.38.0 set_min_inner_size ends with
    // set_inner_size, and that takes the MAXIMIZED flag off (platform_impl\windows\window.rs:237-285). Nothing is lost: the way
    // back is a resize, and it comes here again.
    if window.is_maximized()? || window.is_fullscreen()? || window.is_minimized()? {
        return Ok(());
    }
    let Some(monitor) = window.current_monitor()? else {
        return Ok(());
    };
    let (scale, area) = (window.scale_factor()?, monitor.work_area());
    let (position, size) = (window.inner_position()?, window.inner_size()?);
    let across = Axis { start: position.x, length: size.width, area_start: area.position.x, area_length: area.size.width };
    let down = Axis { start: position.y, length: size.height, area_start: area.position.y, area_length: area.size.height };
    let across = fit(across, TWO_COLUMNS, BASE_WIDTH, scale);
    let down = fit(down, height, BASE_HEIGHT, scale);

    // Logical: a physical one would keep the window too large on the way to a monitor with a smaller scale.
    let minimum = LogicalSize::new(f64::from(across.minimum) / scale, f64::from(down.minimum) / scale);
    if asked.minimum.lock().unwrap().replace(minimum) != Some(minimum) {
        window.set_min_size(Some(minimum))?;
    }
    // The minimum only stops the hand, it does not enlarge the window (tao answers WM_WINDOWPOSCHANGING itself).
    if across.length > size.width || down.length > size.height {
        window.set_size(PhysicalSize::new(across.length, down.length))?;
    }
    if across.shift != 0 || down.shift != 0 {
        let outer = window.outer_position()?;
        window.set_position(PhysicalPosition::new(outer.x + across.shift, outer.y + down.shift))?;
    }
    Ok(())
}
