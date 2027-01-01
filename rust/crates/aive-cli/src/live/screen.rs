//! Draws the live view into a frame. Text from the app can hold anything an
//! agent wrote, so every character is cleaned before it reaches the terminal.

use super::app::{status_words, Live, Mode, Row, Screen};
use super::console::{wrapped, Console, View};
use super::form::Form;
use super::world;
use crate::render::{draw_markers, project};
use aive_ascii::frame::{Cell, FrameBuffer, FLAG_BOLD, FLAG_DIM, FLAG_SELECTED};
use aive_ascii::Renderer;
use serde_json::Value;

const INK: u32 = 0x00d0_d0d0;
const FAINT: u32 = 0x0080_8080;

/// True for a character drawn as itself: one cell wide, left to right and
/// visible. Anything else could push text off its line or hide it.
fn one_cell(c: char) -> bool {
    matches!(c,
        ' '..='~'
        | '\u{a1}'..='\u{ac}'
        | '\u{ae}'..='\u{2ff}'
        | '\u{370}'..='\u{482}'
        | '\u{48a}'..='\u{52f}'
        | '\u{2010}'..='\u{2027}'
        | '\u{2030}'..='\u{205e}'
        | '\u{20a0}'..='\u{20c0}'
        | '\u{2100}'..='\u{218b}'
        | '\u{2190}'..='\u{2319}'
        | '\u{2500}'..='\u{25fc}')
}

/// Space, or a break the screen makes a space of.
fn blank(c: char) -> bool {
    matches!(c, '\t' | '\r' | '\n' | '\u{a0}' | '\u{2000}'..='\u{200a}')
}

/// One character as one harmless cell.
pub fn clean(c: char) -> char {
    match c {
        c if one_cell(c) => c,
        c if blank(c) || c.is_control() => ' ',
        _ => '?',
    }
}

fn s<'a>(v: &'a Value, key: &str) -> &'a str {
    v.get(key).and_then(Value::as_str).unwrap_or_default()
}

fn put(fb: &mut FrameBuffer, col: usize, row: usize, text: &str, rgb: u32, flags: u8) {
    let (w, h) = (fb.width(), fb.height());
    if row >= h {
        return;
    }
    for (i, c) in text.chars().take(w.saturating_sub(col)).enumerate() {
        fb.curr_mut()[row * w + col + i] = Cell::new(clean(c), rgb, flags);
    }
}

/// `text` in lines of at most `width` characters.
pub fn wrap(text: &str, width: usize) -> Vec<String> {
    let width = width.max(1);
    text.split('\n')
        .flat_map(|line| {
            let chars: Vec<char> = line.chars().collect();
            if chars.is_empty() {
                return vec![String::new()];
            }
            chars.chunks(width).map(|c| c.iter().collect()).collect()
        })
        .collect()
}

/// `RateLimited` as "Rate limited".
fn in_words(kind: &str) -> String {
    let mut words = String::new();
    for c in kind.chars() {
        if c.is_uppercase() && !words.is_empty() {
            words.push(' ');
            words.extend(c.to_lowercase());
        } else {
            words.push(c);
        }
    }
    words
}

/// An event's line: its kind in words, and what it names. A creature is named
/// from `steps` rather than by its id.
pub fn event_line(event: &Value, steps: &[Value]) -> String {
    let mut words = in_words(s(event, "type").rsplit('.').next().unwrap_or_default());
    // The app sends an id of its own kind as `{"value": ..}`.
    let id = s(&event["taskDefinitionId"], "value");
    let step = steps.iter().find(|t| s(t, "creatureId") == id);
    let named = step.map_or(id, |t| s(t, "name"));
    let said = ["reason", "message", "summary"].map(|key| s(event, key));
    for v in std::iter::once(named).chain(said) {
        if !v.is_empty() {
            words.push_str("  ");
            words.push_str(v);
        }
    }
    words
}

/// A Source's name where the Sources have been read, else its id.
fn source_name<'a>(app: &'a Live, id: &'a str) -> &'a str {
    let found = app.sources.iter().find(|p| s(p, "id") == id);
    found.map_or(id, |p| s(p, "name"))
}

/// What a step has cost and where it ran.
fn step_facts(app: &Live, step: &Value) -> String {
    let mut facts = Vec::new();
    if let Some(n) = step["attempt"].as_u64().filter(|n| *n > 1) {
        facts.push(format!("attempt {n}"));
    }
    if let Some(done) = step["progress"].as_f64() {
        facts.push(format!("{:.0}%", done * 100.0));
    }
    if !s(step, "providerId").is_empty() {
        facts.push(source_name(app, s(step, "providerId")).to_owned());
    }
    let left: Vec<&str> = step["failedOverFrom"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(Value::as_str)
        .map(|id| source_name(app, id))
        .collect();
    if !left.is_empty() {
        facts.push(format!("moved off {}", left.join(", ")));
    }
    if let (Some(read), Some(written)) =
        (step["inputTokens"].as_u64(), step["outputTokens"].as_u64())
    {
        facts.push(format!("{read} tokens in, {written} out"));
    }
    facts.join("  ")
}

/// The lines under a list: what is open or chosen there.
fn detail(app: &Live, width: usize) -> Vec<(String, u32)> {
    let mut out: Vec<(String, u32)> = Vec::new();
    let mut add = |text: String, rgb: u32| {
        out.extend(wrap(&text, width).into_iter().map(|l| (l, rgb)));
    };
    match app.screen {
        Screen::Hives => {
            let open = app.open_hive.as_ref().and_then(|h| app.hive_details.get(h));
            let Some(hive) = open else { return out };
            add(s(hive, "name").into(), INK);
            add(s(hive, "description").into(), FAINT);
            let creatures = hive["creatureList"].as_array().into_iter().flatten();
            if app.inside_hive().is_none() {
                for c in creatures {
                    add(format!("  {}  {}", s(c, "name"), s(c, "objective")), INK);
                }
                return out;
            }
            // The chosen creature in full.
            let all: Vec<&Value> = creatures.collect();
            let Some(c) = all.iter().find(|c| Some(s(c, "id")) == app.chosen()) else {
                return out;
            };
            add(String::new(), FAINT);
            add(s(c, "objective").into(), INK);
            let named = |id: &Value| {
                let id = id.as_str().unwrap_or_default();
                let found = all.iter().find(|c| s(c, "id") == id);
                found.map_or(id, |c| s(c, "name")).to_owned()
            };
            let after: Vec<String> = c["dependsOn"]
                .as_array()
                .into_iter()
                .flatten()
                .map(named)
                .collect();
            if !after.is_empty() {
                add(format!("After: {}", after.join(", ")), FAINT);
            }
            if s(c, "approval") == "human" || s(c, "kind") == "approval" {
                add("Waits for you.".into(), FAINT);
            }
            for done in c["acceptanceCriteria"].as_array().into_iter().flatten() {
                let done = done.as_str().unwrap_or_default();
                add(format!("Done when: {done}"), FAINT);
            }
        }
        Screen::More => {
            for line in app.more_detail() {
                add(line, INK);
            }
        }
        Screen::Swarms if app.recalled().is_some() => {
            for line in app.recall_detail() {
                add(line, INK);
            }
        }
        Screen::Swarms => {
            let open = app
                .open_swarm
                .as_ref()
                .and_then(|r| app.swarm_details.get(r));
            let Some(swarm) = open else { return out };
            add(
                format!(
                    "{}  {}",
                    status_words(s(swarm, "status")),
                    s(swarm, "objective")
                ),
                INK,
            );
            for line in app.keeper_lines() {
                add(line, INK);
            }
            for t in swarm["steps"].as_array().into_iter().flatten() {
                add(format!("  {:<18} {}", s(t, "status"), s(t, "name")), INK);
                let facts = step_facts(app, t);
                if !facts.is_empty() {
                    add(format!("      {facts}"), FAINT);
                }
                for key in ["progressMessage", "blockedBy", "waitingOnQuestion"] {
                    if !s(t, key).is_empty() {
                        add(format!("      {}", s(t, key)), FAINT);
                    }
                }
                for a in t["artifacts"].as_array().into_iter().flatten() {
                    add(format!("      + {} {}", s(a, "label"), s(a, "uri")), FAINT);
                    if !s(a, "text").is_empty() {
                        add(s(a, "text").into(), FAINT);
                    }
                }
            }
            add(String::new(), FAINT);
            // Newest first: the end of a long swarm is what is looked for.
            let steps = swarm["steps"].as_array().map_or(&[][..], Vec::as_slice);
            for event in app.events.iter().rev() {
                add(event_line(event, steps), FAINT);
            }
        }
        Screen::Creatures => {
            let Some(id) = app.chosen() else { return out };
            let role = app.role_details.get(id).filter(|r| !r.is_null());
            let Some(role) = role.or_else(|| app.roles.iter().find(|r| s(r, "id") == id)) else {
                return out;
            };
            if role["enabled"] == false {
                add("Switched off.".into(), INK);
            }
            let source = app
                .sources
                .iter()
                .find(|p| s(p, "id") == s(role, "preferredProviderId"));
            if let Some(p) = source.filter(|p| !s(p, "problem").is_empty()) {
                let problem = in_words(s(p, "problem"));
                add(format!("{}: {problem}", s(p, "name")), INK);
            }
            add(s(role, "description").into(), INK);
            if !s(role, "instructions").is_empty() {
                add(String::new(), FAINT);
                add(s(role, "instructions").into(), FAINT);
            }
            for note in app.failovers.iter().rev() {
                add(s(note, "text").into(), FAINT);
            }
        }
        Screen::World | Screen::Waiting => {}
    }
    out
}

/// A line with every character this screen cannot draw written out by its
/// number, so that nothing of an approval is left out or moved.
pub(super) fn spelled(line: &str) -> String {
    line.chars()
        .map(|c| match c {
            c if one_cell(c) || c == '\n' => c.to_string(),
            c if blank(c) => " ".to_owned(),
            c => format!("\\u{{{:x}}}", u32::from(c)),
        })
        .collect()
}

/// A request, or a waiting approval, in full, as lines of the screen's width.
pub fn request_lines(app: &Live, id: &str) -> Vec<String> {
    let width = usize::from(app.size().0);
    if !id.starts_with("desk:") {
        return match app.approval.as_ref().filter(|a| a.row == id) {
            Some(approval) if !approval.lines.is_empty() => approval
                .lines
                .iter()
                .flat_map(|line| wrap(&spelled(line), width))
                .collect(),
            _ => vec!["Asking the engine...".into()],
        };
    }
    let Some(request) = app.request(id) else {
        return vec!["That request is gone.".into()];
    };
    let mut out = wrap(s(request, "title"), width);
    out.extend(wrap(s(request, "origin"), width));
    out.push(String::new());
    for line in request["lines"].as_array().into_iter().flatten() {
        out.extend(wrap(line.as_str().unwrap_or_default(), width));
    }
    out
}

/// True when part of a request would not be drawn as it is.
pub fn unshowable(app: &Live, id: &str) -> bool {
    request_lines(app, id)
        .iter()
        .any(|l| l.chars().any(|c| !one_cell(c) && !blank(c)))
}

/// Rows of text between the header and the footer.
pub fn window(app: &Live) -> usize {
    usize::from(app.size().1).saturating_sub(4)
}

/// How the height is shared: rows of the list, then the first row under it and
/// how many there are.
fn split(app: &Live, rows: usize, under: usize) -> (usize, usize, usize) {
    let body = window(app);
    let list = if under == 0 {
        body
    } else {
        rows.min((body / 3).max(1))
    };
    let top = 3 + list.max(1);
    (list, top, usize::from(app.size().1).saturating_sub(top + 2))
}

/// The furthest the pane under the list scrolls.
pub fn below(app: &Live) -> usize {
    let under = detail(app, usize::from(app.size().0)).len();
    let (_, _, height) = split(app, app.rows().len(), under);
    under.saturating_sub(height)
}

fn draw_rows(fb: &mut FrameBuffer, rows: &[Row], chosen: Option<&str>, top: usize, height: usize) {
    let at = rows
        .iter()
        .position(|r| Some(r.id.as_str()) == chosen)
        .unwrap_or(0);
    let first = (at + 1).saturating_sub(height);
    for (line, row) in rows.iter().skip(first).take(height).enumerate() {
        let on = Some(row.id.as_str()) == chosen;
        let (mark, flags) = if on {
            ('>', FLAG_SELECTED | FLAG_BOLD)
        } else {
            (' ', 0)
        };
        put(
            fb,
            0,
            top + line,
            &format!("{mark} {}", row.text),
            INK,
            flags,
        );
    }
}

fn header(fb: &mut FrameBuffer, app: &Live) {
    let waiting = app.waiting().len();
    let mut col = 0;
    for (i, (screen, name)) in Screen::ALL.iter().enumerate() {
        let count = match screen {
            Screen::Waiting if waiting > 0 => format!(" ({waiting})"),
            _ => String::new(),
        };
        let label = format!(" {} {name}{count} ", i + 1);
        let flags = if *screen == app.screen {
            FLAG_SELECTED | FLAG_BOLD
        } else {
            FLAG_DIM
        };
        put(fb, col, 0, &label, INK, flags);
        col += label.chars().count() + 1;
    }
    if app.approver {
        put(fb, col, 0, " : do ", INK, FLAG_DIM);
    }
}

fn footer(fb: &mut FrameBuffer, app: &Live) {
    let (w, h) = (fb.width(), fb.height());
    if h < 3 {
        return;
    }
    let keys = match (&app.mode, app.screen) {
        (Mode::Objective { .. }, _) => "Enter start   Esc cancel".to_owned(),
        (Mode::Request { id, .. }, _) if id == super::app::CONSENT => {
            let answers = app
                .approval
                .as_ref()
                .map(|a| a.keys.as_str())
                .filter(|keys| !keys.is_empty())
                .unwrap_or("y allow for this swarm   a always   n refuse");
            format!("j k Space scroll   {answers}   Esc back")
        }
        (Mode::Request { id, .. }, _) if !id.starts_with("desk:") => {
            "j k Space scroll   y approve   Esc back".to_owned()
        }
        (Mode::Request { .. }, _) => "j k Space scroll   y allow   n decline   Esc back".to_owned(),
        (Mode::ConfirmStop { .. }, _) => "y stop it   any other key keeps it going".to_owned(),
        (Mode::PickSource { .. }, _) => "j k move   Enter set   Esc cancel".to_owned(),
        (Mode::Form(_), _) => {
            "up/down field   left/right choose   Space tick   Enter send   Esc leave".into()
        }
        (Mode::Confirm { .. }, _) => "y yes   any other key leaves it".into(),
        (Mode::Secret { .. }, _) => "Enter keep it   Esc cancel".into(),
        (Mode::Console(console), _) => console
            .views
            .last()
            .map_or_else(|| "Esc back".into(), View::keys),
        (Mode::ConfirmQuit { .. }, _) => "y quit   any other key stays".into(),
        (Mode::Browse, Screen::World) => "h j k l orbit   + - zoom   Tab creature   q quit".into(),
        (Mode::Browse, Screen::Hives) if app.inside_hive().is_some() && app.keeper => {
            "j k  a add  e change  D remove  s start  S files  Esc back  [ ] scroll  q quit".into()
        }
        (Mode::Browse, Screen::Hives) if app.inside_hive().is_some() => {
            "j k   a add   e change   D remove   s start   Esc back   [ ] scroll   q quit".into()
        }
        (Mode::Browse, Screen::Hives) if app.keeper => {
            "j k  Enter open  s start  S files  n new  d draft  e change  D delete  q quit".into()
        }
        (Mode::Browse, Screen::Hives) => {
            "j k   Enter open   s start   n new   d draft   e change   D delete   q quit".into()
        }
        (Mode::Browse, Screen::Swarms) if app.recalled().is_some() => {
            "j k  Enter read  / search  n add  m more  Esc back  [ ] scroll  q quit".into()
        }
        (Mode::Browse, Screen::Swarms) if app.keeper => {
            "Enter open  x stop  p pause  g b judge  a answer  m memory  t train  q quit".into()
        }
        (Mode::Browse, Screen::Swarms) => {
            "j k move   Enter open   x stop   [ ] scroll   q quit".into()
        }
        (Mode::Browse, Screen::Creatures) => {
            "j k move   Enter set its Source   [ ] scroll   q quit".into()
        }
        (Mode::Browse, Screen::Waiting) => "j k move   Enter read a request   q quit".into(),
        (Mode::Browse, Screen::More) if app.keeper => {
            "j k  e change  o on/off  n run  c check  D remove  / store  r reread  q quit".into()
        }
        (Mode::Browse, Screen::More) => {
            "j k  Enter read  / store  D remove a session  r reread  [ ] scroll  q quit".into()
        }
    };
    let said = [&app.trouble, &app.desk_trouble, &app.note]
        .into_iter()
        .find(|t| !t.is_empty())
        .map_or("", String::as_str);
    put(fb, 0, h - 2, said, INK, 0);
    let pad = format!("{keys:<w$}");
    put(fb, 0, h - 1, &pad, FAINT, FLAG_DIM);
}

/// A form: its heading, its fields, and what the creatures of a draft are. The
/// field the keys are on is kept on screen.
fn draw_form(fb: &mut FrameBuffer, form: &Form, width: usize, height: usize) {
    let mut lines: Vec<(String, u32, u8)> = vec![
        (form.title.clone(), INK, FLAG_BOLD),
        (String::new(), FAINT, 0),
    ];
    let (mut start, mut end) = (0, 0);
    for (i, field) in form.fields.iter().enumerate() {
        let here = i == form.at;
        let mark = if here { '>' } else { ' ' };
        let text = format!("{mark} {}: {}", field.label, field.shown(here));
        let flags = if here { FLAG_BOLD } else { 0 };
        if here {
            start = lines.len();
        }
        lines.extend(wrap(&text, width).into_iter().map(|l| (l, INK, flags)));
        if !field.about.is_empty() {
            for line in wrap(&field.about, width.saturating_sub(4)) {
                lines.push((format!("    {line}"), FAINT, 0));
            }
        }
        if here {
            end = lines.len();
        }
    }
    for note in &form.notes {
        lines.extend(wrap(note, width).into_iter().map(|l| (l, FAINT, 0)));
    }
    // The field in hand is on screen with what is said under it; at the last
    // one, so are the notes.
    if form.at + 1 == form.fields.len() {
        end = lines.len();
    }
    let first = end.saturating_sub(height).min(start);
    for (i, (line, rgb, flags)) in lines.iter().skip(first).take(height).enumerate() {
        put(fb, 0, 2 + i, line, *rgb, *flags);
    }
}

/// The console's last view, under its heading.
fn draw_console(fb: &mut FrameBuffer, console: &Console, width: usize, body: usize) {
    let mut heading = |text: &str| put(fb, 0, 1, text, INK, FLAG_BOLD);
    match console.views.last() {
        None => put(fb, 0, 2, "Asking the engine...", FAINT, 0),
        Some(View::Menu { title, items, at }) => {
            heading(title);
            let rows: Vec<Row> = items
                .iter()
                .enumerate()
                .map(|(i, item)| Row {
                    id: i.to_string(),
                    text: s(item, "label").to_owned(),
                })
                .collect();
            draw_rows(fb, &rows, Some(&at.to_string()), 2, body);
        }
        Some(View::Read {
            title,
            lines,
            scroll,
            ..
        }) => {
            heading(title);
            let lines = wrapped(lines, width);
            for (i, line) in lines.iter().skip(*scroll).take(body).enumerate() {
                put(fb, 0, 2 + i, line, INK, 0);
            }
        }
        Some(View::Input { prompt, text, .. }) => {
            heading(prompt);
            let lines = wrap(&format!("{text}_"), width);
            let first = lines.len().saturating_sub(body);
            for (i, line) in lines.iter().skip(first).enumerate() {
                put(fb, 0, 2 + i, line, INK, 0);
            }
        }
        Some(View::Sure { question, .. }) => {
            for (i, line) in wrap(question, width).iter().take(body).enumerate() {
                put(fb, 0, 2 + i, line, INK, FLAG_BOLD);
            }
        }
    }
}

/// Draws the whole screen.
pub fn draw(fb: &mut FrameBuffer, app: &Live, renderer: &mut Renderer, cell_aspect: f32) {
    let (w, h) = (fb.width(), fb.height());
    let body = h.saturating_sub(4);
    if app.screen == Screen::World && app.mode == Mode::Browse {
        let bodies = app.bodies();
        let snap = world::snapshot(&bodies);
        renderer.render(&snap, &app.view.camera(&snap), app.view.layer(), fb);
        let focus = app.focus.and_then(|f| snap.node_ids.get(f).copied());
        draw_markers(fb, &snap, &app.view, cell_aspect, None, focus);
        let points = project(&snap, &app.view, w as u16, h as u16, cell_aspect);
        for (b, p) in bodies.iter().zip(points) {
            let Some(p) = p else { continue };
            if p.row >= 0.0 && p.col >= 0.0 {
                let name: String = b.name.chars().take(14).collect();
                let col = (p.col as usize).saturating_sub(name.chars().count() / 2);
                put(fb, col, p.row as usize + 2, &name, FAINT, 0);
            }
        }
        if bodies.is_empty() {
            put(
                fb,
                2,
                2,
                "Nothing to show yet. 2 lists your hives.",
                FAINT,
                0,
            );
        } else if let Some(b) = app.focus.and_then(|f| bodies.get(f)) {
            put(
                fb,
                0,
                1,
                &format!("{}  {}", b.name, b.status),
                INK,
                FLAG_BOLD,
            );
        }
    } else {
        fb.clear();
        match &app.mode {
            Mode::Objective { hive, text } => {
                let name = app.hives.iter().find(|h| s(h, "id") == hive);
                let name = name.map_or("the swarm", |h| s(h, "name"));
                put(fb, 0, 2, &format!("What should {name} do?"), INK, FLAG_BOLD);
                let hint = "Started from here, steps that change things wait for your approval.";
                put(fb, 0, 3, hint, FAINT, 0);
                let lines = wrap(&format!("{text}_"), w);
                let first = lines.len().saturating_sub(body.saturating_sub(4));
                for (i, line) in lines.iter().skip(first).enumerate() {
                    put(fb, 0, 5 + i, line, INK, 0);
                }
            }
            Mode::ConfirmStop { swarm, .. } => {
                let ask = "Stop this swarm? Steps in progress end at once.";
                put(fb, 0, 2, ask, INK, FLAG_BOLD);
                let which = app.swarms.iter().find(|r| s(r, "id") == swarm);
                let objective = which.map_or("", |r| s(r, "objective"));
                for (i, line) in wrap(objective, w).iter().take(body).enumerate() {
                    put(fb, 0, 4 + i, line, INK, 0);
                }
            }
            Mode::Request { id, scroll, .. } => {
                let lines = request_lines(app, id);
                for (i, line) in lines.iter().skip(*scroll).take(window(app)).enumerate() {
                    put(fb, 0, 2 + i, line, INK, 0);
                }
            }
            Mode::Form(form) => draw_form(fb, form, w, body),
            Mode::Console(console) => draw_console(fb, console, w, body),
            Mode::Secret { name, text, .. } => {
                put(fb, 0, 2, &format!("Key for {name}"), INK, FLAG_BOLD);
                let hint = "Kept in this computer's protected store, as the app keeps it.";
                put(fb, 0, 3, hint, FAINT, 0);
                let typed = "*".repeat(text.chars().count().min(w.saturating_sub(1)));
                put(fb, 0, 5, &format!("{typed}_"), INK, 0);
            }
            Mode::ConfirmQuit { .. } => {
                let ask = format!(
                    "Quit? The engine stops with this screen, and {} unfinished swarm(s) with it. They go on at the next start. To keep them going without this screen, run `aive serve` first.",
                    app.going()
                );
                for (i, line) in wrap(&ask, w).iter().take(body).enumerate() {
                    put(fb, 0, 2 + i, line, INK, FLAG_BOLD);
                }
            }
            Mode::Confirm { question, .. } => {
                for (i, line) in wrap(question, w).iter().take(body).enumerate() {
                    put(fb, 0, 2 + i, line, INK, FLAG_BOLD);
                }
            }
            Mode::PickSource { at, .. } => {
                let choices = app.source_choices();
                let chosen = choices.get(*at).map(|c| c.id.as_str());
                draw_rows(fb, &choices, chosen, 2, body);
            }
            Mode::Browse => {
                let rows = app.rows();
                let under = detail(app, w);
                let (list, top, height) = split(app, rows.len(), under.len());
                draw_rows(fb, &rows, app.chosen(), 2, list);
                if rows.is_empty() {
                    put(fb, 2, 2, "Nothing here.", FAINT, 0);
                }
                let skip = app.scroll.min(under.len().saturating_sub(height));
                for (i, (line, rgb)) in under.iter().skip(skip).take(height).enumerate() {
                    put(fb, 0, top + i, line, *rgb, 0);
                }
            }
        }
    }
    header(fb, app);
    footer(fb, app);
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::live::link::{Answer, Tag};
    use aive_ascii::RenderConfig;
    use serde_json::json;

    fn text(app: &Live) -> String {
        let mut fb = FrameBuffer::new(100, 30);
        draw(
            &mut fb,
            app,
            &mut Renderer::new(RenderConfig::default()),
            2.0,
        );
        fb.plain_text(true)
    }

    #[test]
    fn nothing_an_agent_wrote_reaches_the_terminal_as_a_command() {
        assert_eq!(clean('\u{1b}'), ' ');
        assert_eq!(clean('\u{202e}'), '?');
        assert_eq!(clean('é'), 'é');
        assert_eq!(clean('\u{231a}'), '?');
        assert_eq!(clean('\u{61c}'), '?');
        assert_eq!(clean('\u{301}'), '?');
        let mut app = Live::new(false, (100, 30), 2.0);
        app.screen = Screen::Hives;
        app.answered(
            Answer {
                tag: Tag::Hives,
                result: Ok(json!([{"id": "h", "name": "a\u{1b}[2Jb"}])),
            },
            0,
        );
        let shown = text(&app);
        assert!(
            !shown.contains('\u{1b}') && shown.contains("a [2Jb"),
            "{shown}"
        );
    }

    #[test]
    fn every_screen_says_where_it_is() {
        for (screen, name) in Screen::ALL {
            let mut app = Live::new(false, (100, 30), 2.0);
            app.screen = screen;
            let shown = text(&app);
            assert!(shown.contains(name) && shown.contains("quit"), "{shown}");
        }
    }

    #[test]
    fn an_event_reads_as_words() {
        let e = json!({
            "type": "com.example.WorkflowEvent.TaskStarted",
            "taskDefinitionId": {"value": "a"}
        });
        assert_eq!(event_line(&e, &[]), "Task started  a");
        let steps = [json!({"creatureId": "a", "name": "Coder"})];
        assert_eq!(event_line(&e, &steps), "Task started  Coder");
    }

    #[test]
    fn a_step_says_what_it_cost_and_a_creature_what_it_is_told() {
        let mut app = Live::new(false, (100, 30), 2.0);
        app.screen = Screen::Swarms;
        app.open_swarm = Some("r".into());
        let step = json!({
            "name": "Coder", "status": "Running", "attempt": 2, "providerId": "x",
            "inputTokens": 10, "outputTokens": 4,
            "artifacts": [{"label": "Report", "text": "All of it."}]
        });
        app.swarm_details
            .insert("r".into(), json!({"id": "r", "steps": [step]}));
        let shown = text(&app);
        assert!(
            shown.contains("attempt 2  x  10 tokens in, 4 out"),
            "{shown}"
        );
        assert!(shown.contains("All of it."), "{shown}");

        app.screen = Screen::Creatures;
        app.cursor[Screen::Creatures as usize] = Some("c".into());
        app.roles = vec![json!({"id": "c", "name": "Coder", "description": "Writes."})];
        app.role_details.insert(
            "c".into(),
            json!({"id": "c", "description": "Writes.", "instructions": "Write well."}),
        );
        let shown = text(&app);
        assert!(shown.contains("Write well."), "{shown}");
    }

    #[test]
    fn what_cannot_be_drawn_is_written_out() {
        assert_eq!(spelled("a\u{202e}b\tc"), "a\\u{202e}b c");
    }

    #[test]
    fn long_text_wraps() {
        assert_eq!(wrap("abcde\n\nf", 2), ["ab", "cd", "e", "", "f"]);
    }
}
