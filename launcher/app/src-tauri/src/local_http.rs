// A small HTTP/1.1 client for a web server of this computer: one request, one answer, the connection closed after it. Only
// 127.0.0.1. It knows no port, no path and no header of its own: they all come with the request (module_api.rs builds them).
// The answer is read exactly by its Content-Length - the end of the connection is not awaited; an answer without one, or one sent
// in chunks, is not understood. Nothing here is written anywhere, and no body goes into an error.

use std::fmt;
use std::io::{self, ErrorKind, Read, Write};
use std::net::{Ipv4Addr, SocketAddr, TcpStream};
use std::time::{Duration, Instant};

/// For the connection: on this computer it is there at once or not at all.
pub const CONNECT_LIMIT: Duration = Duration::from_millis(500);
/// Bytes of the body of a request: the settings of the cloud, 40 values of 200 characters, fit in.
pub const BODY_LIMIT: usize = 64 * 1024;
/// Bytes of the body of an answer.
pub const ANSWER_LIMIT: usize = 4 * 1024 * 1024;
/// Bytes of the head of an answer: the first line and the headers.
pub const HEAD_LIMIT: usize = 8 * 1024;
const HEAD_END: &[u8] = b"\r\n\r\n";
const PART: usize = 16 * 1024;

/// Its Debug says nothing of the body: the body may hold the key of the cloud.
#[derive(Clone, PartialEq, Eq)]
pub struct Request {
    pub port: u16,
    /// POST, else GET.
    pub post: bool,
    pub path: &'static str,
    /// Besides Host, Content-Length and Connection, which this client writes itself.
    pub headers: Vec<(&'static str, String)>,
    /// Only with POST.
    pub body: Option<String>,
    /// For the whole request: the connection, the sending and the answer.
    pub limit: Duration,
}

impl fmt::Debug for Request {
    fn fmt(&self, f: &mut fmt::Formatter) -> fmt::Result {
        f.debug_struct("Request")
            .field("port", &self.port)
            .field("post", &self.post)
            .field("path", &self.path)
            .field("body", &self.body.as_ref().map(|body| format!("{} bytes", body.len())))
            .field("limit", &self.limit)
            .finish_non_exhaustive()
    }
}

/// Its Debug says nothing of the body either.
#[derive(Clone, PartialEq, Eq)]
pub struct Answer {
    pub status: u16,
    pub body: Vec<u8>,
}

impl fmt::Debug for Answer {
    fn fmt(&self, f: &mut fmt::Formatter) -> fmt::Result {
        write!(f, "Answer {{ status: {}, body: {} bytes }}", self.status, self.body.len())
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum HttpError {
    /// The connection was refused: nobody listens on the port. Nothing was sent.
    Refused,
    /// The connection was not taken in CONNECT_LIMIT (Windows also tries a closed port again for about two seconds). Nothing was
    /// sent: the server may be busy for a moment.
    NotConnected,
    /// The limit of the request passed.
    TimedOut,
    /// The body of the request or the head or the body of the answer is over its limit.
    TooLarge,
    /// The answer is not understood: no HTTP, no Content-Length, chunks, or it broke off.
    NotHttp,
    /// The request is not one to send: a line break in its path or a header, a body with GET. Nothing was sent.
    Unfit,
}

impl HttpError {
    /// For the details of a failure: the kind only.
    pub fn word(self) -> &'static str {
        match self {
            HttpError::Refused => "refused",
            HttpError::NotConnected => "not connected",
            HttpError::TimedOut => "timed out",
            HttpError::TooLarge => "too large",
            HttpError::NotHttp => "not understood",
            HttpError::Unfit => "unfit request",
        }
    }
}

/// A path, a name or a value fit for one line of the head.
fn one_line(text: &str) -> bool {
    !text.is_empty() && !text.chars().any(char::is_control)
}

/// The bytes of the request as they go to the server.
pub fn bytes_of(request: &Request) -> Result<Vec<u8>, HttpError> {
    let body = request.body.as_deref().unwrap_or_default();
    if body.len() > BODY_LIMIT {
        return Err(HttpError::TooLarge);
    }
    let path_fits = request.path.starts_with('/') && one_line(request.path) && !request.path.contains(' ');
    let names_fit = request.headers.iter().all(|(name, value)| {
        let token = !name.is_empty() && name.bytes().all(|byte| byte.is_ascii_alphanumeric() || byte == b'-');
        token && one_line(value)
    });
    if !path_fits || !names_fit || (!request.post && request.body.is_some()) {
        return Err(HttpError::Unfit);
    }
    let method = if request.post { "POST" } else { "GET" };
    let mut text = format!("{method} {} HTTP/1.1\r\nHost: 127.0.0.1:{}\r\n", request.path, request.port);
    for (name, value) in &request.headers {
        text.push_str(&format!("{name}: {value}\r\n"));
    }
    if request.post {
        text.push_str(&format!("Content-Length: {}\r\n", body.len()));
    }
    text.push_str("Connection: close\r\n\r\n");
    text.push_str(body);
    Ok(text.into_bytes())
}

/// The first line and the headers, if all of them came: (status, Content-Length, where the body begins).
pub fn parse_head(got: &[u8]) -> Result<Option<(u16, usize, usize)>, HttpError> {
    let searched = &got[..got.len().min(HEAD_LIMIT + HEAD_END.len())];
    let Some(end) = searched.windows(HEAD_END.len()).position(|window| window == HEAD_END) else {
        return if got.len() >= HEAD_LIMIT + HEAD_END.len() { Err(HttpError::TooLarge) } else { Ok(None) };
    };
    let head = std::str::from_utf8(&got[..end]).map_err(|_| HttpError::NotHttp)?;
    let mut lines = head.split("\r\n");
    let status = status_of(lines.next().unwrap_or_default()).ok_or(HttpError::NotHttp)?;
    let mut length = None;
    for line in lines {
        let (name, value) = line.split_once(':').ok_or(HttpError::NotHttp)?;
        let name = name.trim();
        if name.eq_ignore_ascii_case("Transfer-Encoding") {
            return Err(HttpError::NotHttp);
        }
        if name.eq_ignore_ascii_case("Content-Length") {
            let value = value.trim();
            if value.is_empty() || !value.bytes().all(|byte| byte.is_ascii_digit()) {
                return Err(HttpError::NotHttp);
            }
            let number = value.parse::<usize>().map_err(|_| HttpError::TooLarge)?;
            if length.is_some_and(|before| before != number) {
                return Err(HttpError::NotHttp);
            }
            length = Some(number);
        }
    }
    let length = length.ok_or(HttpError::NotHttp)?;
    if length > ANSWER_LIMIT {
        return Err(HttpError::TooLarge);
    }
    Ok(Some((status, length, end + HEAD_END.len())))
}

/// "HTTP/1.1 200 OK" -> 200.
fn status_of(line: &str) -> Option<u16> {
    let mut words = line.splitn(3, ' ');
    let version = words.next()?;
    let rest = version.strip_prefix("HTTP/1.")?;
    if rest.len() != 1 || !rest.bytes().all(|byte| byte.is_ascii_digit()) {
        return None;
    }
    let number = words.next()?;
    (number.len() == 3 && number.bytes().all(|byte| byte.is_ascii_digit())).then(|| number.parse().ok()).flatten()
}

fn timed_out(error: &io::Error) -> bool {
    matches!(error.kind(), ErrorKind::TimedOut | ErrorKind::WouldBlock)
}

/// The connection itself: not taken in time, or refused. Either way nothing was sent.
pub fn connect_error(error: &io::Error) -> HttpError {
    if timed_out(error) {
        HttpError::NotConnected
    } else {
        HttpError::Refused
    }
}

/// After the connection: a timeout is a timeout, any other trouble - an answer not understood.
fn after_connect(error: io::Error) -> HttpError {
    if timed_out(&error) {
        HttpError::TimedOut
    } else {
        HttpError::NotHttp
    }
}

pub fn send(request: &Request) -> Result<Answer, HttpError> {
    let text = bytes_of(request)?;
    let deadline = Instant::now() + request.limit;
    // A zero timeout is an error for the socket, and here it means the same: no time is left.
    let left = || deadline.checked_duration_since(Instant::now()).filter(|left| !left.is_zero()).ok_or(HttpError::TimedOut);
    let address = SocketAddr::from((Ipv4Addr::LOCALHOST, request.port));
    let mut stream =
        TcpStream::connect_timeout(&address, left()?.min(CONNECT_LIMIT)).map_err(|error| connect_error(&error))?;
    stream.set_write_timeout(Some(left()?)).map_err(after_connect)?;
    stream.write_all(&text).map_err(after_connect)?;
    let mut got = Vec::new();
    let mut part = vec![0u8; PART];
    let mut read = |got: &mut Vec<u8>| -> Result<(), HttpError> {
        loop {
            stream.set_read_timeout(Some(left()?)).map_err(after_connect)?;
            match stream.read(&mut part) {
                Ok(0) => return Err(HttpError::NotHttp),
                Ok(count) => {
                    got.extend_from_slice(&part[..count]);
                    return Ok(());
                }
                Err(error) if error.kind() == ErrorKind::Interrupted => {}
                Err(error) => return Err(after_connect(error)),
            }
        }
    };
    let (status, length, start) = loop {
        if let Some(head) = parse_head(&got)? {
            break head;
        }
        read(&mut got)?;
    };
    while got.len() < start + length {
        read(&mut got)?;
    }
    Ok(Answer { status, body: got[start..start + length].to_vec() })
}
