//! Process Observer for Android ActivityManager lifecycle callbacks.
//!
//! Registers a real Native Binder `IProcessObserver` stub with `activity`
//! (`IActivityManager.registerProcessObserver`) so foreground changes and process exits
//! arrive event-driven from `system_server` with zero polling. Falls back to a low-rate
//! async `spawn_blocking` poll only if registration is rejected by the ROM.

use anyhow::Result;
use tokio::sync::{mpsc, watch};

/// Event type emitted by Android ActivityManager process observer.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ProcessEventType {
    ForegroundActivitiesChanged,
    ForegroundServicesChanged,
    ProcessDied,
}

/// Structured process event delivered to daemon pipeline.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ProcessEvent {
    pub pid: i32,
    pub uid: i32,
    pub pkg: Option<String>,
    pub foreground: bool,
    pub event_type: ProcessEventType,
}

/// ProcessObserver handles inbound `system_server` events and forwards them to a Tokio `mpsc` channel.
pub struct ProcessObserver {
    event_tx: mpsc::Sender<ProcessEvent>,
}

impl ProcessObserver {
    /// Create a new ProcessObserver bound to an asynchronous event sender.
    pub fn new(event_tx: mpsc::Sender<ProcessEvent>) -> Self {
        Self { event_tx }
    }

    /// Callback for when an application moves to/from foreground.
    pub fn on_foreground_activities_changed(&self, pid: i32, uid: i32, foreground: bool) {
        let ev = ProcessEvent {
            pid,
            uid,
            pkg: None,
            foreground,
            event_type: ProcessEventType::ForegroundActivitiesChanged,
        };
        // Non-blocking try_send so Binder kernel thread never blocks
        if let Err(e) = self.event_tx.try_send(ev) {
            tracing::trace!(target: "auriya::binder", "Dropping process event under queue pressure: {:?}", e);
        }
    }

    /// Callback for when a process terminates.
    pub fn on_process_died(&self, pid: i32, uid: i32) {
        let ev = ProcessEvent {
            pid,
            uid,
            pkg: None,
            foreground: false,
            event_type: ProcessEventType::ProcessDied,
        };
        let _ = self.event_tx.try_send(ev);
    }

    /// Register observer with Android ActivityManager (`system_server`) without a shutdown token.
    pub fn register(self) -> Result<()> {
        let (_tx, rx) = watch::channel(false);
        self.register_with_shutdown(rx)
    }

    /// Register observer with Android ActivityManager (`system_server`).
    /// Uses real push callbacks via `IActivityManager.registerProcessObserver`; falls back
    /// to a cancellable 1500ms polling loop only if registration fails.
    pub fn register_with_shutdown(self, shutdown_rx: watch::Receiver<bool>) -> Result<()> {
        #[cfg(target_os = "android")]
        {
            let mut shutdown_rx = shutdown_rx;
            if !super::ensure_thread_pool_started() {
                anyhow::bail!("Binder ProcessState / thread pool initialization failed");
            }

            if try_register_native_observer(self.event_tx.clone()) {
                tracing::info!(
                    target: "auriya::binder",
                    "Registered native IProcessObserver push callback (0 polling)"
                );
                return Ok(());
            }

            tracing::warn!(
                target: "auriya::binder",
                "Native IProcessObserver registration unavailable; starting 1500ms fallback observer"
            );

            let event_tx = self.event_tx;
            tokio::spawn(async move {
                let mut last_pkg_hash: Option<u64> = None;
                let mut last_pid: Option<i32> = None;

                loop {
                    tokio::select! {
                        biased;
                        _ = shutdown_rx.changed() => {
                            if *shutdown_rx.borrow() {
                                break;
                            }
                        }
                        _ = tokio::time::sleep(tokio::time::Duration::from_millis(1500)) => {}
                    }

                    if let Ok(Some((pkg, pid_opt))) = tokio::task::spawn_blocking(
                        crate::platform::common::procfs::query_current_foreground,
                    )
                    .await
                    {
                        let hash = {
                            use std::hash::{Hash, Hasher};
                            let mut hasher = std::collections::hash_map::DefaultHasher::new();
                            pkg.hash(&mut hasher);
                            hasher.finish()
                        };
                        let changed = last_pkg_hash != Some(hash)
                            || (pid_opt.is_some() && pid_opt != last_pid);
                        if changed {
                            tracing::debug!(
                                target: "auriya::binder",
                                "Fallback observer foreground changed: pkg={} pid={:?}",
                                pkg,
                                pid_opt
                            );
                            last_pkg_hash = Some(hash);
                            last_pid = pid_opt;
                            let pid = pid_opt.unwrap_or(0);
                            let ev = ProcessEvent {
                                pid,
                                uid: 0,
                                pkg: Some(pkg),
                                foreground: true,
                                event_type: ProcessEventType::ForegroundActivitiesChanged,
                            };
                            let _ = event_tx.try_send(ev);
                        }
                    }
                }
            });

            Ok(())
        }

        #[cfg(not(target_os = "android"))]
        {
            let _ = shutdown_rx;
            tracing::debug!(target: "auriya::binder", "[Host Mock] IProcessObserver registered");
            Ok(())
        }
    }
}

#[cfg(target_os = "android")]
const IPROCESS_OBSERVER_DESCRIPTOR: &str = "android.app.IProcessObserver";

// Verified against Android 14-17 IActivityManager$Stub
#[cfg(target_os = "android")]
const TRANSACTION_REGISTER_PROCESS_OBSERVER: u32 = 13;

#[cfg(target_os = "android")]
static REGISTERED_PROCESS_OBSERVER: std::sync::OnceLock<rsbinder::SIBinder> =
    std::sync::OnceLock::new();

#[cfg(target_os = "android")]
fn try_register_native_observer(event_tx: mpsc::Sender<ProcessEvent>) -> bool {
    let Some(am) = rsbinder::hub::check_service("activity") else {
        return false;
    };
    let Some(proxy) = am.as_proxy() else {
        return false;
    };

    let api = crate::platform::common::info::props::get_system_property("ro.build.version.sdk")
        .and_then(|s| s.parse::<u32>().ok())
        .unwrap_or(34);

    let stub = ProcessObserverStub {
        event_tx,
        has_process_started: api >= 34,
    };
    let binder = rsbinder::Binder::new(stub);
    let sibinder = rsbinder::Interface::as_binder(&binder);

    let Ok(mut data) = proxy.prepare_transact(true) else {
        return false;
    };
    if data.write(&sibinder).is_err() {
        return false;
    }

    let Ok(reply_opt) = proxy.submit_transact(TRANSACTION_REGISTER_PROCESS_OBSERVER, &data, 0)
    else {
        return false;
    };
    if let Some(mut rep) = reply_opt
        && rep.read_i32().unwrap_or(-1) != 0
    {
        return false;
    }

    let _ = REGISTERED_PROCESS_OBSERVER.set(sibinder);
    true
}

#[cfg(target_os = "android")]
struct ProcessObserverStub {
    event_tx: mpsc::Sender<ProcessEvent>,
    /// Android 14+ (SDK 34+) inserted `onProcessStarted` at code 1, shifting
    /// `onForegroundActivitiesChanged` to 2, `onForegroundServicesChanged` to 3, `onProcessDied` to 4.
    has_process_started: bool,
}

#[cfg(target_os = "android")]
impl rsbinder::Remotable for ProcessObserverStub {
    fn descriptor() -> &'static str {
        IPROCESS_OBSERVER_DESCRIPTOR
    }

    fn on_transact(
        &self,
        code: rsbinder::TransactionCode,
        reader: &mut rsbinder::Parcel,
        _reply: &mut rsbinder::Parcel,
    ) -> rsbinder::Result<()> {
        let (fg_act_code, fg_svc_code, died_code) = if self.has_process_started {
            (2, 3, 4)
        } else {
            (1, 2, 3)
        };

        if code == fg_act_code {
            let pid = reader.read_i32()?;
            let uid = reader.read_i32()?;
            let foreground = reader.read_bool()?;
            let ev = ProcessEvent {
                pid,
                uid,
                pkg: None,
                foreground,
                event_type: ProcessEventType::ForegroundActivitiesChanged,
            };
            let _ = self.event_tx.try_send(ev);
            return Ok(());
        }

        if code == fg_svc_code {
            let pid = reader.read_i32()?;
            let uid = reader.read_i32()?;
            let service_types = reader.read_i32().unwrap_or(0);
            let ev = ProcessEvent {
                pid,
                uid,
                pkg: None,
                foreground: service_types != 0,
                event_type: ProcessEventType::ForegroundServicesChanged,
            };
            let _ = self.event_tx.try_send(ev);
            return Ok(());
        }

        if code == died_code {
            let pid = reader.read_i32()?;
            let uid = reader.read_i32()?;
            let ev = ProcessEvent {
                pid,
                uid,
                pkg: None,
                foreground: false,
                event_type: ProcessEventType::ProcessDied,
            };
            let _ = self.event_tx.try_send(ev);
            return Ok(());
        }

        // Ignore onProcessStarted (code 1 on SDK 34+) without failing the transaction;
        // return UnknownTransaction for protocol codes like INTERFACE_TRANSACTION so
        // rsbinder::dispatch_common answers them properly.
        if self.has_process_started && code == 1 {
            return Ok(());
        }
        Err(rsbinder::StatusCode::UnknownTransaction)
    }

    fn on_dump(&self, _writer: &mut dyn std::io::Write, _args: &[String]) -> rsbinder::Result<()> {
        Ok(())
    }
}
