use super::snapshot::SystemStatus;
use std::sync::{Arc, RwLock};
use std::time::{Duration, Instant};
use tracing::error;

/// If no status file update arrives within this window the companion
/// is considered dead or disconnected.
pub const COMPANION_STALE_TIMEOUT: Duration = Duration::from_secs(15);

/// Thread-safe holder of the latest parsed system status.
///
/// Cheap to clone — internally just an `Arc`. Read paths take a read
/// lock that returns immediately in the absence of a writer, so the
/// tick loop pays almost nothing per tick.
#[derive(Debug, Clone)]
pub struct SystemStatusCache {
    inner: Arc<RwLock<Option<SystemStatus>>>,
    /// Timestamp of the last successful file parse. Updated by the
    /// watcher thread every time it reads a new snapshot. The daemon
    /// uses this to detect a crashed companion (if too stale).
    last_event: Arc<RwLock<Instant>>,
}

impl Default for SystemStatusCache {
    fn default() -> Self {
        Self {
            inner: Arc::default(),
            last_event: Arc::new(RwLock::new(Instant::now())),
        }
    }
}

impl SystemStatusCache {
    pub fn new() -> Self {
        Self::default()
    }

    /// Convenience: return the focused package name from the latest
    /// snapshot, if any.
    pub fn focused_package(&self) -> Option<String> {
        self.inner.read().ok().and_then(|g| {
            g.as_ref()
                .and_then(|s| s.focused_app.as_deref().map(String::from))
        })
    }

    /// Convenience: return the focused PID from the latest snapshot.
    pub fn focused_pid(&self) -> Option<i32> {
        self.inner
            .read()
            .ok()
            .and_then(|g| g.as_ref().and_then(|s| s.focused_pid))
    }

    /// Convenience: return the focused UID from the latest snapshot.
    pub fn focused_uid(&self) -> Option<i32> {
        self.inner
            .read()
            .ok()
            .and_then(|g| g.as_ref().and_then(|s| s.focused_uid))
    }

    /// Convenience: return whether the focused task is running in a floating or freeform window.
    pub fn is_floating(&self) -> bool {
        self.inner
            .read()
            .ok()
            .and_then(|g| g.as_ref().and_then(|s| s.is_floating))
            .unwrap_or(false)
    }

    /// Convenience: derive the (`screen_awake`, `battery_saver`) pair
    /// the tick loop needs. Screen awake is probed cheaply via DRM/backlight sysfs,
    /// while `IPowerManager.isPowerSaveMode()` is cached for 5s and skipped during sleep
    /// to avoid repeated synchronous Binder calls on every daemon tick.
    pub fn power_state(&self) -> (bool, bool) {
        #[cfg(target_os = "android")]
        {
            let client = crate::platform::binder::BinderClient::new();
            if let Ok(interactive) = client.is_screen_interactive() {
                if !interactive {
                    return (false, self.cached_battery_saver_fallback());
                }
                let saver = cached_power_save_mode()
                    .unwrap_or_else(|| self.cached_battery_saver_fallback());
                return (true, saver);
            }
        }

        let guard = self.inner.read().ok();
        match guard.as_deref().and_then(|opt| opt.as_ref()) {
            Some(s) => (
                s.screen_awake.unwrap_or(true),
                s.battery_saver.unwrap_or(false),
            ),
            None => (true, false),
        }
    }

    #[cfg(target_os = "android")]
    fn cached_battery_saver_fallback(&self) -> bool {
        let guard = self.inner.read().ok();
        guard
            .as_deref()
            .and_then(|opt| opt.as_ref())
            .and_then(|s| s.battery_saver)
            .unwrap_or(false)
    }

    /// Time since the last successful status file parse. The daemon
    /// uses this to detect a crashed companion: if more than
    /// [`COMPANION_STALE_TIMEOUT`] has elapsed the companion is
    /// presumed dead.
    pub fn elapsed_since_last_event(&self) -> Duration {
        self.last_event
            .read()
            .map(|t| t.elapsed())
            .unwrap_or(Duration::MAX)
    }

    pub fn store(&self, status: SystemStatus) {
        match self.inner.write() {
            Ok(mut g) => *g = Some(status),
            Err(e) => error!(
                target: "auriya::status",
                "SystemStatusCache write lock poisoned: {e}"
            ),
        }
        if let Ok(mut e) = self.last_event.write() {
            *e = Instant::now();
        }
    }

    /// Clear cached Binder power-save query so the next tick reads fresh state.
    pub fn invalidate_power_cache(&self) {
        #[cfg(target_os = "android")]
        if let Ok(mut guard) = POWER_SAVE_CACHE.lock() {
            *guard = None;
        }
    }
}

#[cfg(target_os = "android")]
static POWER_SAVE_CACHE: std::sync::Mutex<Option<(bool, Instant)>> = std::sync::Mutex::new(None);

#[cfg(target_os = "android")]
const POWER_SAVE_CACHE_TTL: Duration = Duration::from_secs(5);

#[cfg(target_os = "android")]
fn cached_power_save_mode() -> Option<bool> {
    if let Ok(guard) = POWER_SAVE_CACHE.lock()
        && let Some((val, at)) = *guard
        && at.elapsed() < POWER_SAVE_CACHE_TTL
    {
        return Some(val);
    }
    let fresh = crate::platform::binder::is_power_save_mode().ok()?;
    if let Ok(mut guard) = POWER_SAVE_CACHE.lock() {
        *guard = Some((fresh, Instant::now()));
    }
    Some(fresh)
}
