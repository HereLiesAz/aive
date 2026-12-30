//! A small JSON value that behaves like kotlinx.serialization's `JsonElement`: objects keep their
//! insertion order, a number or flag keeps the literal text it was written with, and `Display` writes the
//! compact form `JsonElement.toString()` writes (the form an action's body is hashed from).

use std::fmt;

/// A JSON value. `Lit` is a number or a flag, held as written (`1.0` stays `1.0`).
#[derive(Debug, Clone)]
pub enum Jv {
    Null,
    Str(String),
    Lit(String),
    Arr(Vec<Jv>),
    Obj(Vec<(String, Jv)>),
}

impl PartialEq for Jv {
    fn eq(&self, other: &Self) -> bool {
        match (self, other) {
            (Jv::Null, Jv::Null) => true,
            (Jv::Str(a), Jv::Str(b)) | (Jv::Lit(a), Jv::Lit(b)) => a == b,
            (Jv::Arr(a), Jv::Arr(b)) => a == b,
            // A JsonObject is a map: order does not make two objects differ.
            (Jv::Obj(a), Jv::Obj(b)) => {
                a.len() == b.len()
                    && a.iter()
                        .all(|(k, v)| b.iter().any(|(k2, v2)| k == k2 && v == v2))
            }
            _ => false,
        }
    }
}

impl Jv {
    pub fn str(text: impl Into<String>) -> Jv {
        Jv::Str(text.into())
    }

    pub fn number(n: i64) -> Jv {
        Jv::Lit(n.to_string())
    }

    pub fn get(&self, name: &str) -> Option<&Jv> {
        match self {
            Jv::Obj(entries) => entries.iter().find(|(k, _)| k == name).map(|(_, v)| v),
            _ => None,
        }
    }

    pub fn as_obj(&self) -> Option<&[(String, Jv)]> {
        match self {
            Jv::Obj(entries) => Some(entries),
            _ => None,
        }
    }

    /// The value with the keys of every object sorted, at every level.
    pub fn canonical(&self) -> Jv {
        match self {
            Jv::Obj(entries) => {
                let mut sorted: Vec<(String, Jv)> = entries
                    .iter()
                    .map(|(k, v)| (k.clone(), v.canonical()))
                    .collect();
                sorted.sort_by(|a, b| a.0.cmp(&b.0));
                Jv::Obj(sorted)
            }
            Jv::Arr(items) => Jv::Arr(items.iter().map(Jv::canonical).collect()),
            other => other.clone(),
        }
    }

    /// Parses one JSON value. `None` when the text is not exactly one value.
    pub fn parse(text: &str) -> Option<Jv> {
        let mut p = Parser {
            s: text.as_bytes(),
            i: 0,
            depth: 0,
        };
        p.ws();
        let v = p.value()?;
        p.ws();
        (p.i == p.s.len()).then_some(v)
    }
}

/// Writes `text` as a JSON string the way kotlinx does.
pub fn quote(text: &str) -> String {
    let mut out = String::with_capacity(text.len() + 2);
    out.push('"');
    for c in text.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\u{8}' => out.push_str("\\b"),
            '\t' => out.push_str("\\t"),
            '\n' => out.push_str("\\n"),
            '\u{c}' => out.push_str("\\f"),
            '\r' => out.push_str("\\r"),
            c if (c as u32) < 0x20 => out.push_str(&format!("\\u{:04x}", c as u32)),
            c => out.push(c),
        }
    }
    out.push('"');
    out
}

impl fmt::Display for Jv {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Jv::Null => f.write_str("null"),
            Jv::Str(s) => f.write_str(&quote(s)),
            Jv::Lit(s) => f.write_str(s),
            Jv::Arr(items) => {
                f.write_str("[")?;
                for (i, item) in items.iter().enumerate() {
                    if i > 0 {
                        f.write_str(",")?;
                    }
                    write!(f, "{item}")?;
                }
                f.write_str("]")
            }
            Jv::Obj(entries) => {
                f.write_str("{")?;
                for (i, (k, v)) in entries.iter().enumerate() {
                    if i > 0 {
                        f.write_str(",")?;
                    }
                    write!(f, "{}:{v}", quote(k))?;
                }
                f.write_str("}")
            }
        }
    }
}

struct Parser<'a> {
    s: &'a [u8],
    i: usize,
    depth: usize,
}

impl Parser<'_> {
    fn ws(&mut self) {
        while matches!(self.s.get(self.i), Some(b' ' | b'\t' | b'\n' | b'\r')) {
            self.i += 1;
        }
    }

    fn eat(&mut self, c: u8) -> bool {
        if self.s.get(self.i) == Some(&c) {
            self.i += 1;
            true
        } else {
            false
        }
    }

    fn value(&mut self) -> Option<Jv> {
        self.depth += 1;
        if self.depth > 512 {
            return None;
        }
        let out = match self.s.get(self.i)? {
            b'{' => self.object(),
            b'[' => self.array(),
            b'"' => self.string().map(Jv::Str),
            _ => self.number(),
        };
        self.depth -= 1;
        out
    }

    /// A value that is not a string, object or array: kotlinx reads the run of characters up to the next
    /// structural character, backslash, whitespace or control character as one literal, whatever it says (`1.`, `abc`).
    /// `null` is the null; every other literal keeps its text.
    fn number(&mut self) -> Option<Jv> {
        let start = self.i;
        while let Some(&b) = self.s.get(self.i) {
            if matches!(
                b,
                b'"' | b','
                    | b':'
                    | b'['
                    | b']'
                    | b'{'
                    | b'}'
                    | b'\\'
                    | b' '
                    | b'\t'
                    | b'\n'
                    | b'\r'
            ) || b < 0x20
            {
                break;
            }
            self.i += 1;
        }
        if self.i == start {
            return None;
        }
        let text = String::from_utf8(self.s[start..self.i].to_vec()).ok()?;
        Some(if text == "null" {
            Jv::Null
        } else {
            Jv::Lit(text)
        })
    }

    /// The four hexadecimal digits of a `\u` escape.
    fn hex(&mut self) -> Option<u32> {
        let digits = self.s.get(self.i..self.i + 4)?;
        if !digits.iter().all(u8::is_ascii_hexdigit) {
            return None;
        }
        self.i += 4;
        u32::from_str_radix(std::str::from_utf8(digits).ok()?, 16).ok()
    }

    /// The character of a `\u` escape. JSON writes one above U+FFFF as two escapes, a surrogate pair; half a pair names no character and is `?`.
    fn escaped(&mut self) -> Option<char> {
        let first = self.hex()?;
        if (0xD800..0xDC00).contains(&first) && self.s[self.i..].starts_with(b"\\u") {
            let after = self.i;
            self.i += 2;
            let second = self.hex()?;
            if (0xDC00..0xE000).contains(&second) {
                return char::from_u32(0x1_0000 + ((first - 0xD800) << 10) + (second - 0xDC00));
            }
            self.i = after;
        }
        Some(char::from_u32(first).unwrap_or('?'))
    }

    fn string(&mut self) -> Option<String> {
        self.eat(b'"').then_some(())?;
        let mut out = String::new();
        loop {
            let b = *self.s.get(self.i)?;
            self.i += 1;
            match b {
                b'"' => return Some(out),
                b'\\' => {
                    let e = *self.s.get(self.i)?;
                    self.i += 1;
                    out.push(match e {
                        b'"' | b'\\' | b'/' => e as char,
                        b'b' => '\u{8}',
                        b'f' => '\u{c}',
                        b'n' => '\n',
                        b'r' => '\r',
                        b't' => '\t',
                        b'u' => self.escaped()?,
                        _ => return None,
                    });
                }
                // kotlinx takes a raw control character (tab, newline, U+0001) inside a string as it is.
                b if b < 0x80 => out.push(b as char),
                _ => {
                    // A multi-byte UTF-8 sequence: decode it whole.
                    let start = self.i - 1;
                    let len = match b {
                        0xC0..=0xDF => 2,
                        0xE0..=0xEF => 3,
                        _ => 4,
                    };
                    let chunk = std::str::from_utf8(self.s.get(start..start + len)?).ok()?;
                    out.push_str(chunk);
                    self.i = start + len;
                }
            }
        }
    }

    fn array(&mut self) -> Option<Jv> {
        self.eat(b'[');
        let mut items = Vec::new();
        self.ws();
        if self.eat(b']') {
            return Some(Jv::Arr(items));
        }
        loop {
            self.ws();
            items.push(self.value()?);
            self.ws();
            if self.eat(b',') {
                continue;
            }
            return self.eat(b']').then_some(Jv::Arr(items));
        }
    }

    fn object(&mut self) -> Option<Jv> {
        self.eat(b'{');
        let mut entries: Vec<(String, Jv)> = Vec::new();
        self.ws();
        if self.eat(b'}') {
            return Some(Jv::Obj(entries));
        }
        loop {
            self.ws();
            let key = self.string()?;
            self.ws();
            self.eat(b':').then_some(())?;
            self.ws();
            let value = self.value()?;
            // A repeated key keeps its first position and takes the last value, as a LinkedHashMap does.
            match entries.iter_mut().find(|(k, _)| *k == key) {
                Some(slot) => slot.1 = value,
                None => entries.push((key, value)),
            }
            self.ws();
            if self.eat(b',') {
                continue;
            }
            return self.eat(b'}').then_some(Jv::Obj(entries));
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn round_trips_and_keeps_order_and_literals() {
        let v = Jv::parse(r#"{"b":1.50,"a":[true,null,"x\n\u0001"]}"#).unwrap();
        assert_eq!(
            v.to_string(),
            "{\"b\":1.50,\"a\":[true,null,\"x\\n\\u0001\"]}"
        );
        assert_eq!(
            v.canonical().to_string(),
            "{\"a\":[true,null,\"x\\n\\u0001\"],\"b\":1.50}"
        );
    }

    #[test]
    fn reads_a_bare_literal_as_kotlinx_does_and_rejects_what_it_rejects() {
        assert!(Jv::parse("{} x").is_none());
        assert!(Jv::parse("[1,]").is_none());
        assert!(Jv::parse("{\"a\"}").is_none());
        assert!(Jv::parse("{a:1}").is_none());
        // kotlinx does not check that a bare literal is a number.
        assert_eq!(Jv::parse("1."), Some(Jv::Lit("1.".into())));
        assert!(Jv::parse("[a\\b]").is_none());
        assert_eq!(Jv::parse("[abc, null]").unwrap().to_string(), "[abc,null]");
    }

    #[test]
    fn a_string_takes_raw_control_characters_and_lone_surrogates_as_kotlinx_does() {
        assert_eq!(
            Jv::parse("\"a\tb\nc\u{1}d\""),
            Some(Jv::Str("a\tb\nc\u{1}d".into()))
        );
        assert_eq!(Jv::parse(r#""\ud83d""#), Some(Jv::Str("?".into())));
        assert_eq!(Jv::parse(r#""\uD800\u0041""#), Some(Jv::Str("?A".into())));
        assert_eq!(Jv::parse(r#""\ud83d\ude00""#), Some(Jv::Str("😀".into())));
        assert_eq!(Jv::parse(r#""\ude00""#), Some(Jv::Str("?".into())));
        assert!(Jv::parse(r#""\u+123""#).is_none());
        assert_eq!(
            Jv::parse(r#""\ud83d\ud83d\ude00é\n""#),
            Some(Jv::Str("?😀é\n".into()))
        );
        assert!(Jv::parse(r#""\ud83d\u12""#).is_none());
        // The keys of an object are ordered by character: U+FF5E is below U+1F600.
        let canonical = Jv::parse(r#"{"😀":1,"～":2}"#).unwrap().canonical();
        assert_eq!(canonical.to_string(), r#"{"～":2,"😀":1}"#);
    }

    #[test]
    fn objects_equal_regardless_of_order() {
        assert_eq!(Jv::parse(r#"{"a":1,"b":2}"#), Jv::parse(r#"{"b":2,"a":1}"#));
    }
}
