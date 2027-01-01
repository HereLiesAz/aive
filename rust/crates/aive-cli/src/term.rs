//! Terminal lifecycle: a backend trait, an idempotent restore guard and a
//! panic hook that restores the terminal before the message is printed.

use crate::input::{Input, Key, MouseKind};
use crossterm::event::{
    self, Event, KeyCode, KeyEventKind, KeyModifiers, MouseButton, MouseEventKind,
};
use crossterm::{cursor, execute, terminal};
use std::io::{self, IsTerminal, Write};
#[cfg(test)]
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::Duration;

/// What the event loop needs from a terminal.
pub trait Backend {
    /// Raw mode, alt screen, hidden cursor, mouse capture.
    fn enter(&mut self) -> io::Result<()>;
    /// Undo everything `enter` did. Must be safe to call more than once.
    fn leave(&mut self) -> io::Result<()>;
    /// Current size in cells.
    fn size(&self) -> (u16, u16);
    /// Waits up to `timeout` for one input; `None` on timeout.
    fn poll(&mut self, timeout: Duration) -> io::Result<Option<Input>>;
    /// Writes bytes to the terminal.
    fn write(&mut self, bytes: &[u8]) -> io::Result<()>;
}

/// Restores the terminal when dropped, exactly once.
#[derive(Debug)]
pub struct TerminalGuard<B: Backend> {
    backend: B,
    active: bool,
}

impl<B: Backend> TerminalGuard<B> {
    /// Enters the terminal state and arms the guard.
    pub fn new(mut backend: B) -> io::Result<Self> {
        backend.enter()?;
        Ok(Self {
            backend,
            active: true,
        })
    }

    /// Access to the backend.
    pub fn backend(&mut self) -> &mut B {
        &mut self.backend
    }

    /// Restores now; later calls and the drop become no-ops.
    pub fn restore(&mut self) -> io::Result<()> {
        if self.active {
            self.active = false;
            self.backend.leave()?;
        }
        Ok(())
    }
}

impl<B: Backend> Drop for TerminalGuard<B> {
    fn drop(&mut self) {
        let _ = self.restore();
    }
}

/// Installs a panic hook that runs `restore` first, then the previous hook.
/// Returns nothing; the previous hook stays chained.
pub fn install_panic_hook(restore: Arc<dyn Fn() + Send + Sync>) {
    let prev = std::panic::take_hook();
    std::panic::set_hook(Box::new(move |info| {
        restore();
        prev(info);
    }));
}

#[cfg(test)]
/// Counts how often a restore ran (used by tests and the real hook).
#[derive(Clone, Debug, Default)]
pub struct RestoreCounter(Arc<AtomicUsize>);

#[cfg(test)]
impl RestoreCounter {
    /// Records one restore.
    pub fn bump(&self) {
        self.0.fetch_add(1, Ordering::SeqCst);
    }
    /// Restores seen so far.
    pub fn get(&self) -> usize {
        self.0.load(Ordering::SeqCst)
    }
}

/// Unconditional restore of the real terminal; safe to call any time.
pub fn restore_real_terminal() {
    let mut out = io::stdout();
    let _ = execute!(
        out,
        event::DisableMouseCapture,
        cursor::Show,
        terminal::LeaveAlternateScreen
    );
    let _ = terminal::disable_raw_mode();
    let _ = out.flush();
}

/// True when both stdin and stdout are terminals.
pub fn is_tty() -> bool {
    io::stdin().is_terminal() && io::stdout().is_terminal()
}

/// crossterm-backed terminal.
#[derive(Debug, Default)]
pub struct CrosstermBackend;

impl Backend for CrosstermBackend {
    fn enter(&mut self) -> io::Result<()> {
        terminal::enable_raw_mode()?;
        execute!(
            io::stdout(),
            terminal::EnterAlternateScreen,
            cursor::Hide,
            event::EnableMouseCapture
        )
    }
    fn leave(&mut self) -> io::Result<()> {
        restore_real_terminal();
        Ok(())
    }
    fn size(&self) -> (u16, u16) {
        terminal::size().unwrap_or((80, 24))
    }
    fn poll(&mut self, timeout: Duration) -> io::Result<Option<Input>> {
        if !event::poll(timeout)? {
            return Ok(None);
        }
        Ok(convert(event::read()?))
    }
    fn write(&mut self, bytes: &[u8]) -> io::Result<()> {
        let mut o = io::stdout().lock();
        o.write_all(bytes)?;
        o.flush()
    }
}

/// Maps a crossterm event to the CLI's input type.
pub fn convert(ev: Event) -> Option<Input> {
    match ev {
        Event::Resize(w, h) => Some(Input::Resize(w, h)),
        Event::Key(k) if k.kind != KeyEventKind::Release => {
            let ctrl = k.modifiers.contains(KeyModifiers::CONTROL);
            let key = match k.code {
                KeyCode::Char('c') if ctrl => Key::CtrlC,
                KeyCode::Char(c) => Key::Char(c),
                KeyCode::Up => Key::Up,
                KeyCode::Down => Key::Down,
                KeyCode::Left => Key::Left,
                KeyCode::Right => Key::Right,
                KeyCode::Tab => Key::Tab,
                KeyCode::Enter => Key::Enter,
                KeyCode::Backspace => Key::Backspace,
                KeyCode::Esc => Key::Esc,
                _ => return None,
            };
            Some(Input::Key(key))
        }
        Event::Mouse(m) => {
            let (c, r) = (m.column, m.row);
            let kind = match m.kind {
                MouseEventKind::Down(MouseButton::Left) => MouseKind::Down(c, r),
                MouseEventKind::Drag(MouseButton::Left) => MouseKind::Drag(c, r),
                MouseEventKind::Up(MouseButton::Left) => MouseKind::Up(c, r),
                MouseEventKind::ScrollUp => MouseKind::ScrollUp,
                MouseEventKind::ScrollDown => MouseKind::ScrollDown,
                _ => return None,
            };
            Some(Input::Mouse(kind))
        }
        _ => None,
    }
}

#[cfg(test)]
/// Scripted backend for tests: records calls, replays queued input.
#[derive(Debug, Default)]
pub struct FakeBackend {
    /// Shared enter/leave counters.
    pub entered: RestoreCounter,
    /// Shared leave counter.
    pub left: RestoreCounter,
    /// Queued input.
    pub queue: std::collections::VecDeque<Input>,
    /// Bytes written.
    pub written: Vec<u8>,
    /// Reported size.
    pub size: (u16, u16),
    /// Emit `q` after this many polls (0 = never).
    pub quit_after_polls: usize,
    /// Polls seen.
    pub polls: usize,
    /// Byte length of every `write` call.
    pub sizes: Vec<usize>,
}

#[cfg(test)]
impl Backend for FakeBackend {
    fn enter(&mut self) -> io::Result<()> {
        self.entered.bump();
        Ok(())
    }
    fn leave(&mut self) -> io::Result<()> {
        self.left.bump();
        Ok(())
    }
    fn size(&self) -> (u16, u16) {
        self.size
    }
    fn poll(&mut self, _timeout: Duration) -> io::Result<Option<Input>> {
        self.polls += 1;
        if self.quit_after_polls > 0 && self.polls == self.quit_after_polls {
            return Ok(Some(Input::Key(Key::Char('q'))));
        }
        Ok(self.queue.pop_front())
    }
    fn write(&mut self, bytes: &[u8]) -> io::Result<()> {
        self.sizes.push(bytes.len());
        self.written.extend_from_slice(bytes);
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crossterm::event::{KeyEvent, MouseEvent};

    #[test]
    fn guard_restores_once_on_drop() {
        let fake = FakeBackend::default();
        let (entered, left) = (fake.entered.clone(), fake.left.clone());
        {
            let _g = TerminalGuard::new(fake).unwrap();
            assert_eq!((entered.get(), left.get()), (1, 0));
        }
        assert_eq!(left.get(), 1);
    }

    #[test]
    fn explicit_restore_is_idempotent() {
        let fake = FakeBackend::default();
        let left = fake.left.clone();
        let mut g = TerminalGuard::new(fake).unwrap();
        g.restore().unwrap();
        g.restore().unwrap();
        drop(g);
        assert_eq!(left.get(), 1);
    }

    #[test]
    fn guard_restores_when_unwinding() {
        let fake = FakeBackend::default();
        let left = fake.left.clone();
        let r = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            let _g = TerminalGuard::new(fake).unwrap();
            panic!("boom");
        }));
        assert!(r.is_err());
        assert_eq!(left.get(), 1);
    }

    #[test]
    fn panic_hook_restores_for_a_panic_in_another_thread() {
        let counter = RestoreCounter::default();
        let c2 = counter.clone();
        let prev = std::panic::take_hook();
        std::panic::set_hook(Box::new(|_| {}));
        install_panic_hook(Arc::new(move || c2.bump()));
        let h = std::thread::spawn(|| panic!("worker died"));
        assert!(h.join().is_err());
        let _ = std::panic::take_hook();
        std::panic::set_hook(prev);
        assert!(counter.get() >= 1);
    }

    #[test]
    fn converts_events() {
        let k = |code, m| Event::Key(KeyEvent::new(code, m));
        assert_eq!(
            convert(k(KeyCode::Char('c'), KeyModifiers::CONTROL)),
            Some(Input::Key(Key::CtrlC))
        );
        assert_eq!(
            convert(k(KeyCode::Tab, KeyModifiers::NONE)),
            Some(Input::Key(Key::Tab))
        );
        assert_eq!(convert(Event::Resize(3, 4)), Some(Input::Resize(3, 4)));
        let m = Event::Mouse(MouseEvent {
            kind: MouseEventKind::Down(MouseButton::Left),
            column: 5,
            row: 6,
            modifiers: KeyModifiers::NONE,
        });
        assert_eq!(convert(m), Some(Input::Mouse(MouseKind::Down(5, 6))));
        assert_eq!(convert(Event::FocusGained), None);
    }
}
