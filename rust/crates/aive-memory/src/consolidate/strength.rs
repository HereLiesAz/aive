//! Associative strength (`MemoryAssociationStrength.kt`): independent evidence accumulates with diminishing returns,
//! `1 - Π(1 - wᵢ)`, never by linear addition. Correlated families of evidence (one word read as lemma, class and sense;
//! the nested orchestration scopes) count once, by their strongest edge; a family that declares `evidencePolicy=latest`
//! counts by its newest edge.

use super::model::{Edge, Relation};

/// `accumulateAssociationStrength`: `1 - Π(1 - w)` over the positive weights, as `f32`.
pub fn accumulate_association_strength(weights: &[f32]) -> f32 {
    let mut complement = 1.0f64;
    let mut saw_evidence = false;
    for &weight in weights {
        debug_assert!(
            (0.0..=1.0).contains(&weight),
            "Association evidence weight must be normalized"
        );
        if weight <= 0.0 {
            continue;
        }
        saw_evidence = true;
        complement *= 1.0 - weight as f64;
    }
    if !saw_evidence {
        return 0.0;
    }
    ((1.0 - complement) as f32).clamp(0.0, 1.0)
}

/// The family of correlated evidence an edge belongs to, or `None` when it is independent.
fn correlated_family(edge: &Edge) -> Option<&'static str> {
    let basis = edge.metadata.get("basis")?;
    if basis.starts_with("scope:") {
        return Some("scope");
    }
    if let Some(rest) = basis.strip_prefix("lexical:") {
        let kind = edge
            .metadata
            .get("featureKind")
            .map_or(rest, String::as_str);
        return Some(match kind {
            "NounLemma" | "NounSense" | "CodeEntity" => "lexical-noun",
            "VerbLemma" | "VerbSense" | "VerbClass" | "CodeAction" => "lexical-verb",
            _ => "lexical-structure",
        });
    }
    None
}

/// `accumulateAssociationEvidence`: graph evidence without mistaking a newer representation of the same evidence for independent
/// reinforcement. The order the three groups are multiplied in is the Kotlin one (independent, newest of each `latest` family in
/// order of first appearance, strongest of each correlated family in order of first appearance), since it fixes the float result.
pub fn accumulate_association_evidence(edges: &[&Edge]) -> f32 {
    let mut independent: Vec<f32> = Vec::new();
    let mut latest_by_family: Vec<(String, &Edge)> = Vec::new();
    let mut strongest_by_family: Vec<(&'static str, f32)> = Vec::new();
    for &edge in edges {
        if let Some(family) = correlated_family(edge) {
            match strongest_by_family.iter_mut().find(|(f, _)| *f == family) {
                Some((_, w)) => *w = w.max(edge.weight),
                None => strongest_by_family.push((family, 0.0f32.max(edge.weight))),
            }
            continue;
        }
        let explicit = edge
            .metadata
            .get("evidenceFamily")
            .filter(|f| crate::consolidate::kt::is_not_blank(f));
        let is_latest = edge
            .metadata
            .get("evidencePolicy")
            .is_some_and(|p| p == "latest");
        let Some(family) = explicit.filter(|_| is_latest) else {
            independent.push(edge.weight);
            continue;
        };
        match latest_by_family.iter_mut().find(|(f, _)| f == family) {
            Some((_, current)) => {
                if edge.created_at >= current.created_at {
                    *current = edge;
                }
            }
            None => latest_by_family.push((family.clone(), edge)),
        }
    }
    let all: Vec<f32> = independent
        .into_iter()
        .chain(latest_by_family.iter().map(|(_, e)| e.weight))
        .chain(strongest_by_family.iter().map(|(_, w)| *w))
        .collect();
    accumulate_association_strength(&all)
}

/// `MemoryRelationKind.isAssociativeEvidence`.
pub fn is_associative_evidence(relation: Relation) -> bool {
    matches!(relation, Relation::SimilarTo | Relation::AssociatedWith)
}
