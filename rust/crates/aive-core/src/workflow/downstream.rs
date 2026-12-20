//! `downstreamOf` (`shared/.../workflow/WorkflowEngine.kt`): every task that depends on a failed one, directly or through
//! other tasks. The engine asks it when a failure cancels what was waiting on it.

use std::collections::{HashMap, HashSet};

/// One task of a definition, as far as the question reads it.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Node {
    /// `TaskDefinition.id`.
    pub id: String,
    /// `TaskDefinition.dependsOn`.
    pub depends_on: Vec<String>,
}

/// The ids of every task downstream of `failed`, in the order Kotlin finds them: wave by wave outwards from `failed`,
/// and within a wave in the definition's order. Kotlin re-scans every task for every wave (quadratic on a long chain);
/// this walks the reverse edges once, so a chain costs one pass. A repeated id (a malformed definition the validator
/// rejects) is answered once, at its first appearance in a wave, as Kotlin's set does. `failed` itself is in the answer
/// only if a cycle leads back to it.
pub fn downstream_of(tasks: &[Node], failed: &str) -> Vec<String> {
    // dependency id -> indices of the tasks that list it.
    let mut dependents: HashMap<&str, Vec<usize>> = HashMap::new();
    for (at, task) in tasks.iter().enumerate() {
        for dependency in &task.depends_on {
            dependents.entry(dependency.as_str()).or_default().push(at);
        }
    }
    let mut found: Vec<String> = Vec::new();
    let mut seen: HashSet<&str> = HashSet::new();
    let mut frontier: Vec<&str> = vec![failed];
    while !frontier.is_empty() {
        let mut wave: Vec<usize> = frontier
            .iter()
            .filter_map(|id| dependents.get(id))
            .flatten()
            .copied()
            .collect();
        wave.sort_unstable();
        wave.dedup();
        let mut next: Vec<&str> = Vec::new();
        let mut in_wave: HashSet<&str> = HashSet::new();
        for at in wave {
            let id = tasks[at].id.as_str();
            // Kotlin filters on `id !in found` before the wave is added, then the set drops repeats within the wave.
            if !seen.contains(id) && in_wave.insert(id) {
                next.push(id);
            }
        }
        for id in &next {
            seen.insert(id);
            found.push((*id).to_owned());
        }
        frontier = next;
    }
    found
}

#[cfg(test)]
mod tests {
    use super::*;

    fn node(id: &str, deps: &[&str]) -> Node {
        Node {
            id: id.into(),
            depends_on: deps.iter().map(|d| (*d).to_owned()).collect(),
        }
    }

    #[test]
    fn everything_after_the_failure_in_waves_and_nothing_else() {
        let tasks = [
            node("a", &[]),
            node("d", &["c"]),
            node("b", &["a"]),
            node("c", &["b", "a"]),
            node("x", &[]),
        ];
        assert_eq!(downstream_of(&tasks, "a"), ["b", "c", "d"]);
        assert_eq!(downstream_of(&tasks, "x"), Vec::<String>::new());
        assert_eq!(downstream_of(&tasks, "missing"), Vec::<String>::new());
    }

    #[test]
    fn a_cycle_back_to_the_failure_includes_it_once() {
        let tasks = [node("a", &["b"]), node("b", &["a"])];
        assert_eq!(downstream_of(&tasks, "a"), ["b", "a"]);
    }
}
