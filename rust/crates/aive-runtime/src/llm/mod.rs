//! Hosted-LLM streaming: SSE parsing, OpenAI-compatible chunks, the failure
//! rules Kotlin applies (classification, `Retry-After`, backoff, failover
//! cooldowns) and a rustls client. Ported from `providers/llm`,
//! `net/RetryAfter.kt`, `UserFacingError.kt` and `ProviderFailover.kt`; see
//! `docs/RUST-RUNTIME-DESIGN.md` section 1a.

pub mod anthropic;
pub mod chat;
pub mod client;
pub mod decode;
pub mod gemini;
pub mod redact;
pub mod responses;
pub mod sse;

/// The failure rules live in `aive-rules` (no dependencies) so `aive-ffi` can link them without this crate's HTTP stack.
pub use aive_rules as errors;
pub use anthropic::{anthropic_request, AnthropicDecoder};
pub use chat::{
    ChatAccumulator, ChatFailure, ChatResult, FailureNature, LlmChunk, ThinkTagSplitter, Usage,
};
pub use client::{
    build_client, build_client_with_roots, stream_chat, stream_with, ChatRequest, ClientError,
    HttpClient, LlmError, StreamLimits,
};
pub use decode::StreamDecoder;
pub use errors::{
    backoff_millis, classify_error, cooldown_millis, is_conclusive, parse_retry_after_millis,
    retry_after_millis_in, should_fail_over, ErrorKind, MAX_COOLDOWN_MILLIS,
    MAX_RETRY_AFTER_MILLIS,
};
pub use gemini::{gemini_request, GeminiDecoder};
pub use responses::{responses_request, ResponsesDecoder};
pub use sse::{SseError, SseEvent, SseParser};
