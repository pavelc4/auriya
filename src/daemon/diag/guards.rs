//! Single-instance locking, async-signal-safe crash markers, and unclean exit recovery.

use core::fmt::Write as _;
use std::fs::{self, File, OpenOptions, TryLockError};
use std::io::Write;
use std::path::{Path, PathBuf};

use anyhow::{Context, Result, bail};

use crate::common::{
    ALIVE_MARKER_FILE, DROPBOX_DIR, LOCK_FILE, LOG_DIR, LOG_FILE, SIGNAL_MARKER_FILE,
};
use crate::core::logger::{
    DropboxStore, DropboxTag, diag, encode_u32_hex, get_boottime_secs, read_tail_lines,
};

/// Exclusive non-blocking file lock preventing concurrent daemon instances from fighting over sysfs.
/// Explicitly unlocks on drop so a concurrent `fork()` + `exec` window cannot pin the open file
/// description lock after the guard drops.
pub struct FlockGuard {
    file: File,
}

impl FlockGuard {
    /// Acquire `LOCK_FILE` exclusively; returns a descriptive error naming the holder PID if locked.
    pub fn acquire_default() -> Result<Self> {
        Self::acquire_at(LOCK_FILE)
    }

    /// Acquire an exclusive non-blocking advisory lock at `path`.
    pub fn acquire_at<P: AsRef<Path>>(path: P) -> Result<Self> {
        let path = path.as_ref();
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent)?;
        }
        let mut file = OpenOptions::new()
            .read(true)
            .write(true)
            .create(true)
            .truncate(false)
            .open(path)?;

        match file.try_lock() {
            Ok(()) => {}
            Err(TryLockError::WouldBlock) => {
                let holder = fs::read_to_string(path).unwrap_or_default();
                let holder = holder.trim();
                if holder.is_empty() {
                    bail!(
                        "Another auriya daemon instance already holds {}",
                        path.display()
                    );
                }
                bail!(
                    "Another auriya daemon instance is already running (PID={holder}, lock={})",
                    path.display()
                );
            }
            Err(TryLockError::Error(err)) => {
                return Err(err)
                    .with_context(|| format!("Failed to acquire lock at {}", path.display()));
            }
        }

        let _ = file.set_len(0);
        let _ = writeln!(file, "{}", std::process::id());
        let _ = file.flush();
        Ok(Self { file })
    }
}

impl Drop for FlockGuard {
    fn drop(&mut self) {
        let _ = self.file.unlock();
    }
}

/// Manages `alive.marker` and inspects leftover crash/signal markers from previous daemon runs.
pub struct BootGuard {
    alive_path: PathBuf,
}

impl BootGuard {
    /// Inspect previous crash or unclean exit markers using the default runtime paths,
    /// record any findings into DropBox, and write a fresh live marker for this run.
    pub fn initialize_default() -> Self {
        let store = crate::core::logger::dropbox();
        let _ = Self::inspect_previous_run_in(
            Path::new(ALIVE_MARKER_FILE),
            Path::new(SIGNAL_MARKER_FILE),
            Path::new(LOG_FILE),
            Path::new("/sys/fs/pstore"),
            store,
        );
        Self::create_at(ALIVE_MARKER_FILE)
    }

    /// Create an alive marker at `alive_path` for unit testing or runtime tracking.
    pub fn create_at<P: Into<PathBuf>>(alive_path: P) -> Self {
        let alive_path = alive_path.into();
        if let Some(parent) = alive_path.parent() {
            let _ = fs::create_dir_all(parent);
        }
        let ctx = diag();
        let uptime = get_boottime_secs();
        let content = format!(
            "run_id={}\npid={}\nboottime={uptime:.6}\n",
            ctx.run_id_str(),
            std::process::id()
        );
        let _ = fs::write(&alive_path, content);
        Self { alive_path }
    }

    /// Check for leftover `signal.marker` or `alive.marker` from an abrupt death and write
    /// a post-mortem DropBox snapshot if found. Returns the tag emitted if any.
    pub fn inspect_previous_run_in(
        alive_path: &Path,
        signal_path: &Path,
        daemon_log_path: &Path,
        pstore_dir: &Path,
        store: &DropboxStore,
    ) -> Option<DropboxTag> {
        if let Ok(sig_raw) = fs::read_to_string(signal_path) {
            return Some(emit_signal_recovery(
                alive_path,
                signal_path,
                daemon_log_path,
                store,
                &sig_raw,
            ));
        }

        if let Ok(alive_raw) = fs::read_to_string(alive_path) {
            return Some(emit_unclean_exit_recovery(
                alive_path,
                daemon_log_path,
                pstore_dir,
                store,
                &alive_raw,
            ));
        }

        None
    }

    /// Remove `alive.marker` during graceful `SIGTERM`/`SIGINT` shutdown.
    pub fn mark_clean_shutdown(&self) {
        let _ = fs::remove_file(&self.alive_path);
    }
}

fn emit_signal_recovery(
    alive_path: &Path,
    signal_path: &Path,
    daemon_log_path: &Path,
    store: &DropboxStore,
    sig_raw: &str,
) -> DropboxTag {
    let _ = fs::remove_file(signal_path);
    let _ = fs::remove_file(alive_path);

    let mut body = String::with_capacity(1024);
    let _ = writeln!(body, "Tag: {}", DropboxTag::DaemonSignal.as_str());
    let _ = writeln!(body, "DetectedAtUptime: [{:>12.6}]", get_boottime_secs());
    let _ = writeln!(body, "\n-- Signal Marker --\n{}", sig_raw.trim());

    let tail = read_tail_lines(daemon_log_path, 40);
    if !tail.is_empty() {
        let _ = writeln!(body, "\n-- Last daemon.log Lines --\n{tail}");
    }
    if let Some(tomb) = read_newest_matching_tombstone(Path::new("/data/tombstones")) {
        let _ = writeln!(body, "\n-- Latest Android Tombstone Summary --\n{tomb}");
    }

    let _ = store.emit(DropboxTag::DaemonSignal, None, 0, &body);
    DropboxTag::DaemonSignal
}

fn emit_unclean_exit_recovery(
    alive_path: &Path,
    daemon_log_path: &Path,
    pstore_dir: &Path,
    store: &DropboxStore,
    alive_raw: &str,
) -> DropboxTag {
    let _ = fs::remove_file(alive_path);

    let mut body = String::with_capacity(1024);
    let _ = writeln!(body, "Tag: {}", DropboxTag::DaemonUncleanExit.as_str());
    let _ = writeln!(body, "DetectedAtUptime: [{:>12.6}]", get_boottime_secs());
    let _ = writeln!(
        body,
        "Evidence: alive.marker remained without clean shutdown removal"
    );
    let _ = writeln!(body, "\n-- Previous Run Marker --\n{}", alive_raw.trim());

    let tail = read_tail_lines(daemon_log_path, 40);
    if !tail.is_empty() {
        let _ = writeln!(body, "\n-- Last daemon.log Lines --\n{tail}");
    }

    let pstore_snippet = read_pstore_excerpt(pstore_dir);
    if !pstore_snippet.is_empty() {
        let _ = writeln!(body, "\n-- pstore / console-ramoops --\n{pstore_snippet}");
    }

    let dmesg_oom = super::collect_filtered_dmesg(
        &[
            "out of memory",
            "killed process",
            "lowmemorykiller",
            "panic",
            "auriya",
            "avc: denied",
        ],
        25,
    );
    if !dmesg_oom.is_empty() {
        let _ = writeln!(body, "\n-- dmesg (OOM / LMK / Panic / AVC) --\n{dmesg_oom}");
    }

    let _ = store.emit(DropboxTag::DaemonUncleanExit, None, 0, &body);
    DropboxTag::DaemonUncleanExit
}

/// Async-signal-safe native crash signal guard (`SIGSEGV`, `SIGABRT`, `SIGBUS`, `SIGILL`).
pub struct SignalGuard;

/// NUL-terminated path matching `SIGNAL_MARKER_FILE` for syscall `open` inside signal context.
const SIGNAL_MARKER_CSTR: &[u8] = b"/data/adb/auriya/signal.marker\0";

impl SignalGuard {
    /// Register `SA_SIGINFO | SA_RESETHAND` signal handlers for fatal native fault signals.
    pub fn install() {
        let _ = fs::create_dir_all(LOG_DIR);
        let _ = fs::create_dir_all(DROPBOX_DIR);

        let signals = [libc::SIGSEGV, libc::SIGABRT, libc::SIGBUS, libc::SIGILL];
        for sig in signals {
            let mut sa = std::mem::MaybeUninit::<libc::sigaction>::zeroed();
            // SAFETY: `sa` is valid stack storage zeroed cleanly via `MaybeUninit`.
            unsafe {
                let ptr = sa.as_mut_ptr();
                (*ptr).sa_sigaction = handle_crash_signal as *const () as usize;
                (*ptr).sa_flags = libc::SA_SIGINFO | libc::SA_RESETHAND;
                libc::sigemptyset(&mut (*ptr).sa_mask);
                libc::sigaction(sig, ptr, core::ptr::null_mut());
            }
        }
    }
}

/// Async-signal-safe signal handler writing a minimal fault marker before re-raising default signal.
extern "C" fn handle_crash_signal(
    sig: libc::c_int,
    info: *const libc::siginfo_t,
    _ucontext: *const libc::c_void,
) {
    // Only async-signal-safe primitives (stack buffers, atomics, raw syscalls) allowed here.
    let mut buf = [0u8; 256];
    let mut pos = 0usize;

    pos = append_bytes(&mut buf, pos, b"sig=");
    pos = append_i64(&mut buf, pos, sig as i64);
    pos = append_bytes(&mut buf, pos, b"\nsi_addr=0x");
    let fault_addr = if !info.is_null() {
        // SAFETY: `info` is provided by kernel `SA_SIGINFO` delivery and checked non-null.
        unsafe { (*info).si_addr() as usize }
    } else {
        0
    };
    pos = append_hex_usize(&mut buf, pos, fault_addr);

    pos = append_bytes(&mut buf, pos, b"\npid=");
    // SAFETY: `getpid` is async-signal-safe per POSIX.
    let pid = unsafe { libc::getpid() };
    pos = append_i64(&mut buf, pos, pid as i64);

    let ctx = diag();
    pos = append_bytes(&mut buf, pos, b"\nrun_id=");
    pos = append_bytes(&mut buf, pos, ctx.run_id_bytes());

    let sess = ctx.session_raw();
    pos = append_bytes(&mut buf, pos, b"\nsess_id=");
    if sess == 0 {
        pos = append_bytes(&mut buf, pos, b"none");
    } else {
        let sess_hex = encode_u32_hex(sess);
        pos = append_bytes(&mut buf, pos, &sess_hex);
    }

    pos = append_bytes(&mut buf, pos, b"\nseq=");
    pos = append_i64(&mut buf, pos, ctx.current_seq() as i64);
    pos = append_bytes(&mut buf, pos, b"\n");

    let path_ptr = SIGNAL_MARKER_CSTR.as_ptr() as *const libc::c_char;
    // SAFETY: `path_ptr` is static NUL-terminated ASCII, and `open`/`write`/`close` are async-signal-safe.
    unsafe {
        let fd = libc::open(
            path_ptr,
            libc::O_WRONLY | libc::O_CREAT | libc::O_TRUNC,
            0o644,
        );
        if fd >= 0 {
            let mut written = 0usize;
            while written < pos {
                let n = libc::write(
                    fd,
                    buf.as_ptr().add(written) as *const libc::c_void,
                    pos - written,
                );
                if n <= 0 {
                    break;
                }
                written += n as usize;
            }
            libc::close(fd);
        }
        // Handler was registered with SA_RESETHAND, so re-raising delivers default core/tombstone.
        libc::raise(sig);
    }
}

#[inline]
fn append_bytes(buf: &mut [u8], pos: usize, src: &[u8]) -> usize {
    let rem = buf.len().saturating_sub(pos);
    let n = src.len().min(rem);
    buf[pos..pos + n].copy_from_slice(&src[..n]);
    pos + n
}

#[inline]
fn append_i64(buf: &mut [u8], pos: usize, mut val: i64) -> usize {
    let mut cur = pos;
    if val < 0 {
        cur = append_bytes(buf, cur, b"-");
        val = val.wrapping_neg();
    }
    let mut tmp = [0u8; 20];
    let mut i = tmp.len();
    let mut u = val as u64;
    if u == 0 {
        return append_bytes(buf, cur, b"0");
    }
    while u > 0 {
        i -= 1;
        tmp[i] = b'0' + (u % 10) as u8;
        u /= 10;
    }
    append_bytes(buf, cur, &tmp[i..])
}

#[inline]
fn append_hex_usize(buf: &mut [u8], pos: usize, val: usize) -> usize {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    let bits = core::mem::size_of::<usize>() * 8;
    let mut cur = pos;
    let mut started = false;
    let mut shift = bits;
    while shift >= 4 {
        shift -= 4;
        let nib = (val >> shift) & 0xF;
        if nib != 0 || started || shift == 0 {
            started = true;
            cur = append_bytes(buf, cur, &[HEX[nib]]);
        }
    }
    cur
}

fn read_pstore_excerpt(pstore_dir: &Path) -> String {
    let Ok(entries) = fs::read_dir(pstore_dir) else {
        return String::new();
    };
    let mut out = String::new();
    for entry in entries.flatten() {
        let p = entry.path();
        if !p.is_file() {
            continue;
        }
        let name = p.file_name().and_then(|n| n.to_str()).unwrap_or_default();
        if !name.contains("ramoops") && !name.contains("dmesg") {
            continue;
        }
        let tail = read_tail_lines(&p, 30);
        if !tail.is_empty() {
            let _ = writeln!(out, "[{name}]\n{tail}");
        }
    }
    out
}

fn read_newest_matching_tombstone(dir: &Path) -> Option<String> {
    use std::io::{BufRead, BufReader};

    let entries = fs::read_dir(dir).ok()?;
    let mut candidates: Vec<(std::time::SystemTime, PathBuf)> = entries
        .flatten()
        .filter_map(|e| {
            let p = e.path();
            if !p.is_file() {
                return None;
            }
            let mtime = e.metadata().ok()?.modified().ok()?;
            Some((mtime, p))
        })
        .collect();
    candidates.sort_by_key(|a| std::cmp::Reverse(a.0));

    for (_, p) in candidates.into_iter().take(4) {
        let Ok(file) = File::open(&p) else {
            continue;
        };
        let reader = BufReader::new(file);
        let mut head = String::new();
        let mut matches_auriya = false;
        for line in reader.lines().take(35).map_while(Result::ok) {
            if line.contains("auriya") {
                matches_auriya = true;
            }
            head.push_str(&line);
            head.push('\n');
        }
        if matches_auriya {
            return Some(format!("[{}]\n{head}", p.display()));
        }
    }
    None
}
