//! MCP over stdio: what Kotlin's `McpStdioTransport` (desktop) runs on, plus
//! ports of the pieces it stands on (`McpJsonRpc`, `McpCommandLine`), and MCP
//! over HTTP, which `McpStreamableHttpTransport` can run on.
//! Design: `docs/RUST-RUNTIME-DESIGN.md` section 3.3.

mod command;
mod http;
mod jsonrpc;
mod line_reader;
mod stdio;

pub use command::{require_usable, split_command_line, CommandError};
pub use http::{post, McpPost, McpReply};
pub use jsonrpc::{
    error_of, id_of, is_request, is_response_to, notification, parse, request, RpcError,
};
pub use line_reader::{LineError, LineReader};
pub use stdio::{McpProtocolError, McpStdioClient, StdioConfig};
