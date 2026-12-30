//! Who is asked for advice: distinct eligible roles from the current catalog, favouring a different configured Source and
//! model for the second assessment. Neither establishes model-family or evidential independence. At most one slot goes to
//! a relevant previously observed exact instance; the rest stay ranked by description. No observed episode proves
//! competence, and nothing here launches a task or gives a role its tools.

use std::collections::{HashMap, HashSet};

use serde::{Deserialize, Serialize};

use super::{blank, utf16_cmp, Relevance};

/// A role of the catalog.
#[derive(Deserialize)]
pub(super) struct Role {
    id: String,
    name: String,
    description: String,
    enabled: bool,
    agent: bool,
}

/// The catalog and the question advice is wanted on.
#[derive(Deserialize)]
pub(super) struct Roster {
    question: String,
    roster: Vec<Role>,
    /// The queen's own role, never recruited.
    excluded: String,
}

/// The words a role is ranked by.
fn described(name: &str, description: &str) -> String {
    format!("{name} {description}")
}

/// Positions in the roster of the roles that may be asked, most relevant first: enabled agents, each id once (an id that
/// appears twice is left out).
pub(super) fn candidates(ask: Roster) -> Vec<usize> {
    let eligible: Vec<usize> = (0..ask.roster.len())
        .filter(|&i| {
            let r = &ask.roster[i];
            r.enabled && r.agent && r.id != ask.excluded
        })
        .collect();
    let mut count: HashMap<&str, usize> = HashMap::new();
    for &i in &eligible {
        *count.entry(&ask.roster[i].id).or_default() += 1;
    }
    let mut relevance = Relevance::to(&ask.question);
    let mut ranked: Vec<(usize, f32)> = eligible
        .into_iter()
        .filter(|&i| count[ask.roster[i].id.as_str()] == 1)
        .map(|i| {
            let r = &ask.roster[i];
            (i, relevance.score(&described(&r.name, &r.description)))
        })
        .collect();
    ranked.sort_by(|a, b| {
        b.1.total_cmp(&a.1)
            .then_with(|| utf16_cmp(&ask.roster[a.0].id, &ask.roster[b.0].id))
    });
    ranked.into_iter().map(|r| r.0).collect()
}

/// One Source and model an offer may use.
#[derive(PartialEq, Eq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Use {
    source_id: String,
    model_id: Option<String>,
    bills_per_token: bool,
}

/// A model the app can offer a candidate: from the factory for one Source, or the role's prepared voice.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Offer {
    source: Option<String>,
    uses: Vec<Use>,
    /// The identity the candidate would have on this route.
    instance_id: String,
}

/// An eligible role and the models it could be given.
#[derive(Deserialize)]
pub(super) struct Candidate {
    id: String,
    name: String,
    description: String,
    pin: Option<String>,
    offers: Vec<Offer>,
}

/// A pointer to an instance seen on this topic before.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Episode {
    role_id: String,
    specialist_id: String,
    matched_episodes: i64,
    last_episode_at: Option<i64>,
    stale: bool,
}

/// What the choice is made from.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Selection {
    question: String,
    /// In the order [`candidates`] gave.
    candidates: Vec<Candidate>,
    source_ids: Vec<String>,
    /// Whether offers come from a model factory, rather than prepared voices.
    factory: bool,
    experience: Vec<Episode>,
    returning_instances: HashSet<String>,
    verified_skills: HashMap<String, i64>,
}

/// One recruit: the candidate and which of its offers to use.
#[derive(Serialize, Debug, PartialEq, Eq)]
pub(super) struct Pick {
    role: usize,
    offer: usize,
}

/// Whether every Source the offer may use is `source`, and it names at least one.
fn only(offer: &Offer, source: &str) -> bool {
    !offer.uses.is_empty() && offer.uses.iter().all(|u| u.source_id == source)
}

impl Selection {
    /// The factory's offer for one Source.
    fn offered_by(&self, candidate: &Candidate, source: &str) -> Option<usize> {
        candidate
            .offers
            .iter()
            .position(|o| o.source.as_deref() == Some(source) && only(o, source))
    }

    /// The prepared voice, when the role's pin allows it.
    fn prepared(candidate: &Candidate) -> Option<usize> {
        candidate
            .offers
            .first()
            .filter(|o| candidate.pin.as_deref().is_none_or(|pin| only(o, pin)))
            .map(|_| 0)
    }

    /// Every offer that may stand for a historical pointer.
    fn possible(&self, candidate: &Candidate) -> Vec<usize> {
        if !self.factory {
            return Self::prepared(candidate).into_iter().collect();
        }
        match &candidate.pin {
            Some(pin) => self.offered_by(candidate, pin).into_iter().collect(),
            None => self
                .source_ids
                .iter()
                .filter_map(|s| self.offered_by(candidate, s))
                .collect(),
        }
    }

    /// The candidate that takes the experienced slot: among those exactly as relevant as the first with a pointer, the
    /// most verified skill, then a pointer that is not stale, then the newest.
    fn experienced(&self) -> Option<Pick> {
        let matches: Vec<Pick> = self
            .candidates
            .iter()
            .enumerate()
            .filter_map(|(role, candidate)| {
                let ids: HashSet<&str> = self
                    .experience
                    .iter()
                    .filter(|e| e.role_id == candidate.id && e.matched_episodes > 0)
                    .map(|e| e.specialist_id.as_str())
                    .collect();
                if ids.is_empty() {
                    return None;
                }
                self.possible(candidate)
                    .into_iter()
                    .find(|&o| ids.contains(candidate.offers[o].instance_id.as_str()))
                    .map(|offer| Pick { role, offer })
            })
            .collect();
        let mut relevance = Relevance::to(&self.question);
        let mut score = |pick: &Pick| {
            let c = &self.candidates[pick.role];
            relevance.score(&described(&c.name, &c.description))
        };
        let top = score(matches.first()?);
        let rank = |pick: &Pick| {
            let id = &self.candidates[pick.role].offers[pick.offer].instance_id;
            let seen = self.experience.iter().find(|e| &e.specialist_id == id);
            (
                self.verified_skills.get(id).copied().unwrap_or(0),
                i32::from(!seen.is_some_and(|e| e.stale)),
                seen.and_then(|e| e.last_episode_at).unwrap_or(i64::MIN),
            )
        };
        let mut best: Option<Pick> = None;
        for pick in matches {
            if score(&pick).total_cmp(&top).is_eq()
                && best.as_ref().is_none_or(|b| rank(b) < rank(&pick))
            {
                best = Some(pick);
            }
        }
        best
    }
}

/// The recruits in order: the experienced one first, then every other candidate a model can be had for.
pub(super) fn select(ask: Selection) -> Vec<Pick> {
    let experienced = ask.experienced();
    let first = experienced.as_ref().map(|p| p.role);
    let order = first
        .into_iter()
        .chain((0..ask.candidates.len()).filter(|&i| Some(i) != first));
    let mut used: HashSet<&str> = HashSet::new();
    let mut used_models: HashSet<&str> = HashSet::new();
    let mut selected = Vec::new();
    for role in order {
        let candidate = &ask.candidates[role];
        let chosen = if !ask.factory {
            Selection::prepared(candidate)
        } else {
            let choices: Vec<&str> = match &candidate.pin {
                Some(pin) => vec![pin.as_str()],
                None => {
                    let mut sources: Vec<&str> =
                        ask.source_ids.iter().map(String::as_str).collect();
                    sources.sort_by_key(|s| used.contains(s));
                    sources
                }
            };
            let available: Vec<usize> = choices
                .iter()
                .filter_map(|s| ask.offered_by(candidate, s))
                .collect();
            // Prefer distinct configured identifiers among unused Sources; unknown is not diversity.
            let returning = available.iter().copied().find(|&o| {
                ask.returning_instances
                    .contains(&candidate.offers[o].instance_id)
            });
            returning
                .or_else(|| {
                    let pointer = experienced.as_ref()?;
                    let holder = &ask.candidates[pointer.role];
                    available.iter().copied().find(|&o| {
                        holder.id == candidate.id
                            && candidate.offers[o].uses == holder.offers[pointer.offer].uses
                    })
                })
                .or_else(|| {
                    if used_models.is_empty() || candidate.pin.is_some() {
                        available.first().copied()
                    } else {
                        available.iter().copied().min_by_key(|&o| {
                            let uses = &candidate.offers[o].uses;
                            let same_source =
                                uses.iter().any(|u| used.contains(u.source_id.as_str()));
                            let models: Vec<&str> = uses.iter().filter_map(model).collect();
                            let same_model =
                                models.is_empty() || models.iter().any(|m| used_models.contains(m));
                            (same_source, same_model)
                        })
                    }
                })
        };
        let Some(offer) = chosen else { continue };
        for u in &candidate.offers[offer].uses {
            used.insert(&u.source_id);
            used_models.extend(model(u));
        }
        selected.push(Pick { role, offer });
    }
    selected
}

/// The model a Source is configured with, when it names one.
fn model(u: &Use) -> Option<&str> {
    u.model_id.as_deref().filter(|id| !blank(id))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn offer(role: &str, source: &str, model: &str) -> Offer {
        Offer {
            source: Some(source.to_owned()),
            uses: vec![Use {
                source_id: source.to_owned(),
                model_id: Some(model.to_owned()),
                bills_per_token: false,
            }],
            instance_id: format!("{role}@{source}"),
        }
    }

    fn candidate(id: &str, pin: Option<&str>, offers: &[(&str, &str)]) -> Candidate {
        Candidate {
            id: id.to_owned(),
            name: "Indexing".to_owned(),
            description: "indexing".to_owned(),
            pin: pin.map(str::to_owned),
            offers: offers.iter().map(|(s, m)| offer(id, s, m)).collect(),
        }
    }

    fn selection(candidates: Vec<Candidate>) -> Selection {
        Selection {
            question: "indexing".to_owned(),
            candidates,
            source_ids: ["a", "b", "c"].map(str::to_owned).to_vec(),
            factory: true,
            experience: Vec::new(),
            returning_instances: HashSet::new(),
            verified_skills: HashMap::new(),
        }
    }

    const ALL: [(&str, &str); 3] = [("a", "shared"), ("b", "shared"), ("c", "different")];

    fn sources(ask: Selection) -> Vec<(usize, String)> {
        let ids: Vec<Vec<String>> = ask
            .candidates
            .iter()
            .map(|c| c.offers.iter().filter_map(|o| o.source.clone()).collect())
            .collect();
        select(ask)
            .into_iter()
            .map(|p| (p.role, ids[p.role][p.offer].clone()))
            .collect()
    }

    fn named(picks: &[(usize, &str)]) -> Vec<(usize, String)> {
        picks.iter().map(|(r, s)| (*r, (*s).to_owned())).collect()
    }

    #[test]
    fn a_different_model_is_preferred_and_a_pin_never_falls_back() {
        let both = selection(vec![candidate("a", None, &ALL), candidate("b", None, &ALL)]);
        assert_eq!(sources(both), named(&[(0, "a"), (1, "c")]));
        let pinned = selection(vec![
            candidate("a", None, &ALL),
            candidate("b", Some("b"), &[("b", "shared")]),
        ]);
        assert_eq!(sources(pinned), named(&[(0, "a"), (1, "b")]));
        let unlinked = selection(vec![candidate("a", Some("pinned"), &[])]);
        assert!(select(unlinked).is_empty());
    }

    #[test]
    fn a_returning_instance_keeps_its_source() {
        let mut ask = selection(vec![candidate("a", None, &ALL)]);
        ask.returning_instances = HashSet::from(["a@b".to_owned()]);
        assert_eq!(sources(ask), named(&[(0, "b")]));
    }

    #[test]
    fn skill_then_freshness_break_only_a_relevance_tie() {
        let run = |skill: i64, stale_a: bool| {
            let mut ask = selection(vec![candidate("a", None, &ALL), candidate("b", None, &ALL)]);
            ask.experience = ["a", "b"]
                .map(|id| Episode {
                    role_id: id.to_owned(),
                    specialist_id: format!("{id}@a"),
                    matched_episodes: 1,
                    last_episode_at: None,
                    stale: stale_a && id == "a",
                })
                .into();
            ask.verified_skills = HashMap::from([("a@a".to_owned(), skill)]);
            select(ask)[0].role
        };
        assert_eq!(run(0, false), 0);
        assert_eq!(run(0, true), 1);
        assert_eq!(run(4, true), 0);
    }

    #[test]
    fn candidates_are_enabled_agents_once_each_by_relevance_then_id() {
        let role = |id: &str, description: &str, enabled: bool| Role {
            id: id.to_owned(),
            name: "Role".to_owned(),
            description: description.to_owned(),
            enabled,
            agent: true,
        };
        let out = candidates(Roster {
            question: "database indexing".to_owned(),
            roster: vec![
                role("orchestrator", "database indexing", true),
                role("z", "database indexing", true),
                role("off", "database indexing", false),
                role("garden", "flowers", true),
                role("a", "database indexing", true),
                role("twice", "x", true),
                role("twice", "x", true),
            ],
            excluded: "orchestrator".to_owned(),
        });
        assert_eq!(out, [4, 1, 3]);
    }
}
