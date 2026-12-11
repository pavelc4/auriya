//! Stable AIDL HAL & Android 12+ system service CLI handlers:
//! GameManagerService, ThermalHAL, MemtrackHAL, and SurfaceFlingerAIDL display info.

use anyhow::{Result, bail};

use crate::cli::app::CliGameMode;
use crate::platform::binder::{
    BinderClient, GameMode, get_active_display_refresh_rate, get_game_mode, get_game_mode_info,
    get_user_preferred_display_mode, query_binder_display_modes, query_process_gpu_memory,
    query_surfaceflinger_display_modes, query_thermal_hal_temperatures, set_game_fps_cap,
    set_game_mode, set_game_resolution_scale,
};

/// Manage Android GameManagerService (`IGameManagerService`) mode and resolution scaling.
pub fn handle_game(
    action: &str,
    package: &str,
    value: Option<&str>,
    mode: CliGameMode,
) -> Result<()> {
    match action {
        "get" | "status" => {
            let current = get_game_mode(package, 0)?;
            println!("GameManager ({package}): {current:?}");
            if let Ok(Some(info)) = get_game_mode_info(package, 0) {
                let config = info.custom.unwrap_or_default();
                println!("  Custom FPS cap: {} (0 disables)", config.fps_override);
                println!("  Custom scale: {:.2}", config.scaling_factor);
                println!("  FPS override allowed: {}", info.fps_override_allowed);
            }
        }
        "set" | "mode" => {
            let raw = value.unwrap_or("performance");
            let parsed = parse_game_mode(raw)?;
            set_game_mode(package, parsed, 0)?;
            println!("GameManager setGameMode ({package}) -> {parsed:?}");
        }
        "scale" => {
            let raw =
                value.ok_or_else(|| anyhow::anyhow!("missing scale factor (provide 0.3..=1.0)"))?;
            let factor: f32 = raw.parse().map_err(|_| {
                anyhow::anyhow!("invalid scale factor '{raw}' (expected 0.3..=1.0)")
            })?;
            if !(0.3..=1.0).contains(&factor) {
                bail!("scale factor {factor} out of range (expected 0.3..=1.0)");
            }
            let target_mode: GameMode = mode.into();
            set_game_resolution_scale(package, target_mode, factor, 0)?;
            println!(
                "GameManager resolution scale ({package}, {target_mode:?}) -> {:.2}",
                factor
            );
        }
        "fps" => {
            let fps = value
                .and_then(|v| v.parse::<u32>().ok())
                .filter(|fps| *fps <= i32::MAX as u32)
                .ok_or_else(|| {
                    anyhow::anyhow!("provide FPS from 0 to {} (0 disables)", i32::MAX)
                })?;
            set_game_fps_cap(package, fps, 0)?;
            println!("GameManager custom FPS cap ({package}): {fps}");
        }
        other => bail!("unknown game action '{other}' (valid: get, set, fps, scale)"),
    }
    Ok(())
}

fn parse_game_mode(raw: &str) -> Result<GameMode> {
    match raw.trim().to_ascii_lowercase().as_str() {
        "standard" | "default" | "1" => Ok(GameMode::Standard),
        "performance" | "perf" | "2" => Ok(GameMode::Performance),
        "battery" | "powersave" | "3" => Ok(GameMode::Battery),
        "custom" | "4" => Ok(GameMode::Custom),
        other => {
            bail!("unknown game mode '{other}' (valid: standard, performance, battery, custom)")
        }
    }
}

/// Query VINTF Stable AIDL Thermal HAL (`android.hardware.thermal.IThermal/default`).
pub fn handle_thermal() -> Result<()> {
    println!("Thermal HAL (IThermal/default):");
    match query_thermal_hal_temperatures() {
        Some(state) => {
            let fmt_temp = |t: Option<f32>| match t {
                Some(v) => format!("{v:.1} C"),
                None => "N/A".to_string(),
            };
            println!("  CPU / SoC:  {}", fmt_temp(state.cpu_temp_c));
            println!("  GPU:        {}", fmt_temp(state.gpu_temp_c));
            println!("  Skin:       {}", fmt_temp(state.skin_temp_c));
            println!("  Throttling: {:?}", state.throttling);
            let info = state.throttling_info;
            for (label, active, severity, cooling, threshold) in [
                (
                    "CPU",
                    info.cpu_throttled,
                    info.cpu_severity,
                    info.cpu_cooling_state,
                    info.cpu_threshold_c,
                ),
                (
                    "GPU",
                    info.gpu_throttled,
                    info.gpu_severity,
                    info.gpu_cooling_state,
                    info.gpu_threshold_c,
                ),
            ] {
                let status = match active {
                    Some(true) => "active",
                    Some(false) => "inactive",
                    None => "unavailable",
                };
                println!(
                    "  {label} throttling: {status} (severity={severity:?}, cooling={cooling:?})"
                );
                if let Some(threshold) = threshold {
                    println!("  {label} static hot threshold: {threshold:.1} C");
                }
            }
        }
        None => {
            println!("  Unavailable (Thermal HAL service not found or returned no readings)");
        }
    }
    Ok(())
}

/// Query per-PID GPU/VRAM memory via Stable AIDL Memtrack HAL (`IMemtrack/default`).
pub fn handle_memtrack(pid: Option<i32>) -> Result<()> {
    let resolved_pid = match pid {
        Some(p) if p > 0 => p,
        Some(p) => bail!("invalid PID {p} (must be > 0)"),
        None => match BinderClient::new().get_foreground_task()? {
            Some(task) => match task.pid {
                Some(p) if p > 0 => {
                    println!("Target: {} (PID {})", task.package, p);
                    p
                }
                _ => bail!(
                    "foreground task '{}' has no resolved PID; pass an explicit PID",
                    task.package
                ),
            },
            None => bail!("no focused foreground task; pass an explicit PID"),
        },
    };

    println!("Memtrack HAL GPU Memory (PID {resolved_pid}):");
    match query_process_gpu_memory(resolved_pid) {
        Some(mem) => {
            let gl_mb = mem.gl_bytes as f64 / (1024.0 * 1024.0);
            let gfx_mb = mem.graphics_bytes as f64 / (1024.0 * 1024.0);
            println!("  GL:       {gl_mb:.2} MB ({} bytes)", mem.gl_bytes);
            println!("  Graphics: {gfx_mb:.2} MB ({} bytes)", mem.graphics_bytes);
            println!("  Total:    {:.2} MB", mem.total_mb());
        }
        None => {
            println!("  No GPU/VRAM allocation reported (or IMemtrack unavailable)");
        }
    }
    Ok(())
}

/// Inspect active display refresh rate, preferred mode, and physical modes via
/// SurfaceFlingerAIDL and DisplayManagerService.
pub fn handle_display() -> Result<()> {
    println!("Display Info (SurfaceFlingerAIDL / DisplayManager):");
    match get_active_display_refresh_rate() {
        hz if hz > 0.0 => println!("  Active Refresh Rate: {hz:.1} Hz"),
        _ => println!("  Active Refresh Rate: N/A"),
    }

    let preferred = get_user_preferred_display_mode().ok().flatten();
    match preferred {
        Some(hz) => println!("  Preferred Mode:      {hz:.0} Hz"),
        None => println!("  Preferred Mode:      dynamic"),
    }

    let modes = query_surfaceflinger_display_modes()
        .or_else(|| query_binder_display_modes(0).ok().flatten())
        .unwrap_or_default();

    if modes.is_empty() {
        println!("  Supported Modes:     none reported");
    } else {
        println!("  Supported Modes ({}):", modes.len());
        for m in &modes {
            println!("    [{}] {}x{} @ {:.2} Hz", m.id, m.width, m.height, m.fps);
        }
    }
    Ok(())
}
