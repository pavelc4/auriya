pub mod r#loop;
pub mod status_file;

use crate::core::fps::FpsMeter;
use crate::core::profile::ProfileMode;
use crate::core::system_status::SystemStatusCache;
use crate::core::telemetry::TelemetryHub;
pub use crate::daemon::model::config::DaemonConfig;
use crate::daemon::model::event::EventSender;
use crate::daemon::model::state::{CurrentState, LastState};
use anyhow::Result;
use std::collections::{HashSet, VecDeque};
use std::sync::atomic::AtomicBool;
use std::sync::{Arc, RwLock};
use tracing::{debug, error, info, warn};

pub use r#loop::{
    INGAME_INTERVAL_MS, SCREEN_OFF_INTERVAL_MS, run_with_config, run_with_config_and_logger,
};
pub use status_file::STATUS_FILE;
pub(crate) use status_file::{bump_log, now_ms, should_log_change};

pub type ReloadHandle =
    tracing_subscriber::reload::Handle<tracing_subscriber::EnvFilter, tracing_subscriber::Registry>;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum RotationState {
    FreezeCurrent,
    FreezePortrait,
    Thaw,
}

pub struct Daemon {
    pub(crate) log_debounce_ms: u128,
    pub(crate) _shared_settings: Arc<RwLock<crate::core::config::Settings>>,
    pub(crate) shared_gamelist: Arc<RwLock<Arc<crate::core::config::GameList>>>,
    pub(crate) shared_current: Arc<RwLock<CurrentState>>,
    pub(crate) override_foreground: Arc<RwLock<Option<String>>>,

    pub(crate) last: LastState,
    pub(crate) last_error: Option<(String, u128)>,
    pub(crate) error_debounce_ms: u128,
    pub(crate) tick_count: u64,

    pub(crate) fas_controller: Option<Arc<tokio::sync::Mutex<crate::core::fas::FasController>>>,
    pub(crate) balance_governor: Arc<RwLock<String>>,
    pub(crate) default_mode: ProfileMode,
    pub(crate) normal_interval_ms: u64,
    pub(crate) supported_modes: Arc<Vec<crate::platform::display::DisplayMode>>,
    pub(crate) applied_refresh_rate: Option<u32>,
    pub(crate) cached_whitelist: HashSet<String>,
    pub(crate) status_cache: SystemStatusCache,
    pub(crate) vendor_lock: crate::platform::vendor::VendorLock,
    pub(crate) last_fps_config: Option<String>,
    pub(crate) pid_tracker: Option<crate::core::pid::PidTracker>,
    pub(crate) ceiling_controller: crate::platform::cpu::ceiling::CeilingController,
    pub(crate) ceiling_config: crate::platform::cpu::ceiling::CeilingConfig,
    pub(crate) current_ceiling: Option<crate::platform::cpu::ceiling::CeilingLevel>,
    pub(crate) telemetry_hub: Arc<std::sync::Mutex<TelemetryHub>>,
    pub(crate) telemetry_layout: Arc<crate::platform::cpu::ceiling::CoreLayout>,
    pub(crate) telemetry_in_flight: Arc<AtomicBool>,
    pub(crate) tick_fps: Option<crate::core::fps::FpsReading>,
    pub(crate) tick_fps_sampled: bool,
    pub(crate) fps_meter: FpsMeter,
    pub(crate) ebpf: Option<crate::core::ebpf::EbpfFrameStream>,
    pub(crate) attached_ebpf_pids: Vec<i32>,
    pub(crate) active_mode: Arc<RwLock<ProfileMode>>,
    pub(crate) last_dnd: Option<crate::platform::binder::DndMode>,
    pub(crate) last_touch_boost: Option<bool>,
    pub(crate) last_rotation_state: Option<RotationState>,
    pub(crate) event_tx: EventSender,
    pub(crate) actuator: crate::daemon::pipeline::actuator::ActuatorWorker,
    pub(crate) _sf_fps_handle: Option<crate::platform::binder::SurfaceFlingerFpsHandle>,
    pub(crate) adpf_session: Option<(i32, crate::platform::binder::PowerHintSession)>,
    pub(crate) last_game_mode: Option<(String, i32)>,
    pub(crate) focus_transitions: VecDeque<(u64, String)>,
    pub(crate) expected_game_governor: Option<String>,
    pub(crate) last_clobber_check_ms: u64,
    pub(crate) ebpf_zero_frame_since_ms: Option<u64>,
    pub(crate) ebpf_zero_frame_reported_sess: Option<u32>,
    pub(crate) last_fas_tuning_mode: Option<ProfileMode>,
}

impl Daemon {
    pub fn new(
        mut cfg: DaemonConfig,
        supported_modes: Arc<Vec<crate::platform::display::DisplayMode>>,
        status_cache: SystemStatusCache,
        event_tx: EventSender,
    ) -> Result<Self> {
        let log_debounce_ms = cfg.log_debounce_ms;
        let shared_current = Arc::new(RwLock::new(CurrentState::default()));
        let override_foreground = Arc::new(RwLock::new(None));

        let balance_governor = Arc::new(RwLock::new(std::mem::take(
            &mut cfg.settings.cpu.default_governor,
        )));
        let default_mode = cfg
            .settings
            .daemon
            .default_mode
            .parse::<ProfileMode>()
            .unwrap_or(ProfileMode::Balance);
        debug!(target: "auriya::daemon", "Default mode: {:?}", default_mode);

        let (fas_controller, fps_meter, ebpf, sf_fps_handle) = {
            let e = match crate::core::ebpf::EbpfFrameStream::new(cfg.settings.fas.poll_interval_ms)
            {
                Ok(e) => {
                    debug!(target: "auriya::daemon", "eBPF frame stream ready");
                    Some(e)
                }
                Err(err) => {
                    tracing::warn!(
                        target: "auriya::daemon",
                        "eBPF frame stream unavailable: {err:#}. FPS=sysfs-only, FAS disabled."
                    );
                    None
                }
            };

            let ebpf_rx = e.as_ref().map(|e| e.subscribe());
            let sf_fps_handle = crate::platform::binder::SurfaceFlingerFpsHandle::register(-1);
            let sf_rx = sf_fps_handle.as_ref().map(|h| h.subscribe());
            let fps = FpsMeter::with_surfaceflinger(ebpf_rx, sf_rx);

            let fas = if cfg.settings.fas.enabled {
                if let Some(ref listener) = e {
                    let tuning = crate::core::fas::FasTuning::from_settings(&cfg.settings);
                    debug!(target: "auriya::daemon", "FAS enabled with eBPF (target_fps={}, mode={})", cfg.settings.fas.target_fps, cfg.settings.fas.default_mode);
                    let rx = listener.subscribe();
                    let initial_rates = derive_supported_rates(&supported_modes);
                    Some(Arc::new(tokio::sync::Mutex::new(
                        crate::core::fas::FasController::new(
                            rx,
                            crate::core::fas::buffer::TargetFps::Array(initial_rates),
                            tuning,
                        ),
                    )))
                } else {
                    tracing::warn!(
                        target: "auriya::daemon",
                        "FAS requested but eBPF unavailable. Continuing without FAS."
                    );
                    None
                }
            } else {
                debug!(target: "auriya::daemon", "FAS disabled");
                None
            };

            (fas, fps, e, sf_fps_handle)
        };

        let cached_whitelist: HashSet<String> = cfg
            .gamelist
            .game
            .iter()
            .map(|g| g.package.as_str().into())
            .collect();

        let ceiling_config = {
            let c = &cfg.settings.ceiling;
            crate::platform::cpu::ceiling::CeilingConfig {
                default: c
                    .default
                    .parse::<crate::platform::cpu::ceiling::CeilingLevel>()
                    .unwrap_or(crate::platform::cpu::ceiling::CeilingLevel::Balance),
                low_freq_little_khz: c.low_freq_little_khz,
                low_freq_big_khz: c.low_freq_big_khz,
            }
        };

        let core_layout = crate::platform::cpu::ceiling::CoreLayout::detect();
        let normal_interval_ms = cfg.settings.daemon.check_interval_ms.max(100);

        let thermal_default = if cfg.settings.thermal.default.is_some() {
            None
        } else {
            let stock = crate::platform::thermal::sconfig::load_or_capture_rom_default(
                &crate::core::config::thermal_default_path(),
            );
            if let Some(stock) = stock {
                debug!(target: "auriya::thermal", "Stock thermal sconfig: {}", stock);
            }
            stock
        };

        crate::platform::vendor::walt::sync_from_settings(
            cfg.settings.walt.enabled,
            cfg.settings.walt.auto_tune,
        );

        let shared_settings = Arc::new(RwLock::new(cfg.settings));
        let shared_gamelist = Arc::new(RwLock::new(Arc::new(cfg.gamelist)));

        Ok(Self {
            log_debounce_ms,
            _shared_settings: shared_settings,
            shared_gamelist,
            shared_current,
            override_foreground,
            last: LastState {
                thermal_default,
                ..LastState::default()
            },
            last_error: None,
            error_debounce_ms: 30_000,
            fas_controller,
            balance_governor,
            default_mode,
            normal_interval_ms,
            supported_modes,
            applied_refresh_rate: None,
            cached_whitelist,
            tick_count: 0,
            status_cache,
            vendor_lock: crate::platform::vendor::VendorLock::new(),
            last_fps_config: None,
            pid_tracker: None,
            ceiling_controller: crate::platform::cpu::ceiling::CeilingController::new(),
            ceiling_config,
            current_ceiling: None,
            telemetry_hub: Arc::new(std::sync::Mutex::new(TelemetryHub::new(&core_layout))),
            telemetry_layout: Arc::new(core_layout),
            telemetry_in_flight: Arc::new(AtomicBool::new(false)),
            tick_fps: None,
            tick_fps_sampled: false,
            fps_meter,
            ebpf,
            attached_ebpf_pids: Vec::new(),
            active_mode: Arc::new(RwLock::new(default_mode)),
            last_dnd: None,
            last_touch_boost: None,
            last_rotation_state: None,
            event_tx,
            actuator: crate::daemon::pipeline::actuator::ActuatorWorker::spawn(),
            _sf_fps_handle: sf_fps_handle,
            adpf_session: None,
            last_game_mode: None,
            focus_transitions: VecDeque::with_capacity(16),
            expected_game_governor: None,
            last_clobber_check_ms: 0,
            ebpf_zero_frame_since_ms: None,
            ebpf_zero_frame_reported_sess: None,
            last_fas_tuning_mode: None,
        })
    }

    pub(crate) fn supported_rates_cached(&self) -> Vec<u32> {
        derive_supported_rates(&self.supported_modes)
    }

    #[inline]
    pub fn default_mode(&self) -> ProfileMode {
        self.active_mode
            .read()
            .ok()
            .map(|m| *m)
            .unwrap_or(self.default_mode)
    }

    #[inline]
    pub fn is_in_game_session(&self) -> bool {
        self.last
            .pkg
            .as_ref()
            .map(|pkg| self.cached_whitelist.contains(pkg))
            .unwrap_or(false)
            && self.last.pid.is_some()
    }

    #[inline]
    pub fn has_active_monitored_app(&self) -> bool {
        self.last.pkg.is_some() && self.last.pid.is_some() && !self.is_suspended()
    }

    #[inline]
    pub fn is_suspended(&self) -> bool {
        !self.last.screen_awake.unwrap_or(true) || self.last.battery_saver.unwrap_or(false)
    }

    pub(crate) fn set_pid(&mut self, pid: Option<i32>) {
        if self.last.pid == pid && self.pid_tracker.is_some() {
            return;
        }
        self.last.pid = pid;
        self.pid_tracker =
            pid.map(|p| crate::core::pid::PidTracker::spawn(p, self.event_tx.clone()));
    }

    pub(crate) fn reload_settings(&mut self) {
        match crate::core::config::Settings::load(crate::core::config::settings_path()) {
            Ok(new_settings) => {
                let mut gov_changed = false;
                if let Ok(mut g) = self.balance_governor.write()
                    && *g != new_settings.cpu.default_governor
                {
                    g.clone_from(&new_settings.cpu.default_governor);
                    gov_changed = true;
                }

                if gov_changed {
                    let new_gov = &new_settings.cpu.default_governor;
                    debug!(target: "auriya::daemon", "Settings reloaded. New default governor: {}", new_gov);

                    if !self.is_in_game_session()
                        && (self.last.profile_mode.is_none()
                            || self.last.profile_mode == Some(ProfileMode::Balance))
                    {
                        debug!(target: "auriya::daemon", "Applying new default governor immediately...");
                        if let Err(e) = crate::core::profile::apply_balance(new_gov) {
                            error!(target: "auriya::profile", ?e, "Failed to apply new balance governor");
                        }
                    }
                }

                let new_default_mode = new_settings
                    .daemon
                    .default_mode
                    .parse::<ProfileMode>()
                    .unwrap_or(ProfileMode::Balance);

                if self.default_mode != new_default_mode {
                    debug!(target: "auriya::daemon", "Settings reloaded. New default mode: {:?} → {:?}", self.default_mode, new_default_mode);
                    self.default_mode = new_default_mode;
                    if !self.is_in_game_session() {
                        self.last.profile_mode = None;
                    }
                }

                let new_interval = new_settings.daemon.check_interval_ms.max(100);
                if self.normal_interval_ms != new_interval {
                    debug!(target: "auriya::daemon", "Settings reloaded. Normal tick interval: {}ms → {}ms", self.normal_interval_ms, new_interval);
                    self.normal_interval_ms = new_interval;
                }

                if let Some(ref fas_arc) = self.fas_controller {
                    let tuning = crate::core::fas::FasTuning::from_settings(&new_settings);
                    if let Ok(mut f) = fas_arc.try_lock() {
                        f.set_tuning(tuning);
                        debug!(target: "auriya::daemon", "Settings reloaded. Updated FAS tuning parameters.");
                    }
                }

                crate::platform::vendor::walt::sync_from_settings(
                    new_settings.walt.enabled,
                    new_settings.walt.auto_tune,
                );
                self.ceiling_config.default = new_settings
                    .ceiling
                    .default
                    .parse::<crate::platform::cpu::ceiling::CeilingLevel>()
                    .unwrap_or(crate::platform::cpu::ceiling::CeilingLevel::Balance);
                self.ceiling_config.low_freq_little_khz = new_settings.ceiling.low_freq_little_khz;
                self.ceiling_config.low_freq_big_khz = new_settings.ceiling.low_freq_big_khz;

                if let Ok(mut shared) = self._shared_settings.write() {
                    *shared = new_settings;
                    self.last_fps_config = None;
                    self.last_fas_tuning_mode = None;
                    debug!(target: "auriya::daemon", "Settings reloaded. Shared settings refreshed.");
                }
            }
            Err(e) => {
                error!(target: "auriya::daemon", "Failed to reload settings: {:?}", e);
            }
        }
    }

    pub(crate) fn rebuild_whitelist(&mut self) {
        let whitelist: Option<HashSet<String>> = self
            .shared_gamelist
            .read()
            .ok()
            .map(|gl| gl.game.iter().map(|g| g.package.as_str().into()).collect());
        if let Some(list) = whitelist {
            self.cached_whitelist = list;
            self.last.pkg = None;
            self.set_pid(None);
            debug!(target: "auriya::daemon", "Whitelist cache rebuilt: {} packages (forcing re-detect)", self.cached_whitelist.len());
        }
    }

    pub async fn init_ipc(&self, filter_handle: ReloadHandle) {
        let (_tx, rx) = tokio::sync::watch::channel(false);
        self.init_ipc_with_shutdown(filter_handle, rx).await;
    }

    pub async fn init_ipc_with_shutdown(
        &self,
        filter_handle: ReloadHandle,
        shutdown_rx: tokio::sync::watch::Receiver<bool>,
    ) {
        let current_log_level = Arc::new(RwLock::new(crate::daemon::ipc::LogLevelCmd::Info));
        let ctx = Arc::new(crate::daemon::context::DaemonContext {
            enabled: Arc::new(AtomicBool::new(true)),
            shared_config: Arc::clone(&self.shared_gamelist),
            override_foreground: Arc::clone(&self.override_foreground),
            current_state: Arc::clone(&self.shared_current),
            balance_governor: Arc::clone(&self.balance_governor),
            active_mode: Arc::clone(&self.active_mode),
            dnd_default: self
                ._shared_settings
                .read()
                .map(|s| s.dnd.default_enable)
                .unwrap_or(true),
            current_log_level,
            supported_modes: Arc::clone(&self.supported_modes),
            profile_lock: Arc::new(std::sync::Mutex::new(())),
            fas_controller: self.fas_controller.as_ref().map(Arc::clone),
            reload_handle: Some(filter_handle),
            start_time: std::time::Instant::now(),
        });

        tokio::spawn(async move {
            debug!(target: "auriya::daemon", "Starting IPC socket listener...");
            match crate::daemon::ipc::start_with_shutdown(
                "/dev/socket/auriya.sock",
                ctx,
                shutdown_rx,
            )
            .await
            {
                Ok(_) => info!(target: "auriya::daemon", "IPC    | Listener stopped"),
                Err(e) => error!(target: "auriya::daemon", "IPC    | Error: {:?}", e),
            }
        });
    }

    pub(crate) fn apply_refresh_rate(&self, hz: u32) -> bool {
        self.actuator
            .send(crate::daemon::pipeline::actuator::ActuatorCmd::ApplyRefreshRate(hz));
        true
    }

    pub(crate) async fn shutdown_cleanup(&mut self) {
        debug!(target: "auriya::daemon", "Releasing overrides for graceful shutdown");
        self.adpf_session = None;
        if let Some((pkg, user_id)) = self.last_game_mode.take() {
            self.actuator
                .send_game(crate::daemon::pipeline::actuator::ActuatorCmd::EndGame { pkg, user_id })
                .await;
        }
        self.actuator.drain_game_session().await;
        self.vendor_lock.unlock_all();
        self.ceiling_controller.restore();
        self.ceiling_controller.online_all();
        crate::platform::cpu::governor::online_all_cores_cached();

        let default_gov = self
            .balance_governor
            .read()
            .map(|g| g.clone())
            .unwrap_or_else(|_| "schedutil".to_string());
        crate::platform::cpu::governor::set_governor_cached(&default_gov);
        let _ = crate::platform::cpu::topology::disable_boost();
        let _ = crate::platform::gpu::set_balanced_mode();

        let _ = crate::platform::binder::apply_refresh_rate(0);
        let _ = crate::platform::binder::apply_dnd(crate::platform::binder::DndMode::All);
        let _ = crate::platform::binder::set_wifi_low_latency_lock(false);
        let _ = crate::platform::binder::set_statusbar_lock(false);
        let _ = crate::platform::binder::set_high_touch_polling_rate(false);
        let _ = crate::platform::binder::set_power_mode(
            crate::platform::binder::PowerMode::ExpensiveRendering,
            false,
        );
        let _ = crate::platform::binder::set_power_mode(
            crate::platform::binder::PowerMode::SustainedPerformance,
            false,
        );
        let _ = crate::platform::binder::set_power_mode(
            crate::platform::binder::PowerMode::DeviceIdle,
            false,
        );
        let _ = crate::platform::vendor::walt::restore_stock();
        self.sync_rotation(false);
    }

    pub async fn tick(&mut self) {
        struct HeartbeatGuard;
        impl Drop for HeartbeatGuard {
            fn drop(&mut self) {
                crate::core::logger::diag()
                    .set_in_flight_job(crate::daemon::diag::watchdog::JOB_IDLE);
            }
        }

        crate::core::logger::diag().set_in_flight_job(crate::daemon::diag::watchdog::JOB_TICK);
        let _hb_guard = HeartbeatGuard;

        self.invalidate_tick_fps();
        self.tick_count = self.tick_count.wrapping_add(1);
        debug!(target: "auriya::daemon", "Tick #{}", self.tick_count);

        let gamelist = match self.shared_gamelist.read() {
            Ok(g) => Arc::clone(&g),
            Err(_) => {
                warn!(target: "auriya::daemon", "Gamelist lock poisoned, skipping tick");
                return;
            }
        };

        if let Err(e) = self.execute_pipeline(&gamelist).await {
            self.handle_tick_error(e);
        } else {
            self.publish_telemetry();
        }
    }

    pub(crate) fn record_focus_and_check_thrash(&mut self, pkg: &str) {
        const WINDOW_MS: u64 = 5_000;
        const THRESHOLD: usize = 6;
        let now = crate::core::logger::get_boottime_ns() / 1_000_000;
        while let Some((ts, _)) = self.focus_transitions.front() {
            if now.saturating_sub(*ts) > WINDOW_MS {
                self.focus_transitions.pop_front();
            } else {
                break;
            }
        }
        self.focus_transitions.push_back((now, pkg.to_owned()));
        let same_count = self
            .focus_transitions
            .iter()
            .filter(|(_, p)| p == pkg)
            .count();
        if same_count >= THRESHOLD {
            crate::daemon::diag::emit_focus_thrash(
                pkg,
                same_count,
                WINDOW_MS,
                self.last.pkg.as_deref(),
            );
        }
    }

    pub(crate) fn check_vendor_clobber_throttled(&mut self, pkg: &str) {
        let Some(ref expected) = self.expected_game_governor else {
            return;
        };
        let now = crate::core::logger::get_boottime_ns() / 1_000_000;
        if now.saturating_sub(self.last_clobber_check_ms) < 5_000 {
            return;
        }
        self.last_clobber_check_ms = now;
        let expected_gov = expected.clone();
        let pkg_owned = pkg.to_owned();
        tokio::task::spawn_blocking(move || {
            if let Ok(actual) =
                std::fs::read_to_string("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor")
            {
                let actual = actual.trim();
                if !actual.is_empty() && actual != expected_gov.as_str() {
                    let daemons = crate::daemon::diag::detect_active_vendor_daemons();
                    crate::daemon::diag::emit_vendor_clobber(
                        &pkg_owned,
                        "cpu0.scaling_governor",
                        &expected_gov,
                        actual,
                        &daemons,
                    );
                }
            }
        });
    }

    pub(crate) fn invalidate_tick_fps(&mut self) {
        self.tick_fps_sampled = false;
        self.tick_fps = None;
    }

    /// Return the FPS sample for the current daemon tick, probing `fps_meter` at most once.
    pub(crate) fn sample_tick_fps(&mut self) -> Option<crate::core::fps::FpsReading> {
        if !self.tick_fps_sampled {
            self.tick_fps = self.fps_meter.read();
            self.tick_fps_sampled = true;
        }
        self.tick_fps
    }

    pub(crate) fn check_ebpf_zero_frames(&mut self, pkg: &str) {
        if self.attached_ebpf_pids.is_empty() {
            self.ebpf_zero_frame_since_ms = None;
            return;
        }
        let now = crate::core::logger::get_boottime_ns() / 1_000_000;
        let has_ebpf_frames = matches!(
            self.sample_tick_fps(),
            Some(ref r) if r.source == crate::core::fps::FpsSource::Ebpf
        );
        if has_ebpf_frames {
            self.ebpf_zero_frame_since_ms = None;
            return;
        }
        let started = *self.ebpf_zero_frame_since_ms.get_or_insert(now);
        let sess = crate::core::logger::diag().session_raw();
        if now.saturating_sub(started) >= 8_000
            && self.ebpf_zero_frame_reported_sess != Some(sess)
            && let Some(&pid) = self.attached_ebpf_pids.first()
        {
            self.ebpf_zero_frame_reported_sess = Some(sess);
            let pkg_owned = pkg.to_owned();
            tokio::task::spawn_blocking(move || {
                crate::daemon::diag::emit_ebpf_attach_fail(
                    &pkg_owned,
                    pid,
                    "eBPF attached but 0 frames received after 8000ms",
                );
            });
        }
    }

    fn handle_tick_error(&mut self, e: anyhow::Error) {
        let err_msg = e.to_string();
        let now = now_ms();

        let should_log = match &self.last_error {
            None => true,
            Some((last_msg, last_time)) => {
                err_msg != *last_msg || (now.saturating_sub(*last_time) >= self.error_debounce_ms)
            }
        };

        if should_log {
            error!(target: "auriya::daemon", "Tick error: {:?}", e);
            self.last_error = Some((err_msg, now));
        } else {
            debug!(target: "auriya::daemon", "Tick error suppressed: {:?}", e);
        }
    }

    fn publish_telemetry(&mut self) {
        let game_session = self.is_in_game_session();
        let (screen_awake, battery_saver) = self.status_cache.power_state();
        self.last.screen_awake = Some(screen_awake);
        self.last.battery_saver = Some(battery_saver);

        let fps_reading = self.sample_tick_fps();
        let profile = self
            .last
            .profile_mode
            .unwrap_or_else(|| self.default_mode());

        if let Ok(mut cur) = self.shared_current.write() {
            if cur.pkg != self.last.pkg {
                cur.pkg.clone_from(&self.last.pkg);
            }
            cur.pid = self.last.pid;
            cur.game_session = game_session;
            cur.screen_awake = screen_awake;
            cur.battery_saver = battery_saver;
            cur.profile = profile;
            match fps_reading {
                Some(reading) => {
                    cur.fps = Some(reading.fps);
                    cur.fps_source = Some(reading.source);
                }
                None => {
                    cur.fps = None;
                    cur.fps_source = None;
                }
            }
        }

        if !screen_awake {
            return;
        }
        if self
            .telemetry_in_flight
            .compare_exchange(
                false,
                true,
                std::sync::atomic::Ordering::AcqRel,
                std::sync::atomic::Ordering::Acquire,
            )
            .is_err()
        {
            return;
        }

        let hub = Arc::clone(&self.telemetry_hub);
        let layout = Arc::clone(&self.telemetry_layout);
        let shared_current = Arc::clone(&self.shared_current);
        let in_flight = Arc::clone(&self.telemetry_in_flight);
        let game_pid = game_session.then_some(self.last.pid).flatten();

        tokio::task::spawn_blocking(move || {
            struct InFlightGuard(Arc<AtomicBool>);
            impl Drop for InFlightGuard {
                fn drop(&mut self) {
                    self.0.store(false, std::sync::atomic::Ordering::Release);
                }
            }
            let _guard = InFlightGuard(in_flight);

            let mut telemetry = {
                let Ok(mut hub_guard) = hub.lock() else {
                    return;
                };
                hub_guard.snapshot(&layout)
            };
            if let Some(pid) = game_pid
                && let Some(ref mut gpu) = telemetry.gpu
                && let Some(usage) = crate::platform::binder::query_process_gpu_memory(pid)
            {
                gpu.mem_mb = Some(usage.total_mb());
            }
            let companion_alive = crate::platform::binder::BinderClient::is_healthy();

            if let Ok(mut cur) = shared_current.write() {
                cur.companion_alive = companion_alive;
                cur.cpu_telemetry = telemetry.cpu;
                cur.gpu_telemetry = telemetry.gpu;
                cur.thermal_telemetry = telemetry.thermal;
            }
        });
    }
}

fn derive_supported_rates(modes: &[crate::platform::display::DisplayMode]) -> Vec<u32> {
    let mut rates: Vec<u32> = modes.iter().map(|m| m.fps.round() as u32).collect();
    rates.sort_unstable();
    rates.dedup();
    if rates.is_empty() {
        vec![60, 120]
    } else {
        rates
    }
}
