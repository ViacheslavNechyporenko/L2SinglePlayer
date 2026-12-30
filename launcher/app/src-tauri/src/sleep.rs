// What the launcher remembers of a world it puts to sleep or restarts (the owner's quiz of 26.12). As in wake.rs, a step is a plain
// function: the memory and a look at the world -> the memory and what is to be done; the looking and the doing are in sleeper.rs.
// The order is the point here. The game server writes the world and what the bots have learned while it ends, and it may need its
// neighbours for that - so nothing else of this folder is ended ("the rest": the login server, the models, the windows) while a
// process of its game server is there, also when that process is ended by force.
// The memory lives as long as the launcher and is written nowhere.

use std::time::{Duration, Instant};

use serde::Serialize;

use crate::folder_processes::{Own, Process};
use crate::wake::NO_PROCESS;
use crate::world_part::{By, Kind, Phase, WorldPart};

/// How long after the end of the countdown the server may take to end before the player is asked. While it ends, it writes the world and
/// what the bots have learned in this session; how long that takes was not measured, and a forced end loses it - so rather too long.
/// "Wait more" gives the same time once more.
pub const STOP_LIMIT: Duration = Duration::from_secs(300);
/// A restart takes more: after the end of the old server the new one loads.
pub const RESTART_MORE: Duration = Duration::from_secs(180);
/// How long a process told to end may still be there.
pub const FORCE_LIMIT: Duration = Duration::from_secs(10);
/// How long the rest may take to go. What is still there then is named to the player.
pub const REST_LIMIT: Duration = Duration::from_secs(15);
/// A longer time between two looks was not waited: the computer slept (the clock may go on in its sleep, the server does not). The looks
/// come every second, the slowest of them takes a few.
pub const AWAY: Duration = Duration::from_secs(10);

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Stage {
    Countdown { by: Option<By> },
    Cancelling,
    Saving,
    Broken,
    /// A restart: the old server has gone, the new one loads.
    Loading,
}

/// Why the player is asked "wait or end it by force".
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Why {
    /// The time is up, and the server is still there.
    Slow,
    /// A restart: the new server is there and does not answer.
    SlowStart,
    /// The server itself says that its saving broke off.
    Broken,
}

/// Whether the world was saved.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Saved {
    /// The log of the server says that it has shut down.
    Yes,
    /// The server has gone, and its log does not say so.
    Unknown,
    /// It was ended by force.
    Forced,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "kind", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum Outcome {
    Asleep {
        saved: Saved,
        /// Of this folder, and still there.
        left: Vec<String>,
        /// It could not be found out whether they are of this folder: not touched.
        unread: Vec<String>,
    },
    Restarted,
    Cancelled,
    /// The request may have been lost: the world works on, and no countdown was seen.
    NotStarted,
    /// Another one restarts the world instead of putting it to sleep.
    RestartGoes,
    /// Another one stops the world instead of restarting it.
    StopGoes,
    /// A game server of this folder works again: the rest was not ended.
    WokeAgain,
    /// The old server has gone, and no new one came.
    RestartFailed,
}

/// The game server that ends (and, for a restart, comes again).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Falling {
    pub goal: Kind,
    pub pid: u32,
    pub stage: Stage,
    /// The end of the countdown by our clock: the page may be silent in the middle of it.
    pub zero: Instant,
    /// After this the player is asked.
    pub until: Instant,
    /// The player waits on: a broken server is not asked about again before this.
    patient_until: Instant,
    /// The last step.
    looked: Instant,
    /// The server has confirmed the countdown.
    confirmed: bool,
    /// A restart: when the old server was first missing.
    gone: Option<Instant>,
    pub asks: Option<Why>,
    /// Being ended by force, since then.
    pub forcing: Option<Instant>,
    forced: bool,
    /// It was told to end by force and is still there: the rest was not touched.
    pub force_failed: bool,
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub enum Sleep {
    #[default]
    Idle,
    Falling(Falling),
    /// The game server has gone: the rest is being ended.
    Rest {
        saved: Saved,
        until: Instant,
        /// Fixed at the first look: a window opened later is not ours to close. None - not looked at yet.
        list: Option<Vec<Process>>,
    },
    Done(Outcome, Instant),
}

/// What the driver does after a step.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Act {
    Nothing,
    /// End the game server of this folder, and nothing else.
    EndGame,
    /// Look at the processes of this folder and give them to `rest`.
    CloseRest,
}

/// One look at the world.
pub struct Look<'a> {
    pub now: Instant,
    /// Whether the followed game server is still there; None - Windows did not say.
    pub alive: Option<bool>,
    /// Another game server of this folder is there.
    pub others: bool,
    /// What the pages say and the process that answered; only of the world of this folder. None - no answer.
    pub part: Option<(u32, &'a WorldPart)>,
    /// Whether the log of the server ends with the words of a good shutdown. Asked only when the server has gone.
    pub shut_down: &'a dyn Fn() -> bool,
}

/// What the press of a button comes to, by the part `world`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Plan {
    Send,
    /// It goes on already: only followed.
    Join,
    /// Something else goes on.
    Refuse,
}

pub fn plan(goal: Kind, part: &WorldPart) -> Plan {
    match (part.phase, goal) {
        // The server itself waits for the end of the cancelled countdown.
        (Phase::Up | Phase::Cancelling, _) => Plan::Send,
        (Phase::Broken, Kind::Stop) => Plan::Join,
        (Phase::Broken, Kind::Restart) => Plan::Refuse,
        (Phase::Countdown | Phase::Saving, _) if part.kind != Some(goal) => Plan::Refuse,
        (_, Kind::Stop) => Plan::Join,
        (_, Kind::Restart) if part.by == Some(By::Console) => Plan::Join,
        (_, Kind::Restart) => Plan::Refuse,
    }
}

fn limit(goal: Kind) -> Duration {
    match goal {
        Kind::Stop => STOP_LIMIT,
        Kind::Restart => STOP_LIMIT + RESTART_MORE,
    }
}

impl Falling {
    /// `part` - as the server answered; None - the request went and no answer came: whether it goes will be seen.
    pub fn begin(goal: Kind, pid: u32, part: Option<&WorldPart>, now: Instant) -> Self {
        let mut falling = Self {
            goal,
            pid,
            stage: Stage::Saving,
            zero: now,
            until: now + limit(goal),
            patient_until: now,
            looked: now,
            confirmed: false,
            gone: None,
            asks: None,
            forcing: None,
            forced: false,
            force_failed: false,
        };
        if let Some(part) = part {
            falling.told(part, now);
        }
        falling
    }

    /// What the page of the followed server says; Some - it is over.
    fn told(&mut self, part: &WorldPart, now: Instant) -> Option<Outcome> {
        match part.phase {
            Phase::Up => return Some(if self.confirmed { Outcome::Cancelled } else { Outcome::NotStarted }),
            Phase::Countdown | Phase::Saving if part.kind != Some(self.goal) => {
                return Some(match self.goal {
                    Kind::Stop => Outcome::RestartGoes,
                    Kind::Restart => Outcome::StopGoes,
                });
            }
            Phase::Countdown => {
                self.stage = Stage::Countdown { by: part.by };
                self.zero = now + Duration::from_secs(part.left.into());
                self.until = self.zero + limit(self.goal);
                self.asks = None;
            }
            Phase::Cancelling => self.stage = Stage::Cancelling,
            Phase::Saving => self.stage = Stage::Saving,
            Phase::Broken => {
                self.stage = Stage::Broken;
                if now >= self.patient_until {
                    self.asks = Some(Why::Broken);
                }
            }
        }
        self.confirmed = true;
        None
    }

    /// Seconds to the end of the countdown.
    pub fn left(&self, now: Instant) -> Option<u32> {
        let left = self.zero.saturating_duration_since(now);
        matches!(self.stage, Stage::Countdown { .. }).then(|| left.as_secs_f64().ceil() as u32)
    }

    /// The page says nothing: a countdown goes on by our clock.
    fn silent(&mut self, now: Instant) {
        if matches!(self.stage, Stage::Countdown { .. }) && now >= self.zero {
            self.stage = Stage::Saving;
        }
    }

    /// The time nobody looked does not count. The end of the countdown stays: its seconds come from the page.
    fn looks(&mut self, now: Instant) {
        let gap = now.saturating_duration_since(self.looked);
        self.looked = now;
        if gap > AWAY {
            self.until += gap;
            self.patient_until += gap;
            self.gone = self.gone.map(|gone| gone + gap);
        }
    }

    fn step(mut self, look: &Look) -> (Sleep, Act) {
        let now = look.now;
        self.looks(now);
        let part = look.part.filter(|(pid, _)| *pid == self.pid).map(|(_, part)| part);
        match look.alive {
            None => return (Sleep::Falling(self), Act::Nothing),
            Some(false) => return self.after_the_end(look),
            Some(true) => {}
        }
        if let Some(since) = self.forcing {
            return self.force_goes(since, now);
        }
        match part {
            Some(part) => {
                if let Some(outcome) = self.told(part, now) {
                    return (Sleep::Done(outcome, now), Act::Nothing);
                }
            }
            None => self.silent(now),
        }
        if now >= self.until {
            self.asks.get_or_insert(Why::Slow);
        }
        (Sleep::Falling(self), Act::Nothing)
    }

    /// Told to end by force and still there: told again, until it is the player's turn once more.
    fn force_goes(mut self, since: Instant, now: Instant) -> (Sleep, Act) {
        if now.saturating_duration_since(since) < FORCE_LIMIT {
            return (Sleep::Falling(self), Act::EndGame);
        }
        self.forcing = None;
        self.force_failed = true;
        (Sleep::Falling(self), Act::Nothing)
    }

    /// The followed server has gone.
    fn after_the_end(mut self, look: &Look) -> (Sleep, Act) {
        let now = look.now;
        if let Some(since) = self.forcing {
            // Every game server of this folder has to go before the rest does.
            return if look.others { self.force_goes(since, now) } else { self.rest(look) };
        }
        if self.goal == Kind::Stop {
            if look.others {
                return (Sleep::Done(Outcome::WokeAgain, now), Act::Nothing);
            }
            return self.rest(look);
        }
        if look.part.is_some_and(|(pid, _)| pid != self.pid) {
            return (Sleep::Done(Outcome::Restarted, now), Act::Nothing);
        }
        let gone = *self.gone.get_or_insert(now);
        self.stage = Stage::Loading;
        if look.others {
            if now >= self.until {
                self.asks.get_or_insert(Why::SlowStart);
            }
        } else {
            self.asks = None;
            if now.saturating_duration_since(gone) > NO_PROCESS {
                return (Sleep::Done(Outcome::RestartFailed, now), Act::Nothing);
            }
        }
        (Sleep::Falling(self), Act::Nothing)
    }

    fn rest(self, look: &Look) -> (Sleep, Act) {
        let saved = match (look.shut_down)() {
            // The new server of a restart has not shut down: the words are of the old one.
            true if self.gone.is_none() => Saved::Yes,
            _ if self.forced => Saved::Forced,
            _ => Saved::Unknown,
        };
        (Sleep::Rest { saved, until: look.now + REST_LIMIT, list: None }, Act::CloseRest)
    }
}

impl Sleep {
    /// A press must not begin anything else now.
    pub fn busy(&self) -> bool {
        matches!(self, Sleep::Falling(_) | Sleep::Rest { .. })
    }

    pub fn step(self, look: &Look) -> (Sleep, Act) {
        match self {
            Sleep::Falling(falling) => falling.step(look),
            // Started by hand meanwhile: it needs its neighbours.
            Sleep::Rest { .. } if look.others || look.alive == Some(true) => {
                (Sleep::Done(Outcome::WokeAgain, look.now), Act::Nothing)
            }
            Sleep::Rest { .. } => (self, Act::CloseRest),
            Sleep::Idle | Sleep::Done(..) => (self, Act::Nothing),
        }
    }

    /// The answer to the question. Nothing changes when nothing is asked any more: the server may have gone meanwhile.
    pub fn answered(self, force: bool, now: Instant) -> (Sleep, Act) {
        match self {
            Sleep::Falling(mut falling) if falling.asks.is_some() && falling.forcing.is_none() => {
                falling.looks(now);
                falling.force_failed = false;
                if force {
                    falling.forcing = Some(now);
                    falling.forced = true;
                    return (Sleep::Falling(falling), Act::EndGame);
                }
                falling.asks = None;
                falling.until = now + STOP_LIMIT;
                falling.patient_until = falling.until;
                (Sleep::Falling(falling), Act::Nothing)
            }
            other => (other, Act::Nothing),
        }
    }

    /// The rest of the world after a look at the processes of this folder: the memory and what is to be ended now. None - Windows gave
    /// no list.
    pub fn rest(self, found: Option<&Own>, now: Instant) -> (Sleep, Vec<Process>) {
        let Sleep::Rest { saved, until, list } = self else {
            return (self, Vec::new());
        };
        let titles = |list: &[Process]| list.iter().map(Process::title).collect::<Vec<_>>();
        let Some(own) = found else {
            if now < until {
                return (Sleep::Rest { saved, until, list }, Vec::new());
            }
            // Not known what is left: named by what it would be.
            let left = list.as_deref().map(titles).unwrap_or_default();
            let unread = ["cmd.exe", "java.exe", "llama-server.exe"].map(str::to_string).to_vec();
            return (Sleep::Done(Outcome::Asleep { saved, left, unread }, now), Vec::new());
        };
        let list = list.unwrap_or_else(|| own.rest.clone());
        // By the whole list: with its window ended a login server is not known for ours any more, and it was.
        let there: Vec<Process> = list.iter().filter(|process| own.all.contains(process)).cloned().collect();
        if there.is_empty() || now >= until {
            let unread: Vec<Process> = own.unread.iter().filter(|process| !list.contains(process)).cloned().collect();
            let outcome = Outcome::Asleep { saved, left: titles(&there), unread: titles(&unread) };
            return (Sleep::Done(outcome, now), Vec::new());
        }
        (Sleep::Rest { saved, until, list: Some(list) }, there)
    }
}
