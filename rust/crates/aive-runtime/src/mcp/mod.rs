//! MCP over stdio: the Rust port of Kotlin's `McpStdioTransport`, plus the
//! pieces it stands on (`McpJsonRpc`, `McpCommandLine`, `StdioLineReader`).
//! Design: `docs/RUST-RUNTIME-DESIGN.md` section 3.3.

mod command;
mod jsonrpc;
mod line_reader;
mod stdio;

pub use command::{require_usable, split_command_line, CommandError};
pub use jsonrpc::{
    error_of, id_of, is_request, is_response_to, notification, parse, request, RpcError,
};
pub use line_reader::{LineError, LineReader};
pub use stdio::{McpProtocolError, McpStdioClient, StdioConfig};
