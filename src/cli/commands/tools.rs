//! Standalone operational CLI commands: `doctor`, `fg`, `thermal`, and `config`.

use std::fs;
use std::path::Path;

use anyhow::{Result, bail};

use crate::cli::app::commands::{ConfigAction, ThermalAction};
use crate::cli::client::IpcClient;
use crate::common::{BOOT_ERROR_FILE, CRASH_LOG_FILE};
use crate::core::config::{
    GameList, Settings, blacklist_path, gamelist_path, sanitize_toml_content, settings_path,
    thermal_default_path,
};
use crate::platform::binder::{
    BinderClient, get_active_display_refresh_rate, get_game_mode, query_process_gpu_memory,
    query_thermal_hal_temperatures,
};
use crate::platform::info::ebpf::kala_support_detail;
use crate::platform::thermal::sconfig::{self, ThermalPreset};

/// Run one-shot health checks across daemon IPC, Binder, HALs, eBPF, config, and crash logs.
pub async fn handle_doctor(client: &IpcClient, hw_dump: bool) -> Result<()> {
    if hw_dump {
        println!("{}", crate::platform::info::collect_bringup_report());
        return Ok(());
    }
    println!("Auriya Doctor:");
    let mut ok_count = 0usize;
    let mut warn_count = 0usize;
    let mut fail_count = 0usize;

    let mut report = |status: &str, label: &str, detail: &str| {
        match status {
            "OK" => ok_count += 1,
            "WARN" => warn_count += 1,
            _ => fail_count += 1,
        }
        println!("  [{status:<4}] {label:<20} {detail}");
    };

    // 1. Daemon IPC
    match client.send("PING").await {
        Ok(resp) if resp.trim() == "PONG" => report("OK", "Daemon IPC", "running (PONG)"),
        Ok(resp) => report("WARN", "Daemon IPC", &format!("unexpected reply: {resp}")),
        Err(e) => report("FAIL", "Daemon IPC", &format!("unreachable ({e})")),
    }

    // 2. Native Binder
    let binder = BinderClient::new();
    match binder.is_operational() {
        true => report("OK", "Native Binder", "servicemanager operational"),
        false => report("FAIL", "Native Binder", "servicemanager unavailable"),
    }

    // 3. Stable AIDL HALs
    #[cfg(target_os = "android")]
    {
        if rsbinder::ProcessState::is_initialized() {
            let hals = [
                ("IPower", "android.hardware.power.IPower/default"),
                ("IThermal", "android.hardware.thermal.IThermal/default"),
                ("IMemtrack", "android.hardware.memtrack.IMemtrack/default"),
                ("SurfaceFlinger", "SurfaceFlingerAIDL"),
                ("GameManager", "game"),
            ];
            let mut missing = Vec::new();
            for (name, svc) in hals {
                if rsbinder::hub::check_service(svc).is_none() {
                    missing.push(name);
                }
            }
            if missing.is_empty() {
                report("OK", "Stable AIDL HALs", "5/5 available");
            } else {
                report(
                    "WARN",
                    "Stable AIDL HALs",
                    &format!("missing: {}", missing.join(", ")),
                );
            }
        } else {
            report("WARN", "Stable AIDL HALs", "ProcessState not initialized");
        }
    }
    #[cfg(not(target_os = "android"))]
    {
        report("OK", "Stable AIDL HALs", "host mock mode");
    }

    // 4. eBPF probe
    let support = kala_ebpf::check_support();
    let detail = kala_support_detail(&support);
    match support.is_supported() {
        true => report("OK", "eBPF Probe", &detail),
        false => report("WARN", "eBPF Probe", &format!("fallback active ({detail})")),
    }

    // 5. Config validation
    let settings_file = settings_path();
    match parse_settings_strict(&settings_file) {
        Ok(_) => report("OK", "settings.toml", &settings_file.display().to_string()),
        Err(e) => report("FAIL", "settings.toml", &format!("{e:#}")),
    }

    let gamelist_file = gamelist_path();
    match GameList::load(&gamelist_file) {
        Ok(list) => report(
            "OK",
            "gamelist.toml",
            &format!("{} games configured", list.game.len()),
        ),
        Err(e) => report("FAIL", "gamelist.toml", &format!("{e:#}")),
    }

    // 6. Crash / boot error logs
    match (
        Path::new(CRASH_LOG_FILE).exists(),
        Path::new(BOOT_ERROR_FILE).exists(),
    ) {
        (false, false) => report("OK", "Crash Logs", "clean"),
        (true, _) => report("WARN", "Crash Logs", &format!("found {CRASH_LOG_FILE}")),
        (false, true) => report("WARN", "Crash Logs", &format!("found {BOOT_ERROR_FILE}")),
    }

    println!("\nSummary: {ok_count} ok, {warn_count} warn, {fail_count} fail");
    if fail_count > 0 {
        bail!("doctor reported {fail_count} failed check(s)");
    }
    Ok(())
}

/// Inspect the currently focused foreground app (package, PID, whitelist, GameMode, Hz, VRAM).
pub fn handle_fg() -> Result<()> {
    let client = BinderClient::new();
    let Some(task) = client.get_foreground_task()? else {
        println!("Foreground App: None");
        return Ok(());
    };

    let win = match task.is_floating {
        true => "Floating/Freeform",
        false => "Fullscreen",
    };
    println!("Foreground App:");
    println!("  Package:      {}", task.package);
    match task.pid {
        Some(pid) => println!("  PID:          {pid}"),
        None => println!("  PID:          None"),
    }
    println!("  Window:       {win}");

    if let Ok(list) = GameList::load(gamelist_path()) {
        match list.find(&task.package) {
            Some(cfg) => println!(
                "  Whitelisted:  yes (mode={}, fps={:?}, rate={:?})",
                cfg.mode.as_deref().unwrap_or("default"),
                cfg.target_fps,
                cfg.refresh_rate
            ),
            None => println!("  Whitelisted:  no"),
        }
    }

    if let Ok(mode) = get_game_mode(&task.package, 0) {
        println!("  Game Mode:    {mode:?}");
    }

    match get_active_display_refresh_rate() {
        hz if hz > 0.0 => println!("  Refresh Rate: {hz:.1} Hz"),
        _ => println!("  Refresh Rate: N/A"),
    }

    if let Some(pid) = task.pid {
        match query_process_gpu_memory(pid) {
            Some(mem) => {
                let gl_mb = mem.gl_bytes as f64 / (1024.0 * 1024.0);
                let gfx_mb = mem.graphics_bytes as f64 / (1024.0 * 1024.0);
                println!(
                    "  GPU Memory:   {:.2} MB (GL: {gl_mb:.2} MB, Graphics: {gfx_mb:.2} MB)",
                    mem.total_mb()
                );
            }
            None => println!("  GPU Memory:   N/A"),
        }
    }

    Ok(())
}

/// Inspect Thermal HAL + Xiaomi `sconfig` status, apply a preset, or restore the ROM default.
pub fn handle_thermal(action: ThermalAction) -> Result<()> {
    match action {
        ThermalAction::Status => {
            println!("Thermal Status:");
            match query_thermal_hal_temperatures() {
                Some(state) => {
                    let fmt = |t: Option<f32>| match t {
                        Some(v) => format!("{v:.1} C"),
                        None => "N/A".to_owned(),
                    };
                    println!("  HAL CPU/SoC:  {}", fmt(state.cpu_temp_c));
                    println!("  HAL GPU:      {}", fmt(state.gpu_temp_c));
                    println!("  HAL Skin:     {}", fmt(state.skin_temp_c));
                    println!("  Throttling:   {:?}", state.throttling);
                }
                None => println!("  Thermal HAL:  Unavailable"),
            }
            let sconfig_state = match sconfig::sconfig_exists() {
                true => fs::read_to_string("/sys/class/thermal/thermal_message/sconfig")
                    .ok()
                    .map(|s| format!("present (current={})", s.trim()))
                    .unwrap_or_else(|| "present".to_owned()),
                false => "not present".to_owned(),
            };
            println!("  sconfig Node: {sconfig_state}");
            if let Ok(raw) = fs::read_to_string(thermal_default_path()) {
                println!("  ROM Default:  sconfig={}", raw.trim());
            }
        }
        ThermalAction::Preset { name } => {
            let preset: ThermalPreset = name.parse().map_err(|e: String| {
                anyhow::anyhow!("{e} (valid: class0, extreme, dynamic, incalls, thermal20)")
            })?;
            sconfig::set_preset(preset)?;
            println!(
                "Applied thermal preset: {preset} (sconfig={})",
                preset.index()
            );
        }
        ThermalAction::Restore => {
            let stock = sconfig::load_or_capture_rom_default(&thermal_default_path())
                .ok_or_else(|| anyhow::anyhow!("no stock thermal default found to restore"))?;
            sconfig::set_value(stock)?;
            println!("Restored stock thermal default: sconfig={stock}");
        }
    }
    Ok(())
}

/// Inspect or validate Auriya configuration files.
pub fn handle_config(action: ConfigAction) -> Result<()> {
    handle_config_with_paths(
        action,
        &settings_path(),
        &gamelist_path(),
        &blacklist_path(),
        &thermal_default_path(),
    )
}

pub fn handle_config_with_paths(
    action: ConfigAction,
    settings_file: &Path,
    gamelist_file: &Path,
    blacklist_file: &Path,
    thermal_file: &Path,
) -> Result<()> {
    match action {
        ConfigAction::Path => {
            println!("Auriya Configuration Paths:");
            for (label, path) in [
                ("settings.toml", settings_file),
                ("gamelist.toml", gamelist_file),
                ("blacklist.toml", blacklist_file),
                ("thermal_default", thermal_file),
            ] {
                let state = match path.exists() {
                    true => "exists",
                    false => "missing",
                };
                println!("  {label:<16} {} ({state})", path.display());
            }
        }
        ConfigAction::Validate => {
            let settings = parse_settings_strict(settings_file)?;
            let gamelist = GameList::load(gamelist_file)?;
            println!(
                "Config valid: settings (default_mode={}, log_level={}), gamelist ({} games)",
                settings.daemon.default_mode,
                settings.daemon.log_level,
                gamelist.game.len()
            );
        }
        ConfigAction::Show => {
            let settings = Settings::load(settings_file)?;
            let gamelist = GameList::load(gamelist_file)?;
            println!("Settings ({}):", settings_file.display());
            println!("  default_mode:      {}", settings.daemon.default_mode);
            println!("  log_level:         {}", settings.daemon.log_level);
            println!("  check_interval_ms: {}", settings.daemon.check_interval_ms);
            println!("  default_governor:  {}", settings.cpu.default_governor);
            println!("  fas.enabled:       {}", settings.fas.enabled);
            println!("  thermal.enabled:   {}", settings.thermal.enabled);
            println!("  dnd.default:       {}", settings.dnd.default_enable);
            println!(
                "\nGamelist ({} entries, {}):",
                gamelist.game.len(),
                gamelist_file.display()
            );
            for g in &gamelist.game {
                println!(
                    "  {} (mode={}, fps={:?}, rate={:?}, dnd={})",
                    g.package,
                    g.mode.as_deref().unwrap_or("default"),
                    g.target_fps,
                    g.refresh_rate,
                    g.enable_dnd
                );
            }
        }
    }
    Ok(())
}

fn parse_settings_strict(path: &Path) -> Result<Settings> {
    if !path.exists() {
        return Ok(Settings::default());
    }
    let raw = fs::read_to_string(path)?;
    let sanitized = sanitize_toml_content(path, &raw);
    toml::from_str(&sanitized)
        .map_err(|e| anyhow::anyhow!("invalid TOML in {}: {e}", path.display()))
}
