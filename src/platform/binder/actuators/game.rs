//! Android Game Manager actuator via Native Binder (`android.app.IGameManagerService`).
//!
//! Synchronizes Auriya game sessions with Android's native Game Mode API (Android 12+)
//! so Vulkan/ANGLE drivers, SurfaceFlinger, and game engines can opt into performance or
//! battery tuning and optional resolution scaling.

use anyhow::Result;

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
