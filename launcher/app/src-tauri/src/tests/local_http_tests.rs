// The small HTTP client against a stand-in server on 127.0.0.1: how the request looks letter by letter, how an answer is read, and
// what is not taken.

use std::io::{Read, Write};
use std::net::{TcpListener, TcpStream};
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant};

use crate::local_http::{
    bytes_of, connect_error, parse_head, send, Answer, HttpError, Request, ANSWER_LIMIT, BODY_LIMIT, HEAD_LIMIT,
};
use crate::module_api;

fn get(port: u16, limit: Duration) -> Request {
    Request { port, post: false, path: "/api/ai/state", headers: Vec::new(), body: None, limit }
}

/// Reads one request as the server would: the head, then the body by its Content-Length.
fn read_request(stream: &mut TcpStream) -> Vec<u8> {
    let mut got = Vec::new();
    let mut part = [0u8; 1024];
    loop {
        if let Some(end) = got.windows(4).position(|window| window == b"\r\n\r\n") {
            let head = String::from_utf8_lossy(&got[..end]).to_string();
            let length = head
                .lines()
                .find_map(|line| line.strip_prefix("Content-Length: "))
                .map_or(0, |value| value.trim().parse::<usize>().unwrap());
            if got.len() >= end + 4 + length {
                return got;
            }
        }
        match stream.read(&mut part) {
            Ok(0) | Err(_) => return got,
            Ok(count) => got.extend_from_slice(&part[..count]),
        }
    }
}

/// A server for one request; `answer` writes what it answers. The thread gives back the request it got.
fn serve(answer: impl FnOnce(&mut TcpStream) + Send + 'static) -> (u16, JoinHandle<Vec<u8>>) {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let port = listener.local_addr().unwrap().port();
    let server = thread::spawn(move || {
        let (mut stream, _) = listener.accept().unwrap();
        let request = read_request(&mut stream);
        answer(&mut stream);
        let _ = stream.flush();
        request
    });
    (port, server)
}

fn answer_with(text: &'static [u8]) -> impl FnOnce(&mut TcpStream) + Send + 'static {
    move |stream| {
        let _ = stream.write_all(text);
    }
}

#[test]
fn the_get_of_the_state_letter_by_letter() {
    let bytes = bytes_of(&module_api::read_state(8787)).unwrap();
    let text = "GET /api/ai/state HTTP/1.1\r\nHost: 127.0.0.1:8787\r\nConnection: close\r\n\r\n";
    assert_eq!(String::from_utf8(bytes).unwrap(), text);
}

#[test]
fn the_post_of_a_setting_letter_by_letter() {
    let bytes = bytes_of(&module_api::write_setting(9001, "GmShop", "false")).unwrap();
    let body = r#"{"key":"GmShop","value":"false"}"#;
    let text = format!(
        "POST /api/ai/settings HTTP/1.1\r\nHost: 127.0.0.1:9001\r\nX-AiMap: 1\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}",
        body.len()
    );
    assert_eq!(String::from_utf8(bytes).unwrap(), text);
}

#[test]
fn no_origin_no_expect_and_the_guard_only_on_post() {
    let get = String::from_utf8(bytes_of(&module_api::read_state(8787)).unwrap()).unwrap();
    let post = String::from_utf8(bytes_of(&module_api::write_setting(8787, "A", "1")).unwrap()).unwrap();
    for text in [&get, &post] {
        assert!(!text.to_ascii_lowercase().contains("origin"), "{text}");
        assert!(!text.to_ascii_lowercase().contains("expect"), "{text}");
    }
    assert!(!get.contains("X-AiMap"));
    assert!(post.contains("\r\nX-AiMap: 1\r\n"));
}

#[test]
fn a_key_and_a_value_stay_inside_their_strings() {
    let post = String::from_utf8(bytes_of(&module_api::write_setting(1, "A\"b", "x\r\nHost: evil")).unwrap()).unwrap();
    let body = post.split("\r\n\r\n").nth(1).unwrap();
    assert_eq!(body, r#"{"key":"A\"b","value":"x\r\nHost: evil"}"#);
    assert_eq!(post.matches("\r\nHost:").count(), 1);
}

#[test]
fn a_request_unfit_to_send_is_not_sent() {
    let mut bad_path = get(1, Duration::from_secs(1));
    bad_path.path = "/api\r\nX: 1";
    assert_eq!(bytes_of(&bad_path), Err(HttpError::Unfit));
    let mut spaced = get(1, Duration::from_secs(1));
    spaced.path = "/a b";
    assert_eq!(bytes_of(&spaced), Err(HttpError::Unfit));
    let mut no_slash = get(1, Duration::from_secs(1));
    no_slash.path = "api";
    assert_eq!(bytes_of(&no_slash), Err(HttpError::Unfit));
    let mut bad_value = get(1, Duration::from_secs(1));
    bad_value.headers.push(("X-AiMap", "1\r\nOrigin: x".to_string()));
    assert_eq!(bytes_of(&bad_value), Err(HttpError::Unfit));
    let mut bad_name = get(1, Duration::from_secs(1));
    bad_name.headers.push(("X AiMap", "1".to_string()));
    assert_eq!(bytes_of(&bad_name), Err(HttpError::Unfit));
    let mut get_with_body = get(1, Duration::from_secs(1));
    get_with_body.body = Some("{}".to_string());
    assert_eq!(bytes_of(&get_with_body), Err(HttpError::Unfit));
    // send() stops before any connection: the port 1 of this computer is never asked.
    assert_eq!(send(&get_with_body), Err(HttpError::Unfit));
}

#[test]
fn a_body_over_its_limit_is_not_sent() {
    let mut request = module_api::write_setting(1, "A", "");
    request.body = Some("x".repeat(BODY_LIMIT + 1));
    assert_eq!(bytes_of(&request), Err(HttpError::TooLarge));
    request.body = Some("x".repeat(BODY_LIMIT));
    assert!(bytes_of(&request).is_ok());
}

#[test]
fn the_head_of_an_answer() {
    assert_eq!(parse_head(b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n{}"), Ok(Some((200, 2, 38))));
    // Java's HttpServer writes "Content-length".
    assert_eq!(parse_head(b"HTTP/1.1 404 Not Found\r\nContent-length: 0\r\n\r\n"), Ok(Some((404, 0, 45))));
    assert_eq!(parse_head(b"HTTP/1.0 500 X\r\nContent-Length: 0\r\n\r\n").map(|head| head.map(|h| h.0)), Ok(Some(500)));
    assert_eq!(parse_head(b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\n"), Ok(None));
    assert_eq!(parse_head(b"HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n"), Err(HttpError::NotHttp));
    assert_eq!(parse_head(b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\ntransfer-encoding: identity\r\n\r\n"), Err(HttpError::NotHttp));
    assert_eq!(parse_head(b"HTTP/1.1 200 OK\r\nServer: x\r\n\r\n"), Err(HttpError::NotHttp));
    assert_eq!(parse_head(b"HTTP/1.1 200 OK\r\nContent-Length: -1\r\n\r\n"), Err(HttpError::NotHttp));
    assert_eq!(parse_head(b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\nContent-Length: 3\r\n\r\n"), Err(HttpError::NotHttp));
    assert_eq!(parse_head(b"SSH-2.0-OpenSSH\r\n\r\n"), Err(HttpError::NotHttp));
    assert_eq!(parse_head(b"HTTP/2 200\r\nContent-Length: 0\r\n\r\n"), Err(HttpError::NotHttp));
    assert_eq!(parse_head(b"HTTP/1.1 20 OK\r\nContent-Length: 0\r\n\r\n"), Err(HttpError::NotHttp));
    let over = format!("HTTP/1.1 200 OK\r\nContent-Length: {}\r\n\r\n", ANSWER_LIMIT + 1);
    assert_eq!(parse_head(over.as_bytes()), Err(HttpError::TooLarge));
    let endless = format!("HTTP/1.1 200 OK\r\nX: {}", "y".repeat(HEAD_LIMIT + 10));
    assert_eq!(parse_head(endless.as_bytes()), Err(HttpError::TooLarge));
}

#[test]
fn the_server_gets_exactly_the_request() {
    let (port, server) = serve(answer_with(b"HTTP/1.1 200 OK\r\nContent-length: 11\r\n\r\n{\"ok\":true}"));
    let request = module_api::write_setting(port, "GmShop", "true");
    let answer = send(&request).unwrap();
    assert_eq!(answer, Answer { status: 200, body: b"{\"ok\":true}".to_vec() });
    assert_eq!(server.join().unwrap(), bytes_of(&request).unwrap());
}

#[test]
fn a_body_in_parts() {
    let (port, server) = serve(|stream| {
        stream.write_all(b"HTTP/1.1 200 OK\r\nCon").unwrap();
        stream.flush().unwrap();
        thread::sleep(Duration::from_millis(60));
        stream.write_all(b"tent-Length: 10\r\n\r\n01234").unwrap();
        stream.flush().unwrap();
        thread::sleep(Duration::from_millis(60));
        // More than the length: the rest is not taken.
        stream.write_all(b"56789tail").unwrap();
    });
    let answer = send(&get(port, Duration::from_secs(3))).unwrap();
    assert_eq!(answer, Answer { status: 200, body: b"0123456789".to_vec() });
    server.join().unwrap();
}

#[test]
fn the_end_of_the_connection_is_not_awaited() {
    // The server keeps the connection open after the answer: the client goes by Content-Length.
    let (port, server) = serve(|stream| {
        stream.write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n{}").unwrap();
        stream.flush().unwrap();
        thread::sleep(Duration::from_millis(800));
    });
    let started = Instant::now();
    assert_eq!(send(&get(port, Duration::from_secs(3))).unwrap().body, b"{}".to_vec());
    assert!(started.elapsed() < Duration::from_millis(700), "{:?}", started.elapsed());
    server.join().unwrap();
}

#[test]
fn a_silent_server_is_not_waited_for_longer_than_the_limit() {
    let (port, server) = serve(|_| thread::sleep(Duration::from_millis(1500)));
    let started = Instant::now();
    assert_eq!(send(&get(port, Duration::from_millis(300))), Err(HttpError::TimedOut));
    let took = started.elapsed();
    assert!(took >= Duration::from_millis(250) && took < Duration::from_millis(1000), "{took:?}");
    server.join().unwrap();
}

#[test]
fn a_slow_trickle_is_cut_at_the_limit() {
    let (port, server) = serve(|stream| {
        let _ = stream.write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\n");
        for _ in 0..20 {
            if stream.write_all(b"x").is_err() {
                return;
            }
            let _ = stream.flush();
            thread::sleep(Duration::from_millis(100));
        }
    });
    let started = Instant::now();
    assert_eq!(send(&get(port, Duration::from_millis(400))), Err(HttpError::TimedOut));
    assert!(started.elapsed() < Duration::from_millis(1100), "{:?}", started.elapsed());
    server.join().unwrap();
}

#[test]
fn an_answer_over_its_limit() {
    let (port, server) = serve(|stream| {
        let head = format!("HTTP/1.1 200 OK\r\nContent-Length: {}\r\n\r\n", ANSWER_LIMIT + 1);
        let _ = stream.write_all(head.as_bytes());
    });
    assert_eq!(send(&get(port, Duration::from_secs(3))), Err(HttpError::TooLarge));
    server.join().unwrap();
    let (port, server) = serve(|stream| {
        let _ = stream.write_all(format!("HTTP/1.1 200 OK\r\nX: {}", "y".repeat(HEAD_LIMIT * 2)).as_bytes());
    });
    assert_eq!(send(&get(port, Duration::from_secs(3))), Err(HttpError::TooLarge));
    server.join().unwrap();
}

#[test]
fn chunks_and_no_length_are_not_understood() {
    let (port, server) = serve(answer_with(b"HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n2\r\n{}\r\n0\r\n\r\n"));
    assert_eq!(send(&get(port, Duration::from_secs(3))), Err(HttpError::NotHttp));
    server.join().unwrap();
    let (port, server) = serve(answer_with(b"HTTP/1.1 200 OK\r\n\r\n{}"));
    assert_eq!(send(&get(port, Duration::from_secs(3))), Err(HttpError::NotHttp));
    server.join().unwrap();
}

#[test]
fn an_answer_that_breaks_off() {
    let (port, server) = serve(answer_with(b"HTTP/1.1 200 OK\r\nContent-Length: 50\r\n\r\n{\"settings\""));
    assert_eq!(send(&get(port, Duration::from_secs(3))), Err(HttpError::NotHttp));
    server.join().unwrap();
    let (port, server) = serve(answer_with(b""));
    assert_eq!(send(&get(port, Duration::from_secs(3))), Err(HttpError::NotHttp));
    server.join().unwrap();
}

#[test]
fn the_codes_of_the_server_are_given_as_they_are() {
    let answers: [(&'static [u8], u16); 3] = [
        (b"HTTP/1.1 403 Forbidden\r\nContent-length: 9\r\n\r\nforbidden", 403),
        (b"HTTP/1.1 404 Not Found\r\nContent-length: 21\r\n\r\n{\"error\":\"not found\"}", 404),
        (b"HTTP/1.1 500 Internal Server Error\r\nContent-length: 0\r\n\r\n", 500),
    ];
    for (text, status) in answers {
        let (port, server) = serve(answer_with(text));
        assert_eq!(send(&get(port, Duration::from_secs(3))).unwrap().status, status);
        server.join().unwrap();
    }
}

#[test]
fn a_closed_port_is_refused_at_once() {
    let port = {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        listener.local_addr().unwrap().port()
    };
    let started = Instant::now();
    // Windows tries a refused connection again for about two seconds, so here it is mostly "not taken in time"; either way the
    // limit of the connection is shorter and nothing was sent.
    let result = send(&get(port, Duration::from_secs(3)));
    assert!(matches!(result, Err(HttpError::Refused | HttpError::NotConnected)), "{result:?}");
    assert!(started.elapsed() < Duration::from_millis(1500), "{:?}", started.elapsed());
}

#[test]
fn a_connection_not_taken_in_time_is_not_a_refused_one() {
    use std::io::{Error, ErrorKind};
    assert_eq!(connect_error(&Error::from(ErrorKind::TimedOut)), HttpError::NotConnected);
    assert_eq!(connect_error(&Error::from(ErrorKind::WouldBlock)), HttpError::NotConnected);
    assert_eq!(connect_error(&Error::from(ErrorKind::ConnectionRefused)), HttpError::Refused);
    assert_eq!(connect_error(&Error::from(ErrorKind::AddrNotAvailable)), HttpError::Refused);
}

#[test]
fn the_words_of_the_errors_carry_no_body() {
    let all = [HttpError::Refused, HttpError::NotConnected, HttpError::TimedOut, HttpError::TooLarge, HttpError::NotHttp, HttpError::Unfit];
    for error in all {
        assert!(!error.word().is_empty() && error.word().len() < 20);
    }
}
