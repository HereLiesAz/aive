//! MCP over streamable HTTP: every message is its own POST, and a request is answered with one
//! JSON object or an event stream whose final response is taken. What Kotlin's
//! `McpStreamableHttpTransport` does, over the client `llm::build_client` makes, which follows no
//! redirect, so a bearer token goes only where the keeper pointed it. Which addresses may be used
//! is decided by the caller. Dropping the future closes the connection.

use super::jsonrpc::Envelope;
use super::McpProtocolError;
use crate::llm::client::{header_map, transport_error, HttpClient};
use crate::llm::sse::SseParser;
use futures_util::StreamExt;
use std::fmt;

const SESSION_ID: &str = "mcp-session-id";
const TOO_LARGE: &str = "The MCP server's response is too large";

/// One message to send.
#[derive(Clone)]
pub struct McpPost {
    /// The server's address.
    pub url: String,
    /// The bearer token and the headers that mirror the message.
    pub headers: Vec<(String, String)>,
    /// The JSON-RPC message, sent byte for byte.
    pub body: Vec<u8>,
    /// The request's id; `None` for a notification, whose reply has no message.
    pub id: Option<i64>,
    /// The most bytes of the reply read.
    pub max_response_bytes: usize,
}

/// Names the headers and never prints a value: one of them is the token.
impl fmt::Debug for McpPost {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        let names: Vec<&str> = self.headers.iter().map(|(name, _)| name.as_str()).collect();
        f.debug_struct("McpPost")
            .field("header_names", &names)
            .field("body_bytes", &self.body.len())
            .field("id", &self.id)
            .finish_non_exhaustive()
    }
}

/// What came back.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct McpReply {
    /// The HTTP status.
    pub status: u16,
    /// The session the server opened, when it named one.
    pub session_id: Option<String>,
    /// The body, or the response found in an event stream, as the server wrote it.
    pub message: Option<String>,
}

/// Sends one message and waits for its reply. A refusal is a reply with its status, not an error.
pub async fn post(client: &HttpClient, post: McpPost) -> Result<McpReply, McpProtocolError> {
    let fixed = [
        ("content-type", "application/json"),
        ("accept", "application/json, text/event-stream"),
    ];
    let own = post.headers.iter().map(|(n, v)| (n.as_str(), v.as_str()));
    let headers = header_map(fixed.into_iter().chain(own)).map_err(|e| failed(e.message))?;
    let response = client
        .post(&post.url)
        .headers(headers)
        .body(post.body)
        .send()
        .await
        .map_err(|e| failed(transport_error(e).message))?;
    let status = response.status().as_u16();
    let header = |name: &str| {
        let value = response.headers().get(name)?;
        value.to_str().ok().map(str::to_owned)
    };
    let reply = |session_id, message| McpReply {
        status,
        session_id,
        message,
    };
    let session_id = header(SESSION_ID);
    let id = match post.id {
        Some(id) if status != 202 => id,
        _ => return Ok(reply(session_id, None)),
    };
    let kind = header("content-type").unwrap_or_default();
    let kind = kind.split(';').next().unwrap_or_default().trim();
    let streamed = response.status().is_success() && kind.eq_ignore_ascii_case("text/event-stream");
    let max = post.max_response_bytes;
    if response.content_length().is_some_and(|n| n > max as u64) {
        return Err(failed(TOO_LARGE));
    }
    let mut body = response.bytes_stream();
    if !streamed {
        let mut bytes = Vec::new();
        while let Some(chunk) = body.next().await {
            let chunk = chunk.map_err(|e| failed(transport_error(e).message))?;
            if bytes.len() + chunk.len() > max {
                return Err(failed(TOO_LARGE));
            }
            bytes.extend_from_slice(&chunk);
        }
        let text = String::from_utf8_lossy(&bytes).into_owned();
        return Ok(reply(session_id, Some(text)));
    }
    // Notifications about the request may come before its response; take the response.
    let mut parser = SseParser::new(max, max as u64);
    let mut events = Vec::new();
    loop {
        let chunk = body.next().await;
        let over = chunk.is_none();
        match chunk {
            Some(chunk) => {
                let chunk = chunk.map_err(|e| failed(transport_error(e).message))?;
                parser
                    .push(&chunk, &mut events)
                    .map_err(|_| failed(TOO_LARGE))?;
            }
            None => parser.finish(&mut events),
        }
        let answer = events
            .drain(..)
            .find(|event| Envelope::read(&event.data).is_some_and(|e| e.is_response_to(id)));
        if let Some(answer) = answer {
            return Ok(reply(session_id, Some(answer.data)));
        }
        if over {
            return Err(failed("The MCP server closed its stream without answering"));
        }
    }
}

fn failed(reason: impl Into<String>) -> McpProtocolError {
    McpProtocolError(reason.into())
}
