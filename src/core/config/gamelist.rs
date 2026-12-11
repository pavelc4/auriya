use anyhow::{Context, Result};
use serde::{Deserialize, Serialize};
use std::path::Path;

#[derive(Debug, Clone, PartialEq, Eq, Deserialize, Serialize)]
#[serde(untagged)]
pub enum TargetFpsConfig {
    Single(u32),
    Array(Vec<u32>),
}

impl Default for TargetFpsConfig {
    fn default() -> Self {
        Self::Single(60)
    }
}

impl TargetFpsConfig {
    pub fn into_buffer_config(self) -> crate::core::fas::buffer::TargetFps {
        match self {
            Self::Single(v) => crate::core::fas::buffer::TargetFps::Single(v),
            Self::Array(arr) => crate::core::fas::buffer::TargetFps::Array(arr),
        }
    }

    pub fn to_buffer_config(&self) -> crate::core::fas::buffer::TargetFps {
        match self {
            Self::Single(v) => crate::core::fas::buffer::TargetFps::Single(*v),
            Self::Array(arr) => crate::core::fas::buffer::TargetFps::Array(arr.to_vec()),
        }
    }
}

#[derive(Debug, Clone, Default, Deserialize, Serialize)]
pub struct GameList {
    #[serde(default)]
    pub game: Vec<GameProfile>,
}

const fn default_true() -> bool {
    true
}

#[derive(Debug, Clone, Deserialize, Serialize)]
pub struct GameProfile {
    pub package: String,
    pub cpu_governor: String,
    pub enable_dnd: bool,
    #[serde(default)]
    pub target_fps: Option<TargetFpsConfig>,
    #[serde(default, deserialize_with = "deserialize_fps_cap")]
    pub fps_cap: Option<u32>,
    #[serde(default)]
    pub refresh_rate: Option<u32>,
    #[serde(default)]
    pub mode: Option<String>,
    #[serde(default)]
    pub thermal_preset: Option<String>,
    #[serde(default = "default_true")]
    pub wifi_lock: bool,
    #[serde(default = "default_true")]
    pub statusbar_lock: bool,
    #[serde(default = "default_true")]
    pub touch_boost: bool,
    #[serde(default = "default_true")]
    pub power_hal: bool,
    #[serde(default)]
    pub silence_vibrator: bool,
    #[serde(default)]
    pub freeze_rotation: bool,
}

impl GameList {
    pub fn load<P: AsRef<Path>>(path: P) -> Result<Self> {
        let path = path.as_ref();

        if !path.exists() {
            tracing::warn!("Gamelist file not found, using empty list");
            return Ok(Self { game: vec![] });
        }

        let content =
            std::fs::read_to_string(path).context(format!("Failed to read {}", path.display()))?;
        let sanitized = crate::core::config::sanitize_toml_content(path, &content);

        toml::from_str(&sanitized).context("Failed to parse gamelist.toml")
    }
    pub fn save<P: AsRef<Path>>(&self, path: P) -> Result<()> {
        let path = path.as_ref();

        let toml_string = toml::to_string(self).context("Failed to serialize gamelist")?;

        let temp_path = path.with_extension("toml.tmp");
        std::fs::write(&temp_path, toml_string).context("Failed to write temporary file")?;

        std::fs::rename(&temp_path, path).context("Failed to rename to final file")?;

        tracing::info!("Gamelist saved to {}", path.display());
        Ok(())
    }

    pub fn find(&self, package: &str) -> Option<&GameProfile> {
        self.game.iter().find(|g| g.package == package)
    }

    pub fn add(&mut self, profile: GameProfile) -> Result<()> {
        if self.find(&profile.package).is_some() {
            anyhow::bail!("Game {} already exists", profile.package);
        }

        self.game.push(profile);
        Ok(())
    }

    pub fn remove(&mut self, package: &str) -> Result<()> {
        let initial_len = self.game.len();
        self.game.retain(|g| g.package != package);

        if self.game.len() == initial_len {
            anyhow::bail!("Game {} not found", package);
        }
        Ok(())
    }

    pub fn update(&mut self, package: &str, upd: GameProfileUpdate) -> Result<()> {
        if upd.fps_cap.is_some_and(|fps| fps > i32::MAX as u32) {
            anyhow::bail!("FPS cap exceeds GameManager's maximum ({})", i32::MAX);
        }
        let Some(profile) = self.game.iter_mut().find(|g| g.package == package) else {
            anyhow::bail!("Game {} not found", package);
        };

        if let Some(gov) = upd.governor {
            profile.cpu_governor = gov;
        }
        if let Some(d) = upd.dnd {
            profile.enable_dnd = d;
        }
        match (upd.fps_array, upd.target_fps) {
            (Some(arr), _) => profile.target_fps = Some(TargetFpsConfig::Array(arr)),
            (None, Some(fps)) => profile.target_fps = Some(TargetFpsConfig::Single(fps)),
            (None, None) => {}
        }
        if let Some(fps) = upd.fps_cap {
            profile.fps_cap = Some(fps).filter(|fps| *fps > 0);
        }
        if upd.refresh_rate.is_some() {
            profile.refresh_rate = upd.refresh_rate;
        }
        if let Some(m) = upd.mode {
            profile.mode = Some(m);
        }
        if upd.thermal_preset.is_some() {
            profile.thermal_preset = upd.thermal_preset;
        }
        if let Some(w) = upd.wifi_lock {
            profile.wifi_lock = w;
        }
        if let Some(s) = upd.statusbar_lock {
            profile.statusbar_lock = s;
        }
        if let Some(t) = upd.touch_boost {
            profile.touch_boost = t;
        }
        if let Some(p) = upd.power_hal {
            profile.power_hal = p;
        }
        if let Some(v) = upd.silence_vibrator {
            profile.silence_vibrator = v;
        }
        if let Some(f) = upd.freeze_rotation {
            profile.freeze_rotation = f;
        }
        Ok(())
    }
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct GameProfileUpdate {
    pub governor: Option<String>,
    pub dnd: Option<bool>,
    pub target_fps: Option<u32>,
    pub fps_cap: Option<u32>,
    pub refresh_rate: Option<u32>,
    pub mode: Option<String>,
    pub fps_array: Option<Vec<u32>>,
    pub thermal_preset: Option<String>,
    pub wifi_lock: Option<bool>,
    pub statusbar_lock: Option<bool>,
    pub touch_boost: Option<bool>,
    pub power_hal: Option<bool>,
    pub silence_vibrator: Option<bool>,
    pub freeze_rotation: Option<bool>,
}

fn deserialize_fps_cap<'de, D: serde::Deserializer<'de>>(
    deserializer: D,
) -> std::result::Result<Option<u32>, D::Error> {
    let fps = Option::<u32>::deserialize(deserializer)?;
    if fps.is_some_and(|fps| fps > i32::MAX as u32) {
        return Err(serde::de::Error::custom(
            "fps_cap must fit a non-negative Android integer",
        ));
    }
    Ok(fps.filter(|fps| *fps > 0))
}
