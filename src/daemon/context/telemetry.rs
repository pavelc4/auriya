use super::DaemonContext;
use crate::core::stats::StatsSnapshot;
use crate::daemon::model::state::CurrentState;
use std::sync::atomic::Ordering;

impl DaemonContext {
    /// Format foreground PID response.
    pub fn get_pid(&self) -> String {
        match self.current_state.read() {
            Ok(ref st) => match (&st.pkg, st.pid) {
                (Some(p), Some(id)) => format!("PKG={p} PID={id}\n"),
                (Some(p), None) => format!("PKG={p} PID=None\n"),
                _ => "PKG=None PID=None\n".into(),
            },
            Err(_) => "PKG=None PID=None\n".into(),
        }
    }

    /// Format daemon status report with telemetry.
    pub fn status(&self) -> String {
        let enabled = self.enabled.load(Ordering::Acquire);
        let n = match self.shared_config.read() {
            Ok(ref c) => c.game.len(),
            Err(_) => 0,
        };
        let ov = match self.override_foreground.read() {
            Ok(ref o) => o.as_deref().map(str::to_string),
            Err(_) => None,
        };
        let log_level = match self.current_log_level.read() {
            Ok(ref l) => format!("{l:?}"),
            Err(_) => "Unknown".to_string(),
        };

        let binder = if crate::platform::binder::BinderClient::is_healthy() {
            "OPERATIONAL"
        } else {
            "UNAVAILABLE"
        };

        let telemetry = match self.current_state.read() {
            Ok(ref st) => format_telemetry(st),
            Err(_) => String::new(),
        };

        format!(
            "ENABLED={enabled} BINDER={binder} PACKAGES={n} OVERRIDE={ov:?} LOG_LEVEL={log_level} VERSION={} PROTOCOL={}\n{telemetry}",
            env!("CARGO_PKG_VERSION"),
            crate::common::PROTOCOL_VERSION
        )
    }

    /// Build full stats snapshot serialized as JSON with a responsive FPS window
    /// and optional freshly sampled hardware telemetry (CPU, GPU, thermal) so
    /// every metric updates at the caller's chosen stream interval.
    pub async fn build_stats_json_live(
        &self,
        window_ms: u64,
        live_telemetry: Option<&crate::core::telemetry::TelemetrySnapshot>,
        sysfs_fps: Option<&mut crate::core::fps::SysfsFpsReader>,
    ) -> String {
        let is_monitored = self
            .current_state
            .read()
            .ok()
            .map(|s| s.pkg.is_some())
            .unwrap_or(false);
        let ebpf_fps = match is_monitored {
            true => self
                .get_fps_stats_windowed(window_ms)
                .await
                .filter(|f| f.frames > 0),
            false => None,
        };
        let bat = crate::core::telemetry::battery::snapshot_cached().await;
        let uptime_secs = self.start_time.elapsed().as_secs();

        let display_hz = crate::platform::binder::get_active_display_refresh_rate();
        let snap = {
            let st_guard = self.current_state.read().ok();
            let st = st_guard.as_deref();
            let fps = match (ebpf_fps, is_monitored) {
                (Some(mut f), _) => {
                    if display_hz > 0.0 {
                        f.avg = f.avg.min(display_hz);
                        f.peak = f.peak.min(display_hz).max(f.avg);
                        f.low_1pct = f.low_1pct.min(f.avg);
                        f.low_01pct = f.low_01pct.min(f.low_1pct);
                    }
                    Some(f)
                }
                (None, _) => {
                    // Prefer a fresh hardware sysfs reading over cached daemon tick state
                    // so fast HUD intervals (e.g. 200ms) never stall on 1-2s idle ticks.
                    let sysfs_val = match sysfs_fps {
                        Some(reader) => reader.read_fresh().map(|r| r.fps),
                        None => crate::core::fps::SysfsFpsReader::new()
                            .read_fresh()
                            .map(|r| r.fps),
                    };
                    let fallback_val = sysfs_val.or_else(|| st.and_then(|s| s.fps));
                    match fallback_val {
                        Some(val) => {
                            let clamped = match display_hz {
                                hz if hz > 0.0 => val.min(hz),
                                _ => val,
                            };
                            Some(crate::core::stats::FpsStats {
                                avg: clamped,
                                low_1pct: clamped,
                                low_01pct: clamped,
                                peak: clamped,
                                std_dev_ms: 0.0,
                                jank: 0,
                                frames: 1,
                            })
                        }
                        None => None,
                    }
                }
            };

            let cpu_ref = live_telemetry
                .and_then(|t| t.cpu.as_ref())
                .or_else(|| st.and_then(|s| s.cpu_telemetry.as_ref()));
            let gpu_ref = live_telemetry
                .and_then(|t| t.gpu.as_ref())
                .or_else(|| st.and_then(|s| s.gpu_telemetry.as_ref()));
            let thermal_ref = live_telemetry
                .and_then(|t| t.thermal.as_ref())
                .or_else(|| st.and_then(|s| s.thermal_telemetry.as_ref()));

            tracing::debug!(
                target: "auriya::telemetry",
                "StatsSnapshot: pkg={:?} profile={:?} fps={:?} is_monitored={}",
                st.and_then(|s| s.pkg.as_deref()),
                st.map(|s| s.profile),
                fps.as_ref().map(|f| f.avg),
                is_monitored
            );

            let mut snap = StatsSnapshot::build(
                fps,
                cpu_ref,
                gpu_ref,
                thermal_ref,
                bat,
                st.and_then(|s| s.pkg.as_deref()),
                st.map(|s| s.profile).unwrap_or_default(),
                is_monitored,
                st.map(|s| s.game_session).unwrap_or(false),
                uptime_secs,
            );
            if let Some(ref mut g) = snap.gpu
                && g.mem_mb.is_none()
            {
                g.mem_mb = st.and_then(|s| s.gpu_telemetry.as_ref()?.mem_mb);
            }
            snap
        };

        let response = crate::core::stats::ApiResponse::ok(snap);
        serde_json::to_string(&response)
            .map(|mut json| {
                json.push('\n');
                json
            })
            .unwrap_or_else(|e| format!("ERR JSON {e:?}\n"))
    }

    /// Build full stats snapshot serialized as JSON with a responsive FPS window.
    pub async fn build_stats_json_with_window(&self, window_ms: u64) -> String {
        self.build_stats_json_live(window_ms, None, None).await
    }

    /// Build full stats snapshot serialized as JSON using the default 500 ms window.
    pub async fn build_stats_json(&self) -> String {
        self.build_stats_json_live(500, None, None).await
    }
}

pub fn format_telemetry(st: &CurrentState) -> String {
    let mut out = String::new();
    if let Some(fps) = st.fps {
        let display_hz = crate::platform::binder::get_active_display_refresh_rate();
        let clamped = match display_hz {
            hz if hz > 0.0 && (fps - hz).abs() <= 0.75 => hz,
            hz if hz > 0.0 => fps.min(hz),
            _ => fps,
        };
        let source = match st.fps_source {
            Some(crate::core::fps::FpsSource::Ebpf) => "ebpf",
            Some(crate::core::fps::FpsSource::SurfaceFlinger) => "surfaceflinger",
            Some(crate::core::fps::FpsSource::Sysfs) => "sysfs",
            None => "?",
        };
        out.push_str(&format!("FPS={clamped:.1} SOURCE={source}\n"));
    }
    if let Some(ref cpu) = st.cpu_telemetry {
        out.push_str(&format!(
            "CPU_CORES={} CPU_LOAD={:.0}\n",
            cpu.cores.len(),
            cpu.load_pct
        ));
        for core in &cpu.cores {
            out.push_str(&format!(
                "CORE_{id}={id} online={online} freq={freq} governor={gov} cluster={cluster:?}\n",
                id = core.core_id,
                online = core.online,
                freq = core.cur_freq_khz,
                gov = core.governor,
                cluster = core.cluster,
            ));
        }
    }
    if let Some(ref gpu) = st.gpu_telemetry {
        out.push_str(&format!(
            "GPU_FREQ={} GPU_LOAD={} GPU_VENDOR={:?}\n",
            gpu.cur_freq_mhz.unwrap_or(0),
            gpu.load_pct.unwrap_or(0),
            gpu.vendor,
        ));
    }
    if let Some(ref thermal) = st.thermal_telemetry {
        let bat_c = crate::core::telemetry::battery::temperature_c();
        out.push_str(&format!(
            "TEMP_CPU={} TEMP_GPU={} TEMP_BAT={}\n",
            thermal
                .cpu_temp_c
                .map(|v| format!("{v:.1}"))
                .unwrap_or_else(|| "N/A".into()),
            thermal
                .gpu_temp_c
                .map(|v| format!("{v:.1}"))
                .unwrap_or_else(|| "N/A".into()),
            bat_c
                .map(|v| format!("{v:.1}"))
                .unwrap_or_else(|| "N/A".into()),
        ));
    }
    out
}
