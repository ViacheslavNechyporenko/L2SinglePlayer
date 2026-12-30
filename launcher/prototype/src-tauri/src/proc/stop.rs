// Correct stop (plan 4.4, 4.5, 5.3 E5): HTTP command to the server API (plan 3.4) over a bare TcpStream,
// waiting for the exit, timeout -> question "wait / force" with "wait" as the default; foreign processes are
// never touched.

use std::io::{self, Read, Write};
use std::net::{Ipv4Addr, SocketAddrV4, TcpStream};
use std::time::{Duration, Instant};

use serde::{Deserialize, Serialize};

use crate::registry::Ownership;

pub const API_PREFIX: &str = "/api/launcher/v1";

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct HttpReply {
    pub status: u16,
    pub body: String,
}

/// Request text as the launcher sends it: Host exactly `127.0.0.1:<port>`, no Origin, bearer token.
pub fn format_request(port: u16, method: &str, path: &str, token: Option<&str>, body: Option<&str>) -> String {
    let mut text = format!("{method} {path} HTTP/1.1\r\nHost: 127.0.0.1:{port}\r\nConnection: close\r\n");
    if let Some(token) = token {
        text.push_str(&format!("Authorization: Bearer {token}\r\n"));
    }
    match body {
        Some(body) => {
            text.push_str(&format!(
                "Content-Type: application/json\r\nContent-Length: {}\r\n\r\n{body}",
                body.len()
            ));
        }
        None => text.push_str("\r\n"),
    }
    text
}

fn header_end(bytes: &[u8]) -> Option<usize> {
    bytes.windows(4).position(|w| w == b"\r\n\r\n").map(|p| p + 4)
}

fn content_length(head: &str) -> Option<usize> {
    head.lines().find_map(|line| {
        let (name, value) = line.split_once(':')?;
        if name.trim().eq_ignore_ascii_case("content-length") {
            value.trim().parse().ok()
        } else {
            None
        }
    })
}

/// Parses a complete HTTP/1.1 response (status line, headers, body by Content-Length or to the end).
pub fn parse_reply(bytes: &[u8]) -> io::Result<HttpReply> {
    let bad = |what: &str| io::Error::new(io::ErrorKind::InvalidData, format!("bad HTTP reply: {what}"));
    let end = header_end(bytes).ok_or_else(|| bad("no end of headers"))?;
    let head = std::str::from_utf8(&bytes[..end]).map_err(|_| bad("headers are not text"))?;
    let status_line = head.lines().next().ok_or_else(|| bad("empty"))?;
    let mut parts = status_line.split_whitespace();
    let version = parts.next().unwrap_or("");
    if !version.starts_with("HTTP/1.") {
        return Err(bad("not HTTP/1.x"));
    }
    let status: u16 = parts.next().and_then(|s| s.parse().ok()).ok_or_else(|| bad("no status code"))?;
    let rest = &bytes[end..];
    let body = match content_length(head) {
        Some(len) if rest.len() >= len => &rest[..len],
        Some(_) => return Err(bad("body shorter than Content-Length")),
        None => rest,
    };
    Ok(HttpReply {
        status,
        body: String::from_utf8_lossy(body).into_owned(),
    })
}

/// One request to 127.0.0.1:<port>; connect refused means "not listening (yet)".
pub fn request(
    port: u16,
    method: &str,
    path: &str,
    token: Option<&str>,
    body: Option<&str>,
    timeout: Duration,
) -> io::Result<HttpReply> {
    let address = SocketAddrV4::new(Ipv4Addr::LOCALHOST, port);
    let mut stream = TcpStream::connect_timeout(&address.into(), timeout)?;
    stream.set_read_timeout(Some(timeout))?;
    stream.set_write_timeout(Some(timeout))?;
    stream.write_all(format_request(port, method, path, token, body).as_bytes())?;
    let mut bytes = Vec::new();
    let mut chunk = [0u8; 4096];
    loop {
        let n = stream.read(&mut chunk)?;
        if n == 0 {
            break;
        }
        bytes.extend_from_slice(&chunk[..n]);
        if let Some(end) = header_end(&bytes) {
            let head = String::from_utf8_lossy(&bytes[..end]).into_owned();
            if let Some(len) = content_length(&head) {
                if bytes.len() >= end + len {
                    break;
                }
            }
        }
        if bytes.len() > 1 << 20 {
            return Err(io::Error::new(io::ErrorKind::InvalidData, "HTTP reply larger than 1 MiB"));
        }
    }
    parse_reply(&bytes)
}

/// `GET /identity` fields the registry needs (plan 3.4).
#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Identity {
    pub api: u32,
    pub instance_id: String,
    pub pid: u32,
}

pub fn identity(port: u16, token: &str) -> io::Result<Identity> {
    let reply = request(port, "GET", &format!("{API_PREFIX}/identity"), Some(token), None, Duration::from_secs(2))?;
    if reply.status != 200 {
        return Err(io::Error::other(format!("identity: HTTP {}", reply.status)));
    }
    serde_json::from_str(&reply.body).map_err(|e| io::Error::new(io::ErrorKind::InvalidData, e))
}

/// How a process may be stopped (plan 4.3: never terminate a process that did not pass checks 1-4).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum StopMethod {
    /// Server: POST /shutdown, then wait for the exit.
    Api,
    /// Expendable (no state): TerminateProcess of its tree inside our Job.
    Terminate,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum Refusal {
    /// Not started by this launcher (or not provable): no stop button, an explanation instead.
    NotOurs,
    /// Already gone.
    Gone,
    /// The game client: the launcher only asks the user to quit (plan 4.4).
    UserProcess,
}

pub fn stop_method(component: &str, ownership: Ownership) -> Result<StopMethod, Refusal> {
    match ownership {
        Ownership::Owned => {}
        Ownership::Gone | Ownership::Stale => return Err(Refusal::Gone),
        Ownership::Unmanaged | Ownership::Foreign => return Err(Refusal::NotOurs),
    }
    match component {
        "game_server" => Ok(StopMethod::Api),
        "client" => Err(Refusal::UserProcess),
        _ => Ok(StopMethod::Terminate),
    }
}

/// What the server answered to POST /shutdown (plan 3.4).
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case", tag = "kind")]
pub enum ShutdownReply {
    /// 202: a new countdown.
    Accepted,
    /// 200: our countdown already runs with the same seconds.
    AlreadyStopping,
    /// 409: `shutdown_in_progress`, `too_late` or `by: other`.
    Conflict { code: String },
    Unauthorized,
    Other { status: u16 },
}

pub fn classify_shutdown(reply: &HttpReply) -> ShutdownReply {
    match reply.status {
        202 => ShutdownReply::Accepted,
        200 => ShutdownReply::AlreadyStopping,
        409 => {
            let code = serde_json::from_str::<serde_json::Value>(&reply.body)
                .ok()
                .and_then(|v| {
                    let by_other = v.get("by").and_then(|b| b.as_str()) == Some("other");
                    let code = v.get("error").and_then(|e| e.as_str()).map(str::to_string);
                    if by_other {
                        Some("by_other".to_string())
                    } else {
                        code
                    }
                })
                .unwrap_or_else(|| "conflict".to_string());
            ShutdownReply::Conflict { code }
        }
        401 => ShutdownReply::Unauthorized,
        status => ShutdownReply::Other { status },
    }
}

/// Does the server keep stopping after this reply (so waiting for its exit makes sense)?
pub fn shutdown_in_progress(reply: &ShutdownReply) -> bool {
    match reply {
        ShutdownReply::Accepted | ShutdownReply::AlreadyStopping => true,
        ShutdownReply::Conflict { code } => code == "too_late" || code == "by_other",
        ShutdownReply::Unauthorized | ShutdownReply::Other { .. } => false,
    }
}

/// The user's answer to "the server is still stopping: wait or force?".
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum TimeoutAnswer {
    Wait,
    Force,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case", tag = "kind")]
pub enum WaitResult {
    /// The process exited by itself; `asked` = the question was shown on the way.
    Exited { asked: bool },
    /// The user chose to force: saving is not guaranteed.
    Forced,
}

/// Waits for the exit. After `timeout` the question is asked; no answer = keep waiting (default "wait");
/// "wait" = another full timeout, then the question again; "force" = stop waiting.
/// `wait(d)` waits up to d and says whether the process exited; `answer()` takes the pending answer.
pub fn wait_loop(
    timeout: Duration,
    poll: Duration,
    wait: &mut dyn FnMut(Duration) -> bool,
    answer: &mut dyn FnMut() -> Option<TimeoutAnswer>,
    ask: &mut dyn FnMut(bool),
) -> WaitResult {
    let mut asked = false;
    let mut deadline = Instant::now() + timeout;
    let mut question_open = false;
    loop {
        if wait(poll) {
            if question_open {
                ask(false);
            }
            return WaitResult::Exited { asked };
        }
        if question_open {
            match answer() {
                Some(TimeoutAnswer::Force) => {
                    ask(false);
                    return WaitResult::Forced;
                }
                Some(TimeoutAnswer::Wait) => {
                    ask(false);
                    question_open = false;
                    deadline = Instant::now() + timeout;
                }
                None => {}
            }
        } else if Instant::now() >= deadline {
            asked = true;
            question_open = true;
            ask(true);
        }
    }
}
