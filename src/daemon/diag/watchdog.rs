//! Independent OS watchdog thread detecting Tokio/actuator stalls and kernel D-state waits.

use core::fmt::Write as _;
use std::fs;
use std::path::Path;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Duration;

use crate::core::logger::{DropboxTag, diag, dropbox};

const STALL_THRESHOLD_MS: u64 = 10_000;
const CHECK_INTERVAL: Duration = Duration::from_secs(2);

/// Job identifiers recorded in `DiagContext` for stall attribution.
pub const JOB_IDLE: u32 = 0;
pub const JOB_TICK: u32 = 1;
pub const JOB_ACTUATOR: u32 = 2;

/// Background watchdog detecting stalled daemon loops or blocked kernel syscalls (`wchan`).
pub struct DaemonWatchdog {
    stop: Arc<AtomicBool>,
    handle: Option<std::thread::JoinHandle<()>>,
}

impl DaemonWatchdog {
    /// Spawn the watchdog OS thread outside the Tokio runtime pool.
    pub fn spawn() -> Self {
        let stop = Arc::new(AtomicBool::new(false));
        let stop_flag = Arc::clone(&stop);
        let handle = std::thread::Builder::new()
            .name("auriya-wd".to_string())
            .spawn(move || {
                while !stop_flag.load(Ordering::Acquire) {
                    std::thread::sleep(CHECK_INTERVAL);
                    if stop_flag.load(Ordering::Acquire) {
                        break;
                    }
                    check_stall_once();
                }
            })
            .ok();
        Self { stop, handle }
    }
}

impl Drop for DaemonWatchdog {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Release);
        if let Some(h) = self.handle.take() {
            let _ = h.join();
        }
    }
}

fn check_stall_once() {
    let (age_ms, job_code) = diag().heartbeat_status();
    if job_code == JOB_IDLE || age_ms < STALL_THRESHOLD_MS {
        return;
    }

    let (job_name, key) = match job_code {
        JOB_TICK => ("daemon_tick", "stall:tick"),
        JOB_ACTUATOR => ("actuator_worker", "stall:actuator"),
        _ => ("other_job", "stall:other"),
    };

    let mut body = String::with_capacity(512);
    super::append_header(&mut body, DropboxTag::DaemonStall);
    let _ = writeln!(body, "InFlightJob: {job_name} (code={job_code})");
    let _ = writeln!(body, "StallDurationMs: {age_ms}");
    let _ = writeln!(body, "\n-- Thread wchan --\n{}", collect_task_wchans());
    let _ = dropbox().emit(DropboxTag::DaemonStall, Some(key), 60_000, &body);
}

fn collect_task_wchans() -> String {
    let mut out = String::new();
    let Ok(entries) = fs::read_dir("/proc/self/task") else {
        return out;
    };
    for entry in entries.flatten() {
        let tid = entry.file_name();
        let tid_str = tid.to_string_lossy();
        let task_dir = Path::new("/proc/self/task").join(&tid);
        let comm = fs::read_to_string(task_dir.join("comm")).unwrap_or_default();
        let wchan = fs::read_to_string(task_dir.join("wchan")).unwrap_or_default();
        let _ = writeln!(
            out,
            "tid={tid_str} comm={} wchan={}",
            comm.trim(),
            wchan.trim()
        );
    }
    out
}
