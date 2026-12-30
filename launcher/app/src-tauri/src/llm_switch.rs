// The switch of the bot AI models: while llm\off.txt is there, llm\start_llm.bat starts none of them with the world (ADR-2009). The
// files of the models stay, and a model at work is not touched: the switch counts from the next start of the world. The file is written
// and removed only by step 34 of the setup (setup\34_llm_off.ps1).

use std::path::Path;
use std::time::Duration;

use serde::Serialize;

use crate::hidden_step::Step;
use crate::state::start_llm_knows;

const STEP: &str = r"setup\34_llm_off.ps1";
pub const LOG: &str = r"setup\logs\34_llm_off.log";
pub const OFF_FILE: &str = r"llm\off.txt";
/// A start_llm.bat without this word is older than the switch: it starts the models whatever lies beside it.
const OFF_WORD: &str = "off.txt";
/// The step writes or removes one small file: a minute is enough on any computer.
const STEP_LIMIT: Duration = Duration::from_secs(60);

/// Why it cannot be changed now.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Lock {
    /// This version of the project has no such switch.
    NoStep,
    /// The server is updated, or the models themselves are being set up.
    Updating,
    /// The models are being set up without this launcher (setup_plan::Closed).
    LlmElsewhere,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct LlmSwitch {
    /// The engine and the chat model are in place.
    pub installed: bool,
    pub on: bool,
    pub locked: Option<Lock>,
}

pub fn is_off(root: &Path) -> bool {
    root.join(OFF_FILE).is_file() && start_llm_knows(root, OFF_WORD)
}

/// `busy` - a step works in the folder: which lock it is.
pub fn look(root: &Path, installed: bool, busy: Option<Lock>) -> LlmSwitch {
    let locked = if !root.join(STEP).is_file() || !start_llm_knows(root, OFF_WORD) {
        Some(Lock::NoStep)
    } else {
        busy
    };
    LlmSwitch { installed, on: !is_off(root), locked }
}

/// One of the two: nothing else gets into the step.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Change {
    On,
    Off,
}

impl Change {
    pub fn of(on: bool) -> Self {
        if on {
            Self::On
        } else {
            Self::Off
        }
    }

    pub fn step(self) -> Step {
        let args = match self {
            Self::On => vec!["-Undo".to_string()],
            Self::Off => Vec::new(),
        };
        Step { file: STEP, args, limit: STEP_LIMIT }
    }

    /// The end of the log of a step that went well.
    pub fn finished(self) -> &'static str {
        match self {
            Self::On => "SETUP 34 UNDO FINISHED",
            Self::Off => "SETUP 34 FINISHED",
        }
    }
}
