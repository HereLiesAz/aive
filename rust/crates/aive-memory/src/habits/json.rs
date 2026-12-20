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
                sorted.sort_by(|a, b| a.0.encode_utf16().cmp(b.0.encode_utf16()));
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

/// A Kotlin `String` is UTF-16 and may hold a lone surrogate (`"\\ud83d"`, `"\\ud800\\u0041"`). It cannot be a Rust
/// `String`; wherever Kotlin writes it as UTF-8 (the hash of an action's body, the bank) the encoder writes `?`, so that
/// is what a lone surrogate becomes here.
fn utf16_to_text(units: &[u16]) -> String {
    char::decode_utf16(units.iter().copied())
        .map(|r| r.unwrap_or('?'))
        .collect()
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

    fn string(&mut self) -> Option<String> {
        self.eat(b'"').then_some(())?;
        let mut units: Vec<u16> = Vec::new();
        loop {
            let b = *self.s.get(self.i)?;
            self.i += 1;
            match b {
                b'"' => return Some(utf16_to_text(&units)),
                b'\\' => {
                    let e = *self.s.get(self.i)?;
                    self.i += 1;
                    let unit = match e {
                        b'"' => b'"' as u16,
                        b'\\' => b'\\' as u16,
                        b'/' => b'/' as u16,
                        b'b' => 8,
                        b'f' => 12,
                        b'n' => 10,
                        b'r' => 13,
                        b't' => 9,
                        b'u' => {
                            let hex = self.s.get(self.i..self.i + 4)?;
                            if !hex.iter().all(u8::is_ascii_hexdigit) {
                                return None;
                            }
                            self.i += 4;
                            u16::from_str_radix(std::str::from_utf8(hex).ok()?, 16).ok()?
                        }
                        _ => return None,
                    };
                    units.push(unit);
                }
                // kotlinx takes a raw control character (tab, newline, U+0001) inside a string as it is.
                b if b < 0x80 => units.push(b as u16),
                _ => {
                    // A multi-byte UTF-8 sequence: decode it whole.
                    let start = self.i - 1;
                    let len = match b {
                        0xC0..=0xDF => 2,
                        0xE0..=0xEF => 3,
                        _ => 4,
                    };
                    let chunk = std::str::from_utf8(self.s.get(start..start + len)?).ok()?;
                    units.extend(chunk.encode_utf16());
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
    }

    #[test]
    fn objects_equal_regardless_of_order() {
        assert_eq!(Jv::parse(r#"{"a":1,"b":2}"#), Jv::parse(r#"{"b":2,"a":1}"#));
    }
}
