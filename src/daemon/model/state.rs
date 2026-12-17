#[derive(Debug, Default, Clone)]
pub struct CurrentState {
    pub pkg: Option<String>,
    pub pid: Option<i32>,
    pub screen_awake: bool,
    pub battery_saver: bool,
    pub profile: crate::core::profile::ProfileMode,
    /// Whether the Android companion service (AuriyaSysMon) is
    /// believed to be alive. Set to `false` when the status file
    /// has not been updated for too long.
    pub companion_alive: bool,
    /// Telemetry fields updated each tick.
    pub cpu_telemetry: Option<crate::core::telemetry::cpu::CpuSnapshot>,
    pub gpu_telemetry: Option<crate::core::telemetry::gpu::GpuSnapshot>,
    pub thermal_telemetry: Option<crate::core::telemetry::thermal::ThermalSnapshot>,
    /// Measured FPS from eBPF (FAS) or sysfs fallback.
    pub fps: Option<f64>,
    pub fps_source: Option<crate::core::fps::FpsSource>,
    /// True only when a **whitelisted** game with a live PID is the active
    /// session (mirrors `Daemon::is_in_game_session`), as opposed to any
    /// foreground app. This is the authoritative "is a game running" signal
    /// the stats API exposes as `session.active`.
    pub game_session: bool,
}

#[derive(Debug, Default, Clone)]
pub struct LastState {
    pub pkg: Option<String>,
    pub pid: Option<i32>,
    pub screen_awake: Option<bool>,
    pub battery_saver: Option<bool>,
    pub last_log_ms: Option<u128>,
    pub profile_mode: Option<crate::core::profile::ProfileMode>,
    pub governor: Option<String>,
    /// Per-app thermal preset currently applied to `sconfig`; `None` when
    /// the game session uses the stock value.
    pub thermal_applied: Option<crate::platform::thermal::sconfig::ThermalPreset>,
    /// Persisted stock thermal value captured at first daemon start.
    pub thermal_default: Option<i32>,
}
