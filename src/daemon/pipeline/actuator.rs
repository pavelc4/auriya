//! Ordered asynchronous hardware/Binder actuator worker.
//!
//! Offloads blocking Binder IPC and subshell fallback calls off Tokio's 2 worker threads
//! onto a single dedicated OS thread so commands execute strictly FIFO (preventing
//! enter-game vs exit-game races) without stalling IPC or event handling.

use crate::platform::binder::{DndMode, GameMode, PowerMode};
use tokio::sync::mpsc;

/// Asynchronous command dispatched in FIFO order to the dedicated blocking actuator thread.
#[derive(Debug)]
pub enum ActuatorCmd {
    ApplyDnd(DndMode),
    ApplyRefreshRate(u32),
    SetWifiLowLatency(bool),
    SetStatusbarLock(bool),
    SetHighTouchPolling(bool),
    SetPowerMode(PowerMode, bool),
    SetGameMode {
        pkg: String,
        mode: GameMode,
        user_id: i32,
        fps_cap: Option<u32>,
    },
    EndGame {
        pkg: String,
        user_id: i32,
    },
    DrainGameSession {
        done: tokio::sync::oneshot::Sender<bool>,
    },
    SilenceVibrator,
    FreezeRotation {
        display_id: i32,
        rotation: i32,
    },
    ThawRotation {
        display_id: i32,
    },
    ShowToast(String),
    BroadcastIntent {
        action: String,
        extras: Vec<(String, String)>,
    },
}

/// Handle for submitting non-blocking ordered actuator commands.
#[derive(Clone)]
pub struct ActuatorWorker {
    tx: mpsc::Sender<ActuatorCmd>,
}

impl ActuatorWorker {
    /// Spawn a dedicated blocking worker thread draining commands strictly in order.
    pub fn spawn() -> Self {
        let (tx, mut rx) = mpsc::channel::<ActuatorCmd>(64);
        let _ = std::thread::Builder::new()
            .name("auriya-actuator".to_string())
            .spawn(move || {
                let mut fps_session = None;
                while let Some(cmd) = rx.blocking_recv() {
                    execute_cmd(cmd, &mut fps_session);
                }
                restore_fps_session(&mut fps_session);
                tracing::debug!(target: "auriya::daemon", "Actuator worker stopped cleanly");
            });
        Self { tx }
    }

    /// Enqueue a command without blocking the Tokio worker thread.
    pub fn send(&self, cmd: ActuatorCmd) {
        if let Err(e) = self.tx.try_send(cmd) {
            tracing::warn!(
                target: "auriya::daemon",
                "Actuator queue saturated or closed, dropping command: {:?}",
                e
            );
        }
    }

    pub async fn drain_game_session(&self) {
        let (done, completed) = tokio::sync::oneshot::channel();
        let drain = async {
            self.tx
                .send(ActuatorCmd::DrainGameSession { done })
                .await
                .ok()?;
            completed.await.ok()
        };
        if !matches!(
            tokio::time::timeout(std::time::Duration::from_secs(5), drain).await,
            Ok(Some(true))
        ) {
            tracing::warn!(target: "auriya::binder", "GameManager session restoration did not finish before shutdown");
        }
    }

    pub async fn send_game(&self, cmd: ActuatorCmd) {
        if self.tx.send(cmd).await.is_err() {
            tracing::warn!(target: "auriya::binder", "Actuator worker closed before GameManager command was queued");
        }
    }
}

fn restore_fps_session(session: &mut Option<crate::platform::binder::GameFpsSession>) -> bool {
    if let Some(active) = session.as_ref()
        && let Err(error) = active.restore()
    {
        tracing::warn!(target: "auriya::binder", "Failed to restore GameManager FPS for {}: {error:#}", active.package);
        return false;
    }
    *session = None;
    true
}

fn execute_cmd(
    cmd: ActuatorCmd,
    fps_session: &mut Option<crate::platform::binder::GameFpsSession>,
) {
    crate::core::logger::diag().set_in_flight_job(crate::daemon::diag::watchdog::JOB_ACTUATOR);
    struct WorkerGuard;
    impl Drop for WorkerGuard {
        fn drop(&mut self) {
            crate::core::logger::diag().set_in_flight_job(crate::daemon::diag::watchdog::JOB_IDLE);
        }
    }
    let _guard = WorkerGuard;

    match cmd {
        ActuatorCmd::ApplyDnd(mode) => {
            if let Err(e) = crate::platform::binder::apply_dnd(mode) {
                tracing::warn!(target: "auriya::binder", "Failed to apply DnD {:?}: {}", mode, e);
                crate::daemon::diag::emit_apply_error(
                    "binder.dnd",
                    &format!("apply_dnd({mode:?})"),
                    &format!("{e:#}"),
                    None,
                );
            }
        }
        ActuatorCmd::ApplyRefreshRate(hz) => {
            if let Err(e) = crate::platform::binder::apply_refresh_rate(hz) {
                tracing::error!(
                    target: "auriya::binder",
                    "Failed to apply refresh rate {hz}Hz: {}",
                    e
                );
                crate::daemon::diag::emit_apply_error(
                    "binder.display",
                    &format!("apply_refresh_rate({hz})"),
                    &format!("{e:#}"),
                    None,
                );
            }
        }
        ActuatorCmd::SetWifiLowLatency(enable) => {
            let _ = crate::platform::binder::set_wifi_low_latency_lock(enable);
        }
        ActuatorCmd::SetStatusbarLock(lock) => {
            let _ = crate::platform::binder::set_statusbar_lock(lock);
        }
        ActuatorCmd::SetHighTouchPolling(enable) => {
            let _ = crate::platform::binder::set_high_touch_polling_rate(enable);
        }
        ActuatorCmd::SetPowerMode(mode, enable) => {
            let _ = crate::platform::binder::set_power_mode(mode, enable);
        }
        ActuatorCmd::SetGameMode {
            pkg,
            mode,
            user_id,
            fps_cap,
        } => {
            if fps_session
                .as_ref()
                .is_some_and(|s| s.package != pkg || s.user_id != user_id || fps_cap.is_none())
                && !restore_fps_session(fps_session)
            {
                return;
            }
            if let Some(fps) = fps_cap {
                let result = (|| -> anyhow::Result<()> {
                    if fps_session.is_none() {
                        *fps_session = Some(crate::platform::binder::GameFpsSession::capture(
                            &pkg, user_id,
                        )?);
                    }
                    fps_session
                        .as_ref()
                        .expect("captured game session")
                        .apply(fps)
                })();
                if let Err(error) = result {
                    tracing::warn!(target: "auriya::binder", "Native FPS cap for {pkg} failed: {error:#}");
                    restore_fps_session(fps_session);
                }
            } else if let Err(e) = crate::platform::binder::set_game_mode(&pkg, mode, user_id) {
                tracing::debug!(
                    target: "auriya::binder",
                    "IGameManagerService set_game_mode({pkg}, {mode:?}) skipped: {e}"
                );
            }
        }
        ActuatorCmd::EndGame { pkg, user_id } => {
            if fps_session
                .as_ref()
                .is_some_and(|s| s.package == pkg && s.user_id == user_id)
            {
                restore_fps_session(fps_session);
            } else if let Err(error) =
                crate::platform::binder::set_game_mode(&pkg, GameMode::Standard, user_id)
            {
                tracing::debug!(target: "auriya::binder", "GameManager exit for {pkg} failed: {error:#}");
            }
        }
        ActuatorCmd::DrainGameSession { done } => {
            let restored = restore_fps_session(fps_session);
            let _ = done.send(restored);
        }
        ActuatorCmd::SilenceVibrator => {
            let _ = crate::platform::binder::silence_vibrator();
        }
        ActuatorCmd::FreezeRotation {
            display_id,
            rotation,
        } => {
            let _ = crate::platform::binder::freeze_display_rotation(display_id, rotation);
        }
        ActuatorCmd::ThawRotation { display_id } => {
            let _ = crate::platform::binder::thaw_display_rotation(display_id);
        }
        ActuatorCmd::ShowToast(msg) => {
            let _ = crate::platform::binder::show_toast(&msg);
        }
        ActuatorCmd::BroadcastIntent { action, extras } => {
            let pairs: Vec<(&str, &str)> = extras
                .iter()
                .map(|(k, v)| (k.as_str(), v.as_str()))
                .collect();
            if let Err(e) = crate::platform::binder::broadcast_intent(&action, &pairs) {
                tracing::debug!(
                    target: "auriya::daemon",
                    "Failed to broadcast intent via Binder: {:?}",
                    e
                );
            }
        }
    }
}
