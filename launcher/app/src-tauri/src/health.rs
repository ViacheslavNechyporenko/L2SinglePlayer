// Asks a language model on this computer whether it is ready: GET /health of llama-server. While the model loads it answers 503.
// Always to 127.0.0.1. The other connection of the launcher - to the web server of the game server - is local_http.rs.

use std::io::{Read, Write};
use std::net::{Ipv4Addr, SocketAddr, TcpStream};
use std::time::{Duration, Instant};

/// For the whole question: the page waits for the answer.
const LIMIT: Duration = Duration::from_millis(500);
/// The first line of an answer is shorter than this.
const FIRST_LINE: usize = 256;
const READY: u16 = 200;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Health {
    Ready,
    Loading,
    /// The port is open, but no HTTP answer came in time.
    Silent,
}

/// The number of "HTTP/1.1 200 OK"; None - this is not HTTP.
fn status_of(line: &[u8]) -> Option<u16> {
    let mut words = std::str::from_utf8(line).ok()?.split_whitespace();
    words.next().filter(|version| version.starts_with("HTTP/"))?;
    words.next().filter(|number| number.len() == 3)?.parse().ok()
}

fn first_line(port: u16) -> Option<Vec<u8>> {
    let deadline = Instant::now() + LIMIT;
    // A zero timeout is an error for the socket, and here it means the same: no time is left.
    let left = || Some(deadline.saturating_duration_since(Instant::now())).filter(|left| !left.is_zero());
    let mut stream = TcpStream::connect_timeout(&SocketAddr::from((Ipv4Addr::LOCALHOST, port)), left()?).ok()?;
    stream.set_write_timeout(Some(left()?)).ok()?;
    stream.write_all(b"GET /health HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n").ok()?;
    let mut answer = Vec::new();
    let mut part = [0u8; FIRST_LINE];
    while answer.len() < FIRST_LINE {
        stream.set_read_timeout(Some(left()?)).ok()?;
        let read = stream.read(&mut part).ok()?;
        answer.extend_from_slice(&part[..read]);
        if let Some(end) = answer.iter().position(|byte| *byte == b'\n') {
            answer.truncate(end);
            return Some(answer);
        }
        if read == 0 {
            return None;
        }
    }
    None
}

pub fn ask(port: u16) -> Health {
    match first_line(port).and_then(|line| status_of(&line)) {
        Some(READY) => Health::Ready,
        Some(_) => Health::Loading,
        None => Health::Silent,
    }
}
