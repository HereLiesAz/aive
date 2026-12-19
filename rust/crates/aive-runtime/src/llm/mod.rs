//! Hosted-LLM streaming: SSE parsing, OpenAI-compatible chunks, the failure
//! rules Kotlin applies (classification, `Retry-After`, backoff, failover
//! cooldowns) and a rustls client. Ported from `providers/llm`,
//! `net/RetryAfter.kt`, `UserFacingError.kt` and `ProviderFailover.kt`; see
//! `docs/RUST-RUNTIME-DESIGN.md` section 1a.

pub mod chat;
pub mod client;
pub mod errors;
pub mod sse;

pub use chat::{ChatAccumulator, ChatResult, LlmChunk, ThinkTagSplitter, Usage};
pub use client::{
    build_client, build_client_with_roots, stream_chat, ChatRequest, LlmError, StreamLimits,
};
pub use errors::{
    backoff_millis, classify_error, cooldown_millis, is_conclusive, parse_retry_after_millis,
    retry_after_millis_in, should_fail_over, ErrorKind, MAX_COOLDOWN_MILLIS,
    MAX_RETRY_AFTER_MILLIS,
};
pub use sse::{SseError, SseEvent, SseParser};
