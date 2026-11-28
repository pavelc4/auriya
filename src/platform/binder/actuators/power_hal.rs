//! Vendor Hardware Power HAL actuator via AIDL `android.hardware.power.IPower`.
//!
//! Directly drives Qualcomm QTI PowerHAL / MediaTek PowerHAL without manual
//! kernel sysfs tuning or subshell execution.

use anyhow::Result;
use serde::{Deserialize, Serialize};

use std::sync::atomic::{AtomicU32, Ordering};

pub const POWER_HAL_SERVICE: &str = "android.hardware.power.IPower/default";

static ACTIVE_POWER_MODES: AtomicU32 = AtomicU32::new(0);

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[repr(i32)]
pub enum PowerMode {
    DoubleTapToWake = 0,
    LowPower = 1,
    SustainedPerformance = 2,
    FixedPerformance = 3,
    Vr = 4,
    DeviceIdle = 5,
    MultiWindow = 6,
    ExpensiveRendering = 7,
    Interactive = 8,
    Game = 9,
    AudioStreamingLowLatency = 10,
    CameraStreamingSecure = 11,
    GameLoading = 12,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[repr(i32)]
pub enum PowerBoost {
    Interaction = 0,
    DisplayUpdateImmediate = 1,
    MlAccelerator = 2,
    AudioLaunch = 3,
    CameraLaunch = 4,
    CameraShot = 5,
}

/// Query whether a specific PowerMode is supported by the hardware PowerHAL.
pub fn is_power_mode_supported(mode: PowerMode) -> bool {
    #[cfg(target_os = "android")]
    {
        if !crate::platform::binder::ensure_initialized() {
            return false;
        }
        let svc = match rsbinder::hub::check_service(POWER_HAL_SERVICE) {
            Some(s) => s,
            None => return false,
        };
        let proxy = match svc.as_proxy() {
            Some(p) => p,
            None => return false,
        };
        // TRANSACTION_isModeSupported = 2
        let Ok(mut data) = proxy.prepare_transact(true) else {
            return false;
        };
        if data.write(&(mode as i32)).is_err() {
            return false;
        }
        let Ok(Some(mut reply)) = proxy.submit_transact(2, &data, 0) else {
            return false;
        };
        if let Ok(ex) = reply.read_i32()
            && ex != 0
        {
            return false;
        }
        reply.read_bool().unwrap_or(false)
    }

    #[cfg(not(target_os = "android"))]
    {
        matches!(
            mode,
            PowerMode::SustainedPerformance
                | PowerMode::FixedPerformance
                | PowerMode::ExpensiveRendering
                | PowerMode::DeviceIdle
        )
    }
}

/// Set a hardware PowerMode on the vendor PowerHAL.
pub fn set_power_mode(mode: PowerMode, enable: bool) -> Result<()> {
    let bit = 1u32 << (mode as u32);
    let prev = ACTIVE_POWER_MODES.load(Ordering::Relaxed);
    let is_active = (prev & bit) != 0;
    if is_active == enable {
        return Ok(());
    }

    #[cfg(target_os = "android")]
    {
        if !crate::platform::binder::ensure_initialized() {
            anyhow::bail!("Binder ProcessState not initialized");
        }
        let svc = match rsbinder::hub::check_service(POWER_HAL_SERVICE) {
            Some(s) => s,
            None => anyhow::bail!("PowerHAL service not found: {}", POWER_HAL_SERVICE),
        };
        let proxy = match svc.as_proxy() {
            Some(p) => p,
            None => anyhow::bail!("PowerHAL service is not a proxy"),
        };
        // TRANSACTION_setMode = 1 (oneway void setMode(in Mode type, in boolean enabled))
        let mut data = proxy.prepare_transact(true)?;
        data.write(&(mode as i32))?;
        data.write(&enable)?;
        proxy.submit_transact(1, &data, rsbinder::FLAG_ONEWAY)?;
        if enable {
            ACTIVE_POWER_MODES.fetch_or(bit, Ordering::Relaxed);
        } else {
            ACTIVE_POWER_MODES.fetch_and(!bit, Ordering::Relaxed);
        }
        tracing::debug!(target: "auriya::binder", "PowerHAL setMode {:?} -> {}", mode, enable);
        Ok(())
    }

    #[cfg(not(target_os = "android"))]
    {
        if enable {
            ACTIVE_POWER_MODES.fetch_or(bit, Ordering::Relaxed);
        } else {
            ACTIVE_POWER_MODES.fetch_and(!bit, Ordering::Relaxed);
        }
        tracing::debug!(target: "auriya::binder", "[Host Mock] PowerHAL setMode {:?} -> {}", mode, enable);
        Ok(())
    }
}

/// Query whether a specific PowerBoost is supported by the hardware PowerHAL.
pub fn is_power_boost_supported(boost: PowerBoost) -> bool {
    #[cfg(target_os = "android")]
    {
        if !crate::platform::binder::ensure_initialized() {
            return false;
        }
        let svc = match rsbinder::hub::check_service(POWER_HAL_SERVICE) {
            Some(s) => s,
            None => return false,
        };
        let proxy = match svc.as_proxy() {
            Some(p) => p,
            None => return false,
        };
        // TRANSACTION_isBoostSupported = 4
        let Ok(mut data) = proxy.prepare_transact(true) else {
            return false;
        };
        if data.write(&(boost as i32)).is_err() {
            return false;
        }
        let Ok(Some(mut reply)) = proxy.submit_transact(4, &data, 0) else {
            return false;
        };
        if let Ok(ex) = reply.read_i32()
            && ex != 0
        {
            return false;
        }
        reply.read_bool().unwrap_or(false)
    }

    #[cfg(not(target_os = "android"))]
    {
        matches!(boost, PowerBoost::Interaction)
    }
}

/// Trigger a hardware PowerBoost on the vendor PowerHAL with specified duration.
pub fn set_power_boost(boost: PowerBoost, duration_ms: i32) -> Result<()> {
    #[cfg(target_os = "android")]
    {
        if !crate::platform::binder::ensure_initialized() {
            anyhow::bail!("Binder ProcessState not initialized");
        }
        let svc = match rsbinder::hub::check_service(POWER_HAL_SERVICE) {
            Some(s) => s,
            None => anyhow::bail!("PowerHAL service not found: {}", POWER_HAL_SERVICE),
        };
        let proxy = match svc.as_proxy() {
            Some(p) => p,
            None => anyhow::bail!("PowerHAL service is not a proxy"),
        };
        // TRANSACTION_setBoost = 3 (oneway void setBoost(in Boost type, in int durationMs))
        let mut data = proxy.prepare_transact(true)?;
        data.write(&(boost as i32))?;
        data.write(&duration_ms)?;
        proxy.submit_transact(3, &data, rsbinder::FLAG_ONEWAY)?;
        tracing::debug!(target: "auriya::binder", "PowerHAL setBoost {:?} for {}ms", boost, duration_ms);
        Ok(())
    }

    #[cfg(not(target_os = "android"))]
    {
        let _ = duration_ms;
        tracing::debug!(target: "auriya::binder", "[Host Mock] PowerHAL setBoost {:?} for {}ms", boost, duration_ms);
        Ok(())
    }
}

/// Stable AIDL `android.hardware.power.SessionHint` for ADPF `IPowerHintSession`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[repr(i32)]
pub enum SessionHint {
    CpuLoadUp = 0,
    CpuLoadDown = 1,
    CpuLoadReset = 2,
    CpuLoadResume = 3,
    PowerEfficiency = 4,
    GpuLoadUp = 5,
    GpuLoadDown = 6,
    GpuLoadReset = 7,
}

/// Stable AIDL `android.hardware.power.WorkDuration` frame timing sample.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct WorkDuration {
    pub timestamp_nanos: i64,
    pub duration_nanos: i64,
}

/// Active ADPF `IPowerHintSession` handle owned by Auriya during a game session.
pub struct PowerHintSession {
    #[cfg(target_os = "android")]
    binder: rsbinder::SIBinder,
    target_duration_ns: i64,
}

impl PowerHintSession {
    /// Query the PowerHAL's preferred hint reporting interval in nanoseconds.
    pub fn preferred_rate_ns() -> Option<i64> {
        #[cfg(target_os = "android")]
        {
            if !crate::platform::binder::ensure_initialized() {
                return None;
            }
            let svc = rsbinder::hub::check_service(POWER_HAL_SERVICE)?;
            let proxy = svc.as_proxy()?;
            // TRANSACTION_getHintSessionPreferredRate = 6
            let data = proxy.prepare_transact(true).ok()?;
            let mut rep = proxy.submit_transact(6, &data, 0).ok()??;
            let ex = rep.read_i32().ok()?;
            if ex != 0 {
                return None;
            }
            let rate = rep.read_i64().ok()?;
            (rate > 0).then_some(rate)
        }

        #[cfg(not(target_os = "android"))]
        {
            Some(16_666_666)
        }
    }

    /// Create an ADPF `IPowerHintSession` via `IPower.createHintSession` (tx 5).
    pub fn create(
        tgid: i32,
        uid: i32,
        thread_ids: &[i32],
        target_duration_ns: i64,
    ) -> Option<Self> {
        if tgid <= 0 || thread_ids.is_empty() || target_duration_ns <= 0 {
            return None;
        }

        #[cfg(target_os = "android")]
        {
            if !crate::platform::binder::ensure_initialized() {
                return None;
            }
            let svc = rsbinder::hub::check_service(POWER_HAL_SERVICE)?;
            let proxy = svc.as_proxy()?;

            // TRANSACTION_createHintSession = 5
            let mut data = proxy.prepare_transact(true).ok()?;
            data.write(&tgid).ok()?;
            data.write(&uid).ok()?;
            data.write(thread_ids).ok()?;
            data.write(&target_duration_ns).ok()?;

            let mut rep = proxy.submit_transact(5, &data, 0).ok()??;
            let ex = rep.read_i32().ok()?;
            if ex != 0 {
                tracing::debug!(
                    target: "auriya::binder",
                    "PowerHAL createHintSession rejected (tgid={tgid}, ex={ex})"
                );
                return None;
            }
            let binder: Option<rsbinder::SIBinder> = rep.read().ok()?;
            let binder = binder?;
            tracing::info!(
                target: "auriya::binder",
                "Created ADPF IPowerHintSession for tgid={tgid} target_ns={target_duration_ns}"
            );
            Some(Self {
                binder,
                target_duration_ns,
            })
        }

        #[cfg(not(target_os = "android"))]
        {
            let _ = uid;
            Some(Self { target_duration_ns })
        }
    }

    pub fn target_duration_ns(&self) -> i64 {
        self.target_duration_ns
    }

    /// Update target frame work duration in nanoseconds (tx 1, oneway).
    pub fn update_target_work_duration(&mut self, target_ns: i64) -> Result<()> {
        if target_ns <= 0 || target_ns == self.target_duration_ns {
            return Ok(());
        }
        #[cfg(target_os = "android")]
        {
            let proxy = self
                .binder
                .as_proxy()
                .ok_or_else(|| anyhow::anyhow!("IPowerHintSession is not a proxy"))?;
            let mut data = proxy.prepare_transact(true)?;
            data.write(&target_ns)?;
            proxy.submit_transact(1, &data, rsbinder::FLAG_ONEWAY)?;
        }
        self.target_duration_ns = target_ns;
        Ok(())
    }

    /// Report actual frame work durations to PowerHAL (tx 2, oneway).
    pub fn report_actual_work_duration(&self, durations: &[WorkDuration]) -> Result<()> {
        if durations.is_empty() {
            return Ok(());
        }
        #[cfg(target_os = "android")]
        {
            let proxy = self
                .binder
                .as_proxy()
                .ok_or_else(|| anyhow::anyhow!("IPowerHintSession is not a proxy"))?;
            let mut data = proxy.prepare_transact(true)?;
            data.write(&(durations.len() as i32))?;
            for d in durations {
                data.write(&1i32)?; // non-null parcelable
                data.sized_write(|p| {
                    p.write(&d.timestamp_nanos)?;
                    p.write(&d.duration_nanos)?;
                    Ok(())
                })?;
            }
            proxy.submit_transact(2, &data, rsbinder::FLAG_ONEWAY)?;
        }
        Ok(())
    }

    /// Send an immediate load hint (`CPU_LOAD_UP`, `GPU_LOAD_UP`, etc.) (tx 6, oneway).
    pub fn send_hint(&self, hint: SessionHint) -> Result<()> {
        #[cfg(target_os = "android")]
        {
            let proxy = self
                .binder
                .as_proxy()
                .ok_or_else(|| anyhow::anyhow!("IPowerHintSession is not a proxy"))?;
            let mut data = proxy.prepare_transact(true)?;
            data.write(&(hint as i32))?;
            proxy.submit_transact(6, &data, rsbinder::FLAG_ONEWAY)?;
        }
        #[cfg(not(target_os = "android"))]
        {
            let _ = hint;
        }
        Ok(())
    }

    /// Close the hint session on PowerHAL (tx 5, oneway).
    pub fn close(&self) {
        #[cfg(target_os = "android")]
        if let Some(proxy) = self.binder.as_proxy()
            && let Ok(data) = proxy.prepare_transact(true)
        {
            let _ = proxy.submit_transact(5, &data, rsbinder::FLAG_ONEWAY);
        }
    }
}

impl Drop for PowerHintSession {
    fn drop(&mut self) {
        self.close();
    }
}
