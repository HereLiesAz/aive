//! The terminal passphrase, before the screen is taken: set where there is none,
//! then asked for without showing it.

use super::engine::Launcher;
use aive_runtime::mcp::{ControlClient, Unlock};
use crossterm::event::{read, Event, KeyCode, KeyEvent, KeyEventKind, KeyModifiers};
use crossterm::terminal::{disable_raw_mode, enable_raw_mode};
use std::io::{self, BufRead, Write};

const TRIES: usize = 3;

/// What one key did to the line being typed.
#[derive(Debug, PartialEq, Eq)]
enum Typed {
    More,
    Done,
    /// Ctrl-C: leave the program.
    Leave,
}

fn type_key(line: &mut String, key: KeyEvent) -> Typed {
    if key.kind == KeyEventKind::Release {
        return Typed::More;
    }
    match key.code {
        KeyCode::Char('c') if key.modifiers.contains(KeyModifiers::CONTROL) => return Typed::Leave,
        KeyCode::Char(c) => line.push(c),
        KeyCode::Backspace => {
            line.pop();
        }
        KeyCode::Esc => {
            line.clear();
            return Typed::Done;
        }
        KeyCode::Enter => return Typed::Done,
        _ => {}
    }
    Typed::More
}

/// A hidden line; `None` for Ctrl-C.
fn read_hidden(prompt: &str) -> io::Result<Option<String>> {
    eprint!("{prompt}");
    io::stderr().flush()?;
    enable_raw_mode()?;
    let mut line = String::new();
    let end = loop {
        match read() {
            Ok(Event::Key(key)) => match type_key(&mut line, key) {
                Typed::More => {}
                Typed::Done => break Ok(Some(line)),
                Typed::Leave => break Ok(None),
            },
            Ok(Event::Paste(text)) => line.push_str(&text),
            Ok(_) => {}
            Err(e) => break Err(e),
        }
    };
    disable_raw_mode()?;
    eprintln!();
    end
}

/// Asks whether to set one now; a yes unless the answer starts with `n`.
pub fn wanted(input: &mut dyn BufRead) -> io::Result<bool> {
    eprint!(
        "No terminal passphrase yet. It opens what only you may do here: approving, \
         answering other programs, pausing, judging.\nSet one now? (Y/n) "
    );
    io::stderr().flush()?;
    let mut line = String::new();
    let read = input.read_line(&mut line)?;
    Ok(read > 0 && !line.trim_start().starts_with(['n', 'N']))
}

/// Has the engine's own command set the passphrase at this terminal, as
/// `aive desk --set-passphrase` does. It says itself why it did not.
pub fn set(engine: &Launcher) -> io::Result<bool> {
    for _ in 0..TRIES {
        if engine
            .command(&["desk", "--set-passphrase"])
            .status()?
            .success()
        {
            return Ok(true);
        }
    }
    Ok(false)
}

/// Asks until the desk opens or the keeper passes (Enter on nothing, or three
/// misses). `None` for Ctrl-C.
pub fn ask(client: &mut ControlClient) -> io::Result<Option<bool>> {
    for _ in 0..TRIES {
        let Some(typed) = read_hidden("Terminal passphrase (Enter to only look): ")? else {
            return Ok(None);
        };
        if typed.trim().is_empty() {
            break;
        }
        match client.unlock(&typed) {
            Unlock::Open => return Ok(Some(true)),
            Unlock::Wrong => eprintln!("Not that one."),
            Unlock::NoneSet => break,
        }
    }
    Ok(Some(false))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn press(line: &mut String, code: KeyCode) -> Typed {
        type_key(line, KeyEvent::new(code, KeyModifiers::NONE))
    }

    #[test]
    fn a_line_is_typed_corrected_and_ended() {
        let mut line = String::new();
        for c in "crowz".chars() {
            assert_eq!(press(&mut line, KeyCode::Char(c)), Typed::More);
        }
        press(&mut line, KeyCode::Backspace);
        press(&mut line, KeyCode::Char('s'));
        assert_eq!(press(&mut line, KeyCode::Enter), Typed::Done);
        assert_eq!(line, "crows");
    }

    #[test]
    fn one_is_offered_and_declined_only_by_a_no() {
        let offered = |answer: &str| wanted(&mut answer.as_bytes()).unwrap();
        assert!(offered("\n") && offered("y\n"));
        assert!(!offered("n\n") && !offered(" No\n") && !offered(""));
    }

    #[test]
    fn escape_passes_and_control_c_leaves() {
        let mut line = String::from("half");
        assert_eq!(press(&mut line, KeyCode::Esc), Typed::Done);
        assert!(line.is_empty());
        let c = KeyEvent::new(KeyCode::Char('c'), KeyModifiers::CONTROL);
        assert_eq!(type_key(&mut line, c), Typed::Leave);
    }
}
