//! Android Game Manager actuator via Native Binder (`android.app.IGameManagerService`).
//!
//! Synchronizes Auriya game sessions with Android's native Game Mode API (Android 12+)
//! so Vulkan/ANGLE drivers, SurfaceFlinger, and game engines can opt into performance or
//! battery tuning and optional resolution scaling.

use anyhow::Result;

/// FPS and resolution settings stored in Android's Custom Game Mode slot.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct GameModeConfiguration {
    pub scaling_factor: f32,
    pub fps_override: u32,
}

impl Default for GameModeConfiguration {
    fn default() -> Self {
        Self {
            scaling_factor: 1.0,
            fps_override: 0,
        }
    }
}

/// GameManager capabilities and the settings needed to restore a native FPS override.
#[derive(Debug, Clone, PartialEq)]
pub struct GameModeInfo {
    pub active_mode: GameMode,
    pub fps_override_allowed: bool,
    pub custom: Option<GameModeConfiguration>,
}

/// Saved Android settings for one temporary game session.
pub struct GameFpsSession {
    pub package: String,
    pub user_id: i32,
    saved: GameModeInfo,
}

impl GameFpsSession {
    pub fn capture(package: &str, user_id: i32) -> Result<Self> {
        let saved = get_game_mode_info(package, user_id)?
            .ok_or_else(|| anyhow::anyhow!("GameManager does not recognize {package} as a game"))?;
        Ok(Self {
            package: package.to_owned(),
            user_id,
            saved,
        })
    }

    pub fn apply(&self, fps: u32) -> Result<()> {
        let mut config = self.saved.custom.unwrap_or_default();
        config.fps_override = fps;
        update_custom_game_mode_configuration(&self.package, config, self.user_id)?;
        set_game_mode(&self.package, GameMode::Custom, self.user_id)?;
        let actual = get_game_mode_info(&self.package, self.user_id)?;
        #[cfg(target_os = "android")]
        if actual.as_ref().is_none_or(|info| {
            !info.fps_override_allowed
                || info.active_mode != GameMode::Custom
                || info.custom != Some(config)
        }) {
            anyhow::bail!(
                "GameManager did not retain FPS configuration for {}",
                self.package
            );
        }
        #[cfg(not(target_os = "android"))]
        let _ = actual;
        Ok(())
    }

    pub fn restore(&self) -> Result<()> {
        let config = self.saved.custom.unwrap_or_default();
        let mode_result = set_game_mode(&self.package, self.saved.active_mode, self.user_id);
        update_custom_game_mode_configuration(&self.package, config, self.user_id)?;
        mode_result?;
        #[cfg(target_os = "android")]
        if get_game_mode_info(&self.package, self.user_id)?
            .as_ref()
            .is_none_or(|info| {
                info.active_mode != self.saved.active_mode
                    || info.custom.unwrap_or_default() != config
            })
        {
            anyhow::bail!("GameManager did not restore settings for {}", self.package);
        }
        Ok(())
    }
}

/// Persist a native FPS override, selecting Custom Game Mode for a nonzero cap.
pub fn set_game_fps_cap(package: &str, fps: u32, user_id: i32) -> Result<()> {
    let session = GameFpsSession::capture(package, user_id)?;
    if fps == 0 {
        let mut config = session.saved.custom.unwrap_or_default();
        config.fps_override = 0;
        return update_custom_game_mode_configuration(package, config, user_id);
    }
    if let Err(error) = session.apply(fps) {
        session.restore().map_err(|restore| {
            anyhow::anyhow!("{error:#}; restoration also failed: {restore:#}")
        })?;
        return Err(error);
    }
    Ok(())
}

/// Read Android 14+ Game Mode capabilities and the current custom configuration.
pub fn get_game_mode_info(package: &str, user_id: i32) -> Result<Option<GameModeInfo>> {
    if package.trim().is_empty() || user_id < 0 {
        anyhow::bail!("GameManager requires a package name and non-negative user ID");
    }
    #[cfg(target_os = "android")]
    {
        ensure_custom_game_mode_supported()?;
        let svc = rsbinder::hub::check_service(GAME_SERVICE)
            .ok_or_else(|| anyhow::anyhow!("game service not found"))?;
        let proxy = svc
            .as_proxy()
            .ok_or_else(|| anyhow::anyhow!("game service is not a proxy"))?;
        let mut data = proxy.prepare_transact(true)?;
        data.write(&package.to_string())?;
        data.write(&user_id)?;
        let mut reply = proxy
            .submit_transact(7, &data, 0)?
            .ok_or_else(|| anyhow::anyhow!("getGameModeInfo returned no reply"))?;
        let exception = reply.read_i32()?;
        if exception != 0 {
            anyhow::bail!("getGameModeInfo returned exception {exception}");
        }
        read_game_mode_info(&mut reply)
    }
    #[cfg(not(target_os = "android"))]
    {
        Ok(Some(GameModeInfo {
            active_mode: GameMode::Standard,
            fps_override_allowed: true,
            custom: None,
        }))
    }
}

/// Update Android 14+ Custom Game Mode without changing the selected mode.
pub fn update_custom_game_mode_configuration(
    package: &str,
    config: GameModeConfiguration,
    user_id: i32,
) -> Result<()> {
    if package.trim().is_empty()
        || user_id < 0
        || config.fps_override > i32::MAX as u32
        || !(0.1..=1.0).contains(&config.scaling_factor)
    {
        anyhow::bail!(
            "Invalid GameManager configuration: provide a package, user ID >= 0, FPS 0..={}, and scale 0.1..=1.0",
            i32::MAX
        );
    }
    #[cfg(target_os = "android")]
    {
        ensure_custom_game_mode_supported()?;
        let svc = rsbinder::hub::check_service(GAME_SERVICE)
            .ok_or_else(|| anyhow::anyhow!("game service not found"))?;
        let proxy = svc
            .as_proxy()
            .ok_or_else(|| anyhow::anyhow!("game service is not a proxy"))?;
        let mut data = proxy.prepare_transact(true)?;
        data.write(&package.to_string())?;
        write_game_mode_configuration(&mut data, config)?;
        data.write(&user_id)?;
        let mut reply = proxy.submit_transact(11, &data, 0)?.ok_or_else(|| {
            anyhow::anyhow!("updateCustomGameModeConfiguration returned no reply")
        })?;
        let exception = reply.read_i32()?;
        if exception != 0 {
            anyhow::bail!("updateCustomGameModeConfiguration returned exception {exception}");
        }
    }
    Ok(())
}

#[cfg(target_os = "android")]
fn ensure_custom_game_mode_supported() -> Result<()> {
    let sdk = crate::platform::common::info::props::get_system_property("ro.build.version.sdk")
        .and_then(|s| s.parse::<u32>().ok())
        .unwrap_or(0);
    if sdk < 34 {
        anyhow::bail!("Native GameManager FPS configuration requires Android 14 or newer");
    }
    if !crate::platform::binder::ensure_initialized() {
        anyhow::bail!("Binder ProcessState not initialized");
    }
    Ok(())
}

/// Write the nullable Java GameModeConfiguration payload used by GameManager.
pub fn write_game_mode_configuration(
    p: &mut rsbinder::Parcel,
    config: GameModeConfiguration,
) -> rsbinder::Result<()> {
    if config.fps_override > i32::MAX as u32 || !(0.1..=1.0).contains(&config.scaling_factor) {
        return Err(rsbinder::StatusCode::BadValue);
    }
    p.write(&1i32)?;
    // Java GameModeConfiguration has no sized-parcelable header.
    p.write(&config.scaling_factor)?;
    p.write(&(config.fps_override as i32))
}

/// Decode the nullable Java GameModeInfo payload with bounded arrays and map entries.
pub fn read_game_mode_info(p: &mut rsbinder::Parcel) -> Result<Option<GameModeInfo>> {
    if p.read_i32()? == 0 {
        return Ok(None);
    }
    let active_mode = GameMode::from_i32(p.read_i32()?);
    for _ in 0..2 {
        let count = p.read_i32()?;
        if !(0..=32).contains(&count) {
            anyhow::bail!("Invalid GameModeInfo mode count {count}");
        }
        for _ in 0..count {
            p.read_i32()?;
        }
    }
    p.read_i32()?;
    let fps_override_allowed = p.read_i32()? != 0;
    let count = p.read_i32()?;
    if !(0..=32).contains(&count) {
        anyhow::bail!("Invalid GameModeInfo configuration count {count}");
    }
    let mut custom = None;
    for _ in 0..count {
        if p.read_i32()? != 1 {
            anyhow::bail!("GameModeInfo configuration key is not an integer");
        }
        let mode = p.read_i32()?;
        if p.read_i32()? != 4 {
            anyhow::bail!("GameModeInfo configuration is not a Parcelable");
        }
        // Parcel.writeValue prefixes Java Parcelable values with their payload length.
        let length = usize::try_from(p.read_i32()?)?;
        let end = p
            .data_position()
            .checked_add(length)
            .filter(|end| *end <= p.data_size())
            .ok_or_else(|| anyhow::anyhow!("Truncated GameModeInfo configuration"))?;
        let class: String = p.read()?;
        if class != "android.app.GameModeConfiguration" {
            anyhow::bail!("Unexpected GameModeInfo class {class}");
        }
        let scaling_factor = p.read_f32()?;
        let fps_override = u32::try_from(p.read_i32()?)?;
        if p.data_position() > end || !(0.1..=1.0).contains(&scaling_factor) {
            anyhow::bail!("Invalid GameModeInfo configuration payload");
        }
        p.set_data_position(end);
        if mode == GameMode::Custom as i32 {
            custom = Some(GameModeConfiguration {
                scaling_factor,
                fps_override,
            });
        }
    }
    Ok(Some(GameModeInfo {
        active_mode,
        fps_override_allowed,
        custom,
    }))
}

pub const GAME_SERVICE: &str = "game";

// Verified against Android 14-17 IGameManagerService$Stub
#[cfg(target_os = "android")]
const TRANSACTION_GET_GAME_MODE: u32 = 1;
#[cfg(target_os = "android")]
const TRANSACTION_SET_GAME_MODE: u32 = 2;
#[cfg(target_os = "android")]
const TRANSACTION_UPDATE_RESOLUTION_SCALING_FACTOR: u32 = 9;

/// Android `GameManager.GAME_MODE_*` constants.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(i32)]
pub enum GameMode {
    Unsupported = 0,
    Standard = 1,
    Performance = 2,
    Battery = 3,
    Custom = 4,
}

impl GameMode {
    pub fn from_i32(v: i32) -> Self {
        match v {
            1 => Self::Standard,
            2 => Self::Performance,
            3 => Self::Battery,
            4 => Self::Custom,
            _ => Self::Unsupported,
        }
    }
}

/// Query the current Android Game Mode for `package_name` on `user_id` (default 0).
pub fn get_game_mode(package_name: &str, user_id: i32) -> Result<GameMode> {
    if package_name.is_empty() {
        return Ok(GameMode::Unsupported);
    }

    #[cfg(target_os = "android")]
    {
        if !crate::platform::binder::ensure_initialized() {
            return Ok(GameMode::Unsupported);
        }
        let svc = rsbinder::hub::check_service(GAME_SERVICE)
            .ok_or_else(|| anyhow::anyhow!("game service not found"))?;
        let proxy = svc
            .as_proxy()
            .ok_or_else(|| anyhow::anyhow!("game service is not a proxy"))?;

        let mut data = proxy.prepare_transact(true)?;
        data.write(&package_name.to_string())?;
        data.write(&user_id)?;

        let mut rep = proxy
            .submit_transact(TRANSACTION_GET_GAME_MODE, &data, 0)?
            .ok_or_else(|| anyhow::anyhow!("getGameMode returned no reply"))?;
        let ex = rep.read_i32()?;
        if ex != 0 {
            anyhow::bail!("getGameMode returned exception code: {ex}");
        }
        Ok(GameMode::from_i32(rep.read_i32()?))
    }

    #[cfg(not(target_os = "android"))]
    {
        let _ = (package_name, user_id);
        Ok(GameMode::Standard)
    }
}

/// Set Android Game Mode for `package_name` via `IGameManagerService.setGameMode`.
pub fn set_game_mode(package_name: &str, mode: GameMode, user_id: i32) -> Result<()> {
    if package_name.is_empty() {
        return Ok(());
    }

    #[cfg(target_os = "android")]
    {
        if !crate::platform::binder::ensure_initialized() {
            anyhow::bail!("Binder ProcessState not initialized");
        }
        let svc = rsbinder::hub::check_service(GAME_SERVICE)
            .ok_or_else(|| anyhow::anyhow!("game service not found"))?;
        let proxy = svc
            .as_proxy()
            .ok_or_else(|| anyhow::anyhow!("game service is not a proxy"))?;

        let mut data = proxy.prepare_transact(true)?;
        data.write(&package_name.to_string())?;
        data.write(&(mode as i32))?;
        data.write(&user_id)?;

        if let Some(mut rep) = proxy.submit_transact(TRANSACTION_SET_GAME_MODE, &data, 0)? {
            let ex = rep.read_i32()?;
            if ex != 0 {
                anyhow::bail!("setGameMode returned exception code: {ex}");
            }
        }
        tracing::debug!(
            target: "auriya::binder",
            "IGameManagerService setGameMode pkg={package_name} mode={mode:?}"
        );
        Ok(())
    }

    #[cfg(not(target_os = "android"))]
    {
        let _ = (package_name, mode, user_id);
        Ok(())
    }
}

/// Update GameManager resolution downscale factor (`0.3..=1.0`) for `package_name`.
pub fn set_game_resolution_scale(
    package_name: &str,
    mode: GameMode,
    scaling_factor: f32,
    user_id: i32,
) -> Result<()> {
    if package_name.is_empty() {
        return Ok(());
    }
    let clamped = scaling_factor.clamp(0.3, 1.0);

    #[cfg(target_os = "android")]
    {
        if !crate::platform::binder::ensure_initialized() {
            anyhow::bail!("Binder ProcessState not initialized");
        }
        let svc = rsbinder::hub::check_service(GAME_SERVICE)
            .ok_or_else(|| anyhow::anyhow!("game service not found"))?;
        let proxy = svc
            .as_proxy()
            .ok_or_else(|| anyhow::anyhow!("game service is not a proxy"))?;

        let mut data = proxy.prepare_transact(true)?;
        data.write(&package_name.to_string())?;
        data.write(&(mode as i32))?;
        data.write(&clamped)?;
        data.write(&user_id)?;

        if let Some(mut rep) =
            proxy.submit_transact(TRANSACTION_UPDATE_RESOLUTION_SCALING_FACTOR, &data, 0)?
        {
            let ex = rep.read_i32()?;
            if ex != 0 {
                anyhow::bail!("updateResolutionScalingFactor returned exception code: {ex}");
            }
        }
        tracing::debug!(
            target: "auriya::binder",
            "IGameManagerService resolution scale pkg={package_name} mode={mode:?} scale={clamped:.2}"
        );
        Ok(())
    }

    #[cfg(not(target_os = "android"))]
    {
        let _ = (package_name, mode, clamped, user_id);
        Ok(())
    }
}
