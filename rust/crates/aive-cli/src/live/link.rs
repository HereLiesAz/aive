//! Requests to the app on their own thread, so the screen never waits on one.

use super::engine::Line;
use aive_runtime::mcp::{ControlClient, ControlReply, ControlUnreachable};
use serde_json::Value;
use std::sync::mpsc::{channel, Receiver, Sender};
use std::sync::Arc;
use std::time::Duration;

/// The method of a request that goes down the keeper's own line to the engine,
/// not over the control API.
pub const LINE: &str = "LINE";
const LINE_WITHIN: Duration = Duration::from_secs(60);

/// What an answer is for.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Tag {
    /// `GET /status`.
    Status,
    /// `GET /hives`.
    Hives,
    /// `GET /hives/{id}`.
    Hive(String),
    /// `GET /runs`.
    Swarms,
    /// `GET /runs/{id}`.
    Swarm(String),
    /// `GET /runs/{id}/events`.
    Events(String),
    /// `GET /roles`.
    Roles,
    /// `GET /providers`.
    Sources,
    /// `GET /approvals`.
    Approvals,
    /// Everything one waiting approval is about, by its row.
    Waiting(String),
    /// A Source switched, or its key kept or forgotten.
    Source,
    /// What an MCP server's call is asking the keeper now.
    Consent,
    /// A menu, text or words for the console, by the number of the request.
    Console(u32),
    /// The keeper desk (`aive serve` only).
    Desk,
    /// Letting go of the desk on leaving.
    Farewell,
    /// `POST /hives/draft`: the queen's draft, not yet saved.
    Draft,
    /// A view on the More screen, by its path.
    Listing(&'static str),
    /// `GET /roles/{id}`: a role's instructions.
    Role(String),
    /// `GET /repositories/{id}`: how one repository stands.
    Repository(String),
    /// `GET /packages`, by what was searched for.
    Store(String),
    /// `GET /keeper/runs/{id}`: how a swarm stands, for the keeper.
    Keeper(String),
    /// A lot of a swarm's memories, by its path.
    Recall(String),
    /// One memory in full, by its path.
    Note(String),
    /// Something the keeper did; the text says what, once it is done.
    Done(String),
}

/// One request.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Ask {
    /// What the answer is for.
    pub tag: Tag,
    /// The request method.
    pub method: &'static str,
    /// Below `/control/v1`.
    pub path: String,
    /// The JSON body.
    pub body: Option<String>,
    /// Needs the desk's credential.
    pub desk: bool,
}

impl Ask {
    /// A read.
    pub fn get(tag: Tag, path: impl Into<String>) -> Self {
        Self {
            tag,
            method: "GET",
            path: path.into(),
            body: None,
            desk: false,
        }
    }

    /// Something only the keeper may ask, down the line to the engine.
    pub fn line(tag: Tag, message: Value) -> Self {
        Self {
            tag,
            method: LINE,
            path: String::new(),
            body: Some(message.to_string()),
            desk: false,
        }
    }

    /// A draft asked of the queen.
    pub fn draft(body: Value) -> Self {
        Self {
            tag: Tag::Draft,
            method: "POST",
            path: "/hives/draft".into(),
            body: Some(body.to_string()),
            desk: false,
        }
    }

    /// A change with nothing to say but its path.
    pub fn bare(method: &'static str, path: String, done: impl Into<String>) -> Self {
        Self {
            tag: Tag::Done(done.into()),
            method,
            path,
            body: None,
            desk: false,
        }
    }

    /// A change, reported as `done` when the app agrees.
    pub fn act(method: &'static str, path: String, body: Value, done: impl Into<String>) -> Self {
        Self {
            tag: Tag::Done(done.into()),
            method,
            path,
            body: Some(body.to_string()),
            desk: false,
        }
    }
}

/// One answer: the `result` the app gave, or why not.
#[derive(Clone, Debug, PartialEq)]
pub struct Answer {
    /// The request's tag.
    pub tag: Tag,
    /// The result, or a line for the keeper.
    pub result: Result<Value, String>,
}

/// An id as one path segment.
pub fn segment(id: &str) -> String {
    id.bytes()
        .map(|b| match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'~' => {
                char::from(b).to_string()
            }
            _ => format!("%{b:02X}"),
        })
        .collect()
}

/// Reads the app's envelope, `{"ok":..,"result":..}` or `{"ok":false,"error":..}`.
pub fn read_reply(reply: Result<ControlReply, ControlUnreachable>) -> Result<Value, String> {
    let reply = reply.map_err(|ControlUnreachable(why)| why)?;
    let mut body: Value = serde_json::from_str(&reply.body)
        .map_err(|_| format!("the app answered {} with no JSON", reply.status))?;
    if body.get("ok").and_then(Value::as_bool) == Some(true) {
        return Ok(body.get_mut("result").map(Value::take).unwrap_or_default());
    }
    Err(body
        .pointer("/error/message")
        .and_then(Value::as_str)
        .map_or_else(
            || format!("the app refused ({})", reply.status),
            str::to_owned,
        ))
}

/// Starts the request threads: one for everything, and one for what can take
/// long (the queen's draft, an MCP server being checked), which nothing else
/// should wait behind. They end when the sender is dropped.
///
/// `line` is the keeper's own line to an engine started here, where there is one.
pub fn spawn(
    client: ControlClient,
    line: Option<Line>,
) -> Result<(Sender<Ask>, Receiver<Answer>), String> {
    let client = Arc::new(client);
    let (asks, inbox) = channel::<Ask>();
    let (outbox, answers) = channel::<Answer>();
    let quick = worker(Arc::clone(&client), outbox.clone())?;
    let drafts = worker(client, outbox.clone())?;
    let keeper = keeper(line, outbox);
    std::thread::spawn(move || {
        for ask in inbox {
            let to = if ask.method == LINE {
                &keeper
            } else if ask.tag == Tag::Draft || ask.path.ends_with("/check") {
                &drafts
            } else {
                &quick
            };
            if to.send(ask).is_err() {
                return;
            }
        }
    });
    Ok((asks, answers))
}

/// The thread that holds the keeper's line, one request at a time.
fn keeper(mut line: Option<Line>, outbox: Sender<Answer>) -> Sender<Ask> {
    let (asks, inbox) = channel::<Ask>();
    std::thread::spawn(move || {
        for ask in inbox {
            let message = ask
                .body
                .and_then(|body| serde_json::from_str(&body).ok())
                .unwrap_or_default();
            let result = match line.as_mut() {
                Some(line) => line.ask(message, LINE_WITHIN),
                None => Err("This engine was not started here.".into()),
            };
            if outbox
                .send(Answer {
                    tag: ask.tag,
                    result,
                })
                .is_err()
            {
                return;
            }
        }
    });
    asks
}

/// One thread sending what it is given, in order.
fn worker(client: Arc<ControlClient>, outbox: Sender<Answer>) -> Result<Sender<Ask>, String> {
    let runtime = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
        .map_err(|e| e.to_string())?;
    let (asks, inbox) = channel::<Ask>();
    std::thread::spawn(move || {
        for ask in inbox {
            let sent = runtime.block_on(async {
                if ask.desk {
                    client.send_desk(ask.method, &ask.path, ask.body).await
                } else {
                    client.send(ask.method, &ask.path, ask.body).await
                }
            });
            let answer = Answer {
                tag: ask.tag,
                result: read_reply(sent),
            };
            if outbox.send(answer).is_err() {
                return;
            }
        }
    });
    Ok(asks)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn reply(status: u16, body: &str) -> Result<ControlReply, ControlUnreachable> {
        Ok(ControlReply {
            status,
            body: body.into(),
        })
    }

    #[test]
    fn the_envelope_is_opened() {
        assert_eq!(
            read_reply(reply(200, r#"{"ok":true,"result":[1]}"#)),
            Ok(serde_json::json!([1]))
        );
        assert_eq!(
            read_reply(reply(
                403,
                r#"{"ok":false,"error":{"code":"x","message":"No."}}"#
            )),
            Err("No.".into())
        );
        assert!(read_reply(reply(500, "oops")).is_err());
    }

    #[test]
    fn an_id_stays_one_segment() {
        assert_eq!(segment("run-1_a"), "run-1_a");
        assert_eq!(segment("a/../b c"), "a%2F%2E%2E%2Fb%20c");
    }
}
