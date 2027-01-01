//! The HTTP side: a rustls client (pure-Rust `graviola` crypto provider, so no
//! OpenSSL and no C toolchain) and `stream_chat`, which POSTs a chat request,
//! parses the event stream with bounded buffers and sends typed chunks to a
//! channel. Cancel by dropping the future (or the receiver): the connection
//! closes with it.

use super::chat::{ChatAccumulator, ChatFailure, ChatResult, FailureNature, LlmChunk, Usage};
use super::decode::StreamDecoder;
use super::errors::{classify_error, parse_retry_after_millis, ErrorKind};
use super::sse::SseParser;
use futures_util::StreamExt;
use reqwest::header::{HeaderMap, HeaderName, HeaderValue};
use std::fmt;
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
    /// The longest one request may take, its stream included (`STREAM_TIMEOUT_MILLIS`, 15 minutes).
    pub total_timeout: Duration,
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
            total_timeout: Duration::from_secs(15 * 60),
        }
    }
}

/// One streaming chat request. Its `Debug` output names the headers and the
/// size of the body, never a value: keys and prompts stay out of logs.
#[derive(Clone)]
pub struct ChatRequest {
    /// Full URL, e.g. `https://host/v1/chat/completions`.
    pub url: String,
    /// Bearer key, if the endpoint wants one.
    pub api_key: Option<String>,
    /// Extra headers; one named like a header this client sets replaces it.
    pub headers: Vec<(String, String)>,
    /// The JSON body, sent byte for byte (the caller sets `"stream": true`).
    pub body: Vec<u8>,
}

impl fmt::Debug for ChatRequest {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        let names: Vec<&str> = self.headers.iter().map(|(name, _)| name.as_str()).collect();
        f.debug_struct("ChatRequest")
            .field("url", &self.url)
            .field("has_api_key", &self.api_key.is_some())
            .field("header_names", &names)
            .field("body_bytes", &self.body.len())
            .finish()
    }
}

impl ChatRequest {
    /// The headers to send. A bad one is refused by name: its value may be a key.
    fn header_map(&self) -> Result<HeaderMap, LlmError> {
        let key = self.api_key.as_deref().filter(|k| !k.is_empty());
        let bearer = key.map(|key| format!("Bearer {key}"));
        let fixed = [
            ("content-type", "application/json"),
            ("accept", "text/event-stream"),
        ];
        let bearer = bearer.as_deref().map(|value| ("authorization", value));
        let own = self.headers.iter().map(|(n, v)| (n.as_str(), v.as_str()));
        header_map(fixed.into_iter().chain(bearer).chain(own))
    }

    /// This request's own credentials, to be masked wherever a provider echoes them.
    fn secrets(&self) -> Vec<&str> {
        let in_headers = self
            .headers
            .iter()
            .filter(|(name, _)| names_a_secret(name))
            .map(|(_, value)| value.rsplit(' ').next().unwrap_or(value));
        self.api_key
            .as_deref()
            .into_iter()
            .chain(in_headers)
            .collect()
    }
}

/// The headers of a request; a later one replaces an earlier one of the same name. A bad one is
/// refused by name: its value may be a key.
pub(crate) fn header_map<'a>(
    headers: impl Iterator<Item = (&'a str, &'a str)>,
) -> Result<HeaderMap, LlmError> {
    let mut map = HeaderMap::new();
    for (name, value) in headers {
        let refused = || {
            LlmError::plain(format!(
                "The request header {name} holds characters that cannot be sent"
            ))
        };
        let key = HeaderName::from_bytes(name.as_bytes()).map_err(|_| refused())?;
        let mut value = HeaderValue::from_str(value).map_err(|_| refused())?;
        value.set_sensitive(names_a_secret(name));
        map.insert(key, value);
    }
    Ok(map)
}

fn names_a_secret(header: &str) -> bool {
    let name = header.to_ascii_lowercase();
    ["authorization", "key", "token", "secret", "cookie"]
        .iter()
        .any(|word| name.contains(word))
}

/// A failed request, classified the way Kotlin classifies failure text.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct LlmError {
    /// Classified cause.
    pub kind: ErrorKind,
    /// Message (contains `(retry-after Ns)` when the server sent one).
    pub message: String,
    /// HTTP status, when the server refused the request before any event.
    pub status: Option<u16>,
    /// The start of a refusal's body, scrubbed of credentials; empty otherwise.
    pub body: String,
    /// The server's `Retry-After`, in milliseconds, capped at 5 minutes.
    pub retry_after_millis: Option<u64>,
    /// Which of Kotlin's failures this is.
    pub nature: FailureNature,
    /// Tokens the provider reported before the failure.
    pub usage: Usage,
    /// True when the connection failed (could not be made, broke, or timed out).
    pub transport: bool,
}

impl LlmError {
    fn plain(message: String) -> Self {
        ChatFailure::plain(message).into()
    }

    fn mask(mut self, secrets: &[&str]) -> Self {
        for secret in secrets.iter().filter(|s| s.len() >= 8) {
            self.message = self.message.replace(secret, super::redact::MASK);
        }
        self
    }
}

impl From<ChatFailure> for LlmError {
    fn from(failure: ChatFailure) -> Self {
        Self {
            kind: classify_error(Some(&failure.message)),
            message: failure.message,
            status: None,
            body: String::new(),
            retry_after_millis: None,
            nature: failure.nature,
            usage: failure.usage,
            transport: false,
        }
    }
}

impl fmt::Display for LlmError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.message)
    }
}

impl std::error::Error for LlmError {}

/// The HTTP client [`build_client`] makes, named so a caller can hold one without depending on `reqwest`.
pub type HttpClient = reqwest::Client;

/// Why [`build_client`] made no client.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum ClientError {
    /// The processor lacks instructions the TLS library needs.
    UnsupportedCpu,
    /// The client could not be set up.
    Build(String),
}

impl fmt::Display for ClientError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::UnsupportedCpu => f.write_str(
                "This device's processor lacks the encryption instructions the app's secure connections need",
            ),
            Self::Build(why) => write!(f, "The HTTP client could not be set up: {why}"),
        }
    }
}

impl std::error::Error for ClientError {}

/// Builds a client: rustls with the `graviola` provider and the bundled
/// Mozilla roots, a 15 s connect timeout, and a 15-minute read timeout (a
/// reasoning model can be silent that long; `STREAM_SOCKET_TIMEOUT_MILLIS`).
/// Redirects are never followed, so a key goes only where the request named,
/// and proxy variables in the environment are not read: both as Kotlin's client.
pub fn build_client() -> Result<HttpClient, ClientError> {
    build_client_with_roots(&[])
}

/// [`build_client`] that also trusts the given DER certificates as roots, for
/// an endpoint behind a private CA (a keeper's own server). The provider is
/// chosen here and nowhere else (docs/RUST-RUNTIME-DESIGN.md, section 3a).
pub fn build_client_with_roots(extra_roots_der: &[Vec<u8>]) -> Result<HttpClient, ClientError> {
    // Before anything of the provider's runs: it panics on a processor it cannot use.
    require_cpu(graviola::util::is_cpu_supported())?;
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
        .redirect(reqwest::redirect::Policy::none())
        .no_proxy()
        .user_agent("Aive")
        .connect_timeout(Duration::from_secs(15))
        .read_timeout(Duration::from_secs(15 * 60))
        .build()
        .map_err(|e| ClientError::Build(chain(e)))
}

/// Refuses a processor the crypto provider cannot run on.
/// Whether this processor can run the TLS the Rust clients use; where it cannot, [`build_client`] refuses.
pub fn cpu_supported() -> bool {
    graviola::util::is_cpu_supported()
}

fn require_cpu(supported: bool) -> Result<(), ClientError> {
    if supported {
        Ok(())
    } else {
        Err(ClientError::UnsupportedCpu)
    }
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

/// The error and what caused it, without the URL.
fn chain(e: reqwest::Error) -> String {
    let e = e.without_url();
    let mut text = e.to_string();
    let mut cause = std::error::Error::source(&e);
    while let Some(c) = cause {
        let next = c.to_string();
        if !text.contains(&next) {
            text.push_str(": ");
            text.push_str(&next);
        }
        cause = c.source();
    }
    text
}

/// True when the TLS handshake failed: the server was reached and not trusted, which is not "offline".
fn is_tls_failure(e: &reqwest::Error) -> bool {
    let mut cause = std::error::Error::source(e);
    while let Some(c) = cause {
        if c.is::<rustls::Error>() {
            return true;
        }
        // An I/O error's `source` skips the error it wraps, and the connector wraps one I/O error in another.
        cause = match c
            .downcast_ref::<std::io::Error>()
            .and_then(std::io::Error::get_ref)
        {
            Some(inner) => Some(inner),
            None => c.source(),
        };
    }
    false
}

pub(crate) fn transport_error(e: reqwest::Error) -> LlmError {
    let (timeout, tls, connect) = (e.is_timeout(), is_tls_failure(&e), e.is_connect());
    let cause = chain(e);
    let text = if timeout {
        format!("Request timed out: {cause}")
    } else if tls {
        format!("A secure connection could not be made: {cause}")
    } else if connect {
        format!("Failed to connect: connection refused or unreachable ({cause})")
    } else {
        cause
    };
    LlmError {
        transport: true,
        ..LlmError::plain(text)
    }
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
    decoder: Box<dyn StreamDecoder>,
) -> Result<ChatResult, LlmError> {
    let secrets = req.secrets();
    stream_unmasked(client, req, limits, sink, decoder, &secrets)
        .await
        .map_err(|e| e.mask(&secrets))
}

async fn stream_unmasked(
    client: &reqwest::Client,
    req: &ChatRequest,
    limits: &StreamLimits,
    sink: &mpsc::Sender<LlmChunk>,
    mut acc: Box<dyn StreamDecoder>,
    secrets: &[&str],
) -> Result<ChatResult, LlmError> {
    let headers = req.header_map()?;
    let mut attempt = 0u32;
    let response = loop {
        let resp = client
            .post(&req.url)
            .timeout(limits.total_timeout)
            .headers(headers.clone())
            .body(req.body.clone())
            .send()
            .await
            .map_err(transport_error)?;
        let status = resp.status();
        if status.is_success() {
            break resp;
        }
        let retry_header = resp
            .headers()
            .get("retry-after")
            .and_then(|v| v.to_str().ok())
            .map(str::to_string);
        let raw = bounded_body(resp, limits.error_body_bytes).await;
        let body: String = super::redact::scrub_with(&raw, secrets)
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
        return Err(LlmError {
            status: Some(status.as_u16()),
            body,
            retry_after_millis: parse_retry_after_millis(retry_header.as_deref()),
            ..LlmError::plain(message)
        });
    };

    let mut parser = SseParser::new(limits.max_line_bytes, limits.max_wire_bytes);
    let mut events = Vec::new();
    let mut chunks = Vec::new();
    let mut body = response.bytes_stream();
    while let Some(piece) = body.next().await {
        let bytes = piece.map_err(transport_error)?;
        events.clear();
        parser
            .push(&bytes, &mut events)
            .map_err(|e| LlmError::plain(format!("The event stream could not be read: {e}")))?;
        for ev in &events {
            chunks.clear();
            acc.on_event(ev.event.as_deref(), &ev.data, &mut chunks)?;
            for c in chunks.drain(..) {
                if sink.send(c).await.is_err() {
                    return Err(LlmError::plain(
                        "The stream was cancelled: the receiver closed".into(),
                    ));
                }
            }
        }
    }
    events.clear();
    parser.finish(&mut events);
    for ev in &events {
        chunks.clear();
        acc.on_event(ev.event.as_deref(), &ev.data, &mut chunks)?;
        for c in chunks.drain(..) {
            let _ = sink.send(c).await;
        }
    }
    chunks.clear();
    let result = acc.finish(&mut chunks)?;
    for c in chunks {
        let _ = sink.send(c).await;
    }
    Ok(result)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_processor_the_provider_cannot_use_is_refused_in_plain_words() {
        assert_eq!(require_cpu(true), Ok(()));
        let refused = require_cpu(false).unwrap_err();
        assert_eq!(refused, ClientError::UnsupportedCpu);
        assert!(refused.to_string().contains("processor"), "{refused}");
    }
}
