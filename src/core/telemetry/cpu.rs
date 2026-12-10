use std::alloc::Allocator;
use std::collections::HashMap;
use std::fs;

use crate::core::alloc::StackAllocator;
use crate::platform::cpu::ceiling::CoreLayout;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ClusterType {
    Little,
    Big,
    Prime,
}

#[derive(Debug, Clone)]
pub struct CoreTelemetry {
    pub core_id: usize,
    pub online: bool,
    pub cur_freq_khz: u64,
    pub governor: String,
    pub cluster: ClusterType,
    pub load_pct: f32,
}

#[derive(Debug, Clone)]
pub struct CpuSnapshot {
    pub cores: Vec<CoreTelemetry>,
    pub load_pct: f32,
}

#[derive(Default, Clone)]
struct LoadPair {
    prev_total: u64,
    prev_idle: u64,
}

#[derive(Default)]
pub struct CpuCollector {
    total_load: LoadPair,
    core_loads: HashMap<usize, LoadPair>,
    proc_stat_buf: String,
}

impl CpuCollector {
    pub fn snapshot(&mut self, layout: &CoreLayout) -> CpuSnapshot {
        let scratch = StackAllocator::<1024>::new();
        let mut core_loads = Vec::with_capacity_in(layout.all_core_ids.len().max(16), &scratch);
        let load_pct = self.compute_loads_into(&mut core_loads);
        let cores = self.read_cores(layout, &core_loads);
        CpuSnapshot { cores, load_pct }
    }

    fn read_cores(&self, layout: &CoreLayout, core_loads: &[(usize, f32)]) -> Vec<CoreTelemetry> {
        let mut cores = Vec::with_capacity(layout.all_core_ids.len());

        for &id in &layout.all_core_ids {
            let online = read_online(id);
            let cur_freq_khz = read_cur_freq(id).unwrap_or(0);
            let governor = read_governor(id);

            let cluster = match id {
                id if layout.prime_ids.contains(&id) => ClusterType::Prime,
                id if layout.big_ids.contains(&id) => ClusterType::Big,
                _ => ClusterType::Little,
            };

            let load_pct = core_loads
                .iter()
                .find_map(|&(cid, pct)| (cid == id).then_some(pct))
                .unwrap_or(0.0);

            cores.push(CoreTelemetry {
                core_id: id,
                online,
                cur_freq_khz,
                governor,
                cluster,
                load_pct,
            });
        }

        cores
    }

    fn compute_loads_into<A: Allocator>(&mut self, core_loads: &mut Vec<(usize, f32), A>) -> f32 {
        use std::io::Read as _;
        let Ok(mut file) = fs::File::open("/proc/stat") else {
            return 0.0;
        };
        let mut buf = core::mem::take(&mut self.proc_stat_buf);
        buf.clear();
        let load = match file.read_to_string(&mut buf) {
            Ok(_) => self.compute_loads_from_str(&buf, core_loads),
            Err(_) => 0.0,
        };
        self.proc_stat_buf = buf;
        load
    }

    /// Parse `/proc/stat` CPU counters into `core_loads` without heap-allocating
    /// per-line token vectors. Uses caller-supplied allocator `A` (such as
    /// [`StackAllocator`]) so steady-state polling performs zero heap allocations
    /// once `self.core_loads` has entries for each core.
    pub fn compute_loads_from_str<A: Allocator>(
        &mut self,
        content: &str,
        core_loads: &mut Vec<(usize, f32), A>,
    ) -> f32 {
        let mut total_load = 0.0f32;
        core_loads.clear();

        for line in content.lines() {
            let Some(rest) = line.strip_prefix("cpu") else {
                break;
            };
            match rest.as_bytes().first() {
                Some(b' ') => {
                    let (total, idle) = parse_cpu_stat_counters(rest.split_ascii_whitespace());
                    if self.total_load.prev_total > 0 {
                        let d_total = total.saturating_sub(self.total_load.prev_total);
                        let d_idle = idle.saturating_sub(self.total_load.prev_idle);
                        if d_total > 0 {
                            total_load = (100.0 * (d_total.saturating_sub(d_idle)) as f32
                                / d_total as f32)
                                .clamp(0.0, 100.0);
                        }
                    }
                    self.total_load.prev_total = total;
                    self.total_load.prev_idle = idle;
                }
                Some(b'0'..=b'9') => {
                    let mut iter = rest.split_ascii_whitespace();
                    let Some(core_id) = iter.next().and_then(|s| parse_ascii_usize(s.as_bytes()))
                    else {
                        continue;
                    };
                    let (total, idle) = parse_cpu_stat_counters(iter);
                    let pair = self.core_loads.entry(core_id).or_default();
                    if pair.prev_total > 0 {
                        let d_total = total.saturating_sub(pair.prev_total);
                        let d_idle = idle.saturating_sub(pair.prev_idle);
                        if d_total > 0 {
                            let pct = (100.0 * (d_total.saturating_sub(d_idle)) as f32
                                / d_total as f32)
                                .clamp(0.0, 100.0);
                            core_loads.push((core_id, pct));
                        }
                    }
                    pair.prev_total = total;
                    pair.prev_idle = idle;
                }
                _ => continue,
            }
        }

        total_load
    }
}

#[inline]
fn parse_ascii_u64(bytes: &[u8]) -> Option<u64> {
    if bytes.is_empty() {
        return None;
    }
    let mut acc = 0u64;
    for &b in bytes {
        let d = b.wrapping_sub(b'0');
        if d > 9 {
            return None;
        }
        acc = acc.checked_mul(10)?.checked_add(u64::from(d))?;
    }
    Some(acc)
}

#[inline]
fn parse_ascii_usize(bytes: &[u8]) -> Option<usize> {
    parse_ascii_u64(bytes).and_then(|v| usize::try_from(v).ok())
}

/// Sum all `/proc/stat` CPU jiffy columns and extract `(total, idle + iowait)`
/// in a single streaming pass with zero allocations.
#[inline]
fn parse_cpu_stat_counters<'a>(fields: impl Iterator<Item = &'a str>) -> (u64, u64) {
    let mut total = 0u64;
    let mut idle = 0u64;
    for (idx, field) in fields.enumerate() {
        if let Some(val) = parse_ascii_u64(field.as_bytes()) {
            total = total.saturating_add(val);
            if idx == 3 || idx == 4 {
                idle = idle.saturating_add(val);
            }
        }
    }
    (total, idle)
}

fn read_sysfs_core_bytes<const M: usize>(
    core: usize,
    suffix: &str,
    out: &mut [u8; M],
) -> Option<usize> {
    use core::fmt::Write as _;
    use std::io::Read as _;

    let mut path_buf = crate::core::logger::StackWriter::<96>::new();
    write!(path_buf, "/sys/devices/system/cpu/cpu{core}/{suffix}").ok()?;
    let path_str = core::str::from_utf8(path_buf.as_bytes()).ok()?;
    let mut file = fs::File::open(path_str).ok()?;
    let n = file.read(out).ok()?;
    Some(n)
}

fn read_online(core: usize) -> bool {
    let mut buf = [0u8; 16];
    let Some(n) = read_sysfs_core_bytes(core, "online", &mut buf) else {
        return true;
    };
    buf[..n].trim_ascii() == b"1"
}

fn read_cur_freq(core: usize) -> Option<u64> {
    let mut buf = [0u8; 32];
    let n = read_sysfs_core_bytes(core, "cpufreq/scaling_cur_freq", &mut buf)?;
    parse_ascii_u64(buf[..n].trim_ascii())
}

fn read_governor(core: usize) -> String {
    let mut buf = [0u8; 48];
    let Some(n) = read_sysfs_core_bytes(core, "cpufreq/scaling_governor", &mut buf) else {
        return String::new();
    };
    core::str::from_utf8(buf[..n].trim_ascii())
        .map(str::to_string)
        .unwrap_or_default()
}
