//! The action fold against the Kotlin one (`scripts/gen-jvm-memory-action-fixture.java`): `ActionFrameText` (render, parse), `ActionFold`
//! (readFolded, fold, plan, stepsOf, contrast, register), `actionFolds` and the action `BridgeFold.batch` of the consolidation engine, and
//! the contrast step with real action steps. The JSON elements in the fixture were made by the real `kotlinx.serialization` 1.13.0:
//! `Json.parseToJsonElement`, `JsonElement.toString` and `equals` ran, they were not transcribed, so [`Jv`] is held to them case by case.

use std::collections::{BTreeMap, HashSet};

use aive_memory::consolidate::action::{
    self, action_batch, action_folds, keeps_frame, read_folded, register, render_record, steps_of,
    ActionGate, ActionIndex, ActionRecord, Step,
};
use aive_memory::consolidate::condense::Batch;
use aive_memory::consolidate::model::{Bank, Edge, Episode, Node, NodeKind, Policy, Relation};
use aive_memory::consolidate::variant::{merge_mutation_for, mutation_for};
use aive_memory::habits::json::Jv;

fn dec(h: &str) -> String {
    let hex = h.strip_prefix('h').expect("a hex string starts with h");
    let bytes: Vec<u8> = (0..hex.len() / 2)
        .map(|i| u8::from_str_radix(&hex[2 * i..2 * i + 2], 16).unwrap())
        .collect();
    String::from_utf8(bytes).unwrap()
}

fn hex(s: &str) -> String {
    format!(
        "h{}",
        s.bytes().map(|b| format!("{b:02x}")).collect::<String>()
    )
}

fn opt(h: &str) -> Option<String> {
    (h != "N").then(|| dec(h))
}

fn list(s: &str) -> Vec<String> {
    if s == "-" {
        Vec::new()
    } else {
        s.split(',').map(dec).collect()
    }
}

fn f(bits: &str) -> f32 {
    f32::from_bits(bits.parse::<i32>().unwrap() as u32)
}

fn kind(name: &str) -> NodeKind {
    match name {
        "Context" => NodeKind::Context,
        "Phrase" => NodeKind::Phrase,
        "Frame" => NodeKind::Frame,
        "Variant" => NodeKind::Variant,
        other => panic!("unknown kind {other}"),
    }
}

fn relation(name: &str) -> Relation {
    match name {
        "Supersedes" => Relation::Supersedes,
        "CondensedFrom" => Relation::CondensedFrom,
        "Diverges" => Relation::Diverges,
        "VariantOf" => Relation::VariantOf,
        "Attests" => Relation::Attests,
        other => panic!("unknown relation {other}"),
    }
}

fn meta(words: &[&str], at: usize) -> BTreeMap<String, String> {
    let n: usize = words[at].parse().unwrap();
    (0..n)
        .map(|k| (dec(words[at + 1 + 2 * k]), dec(words[at + 2 + 2 * k])))
        .collect()
}

fn enc(step: &Step) -> String {
    let mut out = format!(
        "{} {} {} {} {}",
        hex(&step.operation),
        u8::from(step.is_error),
        hex(&step.gate),
        hex(&step.effect),
        step.args.len()
    );
    for (name, value) in &step.args {
        out.push_str(&format!(
            " {} {}",
            hex(name),
            value
                .as_ref()
                .map_or("N".to_string(), |v| hex(&v.to_string()))
        ));
    }
    out
}

fn enc_opt(step: &Option<Step>) -> String {
    step.as_ref().map_or("N".to_string(), enc)
}

fn check(got: &Batch, head: &[&str], lines: &mut std::str::Lines, what: &str) {
    assert_eq!(
        (got.nodes.len(), got.edges.len()),
        (head[0].parse().unwrap(), head[1].parse().unwrap()),
        "{what}: counts"
    );
    for node in &got.nodes {
        let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
        assert_eq!(
            (node.id.clone(), node.text.clone(), node.created_at),
            (dec(p[1]), dec(p[3]), p[4].parse().unwrap()),
            "{what}"
        );
        assert_eq!(node.kind, kind(p[2]), "{what}");
        assert_eq!(
            node.metadata,
            meta(&p, 5),
            "{what}: metadata of {}",
            node.id
        );
    }
    check_edges(&got.edges, lines, what);
}

fn check_edges(edges: &[Edge], lines: &mut std::str::Lines, what: &str) {
    for edge in edges {
        let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
        assert_eq!(
            (edge.id.clone(), edge.from.clone(), edge.to.clone()),
            (dec(p[1]), dec(p[2]), dec(p[3])),
            "{what}"
        );
        assert_eq!(
            (edge.relation, edge.weight.to_bits(), edge.created_at),
            (relation(p[4]), f(p[5]).to_bits(), p[6].parse().unwrap()),
            "{what}"
        );
        assert_eq!(
            edge.metadata,
            meta(&p, 7),
            "{what}: metadata of {}",
            edge.id
        );
    }
}

/// The JSON, the action text and the folded text: the cases before `PEND`.
fn text_cases(lines: &mut std::str::Lines) -> (usize, usize, usize, usize) {
    let (mut json_ok, mut json_err, mut parsed, mut folded) = (0, 0, 0, 0);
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
            "FD" => {
                let text = dec(w[1]);
                let got = read_folded(&text);
                assert_eq!(enc_opt(&got), w[2..].join(" "), "read_folded of {text:?}");
                folded += usize::from(got.is_some());
            }
            other => panic!("unexpected {other}"),
        }
    }
    assert!(seen > 300);
    (json_ok + json_err, json_ok.min(json_err), parsed, folded)
}

#[test]
fn the_action_fold_matches_the_kotlin_transcription() {
    let fixture = include_str!("data/jvm_memory_action_fixture.txt");
    let mut lines = fixture.lines();
    let (json, json_min, parsed, folded) = text_cases(&mut lines);
    assert!(
        json >= 300 && json_min >= 80 && parsed >= 30 && folded >= 60,
        "{json} {json_min} {parsed} {folded}"
    );
    let (mut banks, mut clusters, mut registered, mut contrasts, mut versions) = (0, 0, 0, 0, 0);
    while let Some(line) = lines.next() {
        let w: Vec<&str> = line.split(' ').collect();
        assert_eq!(w[0], "AB");
        let (n_eps, n_nodes, n_edges): (usize, usize, usize) = (
            w[1].parse().unwrap(),
            w[2].parse().unwrap(),
            w[3].parse().unwrap(),
        );
        let sections: HashSet<String> = list(w[4]).into_iter().collect();
        let policy = Policy {
            condensation_batch_size: w[5].parse().unwrap(),
            ..Policy::default()
        };
        let project = opt(w[6]);
        let protected: HashSet<String> = list(w[7]).into_iter().collect();
        let mut bank = Bank::default();
        for _ in 0..n_eps {
            let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
            bank.episodes.push(Episode {
                id: dec(p[1]),
                project_id: opt(p[2]),
                created_at: p[3].parse().unwrap(),
                source_session_id: dec(p[4]),
                workflow_run_id: opt(p[5]),
                task_run_id: opt(p[6]),
                role_id: opt(p[7]),
                has_deliberation: false,
            });
        }
        for _ in 0..n_nodes {
            let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
            let mut node = Node::new(&dec(p[1]), kind(p[2]), &dec(p[3]), p[6].parse().unwrap());
            node.source_episode_ids = list(p[4]);
            node.source_section_ids = list(p[5]);
            node.salience = f(p[7]);
            node.confidence = f(p[8]);
            node.metadata = meta(&p, 9);
            bank.nodes.push(node);
        }
        for _ in 0..n_edges {
            let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
            bank.edges.push(Edge::new(
                &dec(p[1]),
                &dec(p[2]),
                &dec(p[3]),
                relation(p[4]),
                f(p[5]),
                p[6].parse().unwrap(),
            ));
        }
        // stepsOf, in the order the nodes are in the bank
        let head: Vec<&str> = lines.next().unwrap().split(' ').collect();
        assert_eq!(head[0], "STEPS");
        let steps = steps_of(&bank, &sections);
        assert_eq!(
            steps.len(),
            head[1].parse::<usize>().unwrap(),
            "bank {banks}: steps"
        );
        for _ in 0..steps.len() {
            let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
            let id = dec(p[1]);
            assert_eq!(
                enc(&steps[&id]),
                p[2..].join(" "),
                "bank {banks}: the step of {id}"
            );
        }
        let actions = ActionIndex::of(&bank, sections.clone());
        let episode_ids: Vec<String> = bank.episodes.iter().map(|e| e.id.clone()).collect();
        for (at, episode) in episode_ids.iter().enumerate() {
            let head: Vec<&str> = lines.next().unwrap().split(' ').collect();
            assert_eq!((head[0], dec(head[1])), ("CL", episode.clone()));
            let folds = action_folds(
                &bank,
                &sections,
                &policy,
                episode,
                &protected,
                project.as_deref(),
            );
            assert_eq!(
                folds.len(),
                head[2].parse::<usize>().unwrap(),
                "bank {banks}, {episode}: clusters"
            );
            for cluster in &folds {
                let cm: Vec<&str> = lines.next().unwrap().split(' ').collect();
                let ids: Vec<String> = cluster.members.iter().map(|n| n.id.clone()).collect();
                assert_eq!(ids, list(cm[1]), "members, in order");
                assert_eq!(cluster.plan.text, dec(cm[2]), "the folded text");
                assert_eq!(cluster.plan.frame(), dec(cm[3]), "the frame");
                assert_eq!(
                    enc(&cluster.plan.step),
                    cm[4..].join(" "),
                    "the folded step"
                );
                // the version the cluster folds into, and what it links
                let fnode: Vec<&str> = lines.next().unwrap().split(' ').collect();
                let version_now: i64 = fnode[6].parse().unwrap();
                let batch = action_batch(&cluster.plan, version_now);
                let version = &batch.nodes[0];
                assert_eq!(version.id, dec(fnode[1]), "version id");
                assert_eq!(version.kind, kind(fnode[2]));
                assert_eq!(version.text, dec(fnode[3]));
                assert_eq!(
                    version.source_episode_ids,
                    list(fnode[4]),
                    "version episodes"
                );
                assert_eq!(
                    version.source_section_ids,
                    list(fnode[5]),
                    "version sections"
                );
                assert_eq!(
                    (version.salience.to_bits(), version.confidence.to_bits()),
                    (f(fnode[7]).to_bits(), f(fnode[8]).to_bits()),
                    "version salience and confidence"
                );
                assert_eq!(version.metadata, meta(&fnode, 9), "version metadata");
                let ve: Vec<&str> = lines.next().unwrap().split(' ').collect();
                assert_eq!((ve[0], batch.edges.len()), ("VE", ve[1].parse().unwrap()));
                check_edges(
                    &batch.edges,
                    &mut lines,
                    "the version's CondensedFrom edges",
                );
                let rg: Vec<&str> = lines.next().unwrap().split(' ').collect();
                assert_eq!(rg[0], "RG");
                let source_ids: HashSet<String> = ids.iter().cloned().collect();
                let reg = register(&bank, &cluster.plan, version, &source_ids, version_now);
                check(
                    &reg,
                    &rg[1..],
                    &mut lines,
                    &format!("bank {banks}, {episode}: register"),
                );
                registered += reg.nodes.len() + reg.edges.len();
                let kf: Vec<&str> = lines.next().unwrap().split(' ').collect();
                assert_eq!(kf[0], "KF");
                assert_eq!(
                    keeps_frame(&dec(kf[1]), &cluster.plan),
                    kf[2] == "1",
                    "the size-limit check of a cut text"
                );
                clusters += 1;
                versions += 1;
            }
            if at >= 2 {
                continue;
            }
            let head: Vec<&str> = lines.next().unwrap().split(' ').collect();
            assert_eq!((head[0], dec(head[1])), ("MUT", episode.clone()));
            let now: i64 = head[2].parse().unwrap();
            let got = mutation_for(&bank, episode, now, &actions, None);
            check(
                &got,
                &head[3..],
                &mut lines,
                &format!("bank {banks}, {episode}: contrast step"),
            );
            contrasts += got
                .edges
                .iter()
                .filter(|e| e.relation == Relation::Diverges)
                .count();
        }
        for _ in 0..1 {
            let head: Vec<&str> = lines.next().unwrap().split(' ').collect();
            assert_eq!(head[0], "MRG");
            let (now, k): (i64, usize) = (head[1].parse().unwrap(), head[2].parse().unwrap());
            let sides: Vec<HashSet<String>> = (0..k)
                .map(|i| list(head[3 + i]).into_iter().collect())
                .collect();
            let got = merge_mutation_for(&bank, &sides, now, &actions, None);
            check(
                &got,
                &head[3 + k..],
                &mut lines,
                &format!("bank {banks}, merge"),
            );
        }
        assert_eq!(lines.next(), Some("END"));
        banks += 1;
    }
    assert!(
        banks >= 40 && clusters >= 15 && registered >= 100 && versions >= 15 && contrasts >= 5,
        "{banks} {clusters} {registered} {contrasts} {versions}"
    );
}
