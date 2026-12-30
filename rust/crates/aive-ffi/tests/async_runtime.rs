//! The async crossing driven the way Kotlin drives it: from plain threads that are no part of
//! the tokio runtime, polling a future and dropping it. Servers are local; nothing leaves 127.0.0.1.

use aive_ffi::async_runtime::{
    LlmStreamEnd, LlmStreamError, LlmStreamFormat, LlmStreamPiece, LlmStreamStep, NativeLlmStream,
    NativeRuntime,
};
use std::collections::HashMap;
use std::future::Future;
use std::io::{Read, Write};
use std::net::{TcpListener, TcpStream};
use std::pin::pin;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{mpsc, Arc};
use std::task::{Context, Poll, Wake, Waker};
use std::thread::{self, Thread};
use std::time::{Duration, Instant};

struct Unpark(Thread);
impl Wake for Unpark {
    fn wake(self: Arc<Self>) {
        self.0.unpark();
    }
}

/// Polls `future` on this thread for at most `limit`; `None` means it was dropped unfinished.
fn wait_for<T>(limit: Duration, future: impl Future<Output = T>) -> Option<T> {
    let waker = Waker::from(Arc::new(Unpark(thread::current())));
    let mut context = Context::from_waker(&waker);
    let mut future = pin!(future);
    let deadline = Instant::now() + limit;
    loop {
        if let Poll::Ready(value) = future.as_mut().poll(&mut context) {
            return Some(value);
        }
        let left = deadline.saturating_duration_since(Instant::now());
        if left.is_zero() {
            return None;
        }
        thread::park_timeout(left);
    }
}

const LONG: Duration = Duration::from_secs(20);

fn next(stream: &NativeLlmStream) -> Result<LlmStreamStep, LlmStreamError> {
    wait_for(LONG, stream.next()).expect("a step in time")
}

/// Accepts one connection, reads the whole request and hands the socket and the request's head to `answer`. A socket closed
/// with any of the request unread resets the connection, and the answer may be lost with it.
fn serve(answer: impl FnOnce(TcpStream, String) + Send + 'static) -> String {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let url = format!("http://{}/v1", listener.local_addr().unwrap());
    thread::spawn(move || {
        let (mut socket, _) = listener.accept().unwrap();
        let mut seen = Vec::new();
        let mut byte = [0u8; 1];
        while !seen.ends_with(b"\r\n\r\n") {
            socket.read_exact(&mut byte).unwrap();
            seen.push(byte[0]);
        }
        let head = String::from_utf8_lossy(&seen).into_owned();
        let length = head
            .to_ascii_lowercase()
            .lines()
            .find_map(|line| line.strip_prefix("content-length:")?.trim().parse().ok())
            .unwrap_or(0);
        socket.read_exact(&mut vec![0u8; length]).unwrap();
        answer(socket, head);
    });
    url
}

const HEAD: &str =
    "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n";

fn text(words: &str) -> String {
    format!("data: {{\"choices\":[{{\"delta\":{{\"content\":\"{words}\"}}}}]}}\n\n")
}

fn chat(runtime: &NativeRuntime, url: String) -> Arc<NativeLlmStream> {
    let headers = HashMap::from([(
        "Authorization".to_string(),
        "Bearer wired-key-1".to_string(),
    )]);
    runtime
        .stream_llm(LlmStreamFormat::Chat, url, headers, b"{}".to_vec())
        .unwrap()
}

#[test]
fn a_stream_arrives_as_pieces_and_then_its_result() {
    let (heads, head) = mpsc::channel();
    let url = serve(move |mut socket, request| {
        heads.send(request).unwrap();
        let thought = "data: {\"choices\":[{\"delta\":{\"reasoning\":\"hm\"}}]}\n\n";
        let usage =
            "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":4}}\n\n";
        let body = [
            HEAD,
            thought,
            &text("Hel"),
            &text("lo"),
            usage,
            "data: [DONE]\n\n",
        ]
        .concat();
        socket.write_all(body.as_bytes()).unwrap();
    });
    let runtime = NativeRuntime::new();
    let stream = chat(&runtime, url);
    let mut pieces = Vec::new();
    let end = loop {
        match next(&stream).unwrap() {
            LlmStreamStep::Pieces { pieces: more } => {
                assert!(!more.is_empty());
                pieces.extend(more);
            }
            LlmStreamStep::Done { end } => break end,
        }
    };
    let said = |text: &str| LlmStreamPiece::Text { text: text.into() };
    let thinking = LlmStreamPiece::Thinking { text: "hm".into() };
    assert_eq!(pieces, vec![thinking, said("Hel"), said("lo")]);
    assert_eq!(
        end,
        LlmStreamEnd {
            text: "Hello".into(),
            thinking: Some("hm".into()),
            input_tokens: Some(3),
            output_tokens: Some(4),
            cached_tokens: None
        }
    );
    assert!(next(&stream).is_err(), "nothing follows the result");
    let head = head.recv().unwrap().to_ascii_lowercase();
    assert!(head.contains("authorization: bearer wired-key-1"), "{head}");
}

#[test]
fn a_refusal_carries_its_status_body_and_wait_but_not_the_key() {
    let url = serve(|mut socket, _| {
        let body = "reasoning is not supported for wired-key-1";
        let answer = format!(
            "HTTP/1.1 400 Bad Request\r\nRetry-After: 7\r\nContent-Length: {}\r\n\r\n{body}",
            body.len()
        );
        socket.write_all(answer.as_bytes()).unwrap();
    });
    let runtime = NativeRuntime::new();
    let stream = chat(&runtime, url);
    assert_eq!(
        next(&stream).unwrap_err(),
        LlmStreamError::Rejected {
            status: 400,
            body: "reasoning is not supported for [redacted]".into(),
            retry_after_millis: Some(7_000)
        }
    );
    assert!(!format!("{runtime:?}{stream:?}").contains("wired-key-1"));
}

#[test]
fn pieces_before_a_failure_are_delivered_before_it() {
    let url = serve(|mut socket, _| {
        let body = [HEAD, &text("part")].concat();
        socket.write_all(body.as_bytes()).unwrap();
    });
    let runtime = NativeRuntime::new();
    let stream = chat(&runtime, url);
    assert!(matches!(
        next(&stream).unwrap(),
        LlmStreamStep::Pieces { .. }
    ));
    let LlmStreamError::Failed { reason } = next(&stream).unwrap_err() else {
        panic!("a cut-off stream is an ordinary failure");
    };
    assert!(reason.contains("output is incomplete"), "{reason}");
}

/// Reads until the client goes away, then says so.
fn report_disconnect(mut socket: TcpStream, gone: &mpsc::Sender<()>) {
    let mut buffer = [0u8; 1024];
    while matches!(socket.read(&mut buffer), Ok(n) if n > 0) {}
    let _ = gone.send(());
}

#[test]
fn a_cancelled_wait_loses_nothing_and_releasing_the_stream_ends_the_request() {
    let (go, wait) = mpsc::channel::<()>();
    let (gone, disconnected) = mpsc::channel();
    let url = serve(move |mut socket, _| {
        socket.write_all(HEAD.as_bytes()).unwrap();
        wait.recv().unwrap();
        socket.write_all(text("late").as_bytes()).unwrap();
        report_disconnect(socket, &gone);
    });
    let runtime = NativeRuntime::new();
    let stream = chat(&runtime, url);
    assert!(wait_for(Duration::from_millis(200), stream.next()).is_none());
    go.send(()).unwrap();
    assert_eq!(
        next(&stream).unwrap(),
        LlmStreamStep::Pieces {
            pieces: vec![LlmStreamPiece::Text {
                text: "late".into()
            }]
        }
    );
    assert!(disconnected.try_recv().is_err());
    drop(stream);
    disconnected
        .recv_timeout(LONG)
        .expect("the server sees the client leave");
}

#[test]
fn a_reader_that_stops_reading_stops_the_socket() {
    let sent = Arc::new(AtomicUsize::new(0));
    let count = Arc::clone(&sent);
    let url = serve(move |mut socket, _| {
        socket.write_all(HEAD.as_bytes()).unwrap();
        let event = text(&"x".repeat(64 * 1024));
        // Far more than the piece buffer and the socket buffers hold, short of the stream's cap.
        for _ in 0..900 {
            if socket.write_all(event.as_bytes()).is_err() {
                return;
            }
            count.fetch_add(1, Ordering::SeqCst);
        }
    });
    let runtime = NativeRuntime::new();
    let stream = chat(&runtime, url);
    assert!(next(&stream).is_ok());
    let mut before = usize::MAX;
    while before != sent.load(Ordering::SeqCst) {
        before = sent.load(Ordering::SeqCst);
        thread::sleep(Duration::from_millis(500));
    }
    assert!(before < 900, "all {before} events were taken in unread");
}

#[test]
fn shutting_down_ends_a_stream_in_progress() {
    let (gone, disconnected) = mpsc::channel();
    let url = serve(move |mut socket, _| {
        socket.write_all(HEAD.as_bytes()).unwrap();
        report_disconnect(socket, &gone);
    });
    let runtime = NativeRuntime::new();
    let stream = chat(&runtime, url);
    assert!(wait_for(Duration::from_millis(200), stream.next()).is_none());
    runtime.shutdown();
    assert_eq!(next(&stream).unwrap_err(), LlmStreamError::Stopped);
    disconnected.recv_timeout(LONG).expect("the request ended");
}

#[cfg(unix)]
mod mcp {
    use super::*;
    use aive_ffi::async_runtime::{McpServerError, NativeMcpServer};
    use std::path::Path;

    fn start(runtime: &NativeRuntime, dir: &Path, script: &str) -> Arc<NativeMcpServer> {
        let file = dir.join("server.sh");
        std::fs::write(&file, script).unwrap();
        let path = std::env::var("PATH").unwrap();
        runtime
            .start_mcp_server(
                vec!["sh".into(), file.to_string_lossy().into_owned()],
                Some(dir.to_string_lossy().into_owned()),
                HashMap::from([
                    ("PATH".to_string(), path),
                    ("ONLY".to_string(), "this".to_string()),
                ]),
            )
            .unwrap()
    }

    fn alive(pid: i32) -> bool {
        std::fs::read_to_string(format!("/proc/{pid}/stat"))
            .map(|s| s.rsplit(") ").next().is_some_and(|r| !r.starts_with('Z')))
            .unwrap_or(false)
    }

    fn until(what: &str, mut holds: impl FnMut() -> bool) {
        let deadline = Instant::now() + LONG;
        while !holds() {
            assert!(Instant::now() < deadline, "never: {what}");
            thread::sleep(Duration::from_millis(20));
        }
    }

    /// A server that starts a child of its own, in `dir`, and the child's pid.
    fn with_child(runtime: &NativeRuntime, dir: &Path) -> (Arc<NativeMcpServer>, i32) {
        let server = start(runtime, dir, "sleep 60 &\necho $! > pid\nread l\nwait\n");
        let mut pid = 0;
        until("the child's pid", || {
            pid = std::fs::read_to_string(dir.join("pid"))
                .ok()
                .and_then(|p| p.trim().parse().ok())
                .unwrap_or(0);
            pid != 0
        });
        assert!(alive(pid));
        (server, pid)
    }

    #[test]
    fn a_request_is_answered_and_a_notification_is_not() {
        let dir = tempfile::tempdir().unwrap();
        let runtime = NativeRuntime::new();
        let server = start(
            &runtime,
            dir.path(),
            "read a\nread b\nprintf '{\"id\":1,\"result\":\"%s %s\"}\\n' \"$ONLY\" \"$HOME\"\nread c\n",
        );
        let say = |m: &str| wait_for(LONG, server.exchange(m.as_bytes().to_vec())).unwrap();
        assert_eq!(say(r#"{"method":"note"}"#), Ok(None));
        assert_eq!(
            say(r#"{"id":1,"method":"ask"}"#),
            Ok(Some(r#"{"id":1,"result":"this "}"#.into()))
        );
        wait_for(LONG, server.stop()).unwrap();
        assert!(matches!(
            say(r#"{"id":2,"method":"ask"}"#),
            Err(McpServerError::Failed { .. })
        ));
        assert!(runtime
            .start_mcp_server(vec!["/no/such/server".into()], None, HashMap::new())
            .is_err());
    }

    #[test]
    fn a_stop_whose_caller_gives_up_still_ends_everything() {
        let dir = tempfile::tempdir().unwrap();
        let runtime = NativeRuntime::new();
        let (server, pid) = with_child(&runtime, dir.path());
        let _ = wait_for(Duration::from_millis(1), server.stop());
        until("the child ended", || !alive(pid));
    }

    #[test]
    fn releasing_a_server_kills_everything_it_started() {
        let dir = tempfile::tempdir().unwrap();
        let runtime = NativeRuntime::new();
        let (server, pid) = with_child(&runtime, dir.path());
        drop(server);
        until("the child ended", || !alive(pid));
    }

    #[test]
    fn shutting_down_ends_the_servers_still_held() {
        let dir = tempfile::tempdir().unwrap();
        let runtime = NativeRuntime::new();
        let (server, pid) = with_child(&runtime, dir.path());
        runtime.shutdown();
        until("the child ended", || !alive(pid));
        assert!(wait_for(LONG, server.exchange(br#"{"id":1}"#.to_vec()))
            .unwrap()
            .is_err());
    }
}

#[cfg(unix)]
mod lines {
    use super::*;
    use aive_ffi::async_runtime::{LineProcessError, LineProcessStep, NativeLineProcess};

    fn start(runtime: &NativeRuntime, script: &str) -> Arc<NativeLineProcess> {
        runtime
            .start_line_process(
                vec!["sh".into(), "-c".into(), script.into()],
                "/".into(),
                HashMap::from([("PATH".to_string(), std::env::var("PATH").unwrap())]),
                Some(b"asked".to_vec()),
                20_000,
            )
            .unwrap()
    }

    fn next(process: &NativeLineProcess) -> Result<LineProcessStep, LineProcessError> {
        wait_for(LONG, process.next()).expect("a step in time")
    }

    #[test]
    fn lines_arrive_and_then_the_end() {
        let runtime = NativeRuntime::new();
        let process = start(&runtime, "cat; echo; pwd; exit 4");
        let mut lines = Vec::new();
        let end = loop {
            match next(&process).unwrap() {
                LineProcessStep::Lines { lines: more } => lines.extend(more),
                end => break end,
            }
        };
        assert_eq!(lines, ["asked", "/"]);
        assert_eq!(
            end,
            LineProcessStep::Ended {
                exit_code: 4,
                timed_out: false,
                stderr_tail: String::new()
            }
        );
        assert_eq!(next(&process), Err(LineProcessError::Stopped));
    }

    #[test]
    fn a_stopped_program_and_a_stopped_runtime_say_so() {
        let runtime = NativeRuntime::new();
        let process = start(&runtime, "sleep 60");
        assert!(wait_for(Duration::from_millis(100), process.next()).is_none());
        wait_for(LONG, process.stop()).unwrap();
        assert_eq!(next(&process), Err(LineProcessError::Stopped));
        let process = start(&runtime, "sleep 60");
        runtime.shutdown();
        assert_eq!(next(&process), Err(LineProcessError::Stopped));
    }

    #[test]
    fn a_program_that_cannot_start_says_why() {
        let runtime = NativeRuntime::new();
        let missing = vec!["/no/such/program".to_string()];
        let refused = runtime.start_line_process(missing, "/".into(), HashMap::new(), None, 1_000);
        assert!(matches!(refused, Err(LineProcessError::NotStarted { .. })));
    }
}

mod mcp_over_http {
    use super::*;
    use aive_ffi::async_runtime::McpServerError;

    const PING: &[u8] = br#"{"jsonrpc":"2.0","id":1,"method":"ping"}"#;

    #[test]
    fn an_answer_arrives_and_giving_up_closes_the_connection() {
        let runtime = NativeRuntime::new();
        let answer = r#"{"jsonrpc":"2.0","id":1,"result":{}}"#;
        let url = serve(move |mut socket, _| {
            let event = format!("{HEAD}data: {answer}\n\n");
            socket.write_all(event.as_bytes()).unwrap();
        });
        let sent = runtime.post_mcp(url, HashMap::new(), PING.to_vec(), Some(1), 1_000);
        let reply = wait_for(LONG, sent).unwrap().unwrap();
        assert_eq!(
            (reply.status, reply.message.as_deref()),
            (200, Some(answer))
        );

        let (left, gone) = mpsc::channel();
        let url = serve(move |mut socket, _| {
            let _ = socket.read(&mut [0u8; 1]);
            left.send(()).unwrap();
        });
        let sent = runtime.post_mcp(url, HashMap::new(), PING.to_vec(), Some(1), 1_000);
        assert!(wait_for(Duration::from_millis(300), sent).is_none());
        gone.recv_timeout(LONG).unwrap();
    }

    #[test]
    fn a_server_that_is_not_there_and_a_stopped_runtime_are_failures() {
        let runtime = NativeRuntime::new();
        let free = TcpListener::bind("127.0.0.1:0").unwrap();
        let url = format!("http://{}/mcp", free.local_addr().unwrap());
        drop(free);
        let send = || {
            let sent = runtime.post_mcp(url.clone(), HashMap::new(), PING.to_vec(), Some(1), 1_000);
            wait_for(LONG, sent).unwrap().unwrap_err()
        };
        assert!(matches!(send(), McpServerError::Failed { .. }));
        runtime.shutdown();
        assert_eq!(send(), McpServerError::Stopped);
    }
}
