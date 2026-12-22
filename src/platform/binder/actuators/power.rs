//! Power Manager actuator via Android `IPowerManager`.
//!
//! Provides direct Native Binder control of Android Battery Saver state and
//! interactive power queries without executing subshell commands.

use anyhow::Result;

pub const POWER_SERVICE: &str = "power";

// Transaction codes verified against Android IPowerManager$Stub (SDK 30-37)
pub const TRANSACTION_IS_INTERACTIVE_SDK35: u32 = 21;
pub const TRANSACTION_IS_POWER_SAVE_MODE: u32 = 24;
pub const TRANSACTION_SET_POWER_SAVE_MODE_ENABLED: u32 = 26;
pub const TRANSACTION_IS_BATTERY_SAVER_SUPPORTED: u32 = 18;

#[cfg(target_os = "android")]
fn sdk_level() -> u32 {
    static SDK: std::sync::OnceLock<u32> = std::sync::OnceLock::new();
    *SDK.get_or_init(|| {
        crate::platform::common::info::props::get_system_property("ro.build.version.sdk")
            .and_then(|s| s.parse::<u32>().ok())
            .unwrap_or(34)
    })
}

#[cfg(target_os = "android")]
fn get_is_power_save_mode_code() -> u32 {
    match sdk_level() {
        0..=30 => 13,
        31..=33 => 14,
        34 => 15,
        _ => TRANSACTION_IS_POWER_SAVE_MODE,
    }
}

#[cfg(target_os = "android")]
fn get_set_power_save_mode_code() -> u32 {
    match sdk_level() {
        0..=33 => 17,
        _ => TRANSACTION_SET_POWER_SAVE_MODE_ENABLED,
    }
}

/// Query whether Android OS Battery Saver is currently active.
///
/// On MIUI/HyperOS (and other ROMs) the `power` Binder service may
/// report a stale `true` for isPowerSaveMode() even when Battery Saver
/// is off (PowerKeeper overrides the service).  We read
/// `settings get global low_power` instead, which reflects the state
/// the user/system actually set, falling back to the native Binder call
/// when the setting returns an unexpected value.
pub fn is_power_save_mode() -> Result<bool> {
    #[cfg(target_os = "android")]
    {
        // Read the global low_power setting first.  This is not affected
        // by PowerKeeper overriding the `power` Binder service on
        // MIUI/HyperOS.
        let out = std::process::Command::new("settings")
            .args(["get", "global", "low_power"])
            .output();
        if let Ok(o) = out {
            let val = String::from_utf8_lossy(&o.stdout).trim().to_string();
            match val.as_str() {
                "1" | "true" => return Ok(true),
                "0" | "false" => return Ok(false),
                _ => {
                    tracing::debug!(
                        target: "auriya::binder",
                        "low_power returned '{}', falling back to Binder",
                        val
                    );
                }
            }
        }

        if !crate::platform::binder::ensure_initialized() {
            return Ok(false);
        }
        let svc = match rsbinder::hub::check_service(POWER_SERVICE) {
            Some(s) => s,
            None => anyhow::bail!("power service not found"),
        };
        let proxy = match svc.as_proxy() {
            Some(p) => p,
            None => anyhow::bail!("power service is not a proxy"),
        };

        let tx_code = get_is_power_save_mode_code();
        let data = proxy.prepare_transact(true)?;
        let reply_opt = proxy.submit_transact(tx_code, &data, 0)?;
        if let Some(mut rep) = reply_opt {
            let ex = rep.read_i32()?;
            if ex != 0 {
                anyhow::bail!("isPowerSaveMode returned exception code: {}", ex);
            }
            return Ok(rep.read_bool().unwrap_or(false));
        }
        anyhow::bail!("isPowerSaveMode received no reply");
    }

    #[cfg(not(target_os = "android"))]
    {
        Ok(false)
    }
}

/// Query `IPowerManager.isInteractive()` directly via Native Binder when SDK >= 35.
pub fn is_interactive_binder() -> Result<bool> {
    #[cfg(target_os = "android")]
    {
        if sdk_level() < 35 {
            anyhow::bail!("isInteractive tx code only verified for SDK >= 35");
        }
        if !crate::platform::binder::ensure_initialized() {
            anyhow::bail!("Binder ProcessState not initialized");
        }
        let svc = rsbinder::hub::check_service(POWER_SERVICE)
            .ok_or_else(|| anyhow::anyhow!("power service not found"))?;
        let proxy = svc
            .as_proxy()
            .ok_or_else(|| anyhow::anyhow!("power service is not a proxy"))?;

        let data = proxy.prepare_transact(true)?;
        let mut rep = proxy
            .submit_transact(TRANSACTION_IS_INTERACTIVE_SDK35, &data, 0)?
            .ok_or_else(|| anyhow::anyhow!("isInteractive received no reply"))?;
        let ex = rep.read_i32()?;
        if ex != 0 {
            anyhow::bail!("isInteractive returned exception code: {ex}");
        }
        Ok(rep.read_bool().unwrap_or(true))
    }

    #[cfg(not(target_os = "android"))]
    {
        Ok(true)
    }
}

/// Enable or disable Android OS Battery Saver mode via Native Binder.
pub fn set_power_save_mode_enabled(enable: bool) -> Result<bool> {
    #[cfg(target_os = "android")]
    {
        if !crate::platform::binder::ensure_initialized() {
            anyhow::bail!("Binder ProcessState not initialized");
        }
        let svc = match rsbinder::hub::check_service(POWER_SERVICE) {
            Some(s) => s,
            None => anyhow::bail!("power service not found"),
        };
        let proxy = match svc.as_proxy() {
            Some(p) => p,
            None => anyhow::bail!("power service is not a proxy"),
        };

        let tx_code = get_set_power_save_mode_code();
        let mut data = proxy.prepare_transact(true)?;
        data.write(&enable)?;

        let reply_opt = proxy.submit_transact(tx_code, &data, 0)?;
        if let Some(mut rep) = reply_opt {
            let ex = rep.read_i32()?;
            if ex != 0 {
                anyhow::bail!("setPowerSaveModeEnabled returned exception code: {}", ex);
            }
            let success = rep.read_bool().unwrap_or(false);
            tracing::info!(
                target: "auriya::binder",
                "Set Battery Saver enabled: {} (success: {})",
                enable,
                success
            );
            return Ok(success);
        }
        anyhow::bail!("setPowerSaveModeEnabled received no reply");
    }

    #[cfg(not(target_os = "android"))]
    {
        tracing::debug!(
            target: "auriya::binder",
            "[Host Mock] Set Battery Saver enabled: {}",
            enable
        );
        Ok(true)
    }
}
