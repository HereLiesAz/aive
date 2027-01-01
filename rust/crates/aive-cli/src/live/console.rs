//! The engine's menus (`:`): what the keeper can do as things stand. The engine
//! says what is offered; this only draws it and sends back the choice, down the
//! keeper's own line. Something to say yes to is read to its end first.

use super::app::{Live, Mode, OBJECTIVE_MAX};
use super::link::{Ask, Tag};
use super::screen;
use crate::input::Key;
use serde_json::{json, Value};

/// One screen of the console.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum View {
    /// Things to choose from.
    Menu {
        /// Its heading.
        title: String,
        /// Each with `label`, `do`, and maybe `input` or `ask`.
        items: Vec<Value>,
        /// The highlighted one.
        at: usize,
    },
    /// Something to read.
    Read {
        /// Its heading.
        title: String,
        /// All of it.
        lines: Vec<String>,
        /// What `y` does, once it has all been drawn.
        yes: Option<Value>,
        /// What `n` does.
        no: Option<Value>,
        /// Lines above the screen.
        scroll: usize,
        /// Lines drawn so far, from the top with none skipped.
        read: usize,
    },
    /// Typing what a choice needs.
    Input {
        /// What is asked for.
        prompt: String,
        /// Sent with what is typed.
        send: Value,
        /// What is typed so far.
        text: String,
    },
    /// Asking before a choice is sent.
    Sure {
        /// The question.
        question: String,
        /// Sent on a yes.
        send: Value,
        /// The question has been on screen.
        shown: bool,
    },
}

/// The open console: the views entered, the last one shown.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Console {
    /// Innermost last.
    pub views: Vec<View>,
    /// The number of the request whose answer is awaited.
    pub waiting: Option<u32>,
}

fn s<'a>(v: &'a Value, key: &str) -> &'a str {
    v.get(key).and_then(Value::as_str).unwrap_or_default()
}

impl View {
    /// The view an answer holds, if it holds one.
    fn of(value: &Value) -> Option<View> {
        let title = s(value, "title").to_owned();
        if let Some(items) = value["items"].as_array() {
            return Some(View::Menu {
                title,
                items: items.clone(),
                at: 0,
            });
        }
        let lines = value["lines"].as_array()?;
        let offer = |key| value.get(key).filter(|o| o.is_object()).cloned();
        Some(View::Read {
            title,
            lines: lines
                .iter()
                .filter_map(|l| l.as_str().map(str::to_owned))
                .collect(),
            yes: offer("yes"),
            no: offer("no"),
            scroll: 0,
            read: 0,
        })
    }

    /// The keys it takes, for the foot of the screen.
    pub fn keys(&self) -> String {
        match self {
            View::Menu { .. } => "j k move   Enter choose   Esc back".into(),
            View::Read { yes, no, .. } => {
                let mut keys = "j k Space scroll".to_owned();
                for offer in [yes, no].into_iter().flatten() {
                    keys.push_str("   ");
                    keys.push_str(s(offer, "label"));
                }
                keys + "   Esc back"
            }
            View::Input { .. } => "Enter send   Esc back".into(),
            View::Sure { .. } => "y yes   any other key leaves it".into(),
        }
    }
}

/// A read view's lines as the screen's width draws them.
pub fn wrapped(lines: &[String], width: usize) -> Vec<String> {
    lines
        .iter()
        .flat_map(|line| screen::wrap(&screen::spelled(line), width))
        .collect()
}

impl Live {
    /// Sends `message` for the console, which waits for the answer.
    fn console_send(&mut self, console: &mut Console, message: Value) -> Vec<Ask> {
        self.console_asked = self.console_asked.wrapping_add(1);
        console.waiting = Some(self.console_asked);
        self.note.clear();
        vec![Ask::line(Tag::Console(self.console_asked), message)]
    }

    /// `:` opens it, on the chosen swarm where there is one.
    pub(super) fn open_console(&mut self) -> Vec<Ask> {
        if !self.approver {
            self.note = if self.owned {
                "This needs your terminal passphrase: start aive-cli again and type it."
            } else {
                "Only the terminal that started its engine has this."
            }
            .into();
            return Vec::new();
        }
        let run = self.chosen_swarm().unwrap_or_default();
        let mut console = Console::default();
        let asks = self.console_send(
            &mut console,
            json!({ "console": { "op": "open", "run": run } }),
        );
        self.mode = Mode::Console(Box::new(console));
        asks
    }

    /// An answer for the console; one it no longer waits for only has its words
    /// said.
    pub(super) fn took_console(&mut self, number: u32, result: Result<Value, String>) {
        self.dirty = true;
        let waited = matches!(&self.mode, Mode::Console(c) if c.waiting == Some(number));
        let value = match result {
            Ok(value) => value,
            Err(why) => {
                self.note = why;
                if let Mode::Console(console) = &mut self.mode {
                    if waited {
                        console.waiting = None;
                        if console.views.is_empty() {
                            self.mode = Mode::Browse;
                        }
                    }
                }
                return;
            }
        };
        if !s(&value, "said").is_empty() {
            self.note = s(&value, "said").to_owned();
        }
        if !waited {
            return;
        }
        let Mode::Console(console) = &mut self.mode else {
            return;
        };
        console.waiting = None;
        // What was typed or asked has been dealt with.
        while matches!(
            console.views.last(),
            Some(View::Input { .. } | View::Sure { .. })
        ) {
            console.views.pop();
        }
        match View::of(&value) {
            Some(view) => console.views.push(view),
            None => {
                self.mode = Mode::Browse;
                self.forget_read();
            }
        }
    }

    /// One key while the console is open.
    pub(super) fn console_key(&mut self, k: Key, mut console: Box<Console>) -> Vec<Ask> {
        if console.waiting.is_some() {
            if k != Key::Esc {
                self.mode = Mode::Console(console);
            }
            return Vec::new();
        }
        let width = usize::from(self.size().0);
        let page = screen::window(self);
        let Some(view) = console.views.pop() else {
            return Vec::new();
        };
        let mut send = None;
        // The view stays unless the key leaves it; `next` goes on top of it.
        let mut stay = true;
        let mut next = None;
        let view = match view {
            View::Menu {
                title,
                items,
                mut at,
            } => {
                match k {
                    Key::Esc | Key::Char('q') => stay = false,
                    Key::Up | Key::Char('k') => at = at.saturating_sub(1),
                    Key::Down | Key::Char('j') => {
                        at = (at + 1).min(items.len().saturating_sub(1));
                    }
                    Key::Enter => {
                        if let Some(item) = items.get(at) {
                            let choice = item["do"].clone();
                            if !s(item, "input").is_empty() {
                                next = Some(View::Input {
                                    prompt: s(item, "input").to_owned(),
                                    send: choice,
                                    text: String::new(),
                                });
                            } else if !s(item, "ask").is_empty() {
                                next = Some(View::Sure {
                                    question: s(item, "ask").to_owned(),
                                    send: choice,
                                    shown: false,
                                });
                            } else {
                                send = Some(json!({ "console": choice }));
                            }
                        }
                    }
                    _ => {}
                }
                View::Menu { title, items, at }
            }
            View::Read {
                title,
                lines,
                yes,
                no,
                mut scroll,
                read,
            } => {
                let all = wrapped(&lines, width).len();
                let end = all.saturating_sub(page);
                match k {
                    Key::Esc | Key::Char('q') => stay = false,
                    Key::Up | Key::Char('k') => scroll = scroll.saturating_sub(1),
                    Key::Down | Key::Char('j') => scroll = (scroll + 1).min(end),
                    Key::Char(' ') => scroll = (scroll + page).min(end),
                    Key::Char(c @ ('y' | 'n')) => {
                        if let Some(offer) = if c == 'y' { &yes } else { &no } {
                            // Keys typed ahead of the screen have shown nothing.
                            if c == 'y' && read < all {
                                self.note = "Read it to the end first.".into();
                            } else {
                                send = Some(json!({
                                    "console": offer["do"],
                                    "stamp": offer["stamp"],
                                }));
                                stay = false;
                            }
                        }
                    }
                    _ => {}
                }
                View::Read {
                    title,
                    lines,
                    yes,
                    no,
                    scroll,
                    read,
                }
            }
            View::Input {
                prompt,
                send: choice,
                mut text,
            } => {
                match k {
                    Key::Esc => stay = false,
                    Key::Enter if !text.trim().is_empty() => {
                        send = Some(json!({ "console": choice, "text": text.trim() }));
                    }
                    Key::Backspace => {
                        text.pop();
                    }
                    Key::Char(c) if text.chars().count() < OBJECTIVE_MAX => text.push(c),
                    _ => {}
                }
                View::Input {
                    prompt,
                    send: choice,
                    text,
                }
            }
            View::Sure {
                question,
                send: choice,
                shown,
            } => {
                if k == Key::Char('y') {
                    // A yes to a question not yet drawn is not a yes.
                    if shown {
                        send = Some(json!({ "console": choice }));
                    }
                } else {
                    stay = false;
                }
                View::Sure {
                    question,
                    send: choice,
                    shown,
                }
            }
        };
        if stay {
            console.views.push(view);
        }
        console.views.extend(next);
        let asks = send.map_or_else(Vec::new, |m| self.console_send(&mut console, m));
        if !console.views.is_empty() || console.waiting.is_some() {
            self.mode = Mode::Console(console);
        }
        asks
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::input::Input;
    use crate::live::link::Answer;

    fn answer(app: &mut Live, asks: &[Ask], value: Value) {
        app.answered(
            Answer {
                tag: asks[0].tag.clone(),
                result: Ok(value),
            },
            0,
        );
    }

    fn press(app: &mut Live, k: Key) -> Vec<Ask> {
        app.handle(Input::Key(k), 0)
    }

    fn sent(asks: &[Ask]) -> Value {
        serde_json::from_str(asks[0].body.as_deref().unwrap()).unwrap()
    }

    #[test]
    fn a_yes_counts_only_after_all_of_it_is_drawn() {
        let mut app = Live::new(true, (80, 10), 2.0);
        assert!(press(&mut app, Key::Char(':')).is_empty());
        app.approver = true;
        let asks = press(&mut app, Key::Char(':'));
        let menu = json!({ "title": "Do", "items": [{ "label": "l", "do": { "op": "plan" } }] });
        answer(&mut app, &asks, menu);
        let asks = press(&mut app, Key::Enter);
        assert_eq!(sent(&asks), json!({ "console": { "op": "plan" } }));
        let lines: Vec<String> = (0..20).map(|i| i.to_string()).collect();
        let yes = json!({ "label": "y", "do": { "op": "go" }, "stamp": "s" });
        answer(
            &mut app,
            &asks,
            json!({ "title": "t", "lines": lines, "yes": yes }),
        );
        app.drawn();
        assert!(press(&mut app, Key::Char('y')).is_empty());
        for _ in 0..4 {
            press(&mut app, Key::Char(' '));
            app.drawn();
        }
        let asks = press(&mut app, Key::Char('y'));
        assert_eq!(
            sent(&asks),
            json!({ "console": { "op": "go" }, "stamp": "s" })
        );
        answer(&mut app, &asks, json!({ "said": "Done." }));
        assert_eq!(app.mode, Mode::Browse);
        assert_eq!(app.note, "Done.");
    }

    #[test]
    fn a_choice_that_takes_words_sends_them_and_a_late_answer_opens_nothing() {
        let mut app = Live::new(true, (80, 30), 2.0);
        app.approver = true;
        let asks = press(&mut app, Key::Char(':'));
        let item = json!({ "label": "l", "do": { "op": "goal" }, "input": "What?" });
        answer(&mut app, &asks, json!({ "title": "Do", "items": [item] }));
        press(&mut app, Key::Enter);
        press(&mut app, Key::Char('x'));
        let asks = press(&mut app, Key::Enter);
        assert_eq!(
            sent(&asks),
            json!({ "console": { "op": "goal" }, "text": "x" })
        );
        press(&mut app, Key::Esc);
        answer(&mut app, &asks, json!({ "title": "Do", "items": [] }));
        assert_eq!(app.mode, Mode::Browse);
    }
}
