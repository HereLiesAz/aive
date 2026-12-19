//! A bounded server-sent-events parser. Same rules as Kotlin's
//! `postServerSentEvents`: a blank line dispatches, `:` lines are comments,
//! `event:` names, `data:` lines join with `\n` after one leading space is
//! dropped, an event with no data is not dispatched, and a pending event is
//! dispatched at the end. Memory is capped on a single line and in total.

use std::fmt;

/// One dispatched event.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct SseEvent {
    /// The `event:` name, when given.
    pub event: Option<String>,
    /// The joined `data:` lines.
    pub data: String,
}

/// A cap was exceeded.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SseError {
    /// One line was longer than the cap.
    LineTooLong,
    /// More bytes arrived than the total cap.
    StreamTooLarge,
}

impl fmt::Display for SseError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::LineTooLong => write!(f, "an event-stream line exceeded the line cap"),
            Self::StreamTooLarge => write!(f, "the event stream exceeded the size cap"),
        }
    }
}

impl std::error::Error for SseError {}

/// Incremental parser; feed it bytes as they arrive.
#[derive(Debug)]
pub struct SseParser {
    line: Vec<u8>,
    event: Option<String>,
    data: String,
    total: u64,
    max_line: usize,
    max_total: u64,
}

impl SseParser {
    /// A parser with the given caps (Kotlin: 1 MiB lines, 64 MiB total).
    pub fn new(max_line_bytes: usize, max_total_bytes: u64) -> Self {
        Self {
            line: Vec::new(),
            event: None,
            data: String::new(),
            total: 0,
            max_line: max_line_bytes,
            max_total: max_total_bytes,
        }
    }

    /// Feeds bytes; completed events are appended to `out`.
    pub fn push(&mut self, bytes: &[u8], out: &mut Vec<SseEvent>) -> Result<(), SseError> {
        self.total += bytes.len() as u64;
        if self.total > self.max_total {
            return Err(SseError::StreamTooLarge);
        }
        for &b in bytes {
            if b == b'\n' {
                if self.line.last() == Some(&b'\r') {
                    self.line.pop();
                }
                let line = String::from_utf8_lossy(&self.line).into_owned();
                self.line.clear();
                self.handle(&line, out);
            } else {
                if self.line.len() >= self.max_line {
                    return Err(SseError::LineTooLong);
                }
                self.line.push(b);
            }
        }
        Ok(())
    }

    /// End of stream: a final unterminated line and pending event are dispatched.
    pub fn finish(&mut self, out: &mut Vec<SseEvent>) {
        if !self.line.is_empty() {
            let line = String::from_utf8_lossy(&self.line).into_owned();
            self.line.clear();
            self.handle(&line, out);
        }
        self.dispatch(out);
    }

    fn handle(&mut self, line: &str, out: &mut Vec<SseEvent>) {
        if line.is_empty() {
            self.dispatch(out);
        } else if line.starts_with(':') {
        } else if let Some(name) = line.strip_prefix("event:") {
            self.event = Some(name.trim().to_string());
        } else if let Some(d) = line.strip_prefix("data:") {
            if !self.data.is_empty() {
                self.data.push('\n');
            }
            self.data.push_str(d.strip_prefix(' ').unwrap_or(d));
        }
    }

    fn dispatch(&mut self, out: &mut Vec<SseEvent>) {
        if !self.data.is_empty() {
            out.push(SseEvent {
                event: self.event.take(),
                data: std::mem::take(&mut self.data),
            });
        }
        self.event = None;
        self.data.clear();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn all(chunks: &[&[u8]]) -> Vec<SseEvent> {
        let mut p = SseParser::new(1024, 1 << 20);
        let mut out = Vec::new();
        for c in chunks {
            p.push(c, &mut out).unwrap();
        }
        p.finish(&mut out);
        out
    }

    fn ev(event: Option<&str>, data: &str) -> SseEvent {
        SseEvent {
            event: event.map(String::from),
            data: data.into(),
        }
    }

    #[test]
    fn events_comments_names_and_multiline_data() {
        let got = all(&[b": hi\nevent: delta\ndata: one\ndata:two\n\ndata: x\r\n\r\n"]);
        assert_eq!(got, vec![ev(Some("delta"), "one\ntwo"), ev(None, "x")]);
    }

    #[test]
    fn splitting_the_bytes_anywhere_changes_nothing() {
        let whole = b"event: a\ndata: {\"k\":\"\xc3\xa9\"}\n\ndata: [DONE]\n\n";
        let expect = all(&[whole]);
        for cut in 1..whole.len() {
            assert_eq!(all(&[&whole[..cut], &whole[cut..]]), expect, "cut at {cut}");
        }
        assert_eq!(expect.len(), 2);
        assert_eq!(expect[0].data, "{\"k\":\"é\"}");
    }

    #[test]
    fn an_event_without_data_is_not_dispatched_and_the_tail_is_flushed() {
        assert_eq!(
            all(&[b"event: lonely\n\ndata: tail"]),
            vec![ev(None, "tail")]
        );
        assert_eq!(all(&[b"data:\n\n"]), vec![]);
    }

    #[test]
    fn caps_are_enforced() {
        let mut p = SseParser::new(8, 1 << 20);
        let mut out = Vec::new();
        assert_eq!(
            p.push(b"data: 123456789", &mut out),
            Err(SseError::LineTooLong)
        );
        let mut p = SseParser::new(1024, 10);
        assert_eq!(
            p.push(b"data: abcdefghij\n", &mut out),
            Err(SseError::StreamTooLarge)
        );
    }
}
