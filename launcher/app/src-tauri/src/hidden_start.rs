// The start of the world without windows. The start file of the folder opens a window for every part of the world, so here the launcher
// goes through the same steps itself, each part as a hidden process of its own that does not depend on the launcher. The start file
// stays what the player starts by hand and what "show the windows" starts; its text is written by step 02 of the setup, and
// hidden_start_tests.rs reads that text and the one of llm\start_llm.bat: a change there has to come here too.

use std::io;
use std::path::Path;
use std::sync::{Arc, Condvar, Mutex, MutexGuard, PoisonError};
use std::time::{Duration, Instant};

use serde::Serialize;

use crate::hidden_step::End;
use crate::llm_switch::OFF_FILE;
use crate::local_db;
use crate::outside::Outside;
use crate::running::{Observed, CHAT_MODEL_PORT, MEMORY_MODEL_PORT};
use crate::wake::Wake;

pub const LOGIN_FILE: &str = r"run\login.bat";
pub const GAME_FILE: &str = r"run\game.bat";
pub const CHAT_FILE: &str = r"llm\run_4b.bat";
pub const MEMORY_FILE: &str = r"llm\run_8b.bat";
/// As start_llm.bat looks for them.
pub const ENGINE: &str = r"llm\bin\llama-server.exe";
pub const CHAT_MODEL: &str = r"llm\models\Qwen3-4B-Q4_K_M.gguf";
pub const MEMORY_MODEL: &str = r"llm\models\Qwen3-8B-Q4_K_M.gguf";
pub const MEMORY_SWITCH: &str = r"llm\use_8b.txt";
/// The login server gets this long before the game server looks for it.
pub const BETWEEN_SERVERS: Duration = Duration::from_secs(5);

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum TroubleKind {
    /// The database of the folder did not start: its log says why.
    Database,
    /// Windows did not start the file of a server.
    File,
}

/// What stopped the start of the world.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct StartTrouble {
    pub kind: TroubleKind,
    /// From the project folder; None - it was not a file.
    pub file: Option<String>,
}

#[derive(Default)]
struct Memory {
    goes: bool,
    trouble: Option<StartTrouble>,
}

/// Its lock is held for a moment only. Who needs the one of `wake` too takes that one first.
#[derive(Default)]
pub struct HiddenStart {
    memory: Mutex<Memory>,
    ended: Condvar,
}

fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}

impl HiddenStart {
    /// The parts of the world are being started right now.
    pub fn goes(&self) -> bool {
        lock(&self.memory).goes
    }

    pub fn trouble(&self) -> Option<StartTrouble> {
        lock(&self.memory).trouble.clone()
    }

    pub fn forget_trouble(&self) {
        lock(&self.memory).trouble = None;
    }

    /// Goes on by itself: the database takes seconds, and the servers have a pause between them. `wake` - the memory of the world: a
    /// trouble is told to it at once, nobody waits a minute for a game server that will not come.
    pub fn begin(self: &Arc<Self>, root: &Path, outside: Arc<dyn Outside>, wake: Arc<Mutex<Wake>>) -> io::Result<()> {
        lock(&self.memory).goes = true;
        let (start, root) = (self.clone(), root.to_path_buf());
        let work = move || {
            // Told also when the work ends by a panic: the launcher waits for it before it closes.
            let mut end = Ending { start, wake, trouble: None };
            end.trouble = wake_parts(&root, &*outside).err();
        };
        let begun = std::thread::Builder::new().name("hidden start".to_string()).spawn(work);
        if begun.is_err() {
            lock(&self.memory).goes = false;
        }
        begun.map(|_| ())
    }

    /// For a launcher that closes: a half started world is worse than a late end of the launcher. Whether the start has ended in time.
    pub fn wait(&self, limit: Duration) -> bool {
        let memory = lock(&self.memory);
        let waited = self.ended.wait_timeout_while(memory, limit, |memory| memory.goes);
        !waited.unwrap_or_else(PoisonError::into_inner).1.timed_out()
    }
}

/// Tells how the start has ended when it is dropped.
struct Ending {
    start: Arc<HiddenStart>,
    wake: Arc<Mutex<Wake>>,
    trouble: Option<StartTrouble>,
}

impl Drop for Ending {
    fn drop(&mut self) {
        let mut wake = lock(&self.wake);
        if self.trouble.is_some() {
            *wake = Wake::Failed;
        } else if matches!(*wake, Wake::Asked(_)) {
            // The minute for the game server counts from its own start.
            *wake = Wake::Asked(Instant::now());
        }
        *lock(&self.start.memory) = Memory { goes: false, trouble: self.trouble.take() };
        self.start.ended.notify_all();
    }
}

/// The start files of the models start_llm.bat would start now.
fn models(root: &Path, seen: &Observed) -> Vec<&'static str> {
    let there = |file: &str| root.join(file).is_file();
    let taken = |port: u16| seen.listeners().any(|(listened, _)| listened == port);
    // With somebody on the port of the first model the start file of the world does not even open start_llm.bat.
    if taken(CHAT_MODEL_PORT) || there(OFF_FILE) || !there(ENGINE) {
        return Vec::new();
    }
    let chat = there(CHAT_MODEL).then_some(CHAT_FILE);
    let memory = there(MEMORY_SWITCH) && there(MEMORY_MODEL) && !taken(MEMORY_MODEL_PORT);
    chat.into_iter().chain(memory.then_some(MEMORY_FILE)).collect()
}

/// In the order of the start file.
fn wake_parts(root: &Path, outside: &dyn Outside) -> Result<(), StartTrouble> {
    if local_db::mark(root).is_some() && !matches!(outside.run_step(root, &local_db::start_step()), Ok(End::Code(0))) {
        return Err(StartTrouble { kind: TroubleKind::Database, file: None });
    }
    let start = |file: &str| {
        let started = outside.start_hidden(root, file);
        started.map_err(|_| StartTrouble { kind: TroubleKind::File, file: Some(file.to_string()) })
    };
    for file in models(root, &outside.observe()) {
        // As in the start file, a model that does not start stops no server: the bots answer with ready phrases then.
        let _ = outside.start_hidden(root, file);
    }
    start(LOGIN_FILE)?;
    outside.pause(BETWEEN_SERVERS);
    start(GAME_FILE)
}
