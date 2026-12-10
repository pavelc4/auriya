//! Zero-allocation runtime correlation IDs and heartbeat tracking.

use core::fmt::{self, Write};
use std::sync::OnceLock;
use std::sync::atomic::{AtomicU32, AtomicU64, Ordering};

use super::formatter::get_boottime_ns;

const HEX_LOWER: &[u8; 16] = b"0123456789abcdef";

/// Encode a 32-bit integer into 8 lowercase ASCII hex bytes.
#[inline]
pub fn encode_u32_hex(val: u32) -> [u8; 8] {
    let mut out = [b'0'; 8];
    let mut i = 0;
    while i < 8 {
        let shift = (7 - i) * 4;
        out[i] = HEX_LOWER[((val >> shift) & 0xF) as usize];
        i += 1;
    }
    out
}

/// Generate a non-zero random 32-bit correlation identifier encoded as 8 hex bytes.
fn generate_hex_id() -> (u32, [u8; 8]) {
    let bytes = *uuid::Uuid::new_v4().as_bytes();
    let raw = u32::from_be_bytes([bytes[0], bytes[1], bytes[2], bytes[3]]);
    let val = if raw == 0 { 1 } else { raw };
    (val, encode_u32_hex(val))
}

/// Process-wide diagnostic correlation context shared across tracing, watchdog, and DropBox.
pub struct DiagContext {
    run_id_raw: u32,
    run_id_hex: [u8; 8],
    active_session: AtomicU64,
    active_user_id: AtomicU32,
    seq: AtomicU64,
    last_heartbeat_ns: AtomicU64,
    in_flight_job: AtomicU32,
}

impl DiagContext {
    /// Create a fresh correlation context with a generated `run_id`.
    pub fn new() -> Self {
        let (run_id_raw, run_id_hex) = generate_hex_id();
        Self {
            run_id_raw,
            run_id_hex,
            active_session: AtomicU64::new(0),
            active_user_id: AtomicU32::new(0),
            seq: AtomicU64::new(0),
            last_heartbeat_ns: AtomicU64::new(get_boottime_ns()),
            in_flight_job: AtomicU32::new(0),
        }
    }

    /// Fixed 8-byte ASCII hex slice identifying this daemon execution.
    #[inline]
    pub fn run_id_bytes(&self) -> &[u8; 8] {
        &self.run_id_hex
    }

    /// Return `run_id` as `&str`.
    #[inline]
    pub fn run_id_str(&self) -> &str {
        core::str::from_utf8(&self.run_id_hex).unwrap_or("00000000")
    }

    /// Raw non-zero 32-bit `run_id`.
    #[inline]
    pub fn run_id_raw(&self) -> u32 {
        self.run_id_raw
    }

    /// Start a new game session correlation ID and store its Android user ID.
    pub fn start_session(&self, user_id: u32) -> [u8; 8] {
        let (val, hex) = generate_hex_id();
        self.active_session.store(val as u64, Ordering::Release);
        self.active_user_id.store(user_id, Ordering::Release);
        hex
    }

    /// Clear the active game session correlation ID.
    pub fn end_session(&self) {
        self.active_session.store(0, Ordering::Release);
        self.active_user_id.store(0, Ordering::Release);
    }

    /// Current raw session ID (`0` when no game session is active).
    #[inline]
    pub fn session_raw(&self) -> u32 {
        self.active_session.load(Ordering::Acquire) as u32
    }

    /// Current Android user ID recorded for the active session.
    #[inline]
    pub fn session_user_id(&self) -> u32 {
        self.active_user_id.load(Ordering::Acquire)
    }

    /// Allocate the next monotonic event sequence number.
    #[inline]
    pub fn next_seq(&self) -> u64 {
        self.seq.fetch_add(1, Ordering::Relaxed).wrapping_add(1)
    }

    /// Current monotonic event sequence number without incrementing.
    #[inline]
    pub fn current_seq(&self) -> u64 {
        self.seq.load(Ordering::Relaxed)
    }

    /// Record a live heartbeat timestamp from the main loop or actuator worker.
    #[inline]
    pub fn beat_heartbeat(&self, job_code: u32) {
        self.last_heartbeat_ns
            .store(get_boottime_ns(), Ordering::Release);
        self.in_flight_job.store(job_code, Ordering::Release);
    }

    /// Mark whether an active job/tick is currently executing (`0` = idle).
    #[inline]
    pub fn set_in_flight_job(&self, job_code: u32) {
        self.in_flight_job.store(job_code, Ordering::Release);
        self.last_heartbeat_ns
            .store(get_boottime_ns(), Ordering::Release);
    }

    /// Return `(elapsed_ms_since_beat, in_flight_job_code)`.
    #[inline]
    pub fn heartbeat_status(&self) -> (u64, u32) {
        let job = self.in_flight_job.load(Ordering::Acquire);
        let last = self.last_heartbeat_ns.load(Ordering::Acquire);
        let now = get_boottime_ns();
        let age_ms = now.saturating_sub(last) / 1_000_000;
        (age_ms, job)
    }

    /// Format correlation tags (`run=... [sess=...] seq=...`) directly into `w` with zero heap allocs.
    #[inline]
    pub fn write_prefix<W: Write>(&self, w: &mut W, seq: u64) -> fmt::Result {
        w.write_str("run=")?;
        w.write_str(self.run_id_str())?;
        let sess = self.session_raw();
        if sess != 0 {
            let sess_hex = encode_u32_hex(sess);
            let sess_str = core::str::from_utf8(&sess_hex).unwrap_or("00000000");
            w.write_str(" sess=")?;
            w.write_str(sess_str)?;
        }
        write!(w, " seq={seq}")
    }
}

impl Default for DiagContext {
    fn default() -> Self {
        Self::new()
    }
}

/// Global singleton correlation context used by `DmesgLayer`, panic/signal hooks, and daemon.
pub fn diag() -> &'static DiagContext {
    static INSTANCE: OnceLock<DiagContext> = OnceLock::new();
    INSTANCE.get_or_init(DiagContext::new)
}

const RENDERER_LIB_PATTERNS: &[&str] = &[
    "libEGL",
    "libGLES",
    "libvulkan",
    "libunity",
    "libil2cpp",
    "libUE4",
    "libUnreal",
    "libhwui",
    "libgui",
    "libsurfaceflinger",
];

/// Filter `/proc/<pid>/maps` content down to executable/read-only segments belonging
/// to graphics and game engine libraries. Returns `(filtered_lines, skipped_count)`.
pub fn filter_renderer_maps_str(maps_content: &str) -> (String, usize) {
    let mut kept = String::new();
    let mut skipped = 0usize;

    for line in maps_content.lines() {
        let mut fields = line.split_ascii_whitespace();
        let _addr = fields.next();
        let perms = fields.next().unwrap_or("");
        let is_code_or_ro = perms.starts_with("r-x") || perms.starts_with("r--");
        let is_renderer =
            is_code_or_ro && RENDERER_LIB_PATTERNS.iter().any(|pat| line.contains(pat));

        if is_renderer {
            kept.push_str(line);
            kept.push('\n');
        } else {
            skipped += 1;
        }
    }

    (kept, skipped)
}
