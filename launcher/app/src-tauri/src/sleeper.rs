// Puts the world to sleep and restarts it: looks at the game server and at its pages, makes a step of the memory (sleep.rs) and does
// what the step says. One at a time: a look with its deeds holds `drive`, a second press waits for it and then finds the first one at
// work. Three requests are sent from here and from nowhere else (Inspector::world_action refuses them): only here the answer of the
// server is checked to be of this folder. The only processes ever ended are the ones folder_processes.rs knows surely for those of this
// folder, by one list of a look: the game server - when the player answers so to the question, and the rest - when no game server of
// the folder is there any more.

use std::io::{Read, Seek, SeekFrom};
use std::path::Path;
use std::sync::{Mutex, MutexGuard, PoisonError, TryLockError};
use std::time::{Duration, Instant};

use crate::folder_processes::{self, Own, Process};
use crate::local_http::{HttpError, Request};
use crate::module_api::{self, NOT_SERVED, OK};
use crate::outside::Outside;
use crate::pages::{self, MapPort};
use crate::running::{self, Activity, Observed};
use crate::sleep::{plan, Act, Falling, Look, Outcome, Plan, Saved, Sleep, REST_LIMIT};
use crate::sleep_view::{self, Power, Reach, Refusal, RestartClosed, SleepView};
use crate::text::open_shared;
use crate::world_action::WorldAction;
use crate::world_part::{self, Kind, Phase, Said, WorldPart};

/// The log of the last run of the server.
const LOG: &str = r"server\game\log\java0.log";
/// Its last words after a good shutdown (the core: Shutdown.java).
const SHUT_DOWN: &str = "The server has been successfully shut down in";
/// Bytes of the end of the log: the words are in its last line.
const LOG_END: u64 = 16 * 1024;
/// The part comes with every check: a page that is silent must not hold it long.
const LOOK_LIMIT: Duration = Duration::from_secs(2);
/// How long the words about something that has ended stay on the page.
const WORDS_STAY: Duration = Duration::from_secs(60);

#[derive(Default)]
struct Memory {
    sleep: Sleep,
    /// The window closes when the world sleeps.
    close: bool,
    refusal: Option<(Refusal, Instant)>,
    looked: Option<Instant>,
    /// This closing was begun by the end of the game server, not by an order of the launcher.
    noticed: bool,
}

#[derive(Default)]
pub struct Sleeper {
    /// Held for a moment only: the window asks too.
    memory: Mutex<Memory>,
    /// Held for a whole look with its deeds.
    drive: Mutex<()>,
    #[cfg(test)]
    later: Mutex<Duration>,
}

/// This folder and everything outside of it.
#[derive(Clone, Copy)]
pub struct Place<'a> {
    pub root: &'a Path,
    pub outside: &'a dyn Outside,
}

/// The pages of the game server right now.
struct Page {
    pid: Option<u32>,
    port: u16,
    reach: Reach,
}

/// The words about a world that sleeps: they stay until a game server is there again.
fn tells_of_sleep(sleep: &Sleep) -> bool {
    matches!(sleep, Sleep::Done(Outcome::Asleep { .. } | Outcome::RestartFailed, _))
}

/// Whether the processes of the folder say anything to this look: not while nothing goes on and nobody answers. The words about a sleep
/// need them only when some game server is there.
fn needs_the_list(sleep: &Sleep, seen: &Observed, page: &Page) -> bool {
    let some_game = || matches!(running::game(seen).activity, Activity::Running | Activity::Starting);
    sleep.busy() || page.reach.part().is_some() || (tells_of_sleep(sleep) && some_game())
}

fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}

/// The world of an answer with HTTP 200, if it is of this folder.
fn reach_of(body: &[u8], root: &Path) -> Reach {
    match world_part::said(body) {
        Said::NotServed => Reach::NotServed,
        Said::NotUnderstood => Reach::NoAnswer,
        Said::Blind { home, .. } | Said::World(WorldPart { home, .. }) if !world_part::same_home(&home, root) => Reach::Foreign(home),
        Said::Blind { why, .. } => Reach::Blind(why),
        Said::World(part) => Reach::Open(part),
    }
}

/// The log ends with the words of a good shutdown.
fn shut_down(root: &Path) -> bool {
    let end = || {
        let mut file = open_shared(&root.join(LOG))?;
        let length = file.seek(SeekFrom::End(0))?;
        file.seek(SeekFrom::Start(length.saturating_sub(LOG_END)))?;
        let mut bytes = Vec::new();
        file.read_to_end(&mut bytes).map(|_| bytes)
    };
    end().is_ok_and(|bytes| String::from_utf8_lossy(&bytes).contains(SHUT_DOWN))
}

impl Place<'_> {
    fn page(&self, seen: &Observed) -> Page {
        let nobody = |port| Page { pid: None, port, reach: Reach::Nobody };
        let MapPort::Port(port) = pages::read_port(self.root) else {
            return nobody(0);
        };
        // Another program may be on the port: nothing is asked of it.
        let on_port = seen.listeners().filter(|(listened, _)| *listened == port).map(|(_, pid)| pid);
        let Some(pid) = on_port.into_iter().find(|pid| running::game_lives(seen, *pid) == Some(true)) else {
            return nobody(port);
        };
        let reach = match self.outside.module_api(&Request { limit: LOOK_LIMIT, ..module_api::read_state(port) }) {
            Ok(answer) if answer.status == OK => reach_of(&answer.body, self.root),
            Ok(answer) if answer.status == NOT_SERVED => Reach::NotServed,
            _ => Reach::NoAnswer,
        };
        Page { pid: Some(pid), port, reach }
    }

    /// What of this folder runs; None - Windows gave no list.
    fn own(&self) -> Option<Own> {
        self.outside.folder_processes().ok().map(|list| folder_processes::sort(self.root, &list))
    }

    /// Whether it went is seen by the next look, not by the answer.
    fn end(&self, processes: &[Process]) {
        for process in processes {
            let _ = self.outside.end_process(process);
        }
    }

    /// None - a restart may be asked for. A login server that is not surely of this folder opens nothing, nor does a list Windows did not
    /// give.
    fn restart_closed(&self, own: Option<&Own>) -> Option<RestartClosed> {
        if !world_part::has_restart_loop(self.root) {
            Some(RestartClosed::NoLoop)
        } else if !own.is_some_and(|own| own.login_runs) {
            Some(RestartClosed::NoLogin)
        } else {
            None
        }
    }
}

impl Sleeper {
    fn now(&self) -> Instant {
        let now = Instant::now();
        #[cfg(test)]
        let now = now + *lock(&self.later);
        now
    }

    /// The launcher follows the world to its end. Quick: the window asks before it closes.
    pub fn busy(&self) -> bool {
        lock(&self.memory).sleep.busy()
    }

    /// Nobody has looked for that long, and there is something to look after.
    pub fn is_neglected(&self, by: Duration) -> bool {
        let memory = lock(&self.memory);
        memory.sleep.busy() && memory.looked.is_none_or(|looked| self.now().saturating_duration_since(looked) > by)
    }

    /// One look with its deeds. `seen` - a look at the servers made a moment ago; while something goes on a new one is made.
    pub fn look(&self, place: Place, seen: &Observed) -> (SleepView, Option<Power>) {
        let _drive = lock(&self.drive);
        if self.busy() {
            let seen = place.outside.observe();
            return self.step(place, &seen, &place.page(&seen));
        }
        self.step(place, seen, &place.page(seen))
    }

    fn step(&self, place: Place, seen: &Observed, page: &Page) -> (SleepView, Option<Power>) {
        let now = self.now();
        let sleep = lock(&self.memory).sleep.clone();
        let followed = match &sleep {
            Sleep::Falling(falling) => Some(falling.pid),
            _ => None,
        };
        // One list for the whole look: what it is decided by is what is ended.
        let own = needs_the_list(&sleep, seen, page).then(|| place.own()).flatten();
        let others = own.as_ref().is_some_and(|own| own.game.iter().any(|process| Some(process.pid) != followed));
        let look = Look {
            now,
            alive: followed.and_then(|pid| running::game_lives(seen, pid)),
            others,
            part: page.pid.zip(page.reach.part()),
            shut_down: &|| shut_down(place.root),
        };
        let (sleep, act) = sleep.step(&look);
        let sleep = self.act(place, own.as_ref(), sleep, act, now);
        // The words of the last sleep are of no use to a world that works again, the others grow old.
        let sleep = match sleep {
            sleep if tells_of_sleep(&sleep) => {
                if others || page.pid.is_some() {
                    Sleep::Idle
                } else {
                    sleep
                }
            }
            Sleep::Done(_, since) if now.saturating_duration_since(since) > WORDS_STAY => Sleep::Idle,
            _ => sleep,
        };
        self.keep(place, own.as_ref(), page, sleep, now)
    }

    /// Does what the step says. The rest is ended only by a list without a game server of this folder.
    fn act(&self, place: Place, own: Option<&Own>, sleep: Sleep, act: Act, now: Instant) -> Sleep {
        match act {
            Act::Nothing => sleep,
            Act::EndGame => {
                place.end(own.map(|own| &own.game[..]).unwrap_or_default());
                sleep
            }
            Act::CloseRest => {
                if own.is_some_and(|own| !own.game.is_empty()) {
                    return Sleep::Done(Outcome::WokeAgain, now);
                }
                // Nobody has asked for this end, and the world is coming back: it needs its neighbours. After an order to sleep the
                // consoles of the servers are there as a rule, and they are the first to be ended.
                if lock(&self.memory).noticed && own.is_some_and(Own::awaits_a_game) {
                    return Sleep::Idle;
                }
                let (sleep, to_end) = sleep.rest(own, now);
                place.end(&to_end);
                sleep
            }
        }
    }

    fn keep(&self, place: Place, own: Option<&Own>, page: &Page, sleep: Sleep, now: Instant) -> (SleepView, Option<Power>) {
        let mut memory = lock(&self.memory);
        memory.sleep = sleep;
        memory.looked = Some(now);
        memory.refusal = memory.refusal.take().filter(|(_, since)| now.saturating_duration_since(*since) <= WORDS_STAY);
        let refusal = memory.refusal.as_ref().map(|(refusal, _)| refusal.clone());
        let restart_closed = page.reach.part().and_then(|_| place.restart_closed(own));
        // Nothing goes on and nothing is told any more: whatever comes next has a beginning of its own.
        memory.noticed &= memory.sleep != Sleep::Idle;
        let view = sleep_view::view(&memory.sleep, memory.close, refusal, &page.reach, restart_closed, now);
        let view = SleepView { noticed: memory.noticed, ..view };
        (view, sleep_view::power(&memory.sleep, &page.reach))
    }

    /// The buttons "put to sleep" and "restart". `close` - the window closes when the world sleeps.
    pub fn begin(&self, place: Place, goal: Kind, close: bool) {
        let _drive = lock(&self.drive);
        if self.busy() {
            // Already on its way: the second press only may ask to close the window after it.
            let mut memory = lock(&self.memory);
            memory.close |= close && matches!(&memory.sleep, Sleep::Falling(falling) if falling.goal == goal);
            return;
        }
        let begun = self.try_begin(place, goal);
        let now = self.now();
        let mut memory = lock(&self.memory);
        memory.refusal = None;
        memory.noticed = false;
        memory.close = close && begun.is_ok();
        match begun {
            Ok(falling) => memory.sleep = Sleep::Falling(falling),
            Err(refusal) => {
                memory.sleep = Sleep::Idle;
                memory.refusal = Some((refusal, now));
            }
        }
    }

    fn try_begin(&self, place: Place, goal: Kind) -> Result<Falling, Refusal> {
        let seen = place.outside.observe();
        let page = place.page(&seen);
        let (part, pid) = match (&page.reach, page.pid) {
            (Reach::Open(part), Some(pid)) => (part, pid),
            (Reach::NoAnswer, _) => return Err(Refusal::NoAnswer),
            _ => return Err(Refusal::Closed),
        };
        if goal == Kind::Restart && place.restart_closed(place.own().as_ref()).is_some() {
            return Err(Refusal::Closed);
        }
        match plan(goal, part) {
            Plan::Join => return Ok(Falling::begin(goal, pid, Some(part), self.now())),
            Plan::Refuse => return Err(Refusal::Underway),
            Plan::Send => {}
        }
        let action = match goal {
            Kind::Stop => WorldAction::WorldStop,
            Kind::Restart => WorldAction::WorldRestart,
        };
        let answer = match place.outside.module_api(&action.request(page.port)) {
            Ok(answer) if answer.status == OK => answer,
            // Refused at the door.
            Ok(answer) if (400..500).contains(&answer.status) => return Err(Refusal::Closed),
            Err(HttpError::Refused | HttpError::NotConnected) => return Err(Refusal::NoAnswer),
            // It may have been heard: the next looks will tell.
            _ => return Ok(Falling::begin(goal, pid, None, self.now())),
        };
        match reach_of(&answer.body, place.root) {
            // A countdown of another one, too: "ok" is not what counts.
            Reach::Open(part) if plan(goal, &part) == Plan::Join => Ok(Falling::begin(goal, pid, Some(&part), self.now())),
            Reach::Open(_) => Err(match world_part::refusal(&answer.body) {
                Some(text) => Refusal::Server { text },
                None => Refusal::NoAnswer,
            }),
            _ => Ok(Falling::begin(goal, pid, None, self.now())),
        }
    }

    /// The button "cancel": only a countdown begun by the paths of the console, also by the launcher before it was opened again.
    pub fn cancel(&self, place: Place) {
        let _drive = lock(&self.drive);
        let seen = place.outside.observe();
        let mut page = place.page(&seen);
        let refused = match self.try_cancel(place, &mut page) {
            Ok(()) => None,
            Err(refusal) => Some((refusal, self.now())),
        };
        let idle = {
            let mut memory = lock(&self.memory);
            memory.refusal = refused;
            !memory.sleep.busy()
        };
        self.step(place, &seen, &page);
        let mut memory = lock(&self.memory);
        // A countdown nobody followed: its cancel is told as well.
        if idle && memory.refusal.is_none() {
            memory.sleep = Sleep::Done(Outcome::Cancelled, self.now());
            memory.noticed = false;
        }
        if !memory.sleep.busy() {
            memory.close = false;
        }
    }

    /// Leaves in `page` what the server said after it.
    fn try_cancel(&self, place: Place, page: &mut Page) -> Result<(), Refusal> {
        let part = match &page.reach {
            Reach::Open(part) => part,
            Reach::NoAnswer => return Err(Refusal::NoAnswer),
            _ => return Err(Refusal::Closed),
        };
        if part.phase != Phase::Countdown || part.by != Some(world_part::By::Console) {
            return Err(Refusal::Underway);
        }
        let answer = match place.outside.module_api(&WorldAction::WorldCancel.request(page.port)) {
            Ok(answer) if answer.status == OK => answer,
            _ => return Err(Refusal::NoAnswer),
        };
        let reach = reach_of(&answer.body, place.root);
        let cancelled = reach.part().is_some_and(|part| matches!(part.phase, Phase::Up | Phase::Cancelling));
        page.reach = reach;
        if cancelled {
            return Ok(());
        }
        Err(world_part::refusal(&answer.body).map_or(Refusal::NoAnswer, |text| Refusal::Server { text }))
    }

    /// The answer to the question "wait or end it by force".
    pub fn answer(&self, place: Place, force: bool) {
        let _drive = lock(&self.drive);
        let now = self.now();
        let sleep = lock(&self.memory).sleep.clone();
        let (sleep, act) = sleep.answered(force, now);
        let own = (act != Act::Nothing).then(|| place.own()).flatten();
        let sleep = self.act(place, own.as_ref(), sleep, act, now);
        lock(&self.memory).sleep = sleep;
    }

    /// The game server has ended without the launcher (world_end.rs): the rest is closed by the next looks, as after "put to sleep". The
    /// window stays open. False - something else goes on this very moment, nothing was begun.
    pub fn world_ended(&self, place: Place) -> bool {
        // A look that goes on would write over it, and its deeds may be about the same processes.
        let _drive = match self.drive.try_lock() {
            Ok(drive) => drive,
            Err(TryLockError::Poisoned(left)) => left.into_inner(),
            Err(TryLockError::WouldBlock) => return false,
        };
        if self.busy() {
            return false;
        }
        let saved = if shut_down(place.root) { Saved::Yes } else { Saved::Unknown };
        let sleep = Sleep::Rest { saved, until: self.now() + REST_LIMIT, list: None };
        *lock(&self.memory) = Memory { sleep, noticed: true, ..Memory::default() };
        true
    }

    /// The window stays open whatever the world comes to.
    pub fn keep_open(&self) {
        lock(&self.memory).close = false;
    }

    /// The world was started: what was said about its sleep is over.
    pub fn forget(&self) {
        let mut memory = lock(&self.memory);
        if !memory.sleep.busy() {
            *memory = Memory::default();
        }
    }

    /// Whether the window has to close now; true only once. A sleep the player has to hear something about leaves it open.
    pub fn takes_the_close(&self) -> bool {
        let mut memory = lock(&self.memory);
        if !memory.close || memory.sleep.busy() {
            return false;
        }
        memory.close = false;
        matches!(&memory.sleep, Sleep::Done(Outcome::Asleep { saved, left, unread }, _)
            if *saved != Saved::Unknown && left.is_empty() && unread.is_empty())
    }

    /// As if that much time had passed.
    #[cfg(test)]
    pub fn wait(&self, time: Duration) {
        *lock(&self.later) += time;
    }
}
