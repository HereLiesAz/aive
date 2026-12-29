//! `ActionFrameText` (render, parse) against frozen answers of the Kotlin one. The JSON elements in the fixture were made by the real
//! `kotlinx.serialization` 1.13.0: `Json.parseToJsonElement`, `JsonElement.toString` and `equals` ran, they were not transcribed, so [`Jv`]
//! is held to them case by case.

use aive_memory::consolidate::action::{self, render_record, ActionGate, ActionRecord};
use aive_memory::habits::json::Jv;

fn dec(h: &str) -> String {
    let hex = h.strip_prefix('h').expect("a hex string starts with h");
    let bytes: Vec<u8> = (0..hex.len() / 2)
        .map(|i| u8::from_str_radix(&hex[2 * i..2 * i + 2], 16).unwrap())
        .collect();
    String::from_utf8(bytes).unwrap()
}

/// The JSON and the action text: the cases before `PEND`.
fn text_cases(lines: &mut std::str::Lines) -> (usize, usize, usize) {
    let (mut json_ok, mut json_err, mut parsed) = (0, 0, 0);
    let mut seen = 0;
    for line in lines.by_ref() {
        let w: Vec<&str> = line.split(' ').collect();
        match w[0] {
            "JEND" => break,
            "J" => {
                let input = dec(w[1]);
                let got = Jv::parse(&input);
                if w[2] == "ERR" {
                    assert!(got.is_none(), "{input:?} is not JSON to kotlinx");
                    json_err += 1;
                } else {
                    let value = got.unwrap_or_else(|| panic!("{input:?} is JSON to kotlinx"));
                    assert_eq!(value.to_string(), dec(w[3]), "{input:?} printed");
                    let shape = match &value {
                        Jv::Null => "n",
                        Jv::Str(_) => "s",
                        Jv::Lit(_) => "l",
                        Jv::Arr(_) => "a",
                        Jv::Obj(_) => "o",
                    };
                    assert_eq!(shape, w[4], "{input:?} shape");
                    json_ok += 1;
                }
                seen += 1;
            }
            "JE" => {
                let (a, b) = (dec(w[1]), dec(w[2]));
                let (a, b) = (Jv::parse(&a).unwrap(), Jv::parse(&b).unwrap());
                assert_eq!(a == b, w[3] == "1", "{a} == {b}");
            }
            other => panic!("unexpected {other}"),
        }
    }
    for line in lines.by_ref() {
        let w: Vec<&str> = line.split(' ').collect();
        match w[0] {
            "PEND" => break,
            "RR" => {
                let n: usize = w[5].parse().unwrap();
                let record = ActionRecord::new(
                    &dec(w[1]),
                    Jv::Obj(
                        (0..n)
                            .map(|k| {
                                (
                                    dec(w[6 + 2 * k]),
                                    Jv::parse(&dec(w[7 + 2 * k])).expect("a printed value parses"),
                                )
                            })
                            .collect(),
                    ),
                    &dec(w[6 + 2 * n]),
                    w[2] == "1",
                    ActionGate::ALL
                        .into_iter()
                        .find(|g| g.name() == w[3])
                        .unwrap(),
                    w[4] == "1",
                    0,
                    0,
                )
                .unwrap();
                let text = render_record(&record);
                assert_eq!(text, dec(w[7 + 2 * n]), "render");
                // what was banked reads back as the same action
                let back = action::parse(&text).expect("a rendered action parses");
                assert_eq!(back.operation, record.operation);
                assert_eq!(back.args, record.args);
            }
            "P" => {
                let text = dec(w[1]);
                let got = action::parse(&text);
                if w[2] == "N" {
                    assert!(got.is_none(), "{text:?} is not an action");
                } else {
                    let p = got.unwrap_or_else(|| panic!("{text:?} is an action"));
                    let n: usize = w[6].parse().unwrap();
                    assert_eq!(
                        (
                            p.operation.clone(),
                            p.is_error,
                            p.gate.name().to_string(),
                            p.effect_hint,
                            p.args.as_obj().unwrap().len()
                        ),
                        (dec(w[2]), w[3] == "1", w[4].to_string(), w[5] == "1", n),
                        "{text:?}"
                    );
                    for (k, (name, value)) in p.args.as_obj().unwrap().iter().enumerate() {
                        assert_eq!(
                            (name.clone(), value.to_string()),
                            (dec(w[7 + 2 * k]), dec(w[8 + 2 * k])),
                            "{text:?} argument {k}"
                        );
                    }
                    assert_eq!(p.result_text, dec(w[7 + 2 * n]), "{text:?} result");
                    parsed += 1;
                }
            }
            other => panic!("unexpected {other}"),
        }
    }
    assert!(seen > 300);
    (json_ok + json_err, json_ok.min(json_err), parsed)
}

#[test]
fn the_action_text_and_its_json_match_kotlin() {
    let fixture = include_str!("data/jvm_memory_action_fixture.txt");
    let (json, json_min, parsed) = text_cases(&mut fixture.lines());
    assert!(
        json >= 300 && json_min >= 80 && parsed >= 30,
        "{json} {json_min} {parsed}"
    );
}
