use std::collections::VecDeque;
use std::time::{Duration, Instant};

#[derive(Debug, Clone)]
pub enum TargetFps {
    Single(u32),
    Array(Vec<u32>),
}

impl Default for TargetFps {
    fn default() -> Self {
        Self::Single(60)
    }
}

impl TargetFps {
    /// Keep FAS targets within a native FPS cap without changing adaptive target order.
    pub fn cap_at(&mut self, cap: u32) {
        match self {
            Self::Single(fps) => *fps = (*fps).min(cap),
            Self::Array(values) => {
                for fps in values {
                    *fps = (*fps).min(cap);
                }
            }
        }
    }

    pub fn as_slice(&self) -> &[u32] {
        match self {
            Self::Single(v) => std::slice::from_ref(v),
            Self::Array(arr) => arr.as_slice(),
        }
    }

    pub fn values(&self) -> Vec<u32> {
        self.as_slice().to_vec()
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum BufferState {
    Unusable,
    Usable,
}

const WARMUP: Duration = Duration::from_millis(500);
const MIN_FRAMES_FOR_USABLE: usize = 5;

#[derive(Debug)]
pub struct FrameBuffer {
    pub frametimes: VecDeque<Duration>,
    pub real_frametimes: VecDeque<Duration>,
    pub current_fps_long: f64,
    pub current_fps_short: f64,
    pub target_fps: Option<u32>,
    target_fps_config: TargetFps,
    pub state: BufferState,
    last_update: Instant,
    unusable_since: Option<Instant>,
    sum_long_ns: u128,
    sum_short_ns: u128,
    short_window_cap: usize,
}

impl FrameBuffer {
    pub fn new(target_fps_config: TargetFps) -> Self {
        Self {
            frametimes: VecDeque::with_capacity(720),
            real_frametimes: VecDeque::with_capacity(720),
            current_fps_long: 0.0,
            current_fps_short: 0.0,
            target_fps: None,
            target_fps_config,
            state: BufferState::Unusable,
            last_update: Instant::now(),
            unusable_since: Some(Instant::now()),
            sum_long_ns: 0,
            sum_short_ns: 0,
            short_window_cap: 60,
        }
    }

    #[inline]
    fn push_frametime_tracked(&mut self, dt: Duration, max_frames: usize) {
        let short_target = self.target_fps.unwrap_or(60) as usize;
        let cap_changed = short_target != self.short_window_cap;

        while self.frametimes.len() >= max_frames {
            if let Some(evicted) = self.frametimes.pop_back() {
                let ns = evicted.as_nanos();
                self.sum_long_ns = self.sum_long_ns.saturating_sub(ns);
                if !cap_changed && self.frametimes.len() < self.short_window_cap {
                    self.sum_short_ns = self.sum_short_ns.saturating_sub(ns);
                }
            }
        }

        let dt_ns = dt.as_nanos();
        self.frametimes.push_front(dt);
        self.sum_long_ns = self.sum_long_ns.saturating_add(dt_ns);

        match (cap_changed, short_target) {
            (_, 0) => {
                self.short_window_cap = 0;
                self.sum_short_ns = 0;
            }
            (true, cap) => {
                self.short_window_cap = cap;
                self.sum_short_ns = self
                    .frametimes
                    .iter()
                    .take(cap)
                    .map(Duration::as_nanos)
                    .sum();
            }
            (false, cap) => {
                self.sum_short_ns = self.sum_short_ns.saturating_add(dt_ns);
                if let Some(shifted_out) = self.frametimes.get(cap) {
                    self.sum_short_ns = self.sum_short_ns.saturating_sub(shifted_out.as_nanos());
                }
            }
        }
    }

    pub fn push(&mut self, frametime: Duration) {
        if frametime < Duration::from_millis(3) {
            return;
        }
        self.last_update = Instant::now();

        let max_frames = self.target_fps.unwrap_or(144) as usize * 5;
        while self.real_frametimes.len() >= max_frames {
            self.real_frametimes.pop_back();
        }

        self.push_frametime_tracked(frametime, max_frames);
        self.real_frametimes.push_front(frametime);
        self.update_fps();
        self.try_become_usable();
        self.detect_target_fps();
    }

    /// Synthesize a frametime from the time elapsed since the last real frame.
    /// Called by the controller's jank path (no frame received within timeout)
    /// — keeps the buffer responsive to stalls instead of silently freezing.
    /// Mirrors fas-rs `additional_frametime()`.
    pub fn additional_frametime(&mut self) {
        let dt = self.last_update.elapsed();
        if dt.is_zero() {
            return;
        }
        // Bound the synthesized value so a long idle gap (app paused, screen off)
        // does not poison the long-window average for several seconds.
        let capped = dt.min(Duration::from_millis(500));
        let max_frames = self.target_fps.unwrap_or(144) as usize * 5;
        self.push_frametime_tracked(capped, max_frames);
        self.update_fps();
    }

    pub fn mark_unusable(&mut self) {
        self.state = BufferState::Unusable;
        self.unusable_since = Some(Instant::now());
    }

    pub fn reset_governor(&mut self) {
        self.frametimes.clear();
        self.sum_long_ns = 0;
        self.sum_short_ns = 0;
        self.current_fps_long = 0.0;
        self.current_fps_short = 0.0;
        self.mark_unusable();
    }

    pub fn clear(&mut self) {
        self.frametimes.clear();
        self.real_frametimes.clear();
        self.sum_long_ns = 0;
        self.sum_short_ns = 0;
        self.short_window_cap = 60;
        self.current_fps_long = 0.0;
        self.current_fps_short = 0.0;
        self.target_fps = None;
        self.mark_unusable();
    }

    pub fn time_since_last_frame(&self) -> Duration {
        self.last_update.elapsed()
    }

    pub fn recent_frametimes(&self, n: usize) -> Vec<Duration> {
        self.frametimes.iter().take(n).copied().collect()
    }

    /// Returns up to `n` recent real presented frametimes.
    /// Excludes synthetic stalls injected by FAS governor (`additional_frametime`),
    /// ensuring telemetry APIs (`GET_STATS`, `STREAM_STATS`) reflect true render rate.
    pub fn recent_real_frametimes(&self, n: usize) -> Vec<Duration> {
        self.real_frametimes.iter().take(n).copied().collect()
    }

    pub fn copy_recent_real_frametimes_secs(&self, out: &mut [f64]) -> usize {
        let count = out.len().min(self.real_frametimes.len());
        for (i, dt) in self.real_frametimes.iter().take(count).enumerate() {
            out[i] = dt.as_secs_f64();
        }
        count
    }

    /// Copy newest real presented frametimes covering up to `window_secs` of wall time
    /// (at least `min_frames` when available) so HUD stats respond rapidly across any FPS.
    pub fn copy_recent_real_frametimes_within(
        &self,
        window_secs: f64,
        min_frames: usize,
        out: &mut [f64],
    ) -> usize {
        let limit = out.len().min(self.real_frametimes.len());
        let mut count = 0;
        let mut accum = 0.0;
        for dt in self.real_frametimes.iter().take(limit) {
            let secs = dt.as_secs_f64();
            if secs <= 0.0 {
                continue;
            }
            out[count] = secs;
            count += 1;
            accum += secs;
            if count >= min_frames && accum >= window_secs {
                break;
            }
        }
        count
    }

    /// Update target FPS configuration without discarding real frame telemetry.
    pub fn set_target_fps_config(&mut self, mut config: TargetFps) {
        if let TargetFps::Array(ref mut arr) = config {
            arr.sort_unstable();
            arr.dedup();
        }
        self.target_fps_config = config;
        self.detect_target_fps();
    }

    /// Newest frame in the ring (front), or None if empty.
    /// The controller's P-loop normalises against this single sample, not the
    /// long-window average, so frame spikes drive an immediate response.
    pub fn last_frametime(&self) -> Option<Duration> {
        self.frametimes.front().copied()
    }

    #[inline]
    fn update_fps(&mut self) {
        let len = self.frametimes.len();
        if len == 0 {
            return;
        }

        self.current_fps_long = match self.sum_long_ns {
            0 => 0.0,
            ns => len as f64 / (ns as f64 * 1e-9),
        };

        let short_target = self.target_fps.unwrap_or(60) as usize;
        if short_target != self.short_window_cap {
            self.short_window_cap = short_target;
            self.sum_short_ns = self
                .frametimes
                .iter()
                .take(short_target)
                .map(Duration::as_nanos)
                .sum();
        }
        let short_count = short_target.min(len);
        self.current_fps_short = match (short_count, self.sum_short_ns) {
            (0, _) | (_, 0) => 0.0,
            (count, ns) => count as f64 / (ns as f64 * 1e-9),
        };
    }

    fn try_become_usable(&mut self) {
        if self.state == BufferState::Unusable
            && let Some(since) = self.unusable_since
            && since.elapsed() >= WARMUP
            && self.frametimes.len() >= MIN_FRAMES_FOR_USABLE
        {
            self.state = BufferState::Usable;
            self.unusable_since = None;
        }
    }

    fn detect_target_fps(&mut self) {
        let targets = self.target_fps_config.as_slice();
        if targets.is_empty() {
            return;
        }

        let current_fps = self.current_fps_long;

        let min_fps = match targets {
            [single] => (*single / 2).clamp(15, 30) as f64,
            _ => (targets.first().unwrap_or(&30).saturating_sub(10).max(10)) as f64,
        };
        if !self.frametimes.is_empty() && current_fps < min_fps {
            if self.target_fps.take().is_some() {
                self.reset_governor();
            }
            return;
        }

        if let [single] = targets {
            let target = *single;
            if self.target_fps == Some(target) {
                return;
            }
            if self.target_fps.is_some() {
                self.reset_governor();
            }
            self.target_fps = Some(target);
            return;
        }

        // Top-down / nearest target matching with tolerance (+3.0 FPS).
        // Prevents the midpoint threshold trap on loading screens.
        let mut chosen = None;
        for &target in targets {
            if current_fps <= f64::from(target) + 3.0 {
                chosen = Some(target);
                break;
            }
        }
        let new_target = chosen.or_else(|| targets.last().copied());

        if new_target == self.target_fps {
            return;
        }

        if let Some(t) = new_target {
            tracing::debug!(
                target: "auriya::fas",
                "FAS    | Target FPS: {} (current: {:.1})",
                t,
                current_fps
            );
        }

        if self.target_fps.is_some() {
            self.reset_governor();
        }
        self.target_fps = new_target;
    }
}
