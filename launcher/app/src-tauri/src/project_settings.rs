// The commands of the page about the settings of the bots and the actions of the world: they ask the web server of the game server, and no
// full check is needed for them.

use std::path::PathBuf;
use std::sync::TryLockError;

use crate::author_settings::{self, AuthorSettings, Outcome, Rejected, ScreenState, SettingAnswer, World};
use crate::local_http::Request;
use crate::pages::{self, Pages};
use crate::project::{lock, Inspector};
use crate::root::ProjectRoot;
use crate::running::{self, Activity};
use crate::wake::Wake;
use crate::world_action::{self, ActionAnswer, WorldAction};

impl Inspector {
    /// The settings of the bots now: a fresh look at the servers and at the pages, no full check.
    pub fn author_settings(&self) -> AuthorSettings {
        let mut memo = lock(&self.api);
        let Some((root, pages, pid)) = self.api_world() else {
            return AuthorSettings::plain(ScreenState::NoRoot);
        };
        let world = World { root: &root, pages: &pages, pid };
        author_settings::look(&world, &|request| self.outside.module_api(request), &mut memo)
    }

    /// Writes one key on a live world of this folder; the answer has the fresh list. Err - nothing was sent: the key is not one
    /// of the list, or the value is not one line.
    pub fn set_author_setting(&self, key: &str, value: &str) -> Result<SettingAnswer, String> {
        let mut memo = lock(&self.api);
        let Some((root, pages, pid)) = self.api_world() else {
            return Ok(SettingAnswer { outcome: Outcome::Closed, settings: AuthorSettings::plain(ScreenState::NoRoot) });
        };
        let world = World { root: &root, pages: &pages, pid };
        // The code of the reason: the page has its words.
        author_settings::write(&world, key, value, &|request| self.outside.module_api(request), &mut memo)
            .map_err(|rejected| rejected.code().to_string())
    }

    /// One action of the world, only on the server of this folder. Err - nothing was sent: the action is not one of the list, or
    /// another one is under way (it is not waited for).
    pub fn world_action(&self, action: serde_json::Value) -> Result<ActionAnswer, String> {
        let code = |rejected: Rejected| rejected.code().to_string();
        let action = WorldAction::of(action).map_err(code)?;
        if action.is_of_the_sleep() {
            return Err(code(Rejected::NotAnAction));
        }
        let _alone = match self.action.try_lock() {
            Ok(alone) => alone,
            Err(TryLockError::Poisoned(left)) => left.into_inner(),
            Err(TryLockError::WouldBlock) => return Err(code(Rejected::Busy)),
        };
        let ask = |request: &Request| self.outside.module_api(request);
        // The lock of the settings only for the look at the server: they are read and written while the action goes on.
        let port = {
            let mut memo = lock(&self.api);
            let Some((root, pages, pid)) = self.api_world() else {
                return Ok(ActionAnswer::plain(Outcome::Closed));
            };
            author_settings::live_port(&World { root: &root, pages: &pages, pid }, &ask, &mut memo)
        };
        Ok(match port {
            Ok(port) => world_action::run(&action, port, &ask),
            Err(closed) => ActionAnswer::plain(closed.outcome),
        })
    }

    /// The folder, the pages as a check judges them, and the game server on its port.
    fn api_world(&self) -> Option<(PathBuf, Pages, Option<u32>)> {
        let ProjectRoot::Found { path } = self.root() else {
            return None;
        };
        let (seen, wake) = self.look_at_servers();
        let game = running::game(&seen);
        // As in a check: a server that stops is not one that starts.
        let activity = match (game.activity, wake) {
            (Activity::Starting, Wake::Stopping(_)) => Activity::Stopping,
            (activity, _) => activity,
        };
        let listener = |port| seen.listener(port, &game.pids);
        let pages = pages::judge(pages::read_port(&path), activity, wake.under_way(), listener);
        let pid = game.pids.first().copied();
        Some((path, pages, pid))
    }
}
