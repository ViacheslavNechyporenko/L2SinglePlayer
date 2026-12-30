// Stop decisions (plan 4.3, 4.4, 5.3 E5), the HTTP client against made-up and real replies, and the stop of
// the fake server: clean (marker present) and forced after the timeout question (no marker).

use std::cell::Cell;
use std::sync::Arc;
use std::time::Duration;

use super::{have_java, test_core, wait_until};
use crate::launch::{self, FakeServerOptions};
use crate::proc::stop::{
    classify_shutdown, format_request, parse_reply, request, shutdown_in_progress, stop_method, wait_loop, HttpReply,
    Refusal, ShutdownReply, StopMethod, TimeoutAnswer, WaitResult, API_PREFIX,
};
use crate::registry::Ownership;

#[test]
fn who_may_be_stopped_and_how() {
    assert_eq!(stop_method("game_server", Ownership::Owned), Ok(StopMethod::Api));
    assert_eq!(stop_method("setup_step", Ownership::Owned), Ok(StopMethod::Terminate));
    assert_eq!(stop_method("echo", Ownership::Owned), Ok(StopMethod::Terminate));
    assert_eq!(stop_method("client", Ownership::Owned), Err(Refusal::UserProcess));
    for component in ["game_server", "echo", "client"] {
        assert_eq!(stop_method(component, Ownership::Unmanaged), Err(Refusal::NotOurs));
        assert_eq!(stop_method(component, Ownership::Foreign), Err(Refusal::NotOurs));
        assert_eq!(stop_method(component, Ownership::Stale), Err(Refusal::Gone));
        assert_eq!(stop_method(component, Ownership::Gone), Err(Refusal::Gone));
    }
}

#[test]
fn request_text_has_exact_host_and_no_origin() {
    let get = format_request(49152, "GET", "/api/launcher/v1/status", Some("tok"), None);
    assert!(get.starts_with("GET /api/launcher/v1/status HTTP/1.1\r\nHost: 127.0.0.1:49152\r\n"));
    assert!(get.contains("Authorization: Bearer tok\r\n"));
    assert!(!get.to_lowercase().contains("origin"));
    assert!(get.ends_with("\r\n\r\n"));
    let post = format_request(1, "POST", "/x", None, Some("{}"));
    assert!(post.contains("Content-Type: application/json\r\nContent-Length: 2\r\n\r\n{}"));
    assert!(!post.contains("Authorization"));
}

#[test]
fn replies_parse() {
    let reply = parse_reply(b"HTTP/1.1 202 Accepted\r\nContent-Length: 19\r\n\r\n{\"state\":\"stopping\"}extra").unwrap();
    assert_eq!(reply.status, 202);
    assert_eq!(reply.body, "{\"state\":\"stopping\"");
    let no_length = parse_reply(b"HTTP/1.1 200 OK\r\n\r\n{}").unwrap();
    assert_eq!(no_length.body, "{}");
    assert!(parse_reply(b"HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\n{}").is_err());
    assert!(parse_reply(b"garbage").is_err());
    assert!(parse_reply(b"SSH-2.0\r\n\r\n").is_err());
}

fn reply(status: u16, body: &str) -> HttpReply {
    HttpReply {
        status,
        body: body.into(),
    }
}

#[test]
fn shutdown_replies_of_plan_3_4() {
    assert_eq!(classify_shutdown(&reply(202, "{}")), ShutdownReply::Accepted);
    assert_eq!(classify_shutdown(&reply(200, "{}")), ShutdownReply::AlreadyStopping);
    let other = classify_shutdown(&reply(409, r#"{"error":"shutdown_in_progress","by":"other"}"#));
    assert_eq!(other, ShutdownReply::Conflict { code: "by_other".into() });
    assert!(shutdown_in_progress(&other));
    let mine = classify_shutdown(&reply(409, r#"{"error":"shutdown_in_progress","by":"launcher"}"#));
    assert_eq!(mine, ShutdownReply::Conflict { code: "shutdown_in_progress".into() });
    assert!(!shutdown_in_progress(&mine));
    let late = classify_shutdown(&reply(409, r#"{"error":"too_late"}"#));
    assert!(shutdown_in_progress(&late));
    assert_eq!(classify_shutdown(&reply(401, "{}")), ShutdownReply::Unauthorized);
    assert!(!shutdown_in_progress(&ShutdownReply::Unauthorized));
    assert_eq!(classify_shutdown(&reply(500, "")), ShutdownReply::Other { status: 500 });
}

/// Scripted wait: `exits_after` polls until the process exits (None = never), answers per poll.
fn scripted(timeout: Duration, exits_after: Option<u32>, answers: Vec<Option<TimeoutAnswer>>) -> (WaitResult, Vec<bool>) {
    let polls = Cell::new(0u32);
    let mut answers = answers.into_iter();
    let mut asks = Vec::new();
    let result = wait_loop(
        timeout,
        Duration::from_millis(1),
        &mut |_| {
            polls.set(polls.get() + 1);
            exits_after.is_some_and(|n| polls.get() >= n)
        },
        &mut || answers.next().flatten(),
        &mut |open| asks.push(open),
    );
    (result, asks)
}

#[test]
fn wait_loop_decisions() {
    // exits in time: no question
    assert_eq!(scripted(Duration::from_secs(60), Some(3), vec![]), (WaitResult::Exited { asked: false }, vec![]));
    // timeout, no answer (default = wait), then the process exits: question opened and closed
    assert_eq!(
        scripted(Duration::ZERO, Some(10), vec![None; 20]),
        (WaitResult::Exited { asked: true }, vec![true, false])
    );
    // timeout, user forces
    assert_eq!(
        scripted(Duration::ZERO, None, vec![None, None, Some(TimeoutAnswer::Force)]),
        (WaitResult::Forced, vec![true, false])
    );
    // "wait" closes the question and starts a new timeout; with a zero timeout it is asked again
    let (result, asks) = scripted(
        Duration::ZERO,
        None,
        vec![Some(TimeoutAnswer::Wait), None, Some(TimeoutAnswer::Force)],
    );
    assert_eq!(result, WaitResult::Forced);
    assert_eq!(asks, vec![true, false, true, false]);
}

fn fake(save_ms: u32, hang_save: bool) -> FakeServerOptions {
    FakeServerOptions {
        gui: false,
        hang_save,
        save_ms,
    }
}

/// The real fake server through the launcher: API protection seen from Rust, ready state, clean stop (E5).
#[test]
fn fake_server_api_and_clean_stop() {
    let core = test_core("stop_clean");
    if !have_java(&core) {
        return;
    }
    let id = launch::start_fake_server(&core, fake(1500, false)).expect("starts");
    assert!(wait_until(Duration::from_secs(40), || core.with_process(id, |p| p.state == "ready") == Some(true)));
    let api = core.with_process(id, |p| p.api.clone()).flatten().unwrap();
    let path = format!("{API_PREFIX}/identity");
    let t = Duration::from_secs(2);
    let ok = request(api.port, "GET", &path, Some(&api.token), None, t).unwrap();
    assert_eq!(ok.status, 200);
    assert!(ok.body.contains(&api.instance_id));
    assert_eq!(request(api.port, "GET", &path, None, None, t).unwrap().status, 401);
    let wrong = format!("{}A", api.token);
    assert_eq!(request(api.port, "GET", &path, Some(&wrong), None, t).unwrap().status, 401);
    assert_eq!(request(api.port, "PUT", &path, Some(&api.token), None, t).unwrap().status, 405);
    assert_eq!(request(api.port, "GET", "/api/launcher/v1/reload", Some(&api.token), None, t).unwrap().status, 404);
    assert!(core.world_running());

    let result = launch::stop_server_with(&core, id, Duration::from_secs(20));
    assert_eq!(result, Some(WaitResult::Exited { asked: false }));
    assert!(wait_until(Duration::from_secs(5), || core.with_process(id, |p| p.saved) == Some(Some(true))));
    let row = core.snapshot().processes.into_iter().find(|p| p.id == id).unwrap();
    assert_eq!(row.exit_code, Some(0));
    assert_eq!(row.state, "exited");
    assert!(row.stdout_lines > 0);
    assert!(row.tail.iter().any(|l| l.contains("successfully shut down")), "{:?}", row.tail);
    assert!(!core.world_running());
}

/// E5 timeout: the save never ends; the question appears, "force" terminates, the marker is absent and the
/// journal says the save is not guaranteed.
#[test]
fn fake_server_forced_after_timeout() {
    let core = test_core("stop_forced");
    if !have_java(&core) {
        return;
    }
    let id = launch::start_fake_server(&core, fake(0, true)).expect("starts");
    assert!(wait_until(Duration::from_secs(40), || core.with_process(id, |p| p.state == "ready") == Some(true)));
    let answering = {
        let core = Arc::clone(&core);
        std::thread::spawn(move || {
            assert!(wait_until(Duration::from_secs(30), || core.with_process(id, |p| p.question) == Some(true)));
            launch::answer_stop(&core, id, true).unwrap();
        })
    };
    let result = launch::stop_server_with(&core, id, Duration::from_secs(3));
    answering.join().unwrap();
    assert_eq!(result, Some(WaitResult::Forced));
    assert!(wait_until(Duration::from_secs(5), || core.with_process(id, |p| p.saved) == Some(Some(false))));
    let snap = core.snapshot();
    let keys: Vec<_> = snap.events.iter().filter_map(|e| e.message_key.clone()).collect();
    assert!(keys.contains(&"stop.timeout_question".to_string()), "{keys:?}");
    assert!(keys.contains(&"stop.forced_no_save_guarantee".to_string()), "{keys:?}");
    assert_eq!(snap.processes.iter().find(|p| p.id == id).unwrap().state, "killed");
}

/// A process that is not ours is never stopped (plan 4.3).
#[test]
fn unmanaged_is_refused() {
    let core = test_core("stop_refused");
    core.add_process(crate::launcher_core::Managed {
        id: 99,
        component: "game_server".into(),
        label: "manual".into(),
        pid: 4,
        created_at: 0,
        image: String::new(),
        cmd_sha256: String::new(),
        cwd: String::new(),
        session_id: 0,
        job: crate::registry::JobMode::None,
        ownership: Ownership::Unmanaged,
        state: "running".into(),
        exit_code: None,
        started_at: String::new(),
        stdout: Default::default(),
        stderr: Default::default(),
        encoding: crate::proc::spawn::Encoding::Utf8,
        api: None,
        token_dpapi: None,
        marker: None,
        saved: None,
        handle: None,
        tail: Default::default(),
        question: false,
        answer: None,
        note: None,
    });
    assert!(launch::stop_process(&core, 99).is_err());
    assert!(!core.snapshot().processes[0].can_stop);
}
