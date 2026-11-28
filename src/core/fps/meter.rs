use super::sysfs::SysfsFpsReader;
use super::types::{FpsReading, FpsSource};
use std::collections::VecDeque;
use std::time::{Duration, Instant};
use tokio::sync::{broadcast, watch};

/// Number of frames for the short-window EMA (≈ ½s at 60 fps).
const SHORT_WINDOW: usize = 30;

pub struct FpsMeter {
    ebpf_rx: Option<broadcast::Receiver<Duration>>,
    sf_rx: Option<watch::Receiver<Option<f64>>>,
    last_sf_fps: Option<(f64, Instant)>,
    frametimes: VecDeque<Duration>,
    sysfs: SysfsFpsReader,
    last_ebpf_frame: Instant,
    ebpf_timeout: Duration,
}

impl FpsMeter {
    pub fn new(ebpf_rx: Option<broadcast::Receiver<Duration>>) -> Self {
        Self::with_surfaceflinger(ebpf_rx, None)
    }

    pub fn with_surfaceflinger(
        ebpf_rx: Option<broadcast::Receiver<Duration>>,
        sf_rx: Option<watch::Receiver<Option<f64>>>,
    ) -> Self {
        let sysfs = SysfsFpsReader::new();
        tracing::debug!(
            target: "auriya::fps",
            "FPS     | sysfs={:?} ebpf={} sf_listener={}",
            sysfs.path,
            ebpf_rx.is_some(),
            sf_rx.is_some(),
        );
        Self {
            ebpf_rx,
            sf_rx,
            last_sf_fps: None,
            frametimes: VecDeque::with_capacity(SHORT_WINDOW),
            sysfs,
            last_ebpf_frame: Instant::now(),
            ebpf_timeout: Duration::from_millis(1500),
        }
    }

    /// Clear all cached readings and frame queues when exiting game
    pub fn clear(&mut self) {
        self.frametimes.clear();
        self.last_sf_fps = None;
        self.sysfs.clear();
    }

    /// Read the current FPS from the best available source:
    /// 1. Real-time eBPF frame stream
    /// 2. Event-driven `SurfaceFlingerAIDL` `IFpsListener`
    /// 3. Hardware sysfs fallback
    pub fn read(&mut self) -> Option<FpsReading> {
        let ebpf_reading = match self.ebpf_rx.as_mut() {
            Some(_) => {
                self.drain_ebpf();
                self.sample_ebpf_fps().map(|fps| FpsReading {
                    fps,
                    source: FpsSource::Ebpf,
                })
            }
            None => None,
        };

        if let Some(reading) = ebpf_reading {
            tracing::trace!(
                target: "auriya::fps",
                "FPS read | source=ebpf fps={:.1} window={}",
                reading.fps,
                self.frametimes.len()
            );
            return Some(reading);
        }

        if let Some(sf_fps) = self.sample_surfaceflinger_fps() {
            tracing::trace!(
                target: "auriya::fps",
                "FPS read | source=surfaceflinger fps={:.1}",
                sf_fps
            );
            return Some(FpsReading {
                fps: sf_fps,
                source: FpsSource::SurfaceFlinger,
            });
        }

        let sysfs_reading = self.sysfs.read();
        tracing::trace!(
            target: "auriya::fps",
            "FPS read | ebpf_idle (buffered={}, elapsed_ms={}) -> sysfs={:?}",
            self.frametimes.len(),
            self.last_ebpf_frame.elapsed().as_millis(),
            sysfs_reading.map(|r| r.fps)
        );
        sysfs_reading
    }

    fn sample_surfaceflinger_fps(&mut self) -> Option<f64> {
        if let Some(rx) = &mut self.sf_rx
            && rx.has_changed().unwrap_or(false)
            && let Some(fps) = *rx.borrow_and_update()
            && (0.1..=500.0).contains(&fps)
        {
            self.last_sf_fps = Some((fps, Instant::now()));
        }
        let (fps, at) = self.last_sf_fps?;
        if at.elapsed() <= Duration::from_secs(2) {
            Some(fps)
        } else {
            None
        }
    }

    #[inline]
    fn sample_ebpf_fps(&self) -> Option<f64> {
        match (self.frametimes.is_empty(), self.last_ebpf_frame.elapsed()) {
            (false, elapsed) if elapsed < self.ebpf_timeout => {
                let total: Duration = self.frametimes.iter().sum();
                let avg_secs = total.as_secs_f64() / self.frametimes.len() as f64;
                let raw_fps = match avg_secs {
                    secs if secs > 0.0 => 1.0 / secs,
                    _ => return None,
                };
                let valid_fps = match raw_fps {
                    fps if (0.1..=500.0).contains(&fps) => fps,
                    _ => return None,
                };
                let max_hz = crate::platform::binder::get_active_display_refresh_rate();
                let clamped_fps = match max_hz {
                    hz if hz > 0.0 && (valid_fps - hz).abs() <= 0.75 => hz,
                    hz if hz > 0.0 => valid_fps.min(hz),
                    _ => valid_fps,
                };
                Some(clamped_fps)
            }
            _ => None,
        }
    }

    fn drain_ebpf(&mut self) {
        let Some(rx) = &mut self.ebpf_rx else { return };

        let mut new_frames = false;
        loop {
            match rx.try_recv() {
                Ok(dt) => {
                    // Frame delta must be between 3ms (max ~333 FPS) and 500ms (min 2 FPS).
                    // Sub-3ms deltas are discarded back-buffers or non-vsync bursts that
                    // would artificially inflate FPS calculation beyond physical display scanout.
                    if dt >= Duration::from_millis(3) && dt < Duration::from_millis(500) {
                        self.frametimes.push_front(dt);
                        new_frames = true;
                    }
                }
                Err(broadcast::error::TryRecvError::Empty) => break,
                Err(broadcast::error::TryRecvError::Closed) => {
                    self.ebpf_rx = None;
                    break;
                }
                Err(broadcast::error::TryRecvError::Lagged(n)) => {
                    tracing::debug!(
                        target: "auriya::fps",
                        "eBPF broadcast lagged by {n} frames"
                    );
                    continue;
                }
            }
        }

        if new_frames {
            self.last_ebpf_frame = Instant::now();
            while self.frametimes.len() > SHORT_WINDOW {
                self.frametimes.pop_back();
            }
        }
    }
}
