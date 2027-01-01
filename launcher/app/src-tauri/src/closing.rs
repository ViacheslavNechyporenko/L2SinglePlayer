// The question before the window closes while the world runs. Here is only when to ask; the words are in src\ui\CloseQuestion.tsx.

use std::sync::{Mutex, PoisonError};
use std::time::{Duration, Instant};

use tauri::{State, Window};

/// The page opens the question on this event (src\App.tsx).
pub const QUESTION_EVENT: &str = "close-question";
/// A second request later than this closes the window: the page may hang, and the player must not be locked in. Sooner it is
/// the same click.
pub const SAME_CLICK: Duration = Duration::from_secs(1);

/// When the question was shown; None - it is not shown.
#[derive(Default)]
pub struct Question(Mutex<Option<Instant>>);

impl Question {
    /// Whether the window may close now. Otherwise the question has to be shown.
    pub fn may_close(&self, now: Instant, world_lives: impl FnOnce() -> bool) -> bool {
        let mut shown = self.0.lock().unwrap_or_else(PoisonError::into_inner);
        match *shown {
            Some(since) => now.saturating_duration_since(since) > SAME_CLICK,
            None if world_lives() => {
                *shown = Some(now);
                false
            }
            None => true,
        }
    }

    /// The player stays: the next request asks again.
    pub fn stay(&self) {
        *self.0.lock().unwrap_or_else(PoisonError::into_inner) = None;
    }
}

#[tauri::command]
pub fn stay(question: State<'_, Question>) {
    question.stay();
}

/// The answer "close": past the question. The world lives on without the launcher; when its windows are hidden, the guard ends the
/// models after the servers (guard.rs).
#[tauri::command]
pub fn close_launcher(window: Window) -> tauri::Result<()> {
    window.destroy()
}
