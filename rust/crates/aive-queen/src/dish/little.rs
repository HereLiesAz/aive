//! The language of the program family: one line of whole-number arithmetic, with no way to repeat anything. Parts may
//! be named first, `x = a + b; x * 2`. It is parsed and run here, so a model's program is really run and can reach
//! nothing.

use serde::{Deserialize, Serialize};

/// A line longer than this, in bytes, is not read. It also bounds how deep the parser can go.
const LONGEST: usize = 400;

/// One case: the numbers a line is given, in the order of its names, and what it must make of them.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub(crate) struct Case {
    pub(crate) with: Vec<i64>,
    pub(crate) gives: i64,
}

#[derive(Debug, Clone, Copy)]
enum Op {
    Add,
    Take,
    Times,
    Over,
    Left,
    Less,
    AtMost,
    More,
    AtLeast,
    Same,
    Differ,
}

#[derive(Debug, Clone, Copy)]
enum Function {
    If,
    Min,
    Max,
    Abs,
}

#[derive(Debug)]
enum Expr {
    Number(i64),
    /// A value by its place among the given names and then the parts named so far.
    Value(usize),
    Negate(Box<Expr>),
    Both(Op, Box<Expr>, Box<Expr>),
    Call(Function, Vec<Expr>),
}

struct Line {
    parts: Vec<Expr>,
    result: Expr,
}

struct Parser<'a> {
    text: &'a [u8],
    at: usize,
    names: Vec<String>,
}

impl Parser<'_> {
    fn space(&mut self) {
        while self.text.get(self.at).is_some_and(u8::is_ascii_whitespace) {
            self.at += 1;
        }
    }

    fn eat(&mut self, token: &str) -> bool {
        self.space();
        let found = self.text[self.at..].starts_with(token.as_bytes());
        if found {
            self.at += token.len();
        }
        found
    }

    fn word(&mut self) -> Option<String> {
        self.space();
        let from = self.at;
        if !self.text.get(from).is_some_and(u8::is_ascii_alphabetic) {
            return None;
        }
        while self
            .text
            .get(self.at)
            .is_some_and(|c| c.is_ascii_alphanumeric() || *c == b'_')
        {
            self.at += 1;
        }
        Some(String::from_utf8_lossy(&self.text[from..self.at]).into_owned())
    }

    /// The name of `name = `, when that comes next.
    fn naming(&mut self) -> Option<String> {
        let from = self.at;
        if let Some(name) = self.word() {
            if self.eat("=") && self.text.get(self.at) != Some(&b'=') {
                return Some(name);
            }
        }
        self.at = from;
        None
    }

    fn line(&mut self) -> Option<Line> {
        let mut parts = Vec::new();
        while let Some(name) = self.naming() {
            parts.push(self.expr()?);
            if !self.eat(";") {
                return None;
            }
            self.names.push(name);
        }
        let result = self.expr()?;
        self.space();
        (self.at == self.text.len()).then_some(Line { parts, result })
    }

    fn expr(&mut self) -> Option<Expr> {
        let left = self.sum()?;
        // The longer signs first, so that `<=` is not read as `<`.
        let signs = [
            ("<=", Op::AtMost),
            (">=", Op::AtLeast),
            ("==", Op::Same),
            ("!=", Op::Differ),
            ("<", Op::Less),
            (">", Op::More),
        ];
        for (sign, op) in signs {
            if self.eat(sign) {
                return Some(Expr::Both(op, Box::new(left), Box::new(self.sum()?)));
            }
        }
        Some(left)
    }

    fn sum(&mut self) -> Option<Expr> {
        let mut left = self.term()?;
        loop {
            let op = if self.eat("+") {
                Op::Add
            } else if self.eat("-") {
                Op::Take
            } else {
                return Some(left);
            };
            left = Expr::Both(op, Box::new(left), Box::new(self.term()?));
        }
    }

    fn term(&mut self) -> Option<Expr> {
        let mut left = self.factor()?;
        loop {
            let op = if self.eat("*") {
                Op::Times
            } else if self.eat("/") {
                Op::Over
            } else if self.eat("%") {
                Op::Left
            } else {
                return Some(left);
            };
            left = Expr::Both(op, Box::new(left), Box::new(self.factor()?));
        }
    }

    fn factor(&mut self) -> Option<Expr> {
        if self.eat("-") {
            return Some(Expr::Negate(Box::new(self.factor()?)));
        }
        if self.eat("(") {
            let inner = self.expr()?;
            return self.eat(")").then_some(inner);
        }
        self.space();
        if self.text.get(self.at).is_some_and(u8::is_ascii_digit) {
            let from = self.at;
            while self.text.get(self.at).is_some_and(u8::is_ascii_digit) {
                self.at += 1;
            }
            let digits = std::str::from_utf8(&self.text[from..self.at]).ok()?;
            return digits.parse().ok().map(Expr::Number);
        }
        let word = self.word()?;
        if !self.eat("(") {
            let at = self.names.iter().rposition(|name| *name == word)?;
            return Some(Expr::Value(at));
        }
        let (function, takes) = match word.as_str() {
            "if" => (Function::If, 3),
            "min" => (Function::Min, 2),
            "max" => (Function::Max, 2),
            "abs" => (Function::Abs, 1),
            _ => return None,
        };
        let mut given = vec![self.expr()?];
        while self.eat(",") {
            given.push(self.expr()?);
        }
        (self.eat(")") && given.len() == takes).then_some(Expr::Call(function, given))
    }
}

fn parse(text: &str, names: &[String]) -> Option<Line> {
    if text.len() > LONGEST {
        return None;
    }
    let text = text.to_ascii_lowercase();
    Parser {
        text: text.as_bytes(),
        at: 0,
        names: names.to_vec(),
    }
    .line()
}

/// The value of an expression; `None` when a number grows too large or something is divided by nothing.
fn value(expr: &Expr, values: &[i64]) -> Option<i64> {
    Some(match expr {
        Expr::Number(n) => *n,
        Expr::Value(at) => *values.get(*at)?,
        Expr::Negate(inner) => value(inner, values)?.checked_neg()?,
        Expr::Both(op, left, right) => {
            let (l, r) = (value(left, values)?, value(right, values)?);
            match op {
                Op::Add => l.checked_add(r)?,
                Op::Take => l.checked_sub(r)?,
                Op::Times => l.checked_mul(r)?,
                Op::Over => l.checked_div(r)?,
                Op::Left => l.checked_rem(r)?,
                Op::Less => i64::from(l < r),
                Op::AtMost => i64::from(l <= r),
                Op::More => i64::from(l > r),
                Op::AtLeast => i64::from(l >= r),
                Op::Same => i64::from(l == r),
                Op::Differ => i64::from(l != r),
            }
        }
        // Only the branch taken is worked out.
        Expr::Call(Function::If, given) => {
            let taken = if value(&given[0], values)? != 0 { 1 } else { 2 };
            value(&given[taken], values)?
        }
        Expr::Call(Function::Min, given) => {
            value(&given[0], values)?.min(value(&given[1], values)?)
        }
        Expr::Call(Function::Max, given) => {
            value(&given[0], values)?.max(value(&given[1], values)?)
        }
        Expr::Call(Function::Abs, given) => value(&given[0], values)?.checked_abs()?,
    })
}

impl Line {
    fn run(&self, with: &[i64]) -> Option<i64> {
        let mut values = with.to_vec();
        for part in &self.parts {
            let next = value(part, &values)?;
            values.push(next);
        }
        value(&self.result, &values)
    }
}

/// What `text` gives on every case, as one comparable text, `x` where it gives nothing; "" when it cannot be read.
pub(crate) fn does(text: &str, names: &[String], cases: &[Case]) -> String {
    let Some(line) = parse(text, names) else {
        return String::new();
    };
    let given: Vec<String> = cases
        .iter()
        .map(|case| {
            line.run(&case.with)
                .map_or_else(|| "x".to_owned(), |n| n.to_string())
        })
        .collect();
    given.join(",")
}

/// Whether what a line gave, as `does` writes it, is right on the first `many` cases.
pub(crate) fn right(gave: &str, cases: &[Case], many: usize) -> bool {
    let gave: Vec<&str> = gave.split(',').collect();
    gave.len() == cases.len()
        && cases
            .iter()
            .zip(&gave)
            .take(many)
            .all(|(case, given)| *given == case.gives.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn run(text: &str, a: i64, b: i64) -> String {
        let names = ["a".to_owned(), "b".to_owned()];
        let case = Case {
            with: vec![a, b],
            gives: 0,
        };
        does(text, &names, &[case])
    }

    #[test]
    fn a_line_is_parsed_and_run() {
        assert_eq!(run("a + b * 2", 1, 3), "7");
        assert_eq!(run("x = a + b; x = x * x; x - 1", 1, 2), "8");
        assert_eq!(run("IF(a <= b, max(a, b), abs(a - b) % 3)", 2, 5), "5");
        assert_eq!(run("-a / 2", 7, 0), "-3");
        assert_eq!(run("a / b", 1, 0), "x");
        assert_eq!(run("if(b == 0, a, a / b)", 4, 0), "4");
    }

    #[test]
    fn what_cannot_be_read_is_no_answer() {
        for text in [
            "", "c + 1", "a +", "a b", "min(a)", "for(a)", "x = a", "x = x; 1", "a = = b",
        ] {
            assert_eq!(run(text, 1, 1), "", "{text}");
        }
        assert_eq!(run(&"(".repeat(10_000), 1, 1), "");
        assert_eq!(run("a * 9999999999 * 9999999999", 9_999_999, 1), "x");
    }
}
