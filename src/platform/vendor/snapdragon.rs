use anyhow::Result;
use std::{fs, path::Path};
use tracing::{debug, warn};

use crate::platform::cpu::governor::snapdragon_paths;

mod perf {
    pub const GPU_MAX_PWRLEVEL: &str = "0";
    pub const GPU_IDLE_TIMER: &str = "200";
    pub const MEMLAT_SAMPLE_MS: &str = "4";
}

/// Apply safe Snapdragon KGSL performance settings under `kgsl` without forcing
/// clocks/buses always-on or pinning `min_pwrlevel` to 0.
pub fn apply_gpu_performance_in(kgsl: &Path) {
    if fs::write(kgsl.join("max_pwrlevel"), perf::GPU_MAX_PWRLEVEL).is_err() {
        warn!("Failed to set GPU max_pwrlevel");
    }

    // Raise floor to a mid power level so GPU stays responsive while keeping
    // headroom for thermal and BCL dynamic down-scaling.
    if let Some(num_pwr) = fs::read_to_string(kgsl.join("num_pwrlevels"))
        .ok()
        .and_then(|n| n.trim().parse::<u32>().ok())
        .filter(|&n| n >= 2)
    {
        let mid_floor = (num_pwr / 2).min(num_pwr - 1);
        if fs::write(kgsl.join("min_pwrlevel"), mid_floor.to_string()).is_err() {
            warn!("Failed to set GPU min_pwrlevel");
        }
    }

    let _ = fs::write(kgsl.join("idle_timer"), perf::GPU_IDLE_TIMER);

    debug!("Applied safe Snapdragon GPU performance tweaks");
}

fn apply_gpu_performance() {
    let Some(kgsl) = &snapdragon_paths().kgsl else {
        debug!("kgsl path not found, skipping GPU tweaks");
        return;
    };

    apply_gpu_performance_in(kgsl);
}

fn apply_gpu_normal() {
    let paths = snapdragon_paths();
    let Some(kgsl) = &paths.kgsl else {
        return;
    };

    // In KGSL: max_pwrlevel <= current_pwrlevel <= min_pwrlevel.
    // When restoring normal mode: write min_pwrlevel FIRST, so that
    // max_pwrlevel (0) <= min_pwrlevel (e.g. 8) is valid.
    // Setting min_pwrlevel to num_pwrlevels - 1 unlocks the full dynamic range down to
    // the lowest OPP (e.g. 20 MHz on KonaBess or stock lowest).
    let fallback_pwr;
    let min_pwr = match fs::read_to_string(kgsl.join("num_pwrlevels"))
        .ok()
        .and_then(|n| n.trim().parse::<u32>().ok())
        .filter(|&n| n > 0)
    {
        Some(n) => {
            fallback_pwr = (n - 1).to_string();
            fallback_pwr.as_str()
        }
        None => paths
            .orig_min_pwrlevel
            .as_deref()
            .filter(|&s| s != "0")
            .unwrap_or("8"),
    };
    let _ = fs::write(kgsl.join("min_pwrlevel"), min_pwr);

    let max_pwr = paths.orig_max_pwrlevel.as_deref().unwrap_or("0");
    let _ = fs::write(kgsl.join("max_pwrlevel"), max_pwr);

    let idle_timer = paths
        .orig_idle_timer
        .as_deref()
        .filter(|&s| s != perf::GPU_IDLE_TIMER && s != "10000")
        .unwrap_or("80");
    let _ = fs::write(kgsl.join("idle_timer"), idle_timer);

    let _ = fs::write(kgsl.join("bus_split"), "1");
    let _ = fs::write(kgsl.join("force_clk_on"), "0");
    let _ = fs::write(kgsl.join("force_bus_on"), "0");
    debug!(
        "Restored GPU original settings (min_pwrlevel={}, max_pwrlevel={}, idle_timer={})",
        min_pwr, max_pwr, idle_timer
    );
}

fn apply_memlat_performance() {
    let Some(memlat) = &snapdragon_paths().memlat_settings else {
        return;
    };

    let _ = fs::write(memlat.join("sample_ms"), perf::MEMLAT_SAMPLE_MS);
    debug!("Applied memlat performance tweaks");
}

fn apply_memlat_normal() {
    let paths = snapdragon_paths();
    let Some(memlat) = &paths.memlat_settings else {
        return;
    };

    if let Some(ref val) = paths.orig_memlat_sample_ms {
        let _ = fs::write(memlat.join("sample_ms"), val);
    }

    debug!("Restored memlat original settings");
}

pub fn apply_performance() -> Result<()> {
    apply_gpu_performance();
    apply_memlat_performance();
    if let Err(e) = super::walt::apply_performance() {
        warn!("Failed to apply WALT performance tuning: {}", e);
    }

    debug!("Applied Snapdragon performance tweaks");
    Ok(())
}

pub fn apply_normal() -> Result<()> {
    apply_gpu_normal();
    apply_memlat_normal();
    if let Err(e) = super::walt::apply_normal() {
        warn!("Failed to apply WALT normal tuning: {}", e);
    }

    debug!("Restored Snapdragon normal tweaks");
    Ok(())
}
