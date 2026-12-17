use super::actuator::ActuatorCmd;
use super::{PipelineDecision, PipelineInput};
use crate::core::config::gamelist::GameList;
use crate::core::profile::{self, ProfileMode};
use crate::daemon::engine::{Daemon, bump_log, should_log_change};
use crate::platform::binder::{DndMode, GameMode, PowerHintSession, PowerMode};
use anyhow::Result;
use tracing::{debug, error, warn};

impl Daemon {
    /// Apply phase: execute the decided state changes and hardware configurations.
    pub async fn apply(
        &mut self,
        decision: PipelineDecision<'_>,
        input: &PipelineInput,
        gamelist: &GameList,
    ) -> Result<()> {
        let primary_pid = input.package_pids.first().copied().or(input.focused_pid);
        match decision {
            PipelineDecision::Powersave => self.apply_powersave_state(input, primary_pid).await,
            PipelineDecision::NoForeground => self.handle_no_foreground().await,
            PipelineDecision::NonWhitelisted {
                pkg,
                pid,
                pids,
                reason,
            } => self.apply_balance_and_clear(pkg, pid, pids, reason).await,
            PipelineDecision::SameAppFas { pkg, pids } => {
                self.run_fas_pipeline(pkg, pids, gamelist).await
            }
            PipelineDecision::SameAppMonitor { pkg } => {
                self.monitor_app_frames(pkg, primary_pid).await
            }
            PipelineDecision::EnterGame { pkg, pid, pids } => {
                self.apply_enter_game(pkg, pid, pids, gamelist).await
            }
        }
    }

    async fn apply_powersave_state(
        &mut self,
        input: &PipelineInput,
        primary_pid: Option<i32>,
    ) -> Result<()> {
        let (screen_awake, battery_saver) = self.status_cache.power_state();
        let target = ProfileMode::Powersave;
        let entering_powersave = self.last.profile_mode != Some(target);
        if entering_powersave {
            if let Err(e) = profile::apply_powersave() {
                error!(target: "auriya::profile", ?e, "Failed to apply POWERSAVE");
            } else {
                debug!(target: "auriya::daemon", "Applied POWERSAVE (screen: {}, saver: {})", screen_awake, battery_saver);
                self.last.profile_mode = Some(target);
                self.last.governor = None;
            }
        }
        self.apply_ceiling_for_state(Some(crate::platform::cpu::ceiling::CeilingLevel::Low), None);
        self.ebpf_detach_all().await;
        if let Some(mut f) = self
            .fas_controller
            .as_ref()
            .and_then(|fas| fas.try_lock().ok())
        {
            f.reset();
        }
        self.last_fps_config = None;
        self.last_fas_tuning_mode = None;
        self.fps_meter.clear();
        self.invalidate_tick_fps();
        // Drop the active pidfd watcher while suspended, but keep last.pkg and last.pid
        // synchronized with the observed foreground process so `get-pid` never reports
        // `PKG=<app> PID=None` for a live process.
        self.pid_tracker = None;
        if let Some(pkg) = input.foreground_pkg.as_deref() {
            self.set_last_pkg(pkg);
            if primary_pid.is_some() {
                self.last.pid = primary_pid;
            }
        }
        if should_emit_exit_before_powersave(self.last.screen_awake) {
            self.emit_game_exit_if_needed();
        }
        self.clear_game_binder_sessions().await;
        if entering_powersave {
            self.sync_dnd(DndMode::All);
            self.actuator.send(ActuatorCmd::SetWifiLowLatency(false));
            self.actuator.send(ActuatorCmd::SetStatusbarLock(false));
            self.sync_touch_boost(false);
            self.sync_rotation(false);
            if self.applied_refresh_rate != Some(60) && self.apply_refresh_rate(60) {
                self.applied_refresh_rate = Some(60);
            }
            self.actuator.send(ActuatorCmd::SetPowerMode(
                PowerMode::ExpensiveRendering,
                false,
            ));
            self.actuator.send(ActuatorCmd::SetPowerMode(
                PowerMode::SustainedPerformance,
                false,
            ));
            self.actuator
                .send(ActuatorCmd::SetPowerMode(PowerMode::DeviceIdle, true));
        }
        self.last.screen_awake = Some(screen_awake);
        self.last.battery_saver = Some(battery_saver);
        Ok(())
    }

    /// Update `self.last.pkg` in place, reusing the existing heap allocation when possible.
    fn set_last_pkg(&mut self, pkg: &str) {
        match self.last.pkg.as_mut() {
            Some(existing) if existing == pkg => {}
            Some(existing) => {
                existing.clear();
                existing.push_str(pkg);
            }
            None => self.last.pkg = Some(pkg.to_owned()),
        }
    }

    fn apply_default_profile(&mut self, reason: &str) {
        let active_default = self.default_mode();
        let default_gov = self
            .balance_governor
            .read()
            .ok()
            .map(|s| s.as_str().to_owned())
            .unwrap_or_else(|| "schedutil".to_owned());
        let desired_gov =
            (active_default != ProfileMode::Powersave).then_some(default_gov.as_str());
        if self.last.profile_mode != Some(active_default)
            || (desired_gov.is_some() && self.last.governor.as_deref() != desired_gov)
        {
            let res = match active_default {
                ProfileMode::Performance => profile::apply_performance(&default_gov),
                ProfileMode::Fast => profile::apply_fast(&default_gov),
                ProfileMode::Balance => profile::apply_balance(&default_gov),
                ProfileMode::Powersave => profile::apply_powersave(),
            };

            if let Err(e) = res {
                error!(target: "auriya::profile", ?e, "Failed to apply {:?}", active_default);
            } else {
                debug!(
                    target: "auriya::daemon",
                    "Applied {:?} ({}, governor: {})",
                    active_default,
                    reason,
                    default_gov
                );
                self.last.profile_mode = Some(active_default);
                self.last.governor =
                    (active_default != ProfileMode::Powersave).then_some(default_gov);
            }
        }
    }

    async fn handle_no_foreground(&mut self) -> Result<()> {
        self.apply_default_profile("no foreground");

        self.apply_ceiling_for_state(None, None);
        self.ebpf_detach_all().await;
        if let Some(mut f) = self
            .fas_controller
            .as_ref()
            .and_then(|fas| fas.try_lock().ok())
        {
            f.reset();
        }
        self.last_fps_config = None;
        self.last_fas_tuning_mode = None;
        self.fps_meter.clear();
        self.invalidate_tick_fps();
        self.clear_game_binder_sessions().await;
        self.sync_dnd(DndMode::All);
        self.actuator.send(ActuatorCmd::SetWifiLowLatency(false));
        self.actuator.send(ActuatorCmd::SetStatusbarLock(false));
        self.sync_touch_boost(false);
        self.sync_rotation(false);
        if self.applied_refresh_rate.is_some() && self.apply_refresh_rate(0) {
            self.applied_refresh_rate = None;
        }
        self.actuator.send(ActuatorCmd::SetPowerMode(
            PowerMode::ExpensiveRendering,
            false,
        ));
        self.actuator.send(ActuatorCmd::SetPowerMode(
            PowerMode::SustainedPerformance,
            false,
        ));
        self.actuator
            .send(ActuatorCmd::SetPowerMode(PowerMode::DeviceIdle, false));
        if self.last.pkg.is_some() || self.last.pid.is_some() {
            if self.last.screen_awake != Some(false) {
                self.emit_game_exit_if_needed();
            }

            self.vendor_lock.unlock_all();

            if should_log_change(&self.last, self.log_debounce_ms) {
                debug!(target: "auriya::daemon", "No foreground app detected");
                bump_log(&mut self.last);
            }

            if self.applied_refresh_rate.is_some() {
                let last_pkg = self.last.pkg.as_deref().unwrap_or("?");
                debug!(target: "auriya::display", "Releasing game overrides for {} (no foreground)", last_pkg);
                if self.apply_refresh_rate(0) {
                    self.applied_refresh_rate = None;
                }
            }
            self.last.pkg = None;
            self.set_pid(None);
        }
        Ok(())
    }

    async fn apply_balance_and_clear(
        &mut self,
        pkg: &str,
        pid: Option<i32>,
        pids: &[i32],
        reason: &str,
    ) -> Result<()> {
        if self.last.pkg.as_deref() != Some(pkg) {
            self.clear_game_binder_sessions().await;
            self.vendor_lock.unlock_all();
            self.restore_thermal_default();
            self.last_fps_config = None;
            self.last_fas_tuning_mode = None;

            if self.applied_refresh_rate.is_some() {
                debug!(target: "auriya::display", "Releasing game overrides for {} ({})", pkg, reason);
                if self.apply_refresh_rate(0) {
                    self.applied_refresh_rate = None;
                }
            }
            self.sync_dnd(DndMode::All);
            self.actuator.send(ActuatorCmd::SetWifiLowLatency(false));
            self.actuator.send(ActuatorCmd::SetStatusbarLock(false));
            self.sync_touch_boost(false);
            self.sync_rotation(false);
            self.actuator.send(ActuatorCmd::SetPowerMode(
                PowerMode::ExpensiveRendering,
                false,
            ));
            self.actuator.send(ActuatorCmd::SetPowerMode(
                PowerMode::SustainedPerformance,
                false,
            ));
            self.actuator
                .send(ActuatorCmd::SetPowerMode(PowerMode::DeviceIdle, false));

            if self.last.screen_awake != Some(false) {
                self.emit_game_exit_if_needed();
            }

            debug!(target: "auriya::daemon", "Foreground: {} ({})", pkg, reason);
        }

        self.apply_default_profile(reason);

        self.apply_ceiling_for_state(None, None);
        let primary_pid = pids.first().copied().or(pid);
        // Never attach kernel eBPF uprobes to non-whitelisted UI/system apps:
        // frequent uprobe attach/detach invokes kernel synchronize_rcu_expedited on app switches,
        // and non-game FPS is already covered by SurfaceFlingerAIDL IFpsListener / sysfs.
        self.ebpf_detach_all().await;
        if let Some(mut f) = self
            .fas_controller
            .as_ref()
            .and_then(|fas| fas.try_lock().ok())
        {
            f.reset();
        }
        self.last_fps_config = None;
        self.set_pid(primary_pid);
        self.set_last_pkg(pkg);
        Ok(())
    }

    async fn monitor_app_frames(&mut self, _pkg: &str, focused_pid: Option<i32>) -> Result<()> {
        // Non-whitelisted apps stay on the user's configured default profile;
        // never run FAS CPU/GPU boost or setpriority(-20) on regular UI apps.
        let waking_from_powersave = self.last.profile_mode == Some(ProfileMode::Powersave);
        self.apply_default_profile("monitored app");
        if waking_from_powersave {
            self.apply_ceiling_for_state(None, None);
            if self.applied_refresh_rate == Some(60) && self.apply_refresh_rate(0) {
                self.applied_refresh_rate = None;
            }
            self.actuator
                .send(ActuatorCmd::SetPowerMode(PowerMode::DeviceIdle, false));
        }
        if focused_pid.is_some() && (self.last.pid != focused_pid || self.pid_tracker.is_none()) {
            self.set_pid(focused_pid);
        }

        let fallback_fps = self.sample_tick_fps().map(|r| r.fps);
        if let Some(fas_arc) = self.fas_controller.as_ref()
            && let Ok(mut f) = fas_arc.try_lock()
        {
            f.drain_frames_with_fallback(fallback_fps);
        }
        Ok(())
    }

    async fn apply_enter_game(
        &mut self,
        pkg: &str,
        pid: i32,
        pids: &[i32],
        gamelist: &GameList,
    ) -> Result<()> {
        let changed = self.last.pkg.as_deref() != Some(pkg) || self.last.pid != Some(pid);
        if changed && should_log_change(&self.last, self.log_debounce_ms) {
            debug!(target: "auriya::daemon", "Foreground {} PID={}", pkg, pid);
            bump_log(&mut self.last);
        }
        if self.applied_refresh_rate == Some(60) {
            debug!(target: "auriya::display", "Releasing powersave 60Hz override before game entry");
            if self.apply_refresh_rate(0) {
                self.applied_refresh_rate = None;
            }
        }
        if self.last.pkg.as_deref() != Some(pkg)
            && let Some(last_pkg) = self.last.pkg.as_deref()
            && self.applied_refresh_rate.is_some()
        {
            debug!(target: "auriya::display", "Releasing refresh-rate override for {}", last_pkg);
            if self.apply_refresh_rate(0) {
                self.applied_refresh_rate = None;
            }
        }

        let global_dnd = self
            ._shared_settings
            .read()
            .map(|s| s.dnd.default_enable)
            .unwrap_or(true);
        let game_cfg = gamelist.find(pkg);
        let enable_dnd = global_dnd && game_cfg.map(|c| c.enable_dnd).unwrap_or(true);
        let target_mode = game_cfg
            .and_then(|c| c.mode.as_deref())
            .map(|m| match m.to_lowercase().as_str() {
                "powersave" | "3" => ProfileMode::Powersave,
                "balance" | "2" => ProfileMode::Balance,
                "fast" | "fas" | "4" => ProfileMode::Fast,
                _ => ProfileMode::Performance,
            })
            .unwrap_or(ProfileMode::Performance);

        let primary_pid = match pids.first().copied() {
            Some(p) => Some(p),
            None if pid > 0 && crate::platform::common::procfs::verify_pid_package(pid, pkg) => {
                Some(pid)
            }
            _ => None,
        };

        let entering_game =
            should_treat_as_game_entry(self.last.pkg.as_deref(), pkg, self.last.screen_awake);
        if entering_game {
            let uid = self.status_cache.focused_uid().unwrap_or(0) as u32;
            let sess_hex = crate::core::logger::diag().start_session(uid);
            let sess_str = core::str::from_utf8(&sess_hex).unwrap_or("00000000");
            self.ebpf_zero_frame_since_ms = None;
            self.ebpf_zero_frame_reported_sess = None;
            self.record_focus_and_check_thrash(pkg);

            self.last_fps_config = None;
            self.last_fas_tuning_mode = None;
            self.vendor_lock.lock_all();
            self.apply_thermal_for_game(game_cfg);
            if let Some(mut f) = self
                .fas_controller
                .as_ref()
                .and_then(|fas| fas.try_lock().ok())
            {
                f.set_package(pkg, primary_pid);
                if let Some(cfg) = game_cfg {
                    let buf_cfg = cfg
                        .target_fps
                        .as_ref()
                        .map(|fps| fps.to_buffer_config())
                        .or_else(|| cfg.fps_cap.map(crate::core::fas::buffer::TargetFps::Single));
                    if let Some(mut buf_cfg) = buf_cfg {
                        if let Some(cap) = cfg.fps_cap {
                            buf_cfg.cap_at(cap);
                        }
                        f.set_target_fps_config(buf_cfg);
                    }
                }
            }

            let mode_str = match target_mode {
                ProfileMode::Performance => "Performance",
                ProfileMode::Balance => "Balance",
                ProfileMode::Powersave => "Powersave",
                ProfileMode::Fast => "FAS",
            };
            tracing::info!(
                target: "status",
                "apply.enter pkg={} pid={} mode={} user={}",
                pkg,
                primary_pid.unwrap_or(pid),
                mode_str,
                uid
            );
            let app_name = pkg.rsplit('.').next().unwrap_or(pkg);
            let msg = format!("Auriya: Applied {} Profile ({})", mode_str, app_name);
            self.enqueue_broadcast(
                "dev.auriya.app.ACTION_GAME_ENTER",
                &[
                    ("pkg", pkg),
                    ("mode", mode_str),
                    ("message", &msg),
                    ("session_id", sess_str),
                    ("daemon_version", env!("CARGO_PKG_VERSION")),
                ],
            );
            self.actuator.send(ActuatorCmd::ShowToast(msg));

            let game_mode = match target_mode {
                ProfileMode::Performance | ProfileMode::Fast => GameMode::Performance,
                ProfileMode::Powersave => GameMode::Battery,
                ProfileMode::Balance => GameMode::Standard,
            };
            let user_id = (uid / 100_000) as i32;
            if self
                .last_game_mode
                .as_ref()
                .is_some_and(|(last_pkg, last_user)| last_pkg != pkg || *last_user != user_id)
                && let Some((pkg, user_id)) = self.last_game_mode.take()
            {
                self.actuator
                    .send_game(ActuatorCmd::EndGame { pkg, user_id })
                    .await;
            }
            self.actuator
                .send_game(ActuatorCmd::SetGameMode {
                    pkg: pkg.to_owned(),
                    mode: game_mode,
                    user_id,
                    fps_cap: game_cfg.and_then(|c| c.fps_cap),
                })
                .await;
            self.last_game_mode = Some((pkg.to_owned(), user_id));
        }

        let governor = match game_cfg.filter(|c| !c.cpu_governor.is_empty()) {
            Some(c) => c.cpu_governor.to_owned(),
            None => self
                .balance_governor
                .read()
                .ok()
                .map(|s| s.as_str().to_owned())
                .unwrap_or_else(|| "schedutil".to_owned()),
        };
        let desired_gov = (target_mode != ProfileMode::Powersave).then_some(governor.as_str());
        if self.last.profile_mode != Some(target_mode)
            || (desired_gov.is_some() && self.last.governor.as_deref() != desired_gov)
        {
            let (governor, res) = tokio::task::spawn_blocking(move || {
                let res = match target_mode {
                    ProfileMode::Performance | ProfileMode::Fast => {
                        profile::apply_performance_with_config(&governor, enable_dnd, primary_pid)
                    }
                    ProfileMode::Balance => profile::apply_balance(&governor),
                    ProfileMode::Powersave => profile::apply_powersave(),
                };
                (governor, res)
            })
            .await
            .map_err(|e| anyhow::anyhow!("profile worker panicked: {e}"))?;

            if let Err(e) = res {
                error!(target: "auriya::profile", ?e, "Failed to apply {:?}", target_mode);
                crate::daemon::diag::emit_apply_error(
                    "profile",
                    &format!("apply({target_mode:?}, gov={governor}, pkg={pkg})"),
                    &format!("{e:#}"),
                    extract_os_errno(&e),
                );
            } else {
                debug!(target: "auriya::daemon", "Applied {:?} for {} (governor: {}, dnd: {})", target_mode, pkg, governor, enable_dnd);
                self.last.profile_mode = Some(target_mode);
                self.last.governor =
                    (target_mode != ProfileMode::Powersave).then(|| governor.clone());
                self.expected_game_governor = Some(governor);
            }
        }

        self.apply_ceiling_for_state(None, Some(pkg));

        let rr = game_cfg.and_then(|c| c.refresh_rate);
        let rr_changed = rr.is_some() && self.applied_refresh_rate != rr;

        if rr_changed && self.apply_refresh_rate(rr.unwrap_or(0)) {
            debug!(target: "auriya::display", "Requested refresh rate {}Hz for {}", rr.unwrap_or(0), pkg);
            self.applied_refresh_rate = rr;
        }

        match (
            crate::core::config::is_tamper_sensitive(pkg),
            pids.is_empty(),
            primary_pid,
        ) {
            (true, _, _) | (false, true, None) => self.ebpf_detach_all().await,
            (false, false, _) => self.sync_ebpf_pids(pids).await,
            (false, true, Some(p)) => self.sync_ebpf_pids(std::slice::from_ref(&p)).await,
        }
        self.sync_dnd(if enable_dnd {
            crate::platform::binder::DndMode::Priority
        } else {
            crate::platform::binder::DndMode::All
        });

        let wifi_lock = game_cfg.map(|c| c.wifi_lock).unwrap_or(true);
        let statusbar_lock = game_cfg.map(|c| c.statusbar_lock).unwrap_or(true);
        let touch_boost = game_cfg.map(|c| c.touch_boost).unwrap_or(true);
        let power_hal = game_cfg.map(|c| c.power_hal).unwrap_or(true);
        let silence_vibrator = game_cfg.map(|c| c.silence_vibrator).unwrap_or(false);
        let freeze_rotation = game_cfg.map(|c| c.freeze_rotation).unwrap_or(false);

        self.actuator
            .send(ActuatorCmd::SetWifiLowLatency(wifi_lock));
        self.actuator
            .send(ActuatorCmd::SetStatusbarLock(statusbar_lock));
        self.sync_touch_boost(touch_boost);
        if power_hal {
            self.actuator.send(ActuatorCmd::SetPowerMode(
                PowerMode::ExpensiveRendering,
                true,
            ));
            self.actuator.send(ActuatorCmd::SetPowerMode(
                PowerMode::SustainedPerformance,
                true,
            ));
            if let Some(p) = primary_pid
                && self.adpf_session.as_ref().is_none_or(|(sid, _)| *sid != p)
            {
                let target_hz = rr.unwrap_or(60).max(30) as i64;
                let target_ns = 1_000_000_000 / target_hz;
                let uid = self.status_cache.focused_uid().unwrap_or(0);
                if let Some(session) = PowerHintSession::create(p, uid, &[p], target_ns) {
                    self.adpf_session = Some((p, session));
                }
            }
        }
        self.actuator
            .send(ActuatorCmd::SetPowerMode(PowerMode::DeviceIdle, false));
        if silence_vibrator {
            self.actuator.send(ActuatorCmd::SilenceVibrator);
        }
        self.sync_rotation(freeze_rotation);

        self.set_last_pkg(pkg);
        self.set_pid(primary_pid);
        self.check_vendor_clobber_throttled(pkg);
        self.check_ebpf_zero_frames(pkg);
        Ok(())
    }

    pub(crate) fn apply_ceiling_for_state(
        &mut self,
        game_override: Option<crate::platform::cpu::ceiling::CeilingLevel>,
        _pkg: Option<&str>,
    ) {
        let level = match game_override {
            Some(l) => l,
            None => self.ceiling_config.default,
        };

        if self.current_ceiling == Some(level) {
            return;
        }

        debug!(
            target: "auriya::ceiling",
            "Applying ceiling level: {} (was {:?})",
            level, self.current_ceiling
        );
        profile::apply_ceiling(&mut self.ceiling_controller, level, &self.ceiling_config);
        self.current_ceiling = Some(level);
    }

    fn apply_thermal_for_game(&mut self, game_cfg: Option<&crate::core::config::GameProfile>) {
        use crate::platform::thermal::sconfig::{self as thermal, ThermalPreset};

        let thermal_enabled = self
            ._shared_settings
            .read()
            .map(|s| s.thermal.enabled)
            .unwrap_or(false);
        if !thermal_enabled {
            return;
        }

        let Some(preset_str) = game_cfg.and_then(|c| c.thermal_preset.as_deref()) else {
            return;
        };
        let Ok(preset) = preset_str.parse::<ThermalPreset>() else {
            warn!(target: "auriya::thermal", "Invalid thermal preset for game: {}", preset_str);
            return;
        };

        match thermal::set_preset(preset) {
            Ok(()) => {
                debug!(target: "auriya::thermal", "Applied preset {} for game", preset);
                self.last.thermal_applied = Some(preset);
            }
            Err(e) => {
                error!(target: "auriya::thermal", ?e, "Failed to apply thermal preset");
                crate::daemon::diag::emit_apply_error(
                    "thermal.sconfig",
                    &format!("set_preset({preset_str})"),
                    &format!("{e:#}"),
                    extract_os_errno(&e),
                );
            }
        }
    }

    fn restore_thermal_default(&mut self) {
        use crate::platform::thermal::sconfig as thermal;

        if self.last.thermal_applied.is_none() {
            return;
        }
        self.last.thermal_applied = None;

        let configured = self
            ._shared_settings
            .read()
            .ok()
            .and_then(|s| s.thermal.default);
        let Some(value) = configured.or(self.last.thermal_default) else {
            return;
        };

        if let Err(e) = thermal::set_value(value) {
            warn!(target: "auriya::thermal", ?e, "Failed to restore thermal value");
        } else {
            debug!(target: "auriya::thermal", "Restored thermal sconfig={value}");
        }
    }

    pub(crate) async fn sync_ebpf_pids(&mut self, target_pids: &[i32]) {
        let Some(listener) = self.ebpf.as_ref() else {
            return;
        };

        // Detach PIDs no longer in target
        let to_detach: Vec<i32> = self
            .attached_ebpf_pids
            .iter()
            .copied()
            .filter(|p| !target_pids.contains(p))
            .collect();
        for pid in to_detach {
            match listener.detach(pid).await {
                Ok(_) => debug!(target: "auriya::ebpf", "Detached frame probe from {pid}"),
                Err(e) => warn!(target: "auriya::ebpf", "detach({pid}): {e}"),
            }
            self.attached_ebpf_pids.retain(|&p| p != pid);
        }

        // Attach new target PIDs
        for &pid in target_pids {
            if !self.attached_ebpf_pids.contains(&pid) {
                match listener.attach(pid).await {
                    Ok(_) => {
                        self.attached_ebpf_pids.push(pid);
                        self.ebpf_zero_frame_since_ms = None;
                        debug!(target: "auriya::ebpf", "Attached frame probe to {pid}");
                    }
                    Err(e) => {
                        warn!(target: "auriya::ebpf", "attach({pid}): {e}");
                        let pkg = self.last.pkg.as_deref().unwrap_or("unknown").to_owned();
                        let err_str = format!("attach failed: {e:#}");
                        tokio::task::spawn_blocking(move || {
                            crate::daemon::diag::emit_ebpf_attach_fail(&pkg, pid, &err_str);
                        });
                    }
                }
            }
        }
    }

    pub(crate) async fn ebpf_detach_all(&mut self) {
        let Some(listener) = self.ebpf.as_ref() else {
            return;
        };
        for pid in self.attached_ebpf_pids.drain(..) {
            match listener.detach(pid).await {
                Ok(_) => debug!(target: "auriya::ebpf", "Detached frame probe from {pid}"),
                Err(e) => warn!(target: "auriya::ebpf", "detach({pid}): {e}"),
            }
        }
    }

    async fn clear_game_binder_sessions(&mut self) {
        self.adpf_session = None;
        if let Some((pkg, user_id)) = self.last_game_mode.take() {
            self.actuator
                .send_game(ActuatorCmd::EndGame { pkg, user_id })
                .await;
        }
    }

    fn emit_game_exit_if_needed(&mut self) {
        self.expected_game_governor = None;
        self.ebpf_zero_frame_since_ms = None;
        self.last_fas_tuning_mode = None;
        if let Some(last_p) = self.last.pkg.as_deref()
            && self.cached_whitelist.contains(last_p)
        {
            let sess = crate::core::logger::diag().session_raw();
            let sess_hex = crate::core::logger::encode_u32_hex(sess);
            let sess_str = if sess == 0 {
                "none"
            } else {
                core::str::from_utf8(&sess_hex).unwrap_or("00000000")
            };
            tracing::info!(target: "status", "apply.exit pkg={last_p}");
            self.enqueue_broadcast(
                "dev.auriya.app.ACTION_GAME_EXIT",
                &[("pkg", last_p), ("session_id", sess_str)],
            );
        }
        crate::core::logger::diag().end_session();
    }

    fn enqueue_broadcast(&self, action: &str, extras: &[(&str, &str)]) {
        self.actuator.send(ActuatorCmd::BroadcastIntent {
            action: action.to_string(),
            extras: extras
                .iter()
                .map(|(k, v)| ((*k).to_string(), (*v).to_string()))
                .collect(),
        });
    }

    fn sync_dnd(&mut self, desired: DndMode) {
        if self.last_dnd == Some(desired) {
            return;
        }
        self.actuator.send(ActuatorCmd::ApplyDnd(desired));
        self.last_dnd = Some(desired);
        debug!(target: "auriya::daemon", "DnD → {:?}", desired);
    }

    fn sync_touch_boost(&mut self, desired: bool) {
        if self.last_touch_boost == Some(desired) {
            return;
        }
        self.actuator
            .send(ActuatorCmd::SetHighTouchPolling(desired));
        self.last_touch_boost = Some(desired);
    }

    pub(crate) fn sync_rotation(&mut self, freeze_in_game: bool) {
        use crate::daemon::engine::RotationState;

        let auto_rotation = self
            ._shared_settings
            .read()
            .map(|s| s.window.auto_rotation)
            .unwrap_or(false);

        let desired = match (freeze_in_game, auto_rotation) {
            (true, _) => RotationState::FreezeCurrent,
            (false, false) => RotationState::FreezePortrait,
            (false, true) => RotationState::Thaw,
        };

        if self.last_rotation_state == Some(desired) {
            return;
        }
        self.last_rotation_state = Some(desired);

        match desired {
            RotationState::FreezeCurrent => {
                self.actuator.send(ActuatorCmd::FreezeRotation {
                    display_id: 0,
                    rotation: -1,
                });
            }
            RotationState::FreezePortrait => {
                self.actuator.send(ActuatorCmd::FreezeRotation {
                    display_id: 0,
                    rotation: 0,
                });
            }
            RotationState::Thaw => {
                self.actuator
                    .send(ActuatorCmd::ThawRotation { display_id: 0 });
            }
        }
    }
}

#[inline]
fn extract_os_errno(err: &anyhow::Error) -> Option<i32> {
    err.chain()
        .find_map(|cause| cause.downcast_ref::<std::io::Error>())
        .and_then(std::io::Error::raw_os_error)
}

#[inline]
fn should_emit_exit_before_powersave(last_screen_awake: Option<bool>) -> bool {
    last_screen_awake != Some(false)
}

#[inline]
fn should_treat_as_game_entry(
    last_pkg: Option<&str>,
    pkg: &str,
    last_screen_awake: Option<bool>,
) -> bool {
    last_pkg != Some(pkg) || last_screen_awake == Some(false)
}

#[cfg(test)]
mod tests {
    use super::{should_emit_exit_before_powersave, should_treat_as_game_entry};

    #[test]
    fn powersave_emits_game_exit_only_once_when_entering_sleep() {
        assert!(should_emit_exit_before_powersave(Some(true)));
        assert!(!should_emit_exit_before_powersave(Some(false)));
    }

    #[test]
    fn waking_into_same_game_is_treated_as_fresh_entry() {
        assert!(should_treat_as_game_entry(
            Some("com.game.a"),
            "com.game.a",
            Some(false)
        ));
        assert!(!should_treat_as_game_entry(
            Some("com.game.a"),
            "com.game.a",
            Some(true)
        ));
        assert!(should_treat_as_game_entry(
            Some("com.game.a"),
            "com.game.b",
            Some(true)
        ));
    }
}
