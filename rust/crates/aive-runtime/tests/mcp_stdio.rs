//! `McpStdioClient` against small `sh` servers. Unix only (the servers are shell).
#![cfg(unix)]

use aive_runtime::mcp::{request, McpStdioClient, StdioConfig};
use serde_json::json;
use std::time::Duration;

/// Writes `script` to its own file (a command may not hold line breaks, as in Kotlin) and runs it with `sh`.
fn sh(script: &str) -> Vec<String> {
    use std::sync::atomic::{AtomicU32, Ordering};
    static N: AtomicU32 = AtomicU32::new(0);
    let path = std::env::temp_dir().join(format!(
        "aive-mcp-server-{}-{}.sh",
        std::process::id(),
        N.fetch_add(1, Ordering::Relaxed)
    ));
    std::fs::write(&path, script).unwrap();
    vec!["sh".into(), path.to_string_lossy().into_owned()]
}

/// Answers every numbered request with `{"ok":true}` and ignores the rest.
const ECHO: &str = r#"while IFS= read -r l; do
  id=$(printf '%s' "$l" | sed -n 's/.*"id":\([0-9]*\).*/\1/p')
  if [ -n "$id" ]; then printf '{"jsonrpc":"2.0","id":%s,"result":{"ok":true}}\n' "$id"; fi
done"#;

fn pid_alive(pid: i32) -> bool {
    std::fs::read_to_string(format!("/proc/{pid}/stat"))
        .map(|s| s.rsplit(") ").next().is_some_and(|r| !r.starts_with('Z')))
        .unwrap_or(false)
}

#[tokio::test]
async fn a_request_gets_its_answer_and_a_notification_gets_none() {
    let c = McpStdioClient::start(&sh(ECHO), StdioConfig::default()).unwrap();
    let a = c
        .exchange(request(7, "tools/list", None))
        .await
        .unwrap()
        .unwrap();
    assert_eq!(a["id"], 7);
    assert_eq!(a["result"]["ok"], true);
    let n = c
        .exchange(aive_runtime::mcp::notification(
            "notifications/initialized",
            None,
        ))
        .await
        .unwrap();
    assert!(n.is_none());
    c.close().await;
}

#[tokio::test]
async fn concurrent_requests_are_matched_by_id() {
    let c = McpStdioClient::start(&sh(ECHO), StdioConfig::default()).unwrap();
    let (a, b, d) = tokio::join!(
        c.exchange(request(1, "a", None)),
        c.exchange(request(2, "b", None)),
        c.exchange(request(3, "c", None)),
    );
    for (v, id) in [(a, 1), (b, 2), (d, 3)] {
        assert_eq!(v.unwrap().unwrap()["id"], id);
    }
    c.close().await;
}

#[tokio::test]
async fn the_servers_stop_fails_the_waiting_call_and_quotes_its_stderr() {
    let c = McpStdioClient::start(
        &sh("read l; echo 'boom: bad config' >&2; exit 1"),
        StdioConfig::default(),
    )
    .unwrap();
    let e = c.exchange(request(1, "x", None)).await.unwrap_err();
    assert_eq!(
        e.0,
        "The MCP server process stopped. Its last output: boom: bad config"
    );
    // Later calls are refused at once with the same reason.
    let again = c.exchange(request(2, "y", None)).await.unwrap_err();
    assert_eq!(again, e);
    c.close().await;
}

#[tokio::test]
async fn an_oversized_line_stops_the_server_and_says_so() {
    let c = McpStdioClient::start(
        &sh("read l; printf 'aaaaaaaaaaaaaaaaaaaa\\n'; sleep 30"),
        StdioConfig {
            max_line_bytes: 8,
            ..StdioConfig::default()
        },
    )
    .unwrap();
    let e = c.exchange(request(1, "x", None)).await.unwrap_err();
    assert_eq!(
        e.0,
        "The MCP server sent a message that is too large; it was stopped"
    );
    c.close().await;
}

#[tokio::test]
async fn pings_are_answered_and_other_server_requests_declined() {
    let c = McpStdioClient::start(
        &sh(r#"read l
printf '{"jsonrpc":"2.0","id":90,"method":"ping"}\n'
printf '{"jsonrpc":"2.0","id":91,"method":"sampling/createMessage"}\n'
read r1; read r2
printf '{"jsonrpc":"2.0","id":1,"result":{"r1":%s,"r2":%s}}\n' "$r1" "$r2"
sleep 5"#),
        StdioConfig::default(),
    )
    .unwrap();
    let a = c.exchange(request(1, "x", None)).await.unwrap().unwrap();
    // Replies may arrive in either order; check each by id.
    let replies = [&a["result"]["r1"], &a["result"]["r2"]];
    let ping = replies.iter().find(|r| r["id"] == 90).unwrap();
    assert_eq!(ping["result"], json!({}));
    let declined = replies.iter().find(|r| r["id"] == 91).unwrap();
    assert_eq!(declined["error"]["code"], -32601);
    assert_eq!(
        declined["error"]["message"],
        "The Aive does not offer this to MCP servers"
    );
    c.close().await;
}

#[tokio::test]
async fn a_call_dropped_before_its_answer_tells_the_server_to_cancel() {
    let dir = std::env::temp_dir().join(format!("aive-mcp-cancel-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let log = dir.join("seen.txt");
    let script = format!(
        "while IFS= read -r l; do printf '%s\\n' \"$l\" >> {}; done",
        log.display()
    );
    let c = McpStdioClient::start(&sh(&script), StdioConfig::default()).unwrap();
    let r = tokio::time::timeout(
        Duration::from_millis(300),
        c.exchange(request(5, "slow", None)),
    )
    .await;
    assert!(r.is_err(), "the server never answers");
    tokio::time::sleep(Duration::from_millis(300)).await;
    let seen = std::fs::read_to_string(&log).unwrap();
    let lines: Vec<&str> = seen.lines().collect();
    assert_eq!(lines.len(), 2, "{seen}");
    let cancel: serde_json::Value = serde_json::from_str(lines[1]).unwrap();
    assert_eq!(cancel["method"], "notifications/cancelled");
    assert_eq!(cancel["params"]["requestId"], 5);
    assert_eq!(
        cancel["params"]["reason"],
        "The Aive stopped waiting for this request"
    );
    assert!(cancel.get("id").is_none());
    c.close().await;
    std::fs::remove_dir_all(&dir).ok();
}

#[tokio::test]
async fn close_kills_the_server_and_what_it_started() {
    let dir = std::env::temp_dir().join(format!("aive-mcp-close-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let pidfile = dir.join("pid");
    let script = format!("sleep 60 & echo $! > {}; read l; wait", pidfile.display());
    let c = McpStdioClient::start(&sh(&script), StdioConfig::default()).unwrap();
    let pid = loop {
        if let Ok(p) = std::fs::read_to_string(&pidfile) {
            if let Ok(p) = p.trim().parse::<i32>() {
                break p;
            }
        }
        tokio::time::sleep(Duration::from_millis(20)).await;
    };
    assert!(pid_alive(pid));
    c.close().await;
    tokio::time::sleep(Duration::from_millis(200)).await;
    assert!(!pid_alive(pid), "grandchild {pid} must be dead");
    std::fs::remove_dir_all(&dir).ok();
}

#[tokio::test]
async fn refused_and_unstartable_commands_fail_at_start() {
    assert!(McpStdioClient::start(&[], StdioConfig::default()).is_err());
    assert!(McpStdioClient::start(&["a\nb".to_string()], StdioConfig::default()).is_err());
    assert!(
        McpStdioClient::start(&["/no/such/server".to_string()], StdioConfig::default()).is_err()
    );
}

/// Waits for `path` to hold a pid and returns it.
async fn pid_in(path: &std::path::Path) -> i32 {
    loop {
        if let Some(pid) = std::fs::read_to_string(path)
            .ok()
            .and_then(|p| p.trim().parse().ok())
        {
            return pid;
        }
        tokio::time::sleep(Duration::from_millis(20)).await;
    }
}

async fn dies(pid: i32) -> bool {
    for _ in 0..100 {
        if !pid_alive(pid) {
            return true;
        }
        tokio::time::sleep(Duration::from_millis(20)).await;
    }
    false
}

fn scratch(name: &str) -> std::path::PathBuf {
    let dir = std::env::temp_dir().join(format!("aive-mcp-{name}-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    dir
}

#[tokio::test]
async fn an_answer_comes_back_as_the_server_wrote_it() {
    // A number no f64 holds, half a surrogate pair and odd spacing: a tree would change them all.
    let answer = r#"{"jsonrpc":"2.0", "id":1,"result":{"n":12345678901234567890123,"t":"\ud83d"}}"#;
    let dir = scratch("raw");
    let file = dir.join("answer");
    std::fs::write(&file, format!("{answer}\n")).unwrap();
    let script = format!("read l; cat {}; read l", file.display());
    let c = McpStdioClient::start(&sh(&script), StdioConfig::default()).unwrap();
    let got = c
        .exchange_text(br#"{"jsonrpc":"2.0","id":1,"method":"x"}"#.to_vec())
        .await
        .unwrap();
    assert_eq!(got.as_deref(), Some(answer));
    assert!(c.exchange_text(b"{\"id\":2,\n}".to_vec()).await.is_err());
    c.close().await;
    std::fs::remove_dir_all(&dir).ok();
}

#[tokio::test]
async fn dropping_the_client_ends_the_server_and_what_it_started() {
    let dir = scratch("drop");
    let pidfile = dir.join("pid");
    let script = format!("sleep 60 & echo $! > {}; read l; wait", pidfile.display());
    let c = McpStdioClient::start(&sh(&script), StdioConfig::default()).unwrap();
    let pid = pid_in(&pidfile).await;
    drop(c);
    assert!(dies(pid).await, "grandchild {pid} must be dead");
    std::fs::remove_dir_all(&dir).ok();
}

#[tokio::test]
async fn a_server_that_ignores_its_input_closing_is_asked_to_end_before_it_is_killed() {
    let dir = scratch("term");
    let (ready, said) = (dir.join("ready"), dir.join("said"));
    let script = format!(
        "trap 'echo bye > {}; exit 0' TERM\necho $$ > {}\nwhile :; do sleep 0.1; done",
        said.display(),
        ready.display()
    );
    let c = McpStdioClient::start(&sh(&script), StdioConfig::default()).unwrap();
    pid_in(&ready).await;
    c.close().await;
    assert_eq!(std::fs::read_to_string(&said).unwrap().trim(), "bye");
    std::fs::remove_dir_all(&dir).ok();
}

#[tokio::test]
async fn close_ends_a_call_whose_message_the_server_never_reads() {
    let c = McpStdioClient::start(&sh("sleep 60"), StdioConfig::default()).unwrap();
    // Far more than a pipe holds, so the write itself is stuck.
    let big = "x".repeat(4_000_000);
    let stuck = c.exchange(request(1, "x", Some(json!({ "big": big }))));
    let (answer, ()) = tokio::time::timeout(Duration::from_secs(20), async {
        tokio::join!(stuck, async {
            tokio::time::sleep(Duration::from_millis(200)).await;
            c.close().await;
        })
    })
    .await
    .expect("close must not wait for the stuck write");
    assert!(answer.is_err());
    assert!(c.exchange(request(2, "y", None)).await.is_err());
    c.close().await;
}

#[tokio::test]
async fn a_call_cancelled_while_it_is_written_still_leaves_whole_lines() {
    let dir = scratch("whole");
    let log = dir.join("seen");
    let script = format!("sleep 0.5; cat > {}", log.display());
    let c = McpStdioClient::start(&sh(&script), StdioConfig::default()).unwrap();
    let big = "x".repeat(1_000_000);
    let call = c.exchange(request(1, "x", Some(json!({ "big": big }))));
    assert!(tokio::time::timeout(Duration::from_millis(100), call)
        .await
        .is_err());
    c.exchange(aive_runtime::mcp::notification("after", None))
        .await
        .unwrap();
    for _ in 0..100 {
        let seen = std::fs::read_to_string(&log).unwrap_or_default();
        if seen.lines().count() == 3 && seen.ends_with('\n') {
            let lines: Vec<serde_json::Value> = seen
                .lines()
                .map(|l| serde_json::from_str(l).unwrap())
                .collect();
            assert_eq!(lines[0]["id"], 1);
            let methods: Vec<_> = lines[1..].iter().map(|l| &l["method"]).collect();
            assert!(methods.contains(&&json!("notifications/cancelled")));
            assert!(methods.contains(&&json!("after")));
            c.close().await;
            std::fs::remove_dir_all(&dir).ok();
            return;
        }
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
    panic!("the server never saw three whole lines");
}

/// The JVM opens sockets a child would inherit; the server must not hold them.
#[cfg(target_os = "linux")]
#[tokio::test]
async fn a_descriptor_the_host_left_inheritable_does_not_reach_the_server() {
    use nix::fcntl::{fcntl, FcntlArg};
    let socket = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    // A copy well above the descriptors sh uses for its script, made without close-on-exec.
    let copy = fcntl(&socket, FcntlArg::F_DUPFD(200)).unwrap();
    let script = format!(
        r#"read l
if [ -e /proc/$$/fd/{copy} ]; then held=true; else held=false; fi
printf '{{"jsonrpc":"2.0","id":1,"result":%s}}\n' "$held"
read l"#
    );
    let c = McpStdioClient::start(&sh(&script), StdioConfig::default()).unwrap();
    let a = c.exchange(request(1, "x", None)).await.unwrap().unwrap();
    assert_eq!(a["result"], false);
    c.close().await;
}
