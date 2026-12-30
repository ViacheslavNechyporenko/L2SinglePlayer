// When the launcher closes the rest of the world by itself: the game server of this folder was seen at work and has ended without an
// order of the launcher - the player has closed it in its own window, or it has crashed. The rule is about that change, not about a state:
// language models without a game server are there also before the start of the servers, and whoever has started them alone keeps them.
// Only the rule is here; the looks are given to it by project_models.rs, and the closing itself is of sleeper.rs.

use std::time::{Duration, Instant};

use crate::folder_processes::Own;

/// The game server has to be away this long: a look may fall between two programs of one start file.
pub const SURELY_GONE: Duration = Duration::from_secs(3);

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub enum WorldEnd {
    /// No game server was seen, or somebody else looks after its end.
    #[default]
    Unarmed,
    /// The game server was there.
    Armed,
    /// It has gone at that moment, and nothing says that it comes back.
    Gone(Instant),
}

/// What the launcher itself is about.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Hands {
    /// It puts the world to sleep or restarts it, or the player wants to see the windows: the end is not of this rule.
    Theirs,
    /// The world is on its way up: not now.
    Busy,
    Free,
}

impl WorldEnd {
    /// After a look at the processes of the folder; None - Windows gave no list. `updating` - a step changes the server: it is asked only
    /// when the game server has gone, for the answer touches the locks of the steps. True - the rest has to be closed now, once.
    pub fn seen(self, own: Option<&Own>, hands: Hands, updating: impl FnOnce() -> bool, now: Instant) -> (Self, bool) {
        if hands == Hands::Theirs {
            return (WorldEnd::Unarmed, false);
        }
        if own.is_some_and(|own| !own.game.is_empty()) {
            return (WorldEnd::Armed, false);
        }
        if self == WorldEnd::Unarmed {
            return (self, false);
        }
        // Without a list there is no news, but the server has to be seen away all the time.
        let Some(own) = own else {
            return (WorldEnd::Armed, false);
        };
        if updating() {
            return (WorldEnd::Unarmed, false);
        }
        // Its start file may run it again, the player starts the world by hand, or it is the Java Windows does not let us read.
        if hands == Hands::Busy || own.awaits_a_game() {
            return (WorldEnd::Armed, false);
        }
        match self {
            WorldEnd::Gone(since) if now.saturating_duration_since(since) >= SURELY_GONE => (WorldEnd::Unarmed, true),
            WorldEnd::Gone(_) => (self, false),
            _ => (WorldEnd::Gone(now), false),
        }
    }
}
