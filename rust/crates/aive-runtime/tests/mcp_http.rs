//! `mcp::post` against a scripted server on this machine (plain HTTP; no real server is contacted).

use aive_runtime::llm::build_client;
use aive_runtime::mcp::{post, McpPost, McpProtocolError, McpReply};
use std::time::Duration;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio::task::JoinHandle;

const BODY: &str = r#"{"jsonrpc":"2.0","id":7,"method":"ping"}"#;

/// Serves one request with `answer`, then waits for the client to leave; gives the request as sent.
async fn serve(answer: String) -> (String, JoinHandle<String>) {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("http://{}/mcp", listener.local_addr().unwrap());
    let seen = tokio::spawn(async move {
        let (mut socket, _) = listener.accept().await.unwrap();
        let mut request = Vec::new();
        let mut buffer = [0; 4096];
        while !request.ends_with(BODY.as_bytes()) {
            let n = socket.read(&mut buffer).await.unwrap();
            assert!(n > 0, "the request ended early");
            request.extend_from_slice(&buffer[..n]);
        }
        socket.write_all(answer.as_bytes()).await.unwrap();
        while matches!(socket.read(&mut buffer).await, Ok(n) if n > 0) {}
        String::from_utf8(request).unwrap()
    });
    (url, seen)
}

fn reply(status: &str, kind: &str, body: &str) -> String {
    let length = body.len();
    format!("HTTP/1.1 {status}\r\nContent-Type: {kind}\r\nMcp-Session-Id: s-1\r\nContent-Length: {length}\r\nConnection: close\r\n\r\n{body}")
}

fn message(url: String, id: Option<i64>, max_response_bytes: usize) -> McpPost {
    McpPost {
        url,
        headers: vec![("Authorization".into(), "Bearer hidden-token".into())],
        body: BODY.into(),
        id,
        max_response_bytes,
    }
}

async fn send(answer: String, id: Option<i64>, max: usize) -> Result<McpReply, McpProtocolError> {
    let (url, _server) = serve(answer).await;
    let client = build_client().unwrap();
    let sent = post(&client, message(url, id, max));
    tokio::time::timeout(Duration::from_secs(20), sent)
        .await
        .expect("an answer in time")
}

#[tokio::test]
async fn a_json_answer_arrives_as_written_with_its_session() {
    let body = r#"{"jsonrpc":"2.0","id":7,"result":{"n":1.0}}"#;
    let (url, server) = serve(reply("200 OK", "application/json", body)).await;
    let got = post(&build_client().unwrap(), message(url, Some(7), 1000)).await;
    assert_eq!(
        got.unwrap(),
        McpReply {
            status: 200,
            session_id: Some("s-1".into()),
            message: Some(body.into())
        }
    );
    let request = server.await.unwrap().to_lowercase();
    assert!(request.contains("authorization: bearer hidden-token"));
    assert!(request.contains("accept: application/json, text/event-stream"));
}

#[tokio::test]
async fn the_response_is_taken_from_a_stream_that_stays_open() {
    let note = r#"{"jsonrpc":"2.0","method":"notifications/progress","params":{}}"#;
    let other = r#"{"jsonrpc":"2.0","id":8,"result":{}}"#;
    let neither = r#"{"jsonrpc":"2.0","id":7}"#;
    let answer = r#"{"jsonrpc":"2.0","id":"7","error":{"code":1,"message":"no"}}"#;
    let stream = format!("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream; charset=utf-8\r\n\r\n: hi\n\ndata: {note}\n\ndata: {other}\n\ndata: {neither}\n\ndata: {answer}\n\n");
    let got = send(stream, Some(7), 4000).await.unwrap();
    assert_eq!(got.message.as_deref(), Some(answer));
}

#[tokio::test]
async fn a_stream_without_the_response_is_a_failure() {
    let body = "data: {\"jsonrpc\":\"2.0\",\"id\":8,\"result\":{}}\n\n";
    let got = send(reply("200 OK", "text/event-stream", body), Some(7), 4000).await;
    assert!(got.unwrap_err().0.contains("without answering"));
}

#[tokio::test]
async fn a_refusal_is_a_reply_and_a_notification_has_no_message() {
    let got = send(reply("404 Not Found", "text/plain", "gone"), Some(7), 1000).await;
    let got = got.unwrap();
    assert_eq!((got.status, got.message.as_deref()), (404, Some("gone")));
    let got = send(reply("200 OK", "application/json", "{}"), None, 1000).await;
    assert_eq!(got.unwrap().message, None);
    let got = send(reply("202 Accepted", "application/json", ""), Some(7), 1000).await;
    assert_eq!(got.unwrap().message, None);
}

#[tokio::test]
async fn a_redirect_is_not_followed() {
    let moved = "HTTP/1.1 307 Temporary Redirect\r\nLocation: http://127.0.0.1:1/\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
    assert_eq!(send(moved.into(), Some(7), 1000).await.unwrap().status, 307);
}

#[tokio::test]
async fn a_reply_over_the_cap_is_refused_however_it_arrives() {
    let big = "€".repeat(60);
    for answer in [
        reply("200 OK", "application/json", &big),
        format!("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\n\r\n{big}"),
        format!("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\ndata: {big}"),
    ] {
        let got = send(answer, Some(7), 100).await;
        assert!(got.unwrap_err().0.contains("too large"));
    }
}

#[test]
fn a_message_never_prints_its_token() {
    let shown = format!("{:?}", message("http://127.0.0.1/".into(), None, 1));
    assert!(shown.contains("Authorization") && !shown.contains("hidden-token"));
}
