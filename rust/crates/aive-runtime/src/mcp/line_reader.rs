//! Newline-terminated lines from a child's stdout without ever holding more
//! than `max_line_bytes` of one line. Ports `StdioLineReader.kt`.

use std::fmt;
use tokio::io::{AsyncBufRead, AsyncBufReadExt};

/// Why a line could not be read.
#[derive(Debug)]
pub enum LineError {
    /// The line passed the cap; the stream cannot be trusted past it.
    TooLong(usize),
    /// The underlying read failed.
    Io(std::io::Error),
}

impl fmt::Display for LineError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::TooLong(max) => {
                write!(f, "The MCP server sent a line longer than {max} bytes")
            }
            Self::Io(e) => e.fmt(f),
        }
    }
}

impl std::error::Error for LineError {}

/// A bounded line reader over any buffered async reader.
#[derive(Debug)]
pub struct LineReader<R> {
    input: R,
    max_line_bytes: usize,
    line: Vec<u8>,
}

impl<R: AsyncBufRead + Unpin> LineReader<R> {
    /// A reader that fails once a line passes `max_line_bytes`.
    pub fn new(input: R, max_line_bytes: usize) -> Self {
        Self {
            input,
            max_line_bytes,
            line: Vec::new(),
        }
    }

    /// The next line without its terminator (a trailing `\r` is dropped too),
    /// or `None` at end of stream. A final line with no newline is returned.
    pub async fn read_line(&mut self) -> Result<Option<String>, LineError> {
        self.line.clear();
        let mut saw_any = false;
        loop {
            let chunk = self.input.fill_buf().await.map_err(LineError::Io)?;
            if chunk.is_empty() {
                return Ok(saw_any.then(|| self.finish()));
            }
            saw_any = true;
            let newline = chunk.iter().position(|&b| b == b'\n');
            let body = &chunk[..newline.unwrap_or(chunk.len())];
            // Kotlin fails on the first byte that would make the line longer than the cap.
            if self.line.len() + body.len() > self.max_line_bytes {
                return Err(LineError::TooLong(self.max_line_bytes));
            }
            self.line.extend_from_slice(body);
            let used = newline.map_or(body.len(), |i| i + 1);
            self.input.consume(used);
            if newline.is_some() {
                return Ok(Some(self.finish()));
            }
        }
    }

    fn finish(&self) -> String {
        let text = String::from_utf8_lossy(&self.line);
        text.strip_suffix('\r').unwrap_or(&text).to_string()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use tokio::io::BufReader;

    fn reader(text: &'static str, max: usize) -> LineReader<BufReader<&'static [u8]>> {
        LineReader::new(BufReader::new(text.as_bytes()), max)
    }

    /// Mirrors `StdioLineReaderTest.readsLinesAndStripsReturns`.
    #[tokio::test]
    async fn reads_lines_and_strips_returns() {
        let mut r = reader("one\r\ntwo\nthree", 100);
        assert_eq!(r.read_line().await.unwrap().as_deref(), Some("one"));
        assert_eq!(r.read_line().await.unwrap().as_deref(), Some("two"));
        assert_eq!(r.read_line().await.unwrap().as_deref(), Some("three"));
        assert!(r.read_line().await.unwrap().is_none());
    }

    /// Mirrors `StdioLineReaderTest.aLineAtTheCapIsAccepted`.
    #[tokio::test]
    async fn a_line_at_the_cap_is_accepted() {
        assert_eq!(
            reader("abcd\n", 4).read_line().await.unwrap().as_deref(),
            Some("abcd")
        );
    }

    /// Mirrors `StdioLineReaderTest.aLineOverTheCapFailsBeforeItIsHeldInFull`.
    #[tokio::test]
    async fn a_line_over_the_cap_fails() {
        assert!(matches!(
            reader("abcde\n", 4).read_line().await,
            Err(LineError::TooLong(4))
        ));
        assert!(matches!(
            reader("abcde", 4).read_line().await,
            Err(LineError::TooLong(4))
        ));
    }

    /// Mirrors `StdioLineReaderTest.anEndlessLineIsAbandonedAfterTheFirstByteBeyondTheCap`:
    /// an endless stream is abandoned having read only what one buffer fill took.
    #[tokio::test]
    async fn an_endless_line_is_abandoned_after_one_buffer_fill() {
        use std::pin::Pin;
        use std::task::{Context, Poll};
        use tokio::io::{AsyncRead, ReadBuf};

        struct Endless(std::sync::Arc<std::sync::atomic::AtomicU64>);
        impl AsyncRead for Endless {
            fn poll_read(
                self: Pin<&mut Self>,
                _: &mut Context<'_>,
                buf: &mut ReadBuf<'_>,
            ) -> Poll<std::io::Result<()>> {
                let n = buf.remaining();
                buf.put_slice(&vec![b'a'; n]);
                self.0
                    .fetch_add(n as u64, std::sync::atomic::Ordering::Relaxed);
                Poll::Ready(Ok(()))
            }
        }
        let consumed = std::sync::Arc::new(std::sync::atomic::AtomicU64::new(0));
        let mut r = LineReader::new(BufReader::new(Endless(consumed.clone())), 4);
        assert!(matches!(r.read_line().await, Err(LineError::TooLong(4))));
        let n = consumed.load(std::sync::atomic::Ordering::Relaxed);
        assert!(n <= 64 * 1024, "read {n} bytes");
    }

    #[tokio::test]
    async fn invalid_utf8_is_replaced_not_fatal() {
        let mut r = LineReader::new(BufReader::new(&b"a\xffb\n"[..]), 10);
        assert_eq!(r.read_line().await.unwrap().as_deref(), Some("a\u{fffd}b"));
    }
}
