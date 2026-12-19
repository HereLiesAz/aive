//! The HTTP side: a rustls client (pure-Rust `graviola` crypto provider, so no
//! OpenSSL and no C toolchain) and `stream_chat`, which POSTs a chat request,
//! parses the event stream with bounded buffers and sends typed chunks to a
//! channel. Cancel by dropping the future (or the receiver): the connection
//! closes with it.

use super::chat::{ChatAccumulator, ChatResult, LlmChunk};
use super::decode::StreamDecoder;
use super::errors::{classify_error, parse_retry_after_millis, ErrorKind};
use super::sse::SseParser;
use futures_util::StreamExt;
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::mpsc;

/// Caps and retry settings; defaults are Kotlin's.
#[derive(Clone, Debug)]
pub struct StreamLimits {
    /// Longest single SSE line (`DuplexMcpPeer` uses 1 MiB).
    pub max_line_bytes: usize,
    /// Total bytes of one stream (`STREAM_MAX_WIRE_BYTES`, 64 MiB).
    pub max_wire_bytes: u64,
    /// Characters of output (`STREAM_MAX_OUTPUT_CHARS`, 2,000,000).
    pub max_output_chars: usize,
    /// Bytes of an error body kept (`ERROR_BODY_MAX_BYTES`, 16 KiB).
    pub error_body_bytes: usize,
    /// Retries of the routing-gateway hiccup (Kotlin: 2).
    pub gateway_retries: u32,
    /// Wait is `gateway_backoff_ms * attempt` (Kotlin: 800).
    pub gateway_backoff_ms: u64,
}

impl Default for StreamLimits {
    fn default() -> Self {
        Self {
            max_line_bytes: 1024 * 1024,
            max_wire_bytes: 64 * 1024 * 1024,
            max_output_chars: 2_000_000,
            error_body_bytes: 16 * 1024,
            gateway_retries: 2,
            gateway_backoff_ms: 800,
        }
    }
}

/// One streaming chat request.
#[derive(Clone, Debug)]
pub struct ChatRequest {
    /// Full URL, e.g. `https://host/v1/chat/completions`.
    pub url: String,
    /// Bearer key, if the endpoint wants one.
    pub api_key: Option<String>,
    /// Extra headers.
    pub headers: Vec<(String, String)>,
    /// The JSON body (the caller sets `"stream": true`).
    pub body: serde_json::Value,
}

/// A failed request, classified the way Kotlin classifies failure text.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct LlmError {
    /// Classified cause.
    pub kind: ErrorKind,
    /// Message (contains `(retry-after Ns)` when the server sent one).
    pub message: String,
    /// HTTP status, when there was a response.
    pub status: Option<u16>,
    /// The server's `Retry-After`, in milliseconds, capped at 5 minutes.
    pub retry_after_millis: Option<u64>,
}

impl LlmError {
    fn from_text(message: String, status: Option<u16>, retry_after_millis: Option<u64>) -> Self {
        Self {
            kind: classify_error(Some(&message)),
            message,
            status,
            retry_after_millis,
        }
    }
}

impl std::fmt::Display for LlmError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.message)
    }
}

impl std::error::Error for LlmError {}

/// Builds a client: rustls with the `graviola` provider and the bundled
/// Mozilla roots, a 15 s connect timeout, and a 15-minute read timeout (a
/// reasoning model can be silent that long; `STREAM_SOCKET_TIMEOUT_MILLIS`).
pub fn build_client() -> Result<reqwest::Client, reqwest::Error> {
    build_client_with_roots(&[])
}

/// [`build_client`] that also trusts the given DER certificates as roots, for
/// an endpoint behind a private CA (a keeper's own server). The provider is
/// chosen here and nowhere else (docs/RUST-RUNTIME-DESIGN.md, section 3a).
pub fn build_client_with_roots(
    extra_roots_der: &[Vec<u8>],
) -> Result<reqwest::Client, reqwest::Error> {
    let mut roots = rustls::RootCertStore {
        roots: webpki_roots::TLS_SERVER_ROOTS.to_vec(),
    };
    for der in extra_roots_der {
        // A certificate that does not parse is skipped; the handshake then fails closed.
        let _ = roots.add(rustls::pki_types::CertificateDer::from(der.clone()));
    }
    let provider = Arc::new(rustls_graviola::default_provider());
    let config = rustls::ClientConfig::builder_with_provider(provider)
        .with_safe_default_protocol_versions()
        .expect("graviola supports the default protocol versions")
        .with_root_certificates(roots)
        .with_no_client_auth();
    reqwest::Client::builder()
        .use_preconfigured_tls(config)
        .connect_timeout(Duration::from_secs(15))
        .read_timeout(Duration::from_secs(15 * 60))
        .build()
}

async fn bounded_body(resp: reqwest::Response, max: usize) -> String {
    let mut stream = resp.bytes_stream();
    let mut buf: Vec<u8> = Vec::new();
    while let Some(Ok(chunk)) = stream.next().await {
        let room = max.saturating_sub(buf.len());
        buf.extend_from_slice(&chunk[..chunk.len().min(room)]);
        if buf.len() >= max {
            break;
        }
    }
    String::from_utf8_lossy(&buf).into_owned()
}

fn transport_error(e: &reqwest::Error) -> LlmError {
    let text = if e.is_timeout() {
        format!("Request timed out: {e}")
    } else if e.is_connect() {
        format!("Failed to connect: connection refused or unreachable ({e})")
    } else {
        e.to_string()
    };
    LlmError::from_text(text, None, None)
}

/// Streams one chat completion. Chunks go to `sink` as they arrive; the
/// returned result is the whole trimmed answer. Pre-stream failures carry the
/// status, body and `Retry-After`; the routing-gateway hiccup
/// ("Provider returned error") is retried like Kotlin does and nothing else is.
pub async fn stream_chat(
    client: &reqwest::Client,
    req: &ChatRequest,
    limits: &StreamLimits,
    sink: &mpsc::Sender<LlmChunk>,
) -> Result<ChatResult, LlmError> {
    stream_with(
        client,
        req,
        limits,
        sink,
        Box::new(ChatAccumulator::new(limits.max_output_chars)),
    )
    .await
}

/// [`stream_chat`] for any provider format: the decoder folds the events.
pub async fn stream_with(
    client: &reqwest::Client,
    req: &ChatRequest,
    limits: &StreamLimits,
    sink: &mpsc::Sender<LlmChunk>,
    mut acc: Box<dyn StreamDecoder>,
) -> Result<ChatResult, LlmError> {
    let mut attempt = 0u32;
    let response = loop {
        let mut builder = client
            .post(&req.url)
            .header("content-type", "application/json")
            .header("accept", "text/event-stream");
        if let Some(key) = req.api_key.as_deref().filter(|k| !k.is_empty()) {
            builder = builder.bearer_auth(key);
        }
        for (k, v) in &req.headers {
            builder = builder.header(k, v);
        }
        let resp = builder
            .body(req.body.to_string())
            .send()
            .await
            .map_err(|e| transport_error(&e))?;
        let status = resp.status();
        if status.is_success() {
            break resp;
        }
        let retry_header = resp
            .headers()
            .get("retry-after")
            .and_then(|v| v.to_str().ok())
            .map(str::to_string);
        let body: String = bounded_body(resp, limits.error_body_bytes)
            .await
            .chars()
            .take(800)
            .collect();
        if attempt < limits.gateway_retries && body.contains("Provider returned error") {
            attempt += 1;
            tokio::time::sleep(Duration::from_millis(
                limits.gateway_backoff_ms * u64::from(attempt),
            ))
            .await;
            continue;
        }
        let secs = retry_header
            .as_deref()
            .and_then(|h| h.trim().parse::<u64>().ok());
        let mut message = format!(
            "Unable to stream compatible chat response: HTTP {}",
            status.as_u16()
        );
        if !body.trim().is_empty() {
            message.push_str(": ");
            message.push_str(&body);
        }
        if let Some(s) = secs {
            message.push_str(&format!(" (retry-after {s}s)"));
        }
        return Err(LlmError::from_text(
            message,
            Some(status.as_u16()),
            parse_retry_after_millis(retry_header.as_deref()),
        ));
    };

    let fail = |m: String| LlmError::from_text(m, None, None);
    let mut parser = SseParser::new(limits.max_line_bytes, limits.max_wire_bytes);
    let mut events = Vec::new();
    let mut chunks = Vec::new();
    let mut body = response.bytes_stream();
    while let Some(piece) = body.next().await {
        let bytes = piece.map_err(|e| transport_error(&e))?;
        events.clear();
        parser
            .push(&bytes, &mut events)
            .map_err(|e| fail(format!("Compatible chat stream: {e}")))?;
        for ev in &events {
            chunks.clear();
            acc.on_event(ev.event.as_deref(), &ev.data, &mut chunks)
                .map_err(|e| fail(e.0))?;
            for c in chunks.drain(..) {
                if sink.send(c).await.is_err() {
                    return Err(fail(
                        "Compatible chat stream was cancelled: the receiver closed".into(),
                    ));
                }
            }
        }
    }
    events.clear();
    parser.finish(&mut events);
    for ev in &events {
        chunks.clear();
        acc.on_event(ev.event.as_deref(), &ev.data, &mut chunks)
            .map_err(|e| fail(e.0))?;
        for c in chunks.drain(..) {
            let _ = sink.send(c).await;
        }
    }
    chunks.clear();
    let result = acc.finish(&mut chunks).map_err(|e| fail(e.0))?;
    for c in chunks {
        let _ = sink.send(c).await;
    }
    Ok(result)
}
