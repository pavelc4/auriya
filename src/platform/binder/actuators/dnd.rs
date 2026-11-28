//! Do Not Disturb actuator via Native Binder `INotificationManager`,
//! with fallback to `cmd notification` only if the Binder transaction is rejected.

use anyhow::Result;

#[cfg(target_os = "android")]
const NOTIFICATION_SERVICE: &str = "notification";

/// Do Not Disturb mode matching Android's `NotificationManager.INTERRUPTION_FILTER_*`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DndMode {
    /// Normal notifications allowed (INTERRUPTION_FILTER_ALL = 1)
    All = 1,
    /// Priority notifications only (INTERRUPTION_FILTER_PRIORITY = 2)
    Priority = 2,
}

#[cfg(target_os = "android")]
fn set_interruption_filter_binder(mode: DndMode) -> Result<()> {
    if !crate::platform::binder::ensure_initialized() {
        anyhow::bail!("Binder ProcessState not initialized");
    }
    let svc = rsbinder::hub::check_service(NOTIFICATION_SERVICE)
        .ok_or_else(|| anyhow::anyhow!("notification service not found"))?;
    let proxy = svc
        .as_proxy()
        .ok_or_else(|| anyhow::anyhow!("notification service is not a proxy"))?;

    let api = crate::platform::common::info::props::get_system_property("ro.build.version.sdk")
        .and_then(|s| s.parse::<u32>().ok())
        .unwrap_or(34);

    // INotificationManager.setInterruptionFilter(String pkg, int filter, boolean fromUser)
    // Verified on Android 17 (SDK 37): tx 94.
    let tx_code: u32 = match api {
        37.. => 94,
        _ => anyhow::bail!("setInterruptionFilter tx code not pinned for SDK {api}"),
    };

    let mut data = proxy.prepare_transact(true)?;
    data.write(&"com.android.shell".to_string())?;
    data.write(&(mode as i32))?;
    data.write(&true)?; // fromUser

    let mut rep = proxy
        .submit_transact(tx_code, &data, 0)?
        .ok_or_else(|| anyhow::anyhow!("setInterruptionFilter returned no reply"))?;
    let ex = rep.read_i32()?;
    if ex != 0 {
        anyhow::bail!("setInterruptionFilter returned exception code: {ex}");
    }
    Ok(())
}

/// Apply Do Not Disturb interruption filter directly via Binder RPC, falling back
/// to `cmd notification` / `settings` only when Binder rejects the call.
pub fn apply_dnd(mode: DndMode) -> Result<()> {
    #[cfg(target_os = "android")]
    {
        match set_interruption_filter_binder(mode) {
            Ok(()) => {
                tracing::debug!(
                    target: "auriya::binder",
                    "Applied DnD {:?} via Native Binder INotificationManager",
                    mode
                );
                return Ok(());
            }
            Err(e) => {
                tracing::debug!(
                    target: "auriya::binder",
                    "Binder INotificationManager setInterruptionFilter unavailable ({e}); using fallback"
                );
            }
        }

        let arg = match mode {
            DndMode::All => "all",
            DndMode::Priority => "priority",
        };
        let cmd_res = std::process::Command::new("cmd")
            .args(["notification", "set_dnd", arg])
            .output();
        if let Ok(ref out) = cmd_res
            && !out.status.success()
        {
            let err = String::from_utf8_lossy(&out.stderr);
            tracing::debug!(
                target: "auriya::binder",
                "Notification set_dnd fallback rejected by framework: {}",
                err.trim()
            );
        }

        let zen_val = match mode {
            DndMode::All => "0",
            DndMode::Priority => "1",
        };
        let zen_res = std::process::Command::new("settings")
            .args(["put", "global", "zen_mode", zen_val])
            .output();
        if let Ok(ref out) = zen_res
            && !out.status.success()
        {
            let err = String::from_utf8_lossy(&out.stderr);
            tracing::debug!(
                target: "auriya::binder",
                "zen_mode settings fallback rejected by framework: {}",
                err.trim()
            );
        }

        tracing::debug!(target: "auriya::binder", "Applied DnD {:?}", mode);
        Ok(())
    }

    #[cfg(not(target_os = "android"))]
    {
        tracing::debug!(target: "auriya::binder", "[Host Mock] Applied DnD {:?}", mode);
        Ok(())
    }
}
