//! `stream_chat` against a local fake SSE server (plain HTTP on 127.0.0.1; no
//! live provider is contacted). The TLS client is built once to prove it
//! constructs; the fake server needs no TLS.

use aive_core::{Event, Input, NodeId};
use aive_runtime::llm::{
    build_client, cooldown_millis, stream_chat, ChatRequest, ErrorKind, LlmChunk, StreamLimits,
};
use aive_runtime::stream_failure_input;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::Duration;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio::sync::mpsc;

/// One scripted HTTP response: raw header+body pieces with a pause after each.
#[derive(Clone)]
struct Script {
    pieces: Vec<(Vec<u8>, u64)>,
    /// Keep the socket open after the pieces (to test cancellation).
    hang: bool,
}

struct Fake {
    url: String,
    requests: Arc<AtomicUsize>,
    /// Counts connections the server saw the client close while it was still sending.
    disconnects: Arc<AtomicUsize>,
}

fn response(status: &str, headers: &str, body: &str) -> Script {
    let head = format!(
        "HTTP/1.1 {status}\r\n{headers}Content-Length: {}\r\nConnection: close\r\n\r\n",
        body.len()
    );
    Script {
        pieces: vec![(head.into_bytes(), 0), (body.as_bytes().to_vec(), 0)],
        hang: false,
    }
}

fn sse(chunks: &[&str]) -> Script {
    let mut pieces = vec![(
        b"HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n".to_vec(),
        0,
    )];
    for c in chunks {
        pieces.push((c.as_bytes().to_vec(), 5));
    }
    Script {
        pieces,
        hang: false,
    }
}

async fn serve(scripts: Vec<Script>) -> Fake {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!(
        "http://{}/v1/chat/completions",
        listener.local_addr().unwrap()
    );
    let requests = Arc::new(AtomicUsize::new(0));
    let disconnects = Arc::new(AtomicUsize::new(0));
    let (r, d) = (requests.clone(), disconnects.clone());
    tokio::spawn(async move {
        let mut i = 0;
        loop {
            let Ok((mut sock, _)) = listener.accept().await else {
                return;
            };
            let script = scripts[i.min(scripts.len() - 1)].clone();
            i += 1;
            r.fetch_add(1, Ordering::SeqCst);
            let d = d.clone();
            tokio::spawn(async move {
                let mut buf = vec![0u8; 8192];
                let mut seen = Vec::new();
                while !seen.windows(4).any(|w| w == b"\r\n\r\n") {
                    match sock.read(&mut buf).await {
                        Ok(0) | Err(_) => return,
                        Ok(n) => seen.extend_from_slice(&buf[..n]),
                    }
                }
                // Drain the small request body without blocking on it.
                tokio::time::sleep(Duration::from_millis(20)).await;
                for (bytes, pause) in &script.pieces {
                    if sock.write_all(bytes).await.is_err() {
                        d.fetch_add(1, Ordering::SeqCst);
                        return;
                    }
                    let _ = sock.flush().await;
                    tokio::time::sleep(Duration::from_millis(*pause)).await;
                }
                if script.hang {
                    // Waits for the client to go away: a read returns 0 or an error.
                    loop {
                        match sock.read(&mut buf).await {
                            Ok(0) | Err(_) => {
                                d.fetch_add(1, Ordering::SeqCst);
                                return;
                            }
                            Ok(_) => {}
                        }
                    }
                }
            });
        }
    });
    Fake {
        url,
        requests,
        disconnects,
    }
}

fn request(url: &str) -> ChatRequest {
    ChatRequest {
        url: url.into(),
        api_key: Some("k".into()),
        headers: vec![],
        body: serde_json::json!({"model":"m","messages":[{"role":"user","content":"hi"}],"stream":true})
            .to_string()
            .into_bytes(),
    }
}

fn client() -> reqwest::Client {
    build_client().unwrap()
}

fn fast() -> StreamLimits {
    StreamLimits {
        gateway_backoff_ms: 10,
        ..StreamLimits::default()
    }
}

const DONE: &str = "data: [DONE]\n\n";

#[test]
fn the_rustls_client_builds_with_the_pure_rust_provider() {
    build_client().unwrap();
}

#[tokio::test]
async fn a_stream_arriving_in_awkward_pieces_becomes_ordered_typed_chunks() {
    let fake = serve(vec![sse(&[
        "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"th",
        "ink\"}}]}\n\ndata: {\"choices\":[{\"delta\":{\"content\":\"Hel\"}}]}\n",
        "\ndata: {\"choices\":[{\"delta\":{\"content\":\"lo <think>x</th\"}}]}\n\n",
        "data: {\"choices\":[{\"delta\":{\"content\":\"ink>!\"},\"finish_reason\":\"stop\"}]}\n\n",
        "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":4}}\n\n",
        DONE,
    ])])
    .await;
    let (tx, mut rx) = mpsc::channel(64);
    let result = stream_chat(&client(), &request(&fake.url), &fast(), &tx)
        .await
        .unwrap();
    drop(tx);
    let mut got = Vec::new();
    while let Some(c) = rx.recv().await {
        got.push(c);
    }
    assert_eq!(got[0], LlmChunk::Thinking("think".into()));
    assert_eq!(result.text, "Hello !");
    assert_eq!(result.thinking.as_deref(), Some("thinkx"));
    assert_eq!(result.usage.prompt_tokens, Some(3));
    assert_eq!(result.usage.completion_tokens, Some(4));
}

#[tokio::test]
async fn a_429_with_retry_after_is_classified_and_carries_the_wait() {
    let fake = serve(vec![response(
        "429 Too Many Requests",
        "Retry-After: 7\r\n",
        "slow down!!",
    )])
    .await;
    let (tx, _rx) = mpsc::channel(4);
    let e = stream_chat(&client(), &request(&fake.url), &fast(), &tx)
        .await
        .unwrap_err();
    assert_eq!(e.kind, ErrorKind::RateLimited);
    assert_eq!(e.status, Some(429));
    assert_eq!(e.retry_after_millis, Some(7_000));
    assert!(
        e.message.contains("(retry-after 7s)") && e.message.contains("slow down"),
        "{}",
        e.message
    );
    // The cooldown (which sees only the message) stretches to the ask, never past an hour.
    assert_eq!(cooldown_millis(e.kind, Some(&e.message), 0.0), 60_000);
    assert_eq!(
        fake.requests.load(Ordering::SeqCst),
        1,
        "a 429 is not retried here; failover decides"
    );
}

#[tokio::test]
async fn a_huge_retry_after_is_capped_at_five_minutes() {
    let fake = serve(vec![response(
        "503 Service Unavailable",
        "Retry-After: 86400\r\n",
        "",
    )])
    .await;
    let (tx, _rx) = mpsc::channel(4);
    let e = stream_chat(&client(), &request(&fake.url), &fast(), &tx)
        .await
        .unwrap_err();
    assert_eq!(e.kind, ErrorKind::ServerError);
    assert_eq!(e.retry_after_millis, Some(300_000));
    assert_eq!(cooldown_millis(e.kind, Some(&e.message), 0.0), 3_600_000);
}

#[tokio::test]
async fn an_http_date_retry_after_is_ignored() {
    let fake = serve(vec![response(
        "429 Too Many Requests",
        "Retry-After: Wed, 21 Oct 2026 07:28:00 GMT\r\n",
        "",
    )])
    .await;
    let (tx, _rx) = mpsc::channel(4);
    let e = stream_chat(&client(), &request(&fake.url), &fast(), &tx)
        .await
        .unwrap_err();
    assert_eq!(e.retry_after_millis, None);
}

#[tokio::test]
async fn the_gateway_hiccup_is_retried_twice_and_then_succeeds() {
    let hiccup = response(
        "400 Bad Request",
        "",
        "{\"error\":\"Provider returned error\"}",
    );
    let ok = sse(&[
        "data: {\"choices\":[{\"delta\":{\"content\":\"ok\"},\"finish_reason\":\"stop\"}]}\n\n",
        DONE,
    ]);
    let fake = serve(vec![hiccup.clone(), hiccup, ok]).await;
    let (tx, _rx) = mpsc::channel(8);
    let r = stream_chat(&client(), &request(&fake.url), &fast(), &tx)
        .await
        .unwrap();
    assert_eq!(r.text, "ok");
    assert_eq!(fake.requests.load(Ordering::SeqCst), 3);
}

#[tokio::test]
async fn a_third_hiccup_is_final_and_other_400s_are_never_retried() {
    let hiccup = response(
        "400 Bad Request",
        "",
        "{\"error\":\"Provider returned error\"}",
    );
    let fake = serve(vec![hiccup]).await;
    let (tx, _rx) = mpsc::channel(4);
    let e = stream_chat(&client(), &request(&fake.url), &fast(), &tx)
        .await
        .unwrap_err();
    assert_eq!(
        fake.requests.load(Ordering::SeqCst),
        3,
        "one try plus two retries"
    );
    assert_eq!(e.kind, ErrorKind::BadRequest);

    let plain = serve(vec![response("400 Bad Request", "", "invalid body")]).await;
    let e = stream_chat(&client(), &request(&plain.url), &fast(), &tx)
        .await
        .unwrap_err();
    assert_eq!(plain.requests.load(Ordering::SeqCst), 1);
    assert_eq!(e.kind, ErrorKind::BadRequest);
}

#[tokio::test]
async fn a_stream_cut_off_before_its_terminal_event_is_an_error_not_an_answer() {
    let fake = serve(vec![sse(&[
        "data: {\"choices\":[{\"delta\":{\"content\":\"partial\"}}]}\n\n",
    ])])
    .await;
    let (tx, _rx) = mpsc::channel(8);
    let e = stream_chat(&client(), &request(&fake.url), &fast(), &tx)
        .await
        .unwrap_err();
    assert!(e.message.contains("output is incomplete"), "{}", e.message);
}

#[tokio::test]
async fn finish_reason_length_is_output_too_long() {
    let fake = serve(vec![sse(&[
        "data: {\"choices\":[{\"delta\":{\"content\":\"x\"},\"finish_reason\":\"length\"}]}\n\n",
        DONE,
    ])])
    .await;
    let (tx, _rx) = mpsc::channel(8);
    let e = stream_chat(&client(), &request(&fake.url), &fast(), &tx)
        .await
        .unwrap_err();
    assert_eq!(e.kind, ErrorKind::OutputTooLong);
    assert!(aive_runtime::llm::should_fail_over(e.kind));
}

#[tokio::test]
async fn an_endless_line_is_stopped_by_the_cap() {
    let long = format!("data: {}\n\n", "a".repeat(5000));
    let fake = serve(vec![sse(&[&long])]).await;
    let (tx, _rx) = mpsc::channel(8);
    let limits = StreamLimits {
        max_line_bytes: 1024,
        ..fast()
    };
    let e = stream_chat(&client(), &request(&fake.url), &limits, &tx)
        .await
        .unwrap_err();
    assert!(e.message.contains("line cap"), "{}", e.message);
}

#[tokio::test]
async fn dropping_the_future_closes_the_connection() {
    let mut script = sse(&["data: {\"choices\":[{\"delta\":{\"content\":\"a\"}}]}\n\n"]);
    script.hang = true;
    let fake = serve(vec![script]).await;
    let (tx, mut rx) = mpsc::channel(8);
    let c = client();
    let req = request(&fake.url);
    let limits = fast();
    let outcome = tokio::time::timeout(
        Duration::from_millis(400),
        stream_chat(&c, &req, &limits, &tx),
    )
    .await;
    assert!(
        outcome.is_err(),
        "the stream never ends, so the timeout drops it"
    );
    assert_eq!(
        rx.recv().await,
        Some(LlmChunk::Text("a".into())),
        "chunks sent before the drop arrived"
    );
    for _ in 0..40 {
        if fake.disconnects.load(Ordering::SeqCst) == 1 {
            return;
        }
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
    panic!("the server never saw the client disconnect");
}

#[tokio::test]
async fn a_closed_receiver_cancels_the_stream() {
    let fake = serve(vec![sse(&[
        "data: {\"choices\":[{\"delta\":{\"content\":\"a\"}}]}\n\n",
        DONE,
    ])])
    .await;
    let (tx, rx) = mpsc::channel(1);
    drop(rx);
    let e = stream_chat(&client(), &request(&fake.url), &fast(), &tx)
        .await
        .unwrap_err();
    assert!(e.message.contains("cancelled"), "{}", e.message);
}

#[tokio::test]
async fn nothing_listening_is_offline() {
    let port = {
        let l = TcpListener::bind("127.0.0.1:0").await.unwrap();
        l.local_addr().unwrap().port()
    };
    let (tx, _rx) = mpsc::channel(4);
    let e = stream_chat(
        &client(),
        &request(&format!("http://127.0.0.1:{port}/x")),
        &fast(),
        &tx,
    )
    .await
    .unwrap_err();
    assert_eq!(e.kind, ErrorKind::Offline, "{}", e.message);
}

#[tokio::test]
async fn failures_become_generation_carrying_trust_drift_only_when_another_provider_could_help() {
    let node = NodeId {
        index: 3,
        generation: 2,
    };
    let fake = serve(vec![response("429 Too Many Requests", "", "")]).await;
    let (tx, _rx) = mpsc::channel(4);
    let e = stream_chat(&client(), &request(&fake.url), &fast(), &tx)
        .await
        .unwrap_err();
    assert_eq!(
        stream_failure_input(node, &e, -0.2),
        Some(Input::Event(Event::InjectTrustDrift {
            target: node,
            delta: -0.2
        }))
    );
    let bad = serve(vec![response("400 Bad Request", "", "nope")]).await;
    let e = stream_chat(&client(), &request(&bad.url), &fast(), &tx)
        .await
        .unwrap_err();
    assert_eq!(stream_failure_input(node, &e, -0.2), None);
}

#[tokio::test]
async fn an_anthropic_stream_with_named_events_over_the_wire() {
    use aive_runtime::llm::{anthropic_request, stream_with, AnthropicDecoder};
    let ev = |name: &str, data: &str| format!("event: {name}\ndata: {data}\n\n");
    let pieces = [
        ev(
            "message_start",
            r#"{"type":"message_start","message":{"usage":{"input_tokens":4}}}"#,
        ),
        ev(
            "content_block_delta",
            r#"{"type":"content_block_delta","delta":{"type":"text_delta","text":"wire"}}"#,
        ),
        ev(
            "message_delta",
            r#"{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":2}}"#,
        ),
        ev("message_stop", r#"{"type":"message_stop"}"#),
    ];
    let refs: Vec<&str> = pieces.iter().map(String::as_str).collect();
    let fake = serve(vec![sse(&refs)]).await;
    let mut req = anthropic_request(
        &fake.url.replace("/chat/completions", ""),
        "key",
        serde_json::json!({"stream":true}),
    );
    req.url = fake.url.clone();
    let (tx, mut rx) = mpsc::channel(8);
    let r = stream_with(
        &client(),
        &req,
        &fast(),
        &tx,
        Box::new(AnthropicDecoder::new(1000)),
    )
    .await
    .unwrap();
    assert_eq!(r.text, "wire");
    assert_eq!(rx.recv().await, Some(LlmChunk::Text("wire".into())));
    assert_eq!(r.usage.completion_tokens, Some(2));
}

#[tokio::test]
async fn an_error_body_that_echoes_a_credential_never_reaches_the_message() {
    let echo = "Authorization: Bearer abc123def456ghi789 and api_key=sekrit-value-99 rejected";
    let fake = serve(vec![response("401 Unauthorized", "", echo)]).await;
    let (tx, _rx) = mpsc::channel(4);
    let e = stream_chat(&client(), &request(&fake.url), &fast(), &tx)
        .await
        .unwrap_err();
    assert_eq!(e.kind, ErrorKind::KeyRejected);
    for secret in ["abc123def456ghi789", "sekrit-value-99"] {
        assert!(!e.message.contains(secret), "{}", e.message);
    }
    assert!(e.message.contains("Bearer [redacted]"), "{}", e.message);
}

/// A server that answers once with `response` and hands back the head of the request it got.
async fn capture(response: &'static str) -> (String, tokio::sync::oneshot::Receiver<String>) {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("http://{}/v1/x", listener.local_addr().unwrap());
    let (tx, rx) = tokio::sync::oneshot::channel();
    tokio::spawn(async move {
        let (mut sock, _) = listener.accept().await.unwrap();
        let mut seen = Vec::new();
        let mut buf = [0u8; 4096];
        while !seen.windows(4).any(|w| w == b"\r\n\r\n") {
            let n = sock.read(&mut buf).await.unwrap();
            seen.extend_from_slice(&buf[..n]);
        }
        tokio::time::sleep(Duration::from_millis(20)).await;
        sock.write_all(response.as_bytes()).await.unwrap();
        let _ = tx.send(String::from_utf8_lossy(&seen).into_owned());
    });
    (url, rx)
}

#[tokio::test]
async fn a_redirect_is_a_refusal_and_the_key_goes_nowhere_else() {
    let elsewhere = serve(vec![sse(&[DONE])]).await;
    let location = format!("Location: {}\r\n", elsewhere.url);
    let fake = serve(vec![response("302 Found", &location, "")]).await;
    let (tx, _rx) = mpsc::channel(4);
    let e = stream_chat(&client(), &request(&fake.url), &fast(), &tx)
        .await
        .unwrap_err();
    assert_eq!(e.status, Some(302));
    assert_eq!(elsewhere.requests.load(Ordering::SeqCst), 0);
}

#[tokio::test]
async fn the_callers_headers_are_sent_and_replace_the_defaults() {
    let (url, head) = capture("HTTP/1.1 500 Oops\r\nContent-Length: 0\r\n\r\n").await;
    let mut req = request(&url);
    req.api_key = None;
    req.headers = vec![
        ("Authorization".into(), "Bearer mine".into()),
        ("Accept".into(), "application/json".into()),
        ("X-Title".into(), "The Aive".into()),
    ];
    let (tx, _rx) = mpsc::channel(4);
    let _ = stream_chat(&client(), &req, &fast(), &tx).await;
    let head = head.await.unwrap().to_ascii_lowercase();
    assert!(head.contains("authorization: bearer mine"), "{head}");
    assert!(head.contains("x-title: the aive"), "{head}");
    assert_eq!(head.matches("accept:").count(), 1, "{head}");
}

#[tokio::test]
async fn the_requests_own_key_is_masked_whatever_its_shape_and_never_debugged() {
    // Shaped like nothing the redactor knows, so only the request itself can name it.
    let key = "plainwords-and-more";
    let fake = serve(vec![
        response(
            "401 Unauthorized",
            "",
            "no such caller: plainwords-and-more",
        ),
        sse(&["data: {\"error\":{\"message\":\"bad plainwords-and-more\"}}\n\n"]),
    ])
    .await;
    let mut req = request(&fake.url);
    req.api_key = None;
    req.headers = vec![("x-api-key".into(), key.into())];
    let (tx, _rx) = mpsc::channel(4);
    for _ in 0..2 {
        let e = stream_chat(&client(), &req, &fast(), &tx)
            .await
            .unwrap_err();
        assert!(!format!("{e:?}").contains(key), "{e:?}");
        assert!(e.message.contains("[redacted]"), "{}", e.message);
    }
    req.api_key = Some(key.into());
    assert!(!format!("{req:?}").contains(key), "{req:?}");
}

#[tokio::test]
async fn a_key_that_cannot_be_a_header_is_refused_without_being_quoted() {
    let mut req = request("http://127.0.0.1:9/x");
    req.api_key = Some("secret-with-a\nbreak".into());
    let (tx, _rx) = mpsc::channel(4);
    let e = stream_chat(&client(), &req, &fast(), &tx)
        .await
        .unwrap_err();
    assert!(e.message.contains("authorization"), "{}", e.message);
    assert!(!e.message.contains("secret-with"), "{}", e.message);
}

#[tokio::test]
async fn a_stream_past_its_total_time_is_timed_out() {
    let mut script = sse(&["data: {\"choices\":[{\"delta\":{\"content\":\"a\"}}]}\n\n"]);
    script.hang = true;
    let fake = serve(vec![script]).await;
    let (tx, _rx) = mpsc::channel(4);
    let limits = StreamLimits {
        total_timeout: Duration::from_millis(200),
        ..fast()
    };
    let e = stream_chat(&client(), &request(&fake.url), &limits, &tx)
        .await
        .unwrap_err();
    assert_eq!((e.kind, e.transport), (ErrorKind::TimedOut, true), "{e}");
}
