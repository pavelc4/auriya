//! Native `SurfaceFlingerAIDL` (`android.gui.ISurfaceComposer`) client and `IFpsListener` push receiver.
//!
//! Provides event-driven FPS reporting directly from SurfaceFlinger without sysfs polling
//! and display mode queries without `dumpsys display`.

use std::sync::{Arc, RwLock};
use std::time::{Duration, Instant};
use tokio::sync::watch;

pub const SURFACEFLINGER_AIDL_SERVICE: &str = "SurfaceFlingerAIDL";
pub const IFPS_LISTENER_DESCRIPTOR: &str = "android.gui.IFpsListener";

// Verified against libgui.so BpSurfaceComposer disassembly on Android 14-17
#[cfg(target_os = "android")]
const TRANSACTION_GET_PHYSICAL_DISPLAY_IDS: u32 = 6;
#[cfg(target_os = "android")]
const TRANSACTION_GET_DYNAMIC_DISPLAY_INFO_FROM_ID: u32 = 13;
#[cfg(target_os = "android")]
const TRANSACTION_ADD_FPS_LISTENER: u32 = 44;
#[cfg(target_os = "android")]
const TRANSACTION_REMOVE_FPS_LISTENER: u32 = 45;

/// Timestamped FPS sample pushed by SurfaceFlinger's `IFpsListener`.
#[derive(Debug, Clone, Copy)]
pub struct SurfaceFlingerFpsSample {
    pub fps: f64,
    pub updated_at: Instant,
}

/// Active `IFpsListener` registration with `SurfaceFlingerAIDL`.
/// Automatically unregisters itself on `Drop`.
pub struct SurfaceFlingerFpsHandle {
    #[cfg(target_os = "android")]
    listener_binder: rsbinder::SIBinder,
    latest: Arc<RwLock<Option<SurfaceFlingerFpsSample>>>,
    rx: watch::Receiver<Option<f64>>,
}

impl SurfaceFlingerFpsHandle {
    /// Register an `IFpsListener` with `SurfaceFlingerAIDL` for `task_id`
    /// (`-1` or `0` observes the global/all tasks compositor stream when supported).
    pub fn register(task_id: i32) -> Option<Self> {
        let latest = Arc::new(RwLock::new(None::<SurfaceFlingerFpsSample>));
        let (tx, rx) = watch::channel(None::<f64>);

        #[cfg(target_os = "android")]
        {
            if !crate::platform::binder::ensure_thread_pool_started() {
                return None;
            }
            let svc = rsbinder::hub::check_service(SURFACEFLINGER_AIDL_SERVICE)?;
            let proxy = svc.as_proxy()?;

            let stub = FpsListenerStub {
                latest: Arc::clone(&latest),
                tx,
            };
            let binder = rsbinder::Binder::new(stub);
            let listener_binder = rsbinder::Interface::as_binder(&binder);

            let mut data = proxy.prepare_transact(true).ok()?;
            data.write(&task_id).ok()?;
            data.write(&listener_binder).ok()?;

            let reply = proxy
                .submit_transact(TRANSACTION_ADD_FPS_LISTENER, &data, 0)
                .ok()?;
            if let Some(mut rep) = reply {
                let ex = rep.read_i32().unwrap_or(-1);
                if ex != 0 {
                    tracing::debug!(
                        target: "auriya::fps",
                        "SurfaceFlingerAIDL addFpsListener(task_id={task_id}) rejected (ex={ex})"
                    );
                    return None;
                }
            }

            tracing::info!(
                target: "auriya::fps",
                "Registered SurfaceFlingerAIDL IFpsListener (task_id={task_id})"
            );
            Some(Self {
                listener_binder,
                latest,
                rx,
            })
        }

        #[cfg(not(target_os = "android"))]
        {
            let _ = (task_id, tx, latest, rx);
            None
        }
    }

    /// Read the most recent FPS sample if it is fresher than `max_age`.
    pub fn read_fresh(&self, max_age: Duration) -> Option<f64> {
        let guard = self.latest.read().ok()?;
        let sample = (*guard)?;
        if sample.updated_at.elapsed() <= max_age && (0.1..=500.0).contains(&sample.fps) {
            Some(sample.fps)
        } else {
            None
        }
    }

    /// Clear cached reading when exiting a game session.
    pub fn clear(&self) {
        if let Ok(mut guard) = self.latest.write() {
            *guard = None;
        }
    }

    /// Subscribe to push updates as a Tokio `watch::Receiver`.
    pub fn subscribe(&self) -> watch::Receiver<Option<f64>> {
        self.rx.clone()
    }
}

impl Drop for SurfaceFlingerFpsHandle {
    fn drop(&mut self) {
        #[cfg(target_os = "android")]
        if let Some(svc) = rsbinder::hub::check_service(SURFACEFLINGER_AIDL_SERVICE)
            && let Some(proxy) = svc.as_proxy()
            && let Ok(mut data) = proxy.prepare_transact(true)
            && data.write(&self.listener_binder).is_ok()
        {
            let _ = proxy.submit_transact(TRANSACTION_REMOVE_FPS_LISTENER, &data, 0);
        }
    }
}

#[cfg(target_os = "android")]
struct FpsListenerStub {
    latest: Arc<RwLock<Option<SurfaceFlingerFpsSample>>>,
    tx: watch::Sender<Option<f64>>,
}

#[cfg(target_os = "android")]
impl rsbinder::Remotable for FpsListenerStub {
    fn descriptor() -> &'static str {
        IFPS_LISTENER_DESCRIPTOR
    }

    fn on_transact(
        &self,
        code: rsbinder::TransactionCode,
        reader: &mut rsbinder::Parcel,
        _reply: &mut rsbinder::Parcel,
    ) -> rsbinder::Result<()> {
        // BnFpsListener::onTransact: transaction 1 = oneway void onFpsReported(float fps)
        if code != 1 {
            return Err(rsbinder::StatusCode::UnknownTransaction);
        }
        let fps = reader.read_f32()? as f64;
        if fps.is_finite() && (0.1..=500.0).contains(&fps) {
            if let Ok(mut guard) = self.latest.write() {
                *guard = Some(SurfaceFlingerFpsSample {
                    fps,
                    updated_at: Instant::now(),
                });
            }
            self.tx.send_replace(Some(fps));
        }
        Ok(())
    }

    fn on_dump(&self, _writer: &mut dyn std::io::Write, _args: &[String]) -> rsbinder::Result<()> {
        Ok(())
    }
}

/// Query supported display modes directly from `SurfaceFlingerAIDL`
/// (`getPhysicalDisplayIds` -> `getDynamicDisplayInfoFromId`).
pub fn query_surfaceflinger_display_modes() -> Option<Vec<crate::platform::display::DisplayMode>> {
    #[cfg(target_os = "android")]
    {
        if !crate::platform::binder::ensure_initialized() {
            return None;
        }
        let svc = rsbinder::hub::check_service(SURFACEFLINGER_AIDL_SERVICE)?;
        let proxy = svc.as_proxy()?;

        // 1. getPhysicalDisplayIds() -> long[]
        let data = proxy.prepare_transact(true).ok()?;
        let mut rep = proxy
            .submit_transact(TRANSACTION_GET_PHYSICAL_DISPLAY_IDS, &data, 0)
            .ok()??;
        let ex = rep.read_i32().ok()?;
        if ex != 0 {
            return None;
        }
        let id_count = rep.read_i32().ok()?;
        if id_count <= 0 {
            return None;
        }
        let primary_id = rep.read_i64().ok()?;

        // 2. getDynamicDisplayInfoFromId(long displayId) -> DynamicDisplayInfo
        let mut info_data = proxy.prepare_transact(true).ok()?;
        info_data.write(&primary_id).ok()?;
        let mut info_rep = proxy
            .submit_transact(TRANSACTION_GET_DYNAMIC_DISPLAY_INFO_FROM_ID, &info_data, 0)
            .ok()??;
        let info_ex = info_rep.read_i32().ok()?;
        if info_ex != 0 {
            return None;
        }

        // Scan parcel for valid DisplayMode (width, height, peakRefreshRate/vsyncRate) tuples
        let size = info_rep.data_size();
        let mut modes = Vec::new();
        let mut pos = 0;
        let mut next_id = 1u32;
        while pos + 16 <= size {
            info_rep.set_data_position(pos);
            if let (Ok(w), Ok(h), Ok(fps), Ok(vsync)) = (
                info_rep.read_i32(),
                info_rep.read_i32(),
                info_rep.read_f32(),
                info_rep.read_f32(),
            ) && (360..=4320).contains(&w)
                && (360..=8192).contains(&h)
                && (23.9..=360.1).contains(&fps)
                && (fps - vsync).abs() < 0.5
            {
                let fps_round = fps.round() as u32;
                if !modes
                    .iter()
                    .any(|m: &crate::platform::display::DisplayMode| {
                        m.width == w as u32
                            && m.height == h as u32
                            && (m.fps.round() as u32) == fps_round
                    })
                {
                    modes.push(crate::platform::display::DisplayMode {
                        id: next_id,
                        width: w as u32,
                        height: h as u32,
                        fps,
                    });
                    next_id += 1;
                }
            }
            pos += 4;
        }

        (!modes.is_empty()).then_some(modes)
    }

    #[cfg(not(target_os = "android"))]
    {
        None
    }
}
