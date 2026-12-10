//! Event-triggered DropBox forensic snapshot store with FIFO retention and cooldowns.

use core::fmt::Write as _;
use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, OnceLock};
use std::time::{SystemTime, UNIX_EPOCH};

use super::formatter::get_boottime_ns;

const DEFAULT_DROPBOX_DIR: &str = "/data/adb/auriya/dropbox";
const DEFAULT_MAX_ENTRIES: usize = 10;

/// Event classification tags for Auriya DropBox forensic snapshots.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum DropboxTag {
    DaemonPanic,
    DaemonSignal,
    DaemonUncleanExit,
    DaemonStall,
    BinderServerDied,
    BinderTxMismatch,
    VendorClobber,
    FocusThrash,
    EbpfAttachFail,
    ApplyErr,
    SystemStall,
}

impl DropboxTag {
    /// Uppercase filesystem-safe tag label.
    #[inline]
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::DaemonPanic => "DAEMON_PANIC",
            Self::DaemonSignal => "DAEMON_SIGNAL",
            Self::DaemonUncleanExit => "DAEMON_UNCLEAN_EXIT",
            Self::DaemonStall => "DAEMON_STALL",
            Self::BinderServerDied => "BINDER_SERVER_DIED",
            Self::BinderTxMismatch => "BINDER_TX_MISMATCH",
            Self::VendorClobber => "VENDOR_CLOBBER",
            Self::FocusThrash => "FOCUS_THRASH",
            Self::EbpfAttachFail => "EBPF_ATTACH_FAIL",
            Self::ApplyErr => "APPLY_ERR",
            Self::SystemStall => "SYSTEM_STALL",
        }
    }
}

/// Thread-safe rotating snapshot store modeled after Android `/data/system/dropbox`.
pub struct DropboxStore {
    dir: PathBuf,
    max_entries: usize,
    cooldowns: Mutex<HashMap<String, u64>>,
    write_lock: Mutex<()>,
}

impl DropboxStore {
    /// Create a DropBox store backed by `dir` keeping at most `max_entries` files.
    pub fn new<P: Into<PathBuf>>(dir: P, max_entries: usize) -> Self {
        Self {
            dir: dir.into(),
            max_entries: max_entries.max(1),
            cooldowns: Mutex::new(HashMap::new()),
            write_lock: Mutex::new(()),
        }
    }

    /// Directory path holding snapshot files.
    #[inline]
    pub fn dir(&self) -> &Path {
        &self.dir
    }

    /// Emit a DropBox snapshot if its cooldown allows it, returning the written path.
    pub fn emit(
        &self,
        tag: DropboxTag,
        cooldown_key: Option<&str>,
        cooldown_ms: u64,
        body: &str,
    ) -> Option<PathBuf> {
        if let Some(key) = cooldown_key
            && cooldown_ms > 0
            && !self.check_and_mark_cooldown(key, cooldown_ms)
        {
            return None;
        }

        let _guard = self.write_lock.lock().unwrap_or_else(|e| e.into_inner());
        if fs::create_dir_all(&self.dir).is_err() {
            return None;
        }

        let stamp = format_utc_stamp_ms();
        let filename = format!("{stamp}_{}.txt", tag.as_str());
        let path = self.dir.join(filename);

        if fs::write(&path, body.as_bytes()).is_err() {
            return None;
        }
        self.enforce_retention_locked();
        Some(path)
    }

    /// Read up to `limit` most recent snapshot paths and their contents.
    pub fn read_recent(&self, limit: usize) -> Vec<(String, String)> {
        let mut files = self.collect_sorted_entries();
        files.reverse();

        files
            .into_iter()
            .take(limit)
            .filter_map(|p| {
                let name = p.file_name()?.to_string_lossy().into_owned();
                let content = fs::read_to_string(&p).ok()?;
                Some((name, content))
            })
            .collect()
    }

    /// Remove all snapshot files from this DropBox directory.
    pub fn clear(&self) {
        let _guard = self.write_lock.lock().unwrap_or_else(|e| e.into_inner());
        if let Ok(entries) = fs::read_dir(&self.dir) {
            for entry in entries.flatten() {
                let p = entry.path();
                if p.is_file() {
                    let _ = fs::remove_file(p);
                }
            }
        }
        if let Ok(mut map) = self.cooldowns.lock() {
            map.clear();
        }
    }

    fn check_and_mark_cooldown(&self, key: &str, cooldown_ms: u64) -> bool {
        let now_ms = get_boottime_ns() / 1_000_000;
        let mut map = self.cooldowns.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(&last_ms) = map.get(key)
            && now_ms.saturating_sub(last_ms) < cooldown_ms
        {
            return false;
        }
        if map.len() >= 128 {
            map.clear();
        }
        map.insert(key.to_owned(), now_ms);
        true
    }

    fn collect_sorted_entries(&self) -> Vec<PathBuf> {
        let Ok(entries) = fs::read_dir(&self.dir) else {
            return Vec::new();
        };
        let mut files: Vec<PathBuf> = entries
            .filter_map(|e| e.ok().map(|de| de.path()))
            .filter(|p| p.is_file() && p.extension().is_some_and(|ext| ext == "txt"))
            .collect();
        files.sort();
        files
    }

    fn enforce_retention_locked(&self) {
        let files = self.collect_sorted_entries();
        if files.len() <= self.max_entries {
            return;
        }
        let remove_count = files.len() - self.max_entries;
        for old in files.into_iter().take(remove_count) {
            let _ = fs::remove_file(old);
        }
    }
}

/// Global daemon DropBox store (`/data/adb/auriya/dropbox`, retaining 10 entries).
pub fn dropbox() -> &'static DropboxStore {
    static STORE: OnceLock<DropboxStore> = OnceLock::new();
    STORE.get_or_init(|| DropboxStore::new(DEFAULT_DROPBOX_DIR, DEFAULT_MAX_ENTRIES))
}

/// Format current UTC timestamp as `YYYYMMDD_HHMMSS_mmm` for lexicographical sorting.
pub fn format_utc_stamp_ms() -> String {
    let dur = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default();
    let total_secs = dur.as_secs();
    let millis = dur.subsec_millis();
    let days = (total_secs / 86_400) as i64;
    let secs_of_day = total_secs % 86_400;
    let hour = secs_of_day / 3_600;
    let min = (secs_of_day % 3_600) / 60;
    let sec = secs_of_day % 60;
    let (year, month, day) = civil_from_days(days);

    let mut out = String::with_capacity(20);
    let _ = write!(
        out,
        "{year:04}{month:02}{day:02}_{hour:02}{min:02}{sec:02}_{millis:03}"
    );
    out
}

/// Read up to the last `max_lines` lines from `path` using a bounded tail window
/// so large logs do not allocate the entire file.
pub fn read_tail_lines<P: AsRef<Path>>(path: P, max_lines: usize) -> String {
    use std::io::{Read, Seek, SeekFrom};
    const MAX_TAIL_BYTES: u64 = 16 * 1024;

    if max_lines == 0 {
        return String::new();
    }
    let Ok(mut file) = fs::File::open(path) else {
        return String::new();
    };
    let Ok(len) = file.metadata().map(|m| m.len()) else {
        return String::new();
    };
    let offset = len.saturating_sub(MAX_TAIL_BYTES);
    if offset > 0 && file.seek(SeekFrom::Start(offset)).is_err() {
        return String::new();
    }

    let mut buf = Vec::with_capacity((len - offset) as usize);
    if file.read_to_end(&mut buf).is_err() {
        return String::new();
    }

    let text = String::from_utf8_lossy(&buf);
    // Drop the likely mid-line fragment when seeking past byte 0.
    let body = match offset > 0 {
        true => text
            .find('\n')
            .map_or(text.as_ref(), |idx| &text[idx + 1..]),
        false => text.as_ref(),
    };

    let mut start_idx = body.len();
    let mut count = 0usize;
    let bytes = body.as_bytes();
    let mut i = bytes.len();
    if i > 0 && bytes[i - 1] == b'\n' {
        i -= 1;
    }
    while i > 0 {
        i -= 1;
        if bytes[i] == b'\n' {
            count += 1;
            if count == max_lines {
                start_idx = i + 1;
                break;
            }
        }
        start_idx = i;
    }
    body[start_idx..].trim_end_matches('\n').to_owned()
}

/// Howard Hinnant's civil-from-days algorithm (UTC Gregorian calendar).
#[inline]
const fn civil_from_days(z: i64) -> (i64, u64, u64) {
    let z = z + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let doe = (z - era * 146_097) as u64;
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let y = (yoe as i64) + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let year = y + if m <= 2 { 1 } else { 0 };
    (year, m, d)
}
