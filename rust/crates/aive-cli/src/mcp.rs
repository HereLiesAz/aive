//! `aive-cli mcp`: the app as an MCP server over stdio, for a program that starts it. Standard
//! output carries only protocol messages; anything else would corrupt the stream.

use aive_runtime::mcp::{ControlClient, McpServer};
use std::io::{BufRead, Write};

/// Serves `input` until it ends, one message a line, answered in order.
pub fn serve(mut input: impl BufRead, mut output: impl Write) -> Result<(), String> {
    let home = std::env::home_dir().ok_or("the home folder could not be found")?;
    let control = ControlClient::find(super::real_env, &home)?;
    let server = McpServer::new(control, env!("CARGO_PKG_VERSION"));
    let runtime = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
        .map_err(|e| e.to_string())?;
    let mut line = Vec::new();
    loop {
        line.clear();
        let read = input.read_until(b'\n', &mut line);
        if read.map_err(|e| e.to_string())? == 0 {
            return Ok(());
        }
        let message = String::from_utf8_lossy(&line);
        if message.trim().is_empty() {
            continue;
        }
        if let Some(reply) = runtime.block_on(server.handle(&message)) {
            let written = writeln!(output, "{reply}").and_then(|()| output.flush());
            // The program that started this one has gone.
            if written.is_err() {
                return Ok(());
            }
        }
    }
}
