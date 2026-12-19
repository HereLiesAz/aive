//! Orbit camera and monospace-aware projection.
//!
//! Screen units are *cell widths*: a cell is `1` wide and `cell_aspect` tall
//! (terminal cells are roughly twice as tall as wide). A world-space circle
//! therefore projects to a physical circle and, once the row axis is divided by
//! `cell_aspect`, to an ellipse of cells that is `aspect` times wider than tall
//! in cell counts: it looks round on screen.

use crate::math::V3;

/// Anything closer than this along the view axis is behind the camera.
pub const NEAR: f32 = 0.05;

/// Orbit camera. `yaw = 0, pitch = 0` looks down `-z` from `+z`.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Camera {
    /// Point the camera orbits and looks at.
    pub target: V3,
    /// Rotation about world Y, radians.
    pub yaw: f32,
    /// Elevation, radians (clamped to just under +-90 degrees).
    pub pitch: f32,
    /// Distance from the target.
    pub distance: f32,
    /// Vertical field of view in degrees.
    pub fov_y_deg: f32,
}

impl Default for Camera {
    fn default() -> Self {
        Self {
            target: V3::ZERO,
            yaw: 0.0,
            pitch: 0.0,
            distance: 12.0,
            fov_y_deg: 40.0,
        }
    }
}

impl Camera {
    /// Orbits by `(dyaw, dpitch)` radians.
    pub fn orbit(&mut self, dyaw: f32, dpitch: f32) {
        self.yaw += dyaw;
        self.pitch = (self.pitch + dpitch).clamp(-1.5, 1.5);
    }

    /// Multiplies the distance by `factor` (`< 1` zooms in).
    pub fn zoom(&mut self, factor: f32) {
        self.distance = (self.distance * factor).clamp(0.5, 500.0);
    }

    /// Resolves the camera for a `w x h` cell grid with the given cell aspect.
    pub fn frame(&self, w: usize, h: usize, cell_aspect: f32) -> CameraFrame {
        let pitch = self.pitch.clamp(-1.5, 1.5);
        let (sy, cy) = self.yaw.sin_cos();
        let (sp, cp) = pitch.sin_cos();
        let pos = self.target + V3::new(cp * sy, sp, cp * cy) * self.distance;
        let forward = (self.target - pos).normalized();
        let right = forward.cross(V3::new(0.0, 1.0, 0.0)).normalized();
        let up = right.cross(forward);
        let aspect = cell_aspect.max(0.5);
        let half_h = (h as f32) * aspect * 0.5;
        let focal = half_h / (self.fov_y_deg.to_radians() * 0.5).tan();
        CameraFrame {
            pos,
            forward,
            right,
            up,
            focal,
            w,
            h,
            aspect,
        }
    }
}

/// A camera resolved against a concrete grid size.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct CameraFrame {
    /// Eye position.
    pub pos: V3,
    /// Unit view direction.
    pub forward: V3,
    /// Unit screen-right.
    pub right: V3,
    /// Unit screen-up.
    pub up: V3,
    /// Focal length in cell widths.
    pub focal: f32,
    /// Grid width in cells.
    pub w: usize,
    /// Grid height in cells.
    pub h: usize,
    /// Cell height divided by cell width.
    pub aspect: f32,
}

impl CameraFrame {
    /// Unit world-space ray direction through the centre of cell `(cx, cy)`.
    #[inline]
    pub fn ray_dir(&self, cx: usize, cy: usize) -> V3 {
        let sx = cx as f32 + 0.5 - self.w as f32 * 0.5;
        let sy = (cy as f32 + 0.5 - self.h as f32 * 0.5) * self.aspect;
        (self.forward * self.focal + self.right * sx - self.up * sy).normalized()
    }

    /// Projects a world point to `(cell_x, cell_y, depth)` where depth is the
    /// distance along the view axis. `None` when behind the near plane.
    pub fn project(&self, p: V3) -> Option<(f32, f32, f32)> {
        let pc = p - self.pos;
        let z = pc.dot(self.forward);
        if z <= NEAR {
            return None;
        }
        let x = pc.dot(self.right) / z * self.focal + self.w as f32 * 0.5;
        let y = -pc.dot(self.up) / z * self.focal / self.aspect + self.h as f32 * 0.5;
        Some((x, y, z))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn target_projects_to_centre() {
        let cam = Camera::default();
        let fr = cam.frame(80, 24, 2.0);
        let (x, y, z) = fr.project(V3::ZERO).unwrap();
        assert!((x - 40.0).abs() < 1e-3 && (y - 12.0).abs() < 1e-3);
        assert!((z - 12.0).abs() < 1e-3);
    }

    #[test]
    fn behind_camera_is_none() {
        let fr = Camera::default().frame(80, 24, 2.0);
        assert!(fr.project(V3::new(0.0, 0.0, 50.0)).is_none());
    }

    #[test]
    fn up_is_up_and_right_is_right() {
        let fr = Camera::default().frame(80, 24, 2.0);
        let (x, y, _) = fr.project(V3::new(1.0, 1.0, 0.0)).unwrap();
        assert!(x > 40.0 && y < 12.0);
    }

    #[test]
    fn ray_through_projected_point_hits_it() {
        let fr = Camera::default().frame(80, 24, 2.0);
        let p = V3::new(1.5, -0.5, 0.0);
        let (x, y, _) = fr.project(p).unwrap();
        // The ray through the nearest cell centre passes within about half a cell.
        let rd = fr.ray_dir(x as usize, y as usize);
        let t = (p - fr.pos).dot(rd);
        let miss = (fr.pos + rd * t - p).len();
        assert!(miss < 0.35, "miss {miss}");
    }
}
