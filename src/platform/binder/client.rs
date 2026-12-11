//! Binder Client implementation for querying and executing RPC on Android system services.

use anyhow::Result;
use std::sync::atomic::{AtomicBool, Ordering};

/// Process-wide flag indicating whether Native Binder IPC is initialized and healthy.
static BINDER_HEALTHY: AtomicBool = AtomicBool::new(false);

/// Native Android Binder Client.
pub struct BinderClient {
    connected: bool,
}

impl BinderClient {
    /// Create a new Binder client instance and test connection to servicemanager.
    pub fn new() -> Self {
        let connected = if Self::is_healthy() {
            true
        } else {
            let conn = Self::probe_connection();
            BINDER_HEALTHY.store(conn, Ordering::Release);
            conn
        };
        Self { connected }
    }

    /// Check if native Binder IPC is currently operational.
    pub fn is_operational(&self) -> bool {
        self.connected
    }

    /// Global status flag for other components without holding a client instance.
    pub fn is_healthy() -> bool {
        BINDER_HEALTHY.load(Ordering::Acquire)
    }

    fn probe_connection() -> bool {
        // Ensure ProcessState is initialized before accessing hub
        if !super::ensure_initialized() || !rsbinder::ProcessState::is_initialized() {
            tracing::debug!(target: "auriya::binder", "ProcessState::init_default failed (non-binder host environment)");
            return false;
        }

        match rsbinder::hub::default() {
            Ok(_) => {
                if !BINDER_HEALTHY.swap(true, Ordering::AcqRel) {
                    tracing::info!(target: "auriya::binder", "Connected to Android servicemanager");
                }
                true
            }
            Err(e) => {
                if BINDER_HEALTHY.swap(false, Ordering::AcqRel) {
                    tracing::warn!(target: "auriya::binder", "servicemanager connection lost: {:?}", e);
                }
                false
            }
        }
    }

    /// Check if screen is currently interactive (awake).
    /// Reads kernel DRM DPMS and display backlight brightness sysfs nodes directly
    /// so sleep transitions trigger Powersave without AIDL transaction-code drift.
    pub fn is_screen_interactive(&self) -> Result<bool> {
        #[cfg(target_os = "android")]
        {
            if let Some(awake) = probe_screen_awake() {
                return Ok(awake);
            }
            if self.connected
                && rsbinder::ProcessState::is_initialized()
                && rsbinder::hub::check_service("power").is_some()
            {
                return Ok(true);
            }
            Ok(true)
        }

        #[cfg(not(target_os = "android"))]
        {
            Ok(true)
        }
    }

    /// Query the currently focused foreground package and its PID directly via Native Binder IPC.
    /// Uses Android's `activity_task` service (IActivityTaskManager code 30 getFocusedRootTaskInfo).
    pub fn get_foreground_app(&self) -> Result<Option<(String, Option<i32>)>> {
        Ok(self.get_foreground_task()?.map(|t| (t.package, t.pid)))
    }

    /// Query the focused foreground task including window bounds and floating/freeform state.
    pub fn get_foreground_task(&self) -> Result<Option<ForegroundTask>> {
        if !self.connected {
            return Ok(None);
        }

        #[cfg(target_os = "android")]
        {
            if !super::ensure_initialized() {
                return Ok(None);
            }

            let atm = match rsbinder::hub::check_service("activity_task") {
                Some(s) => s,
                None => {
                    tracing::debug!(target: "auriya::binder", "activity_task service unavailable");
                    return Ok(None);
                }
            };
            let proxy = match atm.as_proxy() {
                Some(p) => p,
                None => {
                    tracing::debug!(target: "auriya::binder", "activity_task proxy unavailable");
                    return Ok(None);
                }
            };

            let data = proxy.prepare_transact(true)?;
            // Transaction 30: getFocusedRootTaskInfo on IActivityTaskManager
            let reply_opt = proxy.submit_transact(30, &data, 0)?;
            let mut reply = match reply_opt {
                Some(r) => r,
                None => {
                    tracing::debug!(target: "auriya::binder", "getFocusedRootTaskInfo returned None");
                    return Ok(None);
                }
            };

            if reply.data_size() < 0x28 {
                tracing::debug!(
                    target: "auriya::binder",
                    "getFocusedRootTaskInfo data_size (0x{:x}) below minimum header",
                    reply.data_size()
                );
                return Ok(None);
            }

            let ex = reply.read_i32()?;
            if ex != 0 {
                tracing::debug!(target: "auriya::binder", "getFocusedRootTaskInfo exception: {ex}");
                return Ok(None);
            }
            let is_null = reply.read_i32()?;
            if is_null == 0 {
                tracing::debug!(target: "auriya::binder", "getFocusedRootTaskInfo root task is null");
                return Ok(None);
            }

            // Inspect window bounds at offset 0x08 to detect floating / freeform windows
            reply.set_data_position(0x08);
            let has_bounds = reply.read_i32()?;
            let is_floating = if has_bounds != 0 {
                let left = reply.read_i32()?;
                let top = reply.read_i32()?;
                let right = reply.read_i32()?;
                let bottom = reply.read_i32()?;
                is_window_floating(left, top, right, bottom)
            } else {
                false
            };

            // Seek to 0x24: ComponentName presence flag and UTF-16 string
            reply.set_data_position(0x24);
            let has_comp = reply.read_i32()?;
            if has_comp == 0 {
                tracing::debug!(
                    target: "auriya::binder",
                    "No ComponentName at offset 0x24 (data_size: 0x{:x})",
                    reply.data_size()
                );
                return Ok(None);
            }

            let comp_str: Option<String> = reply.read()?;
            let comp = match comp_str {
                Some(c) => c,
                None => {
                    tracing::debug!(target: "auriya::binder", "ComponentName read returned None");
                    return Ok(None);
                }
            };

            let pkg = comp.split('/').next().unwrap_or(&comp).trim().to_string();
            if pkg.is_empty() {
                return Ok(None);
            }

            tracing::trace!(
                target: "auriya::binder",
                "Binder detected foreground: pkg={pkg} floating={is_floating}"
            );

            let pid = crate::platform::common::procfs::find_pid_by_package(&pkg);
            Ok(Some(ForegroundTask {
                package: pkg,
                pid,
                is_floating,
            }))
        }

        #[cfg(not(target_os = "android"))]
        {
            Ok(None)
        }
    }
}

/// Detailed information about the currently focused foreground task.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ForegroundTask {
    pub package: String,
    pub pid: Option<i32>,
    pub is_floating: bool,
}

/// Probe display awake state from standard Linux/Android DRM and backlight sysfs paths.
pub fn probe_screen_awake() -> Option<bool> {
    probe_screen_awake_from(
        std::path::Path::new("/sys/class/drm"),
        std::path::Path::new("/sys/class/backlight"),
        std::path::Path::new("/sys/class/leds/lcd-backlight/brightness"),
    )
}

/// Testable sysfs display state probe.
/// Returns `Some(false)` when the primary DSI panel reports DPMS off/standby/suspend
/// or when display backlight brightness is 0; `Some(true)` when active; `None` if no
/// display node can be read.
pub fn probe_screen_awake_from(
    drm_dir: &std::path::Path,
    backlight_dir: &std::path::Path,
    legacy_led_brightness: &std::path::Path,
) -> Option<bool> {
    let mut drm_on = None;
    if let Ok(entries) = std::fs::read_dir(drm_dir) {
        for entry in entries.flatten() {
            let name = entry.file_name();
            let name_str = name.to_string_lossy();
            if !name_str.contains("DSI") && !name_str.contains("eDP") {
                continue;
            }
            let dpms_path = entry.path().join("dpms");
            if let Ok(raw) = std::fs::read_to_string(&dpms_path) {
                match raw.trim().to_ascii_lowercase().as_str() {
                    "off" | "standby" | "suspend" => return Some(false),
                    "on" => drm_on = Some(true),
                    _ => {}
                }
            }
        }
    }

    if let Some(bright) = read_backlight_brightness(backlight_dir, legacy_led_brightness) {
        return Some(bright > 0);
    }

    drm_on
}

fn read_backlight_brightness(
    backlight_dir: &std::path::Path,
    legacy_led_brightness: &std::path::Path,
) -> Option<u64> {
    if let Ok(entries) = std::fs::read_dir(backlight_dir) {
        for entry in entries.flatten() {
            let path = entry.path().join("brightness");
            if let Ok(raw) = std::fs::read_to_string(path)
                && let Ok(val) = raw.trim().parse::<u64>()
            {
                return Some(val);
            }
        }
    }

    std::fs::read_to_string(legacy_led_brightness)
        .ok()
        .and_then(|raw| raw.trim().parse::<u64>().ok())
}

/// Helper to determine if the window bounds indicate a floating, freeform, or split-screen window.
pub fn is_window_floating(left: i32, top: i32, right: i32, bottom: i32) -> bool {
    if left > 20 || top > 20 {
        return true;
    }
    let width = (right - left).abs();
    let height = (bottom - top).abs();
    if width == 0 || height == 0 {
        return false;
    }
    let min_dim = width.min(height);
    let max_dim = width.max(height);
    min_dim < 700 || max_dim < 1400
}

impl Default for BinderClient {
    fn default() -> Self {
        Self::new()
    }
}
