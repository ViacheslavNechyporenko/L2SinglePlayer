// A stand-in for llama-server on a port of its own; the real ports of the models are not touched.

use std::io::{Read, Write};
use std::net::{Ipv4Addr, TcpListener};
use std::thread;
use std::time::{Duration, Instant};

use crate::health::{ask, Health};

/// Answers one question with the parts given, a pause after each. Returns what was asked, how the answer was understood and how
/// long it took.
fn answered(parts: &[&str], pause: Duration) -> (String, Health, Duration) {
    let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
    let port = listener.local_addr().unwrap().port();
    thread::scope(|scope| {
        let server = scope.spawn(|| {
            let (mut stream, _) = listener.accept().unwrap();
            let mut question = [0u8; 512];
            let length = stream.read(&mut question).unwrap();
            for part in parts {
                // The launcher may be gone already.
                let _ = stream.write_all(part.as_bytes());
                thread::sleep(pause);
            }
            String::from_utf8_lossy(&question[..length]).into_owned()
        });
        let started = Instant::now();
        let health = ask(port);
        let took = started.elapsed();
        (server.join().unwrap(), health, took)
    })
}

fn understood(parts: &[&str]) -> Health {
    answered(parts, Duration::ZERO).1
}

#[test]
fn ready_and_loading() {
    let (question, health, _) = answered(&["HTTP/1.1 200 OK\r\nContent-Length: 15\r\n\r\n{\"status\":\"ok\"}"], Duration::ZERO);
    assert_eq!(health, Health::Ready);
    assert!(question.starts_with("GET /health HTTP/1.1\r\n") && question.ends_with("\r\n\r\n"), "{question}");
    assert_eq!(understood(&["HTTP/1.1 503 Service Unavailable\r\n\r\n{\"error\":\"Loading model\"}"]), Health::Loading);
    // The first line in two parts.
    assert_eq!(answered(&["HTTP/1.", "1 200 OK\r\n"], Duration::from_millis(50)).1, Health::Ready);
}

#[test]
fn not_http_is_silence() {
    for parts in [&["220 ftp ready\r\n"][..], &["HTTP/1.1 OK\r\n"], &["HTTP/1.1 20000\r\n"], &["\r\n"], &[]] {
        assert_eq!(understood(parts), Health::Silent, "{parts:?}");
    }
    // No end of the first line at all.
    assert_eq!(understood(&[&"x".repeat(10_000)]), Health::Silent);
}

#[test]
fn silence_does_not_hold_the_page() {
    let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
    let started = Instant::now();
    // Windows takes the connection, nobody answers.
    assert_eq!(ask(listener.local_addr().unwrap().port()), Health::Silent);
    assert!(started.elapsed() < Duration::from_secs(1), "{:?}", started.elapsed());
    // A letter from time to time does not make the wait longer.
    let letters = ["H", "T", "T", "P", "/", "1", ".", "1", " ", "2", "0", "0"];
    let (_, health, took) = answered(&letters, Duration::from_millis(200));
    assert_eq!(health, Health::Silent);
    assert!(took < Duration::from_secs(1), "{took:?}");
}

#[test]
fn closed_port() {
    let port = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap().local_addr().unwrap().port();
    let started = Instant::now();
    assert_eq!(ask(port), Health::Silent);
    assert!(started.elapsed() < Duration::from_secs(1), "{:?}", started.elapsed());
}
