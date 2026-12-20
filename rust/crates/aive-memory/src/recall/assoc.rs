//! `MemoryAssociationStrength.kt` and the fan damping of `MemoryTool.kt`.

use crate::bank::model::MemoryEdge;
use indexmap::IndexMap;

/// Saturating accumulation of independent evidence: `1 - Π(1 - wᵢ)`, in doubles, as Kotlin does.
pub fn accumulate_association_strength(weights: impl IntoIterator<Item = f32>) -> f32 {
    let mut complement = 1.0f64;
    let mut saw = false;
    for w in weights {
        if w <= 0.0 {
            continue;
        }
        saw = true;
        complement *= 1.0 - w as f64;
    }
    if !saw {
        return 0.0;
    }
    ((1.0 - complement) as f32).clamp(0.0, 1.0)
}

/// The family of correlated evidence an edge belongs to, or none when it is independent.
fn correlated_family(edge: &MemoryEdge) -> Option<&'static str> {
    let basis = edge.metadata.get("basis")?;
    if basis.starts_with("scope:") {
        return Some("scope");
    }
    if let Some(rest) = basis.strip_prefix("lexical:") {
        let kind = edge
            .metadata
            .get("featureKind")
            .map(String::as_str)
            .unwrap_or(rest);
        return Some(match kind {
            "NounLemma" | "NounSense" | "CodeEntity" => "lexical-noun",
            "VerbLemma" | "VerbSense" | "VerbClass" | "CodeAction" => "lexical-verb",
            _ => "lexical-structure",
        });
    }
    None
}

/// Graph evidence without mistaking a newer representation of the same evidence for independent
/// reinforcement: correlated families count their strongest edge once; an `evidenceFamily` with
/// `evidencePolicy=latest` counts only its newest edge.
pub fn accumulate_association_evidence(edges: &[&MemoryEdge]) -> f32 {
    let mut independent: Vec<f32> = Vec::new();
    let mut latest: IndexMap<String, &MemoryEdge> = IndexMap::new();
    let mut strongest: IndexMap<String, f32> = IndexMap::new();
    for edge in edges {
        if let Some(family) = correlated_family(edge) {
            let current = strongest.get(family).copied().unwrap_or(0.0);
            strongest.insert(family.to_string(), current.max(edge.weight));
            continue;
        }
        let explicit = edge
            .metadata
            .get("evidenceFamily")
            .filter(|s| !s.trim().is_empty());
        let is_latest = edge.metadata.get("evidencePolicy").map(String::as_str) == Some("latest");
        match (explicit, is_latest) {
            (Some(family), true) => {
                let replace = latest
                    .get(family)
                    .is_none_or(|cur| edge.created_at_epoch_millis >= cur.created_at_epoch_millis);
                if replace {
                    latest.insert(family.clone(), edge);
                }
            }
            _ => independent.push(edge.weight),
        }
    }
    accumulate_association_strength(
        independent
            .into_iter()
            .chain(latest.values().map(|e| e.weight))
            .chain(strongest.values().copied()),
    )
}

/// `weightedTraversalScore`: strength attenuated by `1 / (1 + depth × 0.35)`.
pub fn weighted_traversal_score(edge_strength: f32, depth: usize) -> f32 {
    let attenuation = 1.0f32 / (1.0f32 + depth as f32 * 0.35f32);
    (edge_strength * attenuation).clamp(0.0, 1.0)
}

/// Links a memory may have before spreading from it is damped.
pub const FAN_FREE_LINKS: usize = 8;

/// ACT-R's fan effect, softened: `ln(e + 8) / ln(e + links)`; eight links or fewer are untouched.
pub fn fan_damping(links: usize) -> f32 {
    if links <= FAN_FREE_LINKS {
        1.0
    } else {
        ((std::f64::consts::E + FAN_FREE_LINKS as f64).ln()
            / (std::f64::consts::E + links as f64).ln()) as f32
    }
}
