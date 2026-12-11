use super::types::{CliDndMode, CliGameMode, LogLevel, ProfileMode};
use clap::{Subcommand, ValueEnum};

#[derive(ValueEnum, Debug, Clone, Copy, PartialEq, Eq)]
pub enum WaltAction {
    Status,
    On,
    Off,
    Auto,
}

#[derive(Subcommand, Debug, Clone, PartialEq, Eq)]
pub enum ThermalAction {
    #[command(about = "Show Thermal HAL temperatures, throttling severity, and sconfig state")]
    Status,
    #[command(
        about = "Apply a Xiaomi sconfig thermal preset (class0, extreme, dynamic, incalls, thermal20)"
    )]
    Preset {
        #[arg(help = "Preset name or raw sconfig index")]
        name: String,
    },
    #[command(about = "Restore persisted ROM stock thermal default")]
    Restore,
}

#[derive(ValueEnum, Debug, Clone, Copy, PartialEq, Eq)]
pub enum ConfigAction {
    Show,
    Validate,
    Path,
}

#[derive(Subcommand, Debug, Clone, PartialEq, Eq)]
pub enum BinderCommands {
    #[command(about = "Probe servicemanager and core Android Binder services")]
    Probe,

    #[command(about = "Inspect active refresh rate and physical modes via SurfaceFlingerAIDL")]
    Display,

    #[command(about = "Query VINTF Stable AIDL Thermal HAL temperatures and throttling severity")]
    Thermal,

    #[command(about = "Query per-PID GPU/VRAM memory via Stable AIDL Memtrack HAL")]
    Memtrack {
        #[arg(help = "Target PID (defaults to current foreground app PID)")]
        pid: Option<i32>,
    },

    #[command(about = "Query or set Android GameManager mode, FPS cap, and resolution scaling")]
    Game {
        #[arg(help = "Sub-action: get, set, fps, or scale")]
        action: String,
        #[arg(help = "Android application package name")]
        package: String,
        #[arg(help = "Game mode, scale (0.3..=1.0), or FPS cap (0 disables)")]
        value: Option<String>,
        #[arg(
            long,
            value_enum,
            default_value = "performance",
            help = "Game mode slot used when updating resolution scale"
        )]
        mode: CliGameMode,
    },

    #[command(about = "Set Do Not Disturb mode via Binder actuator")]
    Dnd {
        #[arg(value_enum, help = "DnD mode (all or priority)")]
        mode: CliDndMode,
    },

    #[command(about = "Set display refresh rate override (0 to restore)")]
    Rate {
        #[arg(help = "Target refresh rate in Hz (e.g. 60, 90, 120, or 0 to restore)")]
        hz: u32,
    },

    #[command(about = "Toggle or query Wi-Fi Low-Latency lock (WIFI_MODE_FULL_LOW_LATENCY)")]
    Wifi {
        #[arg(help = "Action: on, off, or status (default: status)")]
        action: Option<String>,
    },

    #[command(about = "Toggle or query High Touch Polling Rate (sampling boost)")]
    Touch {
        #[arg(help = "Action: on, off, or status (default: status)")]
        action: Option<String>,
    },

    #[command(about = "Toggle or query status bar lock (lock notification panel & alerts)")]
    Statusbar {
        #[arg(help = "Action: lock, unlock, or status (default: status)")]
        action: Option<String>,
    },

    #[command(
        about = "Vendor Hardware PowerHAL modes (expensive-rendering, sustained, interaction)"
    )]
    Power {
        #[arg(help = "Sub-action: mode, boost, or status")]
        action: String,
        #[arg(help = "Mode or boost name (expensive, sustained, fixed, idle, interaction)")]
        name: Option<String>,
        #[arg(help = "Value: on, off, or duration in ms")]
        value: Option<String>,
    },

    #[command(about = "Trigger or silence hardware vibrator/haptics")]
    Vibrator {
        #[arg(help = "Action: off, pulse, or status (default: status)")]
        action: Option<String>,
        #[arg(help = "Duration in ms for pulse (default: 50)")]
        duration_ms: Option<u32>,
    },

    #[command(
        about = "Manage display orientation lock and window animation scale via WindowManager"
    )]
    Window {
        #[arg(help = "Sub-action: rotation, anim, or status")]
        action: String,
        #[arg(help = "Parameter: freeze, thaw, or scale (e.g. 0.0, 1.0)")]
        param: Option<String>,
    },

    #[command(about = "Toggle or query Android OS Battery Saver mode via PowerManager")]
    PowerSave {
        #[arg(help = "Action: on, off, or status (default: status)")]
        action: Option<String>,
    },

    #[command(about = "Display native Toast notification on active screen via NotificationManager")]
    Toast {
        #[arg(help = "Message text to display")]
        message: String,
        #[arg(long, help = "Display for longer duration (Toast.LENGTH_LONG)")]
        long: bool,
    },

    #[command(about = "Dispatch explicit or broadcast Intent via ActivityManager")]
    Broadcast {
        #[arg(help = "Intent action string")]
        action: String,
        #[arg(short, long, help = "Key-value extra in format key=value")]
        extra: Vec<String>,
    },
}

#[derive(Subcommand)]
pub enum Commands {
    #[command(subcommand_help_heading = "Daemon Lifecycle")]
    #[command(about = "Display daemon status, active game, and power profile")]
    Status,

    #[command(subcommand_help_heading = "Daemon Lifecycle")]
    #[command(about = "Enable Auriya daemon optimizations")]
    Enable,

    #[command(subcommand_help_heading = "Daemon Lifecycle")]
    #[command(about = "Disable Auriya daemon optimizations")]
    Disable,

    #[command(subcommand_help_heading = "Daemon Lifecycle")]
    #[command(about = "Reload settings and gamelist from disk")]
    Reload,

    #[command(subcommand_help_heading = "Daemon Lifecycle")]
    #[command(about = "Gracefully restart daemon")]
    Restart,

    #[command(subcommand_help_heading = "Daemon Lifecycle")]
    #[command(about = "Ping daemon to check IPC socket responsiveness")]
    Ping,

    #[command(subcommand_help_heading = "Daemon Lifecycle")]
    #[command(about = "Get PID of the running Auriya daemon process")]
    GetPid,

    // === TUNING & PROFILES ===
    #[command(subcommand_help_heading = "Tuning & Profiles")]
    #[command(about = "Set global performance profile")]
    SetProfile {
        #[arg(value_enum, help = "Profile mode")]
        mode: ProfileMode,
    },

    #[command(subcommand_help_heading = "Tuning & Profiles")]
    #[command(about = "Set default/active CPU frequency governor")]
    SetGovernor {
        #[arg(help = "Governor name (e.g. schedutil, walt, performance)")]
        governor: String,
    },

    #[command(subcommand_help_heading = "Tuning & Profiles")]
    #[command(about = "Set target FPS dynamically")]
    SetFps {
        #[arg(help = "Target frames per second")]
        fps: u32,
    },

    #[command(subcommand_help_heading = "Tuning & Profiles")]
    #[command(about = "Get current measured FPS and target rate")]
    GetFps,

    #[command(subcommand_help_heading = "Tuning & Profiles")]
    #[command(about = "Add game package to gamelist configuration")]
    AddGame {
        #[arg(help = "Android application package name")]
        package: String,
    },

    #[command(subcommand_help_heading = "Tuning & Profiles")]
    #[command(about = "Update per-game profile tuning fields in gamelist")]
    UpdateGame {
        #[arg(help = "Android application package name")]
        package: String,
        #[arg(long, value_enum, help = "Target profile mode")]
        mode: Option<ProfileMode>,
        #[arg(long, help = "Single target FPS (e.g. 60, 90, 120)")]
        fps: Option<u32>,
        #[arg(long, help = "Native Android FPS cap (0 disables; requires Android 14+)", value_parser = clap::value_parser!(u32).range(0..=i32::MAX as i64))]
        fps_cap: Option<u32>,
        #[arg(long, help = "Comma-separated adaptive FPS targets (e.g. 60,90,120)")]
        fps_array: Option<String>,
        #[arg(long, help = "Display refresh rate override in Hz")]
        refresh_rate: Option<u32>,
        #[arg(long, help = "CPU governor override")]
        governor: Option<String>,
        #[arg(long, help = "Enable or disable Do Not Disturb (true/false)")]
        dnd: Option<bool>,
    },

    #[command(subcommand_help_heading = "Tuning & Profiles")]
    #[command(about = "Remove game package from gamelist configuration")]
    RemoveGame {
        #[arg(help = "Android application package name")]
        package: String,
    },

    #[command(subcommand_help_heading = "Tuning & Profiles")]
    #[command(about = "List configured games in gamelist")]
    ListGames,

    #[command(subcommand_help_heading = "Tuning & Profiles")]
    #[command(about = "Manage Qualcomm WALT (Window Assisted Load Tracking) scheduler")]
    Walt {
        #[arg(
            value_enum,
            default_value = "status",
            help = "Action: status, on, off, auto"
        )]
        action: WaltAction,
    },

    #[command(subcommand_help_heading = "Tuning & Profiles")]
    #[command(about = "Inspect Thermal HAL or apply/restore Xiaomi sconfig thermal preset")]
    Thermal {
        #[command(subcommand)]
        action: Option<ThermalAction>,
    },

    #[command(subcommand_help_heading = "Diagnostics & Telemetry")]
    #[command(about = "Run one-shot health check across daemon, Binder, HALs, eBPF, and config")]
    Doctor {
        #[arg(
            long,
            help = "Print detailed hardware, sysfs, WALT, and kernel bring-up dump"
        )]
        hw_dump: bool,
    },

    #[command(subcommand_help_heading = "Diagnostics & Telemetry")]
    #[command(
        about = "Inspect currently focused foreground app, whitelist, GameMode, and GPU VRAM"
    )]
    Fg,

    #[command(subcommand_help_heading = "Diagnostics & Telemetry")]
    #[command(about = "Inspect or validate settings.toml and gamelist.toml")]
    Config {
        #[arg(
            value_enum,
            default_value = "show",
            help = "Action: show, validate, path"
        )]
        action: ConfigAction,
    },

    #[command(subcommand_help_heading = "Diagnostics & Telemetry")]
    #[command(about = "Inspect device hardware, SoC board, and kernel eBPF capabilities")]
    Info,

    #[command(subcommand_help_heading = "Diagnostics & Telemetry")]
    #[command(about = "Query daemon telemetry snapshot (plain text summary or JSON envelope)")]
    Stats {
        #[arg(long, help = "Output raw JSON API envelope")]
        json: bool,
        #[arg(long, help = "Stream telemetry snapshots continuously")]
        stream: bool,
        #[arg(
            long,
            default_value = "1000",
            help = "Stream refresh interval in milliseconds"
        )]
        interval_ms: u64,
    },

    #[command(subcommand_help_heading = "Diagnostics & Telemetry")]
    #[command(about = "Stream live telemetry (FPS, CPU, GPU, temp, battery, app) in real-time")]
    Monitor {
        #[arg(
            short = '1',
            long,
            help = "Output compact 1-line stream instead of in-place dashboard"
        )]
        oneline: bool,
        #[arg(
            short,
            long,
            default_value = "1000",
            help = "Telemetry refresh interval in milliseconds"
        )]
        interval_ms: u64,
    },

    #[command(subcommand_help_heading = "Diagnostics & Telemetry")]
    #[command(about = "View or follow daemon logs")]
    Log {
        #[arg(
            short = 'f',
            long,
            help = "Follow log stream in real-time (like tail -f)"
        )]
        follow: bool,
        #[arg(
            short = 'n',
            long,
            default_value = "30",
            help = "Number of recent lines to display"
        )]
        lines: usize,
        #[arg(long, help = "Clear / truncate daemon log file")]
        clear: bool,
        #[arg(long, help = "Display panic crash tombstone if available")]
        crash: bool,
        #[arg(long, help = "Display Auriya DropBox forensic snapshots")]
        dropbox: bool,
    },

    #[command(subcommand_help_heading = "Diagnostics & Telemetry")]
    #[command(about = "List supported display refresh rates")]
    GetRates,

    #[command(subcommand_help_heading = "Diagnostics & Telemetry")]
    #[command(about = "List installed packages on the system")]
    ListPackages,

    #[command(subcommand_help_heading = "Developer & Debug")]
    #[command(about = "Set daemon log filtering level")]
    SetLog {
        #[arg(value_enum, help = "Tracing log level")]
        level: LogLevel,
    },

    #[command(subcommand_help_heading = "Developer & Debug")]
    #[command(about = "Inject mock foreground package for testing")]
    Inject {
        #[arg(help = "Package name to inject")]
        package: String,
    },

    #[command(subcommand_help_heading = "Developer & Debug")]
    #[command(about = "Clear mock foreground injection override")]
    ClearInject,

    #[command(subcommand_help_heading = "Developer & Debug")]
    #[command(about = "Native Android Binder IPC diagnostics and actuators")]
    Binder {
        #[command(subcommand)]
        command: BinderCommands,
    },
}
