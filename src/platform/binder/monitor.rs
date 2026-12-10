//! Binder service health verification, descriptor checks, and `DeathRecipient` watching.

/// Result of checking a registered Android Binder service interface descriptor.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct BinderDescriptorCheck {
    pub service: &'static str,
    pub expected: &'static str,
    pub available: bool,
    pub actual: Option<String>,
    pub matches: bool,
    pub error: Option<String>,
}

/// Core services checked for interface descriptor consistency to catch ROM AIDL drift.
pub const CORE_DESCRIPTOR_TARGETS: &[(&str, &str)] = &[
    ("activity", "android.app.IActivityManager"),
    ("activity_task", "android.app.IActivityTaskManager"),
    ("power", "android.os.IPowerManager"),
    ("notification", "android.app.INotificationManager"),
    ("display", "android.hardware.display.IDisplayManager"),
    ("window", "android.view.IWindowManager"),
    ("package", "android.content.pm.IPackageManager"),
    ("SurfaceFlingerAIDL", "android.gui.ISurfaceComposer"),
    ("game", "android.app.IGameManagerService"),
    (
        "android.hardware.power.IPower/default",
        "android.hardware.power.IPower",
    ),
    (
        "android.hardware.thermal.IThermal/default",
        "android.hardware.thermal.IThermal",
    ),
    (
        "android.hardware.memtrack.IMemtrack/default",
        "android.hardware.memtrack.IMemtrack",
    ),
];

/// Probe core Binder services and compare `INTERFACE_TRANSACTION` descriptors against expectations.
pub fn verify_service_descriptors() -> Vec<BinderDescriptorCheck> {
    #[cfg(target_os = "android")]
    {
        if !super::ensure_initialized() {
            return CORE_DESCRIPTOR_TARGETS
                .iter()
                .map(|&(service, expected)| BinderDescriptorCheck {
                    service,
                    expected,
                    available: false,
                    actual: None,
                    matches: false,
                    error: Some("ProcessState not initialized".to_string()),
                })
                .collect();
        }

        CORE_DESCRIPTOR_TARGETS
            .iter()
            .map(
                |&(service, expected)| match rsbinder::hub::check_service(service) {
                    None => BinderDescriptorCheck {
                        service,
                        expected,
                        available: false,
                        actual: None,
                        matches: false,
                        error: None,
                    },
                    Some(binder) => match binder.try_descriptor() {
                        Ok(desc) => BinderDescriptorCheck {
                            service,
                            expected,
                            available: true,
                            actual: Some(desc.to_string()),
                            matches: desc == expected,
                            error: None,
                        },
                        Err(e) => BinderDescriptorCheck {
                            service,
                            expected,
                            available: true,
                            actual: None,
                            matches: false,
                            error: Some(format!("{e:?}")),
                        },
                    },
                },
            )
            .collect()
    }

    #[cfg(not(target_os = "android"))]
    {
        CORE_DESCRIPTOR_TARGETS
            .iter()
            .map(|&(service, expected)| BinderDescriptorCheck {
                service,
                expected,
                available: false,
                actual: None,
                matches: false,
                error: Some("host mock".to_string()),
            })
            .collect()
    }
}

#[cfg(target_os = "android")]
struct CallbackDeathRecipient {
    service: &'static str,
    on_died: Box<dyn Fn(&'static str) + Send + Sync>,
}

#[cfg(target_os = "android")]
impl rsbinder::DeathRecipient for CallbackDeathRecipient {
    fn binder_died(&self, _who: &rsbinder::WIBinder) {
        (self.on_died)(self.service);
    }
}

#[cfg(target_os = "android")]
static DEATH_RECIPIENTS: std::sync::OnceLock<
    std::sync::Mutex<
        std::collections::HashMap<&'static str, std::sync::Arc<CallbackDeathRecipient>>,
    >,
> = std::sync::OnceLock::new();

/// Register a strong `DeathRecipient` on `service_name` so `system_server` or HAL restarts
/// fire `on_died` immediately. Re-registering replaces any stale handle for `service_name`.
pub fn watch_service_death<F>(service_name: &'static str, on_died: F) -> bool
where
    F: Fn(&'static str) + Send + Sync + 'static,
{
    #[cfg(target_os = "android")]
    {
        if !super::ensure_thread_pool_started() {
            return false;
        }
        let Some(binder) = rsbinder::hub::check_service(service_name) else {
            return false;
        };
        let recipient = std::sync::Arc::new(CallbackDeathRecipient {
            service: service_name,
            on_died: Box::new(on_died),
        });
        if let Err(e) = binder.link_to_death_arc(&recipient) {
            tracing::debug!(
                target: "auriya::binder",
                "link_to_death failed for {service_name}: {:?}",
                e
            );
            return false;
        }
        let store = DEATH_RECIPIENTS
            .get_or_init(|| std::sync::Mutex::new(std::collections::HashMap::new()));
        if let Ok(mut map) = store.lock() {
            map.insert(service_name, recipient);
        }
        true
    }

    #[cfg(not(target_os = "android"))]
    {
        let _ = (service_name, on_died);
        false
    }
}
