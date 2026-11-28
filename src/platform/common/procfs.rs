// Lightweight /proc utilities for process validation.
//
// The companion service supplies focused PID via the status file; this
// module provides cheap liveness and package verification via /proc/<pid>/cmdline.

use memchr::memchr;
use std::fs;

/// True when `/proc/<pid>` exists. Used by the tick loop to drop
/// a stale PID reference cheaply.
#[inline]
pub fn is_pid_valid(pid: i32) -> bool {
    if pid <= 0 {
        return false;
    }
    std::path::Path::new(&format!("/proc/{pid}")).exists()
}

/// Parse normalized Android package name from raw `/proc/<pid>/cmdline` bytes.
/// Stops at the first NUL byte, strips any `:process_suffix` (e.g. `:UnityKillsMe`),
/// and filters out empty or Zygote placeholder names such as `<pre-initialized>`.
pub fn parse_package_from_cmdline(cmdline: &[u8]) -> Option<String> {
    let nul_end = memchr(b'\0', cmdline).unwrap_or(cmdline.len());
    let first_arg = &cmdline[..nul_end];
    let pkg_end = memchr(b':', first_arg).unwrap_or(first_arg.len());
    let pkg = std::str::from_utf8(&first_arg[..pkg_end]).ok()?.trim();
    if pkg.is_empty() || pkg.starts_with('<') {
        None
    } else {
        Some(pkg.to_string())
    }
}

/// Best-effort: confirm that the running process at `pid` corresponds
/// to `package`. Reads `/proc/<pid>/cmdline` directly.
pub fn verify_pid_package(pid: i32, package: &str) -> bool {
    if pid <= 0 {
        return false;
    }
    let cmdline_path = format!("/proc/{pid}/cmdline");
    let Ok(cmdline) = fs::read(&cmdline_path) else {
        return false;
    };
    if let Some(parsed) = parse_package_from_cmdline(&cmdline)
        && parsed == package
    {
        return true;
    }
    String::from_utf8_lossy(&cmdline[..]).contains(package)
}

/// Extract normalized package name from `/proc/<pid>/cmdline`.
pub fn get_process_package(pid: i32) -> Option<String> {
    if pid <= 0 {
        return None;
    }
    let cmdline = fs::read(format!("/proc/{pid}/cmdline")).ok()?;
    parse_package_from_cmdline(&cmdline)
}

/// Parse package name from dumpsys window displays output.
pub fn parse_focused_package_from_dumpsys(dumpsys_output: &str) -> Option<String> {
    for line in dumpsys_output.lines() {
        if let Some(idx) = line.find("mCurrentFocus=") {
            let focus_part = &line[idx + "mCurrentFocus=".len()..];
            if focus_part.starts_with("null") {
                return None;
            }
            if let Some(slash_idx) = focus_part.find('/') {
                let before_slash = &focus_part[..slash_idx];
                let pkg = before_slash.rsplit([' ', '{']).next()?.trim();
                if !pkg.is_empty() {
                    return Some(pkg.to_string());
                }
            }
        }
    }
    None
}

/// Extract cumulative CPU ticks (utime + stime) from `/proc/<pid>/stat`.
/// Used to isolate the active rendering engine thread/process from idle stubs.
pub fn get_pid_cpu_ticks(pid: i32) -> u64 {
    let Ok(stat) = fs::read_to_string(format!("/proc/{pid}/stat")) else {
        return 0;
    };
    let Some(idx) = stat.rfind(')') else {
        return 0;
    };
    let rest = &stat[idx + 1..];
    let mut parts = rest.split_whitespace();
    let utime: u64 = parts.nth(11).and_then(|s| s.parse().ok()).unwrap_or(0);
    let stime: u64 = parts.next().and_then(|s| s.parse().ok()).unwrap_or(0);
    utime + stime
}

/// Find candidate PIDs for a package from Android cpusets, falling back to `/proc`
/// only when cpusets yield nothing (or when `scan_subprocesses` is true for multi-process games).
/// Returns PIDs sorted by activity (CPU ticks descending).
pub fn find_all_pids_by_package(pkg: &str) -> Vec<i32> {
    find_pids_by_package_impl(pkg, false)
}

/// Deep variant that also walks `/proc` when fewer than 2 PIDs are found in cpusets,
/// used for configured game sessions that may spawn helper render processes (e.g. `:UnityKillsMe`).
pub fn find_all_pids_by_package_deep(pkg: &str) -> Vec<i32> {
    find_pids_by_package_impl(pkg, true)
}

fn find_pids_by_package_impl(pkg: &str, scan_subprocesses: bool) -> Vec<i32> {
    if pkg.is_empty() {
        return Vec::new();
    }
    let mut candidates = Vec::with_capacity(4);

    // 1. Inspect Android top-app first; skip foreground cgroups once top-app matches.
    for cpuset_path in [
        "/dev/cpuset/top-app/cgroup.procs",
        "/sys/fs/cgroup/top-app/cgroup.procs",
    ] {
        if collect_matching_pids_from_cgroup(cpuset_path, pkg, &mut candidates)
            && !candidates.is_empty()
        {
            break;
        }
    }

    if candidates.is_empty() {
        for cpuset_path in [
            "/dev/cpuset/foreground/cgroup.procs",
            "/sys/fs/cgroup/foreground/cgroup.procs",
        ] {
            if collect_matching_pids_from_cgroup(cpuset_path, pkg, &mut candidates)
                && !candidates.is_empty()
            {
                break;
            }
        }
    }

    // 2. Walk /proc only when cpusets returned no PID, or when explicitly discovering game subprocesses.
    let should_scan_proc = candidates.is_empty() || (scan_subprocesses && candidates.len() < 2);
    if should_scan_proc && let Ok(entries) = fs::read_dir("/proc") {
        for entry in entries.flatten() {
            if let Ok(file_name) = entry.file_name().into_string()
                && let Ok(pid) = file_name.parse::<i32>()
                && !candidates.contains(&pid)
                && verify_pid_package(pid, pkg)
            {
                candidates.push(pid);
            }
        }
    }

    // Sort by CPU activity descending so the primary render process is first
    if candidates.len() > 1 {
        candidates.sort_unstable_by_key(|&a| std::cmp::Reverse(get_pid_cpu_ticks(a)));
    }
    candidates
}

fn collect_matching_pids_from_cgroup(
    cpuset_path: &str,
    pkg: &str,
    candidates: &mut Vec<i32>,
) -> bool {
    let Ok(content) = fs::read_to_string(cpuset_path) else {
        return false;
    };
    for line in content.lines() {
        if let Ok(pid) = line.trim().parse::<i32>()
            && verify_pid_package(pid, pkg)
            && !candidates.contains(&pid)
        {
            candidates.push(pid);
        }
    }
    true
}

/// Find PID in Android's top-app cpuset cgroup matching `pkg`.
/// When multiple sub-processes match (e.g. wrapper stub vs `:UnityKillsMe`),
/// selects the process with highest CPU usage.
pub fn find_top_app_pid_pub(pkg: &str) -> Option<i32> {
    find_all_pids_by_package(pkg).into_iter().next()
}

/// Find PID for package without spawning subshells or executing pidof.
/// First inspects top-app cpuset, then scans in-memory `/proc` directly,
/// selecting the most active candidate to avoid idle launcher stubs.
pub fn find_pid_by_package(pkg: &str) -> Option<i32> {
    find_all_pids_by_package(pkg).into_iter().next()
}

/// Query the currently focused foreground package and its PID directly on Android.
/// Prioritizes zero-overhead Native Binder IPC without dumpsys.
pub fn query_current_foreground() -> Option<(String, Option<i32>)> {
    query_current_foreground_task().map(|t| (t.package, t.pid))
}

const CPUSET_TOP_APP_PATHS: &[&str] = &[
    "/dev/cpuset/top-app/cgroup.procs",
    "/dev/cpuset/top-app/tasks",
    "/sys/fs/cgroup/top-app/cgroup.procs",
    "/sys/fs/cgroup/top-app/tasks",
];

/// Query the currently focused foreground task including floating/freeform state.
/// Uses Native Binder (`activity_task`) first and falls back to kernel `cpuset` top-app,
/// without spawning `dumpsys` subshells.
pub fn query_current_foreground_task() -> Option<crate::platform::binder::ForegroundTask> {
    #[cfg(target_os = "android")]
    {
        if let Some(task) = crate::platform::binder::BinderClient::new()
            .get_foreground_task()
            .ok()
            .flatten()
        {
            return Some(task);
        }

        if let Some(task) = detect_foreground_task_from_cpuset() {
            tracing::debug!(
                target: "auriya::procfs",
                "cpuset fallback detected foreground: pkg={} pid={:?}",
                task.package,
                task.pid
            );
            return Some(task);
        }

        None
    }

    #[cfg(not(target_os = "android"))]
    {
        None
    }
}

pub fn is_ignorable_system_proc(pkg: &str) -> bool {
    pkg == "system_server"
        || pkg == "surfaceflinger"
        || pkg == "zygote"
        || pkg == "zygote64"
        || pkg == "auriya"
        || pkg == "auriyactl"
        || pkg == "sh"
        || pkg == "su"
        || pkg == "ksud"
        || pkg == "magisk"
        || pkg == "adbd"
        || pkg == "logd"
        || pkg.starts_with("android.hardware.")
        || pkg.starts_with("vendor.")
        || !pkg.contains('.')
}

/// Fallback foreground task detector using Android kernel cgroups (`top-app`).
///
/// On Android, ActivityManager Service (AMS) automatically assigns the focused foreground
/// application's threads and processes into the `top-app` cpuset.
/// This provides a robust, zero-IPC kernel-level fallback when Binder AIDL parcel layouts
/// shift between Android versions or OEM frameworks.
pub fn detect_foreground_task_from_cpuset() -> Option<crate::platform::binder::ForegroundTask> {
    detect_foreground_task_from_cpuset_paths(CPUSET_TOP_APP_PATHS)
}

/// Scan the specified cgroup/cpuset files for the highest-CPU active application process.
pub fn detect_foreground_task_from_cpuset_paths(
    paths: &[&str],
) -> Option<crate::platform::binder::ForegroundTask> {
    for cpuset_path in paths {
        let Ok(content) = fs::read_to_string(cpuset_path) else {
            continue;
        };

        let mut candidates: Vec<(i32, String, u64)> = Vec::new();
        for line in content.lines() {
            let Ok(pid) = line.trim().parse::<i32>() else {
                continue;
            };
            if pid <= 0 {
                continue;
            }
            let Some(pkg) = get_process_package(pid) else {
                continue;
            };

            if is_ignorable_system_proc(&pkg) {
                continue;
            }

            let ticks = get_pid_cpu_ticks(pid);
            candidates.push((pid, pkg, ticks));
        }

        if let Some((pid, pkg, _)) = candidates.into_iter().max_by_key(|&(_, _, ticks)| ticks) {
            return Some(crate::platform::binder::ForegroundTask {
                package: pkg,
                pid: Some(pid),
                is_floating: false,
            });
        }
    }

    None
}
