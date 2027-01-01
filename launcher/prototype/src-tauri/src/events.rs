// Event format of plan 6.3: one JSON object per line after the `@@L2EV ` prefix, ASCII only.
// Mirrors src/events.ts.

use serde::{Deserialize, Serialize};
use serde_json::{Map, Value};

pub const EVENT_FORMAT_VERSION: u32 = 1;
pub const EVENT_LINE_PREFIX: &str = "@@L2EV ";

/// Stable error codes of plan 6.3.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum ErrorCode {
    NoGit,
    BadPath,
    DbNotFound,
    RootLoginFailed,
    ServerRunning,
    HookAnchor,
    BuildFailed,
    DownloadFailed,
    NoSource,
    ChecksumMismatch,
    NeedAdmin,
    PortBusy,
    NoDiskSpace,
    GameRunning,
    Cancelled,
}

/// Final state carried by the `result` event.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum ResultState {
    Done,
    Failed,
    Cancelled,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum LogLevel {
    Debug,
    Info,
    Warn,
    Error,
}

/// Type-specific part of an event; `type` is the tag (plan 6.3).
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "lowercase")]
pub enum EventBody {
    Phase {
        phase: u32,
        phases: u32,
    },
    /// Determinate progress; its absence means indeterminate progress (`progressNullable`).
    Progress {
        done: u64,
        total: u64,
        unit: String,
    },
    Log {
        level: LogLevel,
    },
    /// The user has to act.
    Need,
    /// Exactly one per run.
    Result {
        state: ResultState,
        #[serde(rename = "errorCode", default, skip_serializing_if = "Option::is_none")]
        error_code: Option<ErrorCode>,
    },
}

/// One event line after the `@@L2EV ` prefix (plan 6.3).
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LauncherEvent {
    pub v: u32,
    pub ts: String,
    pub operation_id: String,
    pub component_id: String,
    #[serde(flatten)]
    pub body: EventBody,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub message_key: Option<String>,
    #[serde(default, skip_serializing_if = "Map::is_empty")]
    pub args: Map<String, Value>,
}

impl LauncherEvent {
    /// An event made by the launcher itself (journal of the prototype).
    pub fn new(operation_id: &str, component_id: &str, body: EventBody, key: &str, args: Map<String, Value>) -> Self {
        Self {
            v: EVENT_FORMAT_VERSION,
            ts: crate::win::iso_now(),
            operation_id: operation_id.to_string(),
            component_id: component_id.to_string(),
            body,
            message_key: Some(key.to_string()),
            args,
        }
    }
}

/// Reads one output line of a step: `None` for ordinary text, `Some(Err)` for a broken event line.
pub fn parse_line(line: &str) -> Option<Result<LauncherEvent, String>> {
    let json = line.trim_end_matches(['\r', '\n']).strip_prefix(EVENT_LINE_PREFIX)?;
    if !json.is_ascii() {
        return Some(Err("event line is not ASCII".to_string()));
    }
    Some(
        serde_json::from_str::<LauncherEvent>(json)
            .map_err(|e| format!("event line does not parse: {e}"))
            .and_then(|event| {
                if event.v == EVENT_FORMAT_VERSION {
                    Ok(event)
                } else {
                    Err(format!("unknown event format version {}", event.v))
                }
            }),
    )
}

/// Builds a JSON object for `args` from pairs.
pub fn args<const N: usize>(pairs: [(&str, Value); N]) -> Map<String, Value> {
    pairs.into_iter().map(|(k, v)| (k.to_string(), v)).collect()
}
