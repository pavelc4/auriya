use anyhow::Result;
use serde::{Deserialize, Serialize};
use std::path::Path;

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct DisplayMode {
    pub id: u32,
    pub width: u32,
    pub height: u32,
    pub fps: f32,
}

/// Query supported display modes via Native Binder (`IDisplayManager` / `SurfaceFlingerAIDL`),
/// falling back to kernel DRM sysfs mode lists without spawning `dumpsys`.
pub async fn get_app_supported_modes() -> Result<Vec<DisplayMode>> {
    let modes = tokio::task::spawn_blocking(query_supported_modes_blocking).await??;
    Ok(modes)
}

fn query_supported_modes_blocking() -> Result<Vec<DisplayMode>> {
    #[cfg(target_os = "android")]
    {
        if let Ok(Some(modes)) = crate::platform::binder::query_binder_display_modes(0)
            && !modes.is_empty()
        {
            return Ok(modes);
        }
    }

    let drm_modes = read_drm_display_modes_from(Path::new("/sys/class/drm"));
    if !drm_modes.is_empty() {
        return Ok(drm_modes);
    }

    anyhow::bail!("No supported display modes available from Binder or DRM sysfs")
}

/// Query the primary display screen resolution as `(width, height)` from
/// Native Binder display modes or kernel DRM sysfs (no `wm size` subshell).
pub async fn get_screen_resolution() -> Option<(u32, u32)> {
    let modes = get_app_supported_modes().await.ok()?;
    let mode = modes.iter().max_by_key(|m| m.width * m.height)?;
    if mode.width > 0 && mode.height > 0 {
        Some((mode.width, mode.height))
    } else {
        None
    }
}

/// Read display modes from kernel DRM connector `modes` files (e.g. `card0-DSI-1/modes`).
pub fn read_drm_display_modes_from(drm_dir: &Path) -> Vec<DisplayMode> {
    let Ok(entries) = std::fs::read_dir(drm_dir) else {
        return Vec::new();
    };
    for entry in entries.flatten() {
        let name = entry.file_name();
        let name_str = name.to_string_lossy();
        if !name_str.contains("DSI") && !name_str.contains("eDP") {
            continue;
        }
        if let Ok(raw) = std::fs::read_to_string(entry.path().join("modes")) {
            let parsed = parse_drm_modes(&raw);
            if !parsed.is_empty() {
                return parsed;
            }
        }
    }
    Vec::new()
}

/// Parse kernel DRM `modes` entries such as `1080x2400x120vid`, `1080x2400@90`, or `1080x2400`.
pub fn parse_drm_modes(input: &str) -> Vec<DisplayMode> {
    let mut modes = Vec::new();
    let mut next_id = 1u32;

    for raw_line in input.lines() {
        let line = raw_line.trim();
        if line.is_empty() {
            continue;
        }

        let Some((width, height, fps)) = parse_drm_mode_line(line) else {
            continue;
        };

        let fps_round = fps.round() as u32;
        if modes.iter().any(|m: &DisplayMode| {
            m.width == width && m.height == height && (m.fps.round() as u32) == fps_round
        }) {
            continue;
        }

        modes.push(DisplayMode {
            id: next_id,
            width,
            height,
            fps,
        });
        next_id += 1;
    }

    modes
}

fn parse_drm_mode_line(line: &str) -> Option<(u32, u32, f32)> {
    let (w_str, rest) = line.split_once('x')?;
    let width: u32 = w_str.parse().ok()?;

    let (h_str, fps_opt) = if let Some((h, r)) = rest.split_once('x') {
        (h, Some(r))
    } else if let Some((h, r)) = rest.split_once('@') {
        (h, Some(r))
    } else {
        (rest, None)
    };

    let h_digits: String = h_str.chars().take_while(|c| c.is_ascii_digit()).collect();
    let height: u32 = h_digits.parse().ok()?;
    if width < 320 || height < 320 {
        return None;
    }

    let fps = match fps_opt {
        Some(raw_fps) => {
            let digits: String = raw_fps
                .chars()
                .take_while(|c| c.is_ascii_digit() || *c == '.')
                .collect();
            digits
                .parse::<f32>()
                .ok()
                .filter(|v| (20.0..=360.0).contains(v))?
        }
        None => 60.0,
    };

    Some((width, height, fps))
}
