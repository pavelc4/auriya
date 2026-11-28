//! Stable AIDL Memtrack HAL client (`android.hardware.memtrack.IMemtrack`).
//!
//! Queries per-PID GPU/graphics memory usage directly from the vendor Memtrack HAL,
//! providing VRAM telemetry that is unavailable from `/proc/<pid>/status`.

pub const MEMTRACK_HAL_SERVICE: &str = "android.hardware.memtrack.IMemtrack/default";
pub const MEMTRACK_PROXY_SERVICE: &str = "memtrack.proxy";

/// Stable AIDL `android.hardware.memtrack.MemtrackType`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(i32)]
pub enum MemtrackType {
    Other = 0,
    Gl = 1,
    Graphics = 2,
    Multimedia = 3,
    Camera = 4,
}

/// GPU/graphics memory breakdown for a single process.
#[derive(Debug, Clone, Copy, Default, PartialEq)]
pub struct GpuMemoryUsage {
    pub gl_bytes: u64,
    pub graphics_bytes: u64,
}

impl GpuMemoryUsage {
    pub fn total_bytes(&self) -> u64 {
        self.gl_bytes.saturating_add(self.graphics_bytes)
    }

    pub fn total_mb(&self) -> f32 {
        self.total_bytes() as f32 / (1024.0 * 1024.0)
    }
}

/// Query GL + Graphics memory allocated by `pid` via Stable AIDL `IMemtrack`.
pub fn query_process_gpu_memory(pid: i32) -> Option<GpuMemoryUsage> {
    if pid <= 0 {
        return None;
    }

    #[cfg(target_os = "android")]
    {
        if !crate::platform::binder::ensure_initialized() {
            return None;
        }
        let svc = rsbinder::hub::check_service(MEMTRACK_HAL_SERVICE)
            .or_else(|| rsbinder::hub::check_service(MEMTRACK_PROXY_SERVICE))?;
        let proxy = svc.as_proxy()?;

        let gl_bytes = query_type_bytes(proxy, pid, MemtrackType::Gl).unwrap_or(0);
        let graphics_bytes = query_type_bytes(proxy, pid, MemtrackType::Graphics).unwrap_or(0);
        if gl_bytes == 0 && graphics_bytes == 0 {
            return None;
        }
        Some(GpuMemoryUsage {
            gl_bytes,
            graphics_bytes,
        })
    }

    #[cfg(not(target_os = "android"))]
    {
        None
    }
}

#[cfg(target_os = "android")]
fn query_type_bytes(
    proxy: &rsbinder::ProxyHandle,
    pid: i32,
    mem_type: MemtrackType,
) -> Option<u64> {
    // TRANSACTION_getMemory = 1: MemtrackRecord[] getMemory(int pid, MemtrackType type)
    let mut data = proxy.prepare_transact(true).ok()?;
    data.write(&pid).ok()?;
    data.write(&(mem_type as i32)).ok()?;

    let mut rep = proxy.submit_transact(1, &data, 0).ok()??;
    let ex = rep.read_i32().ok()?;
    if ex != 0 {
        return None;
    }

    let count = rep.read_i32().ok()?;
    if count <= 0 || count > 256 {
        return Some(0);
    }

    let mut total: u64 = 0;
    for _ in 0..count {
        let is_present = rep.read_i32().ok()?;
        if is_present == 0 {
            continue;
        }
        let _ = rep.sized_read(|p| {
            let _flags = p.read_i32()?;
            let size_bytes = p.read_i64()?;
            if size_bytes > 0 {
                total = total.saturating_add(size_bytes as u64);
            }
            Ok(())
        });
    }
    Some(total)
}
