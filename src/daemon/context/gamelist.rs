use super::DaemonContext;
use crate::core::config::gamelist::{GameList, GameProfile, GameProfileUpdate};
use crate::core::profile::ProfileMode;
use anyhow::{Result, anyhow};
use std::sync::Arc;

/// Decide whether changing the global default governor should overwrite the
/// live CPU governor immediately.
///
/// Returns `false` in `Powersave` (or when suspended / in battery saver) and
/// whenever an active game session specifies a non-empty per-game override.
pub fn should_apply_global_governor(
    active_mode: ProfileMode,
    screen_awake: bool,
    battery_saver: bool,
    active_game_gov_override: Option<&str>,
) -> bool {
    if !screen_awake || battery_saver || active_mode == ProfileMode::Powersave {
        return false;
    }
    !active_game_gov_override.is_some_and(|gov| !gov.is_empty())
}

/// Profile for a game added without explicit tuning.
///
/// `cpu_governor` stays empty so the game follows the global default
/// governor; a non-empty value overrides it.
pub fn new_game_profile(pkg: &str, enable_dnd: bool) -> GameProfile {
    GameProfile {
        package: pkg.to_string(),
        cpu_governor: String::new(),
        enable_dnd,
        target_fps: None,
        fps_cap: None,
        refresh_rate: None,
        mode: Some("performance".to_string()),
        thermal_preset: None,
        wifi_lock: true,
        statusbar_lock: true,
        touch_boost: true,
        power_hal: true,
        silence_vibrator: false,
        freeze_rotation: false,
    }
}

impl DaemonContext {
    /// Reload gamelist from disk into shared config.
    pub fn reload_gamelist(&self) -> Result<usize> {
        let new_cfg = GameList::load(crate::core::config::gamelist_path())?;
        let mut g = self
            .shared_config
            .write()
            .map_err(|_| anyhow!("Gamelist lock poisoned"))?;
        let count = new_cfg.game.len();
        *g = Arc::new(new_cfg);
        Ok(count)
    }

    /// Process reload command: reloads gamelist and balance governor.
    pub fn reload(&self) -> String {
        let gl_result = self.reload_gamelist();
        if let Ok(new_settings) =
            crate::core::config::Settings::load(crate::core::config::settings_path())
        {
            crate::platform::vendor::walt::sync_from_settings(
                new_settings.walt.enabled,
                new_settings.walt.auto_tune,
            );
            let new_gov = new_settings.cpu.default_governor;
            if let Ok(mut g) = self.balance_governor.write() {
                *g = new_gov.clone();
            }
            let active_mode = new_settings
                .daemon
                .default_mode
                .parse::<ProfileMode>()
                .ok()
                .or_else(|| self.active_mode.read().ok().map(|m| *m))
                .unwrap_or(ProfileMode::Balance);
            if let Ok(mut m) = self.active_mode.write() {
                *m = active_mode;
            }
            let (screen_awake, battery_saver, game_override) = self
                .current_state
                .read()
                .ok()
                .map(|st| {
                    let override_gov =
                        st.pkg
                            .as_deref()
                            .filter(|_| st.game_session)
                            .and_then(|pkg| {
                                self.shared_config.read().ok().and_then(|gl| {
                                    gl.find(pkg)
                                        .map(|c| c.cpu_governor.clone())
                                        .filter(|gov| !gov.is_empty())
                                })
                            });
                    (st.screen_awake, st.battery_saver, override_gov)
                })
                .unwrap_or((true, false, None));
            if should_apply_global_governor(
                active_mode,
                screen_awake,
                battery_saver,
                game_override.as_deref(),
            ) {
                crate::platform::cpu::governor::set_governor_cached(&new_gov);
            }
        }
        match gl_result {
            Ok(n) => format!("OK RELOADED {n}\n"),
            Err(e) => format!("ERR RELOAD {e:?}\n"),
        }
    }

    /// Add a new game package to gamelist.
    pub fn add_game(&self, pkg: &str) -> String {
        let Ok(mut gl) = self.shared_config.write() else {
            return "ERR lock poisoned\n".into();
        };

        let profile = new_game_profile(pkg, self.dnd_default);

        let g = Arc::make_mut(&mut gl);
        if let Err(e) = g.add(profile) {
            return format!("ERR ADD_GAME {e:?}\n");
        }
        match g.save(crate::core::config::gamelist_path()) {
            Ok(_) => format!("OK ADD_GAME {pkg}\n"),
            Err(e) => format!("ERR SAVE_GAMELIST {e:?}\n"),
        }
    }

    /// Remove a game package from gamelist.
    pub fn remove_game(&self, pkg: &str) -> String {
        let Ok(mut gl) = self.shared_config.write() else {
            return "ERR lock poisoned\n".into();
        };

        let g = Arc::make_mut(&mut gl);
        if let Err(e) = g.remove(pkg) {
            return format!("ERR REMOVE_GAME {e:?}\n");
        }
        match g.save(crate::core::config::gamelist_path()) {
            Ok(_) => format!("OK REMOVE_GAME {pkg}\n"),
            Err(e) => format!("ERR SAVE_GAMELIST {e:?}\n"),
        }
    }

    /// Update game package settings in gamelist.
    pub fn update_game(&self, pkg: &str, upd: GameProfileUpdate) -> String {
        let Ok(mut gl) = self.shared_config.write() else {
            return "ERR lock poisoned\n".into();
        };

        let g = Arc::make_mut(&mut gl);
        if let Err(e) = g.update(pkg, upd) {
            return format!("ERR UPDATE_GAME {e:?}\n");
        }
        match g.save(crate::core::config::gamelist_path()) {
            Ok(_) => format!("OK UPDATE_GAME {pkg}\n"),
            Err(e) => format!("ERR SAVE_GAMELIST {e:?}\n"),
        }
    }

    /// Get current gamelist serialized as JSON.
    pub fn get_gamelist(&self) -> String {
        let Ok(gl) = self.shared_config.read() else {
            return "ERR lock poisoned\n".into();
        };
        serde_json::to_string(&gl.game)
            .map(|json| format!("{json}\n"))
            .unwrap_or_else(|e| format!("ERR GET_GAMELIST {e:?}\n"))
    }
}
