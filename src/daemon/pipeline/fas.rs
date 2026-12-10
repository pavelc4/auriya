use crate::core::config::gamelist::GameList;
use crate::core::profile::{self, ProfileMode};
use crate::core::scaling::ScalingAction;
use crate::daemon::engine::Daemon;
use anyhow::Result;
use std::sync::Arc;
use tracing::{debug, error, warn};

impl Daemon {
    pub(crate) async fn run_fas_pipeline(
        &mut self,
        pkg: &str,
        pids: &[i32],
        gamelist: &GameList,
    ) -> Result<()> {
        let primary_pid = pids.first().copied();
        if primary_pid.is_some() && (self.last.pid != primary_pid || self.pid_tracker.is_none()) {
            self.set_pid(primary_pid);
        }
        let Some(fas_arc) = self.fas_controller.as_ref().map(Arc::clone) else {
            return Ok(());
        };
        let game_cfg = gamelist.find(pkg);
        let gov_from_cfg = game_cfg
            .filter(|c| !c.cpu_governor.is_empty())
            .map(|c| c.cpu_governor.as_str());
        let default_gov;
        let governor = match gov_from_cfg {
            Some(g) => g,
            None => {
                default_gov = self
                    .balance_governor
                    .read()
                    .ok()
                    .as_deref()
                    .map(String::from)
                    .unwrap_or_else(|| "schedutil".to_string());
                &default_gov
            }
        };
        let global_dnd = self
            ._shared_settings
            .read()
            .map(|s| s.dnd.default_enable)
            .unwrap_or(true);
        let is_game = self.cached_whitelist.contains(pkg);
        let enable_dnd = is_game && global_dnd && game_cfg.map(|c| c.enable_dnd).unwrap_or(true);

        let is_floating = self.status_cache.is_floating();
        let configured_fps = game_cfg.and_then(|c| c.target_fps.as_ref());

        match (is_floating, configured_fps) {
            (true, _) => {
                if self.last_fps_config.as_deref() != Some("floating_30") {
                    let mut f = fas_arc.lock().await;
                    f.set_target_fps_config(crate::core::fas::buffer::TargetFps::Single(30));
                    self.last_fps_config = Some("floating_30".to_string());
                    debug!(target: "auriya::fas", "Floating/freeform window detected for {}, capping FAS to 30 FPS", pkg);
                }
            }
            (false, Some(fps_cfg)) => {
                let buf_cfg = fps_cfg.to_buffer_config();
                let mut fps_key = String::new();
                for (i, v) in buf_cfg.as_slice().iter().enumerate() {
                    use std::fmt::Write;
                    if i > 0 {
                        fps_key.push(',');
                    }
                    let _ = write!(fps_key, "{v}");
                }
                if self.last_fps_config.as_deref() != Some(&fps_key) {
                    let mut f = fas_arc.lock().await;
                    f.set_target_fps_config(buf_cfg);
                    self.last_fps_config = Some(fps_key);
                }
            }
            (false, None) => {
                let supported_rates = self.supported_rates_cached();
                let max_allowed_hz = self.applied_refresh_rate.unwrap_or(0);
                let effective_rates = if max_allowed_hz > 0 {
                    supported_rates
                        .into_iter()
                        .filter(|&r| r <= max_allowed_hz)
                        .collect()
                } else {
                    supported_rates
                };
                let effective_rates = match effective_rates.as_slice() {
                    [] => vec![60],
                    _ => effective_rates,
                };
                let auto_key = format!("auto_multi_{:?}", effective_rates);
                if self.last_fps_config.as_deref() != Some(&auto_key) {
                    let mut f = fas_arc.lock().await;
                    f.set_target_fps_config(crate::core::fas::buffer::TargetFps::Array(
                        effective_rates,
                    ));
                    self.last_fps_config = Some(auto_key);
                }
            }
        }

        let active_default = self.default_mode();
        let current_profile = self.last.profile_mode.unwrap_or(active_default);
        let tuning = self
            ._shared_settings
            .read()
            .ok()
            .map(|s| crate::core::fas::FasTuning::for_mode(&s, current_profile));
        if let Some(tuning) = tuning {
            let mut f = fas_arc.lock().await;
            f.set_tuning(tuning);
        }

        let primary_pid = match self.last.pid {
            Some(p) if crate::platform::common::procfs::verify_pid_package(p, pkg) => Some(p),
            _ => pids.first().copied(),
        };
        match (
            crate::core::config::is_tamper_sensitive(pkg),
            pids.is_empty(),
            primary_pid,
        ) {
            (true, _, _) => self.ebpf_detach_all().await,
            (false, false, _) => self.sync_ebpf_pids(pids).await,
            (false, true, Some(ref pid)) => self.sync_ebpf_pids(std::slice::from_ref(pid)).await,
            (false, true, None) => {}
        }
        if let Some(ref pid) = primary_pid {
            self.set_pid(Some(*pid));
        }

        if self.cached_whitelist.contains(pkg) {
            self.check_vendor_clobber_throttled(pkg);
            self.check_ebpf_zero_frames(pkg);
        }

        match self
            .run_fas_tick(&fas_arc, pkg, governor, self.last.pid, enable_dnd)
            .await
        {
            Ok(_) => debug!(target: "auriya::fas", "FAS tick completed"),
            Err(e) => warn!(target: "auriya::fas", "FAS tick error: {:?}", e),
        }
        Ok(())
    }

    pub(crate) async fn run_fas_tick(
        &mut self,
        fas: &Arc<tokio::sync::Mutex<crate::core::fas::FasController>>,
        pkg: &str,
        game_governor: &str,
        pid: Option<i32>,
        enable_dnd: bool,
    ) -> Result<bool> {
        let fallback_fps = self.fps_meter.read().map(|r| r.fps);
        let action = {
            let mut fas_guard = fas.lock().await;
            fas_guard.set_package(pkg, pid);
            fas_guard.tick(fallback_fps).await?
        };

        tracing::trace!(
            target: "auriya::fas",
            "FAS evaluation: pkg={} pid={:?} fallback_fps={:?} -> action={:?}",
            pkg,
            pid,
            fallback_fps,
            action
        );

        let pid_opt = self.last.pid;
        if let Some((_, ref session)) = self.adpf_session {
            use crate::platform::binder::SessionHint;
            let hint = match action {
                ScalingAction::BoostGpu => Some(SessionHint::GpuLoadUp),
                ScalingAction::BoostCpu | ScalingAction::BoostBalanced => {
                    Some(SessionHint::CpuLoadUp)
                }
                ScalingAction::Reduce => Some(SessionHint::CpuLoadDown),
                ScalingAction::Maintain => None,
            };
            if let Some(h) = hint {
                let _ = session.send_hint(h);
            }
        }
        match action {
            ScalingAction::BoostGpu => {
                self.apply_boost_if_needed("BOOST_GPU", profile::apply_gpu_boost)
            }
            ScalingAction::BoostCpu => self.apply_boost_if_needed("BOOST_CPU", || {
                profile::apply_cpu_boost(game_governor, pid_opt)
            }),
            ScalingAction::BoostBalanced => self.apply_boost_if_needed("BOOST_BAL", || {
                profile::apply_performance_with_config(game_governor, enable_dnd, None)
            }),
            ScalingAction::Maintain => {
                debug!(target: "auriya::fas", "FAS decision: MAINTAIN → no change");
                Ok(true)
            }
            ScalingAction::Reduce => self.apply_reduce_to_default(game_governor, enable_dnd),
        }
    }

    fn apply_boost_if_needed<F>(&mut self, label: &str, apply_fn: F) -> Result<bool>
    where
        F: FnOnce() -> Result<()>,
    {
        if self.last.profile_mode != Some(ProfileMode::Performance) {
            debug!(target: "auriya::fas", "FAS decision: {label} → applying boost");
            if let Err(e) = apply_fn() {
                error!(target: "auriya::fas", ?e, "Failed to apply {label}");
            }
            self.last.profile_mode = Some(ProfileMode::Performance);
        } else {
            debug!(target: "auriya::fas", "FAS decision: {label} → already boosted, skip");
        }
        Ok(true)
    }

    fn apply_reduce_to_default(&mut self, game_governor: &str, enable_dnd: bool) -> Result<bool> {
        let active_default = self.default_mode();
        if self.last.profile_mode != Some(active_default) {
            let res = match active_default {
                ProfileMode::Performance | ProfileMode::Fast => {
                    profile::apply_performance_with_config(game_governor, enable_dnd, None)
                }
                ProfileMode::Balance => profile::apply_balance_with_dnd(game_governor, enable_dnd),
                ProfileMode::Powersave => profile::apply_powersave_with_dnd(enable_dnd),
            };

            if let Err(e) = res {
                error!(target: "auriya::fas", ?e, "FAS decision: REDUCE → failed to apply {:?}", active_default);
            } else {
                debug!(target: "auriya::fas", "FAS decision: REDUCE → applying {:?}", active_default);
                self.last.profile_mode = Some(active_default);
            }
        } else {
            debug!(target: "auriya::fas", "FAS decision: REDUCE → already {:?}, skip", active_default);
        }
        Ok(true)
    }
}
