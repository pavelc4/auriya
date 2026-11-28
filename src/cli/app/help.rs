use clap::builder::styling::{AnsiColor, Effects, Styles};

pub fn cli_styles() -> Styles {
    Styles::styled()
        .header(AnsiColor::Cyan.on_default() | Effects::BOLD)
        .usage(AnsiColor::Cyan.on_default() | Effects::BOLD)
        .literal(AnsiColor::Yellow.on_default() | Effects::BOLD)
        .placeholder(AnsiColor::Green.on_default())
}

pub const EXAMPLES: &str = "\
EXAMPLES:
  auriyactl status                      Check daemon status and active game session
  auriyactl doctor                      Run health check across daemon, Binder, HALs, and config
  auriyactl fg                          Inspect current foreground app, GameMode, and GPU VRAM
  auriyactl info                        Inspect hardware, SoC board, and eBPF support
  auriyactl monitor                     Live telemetry stream (matching info format)
  auriyactl monitor --oneline           Single-line compact telemetry
  auriyactl log -f                      Follow daemon logs in real-time
  auriyactl set-profile performance     Switch daemon power profile
  auriyactl set-governor walt           Switch active/default CPU governor
  auriyactl update-game <pkg> --fps 120 Update per-game profile settings
  auriyactl thermal preset extreme      Apply Xiaomi sconfig thermal preset
  auriyactl config validate             Validate settings.toml and gamelist.toml
  auriyactl binder probe                Probe Android Binder and Stable AIDL HALs
  auriyactl restart                     Gracefully restart daemon";
