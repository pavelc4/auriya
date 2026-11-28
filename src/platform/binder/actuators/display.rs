//! Display refresh rate actuator and user preference state snapshot.

use anyhow::Result;
use std::sync::Mutex;

/// Cached display state to remember user preferences prior to game override.
#[derive(Debug, Default, Clone)]
struct DisplayStateSnapshot {
    last_applied_hz: Option<u32>,
    saved_min_hz: Option<f32>,
    saved_peak_hz: Option<f32>,
    snapshot_taken: bool,
}

static DISPLAY_STATE: Mutex<DisplayStateSnapshot> = Mutex::new(DisplayStateSnapshot {
    last_applied_hz: None,
    saved_min_hz: None,
    saved_peak_hz: None,
    snapshot_taken: false,
});

static DISPLAY_HZ_CACHE: Mutex<Option<(f64, std::time::Instant)>> = Mutex::new(None);

/// Query display supported modes directly from `IDisplayManager.getDisplayInfo(display_id)`.
/// Bypasses `dumpsys display` subshell execution completely.
pub fn query_binder_display_modes(
    display_id: i32,
) -> Result<Option<Vec<crate::platform::display::DisplayMode>>> {
    #[cfg(target_os = "android")]
    {
        if !crate::platform::binder::ensure_initialized() {
            return Ok(None);
        }
        let display_svc = match rsbinder::hub::check_service("display") {
            Some(s) => s,
            None => return Ok(None),
        };
        let proxy = match display_svc.as_proxy() {
            Some(p) => p,
            None => return Ok(None),
        };
        let mut data = proxy.prepare_transact(true)?;
        data.write(&display_id)?;
        // TRANSACTION_getDisplayInfo = 1
        let reply_opt = proxy.submit_transact(1, &data, 0)?;
        if let Some(mut rep) = reply_opt {
            let size = rep.data_size();
            let mut modes = Vec::new();
            let mut pos = 0;
            let mut mode_id = 1u32;
            while pos + 16 <= size {
                rep.set_data_position(pos);
                if let (Ok(w), Ok(h), Ok(fps), Ok(vsync)) = (
                    rep.read_i32(),
                    rep.read_i32(),
                    rep.read_f32(),
                    rep.read_f32(),
                ) && (360..=4320).contains(&w)
                    && (360..=8192).contains(&h)
                    && (23.9..=360.1).contains(&fps)
                    && (fps - vsync).abs() < 0.5
                {
                    let fps_round = fps.round() as u32;
                    if !modes
                        .iter()
                        .any(|m: &crate::platform::display::DisplayMode| {
                            m.width == w as u32
                                && m.height == h as u32
                                && (m.fps.round() as u32) == fps_round
                        })
                    {
                        modes.push(crate::platform::display::DisplayMode {
                            id: mode_id,
                            width: w as u32,
                            height: h as u32,
                            fps,
                        });
                        mode_id += 1;
                    }
                }
                pos += 4;
            }
            if !modes.is_empty() {
                return Ok(Some(modes));
            }
        }
        Ok(super::surfaceflinger::query_surfaceflinger_display_modes())
    }

    #[cfg(not(target_os = "android"))]
    {
        let _ = display_id;
        Ok(None)
    }
}

/// Event emitted by `IDisplayManagerCallback.onDisplayEvent(displayId, event)`.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct DisplayEvent {
    pub display_id: i32,
    /// 1 = ADDED, 2 = CHANGED (includes power/screen state & refresh rate), 3 = REMOVED
    pub event: i32,
    pub seq: u64,
}

/// Return the cached display refresh rate in Hz without issuing any Binder IPC.
pub fn cached_active_display_refresh_rate() -> Option<f32> {
    DISPLAY_HZ_CACHE
        .lock()
        .ok()
        .and_then(|guard| guard.map(|(hz, _)| hz as f32))
}

/// Invalidate cached active display refresh rate (called on display change callbacks).
pub fn invalidate_display_hz_cache() {
    if let Ok(mut guard) = DISPLAY_HZ_CACHE.lock() {
        *guard = None;
    }
}

/// Register a Native Binder `IDisplayManagerCallback` with `display` (`registerCallback`, tx 4).
/// Returns a Tokio `watch::Receiver<DisplayEvent>` that wakes immediately on screen/mode changes.
pub fn start_display_event_watcher() -> Option<tokio::sync::watch::Receiver<DisplayEvent>> {
    let (tx, rx) = tokio::sync::watch::channel(DisplayEvent::default());

    #[cfg(target_os = "android")]
    {
        if !crate::platform::binder::ensure_thread_pool_started() {
            return None;
        }
        let svc = rsbinder::hub::check_service("display")?;
        let proxy = svc.as_proxy()?;

        let stub = DisplayManagerCallbackStub {
            tx,
            seq: std::sync::atomic::AtomicU64::new(0),
        };
        let binder = rsbinder::Binder::new(stub);
        let sibinder = rsbinder::Interface::as_binder(&binder);

        // IDisplayManager.registerCallback(IDisplayManagerCallback) = tx 4
        let mut data = proxy.prepare_transact(true).ok()?;
        data.write(&sibinder).ok()?;
        let reply = proxy.submit_transact(4, &data, 0).ok()?;
        if let Some(mut rep) = reply {
            let ex = rep.read_i32().unwrap_or(-1);
            if ex != 0 {
                tracing::debug!(
                    target: "auriya::display",
                    "IDisplayManager.registerCallback rejected (ex={ex})"
                );
                return None;
            }
        }

        let _ = REGISTERED_DISPLAY_CALLBACK.set(sibinder);
        tracing::info!(
            target: "auriya::display",
            "Registered Native Binder IDisplayManagerCallback (event-driven)"
        );
        Some(rx)
    }

    #[cfg(not(target_os = "android"))]
    {
        let _ = (tx, rx);
        None
    }
}

#[cfg(target_os = "android")]
static REGISTERED_DISPLAY_CALLBACK: std::sync::OnceLock<rsbinder::SIBinder> =
    std::sync::OnceLock::new();

#[cfg(target_os = "android")]
struct DisplayManagerCallbackStub {
    tx: tokio::sync::watch::Sender<DisplayEvent>,
    seq: std::sync::atomic::AtomicU64,
}

#[cfg(target_os = "android")]
impl rsbinder::Remotable for DisplayManagerCallbackStub {
    fn descriptor() -> &'static str {
        "android.hardware.display.IDisplayManagerCallback"
    }

    fn on_transact(
        &self,
        code: rsbinder::TransactionCode,
        reader: &mut rsbinder::Parcel,
        _reply: &mut rsbinder::Parcel,
    ) -> rsbinder::Result<()> {
        // IDisplayManagerCallback.onDisplayEvent(int displayId, int event) = tx 1
        if code != 1 {
            return Err(rsbinder::StatusCode::UnknownTransaction);
        }
        let display_id = reader.read_i32()?;
        let event = reader.read_i32()?;
        if display_id == 0 {
            invalidate_display_hz_cache();
            let seq = self
                .seq
                .fetch_add(1, std::sync::atomic::Ordering::AcqRel)
                .wrapping_add(1);
            self.tx.send_replace(DisplayEvent {
                display_id,
                event,
                seq,
            });
        }
        Ok(())
    }

    fn on_dump(&self, _writer: &mut dyn std::io::Write, _args: &[String]) -> rsbinder::Result<()> {
        Ok(())
    }
}

/// Query user preferred display refresh rate directly via Native Binder (code 47).
/// Returns `None` if device is in default dynamic/auto refresh rate mode.
pub fn get_user_preferred_display_mode() -> Result<Option<f32>> {
    #[cfg(target_os = "android")]
    {
        if !crate::platform::binder::ensure_initialized() {
            return Ok(None);
        }
        let display_svc = match rsbinder::hub::check_service("display") {
            Some(s) => s,
            None => return Ok(None),
        };
        let proxy = match display_svc.as_proxy() {
            Some(p) => p,
            None => return Ok(None),
        };
        let mut data = proxy.prepare_transact(true)?;
        data.write(&0i32)?; // displayId = 0
        let reply_opt = proxy.submit_transact(47, &data, 0)?;
        if let Some(mut rep) = reply_opt {
            let ex = rep.read_i32()?;
            if ex != 0 {
                return Ok(None);
            }
            let is_null = rep.read_i32()?;
            if is_null == 0 {
                return Ok(None);
            }
            // Skip modeId, physicalWidth, physicalHeight, flags, width, height (6 * 4 = 24 bytes)
            rep.set_data_position(rep.data_position() + 24);
            let hz = rep.read_f32()?;
            return Ok(Some(hz));
        }
        Ok(None)
    }

    #[cfg(not(target_os = "android"))]
    {
        Ok(None)
    }
}

/// Query the current active display refresh rate in Hz from Native Binder.
/// Reads user preferred display mode (code 47).
/// If dynamic/auto (returns None), falls back to the max refresh rate from `IDisplayManager.getDisplayInfo(0)`.
pub fn get_active_display_refresh_rate() -> f64 {
    #[cfg(target_os = "android")]
    {
        if let Ok(guard) = DISPLAY_HZ_CACHE.lock() {
            match *guard {
                Some((hz, instant))
                    if instant.elapsed() < std::time::Duration::from_millis(500) =>
                {
                    return hz;
                }
                _ => {}
            }
        }

        let hz = match get_user_preferred_display_mode() {
            Ok(Some(h)) if h > 0.0 => h as f64,
            _ => match query_binder_display_modes(0) {
                Ok(Some(modes)) => {
                    match modes.iter().map(|m| m.fps).max_by(|a, b| a.total_cmp(b)) {
                        Some(max_hz) if max_hz > 0.0 => max_hz as f64,
                        _ => 60.0,
                    }
                }
                _ => 60.0,
            },
        };

        if let Ok(mut guard) = DISPLAY_HZ_CACHE.lock() {
            *guard = Some((hz, std::time::Instant::now()));
        }
        hz
    }
    #[cfg(not(target_os = "android"))]
    {
        120.0
    }
}

/// Query discrete supported refresh rates from Native Binder (e.g. [60, 120]).
pub fn query_binder_supported_rates() -> Vec<u32> {
    #[cfg(target_os = "android")]
    {
        if let Ok(Some(modes)) = query_binder_display_modes(0) {
            let mut rates: Vec<u32> = modes.into_iter().map(|m| m.fps.round() as u32).collect();
            rates.sort_unstable();
            rates.dedup();
            if !rates.is_empty() {
                return rates;
            }
        }
        vec![60, 120]
    }
    #[cfg(not(target_os = "android"))]
    {
        vec![60, 120]
    }
}

/// Set or clear display mode via Native Binder IPC (code 45).
/// Passing `hz <= 0.0` clears the mode (`null`), restoring Dynamic Refresh Rate.
#[cfg(target_os = "android")]
fn set_binder_display_mode(hz: f32) -> Result<()> {
    if !crate::platform::binder::ensure_initialized() {
        anyhow::bail!("Binder ProcessState not initialized");
    }
    let display_svc = match rsbinder::hub::check_service("display") {
        Some(s) => s,
        None => anyhow::bail!("display service not found"),
    };
    let proxy = match display_svc.as_proxy() {
        Some(p) => p,
        None => anyhow::bail!("display service is not a proxy"),
    };

    let mut data = proxy.prepare_transact(true)?;
    data.write(&0i32)?; // displayId = 0 (primary display)

    if hz <= 0.0 {
        // Clear mode: mode = null (0 indicates null Parcelable)
        data.write(&0i32)?;
    } else {
        // Set mode: 1 = non-null Display.Mode
        data.write(&1i32)?;
        data.write(&-1i32)?; // modeId = -1
        data.write(&-1i32)?; // physicalWidth = -1
        data.write(&-1i32)?; // physicalHeight = -1
        data.write(&0i32)?; // flags = 0
        data.write(&-1i32)?; // width = -1
        data.write(&-1i32)?; // height = -1
        data.write(&hz)?; // refreshRate = hz
        data.write(&hz)?; // vsyncRate = hz
        data.write(&0i32)?; // alternativeRefreshRates len = 0
        data.write(&0i32)?; // supportedHdrTypes len = 0
    }

    data.write(&false)?; // storeMode = false (do not persist to disk)

    // TRANSACTION_setUserPreferredDisplayMode = 45
    let reply = proxy.submit_transact(45, &data, 0)?;
    if let Some(mut rep) = reply {
        let ex = rep.read_i32()?;
        if ex != 0 {
            anyhow::bail!("setUserPreferredDisplayMode returned exception code {}", ex);
        }
    }
    Ok(())
}

/// Apply display refresh rate override (in Hz).
/// Passing `0` restores user's original display preferences.
pub fn apply_refresh_rate(rate_hz: u32) -> Result<()> {
    let mut state = DISPLAY_STATE
        .lock()
        .map_err(|_| anyhow::anyhow!("DisplayState lock poisoned"))?;

    if state.last_applied_hz == Some(rate_hz) {
        return Ok(());
    }

    #[cfg(target_os = "android")]
    {
        if let Ok(mut guard) = DISPLAY_HZ_CACHE.lock() {
            match rate_hz {
                0 => *guard = None,
                hz => *guard = Some((hz as f64, std::time::Instant::now())),
            }
        }

        // 1. Direct Native Binder RPC to DisplayManagerService (SurfaceFlinger)
        let _ = set_binder_display_mode(rate_hz as f32);

        // 2. Settings synchronization (for app/game engines inspecting ContentResolver)
        match rate_hz {
            0 => {
                // Restore snapshot
                match state.saved_peak_hz {
                    Some(peak) => {
                        sync_settings_param("put", "peak_refresh_rate", Some(&peak.to_string()));
                    }
                    None => sync_settings_param("delete", "peak_refresh_rate", None),
                }

                match state.saved_min_hz {
                    Some(min) => {
                        sync_settings_param("put", "min_refresh_rate", Some(&min.to_string()));
                    }
                    None => sync_settings_param("delete", "min_refresh_rate", None),
                }
                tracing::info!(target: "auriya::binder", "Restored display refresh rate to dynamic");
            }
            hz => {
                // Capture snapshot if not yet taken
                if !state.snapshot_taken {
                    state.saved_peak_hz = read_settings_float("peak_refresh_rate");
                    state.saved_min_hz = read_settings_float("min_refresh_rate");
                    state.snapshot_taken = true;
                }

                // Write both peak and min so framework ContentObservers trigger
                let hz_str = (hz as f32).to_string();
                sync_settings_param("put", "peak_refresh_rate", Some(&hz_str));
                sync_settings_param("put", "min_refresh_rate", Some(&hz_str));

                tracing::info!(target: "auriya::binder", "Set display refresh rate to {}Hz", hz);
            }
        }
    }

    #[cfg(not(target_os = "android"))]
    {
        tracing::debug!(target: "auriya::binder", "[Host Mock] Applied refresh rate {}Hz", rate_hz);
    }

    state.last_applied_hz = Some(rate_hz);
    Ok(())
}

#[cfg(target_os = "android")]
fn read_settings_float(key: &str) -> Option<f32> {
    let out = std::process::Command::new("cmd")
        .args(["settings", "get", "system", key])
        .output()
        .ok()?;
    if !out.status.success() {
        return None;
    }
    let text = String::from_utf8_lossy(&out.stdout).trim().to_string();
    text.parse::<f32>().ok()
}

#[cfg(target_os = "android")]
fn sync_settings_param(action: &str, key: &str, val: Option<&str>) {
    let mut cmd = std::process::Command::new("cmd");
    cmd.args(["settings", action, "system", key]);
    if let Some(v) = val {
        cmd.arg(v);
    }
    match cmd.output() {
        Ok(out) if !out.status.success() => {
            let err = String::from_utf8_lossy(&out.stderr);
            tracing::debug!(
                target: "auriya::display",
                "Settings sync fallback ({action} {key}): {}",
                err.trim()
            );
        }
        Err(e) => {
            tracing::debug!(
                target: "auriya::display",
                "Failed to execute cmd settings ({action} {key}): {e}"
            );
        }
        _ => {}
    }
}
