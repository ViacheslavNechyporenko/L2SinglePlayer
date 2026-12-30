// What the launcher remembers of the world between two looks. The game server opens its port minutes after the start, and for the
// first seconds it has no process either: without this memory the button would be open again, and a second server on the same
// database spoils the world. And a server that has closed its port to save the world looks just like one that still loads.
// The memory lives as long as the launcher and is written nowhere.

use std::time::{Duration, Instant};

use crate::running::{Activity, Game};

/// The start file waits 5 seconds before the game server; a minute without its process means that it did not start.
pub const NO_PROCESS: Duration = Duration::from_secs(60);

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum Wake {
    /// Nothing to remember: the launcher has not started the world and has not seen it work.
    #[default]
    Idle,
    Asked(Instant),
    /// The process of the game server was seen, its port not yet.
    Loading,
    Failed,
    /// The game server with this pid serves.
    Works(u32),
    /// It has closed its port and still saves the world.
    Stopping(u32),
}

impl Wake {
    /// After a look at the game server.
    pub fn seen(self, game: &Game, now: Instant) -> Self {
        match (self, game.activity) {
            // No answer of Windows is no news.
            (_, Activity::Unknown) => self,
            (_, Activity::Running) => game.pids.first().map_or(Wake::Idle, |pid| Wake::Works(*pid)),
            (Wake::Works(pid) | Wake::Stopping(pid), Activity::Starting) if game.pids.contains(&pid) => Wake::Stopping(pid),
            // It has ended, or another one loads: the server starts itself anew. The launcher promised nothing.
            (Wake::Idle | Wake::Works(_) | Wake::Stopping(_), _) => Wake::Idle,
            (_, Activity::Starting) => Wake::Loading,
            (Wake::Asked(since), _) if now.saturating_duration_since(since) <= NO_PROCESS => self,
            (Wake::Asked(_) | Wake::Loading | Wake::Failed, _) => Wake::Failed,
        }
    }

    /// The launcher started the world, and it is on its way up.
    pub fn under_way(self) -> bool {
        matches!(self, Wake::Asked(_) | Wake::Loading)
    }
}
