//! `McpServer` against a stand-in for the app's control API on this machine.

use aive_runtime::mcp::{ControlClient, McpServer};
use serde_json::{json, Value};
use std::path::Path;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio::sync::mpsc;

/// Answers every request with `status` and `body`; gives each request's text.
async fn app(
    status: &'static str,
    body: &'static str,
) -> (String, mpsc::UnboundedReceiver<String>) {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("http://{}", listener.local_addr().unwrap());
    let (seen, requests) = mpsc::unbounded_channel();
    tokio::spawn(async move {
        while let Ok((mut socket, _)) = listener.accept().await {
            let mut request = Vec::new();
            let mut byte = [0];
            while !request.ends_with(b"\r\n\r\n") && socket.read_exact(&mut byte).await.is_ok() {
                request.push(byte[0]);
            }
            let mut text = String::from_utf8(request).unwrap();
            let length = text
                .to_lowercase()
                .lines()
                .find_map(|line| line.strip_prefix("content-length:")?.trim().parse().ok())
                .unwrap_or(0);
            let mut sent = vec![0; length];
            socket.read_exact(&mut sent).await.unwrap();
            text.push_str(std::str::from_utf8(&sent).unwrap());
            let _ = seen.send(text);
            let length = body.len();
            let reply = format!(
                "HTTP/1.1 {status}\r\nContent-Length: {length}\r\nConnection: close\r\n\r\n{body}"
            );
            let _ = socket.write_all(reply.as_bytes()).await;
        }
    });
    (url, requests)
}

fn server(url: &str) -> McpServer {
    let env = |name: &str| match name {
        "AIVE_CONTROL_URL" => Some(url.to_owned()),
        "AIVE_CONTROL_TOKEN" => Some("tok-hidden".to_owned()),
        _ => None,
    };
    McpServer::new(
        ControlClient::find(env, Path::new("/nowhere")).unwrap(),
        "9",
    )
}

async fn ask(server: &McpServer, method: &str, params: Value) -> Value {
    let message = json!({"jsonrpc": "2.0", "id": 5, "method": method, "params": params});
    let reply = server.handle(&message.to_string()).await.unwrap();
    assert!(!reply.contains('\n'), "a reply is one line");
    let reply: Value = serde_json::from_str(&reply).unwrap();
    assert_eq!(reply["id"], 5);
    reply
}

#[tokio::test]
async fn it_introduces_itself_and_lists_what_it_has() {
    let server = server("http://127.0.0.1:1");
    let hello = ask(
        &server,
        "initialize",
        json!({"protocolVersion": "2024-11-05"}),
    )
    .await;
    assert_eq!(hello["result"]["protocolVersion"], "2024-11-05");
    assert_eq!(hello["result"]["serverInfo"]["version"], "9");
    let hello = ask(&server, "initialize", json!({"protocolVersion": "1"})).await;
    assert_eq!(hello["result"]["protocolVersion"], "2025-06-18");
    let tools = ask(&server, "tools/list", json!({})).await;
    let tools = tools["result"]["tools"].as_array().unwrap().clone();
    let stop = tools.iter().find(|t| t["name"] == "aive_stop_run").unwrap();
    assert_eq!(stop["annotations"]["destructiveHint"], true);
    assert_eq!(stop["inputSchema"]["required"], json!(["id"]));
    let resources = ask(&server, "resources/list", json!({})).await;
    assert_eq!(resources["result"]["resources"][0]["uri"], "aive://status");
    let templates = ask(&server, "resources/templates/list", json!({})).await;
    assert!(templates["result"]["resourceTemplates"][0]["uriTemplate"].is_string());
    assert_eq!(
        ask(&server, "nope", json!({})).await["error"]["code"],
        -32601
    );
    let note = r#"{"jsonrpc":"2.0","method":"notifications/initialized"}"#;
    assert_eq!(server.handle(note).await, None);
    assert!(server.handle("[1").await.unwrap().contains("-32700"));
}

#[tokio::test]
async fn a_tool_call_is_one_request_with_the_token_in_its_header() {
    let (url, mut requests) = app("200 OK", r#"{"ok":true,"result":{"id":"r2"}}"#).await;
    let server = server(&url);
    let call = json!({"name": "aive_start_run", "arguments": {"hiveId": "h", "objective": "go"}});
    let answer = ask(&server, "tools/call", call).await;
    assert_eq!(answer["result"]["isError"], false);
    assert_eq!(answer["result"]["content"][0]["text"], r#"{"id":"r2"}"#);
    let request = requests.recv().await.unwrap();
    assert!(request.starts_with("POST /control/v1/runs HTTP/1.1\r\n"));
    assert!(request
        .to_lowercase()
        .contains("authorization: bearer tok-hidden\r\n"));
    assert!(request.ends_with(r#"{"hiveId":"h","objective":"go"}"#));
    let read = ask(
        &server,
        "resources/read",
        json!({"uri": "aive://hives/plan"}),
    )
    .await;
    assert_eq!(read["result"]["contents"][0]["text"], r#"{"id":"r2"}"#);
    let request = requests.recv().await.unwrap();
    assert!(request.starts_with("GET /control/v1/hives/plan HTTP/1.1\r\n"));
}

#[tokio::test]
async fn a_refusal_keeps_its_code_and_an_absent_app_is_said_plainly() {
    let refusal = r#"{"ok":false,"error":{"code":"conflict","message":"A run is live"}}"#;
    let (url, _requests) = app("409 Conflict", refusal).await;
    let call = json!({"name": "aive_status"});
    let answer = ask(&server(&url), "tools/call", call.clone()).await;
    assert_eq!(answer["result"]["isError"], true);
    let text = answer["result"]["content"][0]["text"].as_str().unwrap();
    assert!(text.contains("conflict") && text.contains("A run is live"));
    let read = ask(
        &server(&url),
        "resources/read",
        json!({"uri": "aive://status"}),
    )
    .await;
    assert_eq!(read["error"]["message"], "A run is live");

    let free = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let url = format!("http://{}", free.local_addr().unwrap());
    drop(free);
    let answer = ask(&server(&url), "tools/call", call).await;
    let text = answer["result"]["content"][0]["text"].as_str().unwrap();
    assert!(text.contains("app_unreachable") && !text.contains("tok-hidden"));
}
