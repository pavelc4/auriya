//! Native Android Binder IPC adapter for Auriya.
//!
//! Provides zero-disk in-memory streaming communication with Android OS system services
//! and Stable AIDL HALs:
//! - ActivityManager / ActivityTaskManager (`IProcessObserver`, foreground task)
//! - DisplayManager & SurfaceFlingerAIDL (`IDisplayManagerCallback`, `IFpsListener`, modes)
//! - PowerManager & PowerHAL (`IPower`, ADPF `IPowerHintSession`, Battery Saver)
//! - ThermalHAL (`IThermal`, `IThermalChangedCallback`)
//! - MemtrackHAL (`IMemtrack` GPU/VRAM telemetry)
//! - GameManagerService (`IGameManagerService`)
//! - NotificationManager (`INotificationManager` DnD)

pub mod actuators;
pub mod client;
pub mod monitor;
pub mod observer;

pub use actuators::{
    DisplayEvent, DndMode, GameFpsSession, GameMode, GameModeConfiguration, GameModeInfo,
    GpuMemoryUsage, MemtrackType, PowerBoost, PowerHintSession, PowerMode, SessionHint,
    SurfaceFlingerFpsHandle, TemperatureType, ThermalHalState, ThermalThrottling,
    ThrottlingSeverity, WorkDuration, apply_dnd, apply_refresh_rate, broadcast_intent,
    cached_active_display_refresh_rate, cached_thermal_hal_state, collapse_panels,
    freeze_display_rotation, get_active_display_refresh_rate, get_animation_scales, get_game_mode,
    get_game_mode_info, get_user_preferred_display_mode, get_vibrator_capabilities,
    invalidate_display_hz_cache, is_display_rotation_frozen, is_high_touch_polling_rate_supported,
    is_interactive_binder, is_power_boost_supported, is_power_mode_supported, is_power_save_mode,
    is_statusbar_locked, is_wifi_low_latency_active, pulse_vibrator, query_binder_display_modes,
    query_binder_supported_rates, query_process_gpu_memory, query_surfaceflinger_display_modes,
    query_thermal_hal_temperatures, set_animation_scales, set_game_fps_cap, set_game_mode,
    set_game_resolution_scale, set_high_touch_polling_rate, set_power_boost, set_power_mode,
    set_power_save_mode_enabled, set_statusbar_lock, set_wifi_low_latency_lock, show_toast,
    show_toast_with_duration, silence_vibrator, start_display_event_watcher,
    start_thermal_hal_watcher, thaw_display_rotation, update_custom_game_mode_configuration,
};
pub use client::{BinderClient, ForegroundTask, is_window_floating};
pub use monitor::{BinderDescriptorCheck, verify_service_descriptors, watch_service_death};
pub use observer::{ProcessEvent, ProcessEventType, ProcessObserver};

/// Ensure Binder ProcessState is initialized on Android platforms.
pub fn ensure_initialized() -> bool {
    #[cfg(target_os = "android")]
    {
        if !rsbinder::ProcessState::is_initialized()
            && rsbinder::ProcessState::init_default().is_err()
        {
            return false;
        }
    }
    true
}

/// Ensure Binder ProcessState is initialized AND the inbound Binder thread pool is started
/// so push callbacks (`IProcessObserver`, `IThermalChangedCallback`, `IDisplayManagerCallback`,
/// `IFpsListener`) are dispatched by `rsbinder`.
pub fn ensure_thread_pool_started() -> bool {
    if !ensure_initialized() {
        return false;
    }
    #[cfg(target_os = "android")]
    {
        if let Err(e) = rsbinder::ProcessState::try_start_thread_pool() {
            tracing::warn!(
                target: "auriya::binder",
                "Failed to start Binder thread pool: {:?}",
                e
            );
            return false;
        }
    }
    true
}
