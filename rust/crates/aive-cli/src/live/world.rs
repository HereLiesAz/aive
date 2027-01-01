//! A swarm as a picture: its creatures laid out by what waits on what, in the
//! shape `aive-ascii` draws. The control API gives no positions, so they are
//! worked out here, the same way each time.

use aive_core::snapshot::{EdgeColumns, NodeColumns, PulseColumns};
use aive_core::RenderSnapshot;

/// One creature as the picture needs it.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Body {
    /// The creature's id.
    pub id: String,
    /// Its name.
    pub name: String,
    /// Creatures it waits on.
    pub depends_on: Vec<String>,
    /// Its step's status, empty for a hive that is not running.
    pub status: String,
}

/// Depth of each body: one more than the deepest it waits on. Loops, which a
/// swarm cannot have, stop at the number of bodies.
fn depths(bodies: &[Body]) -> Vec<usize> {
    let mut depth = vec![0usize; bodies.len()];
    for _ in 0..bodies.len() {
        let mut moved = false;
        for (i, body) in bodies.iter().enumerate() {
            let under = body
                .depends_on
                .iter()
                .filter_map(|d| bodies.iter().position(|b| &b.id == d))
                .map(|j| depth[j] + 1)
                .max()
                .unwrap_or(0)
                .min(bodies.len());
            if under > depth[i] {
                depth[i] = under;
                moved = true;
            }
        }
        if !moved {
            break;
        }
    }
    depth
}

/// Lifecycle tag, erosion, trust and activity for a step's status.
fn look(status: &str) -> (u8, f32, f32, f32) {
    match status {
        "Created" | "Blocked" | "Ready" => (0, 0.0, 1.0, 0.1),
        "Planning" | "Running" | "Verifying" => (1, 0.0, 1.0, 1.0),
        "AwaitingApproval" => (1, 0.0, 1.0, 0.5),
        "Retrying" => (4, 0.0, 0.6, 0.8),
        "Escalated" => (5, 0.0, 0.3, 0.5),
        "Failed" => (6, 0.5, 0.2, 0.0),
        "Cancelled" => (6, 0.8, 0.5, 0.0),
        _ => (1, 0.0, 1.0, 0.2),
    }
}

/// The picture of `bodies`. A node's id is its place in `bodies` plus one.
pub fn snapshot(bodies: &[Body]) -> RenderSnapshot {
    let depth = depths(bodies);
    let mut nodes = NodeColumns::default();
    let mut edges = EdgeColumns::default();
    for (i, body) in bodies.iter().enumerate() {
        let level: Vec<usize> = (0..bodies.len())
            .filter(|&j| depth[j] == depth[i])
            .collect();
        let place = level.iter().position(|&j| j == i).unwrap_or(0);
        let (tag, erosion, trust, activity) = look(&body.status);
        nodes.node_ids.push(i as u64 + 1);
        nodes.pos_x.push(depth[i] as f32 * 1.4);
        nodes
            .pos_y
            .push((place as f32 - (level.len() - 1) as f32 / 2.0) * 1.1);
        nodes.pos_z.push(if i % 2 == 0 { 0.25 } else { -0.25 });
        nodes.radius.push(0.3);
        nodes.trust.push(trust);
        nodes.activity.push(activity);
        nodes.lifecycle.push(tag);
        nodes.cull_erosion.push(erosion);
        for from in body
            .depends_on
            .iter()
            .filter_map(|d| bodies.iter().position(|b| &b.id == d))
        {
            edges.from.push(from as u32);
            edges.to.push(i as u32);
            edges.flux.push(if activity >= 1.0 { 0.9 } else { 0.3 });
            edges.age.push(1.0);
        }
    }
    RenderSnapshot::new(0, 0.0, nodes, edges, PulseColumns::default())
        .unwrap_or_else(|_| RenderSnapshot::empty(0, 0.0))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn body(id: &str, after: &[&str], status: &str) -> Body {
        Body {
            id: id.into(),
            name: id.into(),
            depends_on: after.iter().map(|s| (*s).to_string()).collect(),
            status: status.into(),
        }
    }

    #[test]
    fn what_waits_sits_further_along_and_is_joined() {
        let s = snapshot(&[
            body("b", &["a"], "Running"),
            body("a", &[], "Completed"),
            body("c", &["a", "gone"], "Failed"),
        ]);
        assert!(s.pos_x[0] > s.pos_x[1]);
        assert_eq!(s.edge_count(), 2);
        assert_eq!(s.lifecycle, [1, 1, 6]);
        assert!(s.validate().is_ok());
    }

    #[test]
    fn a_loop_and_nothing_still_make_a_picture() {
        assert_eq!(snapshot(&[]).node_count(), 0);
        let s = snapshot(&[body("a", &["b"], ""), body("b", &["a"], "")]);
        assert_eq!(s.node_count(), 2);
    }
}
