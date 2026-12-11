use super::status_file::STATUS_FILE;
use super::{Daemon, ReloadHandle};
use crate::daemon::model::config::DaemonConfig;
use crate::daemon::model::event::{self, DaemonEvent};
use crate::daemon::watcher::{start_config_watcher, start_module_update_watcher};
use crate::platform::vendor::{detect, mtk};
use anyhow::Result;
use std::path::PathBuf;
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::watch;
use tokio::{signal, time};
use tracing::{debug, error, info};

pub const INGAME_INTERVAL_MS: u64 = 500;
pub const SCREEN_OFF_INTERVAL_MS: u64 = 2000;

pub async fn run_with_config_and_logger(cfg: DaemonConfig, reload: ReloadHandle) -> Result<()> {
    run_with_config(cfg, reload).await
}

pub async fn run_with_config(cfg: DaemonConfig, filter_handle: ReloadHandle) -> Result<()> {
    let supported_modes = match crate::platform::display::get_app_supported_modes().await {
        Ok(modes) => {
            debug!(target: "auriya::daemon", "Cached {} supported display modes", modes.len());
            Arc::new(modes)
        }
        Err(e) => {
            error!(target: "auriya::daemon", "Failed to cache supported modes: {}", e);
            Arc::new(Vec::new())
        }
    };

    let status_path = PathBuf::from(STATUS_FILE);
    let (status_cache, mut status_rx) = if status_path.exists() {
        crate::core::system_status::watcher::start_status_watcher(status_path)?
    } else {
        (
            crate::core::system_status::SystemStatusCache::new(),
            tokio::sync::mpsc::channel(1).1,
        )
    };

    let (shutdown_tx, shutdown_rx) = watch::channel(false);

    let (proc_tx, mut proc_rx) = tokio::sync::mpsc::channel(32);
    let observer = crate::platform::binder::ProcessObserver::new(proc_tx.clone());
    if let Err(e) = observer.register_with_shutdown(shutdown_rx.clone()) {
        tracing::debug!(target: "auriya::binder", "ProcessObserver registration deferred: {:?}", e);
    }

    let mut thermal_rx = crate::platform::binder::start_thermal_hal_watcher();
    let mut display_rx = crate::platform::binder::start_display_event_watcher();

    let binder_died_notify = Arc::new(tokio::sync::Notify::new());
    for svc in ["activity", "SurfaceFlingerAIDL"] {
        let notify = Arc::clone(&binder_died_notify);
        crate::platform::binder::watch_service_death(svc, move |dead_svc| {
            tracing::warn!(
                target: "auriya::binder",
                "Binder service died ({dead_svc}); scheduling callback re-registration"
            );
            notify.notify_one();
        });
    }

    tokio::task::spawn_blocking(|| {
        for check in crate::platform::binder::verify_service_descriptors() {
            if check.available && !check.matches {
                let detail = format!(
                    "expected={}, actual={:?}, err={:?}",
                    check.expected, check.actual, check.error
                );
                tracing::warn!(
                    target: "auriya::binder",
                    "Descriptor mismatch for {}: {}",
                    check.service,
                    detail
                );
                crate::daemon::diag::emit_binder_tx_mismatch(check.service, &detail);
            }
        }
    });

    let _watchdog = crate::daemon::diag::DaemonWatchdog::spawn();

    let (event_tx, mut event_rx) = event::channel();

    let mut daemon = Daemon::new(cfg, supported_modes, status_cache, event_tx)?;

    if detect::is_mediatek() {
        debug!(target: "auriya::daemon", "MTK device detected, applying PPM fix...");
        tokio::task::spawn_blocking(mtk::fix_mediatek_ppm)
            .await
            .ok();
        debug!(target: "auriya::daemon", "MTK PPM fix applied");
    }

    daemon
        .init_ipc_with_shutdown(filter_handle, shutdown_rx.clone())
        .await;

    tokio::time::sleep(time::Duration::from_millis(200)).await;
    debug!(target: "auriya::daemon", "IPC socket ready at /dev/socket/auriya.sock");

    let mut watch_rx = start_config_watcher(Arc::clone(&daemon.shared_gamelist));

    start_module_update_watcher(daemon.event_tx.clone());

    debug!(
        target: "auriya::daemon",
        "Tick loop started (adaptive: {}ms idle, {}ms gaming, thermal_hal={}, display_cb={})",
        daemon.normal_interval_ms,
        INGAME_INTERVAL_MS,
        thermal_rx.is_some(),
        display_rx.is_some(),
    );

    let mut sigterm =
        tokio::signal::unix::signal(tokio::signal::unix::SignalKind::terminate()).ok();

    daemon.tick().await;

    loop {
        let sleep_ms = match (daemon.is_suspended(), daemon.is_in_game_session()) {
            (true, _) => SCREEN_OFF_INTERVAL_MS,
            (false, true) => INGAME_INTERVAL_MS,
            (false, false) => daemon.normal_interval_ms,
        };

        tokio::select! {
            biased;
            _ = signal::ctrl_c() => {
                info!(target: "auriya::daemon", "Daemon | Received Ctrl-C, shutting down");
                let _ = shutdown_tx.send(true);
                daemon.shutdown_cleanup().await;
                break;
            }
            _ = async {
                match sigterm.as_mut() {
                    Some(s) => { s.recv().await; }
                    None => { std::future::pending::<()>().await; }
                }
            } => {
                info!(target: "auriya::daemon", "Daemon | Received SIGTERM, shutting down");
                let _ = shutdown_tx.send(true);
                daemon.shutdown_cleanup().await;
                break;
            }
            Some(ev) = event_rx.recv() => {
                match ev {
                    DaemonEvent::PidExited(pid) => {
                        debug!(target: "auriya::daemon", "Tracked PID {} exited, triggering instant tick", pid);
                        daemon.tick().await;
                    }
                    DaemonEvent::ForegroundChanged { pid, uid, foreground } => {
                        if foreground {
                            let pkg_opt = tokio::task::spawn_blocking(move || {
                                crate::platform::common::procfs::get_process_package(pid)
                            })
                            .await
                            .ok()
                            .flatten();
                            if let Some(pkg) = pkg_opt {
                                daemon.status_cache.store(crate::core::status::SystemStatus {
                                    focused_app: Some(pkg),
                                    focused_pid: Some(pid),
                                    focused_uid: Some(uid),
                                    screen_awake: Some(true),
                                    battery_saver: None,
                                    zen_mode: None,
                                    is_floating: None,
                                });
                            }
                        }
                        daemon.tick().await;
                    }
                    DaemonEvent::ModuleUpdate => {
                        info!(target: "auriya::daemon", "Daemon | Module update staged, stopping gracefully");
                        let _ = shutdown_tx.send(true);
                        daemon.shutdown_cleanup().await;
                        break;
                    }
                }
            }
            Some(p_ev) = proc_rx.recv() => {
                match p_ev.event_type {
                    crate::platform::binder::ProcessEventType::ForegroundActivitiesChanged => {
                        let last_pid = daemon.last.pid;
                        let resolved = tokio::task::spawn_blocking(move || {
                            if p_ev.foreground {
                                let pkg = p_ev
                                    .pkg
                                    .or_else(|| {
                                        (p_ev.pid > 0).then(|| {
                                            crate::platform::common::procfs::get_process_package(p_ev.pid)
                                        })?
                                    })
                                    .filter(|p| {
                                        !crate::platform::common::procfs::is_ignorable_system_proc(p)
                                    })
                                    .or_else(|| {
                                        crate::platform::common::procfs::query_current_foreground()
                                            .map(|(p, _)| p)
                                    });
                                pkg.map(|pkg| {
                                    let pid = if p_ev.pid > 0 {
                                        Some(p_ev.pid)
                                    } else {
                                        crate::platform::common::procfs::find_pid_by_package(&pkg)
                                    };
                                    (pkg, pid, Some(p_ev.uid))
                                })
                            } else if last_pid == Some(p_ev.pid) {
                                crate::platform::common::procfs::query_current_foreground()
                                    .map(|(pkg, pid)| (pkg, pid, None))
                            } else {
                                None
                            }
                        })
                        .await
                        .ok()
                        .flatten();

                        if let Some((pkg, pid, uid)) = resolved {
                            daemon.status_cache.store(crate::core::status::SystemStatus {
                                focused_app: Some(pkg),
                                focused_pid: pid,
                                focused_uid: uid,
                                screen_awake: Some(true),
                                battery_saver: None,
                                zen_mode: None,
                                is_floating: None,
                            });
                        }
                        daemon.tick().await;
                    }
                    crate::platform::binder::ProcessEventType::ProcessDied
                        if daemon.last.pid == Some(p_ev.pid) =>
                    {
                        debug!(target: "auriya::daemon", "Observed dead PID {}, triggering instant tick", p_ev.pid);
                        daemon.tick().await;
                    }
                    _ => {}
                }
            }
            Ok(()) = async {
                match display_rx.as_mut() {
                    Some(rx) => rx.changed().await,
                    None => std::future::pending().await,
                }
            } => {
                debug!(target: "auriya::display", "DisplayManager event received, refreshing power/display state");
                daemon.status_cache.invalidate_power_cache();
                daemon.tick().await;
            }
            Ok(()) = async {
                match thermal_rx.as_mut() {
                    Some(rx) => rx.changed().await,
                    None => std::future::pending().await,
                }
            } => {
                if daemon.is_in_game_session() {
                    debug!(target: "auriya::thermal", "Thermal HAL push event received during game session");
                    daemon.tick().await;
                }
            }
            Some(msg) = watch_rx.recv() => {
                if msg == "settings" {
                    daemon.reload_settings();
                    daemon.tick().await;
                } else {
                    daemon.rebuild_whitelist();
                    debug!(target: "auriya::daemon", "Gamelist reload notification received, triggering instant tick");
                    daemon.tick().await;
                }
            }
            Some(_) = status_rx.recv() => {
                debug!(target: "auriya::daemon", "Status update received, triggering instant tick");
                daemon.tick().await;
            }
            _ = binder_died_notify.notified() => {
                // Wait briefly for system_server / SurfaceFlinger restart, then offload blocking Binder setup.
                tokio::time::sleep(Duration::from_millis(500)).await;
                let obs_tx = proc_tx.clone();
                let sd_rx = shutdown_rx.clone();
                let notify_clone = Arc::clone(&binder_died_notify);
                let sf_handle = tokio::task::spawn_blocking(move || {
                    crate::daemon::diag::emit_binder_server_died("system_server/SurfaceFlinger");
                    let sf = crate::platform::binder::SurfaceFlingerFpsHandle::register(-1);
                    let obs = crate::platform::binder::ProcessObserver::new(obs_tx);
                    let _ = obs.register_with_shutdown(sd_rx);
                    for svc in ["activity", "SurfaceFlingerAIDL"] {
                        let n = Arc::clone(&notify_clone);
                        crate::platform::binder::watch_service_death(svc, move |_dead_svc| {
                            n.notify_one();
                        });
                    }
                    sf
                })
                .await
                .ok()
                .flatten();
                if sf_handle.is_some() {
                    daemon._sf_fps_handle = sf_handle;
                }
                daemon.tick().await;
            }
            _ = time::sleep(Duration::from_millis(sleep_ms)) => {
                daemon.tick().await;
            }
        }
    }
    info!(target: "auriya::daemon", "Daemon | Stopped");
    Ok(())
}
