use anyhow::Result;
use std::borrow::Cow;
use std::collections::BTreeMap;
use std::fs;
use std::path::Path;
use std::sync::Mutex;
use tracing::{debug, info, warn};

use crate::core::scaling::walt::{
    ClusterSpec, WaltCalculatedTuning, WaltCalculator, WaltCard, WaltProfileMode, join_u32_space,
};

const WALT_SYSFS_DIR: &str = "/proc/sys/walt";

#[derive(Debug, Clone, Default)]
struct WaltStockBackup {
    upmigrate: Option<String>,
    downmigrate: Option<String>,
    group_upmigrate: Option<String>,
    group_downmigrate: Option<String>,
    window_stats_policy: Option<String>,
    ravg_window: Option<String>,
    coloc_busy_hysteresis: Option<String>,
}

#[derive(Debug)]
struct WaltState {
    enabled: bool,
    auto_tune: bool,
    active: bool,
    current_mode: WaltProfileMode,
    current_tuning: Option<WaltCalculatedTuning>,
    stock_backup: Option<WaltStockBackup>,
    clusters: Vec<ClusterSpec>,
}

impl WaltState {
    fn new() -> Self {
        let clusters = detect_cluster_specs();
        Self {
            enabled: true,
            auto_tune: true,
            active: false,
            current_mode: WaltProfileMode::Balance,
            current_tuning: None,
            stock_backup: None,
            clusters,
        }
    }
}

static WALT_STATE: Mutex<Option<WaltState>> = Mutex::new(None);

fn with_walt<F, R>(f: F) -> R
where
    F: FnOnce(&mut WaltState) -> R,
{
    let mut guard = WALT_STATE
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    let state = guard.get_or_insert_with(WaltState::new);
    f(state)
}

/// Checks whether Qualcomm WALT scheduler sysfs nodes are available.
pub fn is_walt_supported() -> bool {
    Path::new(WALT_SYSFS_DIR).is_dir()
}

/// Detect cluster layout and capacities from sysfs.
pub fn detect_cluster_specs() -> Vec<ClusterSpec> {
    let mut capacity_to_cpus: BTreeMap<u32, Vec<usize>> = BTreeMap::new();

    for cpu_id in 0..32 {
        let cap_path = format!("/sys/devices/system/cpu/cpu{cpu_id}/cpu_capacity");
        let parsed_cap = fs::read_to_string(&cap_path)
            .ok()
            .and_then(|s| s.trim().parse::<u32>().ok());
        match parsed_cap {
            Some(cap_val) => {
                capacity_to_cpus.entry(cap_val).or_default().push(cpu_id);
            }
            None => continue,
        }
    }

    match capacity_to_cpus.is_empty() {
        true => vec![
            ClusterSpec::new(0, vec![0, 1, 2, 3], 271),
            ClusterSpec::new(1, vec![4, 5, 6], 827),
            ClusterSpec::new(2, vec![7], 1024),
        ],
        false => capacity_to_cpus
            .into_iter()
            .enumerate()
            .map(|(cluster_id, (capacity, cpu_ids))| {
                ClusterSpec::new(cluster_id, cpu_ids, capacity)
            })
            .collect(),
    }
}

fn read_walt_opt(dir: &Path, name: &str) -> Option<String> {
    fs::read_to_string(dir.join(name))
        .ok()
        .map(|s| s.trim().to_owned())
}

fn parse_walt_u32_list(dir: &Path, name: &str) -> Vec<u32> {
    fs::read_to_string(dir.join(name))
        .map(|s| {
            s.split_whitespace()
                .filter_map(|x| x.parse().ok())
                .collect()
        })
        .unwrap_or_default()
}

fn write_walt_int(filename: &str, val: u64) {
    use core::fmt::Write as _;
    let mut buf = crate::core::logger::StackWriter::<32>::new();
    let _ = write!(buf, "{val}");
    if let Ok(s) = core::str::from_utf8(buf.as_bytes())
        && let Err(e) = write_walt_file(filename, s)
    {
        warn!("Failed to write {filename}: {e}");
    }
}

fn backup_stock_if_needed(state: &mut WaltState) {
    if state.stock_backup.is_some() || !is_walt_supported() {
        return;
    }

    let dir = Path::new(WALT_SYSFS_DIR);
    let backup = WaltStockBackup {
        upmigrate: read_walt_opt(dir, "sched_upmigrate"),
        downmigrate: read_walt_opt(dir, "sched_downmigrate"),
        group_upmigrate: read_walt_opt(dir, "sched_group_upmigrate"),
        group_downmigrate: read_walt_opt(dir, "sched_group_downmigrate"),
        window_stats_policy: read_walt_opt(dir, "sched_window_stats_policy"),
        ravg_window: read_walt_opt(dir, "sched_ravg_window"),
        coloc_busy_hysteresis: read_walt_opt(dir, "sched_coloc_busy_hysteresis_enable_cpus"),
    };

    debug!("Captured WALT stock settings: {:?}", backup);
    state.stock_backup = Some(backup);
}

fn write_walt_file(filename: &str, value: &str) -> Result<()> {
    let path = Path::new(WALT_SYSFS_DIR).join(filename);
    if path.exists() {
        fs::write(&path, value)?;
        debug!("WALT wrote {} -> {}", filename, value);
    }
    Ok(())
}

fn write_walt_logged(filename: &str, value: &str) {
    if let Err(e) = write_walt_file(filename, value) {
        warn!("Failed to write {filename}: {e}");
    }
}

fn write_migration_pair(up_file: &str, up_val: &str, down_file: &str, down_val: &str) {
    // Qualcomm WALT enforces upmigrate >= downmigrate at all times.
    // Lower downmigrate first; if that fails (raising thresholds), raise upmigrate first.
    if write_walt_file(down_file, down_val).is_ok() {
        write_walt_logged(up_file, up_val);
        return;
    }
    write_walt_logged(up_file, up_val);
    write_walt_logged(down_file, down_val);
}

fn format_u32_buf(buf: &mut crate::core::logger::StackWriter<24>, val: u32) -> &str {
    use core::fmt::Write as _;
    buf.clear();
    let _ = write!(buf, "{val}");
    core::str::from_utf8(buf.as_bytes()).unwrap_or("0")
}

fn apply_mode_internal(state: &mut WaltState, mode: WaltProfileMode) -> Result<()> {
    if !state.enabled {
        debug!("WALT tuning disabled by user configuration");
        return Ok(());
    }
    backup_stock_if_needed(state);

    let tuning = match (state.auto_tune, state.current_tuning.as_ref()) {
        (false, Some(t)) => t.clone(),
        _ => WaltCalculator::calculate_tuning(&state.clusters, mode),
    };

    let up_str = tuning.upmigrate_str();
    let down_str = tuning.downmigrate_str();
    write_migration_pair("sched_upmigrate", &up_str, "sched_downmigrate", &down_str);

    let mut gu_buf = crate::core::logger::StackWriter::<24>::new();
    let mut gd_buf = crate::core::logger::StackWriter::<24>::new();
    write_migration_pair(
        "sched_group_upmigrate",
        format_u32_buf(&mut gu_buf, tuning.group_upmigrate),
        "sched_group_downmigrate",
        format_u32_buf(&mut gd_buf, tuning.group_downmigrate),
    );

    write_walt_int(
        "sched_window_stats_policy",
        tuning.window_stats_policy as u64,
    );
    write_walt_int("sched_ravg_window", tuning.ravg_window);
    write_walt_int(
        "sched_coloc_busy_hysteresis_enable_cpus",
        tuning.coloc_busy_hysteresis_enable_cpus as u64,
    );

    info!(
        "Applied WALT tuning (mode={}, upmigrate={}, downmigrate={}, window_policy={})",
        mode.as_str(),
        up_str,
        down_str,
        tuning.window_stats_policy
    );

    state.current_mode = mode;
    state.current_tuning = Some(tuning);
    state.active = true;

    Ok(())
}

fn restore_stock_internal(state: &mut WaltState) -> Result<()> {
    let Some(backup) = state.stock_backup.as_ref() else {
        debug!("No WALT stock backup available to restore");
        return Ok(());
    };

    if let (Some(u), Some(d)) = (&backup.upmigrate, &backup.downmigrate) {
        write_migration_pair("sched_upmigrate", u, "sched_downmigrate", d);
    }
    if let (Some(gu), Some(gd)) = (&backup.group_upmigrate, &backup.group_downmigrate) {
        write_migration_pair("sched_group_upmigrate", gu, "sched_group_downmigrate", gd);
    }
    for (file, val_opt) in [
        ("sched_window_stats_policy", &backup.window_stats_policy),
        ("sched_ravg_window", &backup.ravg_window),
        (
            "sched_coloc_busy_hysteresis_enable_cpus",
            &backup.coloc_busy_hysteresis,
        ),
    ] {
        if let Some(val) = val_opt {
            let _ = write_walt_file(file, val);
        }
    }

    debug!("Restored WALT stock settings");
    state.active = false;
    state.current_mode = WaltProfileMode::Balance;
    Ok(())
}

/// Apply calculated WALT tunables for the requested profile mode.
pub fn apply_mode(mode: WaltProfileMode) -> Result<()> {
    if !is_walt_supported() {
        return Ok(());
    }
    with_walt(|state| apply_mode_internal(state, mode))
}

/// Restore original stock WALT tunables.
pub fn restore_stock() -> Result<()> {
    if !is_walt_supported() {
        return Ok(());
    }
    with_walt(restore_stock_internal)
}

/// Convenience hook for gaming performance profile.
pub fn apply_performance() -> Result<()> {
    apply_mode(WaltProfileMode::Performance)
}

/// Convenience hook for normal/balanced mode.
pub fn apply_normal() -> Result<()> {
    apply_mode(WaltProfileMode::Balance)
}

/// Sync WALT enabled and auto-tune state from loaded settings.
pub fn sync_from_settings(enabled: bool, auto_tune: bool) {
    with_walt(|state| {
        state.enabled = enabled;
        state.auto_tune = auto_tune;
        match (is_walt_supported(), state.enabled, state.active) {
            (false, _, _) | (true, true, false) => {}
            (true, false, _) => {
                let _ = restore_stock_internal(state);
            }
            (true, true, true) => {
                let _ = apply_mode_internal(state, state.current_mode);
            }
        }
    });
}

/// Return current runtime `(enabled, auto_tune)` flags.
pub fn state_flags() -> (bool, bool) {
    with_walt(|state| (state.enabled, state.auto_tune))
}

/// Enable or disable WALT tuning at runtime.
pub fn set_enabled(enabled: bool) -> String {
    with_walt(|state| {
        state.enabled = enabled;
        match (enabled, is_walt_supported()) {
            (false, true) => {
                let _ = restore_stock_internal(state);
                "OK WALT DISABLED (STOCK RESTORED)".to_string()
            }
            (false, false) => "OK WALT DISABLED".to_string(),
            (true, true) => {
                let _ = apply_mode_internal(state, state.current_mode);
                "OK WALT ENABLED".to_string()
            }
            (true, false) => "OK WALT ENABLED (UNSUPPORTED)".to_string(),
        }
    })
}

/// Set auto-tuning mode.
pub fn set_auto_tune(auto_tune: bool) -> String {
    with_walt(|state| {
        state.auto_tune = auto_tune;
        match (auto_tune, is_walt_supported()) {
            (true, true) => {
                let _ = apply_mode_internal(state, state.current_mode);
                "OK WALT AUTO_TUNE ENABLED".to_string()
            }
            (true, false) => "OK WALT AUTO_TUNE ENABLED (UNSUPPORTED)".to_string(),
            (false, _) => "OK WALT AUTO_TUNE DISABLED".to_string(),
        }
    })
}

struct SysfsWaltSnapshot {
    upmigrate: Vec<u32>,
    downmigrate: Vec<u32>,
    group_upmigrate: Option<u32>,
    group_downmigrate: Option<u32>,
    window_policy: Option<u32>,
    ravg_window_ms: Option<u32>,
}

/// Get telemetry snapshot card for WALT.
pub fn get_status_card() -> WaltCard {
    if !is_walt_supported() {
        return WaltCard {
            mode: Cow::Borrowed("unsupported"),
            ..WaltCard::default()
        };
    }

    with_walt(|state| {
        let snap = match state.current_tuning.as_ref() {
            Some(t) => SysfsWaltSnapshot {
                upmigrate: t.upmigrate.clone(),
                downmigrate: t.downmigrate.clone(),
                group_upmigrate: Some(t.group_upmigrate),
                group_downmigrate: Some(t.group_downmigrate),
                window_policy: Some(t.window_stats_policy),
                ravg_window_ms: Some((t.ravg_window / 1_000_000) as u32),
            },
            None => read_sysfs_walt_snapshot(),
        };

        WaltCard {
            supported: true,
            active: state.active,
            auto_tune: state.auto_tune,
            mode: Cow::Borrowed(state.current_mode.as_str()),
            upmigrate: snap.upmigrate,
            downmigrate: snap.downmigrate,
            group_upmigrate: snap.group_upmigrate,
            group_downmigrate: snap.group_downmigrate,
            window_policy: snap.window_policy,
            ravg_window_ms: snap.ravg_window_ms,
        }
    })
}

fn read_sysfs_walt_snapshot() -> SysfsWaltSnapshot {
    let dir = Path::new(WALT_SYSFS_DIR);
    let upmigrate = parse_walt_u32_list(dir, "sched_upmigrate");
    let downmigrate = parse_walt_u32_list(dir, "sched_downmigrate");
    let group_upmigrate = read_walt_opt(dir, "sched_group_upmigrate").and_then(|s| s.parse().ok());
    let group_downmigrate =
        read_walt_opt(dir, "sched_group_downmigrate").and_then(|s| s.parse().ok());
    let window_policy =
        read_walt_opt(dir, "sched_window_stats_policy").and_then(|s| s.parse().ok());
    let ravg_window_ms = read_walt_opt(dir, "sched_ravg_window")
        .and_then(|s| s.parse::<u64>().ok())
        .map(|ns| (ns / 1_000_000) as u32);
    SysfsWaltSnapshot {
        upmigrate,
        downmigrate,
        group_upmigrate,
        group_downmigrate,
        window_policy,
        ravg_window_ms,
    }
}

/// Format human-readable status for CLI.
pub fn get_status_summary() -> String {
    let card = get_status_card();
    if !card.supported {
        return "WALT: Unsupported (not a Qualcomm WALT kernel)".to_string();
    }

    let up = join_u32_space(&card.upmigrate);
    let down = join_u32_space(&card.downmigrate);
    format!(
        "WALT Status:\n  Supported: {}\n  Active: {}\n  Auto-tune: {}\n  Mode: {}\n  Upmigrate: [{}]\n  Downmigrate: [{}]\n  Group Upmigrate: {:?}\n  Group Downmigrate: {:?}\n  Window Policy: {:?}\n  RAVG Window: {:?} ms",
        card.supported,
        card.active,
        card.auto_tune,
        card.mode,
        up,
        down,
        card.group_upmigrate,
        card.group_downmigrate,
        card.window_policy,
        card.ravg_window_ms
    )
}
