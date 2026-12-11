use std::fs;

use auriya::cli::commands::tools::handle_config_with_paths;
use auriya::cli::output::monitor::{format_monitor_dashboard, format_monitor_oneline};
use auriya::cli::{Cli, Commands, ConfigAction, ProfileMode, ThermalAction};
use auriya::core::stats::{
    BatteryCard, BinderCard, CoreDto, CpuCard, DaemonCard, FpsStats, GpuCard, SessionCard,
    StatsSnapshot, SystemCard, ThermalCard,
};
use clap::Parser;
use std::borrow::Cow;

#[test]
fn parses_all_new_cli_commands() {
    let parsed = Cli::try_parse_from(["auriyactl", "set-governor", "walt"]).unwrap();
    assert!(matches!(
        parsed.command,
        Commands::SetGovernor { governor } if governor == "walt"
    ));

    let parsed = Cli::try_parse_from([
        "auriyactl",
        "update-game",
        "com.mobile.legends",
        "--mode",
        "fast",
        "--fps",
        "120",
        "--refresh-rate",
        "120",
        "--governor",
        "walt",
        "--dnd",
        "true",
    ])
    .unwrap();
    assert!(matches!(
        parsed.command,
        Commands::UpdateGame {
            package,
            mode: Some(ProfileMode::Fast),
            fps: Some(120),
            fps_cap: None,
            fps_array: None,
            refresh_rate: Some(120),
            governor: Some(gov),
            dnd: Some(true),
        } if package == "com.mobile.legends" && gov == "walt"
    ));

    let parsed = Cli::try_parse_from(["auriyactl", "doctor"]).unwrap();
    assert!(matches!(
        parsed.command,
        Commands::Doctor { hw_dump: false }
    ));

    let parsed = Cli::try_parse_from(["auriyactl", "doctor", "--hw-dump"]).unwrap();
    assert!(matches!(parsed.command, Commands::Doctor { hw_dump: true }));

    let parsed = Cli::try_parse_from(["auriyactl", "log", "--dropbox"]).unwrap();
    assert!(matches!(
        parsed.command,
        Commands::Log { dropbox: true, .. }
    ));

    let parsed = Cli::try_parse_from(["auriyactl", "fg"]).unwrap();
    assert!(matches!(parsed.command, Commands::Fg));

    let parsed = Cli::try_parse_from(["auriyactl", "thermal"]).unwrap();
    assert!(matches!(parsed.command, Commands::Thermal { action: None }));

    let parsed = Cli::try_parse_from(["auriyactl", "thermal", "preset", "extreme"]).unwrap();
    assert!(matches!(
        parsed.command,
        Commands::Thermal {
            action: Some(ThermalAction::Preset { name })
        } if name == "extreme"
    ));

    let parsed = Cli::try_parse_from(["auriyactl", "thermal", "restore"]).unwrap();
    assert!(matches!(
        parsed.command,
        Commands::Thermal {
            action: Some(ThermalAction::Restore)
        }
    ));

    let parsed = Cli::try_parse_from(["auriyactl", "config", "validate"]).unwrap();
    assert!(matches!(
        parsed.command,
        Commands::Config {
            action: ConfigAction::Validate
        }
    ));
}

#[test]
fn config_validate_accepts_valid_and_rejects_broken_toml() {
    let dir = tempfile::tempdir().unwrap();
    let settings = dir.path().join("settings.toml");
    let gamelist = dir.path().join("gamelist.toml");
    let blacklist = dir.path().join("blacklist.toml");
    let thermal = dir.path().join("thermal_default");

    fs::write(&settings, "[daemon]\nlog_level = \"info\"\n").unwrap();
    fs::write(
        &gamelist,
        "[[game]]\npackage = \"com.example.game\"\ncpu_governor = \"walt\"\nenable_dnd = true\nmode = \"fast\"\n",
    )
    .unwrap();

    assert!(
        handle_config_with_paths(
            ConfigAction::Path,
            &settings,
            &gamelist,
            &blacklist,
            &thermal
        )
        .is_ok()
    );
    assert!(
        handle_config_with_paths(
            ConfigAction::Validate,
            &settings,
            &gamelist,
            &blacklist,
            &thermal
        )
        .is_ok()
    );
    assert!(
        handle_config_with_paths(
            ConfigAction::Show,
            &settings,
            &gamelist,
            &blacklist,
            &thermal
        )
        .is_ok()
    );

    fs::write(&settings, "[daemon\nbroken = !!!").unwrap();
    assert!(
        handle_config_with_paths(
            ConfigAction::Validate,
            &settings,
            &gamelist,
            &blacklist,
            &thermal
        )
        .is_err()
    );
}

#[test]
fn monitor_dashboard_and_oneline_include_extended_telemetry() {
    let snap = StatsSnapshot {
        fps: Some(FpsStats {
            avg: 60.0,
            low_1pct: 55.2,
            low_01pct: 48.1,
            peak: 120.0,
            std_dev_ms: 1.42,
            jank: 2,
            frames: 120,
        }),
        thermal: ThermalCard {
            cpu_c: Some(41.0),
            gpu_c: Some(39.0),
            battery_c: Some(32.0),
            sconfig_supported: true,
            throttling: None,
        },
        battery: BatteryCard {
            pct: Some(69),
            current_ma: Some(800),
            voltage_v: Some(4.0),
            status: Some("Discharging".to_owned()),
            health: Some("Good".to_owned()),
        },
        cpu: Some(CpuCard {
            load_pct: 49.0,
            cores: vec![
                CoreDto {
                    id: 0,
                    khz: 1_804_000,
                    gov: Cow::Borrowed("walt"),
                    cluster: Cow::Borrowed("Little"),
                    online: true,
                    load_pct: 30.0,
                },
                CoreDto {
                    id: 4,
                    khz: 2_496_000,
                    gov: Cow::Borrowed("walt"),
                    cluster: Cow::Borrowed("Big"),
                    online: true,
                    load_pct: 60.0,
                },
                CoreDto {
                    id: 7,
                    khz: 2_918_000,
                    gov: Cow::Borrowed("walt"),
                    cluster: Cow::Borrowed("Prime"),
                    online: true,
                    load_pct: 75.0,
                },
            ],
            available_governors: Vec::new(),
        }),
        gpu: Some(GpuCard {
            mhz: Some(580),
            load_pct: Some(35),
            vendor: Some(Cow::Borrowed("Adreno")),
            mem_mb: Some(213.6),
        }),
        session: SessionCard {
            pkg: Some("com.mobile.legends".to_owned()),
            profile: Cow::Borrowed("performance"),
            active: true,
            is_game: true,
        },
        daemon: DaemonCard {
            pid: 28318,
            rss_mb: 6.5,
            uptime_secs: 754,
            ..Default::default()
        },
        binder: BinderCard {
            operational: true,
            screen_interactive: true,
            is_floating: false,
            wifi_low_latency: true,
            statusbar_locked: true,
            dnd_mode: 2,
            refresh_rate_hz: Some(120.0),
        },
        system: Some(SystemCard {
            uptime_secs: 3600,
            ram_total_mb: 12288,
            ram_avail_mb: 5120,
        }),
        walt: None,
    };

    let dash = format_monitor_dashboard(&snap);
    assert!(dash.contains("16.67ms"));
    assert!(dash.contains("jank: 2"));
    assert!(dash.contains("120 Hz (Fullscreen)"));
    assert!(dash.contains("L: 1804 MHz, B: 2496 MHz, P: 2918 MHz | gov: walt"));
    assert!(dash.contains("35% (580 MHz, VRAM: 213.6 MB)"));
    assert!(dash.contains("CPU: 41°C, GPU: 39°C, Bat: 32°C"));
    assert!(dash.contains("69% (800 mA, 4.00V, 3.20W, Discharging)"));
    assert!(dash.contains("7.0 / 12.0 GB (5.0 GB avail)"));
    assert!(dash.contains("com.mobile.legends [Game] (performance)"));
    assert!(dash.contains("DnD: Priority, WiFi-LL: ON, StatusBar: Locked"));
    assert!(dash.contains("PID 28318 | RSS 6.5 MB | Uptime 12m 34s"));

    let line = format_monitor_oneline(&snap);
    assert!(line.contains("60.0 FPS @ 120Hz"));
    assert!(line.contains("VRAM: 213.6 MB"));
    assert!(line.contains("GPU: 39°C"));
}
