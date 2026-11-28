//! Stable AIDL Thermal HAL actuator and event-driven callback (`android.hardware.thermal.IThermal`).
//!
//! Connects directly to the vendor VINTF-stable Thermal HAL so temperature and
//! throttling updates arrive via push callback instead of repeated sysfs/Java polling.

use std::sync::{OnceLock, RwLock};
use tokio::sync::watch;

pub const THERMAL_HAL_SERVICE: &str = "android.hardware.thermal.IThermal/default";
pub const THERMAL_CALLBACK_DESCRIPTOR: &str = "android.hardware.thermal.IThermalChangedCallback";

/// Stable AIDL `android.hardware.thermal.TemperatureType`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(i32)]
pub enum TemperatureType {
    Unknown = -1,
    Cpu = 0,
    Gpu = 1,
    Battery = 2,
    Skin = 3,
    PowerAmplifier = 4,
    BclVoltage = 5,
    BclCurrent = 6,
    BclPercentage = 7,
    Npu = 8,
    Tpu = 9,
    Display = 10,
    Modem = 11,
    Soc = 12,
    Wifi = 13,
    Camera = 14,
}

/// Stable AIDL `android.hardware.thermal.ThrottlingSeverity`.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, PartialOrd, Ord)]
#[repr(i32)]
pub enum ThrottlingSeverity {
    #[default]
    None = 0,
    Light = 1,
    Moderate = 2,
    Severe = 3,
    Critical = 4,
    Emergency = 5,
    Shutdown = 6,
}

impl ThrottlingSeverity {
    pub fn from_i32(v: i32) -> Self {
        match v {
            1 => Self::Light,
            2 => Self::Moderate,
            3 => Self::Severe,
            4 => Self::Critical,
            5 => Self::Emergency,
            6 => Self::Shutdown,
            _ => Self::None,
        }
    }
}

/// Latest thermal reading published by the Stable AIDL Thermal HAL.
#[derive(Debug, Clone, Copy, Default, PartialEq)]
pub struct ThermalHalState {
    pub cpu_temp_c: Option<f32>,
    pub gpu_temp_c: Option<f32>,
    pub skin_temp_c: Option<f32>,
    pub throttling: ThrottlingSeverity,
}

impl ThermalHalState {
    pub fn apply_sample(&mut self, temp_type: i32, value_c: f32, severity: i32) {
        if !(value_c > 0.0 && value_c < 150.0) {
            return;
        }
        match temp_type {
            0 | 12 => {
                // CPU or SoC
                self.cpu_temp_c = Some(self.cpu_temp_c.map_or(value_c, |prev| prev.max(value_c)));
            }
            1 => {
                // GPU
                self.gpu_temp_c = Some(self.gpu_temp_c.map_or(value_c, |prev| prev.max(value_c)));
            }
            3 => {
                // Skin
                self.skin_temp_c = Some(self.skin_temp_c.map_or(value_c, |prev| prev.max(value_c)));
            }
            _ => {}
        }
        let sev = ThrottlingSeverity::from_i32(severity);
        if sev > self.throttling {
            self.throttling = sev;
        } else if temp_type == 3 {
            // Skin sensor is the primary throttling driver; allow severity recovery.
            self.throttling = sev;
        }
    }
}

static THERMAL_HAL_CACHE: OnceLock<RwLock<ThermalHalState>> = OnceLock::new();
static THERMAL_HAL_ACTIVE: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);

fn cache_lock() -> &'static RwLock<ThermalHalState> {
    THERMAL_HAL_CACHE.get_or_init(|| RwLock::new(ThermalHalState::default()))
}

/// Return the latest event-driven Thermal HAL state if the callback is active and populated.
pub fn cached_thermal_hal_state() -> Option<ThermalHalState> {
    if !THERMAL_HAL_ACTIVE.load(std::sync::atomic::Ordering::Acquire) {
        return None;
    }
    let state = *cache_lock().read().ok()?;
    if state.cpu_temp_c.is_some() || state.gpu_temp_c.is_some() || state.skin_temp_c.is_some() {
        Some(state)
    } else {
        None
    }
}

/// Query current CPU/GPU/Skin temperatures directly from Stable AIDL `IThermal/default`.
pub fn query_thermal_hal_temperatures() -> Option<ThermalHalState> {
    #[cfg(target_os = "android")]
    {
        if !crate::platform::binder::ensure_initialized() {
            return None;
        }
        let svc = rsbinder::hub::check_service(THERMAL_HAL_SERVICE)?;
        let proxy = svc.as_proxy()?;

        // TRANSACTION_getTemperatures = 3
        let data = proxy.prepare_transact(true).ok()?;
        let mut rep = proxy.submit_transact(3, &data, 0).ok()??;
        let ex = rep.read_i32().ok()?;
        if ex != 0 {
            return None;
        }
        let count = rep.read_i32().ok()?;
        if count <= 0 || count > 256 {
            return None;
        }

        let mut state = ThermalHalState::default();
        for _ in 0..count {
            let is_present = rep.read_i32().ok()?;
            if is_present == 0 {
                continue;
            }
            let _ = rep.sized_read(|p| {
                let typ = p.read_i32()?;
                let _name: Option<String> = p.read().ok();
                let val = p.read_f32()?;
                let status = p.read_i32()?;
                state.apply_sample(typ, val, status);
                Ok(())
            });
        }

        if state.cpu_temp_c.is_some() || state.gpu_temp_c.is_some() || state.skin_temp_c.is_some() {
            if let Ok(mut guard) = cache_lock().write() {
                *guard = state;
            }
            Some(state)
        } else {
            None
        }
    }

    #[cfg(not(target_os = "android"))]
    {
        None
    }
}

/// Register a VINTF-stable `IThermalChangedCallback` with `IThermal/default`.
/// Returns a Tokio `watch::Receiver` that wakes whenever the Thermal HAL pushes an update.
pub fn start_thermal_hal_watcher() -> Option<watch::Receiver<ThermalHalState>> {
    let initial = query_thermal_hal_temperatures().unwrap_or_default();
    let (tx, rx) = watch::channel(initial);

    #[cfg(target_os = "android")]
    {
        if !crate::platform::binder::ensure_thread_pool_started() {
            return None;
        }
        let svc = rsbinder::hub::check_service(THERMAL_HAL_SERVICE)?;
        let proxy = svc.as_proxy()?;

        let stub = ThermalChangedCallbackStub { tx };
        let binder = rsbinder::Binder::new_with_stability(stub, rsbinder::Stability::Vintf);
        let sibinder = rsbinder::Interface::as_binder(&binder);

        // TRANSACTION_registerThermalChangedCallback = 5
        let mut data = proxy.prepare_transact(true).ok()?;
        data.write(&sibinder).ok()?;
        let reply = proxy.submit_transact(5, &data, 0).ok()?;
        if let Some(mut rep) = reply {
            let ex = rep.read_i32().unwrap_or(-1);
            if ex != 0 {
                tracing::debug!(
                    target: "auriya::thermal",
                    "IThermal.registerThermalChangedCallback rejected (ex={ex})"
                );
                return None;
            }
        }

        // Keep the strong Binder reference alive for the lifetime of the daemon.
        let _ = REGISTERED_CALLBACK.set(sibinder);
        THERMAL_HAL_ACTIVE.store(true, std::sync::atomic::Ordering::Release);
        tracing::info!(
            target: "auriya::thermal",
            "Registered Stable AIDL IThermalChangedCallback (event-driven)"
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
static REGISTERED_CALLBACK: OnceLock<rsbinder::SIBinder> = OnceLock::new();

#[cfg(target_os = "android")]
struct ThermalChangedCallbackStub {
    tx: watch::Sender<ThermalHalState>,
}

#[cfg(target_os = "android")]
impl rsbinder::Remotable for ThermalChangedCallbackStub {
    fn descriptor() -> &'static str {
        THERMAL_CALLBACK_DESCRIPTOR
    }

    fn on_transact(
        &self,
        code: rsbinder::TransactionCode,
        reader: &mut rsbinder::Parcel,
        _reply: &mut rsbinder::Parcel,
    ) -> rsbinder::Result<()> {
        // TRANSACTION_notifyThrottling = 1 (oneway void notifyThrottling(in Temperature))
        if code != 1 {
            return Err(rsbinder::StatusCode::UnknownTransaction);
        }
        let is_present = reader.read_i32()?;
        if is_present == 0 {
            return Ok(());
        }
        let mut sample = None;
        reader.sized_read(|p| {
            let typ = p.read_i32()?;
            let _name: Option<String> = p.read().ok();
            let val = p.read_f32()?;
            let status = p.read_i32()?;
            sample = Some((typ, val, status));
            Ok(())
        })?;

        if let Some((typ, val, status)) = sample {
            let updated = {
                if let Ok(mut guard) = cache_lock().write() {
                    guard.apply_sample(typ, val, status);
                    *guard
                } else {
                    return Ok(());
                }
            };
            self.tx.send_replace(updated);
        }
        Ok(())
    }

    fn on_dump(&self, _writer: &mut dyn std::io::Write, _args: &[String]) -> rsbinder::Result<()> {
        Ok(())
    }
}
