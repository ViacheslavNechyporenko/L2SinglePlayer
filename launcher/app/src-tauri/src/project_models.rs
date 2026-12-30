// The language models of this folder after the world has gone: the button that stops them, the end of the world the launcher has noticed by
// itself, and the guard a closing launcher leaves behind. The models live until the end of the game server, so nothing here touches them
// while a server of the game is there, or may be, or is on its way up.

use std::path::Path;
use std::time::{Duration, Instant};

use serde::Serialize;

use crate::folder_processes::{self, Own, Process};
use crate::guard;
use crate::project::{lock, Inspector, ProjectState};
use crate::root::ProjectRoot;
use crate::running::{self, Activity, Observed};
use crate::sleeper::Place;
use crate::world_end::{Hands, WorldEnd};

/// A list of processes of the loop of the windows is good for this long.
const FRESH: Duration = Duration::from_secs(3);
/// Models that are there this long after the button do not go.
const STUCK: Duration = Duration::from_secs(10);

/// The language models that work though the world sleeps.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ModelsLeft {
    /// Process::title(), in the order they are ended.
    pub list: Vec<String>,
    /// The button was pressed a while ago, and they are still there.
    pub failed: bool,
}

/// What goes on with the world besides its processes.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct Around {
    /// The launcher starts the world.
    pub waking: bool,
    /// The launcher puts it to sleep or restarts it.
    pub falling: bool,
    /// A step changes the server.
    pub updating: bool,
    /// A game server works or loads on this computer, whatever folder it is of: the models may be asked by it too.
    pub some_game: bool,
}

/// Whether the button is there at all: there are models, and nobody needs them.
pub fn may_stop(own: &Own, around: Around) -> bool {
    let quiet = !around.waking && !around.falling && !around.updating && !around.some_game;
    quiet && !own.models.is_empty() && own.game.is_empty() && !own.awaits_a_game()
}

/// The press of the button has done its work, or the world lives again: it is not spoken of any more.
pub fn forgets_the_press(own: &Own, around: Around) -> bool {
    let lives = !own.game.is_empty() || own.game_file_runs || own.world_file_runs;
    around.waking || around.falling || own.models.is_empty() || lives
}

/// running::game knows no other activity with a process of a game server behind it.
fn some_game(seen: &Observed) -> bool {
    matches!(running::game(seen).activity, Activity::Running | Activity::Starting)
}

/// `pressed` - when the button was pressed last. None - there is no button.
pub fn models_left(own: &Own, around: Around, pressed: Option<Instant>, now: Instant) -> Option<ModelsLeft> {
    let failed = pressed.is_some_and(|pressed| now.saturating_duration_since(pressed) > STUCK);
    may_stop(own, around).then(|| ModelsLeft { list: own.models.iter().map(Process::title).collect(), failed })
}

/// What is remembered between the looks; the lock of it is held for a moment.
#[derive(Default)]
pub struct AfterWorld {
    end: WorldEnd,
    /// The last list of the loop of the windows, and when it was asked for.
    last: Option<(Instant, Own)>,
    pressed: Option<Instant>,
    #[cfg(test)]
    later: Duration,
}

impl AfterWorld {
    fn now(&self) -> Instant {
        let now = Instant::now();
        #[cfg(test)]
        let now = now + self.later;
        now
    }

    fn fresh(&self) -> Option<Own> {
        self.last.as_ref().filter(|(asked, _)| self.now().saturating_duration_since(*asked) <= FRESH).map(|(_, own)| own.clone())
    }
}

impl Inspector {
    /// The launcher starts the world right now.
    fn is_waking(&self) -> bool {
        self.hidden.goes() || lock(&self.wake).under_way()
    }

    /// Every second, with what this folder runs. None - Windows gave no list. `hides` - the windows of the servers are hidden: only then
    /// the launcher answers for the end of the world.
    pub fn follow_the_world(&self, own: Option<Own>, hides: bool) {
        let hands = if !hides || self.sleeper.busy() {
            Hands::Theirs
        } else if self.is_waking() {
            Hands::Busy
        } else {
            Hands::Free
        };
        let (before, now) = {
            let after = lock(&self.after_world);
            (after.end, after.now())
        };
        let updating = || self.folder().is_none_or(|root| self.setup.changes_server(&root));
        let (mut end, close) = before.seen(own.as_ref(), hands, updating, now);
        if close && !self.close_the_rest() {
            // Somebody was faster this very moment: the next look says what it was.
            end = before;
        }
        let mut after = lock(&self.after_world);
        after.end = end;
        after.last = own.map(|own| (now, own));
    }

    /// False - not begun. The start of the world takes the same lock before it looks whether something stands in its way.
    fn close_the_rest(&self) -> bool {
        let Some(root) = self.folder() else {
            return false;
        };
        let wake = lock(&self.wake);
        !wake.under_way() && !self.hidden.goes() && self.sleeper.world_ended(Place { root: &root, outside: &*self.outside })
    }

    fn around(&self, seen: &Observed, updating: bool) -> Around {
        Around { waking: self.is_waking(), falling: self.sleeper.busy(), updating, some_game: some_game(seen) }
    }

    /// For the page and for the menu by the clock. With a living world no list of processes is asked for.
    pub(crate) fn models_left(&self, root: &Path, seen: &Observed, updating: bool) -> Option<ModelsLeft> {
        let around = self.around(seen, updating);
        let known = lock(&self.after_world).fresh();
        let own = known.or_else(|| {
            let needed = around == Around::default();
            needed.then(|| self.outside.folder_processes().ok()).flatten().map(|list| folder_processes::sort(root, &list))
        });
        let mut after = lock(&self.after_world);
        if around.waking || around.falling || own.as_ref().is_some_and(|own| forgets_the_press(own, around)) {
            after.pressed = None;
        }
        models_left(&own?, around, after.pressed, after.now())
    }

    /// The button: ends the language models of this folder if nothing of the world needs them this very moment. No server is touched.
    pub fn stop_models(&self) -> ProjectState {
        // Held to the end: the world is not started from here meanwhile.
        let mut memo = lock(&self.memo);
        if let ProjectRoot::Found { path } = self.root() {
            // The page may be a few seconds old: a server of another folder is seen by this look only.
            let (seen, _) = self.look_at_servers();
            let around = self.around(&seen, self.setup.changes_server(&path));
            let own = self.outside.folder_processes().ok().map(|list| folder_processes::sort(&path, &list));
            if let Some(own) = own.filter(|own| may_stop(own, around)) {
                for process in &own.models {
                    // Whether it went is seen by the next look.
                    let _ = self.outside.end_process(process);
                }
                let mut after = lock(&self.after_world);
                after.pressed = Some(after.now());
                // That list is of before the press.
                after.last = None;
            }
        }
        self.check(&mut memo)
    }

    /// The launcher closes and the world lives on: somebody has to end the models after it. `hides` - as the page has said, before the
    /// windows were given back.
    pub fn leave_a_guard(&self, hides: bool, own: &Own) {
        // The game server was seen, and its end is still to be dealt with here: the loop may not have looked since it has gone.
        let ends = lock(&self.after_world).end != WorldEnd::Unarmed;
        // A start that was not in time, a rest that is being closed, or the seconds before it: no server may be there this moment.
        let between = self.is_waking() || self.sleeper.busy() || ends;
        if let Some(root) = self.folder().filter(|_| guard::is_needed(hides, own, between)) {
            // Without it the models only stay at work.
            let _ = self.outside.leave_guard(&root);
        }
    }

    /// As if that much time had passed.
    #[cfg(test)]
    pub fn wait_after_the_world(&self, time: Duration) {
        lock(&self.after_world).later += time;
    }
}
