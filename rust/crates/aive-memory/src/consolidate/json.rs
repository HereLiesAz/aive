//! The `kotlinx.serialization` JSON element the action memory text leans on, reproduced exactly where the text can see it.
//!
//! An action's argument is banked as `Json.parseToJsonElement(value).toString()` text and read back the same way, so what matters is
//! the tree the strict (non-lenient) default `Json` builds and how `JsonElement.toString` prints it:
//!
//! - a number, `true`, `false` or any bare word is a **literal that keeps its text** (`1.0` stays `1.0`, `1e5` stays `1e5`), told from a
//!   string by `is_string`; `null` is `JsonNull`. The tree reader reads a bare literal as the run of characters that are none of
//!   `" : , [ ] { } \`, whitespace or an ASCII control character, and checks nothing else about it;
//! - an object keeps its keys in order, a repeated key replaces the earlier value where the earlier one stood;
//! - equality is the Kotlin one: a literal is equal by text and `is_string`, an object as a map (order does not count), an array as a list;
//! - printing is compact, a string escapes `"`, `\` and the control characters below U+0020 (`\b \t \n \f \r` short, the rest `\u00XX`)
//!   and nothing else.
//!
//! A lone surrogate escape (`\ud800` alone) is a Kotlin `String` that cannot be written to UTF-8; here it reads as U+FFFD.

/// What `Json.parseToJsonElement` throws.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct JsonError;

/// `JsonElement`.
#[derive(Debug, Clone)]
pub enum Json {
    /// `JsonNull`.
    Null,
    /// `JsonLiteral`: the text as written (unquoted for a number or a bare word) and whether it was a string.
    Lit {
        content: String,
        is_string: bool,
    },
    Array(Vec<Json>),
    /// Entries in insertion order.
    Object(Vec<(String, Json)>),
}

impl Json {
    /// `JsonPrimitive(text)`.
    pub fn string(text: &str) -> Json {
        Json::Lit {
            content: text.to_string(),
            is_string: true,
        }
    }

    /// `JsonPrimitive(flag)`.
    pub fn boolean(flag: bool) -> Json {
        Json::Lit {
            content: flag.to_string(),
            is_string: false,
        }
    }

    /// `Json.parseToJsonElement`, or `Err` where it throws.
    pub fn parse(text: &str) -> Result<Json, JsonError> {
        let mut p = Parser {
            chars: text.chars().collect(),
            at: 0,
        };
        let value = p.value()?;
        p.skip_whitespace();
        if p.at == p.chars.len() {
            Ok(value)
        } else {
            Err(JsonError)
        }
    }

    /// `JsonPrimitive` with `isString`, the content of a string literal; `None` for anything else.
    pub fn as_string(&self) -> Option<&str> {
        match self {
            Json::Lit {
                content,
                is_string: true,
            } => Some(content),
            _ => None,
        }
    }
}

impl std::fmt::Display for Json {
    /// `JsonElement.toString`.
    fn fmt(&self, out: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Json::Null => out.write_str("null"),
            Json::Lit {
                content,
                is_string: false,
            } => out.write_str(content),
            Json::Lit { content, .. } => print_quoted(out, content),
            Json::Array(items) => {
                out.write_str("[")?;
                for (i, item) in items.iter().enumerate() {
                    if i > 0 {
                        out.write_str(",")?;
                    }
                    write!(out, "{item}")?;
                }
                out.write_str("]")
            }
            Json::Object(entries) => {
                out.write_str("{")?;
                for (i, (key, value)) in entries.iter().enumerate() {
                    if i > 0 {
                        out.write_str(",")?;
                    }
                    print_quoted(out, key)?;
                    write!(out, ":{value}")?;
                }
                out.write_str("}")
            }
        }
    }
}

fn print_quoted(out: &mut std::fmt::Formatter<'_>, value: &str) -> std::fmt::Result {
    out.write_str("\"")?;
    for c in value.chars() {
        match c {
            '"' => out.write_str("\\\"")?,
            '\\' => out.write_str("\\\\")?,
            '\u{8}' => out.write_str("\\b")?,
            '\t' => out.write_str("\\t")?,
            '\n' => out.write_str("\\n")?,
            '\u{c}' => out.write_str("\\f")?,
            '\r' => out.write_str("\\r")?,
            c if (c as u32) < 0x20 => write!(out, "\\u{:04x}", c as u32)?,
            c => write!(out, "{c}")?,
        }
    }
    out.write_str("\"")
}

impl PartialEq for Json {
    /// `JsonElement.equals`: literals by text and `isString`, objects as maps, arrays as lists.
    fn eq(&self, other: &Json) -> bool {
        match (self, other) {
            (Json::Null, Json::Null) => true,
            (
                Json::Lit {
                    content: a,
                    is_string: x,
                },
                Json::Lit {
                    content: b,
                    is_string: y,
                },
            ) => x == y && a == b,
            (Json::Array(a), Json::Array(b)) => a == b,
            (Json::Object(a), Json::Object(b)) => {
                a.len() == b.len()
                    && a.iter()
                        .all(|(k, v)| b.iter().any(|(k2, v2)| k == k2 && v == v2))
            }
            _ => false,
        }
    }
}

impl Eq for Json {}

struct Parser {
    chars: Vec<char>,
    at: usize,
}

impl Parser {
    fn skip_whitespace(&mut self) {
        while matches!(self.chars.get(self.at), Some(' ' | '\n' | '\r' | '\t')) {
            self.at += 1;
        }
    }

    fn peek(&mut self) -> Option<char> {
        self.skip_whitespace();
        self.chars.get(self.at).copied()
    }

    /// A character the tree reader takes into a bare literal.
    fn is_bare(c: char) -> bool {
        !matches!(
            c,
            '"' | ':' | ',' | '[' | ']' | '{' | '}' | '\\' | '\0'..=' '
        )
    }

    fn value(&mut self) -> Result<Json, JsonError> {
        match self.peek().ok_or(JsonError)? {
            '{' => self.object(),
            '[' => self.array(),
            '"' => Ok(Json::Lit {
                content: self.string()?,
                is_string: true,
            }),
            c if Self::is_bare(c) => {
                let start = self.at;
                while self.chars.get(self.at).is_some_and(|&c| Self::is_bare(c)) {
                    self.at += 1;
                }
                let content: String = self.chars[start..self.at].iter().collect();
                Ok(if content == "null" {
                    Json::Null
                } else {
                    Json::Lit {
                        content,
                        is_string: false,
                    }
                })
            }
            _ => Err(JsonError),
        }
    }

    fn array(&mut self) -> Result<Json, JsonError> {
        self.at += 1;
        let mut items = Vec::new();
        if self.peek() == Some(']') {
            self.at += 1;
            return Ok(Json::Array(items));
        }
        loop {
            items.push(self.value()?);
            match self.peek().ok_or(JsonError)? {
                ',' => self.at += 1,
                ']' => {
                    self.at += 1;
                    return Ok(Json::Array(items));
                }
                _ => return Err(JsonError),
            }
        }
    }

    fn object(&mut self) -> Result<Json, JsonError> {
        self.at += 1;
        let mut entries: Vec<(String, Json)> = Vec::new();
        if self.peek() == Some('}') {
            self.at += 1;
            return Ok(Json::Object(entries));
        }
        loop {
            if self.peek() != Some('"') {
                return Err(JsonError);
            }
            let key = self.string()?;
            if self.peek() != Some(':') {
                return Err(JsonError);
            }
            self.at += 1;
            let value = self.value()?;
            match entries.iter_mut().find(|(k, _)| *k == key) {
                Some(slot) => slot.1 = value,
                None => entries.push((key, value)),
            }
            match self.peek().ok_or(JsonError)? {
                ',' => self.at += 1,
                '}' => {
                    self.at += 1;
                    return Ok(Json::Object(entries));
                }
                _ => return Err(JsonError),
            }
        }
    }

    /// A quoted string, the cursor on its opening quote.
    fn string(&mut self) -> Result<String, JsonError> {
        self.at += 1;
        let mut out = String::new();
        loop {
            let c = *self.chars.get(self.at).ok_or(JsonError)?;
            self.at += 1;
            match c {
                '"' => return Ok(out),
                '\\' => {
                    let e = *self.chars.get(self.at).ok_or(JsonError)?;
                    self.at += 1;
                    match e {
                        '"' => out.push('"'),
                        '\\' => out.push('\\'),
                        '/' => out.push('/'),
                        'b' => out.push('\u{8}'),
                        'f' => out.push('\u{c}'),
                        'n' => out.push('\n'),
                        'r' => out.push('\r'),
                        't' => out.push('\t'),
                        'u' => {
                            let unit = self.hex4()?;
                            if (0xD800..0xDC00).contains(&unit)
                                && self.chars.get(self.at) == Some(&'\\')
                                && self.chars.get(self.at + 1) == Some(&'u')
                            {
                                let save = self.at;
                                self.at += 2;
                                let low = self.hex4()?;
                                if (0xDC00..0xE000).contains(&low) {
                                    let cp = 0x10000 + ((unit - 0xD800) << 10) + (low - 0xDC00);
                                    out.push(char::from_u32(cp).ok_or(JsonError)?);
                                    continue;
                                }
                                self.at = save;
                            }
                            out.push(char::from_u32(unit).unwrap_or('\u{FFFD}'));
                        }
                        _ => return Err(JsonError),
                    }
                }
                c => out.push(c),
            }
        }
    }

    fn hex4(&mut self) -> Result<u32, JsonError> {
        let mut unit = 0;
        for _ in 0..4 {
            let d = self
                .chars
                .get(self.at)
                .and_then(|c| c.to_digit(16))
                .ok_or(JsonError)?;
            self.at += 1;
            unit = unit * 16 + d;
        }
        Ok(unit)
    }
}
