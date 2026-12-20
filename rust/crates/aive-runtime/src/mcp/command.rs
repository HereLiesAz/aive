//! A local server's command line as a fixed argument list. Ports
//! `McpCommandLine` (`McpServers.kt`): split the way a shell quotes, with no
//! shell, so no variable, glob, pipe or redirection is ever interpreted.

use std::fmt;

/// The command line was refused; the text says why in the words Kotlin uses.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct CommandError(pub &'static str);

impl fmt::Display for CommandError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(self.0)
    }
}

impl std::error::Error for CommandError {}

/// Splits `line` into arguments. Quotes (`'` or `"`) group; inside `"` a
/// backslash escapes only `"` and `\`. An unclosed quote is an error.
pub fn split_command_line(line: &str) -> Result<Vec<String>, CommandError> {
    let chars: Vec<char> = line.chars().collect();
    let mut arguments = Vec::new();
    let mut current = String::new();
    let mut quote: Option<char> = None;
    let mut started = false;
    let mut index = 0;
    while index < chars.len() {
        let c = chars[index];
        if quote == Some(c) {
            quote = None;
        } else if quote == Some('"')
            && c == '\\'
            && index + 1 < chars.len()
            && matches!(chars[index + 1], '"' | '\\')
        {
            current.push(chars[index + 1]);
            index += 1;
        } else if quote.is_some() {
            current.push(c);
        } else if c == '"' || c == '\'' {
            quote = Some(c);
            started = true;
        } else if c.is_whitespace() {
            if started {
                arguments.push(std::mem::take(&mut current));
                started = false;
            }
        } else {
            current.push(c);
            started = true;
        }
        if quote.is_some() || !c.is_whitespace() {
            started = true;
        }
        index += 1;
    }
    if quote.is_some() {
        return Err(CommandError("The command has an unclosed quote"));
    }
    if started {
        arguments.push(current);
    }
    Ok(arguments)
}

/// Refuses a command that is empty, too long, or holds a line break or NUL.
pub fn require_usable(command: &[String]) -> Result<(), CommandError> {
    if command.first().is_none_or(|first| first.trim().is_empty()) {
        return Err(CommandError("Give the command that starts the MCP server"));
    }
    if command.len() > 64 || command.iter().any(|a| a.chars().count() > 4_096) {
        return Err(CommandError("The command is too long"));
    }
    if command
        .iter()
        .any(|a| a.chars().any(|c| matches!(c, '\0' | '\n' | '\r')))
    {
        return Err(CommandError("The command may not contain line breaks"));
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn v(items: &[&str]) -> Vec<String> {
        items.iter().map(|s| s.to_string()).collect()
    }

    /// Mirrors `McpJsonRpcTest.splitsCommandLinesWithoutAShell` (Kotlin), same inputs and expectations.
    #[test]
    fn splits_command_lines_without_a_shell() {
        assert_eq!(
            split_command_line("npx -y @scope/server --root \"/my dir\"").unwrap(),
            v(&["npx", "-y", "@scope/server", "--root", "/my dir"])
        );
        assert_eq!(
            split_command_line("echo '$HOME' a|b ''").unwrap(),
            v(&["echo", "$HOME", "a|b", ""])
        );
        assert!(split_command_line("node \"unclosed").is_err());
        assert!(require_usable(&[]).is_err());
        assert!(require_usable(&v(&["node", "a\nb"])).is_err());
    }

    #[test]
    fn escapes_apply_only_inside_double_quotes() {
        assert_eq!(
            split_command_line(r#"a "b \" c" 'd\e'"#).unwrap(),
            v(&["a", "b \" c", "d\\e"])
        );
        assert_eq!(split_command_line("   ").unwrap(), Vec::<String>::new());
    }

    #[test]
    fn limits_match_kotlin() {
        assert!(require_usable(&v(&["  "])).is_err());
        assert!(require_usable(&vec!["x".to_string(); 65]).is_err());
        assert!(require_usable(&["x".repeat(4_097)]).is_err());
        assert!(require_usable(&["x".repeat(4_096)]).is_ok());
        assert!(require_usable(&v(&["node", "a\0b"])).is_err());
    }
}
