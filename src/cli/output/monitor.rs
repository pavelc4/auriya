use std::fmt::Write;

use crate::core::stats::{CoreDto, StatsSnapshot};

pub fn print_monitor_frame(snap: &StatsSnapshot, oneline: bool) {
    match oneline {
        true => println!("{}", format_monitor_oneline(snap)),
        false => {
            // Redraw in-place dashboard matching info style
            print!("\x1B[2J\x1B[H{}", format_monitor_dashboard(snap));
        }
    }
}

pub fn format_monitor_oneline(snap: &StatsSnapshot) -> String {
    let fps_str = match (&snap.fps, snap.session.active) {
        (Some(f), _) => format!("{:.1} FPS", f.avg),
        (None, true) => "0.0 FPS".to_owned(),
        (None, false) => "--".to_owned(),
    };
    let cpu_str = match snap.cpu.as_ref() {
        Some(c) => format!("{:.0}%", c.load_pct),
        None => "--".to_owned(),
    };

    let mut line = format!("FPS: {fps_str}");
    if let Some(hz) = snap.binder.refresh_rate_hz.filter(|&h| h > 0.0) {
        let _ = write!(line, " @ {hz:.0}Hz");
    }
    let _ = write!(line, " | CPU: {cpu_str}");
    if let Some(gpu) = format_gpu_line(snap) {
        let _ = write!(line, " | GPU: {gpu}");
    }
    let _ = write!(
        line,
        " | Temp: {} | Bat: {} | App: {}",
        format_temp_line(snap),
        format_battery_compact(snap),
        format_app_line(snap),
    );
    line
}

pub fn format_monitor_dashboard(snap: &StatsSnapshot) -> String {
    let mut out = String::with_capacity(512);
    out.push_str("Auriya Live Telemetry (Ctrl+C to quit):\n");

    let fps_str = match (&snap.fps, snap.session.active) {
        (Some(f), _) => {
            let ft_ms = match f.avg > 0.0 {
                true => 1000.0 / f.avg,
                false => 0.0,
            };
            format!(
                "{:.1} FPS | {ft_ms:.2}ms (1% low: {:.1}, 0.1% low: {:.1}, peak: {:.0}, σ: {:.2}ms, jank: {})",
                f.avg, f.low_1pct, f.low_01pct, f.peak, f.std_dev_ms, f.jank
            )
        }
        (None, true) => "0.0 FPS".to_owned(),
        (None, false) => "-- (Idle)".to_owned(),
    };
    let _ = writeln!(out, "  FPS:            {fps_str}");

    let display_str = format_display_line(snap);
    let _ = writeln!(out, "  Display:        {display_str}");

    let _ = writeln!(out, "  CPU:            {}", format_cpu_line(snap));

    if let Some(gpu) = format_gpu_line(snap) {
        let _ = writeln!(out, "  GPU:            {gpu}");
    }

    let _ = writeln!(out, "  Temperature:    {}", format_temp_line(snap));
    let _ = writeln!(out, "  Battery:        {}", format_battery_full(snap));

    if let Some(mem) = format_memory_line(snap) {
        let _ = writeln!(out, "  Memory:         {mem}");
    }

    let _ = writeln!(out, "  Active App:     {}", format_app_line(snap));

    if let Some(locks) = format_locks_line(snap) {
        let _ = writeln!(out, "  Actuators:      {locks}");
    }

    if snap.daemon.pid > 0 {
        let _ = writeln!(
            out,
            "  Daemon:         PID {} | RSS {:.1} MB | Uptime {}",
            snap.daemon.pid,
            snap.daemon.rss_mb,
            format_uptime(snap.daemon.uptime_secs),
        );
    }

    out
}

fn format_display_line(snap: &StatsSnapshot) -> String {
    let win = match snap.binder.is_floating {
        true => "Floating",
        false => "Fullscreen",
    };
    let screen = match snap.binder.screen_interactive {
        true => win,
        false => "Screen Off",
    };
    match snap.binder.refresh_rate_hz.filter(|&h| h > 0.0) {
        Some(hz) => format!("{hz:.0} Hz ({screen})"),
        None => screen.to_owned(),
    }
}

fn format_cpu_line(snap: &StatsSnapshot) -> String {
    let Some(cpu) = snap.cpu.as_ref() else {
        return "--".to_owned();
    };
    let mut out = format!("{:.0}%", cpu.load_pct);
    if cpu.cores.is_empty() {
        return out;
    }

    let mut little_khz = 0u64;
    let mut big_khz = 0u64;
    let mut prime_khz = 0u64;
    let mut gov: Option<&str> = None;

    for core in &cpu.cores {
        if !core.online {
            continue;
        }
        if gov.is_none() && !core.gov.is_empty() {
            gov = Some(core.gov.as_ref());
        }
        update_cluster_peak(core, &mut little_khz, &mut big_khz, &mut prime_khz);
    }

    let mut parts: Vec<String> = Vec::with_capacity(4);
    if little_khz > 0 {
        parts.push(format!("L: {} MHz", little_khz / 1000));
    }
    if big_khz > 0 {
        parts.push(format!("B: {} MHz", big_khz / 1000));
    }
    if prime_khz > 0 {
        parts.push(format!("P: {} MHz", prime_khz / 1000));
    }

    match (parts.is_empty(), gov) {
        (false, Some(g)) => {
            let _ = write!(out, " ({} | gov: {g})", parts.join(", "));
        }
        (false, None) => {
            let _ = write!(out, " ({})", parts.join(", "));
        }
        (true, Some(g)) => {
            let _ = write!(out, " (gov: {g})");
        }
        (true, None) => {}
    }

    out
}

#[inline]
fn update_cluster_peak(core: &CoreDto, little: &mut u64, big: &mut u64, prime: &mut u64) {
    match core.cluster.as_ref() {
        "Little" => *little = (*little).max(core.khz),
        "Big" => *big = (*big).max(core.khz),
        "Prime" => *prime = (*prime).max(core.khz),
        _ => {}
    }
}

fn format_gpu_line(snap: &StatsSnapshot) -> Option<String> {
    let g = snap.gpu.as_ref()?;
    let load = g.load_pct.unwrap_or(0);
    let mhz = g.mhz.unwrap_or(0);
    let mem = g.mem_mb.filter(|&m| m > 0.0);

    if load == 0 && mhz == 0 && mem.is_none() {
        return None;
    }

    let mut out = format!("{load}%");
    let mut details: Vec<String> = Vec::with_capacity(2);
    if mhz > 0 {
        details.push(format!("{mhz} MHz"));
    }
    if let Some(mb) = mem {
        details.push(format!("VRAM: {mb:.1} MB"));
    }
    if !details.is_empty() {
        let _ = write!(out, " ({})", details.join(", "));
    }
    Some(out)
}

fn format_temp_line(snap: &StatsSnapshot) -> String {
    let mut parts: Vec<String> = Vec::with_capacity(3);
    if let Some(c) = snap.thermal.cpu_c {
        parts.push(format!("CPU: {c:.0}°C"));
    }
    if let Some(g) = snap.thermal.gpu_c {
        parts.push(format!("GPU: {g:.0}°C"));
    }
    if let Some(b) = snap.thermal.battery_c {
        parts.push(format!("Bat: {b:.0}°C"));
    }
    if let Some(throttling) = snap.thermal.throttling {
        for (label, active) in [
            ("CPU", throttling.cpu_throttled),
            ("GPU", throttling.gpu_throttled),
        ] {
            if active == Some(true) {
                parts.push(format!("{label} throttled"));
            }
        }
    }
    if parts.is_empty() {
        "--".to_owned()
    } else {
        parts.join(", ")
    }
}

fn format_battery_compact(snap: &StatsSnapshot) -> String {
    match (snap.battery.pct, snap.battery.current_ma) {
        (Some(p), Some(ma)) => format!("{p}% ({ma} mA)"),
        (Some(p), None) => format!("{p}%"),
        (None, Some(ma)) => format!("{ma} mA"),
        (None, None) => "--".to_owned(),
    }
}

fn format_battery_full(snap: &StatsSnapshot) -> String {
    let mut out = match snap.battery.pct {
        Some(p) => format!("{p}%"),
        None => String::new(),
    };
    let mut details: Vec<String> = Vec::with_capacity(4);
    if let Some(ma) = snap.battery.current_ma {
        details.push(format!("{ma} mA"));
    }
    if let Some(v) = snap.battery.voltage_v.filter(|&v| v > 0.0) {
        details.push(format!("{v:.2}V"));
        if let Some(ma) = snap.battery.current_ma {
            let watts = (ma.abs() as f32 * v) / 1000.0;
            details.push(format!("{watts:.2}W"));
        }
    }
    if let Some(ref st) = snap.battery.status
        && !st.is_empty()
    {
        details.push(st.to_owned());
    }

    match (out.is_empty(), details.is_empty()) {
        (true, true) => "--".to_owned(),
        (true, false) => details.join(", "),
        (false, true) => out,
        (false, false) => {
            let _ = write!(out, " ({})", details.join(", "));
            out
        }
    }
}

fn format_memory_line(snap: &StatsSnapshot) -> Option<String> {
    let sys = snap.system.as_ref()?;
    if sys.ram_total_mb == 0 {
        return None;
    }
    let used_mb = sys.ram_total_mb.saturating_sub(sys.ram_avail_mb);
    Some(format!(
        "{:.1} / {:.1} GB ({:.1} GB avail)",
        used_mb as f64 / 1024.0,
        sys.ram_total_mb as f64 / 1024.0,
        sys.ram_avail_mb as f64 / 1024.0,
    ))
}

fn format_app_line(snap: &StatsSnapshot) -> String {
    match snap.session.pkg.as_deref() {
        Some(pkg) => {
            let tag = match snap.session.is_game {
                true => "Game",
                false => "App",
            };
            format!("{pkg} [{tag}] ({})", snap.session.profile)
        }
        None => "(Idle)".to_owned(),
    }
}

fn format_locks_line(snap: &StatsSnapshot) -> Option<String> {
    let mut flags: Vec<&'static str> = Vec::with_capacity(4);
    match snap.binder.dnd_mode {
        2 => flags.push("DnD: Priority"),
        3 => flags.push("DnD: None"),
        4 => flags.push("DnD: Alarms"),
        _ => {}
    }
    if snap.binder.wifi_low_latency {
        flags.push("WiFi-LL: ON");
    }
    if snap.binder.statusbar_locked {
        flags.push("StatusBar: Locked");
    }
    if let Some(ref walt) = snap.walt
        && walt.supported
        && walt.active
    {
        flags.push("WALT: ON");
    }
    if flags.is_empty() {
        None
    } else {
        Some(flags.join(", "))
    }
}

fn format_uptime(secs: u64) -> String {
    let h = secs / 3600;
    let m = (secs % 3600) / 60;
    let s = secs % 60;
    match (h, m) {
        (0, 0) => format!("{s}s"),
        (0, _) => format!("{m}m {s}s"),
        _ => format!("{h}h {m}m {s}s"),
    }
}
