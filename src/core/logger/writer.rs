use std::fs::{File, OpenOptions};
use std::io::{self, Write};
use std::path::{Path, PathBuf};
use std::sync::Mutex;

const DEFAULT_LOG_FILE: &str = "/data/adb/auriya/daemon.log";
const MAX_LOG_SIZE_BYTES: u64 = 2 * 1024 * 1024; // 2 MB ceiling

struct LogState {
    file: Option<File>,
    bytes_written: u64,
}

pub struct LogWriter {
    path: PathBuf,
    rotate_path: PathBuf,
    max_size_bytes: u64,
    state: Mutex<LogState>,
}

impl LogWriter {
    pub fn new<P: AsRef<Path>>(path: P) -> Self {
        Self::with_max_size(path, MAX_LOG_SIZE_BYTES)
    }

    pub fn with_max_size<P: AsRef<Path>>(path: P, max_size_bytes: u64) -> Self {
        let p = path.as_ref().to_path_buf();
        let rotate_path = rotate_path_for(&p);
        let (file, initial_len) = Self::open_or_fallback(&p);
        Self {
            path: p,
            rotate_path,
            max_size_bytes: max_size_bytes.max(1),
            state: Mutex::new(LogState {
                file,
                bytes_written: initial_len,
            }),
        }
    }

    pub fn default_daemon() -> Self {
        Self::new(DEFAULT_LOG_FILE)
    }

    pub fn stdout_fallback() -> Self {
        Self {
            path: PathBuf::new(),
            rotate_path: PathBuf::new(),
            max_size_bytes: MAX_LOG_SIZE_BYTES,
            state: Mutex::new(LogState {
                file: None,
                bytes_written: 0,
            }),
        }
    }

    fn open_or_fallback(path: &Path) -> (Option<File>, u64) {
        if let Some(parent) = path.parent() {
            let _ = std::fs::create_dir_all(parent);
        }

        match OpenOptions::new().create(true).append(true).open(path) {
            Ok(f) => {
                let len = f.metadata().map(|m| m.len()).unwrap_or(0);
                (Some(f), len)
            }
            Err(_) => (None, 0),
        }
    }

    pub fn write_bytes(&self, bytes: &[u8]) {
        let mut guard = match self.state.lock() {
            Ok(g) => g,
            Err(e) => e.into_inner(),
        };
        let state = &mut *guard;

        if let Some(ref mut file) = state.file {
            let _ = file.write_all(bytes);
            state.bytes_written += bytes.len() as u64;

            if state.bytes_written >= self.max_size_bytes {
                let _ = file.flush();
                // Close descriptor before atomic rename while holding the single state mutex.
                state.file = None;
                let _ = std::fs::rename(&self.path, &self.rotate_path);
                let (new_file, new_len) = Self::open_or_fallback(&self.path);
                state.file = new_file;
                state.bytes_written = new_len;
            }
        } else {
            drop(guard);
            let mut stdout = io::stdout().lock();
            let _ = stdout.write_all(bytes);
            let _ = stdout.flush();
        }
    }
}

fn rotate_path_for(path: &Path) -> PathBuf {
    let mut os = path.as_os_str().to_os_string();
    os.push(".old");
    PathBuf::from(os)
}
