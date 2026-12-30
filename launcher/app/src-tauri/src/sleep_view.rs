// What the page is told about putting the world to sleep and restarting it: the memory (sleep.rs) and the last look at the pages of the
// server as one plain picture. The page decides nothing: which button is there is said here.

use std::time::Instant;

use serde::Serialize;

use crate::sleep::{plan, Outcome, Plan, Sleep, Stage, Why};
use crate::world_part::{By, Kind, Phase, WorldPart};

/// A cancel with fewer seconds left is refused (AiConsoleWorld.LEFT_MIN).
const CANCEL_FROM: u32 = 2;

/// What the look at the pages of the game server came to.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Reach {
    /// No game server listens on the port of the pages.
    Nobody,
    /// A version of the project without the three paths.
    NotServed,
    NoAnswer,
    /// The words of the server why the paths cannot act.
    Blind(Option<String>),
    /// The world of another folder.
    Foreign(String),
    Open(WorldPart),
}

impl Reach {
    pub fn part(&self) -> Option<&WorldPart> {
        match self {
            Reach::Open(part) => Some(part),
            _ => None,
        }
    }
}

/// Why nothing was begun or cancelled.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "kind", rename_all = "camelCase")]
pub enum Refusal {
    /// The words of the server.
    Server {
        text: String,
    },
    NoAnswer,
    /// The buttons are closed now.
    Closed,
    /// Something else goes on with the world already.
    Underway,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum ViewStage {
    /// Nothing goes on.
    Idle,
    Countdown,
    Cancelling,
    Saving,
    Broken,
    /// The new server of a restart loads.
    Loading,
    /// The game server is being ended by force.
    Forcing,
    /// The game server has gone, the rest is being ended.
    Rest,
}

/// Why there are no buttons though a game server answers.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "kind", rename_all = "camelCase")]
pub enum Closed {
    NotServed,
    NoAnswer,
    Blind { why: Option<String> },
    Foreign { home: String },
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum RestartClosed {
    /// run\game.bat does not start the server again.
    NoLoop,
    /// The login server of this folder does not run: nobody could enter after a restart.
    NoLogin,
    /// Step 38 asks the database of the folder, and a world would not get it. Seconds.
    Rights,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Question {
    pub why: Why,
    /// The game server was told to end by force and is still there: nothing else was ended.
    pub force_failed: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SleepView {
    pub stage: ViewStage,
    /// Of what goes on; None - nothing does, or it is not known.
    pub kind: Option<Kind>,
    pub by: Option<By>,
    /// Seconds of the countdown.
    pub left: Option<u32>,
    /// The launcher follows it to the end. False - it is only shown: nothing will be ended after it.
    pub busy: bool,
    /// The window closes itself when the world sleeps.
    pub closing: bool,
    pub can_sleep: bool,
    pub can_restart: bool,
    pub can_cancel: bool,
    pub closed: Option<Closed>,
    pub restart_closed: Option<RestartClosed>,
    pub question: Option<Question>,
    /// How the last one ended.
    pub outcome: Option<Outcome>,
    pub refusal: Option<Refusal>,
    /// The game server has gone without an order of the launcher, which only closes the rest: said of that closing and of its outcome.
    pub noticed: bool,
}

/// What the servers do because of it, for the verdict of the Home page.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Power {
    Stopping,
    Restarting,
}

fn power_of(kind: Kind) -> Power {
    match kind {
        Kind::Stop => Power::Stopping,
        Kind::Restart => Power::Restarting,
    }
}

/// A countdown that is not followed closes nothing: the world works until it ends.
pub fn power(sleep: &Sleep, reach: &Reach) -> Option<Power> {
    match sleep {
        Sleep::Falling(falling) if falling.forcing.is_some() => Some(Power::Stopping),
        Sleep::Falling(falling) => Some(power_of(falling.goal)),
        Sleep::Rest { .. } => Some(Power::Stopping),
        Sleep::Idle | Sleep::Done(..) => {
            let part = reach.part().filter(|part| matches!(part.phase, Phase::Saving | Phase::Broken))?;
            Some(power_of(part.kind.unwrap_or(Kind::Stop)))
        }
    }
}

/// (the stage, the kind, who, the seconds)
type Course = (ViewStage, Option<Kind>, Option<By>, Option<u32>);

fn course(sleep: &Sleep, reach: &Reach, now: Instant) -> Course {
    match sleep {
        Sleep::Falling(falling) => {
            let by = match falling.stage {
                Stage::Countdown { by } => by,
                _ => None,
            };
            let stage = match falling.stage {
                _ if falling.forcing.is_some() => ViewStage::Forcing,
                Stage::Countdown { .. } => ViewStage::Countdown,
                Stage::Cancelling => ViewStage::Cancelling,
                Stage::Saving => ViewStage::Saving,
                Stage::Broken => ViewStage::Broken,
                Stage::Loading => ViewStage::Loading,
            };
            (stage, Some(falling.goal), by, falling.left(now))
        }
        Sleep::Rest { .. } => (ViewStage::Rest, Some(Kind::Stop), None, None),
        Sleep::Idle | Sleep::Done(..) => match reach.part() {
            None => (ViewStage::Idle, None, None, None),
            Some(part) => match part.phase {
                Phase::Up => (ViewStage::Idle, None, None, None),
                Phase::Countdown => (ViewStage::Countdown, part.kind, part.by, Some(part.left)),
                Phase::Cancelling => (ViewStage::Cancelling, None, part.by, None),
                Phase::Saving => (ViewStage::Saving, part.kind, part.by, None),
                Phase::Broken => (ViewStage::Broken, None, None, None),
            },
        },
    }
}

/// `restart_closed` - of this folder; it is told only where a restart is spoken of at all.
pub fn view(
    sleep: &Sleep,
    closing: bool,
    refusal: Option<Refusal>,
    reach: &Reach,
    restart_closed: Option<RestartClosed>,
    now: Instant,
) -> SleepView {
    let busy = sleep.busy();
    let (stage, kind, by, left) = course(sleep, reach, now);
    let free = reach.part().filter(|_| !busy);
    let restart = free.is_some_and(|part| plan(Kind::Restart, part) == Plan::Send);
    let cancel = |part: &WorldPart| {
        part.phase == Phase::Countdown && part.by == Some(By::Console) && part.left >= CANCEL_FROM
    };
    let question = match sleep {
        Sleep::Falling(falling) if falling.forcing.is_none() => {
            falling.asks.map(|why| Question { why, force_failed: falling.force_failed })
        }
        _ => None,
    };
    SleepView {
        stage,
        kind,
        by,
        left,
        busy,
        closing,
        can_sleep: free.is_some_and(|part| plan(Kind::Stop, part) != Plan::Refuse),
        can_restart: restart && restart_closed.is_none(),
        can_cancel: reach.part().is_some_and(cancel) && !matches!(sleep, Sleep::Rest { .. }),
        closed: match reach {
            _ if busy => None,
            Reach::Nobody | Reach::Open(_) => None,
            Reach::NotServed => Some(Closed::NotServed),
            Reach::NoAnswer => Some(Closed::NoAnswer),
            Reach::Blind(why) => Some(Closed::Blind { why: why.clone() }),
            Reach::Foreign(home) => Some(Closed::Foreign { home: home.clone() }),
        },
        restart_closed: restart_closed.filter(|_| restart),
        question,
        outcome: match sleep {
            Sleep::Done(outcome, _) => Some(outcome.clone()),
            _ => None,
        },
        refusal,
        // Known only to the one who has begun the closing (sleeper.rs).
        noticed: false,
    }
}
