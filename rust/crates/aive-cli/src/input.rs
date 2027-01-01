//! Backend-independent input events.

/// A key.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Key {
    /// A character.
    Char(char),
    /// Arrow up.
    Up,
    /// Arrow down.
    Down,
    /// Arrow left.
    Left,
    /// Arrow right.
    Right,
    /// Tab.
    Tab,
    /// Enter.
    Enter,
    /// Backspace.
    Backspace,
    /// Escape.
    Esc,
    /// Ctrl-C.
    CtrlC,
}

/// A mouse event (left button only) in cell coordinates.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum MouseKind {
    /// Button pressed.
    Down(u16, u16),
    /// Moved while pressed.
    Drag(u16, u16),
    /// Button released.
    Up(u16, u16),
    /// Wheel up.
    ScrollUp,
    /// Wheel down.
    ScrollDown,
}

/// One input event.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Input {
    /// Key press.
    Key(Key),
    /// Mouse.
    Mouse(MouseKind),
    /// Terminal resized.
    Resize(u16, u16),
}
