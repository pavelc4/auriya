//! Runtime crash guards, instance locking, stall watchdog, and DropBox forensic emitters.

pub mod guards;
pub mod watchdog;

use core::fmt::Write as _;
use std::fs;

use crate::core::logger::{DropboxTag, diag, dropbox, encode_u32_hex, filter_renderer_maps_str};

pub use guards::{BootGuard, FlockGuard, SignalGuard};
pub use watchdog::DaemonWatchdog;

/// Format common forensic snapshot header fields (`RunId`, `SessionId`, `Seq`, `Uptime`).
fn append_header(out: &mut String, tag: DropboxTag) {
    let ctx = diag();
    let sess = ctx.session_raw();
    let sess_hex = encode_u32_hex(sess);
    let sess_str = if sess == 0 {
        "none"
    } else {
        core::str::from_utf8(&sess_hex).unwrap_or("00000000")
    };
    let uptime = crate::core::logger::get_boottime_secs();
    let _ = writeln!(out, "Tag: {}", tag.as_str());
    let _ = writeln!(out, "KernelUptime: [{uptime:>12.6}]");
    let _ = writeln!(out, "RunId: {}", ctx.run_id_str());
    let _ = writeln!(out, "SessionId: {sess_str}");
    let _ = writeln!(out, "SessionUserId: {}", ctx.session_user_id());
    let _ = writeln!(out, "Seq: {}", ctx.current_seq());
    let _ = writeln!(out, "DaemonVersion: {}", env!("CARGO_PKG_VERSION"));
}

#[inline]
fn contains_ignore_ascii_case(haystack: &str, needle: &str) -> bool {
    let h = haystack.as_bytes();
    let n = needle.as_bytes();
    if n.is_empty() {
        return true;
    }
    if h.len() < n.len() {
        return false;
    }
    h.windows(n.len()).any(|w| w.eq_ignore_ascii_case(n))
}

/// Read kernel `dmesg` lines matching any case-insensitive substring filter.
pub fn collect_filtered_dmesg(needles: &[&str], max_lines: usize) -> String {
    let Ok(output) = std::process::Command::new("dmesg").output() else {
        return String::new();
    };
    let raw = String::from_utf8_lossy(&output.stdout);
    let mut matched: Vec<&str> = raw
        .lines()
        .filter(|line| needles.iter().any(|n| contains_ignore_ascii_case(line, n)))
        .collect();
    if matched.len() > max_lines {
        let start = matched.len() - max_lines;
        matched.drain(..start);
    }
    matched.join("\n")
}

/// Emit an `APPLY_ERR` DropBox snapshot when a critical sysfs/Binder operation fails.
pub fn emit_apply_error(actuator: &str, target_op: &str, detail: &str, errno_opt: Option<i32>) {
    let mut body = String::with_capacity(512);
    append_header(&mut body, DropboxTag::ApplyErr);
    let _ = writeln!(body, "\n-- Failure Detail --");
    let _ = writeln!(body, "Actuator: {actuator}");
    let _ = writeln!(body, "Operation: {target_op}");
    if let Some(code) = errno_opt {
        let _ = writeln!(body, "Errno: {code}");
    }
    let _ = writeln!(body, "Error: {detail}");

    let _ = writeln!(body, "\n-- Thermal & Battery State --");
    let thermal = crate::core::telemetry::thermal::ThermalCollector.snapshot();
    let _ = writeln!(
        body,
        "Thermal(C): cpu={:?} gpu={:?}",
        thermal.cpu_temp_c, thermal.gpu_temp_c
    );
    let bat = crate::core::telemetry::battery::snapshot();
    let _ = writeln!(
        body,
        "Battery: pct={:?} temp_c={:?} status={:?} current_ma={:?} voltage_v={:?}",
        bat.pct, bat.temp_c, bat.status, bat.current_ma, bat.voltage_v
    );

    let key = format!("apply:{actuator}:{errno_opt:?}");
    let _ = dropbox().emit(DropboxTag::ApplyErr, Some(&key), 60_000, &body);
}

/// Emit an `EBPF_ATTACH_FAIL` snapshot (once per game session) with `kala` readiness and `.so` maps.
pub fn emit_ebpf_attach_fail(pkg: &str, pid: i32, reason: &str) {
    let sess = diag().session_raw();
    let key = format!("ebpf:{sess}:{pid}");

    let mut body = String::with_capacity(1024);
    append_header(&mut body, DropboxTag::EbpfAttachFail);
    let _ = writeln!(body, "Package: {pkg}");
    let _ = writeln!(body, "Pid: {pid}");
    let _ = writeln!(body, "Reason: {reason}");

    let _ = writeln!(body, "\n-- eBPF & Kernel Readiness --");
    let support = kala_ebpf::check_support();
    let detail = crate::platform::info::ebpf::kala_support_detail(&support);
    let _ = writeln!(body, "kala_check_support: {detail}");
    let btf_len = fs::metadata("/sys/kernel/btf/vmlinux")
        .map(|m| m.len())
        .unwrap_or(0);
    let _ = writeln!(body, "vmlinux_btf_bytes: {btf_len}");
    if let Some((soft, hard)) = read_memlock_rlimit() {
        let _ = writeln!(body, "rlimit_memlock: soft={soft} hard={hard}");
    }
    if let Ok(selinux) = fs::read_to_string("/proc/self/attr/current") {
        let _ = writeln!(body, "selinux_context: {}", selinux.trim());
    }

    let maps_path = format!("/proc/{pid}/maps");
    if let Ok(maps) = fs::read_to_string(&maps_path) {
        let (filtered, skipped) = filter_renderer_maps_str(&maps);
        let _ = writeln!(
            body,
            "\n-- Renderer Maps Slice (skipped {skipped} lines) --"
        );
        body.push_str(&filtered);
    } else {
        let _ = writeln!(
            body,
            "\n-- Renderer Maps Slice --\nunavailable ({maps_path})"
        );
    }

    let dmesg = collect_filtered_dmesg(&["bpf", "uprobe", "kallsyms", "auriya"], 20);
    if !dmesg.is_empty() {
        let _ = writeln!(body, "\n-- dmesg Tail (bpf/avc/uprobe) --");
        let _ = writeln!(body, "{dmesg}");
    }

    let _ = dropbox().emit(DropboxTag::EbpfAttachFail, Some(&key), 300_000, &body);
}

/// Emit a `VENDOR_CLOBBER` snapshot when an external vendor daemon overwrites CPU/GPU settings.
pub fn emit_vendor_clobber(
    pkg: &str,
    field: &str,
    expected: &str,
    actual: &str,
    vendor_procs: &[String],
) {
    let mut body = String::with_capacity(512);
    append_header(&mut body, DropboxTag::VendorClobber);
    let _ = writeln!(body, "Package: {pkg}");
    let _ = writeln!(body, "Field: {field}");
    let _ = writeln!(body, "Expected: {expected}");
    let _ = writeln!(body, "Actual: {actual}");
    let _ = writeln!(body, "VendorDaemons: {}", vendor_procs.join(", "));
    let key = format!("clobber:{field}");
    let _ = dropbox().emit(DropboxTag::VendorClobber, Some(&key), 60_000, &body);
}

/// Emit a `FOCUS_THRASH` snapshot when focus toggles rapidly for the same whitelisted game.
pub fn emit_focus_thrash(
    pkg: &str,
    switch_count: usize,
    window_ms: u64,
    interrupter: Option<&str>,
) {
    let mut body = String::with_capacity(384);
    append_header(&mut body, DropboxTag::FocusThrash);
    let _ = writeln!(body, "Package: {pkg}");
    let _ = writeln!(body, "Transitions: {switch_count} in {window_ms}ms");
    if let Some(other) = interrupter {
        let _ = writeln!(body, "LastInterruptingPackage: {other}");
    }
    let key = format!("thrash:{pkg}");
    let _ = dropbox().emit(DropboxTag::FocusThrash, Some(&key), 30_000, &body);
}

/// Emit a `BINDER_SERVER_DIED` snapshot when `system_server` or a key HAL dies mid-session.
pub fn emit_binder_server_died(service: &str) {
    let mut body = String::with_capacity(384);
    append_header(&mut body, DropboxTag::BinderServerDied);
    let _ = writeln!(body, "Service: {service}");
    let _ = writeln!(body, "Action: triggering Binder callback re-registration");
    let key = format!("binder_died:{service}");
    let _ = dropbox().emit(DropboxTag::BinderServerDied, Some(&key), 15_000, &body);
}

/// Emit a `BINDER_TX_MISMATCH` snapshot when a framework Binder descriptor/parcel deviates from expected.
pub fn emit_binder_tx_mismatch(service: &str, detail: &str) {
    let mut body = String::with_capacity(512);
    append_header(&mut body, DropboxTag::BinderTxMismatch);
    let _ = writeln!(body, "Service: {service}");
    let _ = writeln!(body, "Detail: {detail}");
    let sdk = crate::platform::common::info::props::get_system_property("ro.build.version.sdk")
        .unwrap_or_else(|| "unknown".into());
    let fp = crate::platform::common::info::props::get_system_property("ro.build.fingerprint")
        .unwrap_or_else(|| "unknown".into());
    let _ = writeln!(body, "SDK: {sdk}");
    let _ = writeln!(body, "Fingerprint: {fp}");
    let key = format!("binder_tx:{service}");
    let _ = dropbox().emit(DropboxTag::BinderTxMismatch, Some(&key), 300_000, &body);
}

/// Emit a `SYSTEM_STALL` snapshot when compositor/Binder becomes unresponsive during gameplay.
pub fn emit_system_stall(pkg: &str, pid: i32, reason: &str) {
    let mut body = String::with_capacity(512);
    append_header(&mut body, DropboxTag::SystemStall);
    let _ = writeln!(body, "Package: {pkg}");
    let _ = writeln!(body, "Pid: {pid}");
    let _ = writeln!(body, "Reason: {reason}");
    let dmesg = collect_filtered_dmesg(&["kgsl", "sgpu", "mali", "binder", "thermal"], 25);
    if !dmesg.is_empty() {
        let _ = writeln!(body, "\n-- dmesg Tail (gpu/binder/thermal) --");
        let _ = writeln!(body, "{dmesg}");
    }
    let key = format!("sys_stall:{pkg}");
    let _ = dropbox().emit(DropboxTag::SystemStall, Some(&key), 60_000, &body);
}

/// Scan running processes in `/proc` whose `comm` matches known vendor thermal/booster daemons.
pub fn detect_active_vendor_daemons() -> Vec<String> {
    const VENDOR_MARKERS: &[&str] = &[
        "joyose",
        "mi_thermald",
        "thermal-engine",
        "horae",
        "ssrm",
        "sdhms",
        "gameopt",
        "perfd",
    ];
    let mut found = Vec::new();
    let Ok(entries) = fs::read_dir("/proc") else {
        return found;
    };
    let mut comm_path = std::path::PathBuf::with_capacity(32);
    for entry in entries.flatten() {
        let name = entry.file_name();
        let Some(pid_str) = name.to_str() else {
            continue;
        };
        if !pid_str.bytes().all(|b| b.is_ascii_digit()) {
            continue;
        }
        comm_path.clear();
        comm_path.push("/proc");
        comm_path.push(pid_str);
        comm_path.push("comm");
        if let Ok(comm) = fs::read_to_string(&comm_path) {
            let trimmed = comm.trim();
            if VENDOR_MARKERS
                .iter()
                .any(|m| contains_ignore_ascii_case(trimmed, m))
            {
                found.push(format!("{trimmed}({pid_str})"));
                if found.len() >= 8 {
                    break;
                }
            }
        }
    }
    found
}

fn read_memlock_rlimit() -> Option<(u64, u64)> {
    let mut lim = libc::rlimit {
        rlim_cur: 0,
        rlim_max: 0,
    };
    // SAFETY: `lim` points to a valid stack-allocated `libc::rlimit` struct.
    let rc = unsafe { libc::getrlimit(libc::RLIMIT_MEMLOCK, &mut lim) };
    if rc == 0 {
        Some((lim.rlim_cur, lim.rlim_max))
    } else {
        None
    }
}
