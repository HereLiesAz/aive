//! `MemoryWebLayout.kt`: where each node of the Memory Web sits. A force layout, deterministic for a given graph: links pull related nodes
//! together (stronger links harder), every pair near each other pushes apart (found through a grid, so a bank of thousands costs a few passes of
//! near-linear work), and a weak gravity keeps clusters on one canvas. The `f32` operations are Kotlin's, in Kotlin's order; sine, cosine, square
//! root and power are the double functions rounded to `f32`, as Kotlin's `Float` functions are.

use std::collections::HashMap;

use crate::web::WebGraph;

/// `WebPoint`.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct WebPoint {
    pub x: f32,
    pub y: f32,
}

/// `WebLayout`: positions in the graph's node order.
#[derive(Debug, Clone, PartialEq)]
pub struct WebLayout {
    pub positions: Vec<(String, WebPoint)>,
    /// Everything fits inside this.
    pub radius: f32,
    /// What Fit frames: the web without its few far-flung outliers.
    pub fit_radius: f32,
}

fn sqrtf(x: f32) -> f32 {
    f64::from(x).sqrt() as f32
}

fn sinf(x: f32) -> f32 {
    f64::from(x).sin() as f32
}

fn cosf(x: f32) -> f32 {
    f64::from(x).cos() as f32
}

fn powf(x: f32, y: f32) -> f32 {
    f64::from(x).powf(f64::from(y)) as f32
}

/// Kotlin `Float.toInt()`: saturating, NaN is zero (Rust's `as` does exactly this).
fn floor_to_int(p: f32, cell: f32) -> i32 {
    (p / cell).floor() as i32
}

fn key(gx: i32, gy: i32) -> i64 {
    ((gx as i64) << 32) ^ ((gy as i64) & 0xFFFF_FFFF)
}

/// `nodeRadius`: small, so the web reads as clusters of dots.
pub fn node_radius(size: f32) -> f32 {
    2.0 + 7.0 * sqrtf(size.clamp(0.05, 1.5))
}

/// `MemoryWebLayout.layout`.
pub fn layout(graph: &WebGraph, iterations: i32) -> WebLayout {
    let n = graph.nodes.len();
    if n == 0 {
        return WebLayout {
            positions: Vec::new(),
            radius: 0.0,
            fit_radius: 0.0,
        };
    }
    let mut index: HashMap<&str, usize> = HashMap::with_capacity(n * 2);
    for (i, node) in graph.nodes.iter().enumerate() {
        index.insert(node.id.as_str(), i);
    }
    let mut x = vec![0f32; n];
    let mut y = vec![0f32; n];
    let mut vx = vec![0f32; n];
    let mut vy = vec![0f32; n];
    // A sunflower spiral: spread evenly and the same every time.
    let golden = (std::f64::consts::PI * (3.0 - 5.0f64.sqrt())) as f32;
    for i in 0..n {
        let r = 10.0 * sqrtf(i as f32 + 0.5);
        x[i] = r * cosf(i as f32 * golden);
        y[i] = r * sinf(i as f32 * golden);
    }
    let mut from = Vec::with_capacity(graph.edges.len());
    let mut to = Vec::with_capacity(graph.edges.len());
    let mut weight = Vec::with_capacity(graph.edges.len());
    let mut degree = vec![0i32; n];
    for edge in &graph.edges {
        let (Some(&a), Some(&b)) = (index.get(edge.from.as_str()), index.get(edge.to.as_str()))
        else {
            continue;
        };
        if a == b {
            continue;
        }
        from.push(a);
        to.push(b);
        weight.push(edge.weight.clamp(0.0, 1.0));
        degree[a] += 1;
        degree[b] += 1;
    }
    let radius: Vec<f32> = graph.nodes.iter().map(|n| node_radius(n.size)).collect();
    let cutoff = 150f32;
    let charge = 70f32;
    let mut alpha = 1f32;
    let alpha_decay = 1.0 - powf(0.001, 1.0 / iterations.max(1) as f32);

    for _ in 0..iterations.max(0) {
        // Repulsion between nodes near each other, found through a grid of cells.
        let mut grid: HashMap<i64, Vec<usize>> = HashMap::with_capacity(n);
        for i in 0..n {
            grid.entry(key(floor_to_int(x[i], cutoff), floor_to_int(y[i], cutoff)))
                .or_default()
                .push(i);
        }
        for i in 0..n {
            let cx = floor_to_int(x[i], cutoff);
            let cy = floor_to_int(y[i], cutoff);
            for gx in cx.wrapping_sub(1)..=cx.wrapping_add(1) {
                for gy in cy.wrapping_sub(1)..=cy.wrapping_add(1) {
                    let Some(bucket) = grid.get(&key(gx, gy)) else {
                        continue;
                    };
                    for &j in bucket {
                        if j <= i {
                            continue;
                        }
                        let mut dx = x[i] - x[j];
                        let mut dy = y[i] - y[j];
                        let mut d2 = dx * dx + dy * dy;
                        if d2 < 0.01 {
                            // Exactly stacked: part them along a fixed direction by index.
                            dx = 0.1 * (((i as i32 - j as i32) % 7) + 1) as f32;
                            dy = 0.1 * (((j + i) as i32 % 5) + 1) as f32;
                            d2 = dx * dx + dy * dy;
                        }
                        if d2 > cutoff * cutoff {
                            continue;
                        }
                        let d = sqrtf(d2);
                        let minimum = radius[i] + radius[j] + 2.0;
                        // Charge falls as 1/d; touching nodes also push apart outright.
                        let push = charge * alpha / d
                            + if d < minimum {
                                (minimum - d) * 0.5
                            } else {
                                0.0
                            };
                        let fx = dx / d * push;
                        let fy = dy / d * push;
                        vx[i] += fx;
                        vy[i] += fy;
                        vx[j] -= fx;
                        vy[j] -= fy;
                    }
                }
            }
        }
        // Springs along links: a stronger link wants to be shorter, a hub's links are each softer.
        for e in 0..from.len() {
            let (a, b) = (from[e], to[e]);
            let dx = (x[b] + vx[b]) - (x[a] + vx[a]);
            let dy = (y[b] + vy[b]) - (y[a] + vy[a]);
            let l = 0.01f32.max(sqrtf(dx * dx + dy * dy));
            let rest = 22.0 + 40.0 * (1.0 - weight[e]);
            let stiffness = 1.0 / degree[a].min(degree[b]).max(1) as f32;
            let k = (l - rest) / l * alpha * stiffness;
            let fx = dx * k;
            let fy = dy * k;
            let bias = degree[a] as f32 / (degree[a] + degree[b]).max(1) as f32;
            vx[b] -= fx * bias;
            vy[b] -= fy * bias;
            vx[a] += fx * (1.0 - bias);
            vy[a] += fy * (1.0 - bias);
        }
        for i in 0..n {
            // A weak gravity keeps unconnected clusters on the canvas.
            vx[i] -= x[i] * 0.01 * alpha;
            vy[i] -= y[i] * 0.01 * alpha;
            vx[i] *= 0.6;
            vy[i] *= 0.6;
            x[i] += vx[i];
            y[i] += vy[i];
        }
        alpha -= alpha * alpha_decay;
    }
    let mut max_radius = 0f32;
    let mut positions = Vec::with_capacity(n);
    for i in 0..n {
        positions.push((graph.nodes[i].id.clone(), WebPoint { x: x[i], y: y[i] }));
        max_radius = max_radius.max(sqrtf(x[i] * x[i] + y[i] * y[i]) + radius[i]);
    }
    let mut distances: Vec<f32> = (0..n).map(|i| sqrtf(x[i] * x[i] + y[i] * y[i])).collect();
    distances.sort_by(|a, b| a.total_cmp(b));
    let at = (n - 1).min((n as f32 * 0.96) as usize);
    let fit = max_radius.min(distances[at] + 20.0);
    WebLayout {
        positions,
        radius: max_radius,
        fit_radius: fit,
    }
}
